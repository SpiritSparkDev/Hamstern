package app.hamstern.server.assistants

import app.hamstern.server.API_VERSION
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Base64
import java.util.UUID

/** Fassung ohne Handschlag: Jede Anfrage nennt ihre Version selbst. */
private const val MODERN = "2026-07-28"

/** Ältere Fassungen beginnen mit "initialize". Neueste zuerst. */
private val LEGACY = listOf("2025-11-25", "2025-06-18", "2025-03-26")

private const val META = "io.modelcontextprotocol"
private const val MAX_ITEMS = 100

class McpReply(val status: HttpStatusCode, val body: JsonObject?)

/**
 * Model Context Protocol über einfache POST-Anfragen, ohne Sitzungen und ohne Ereignisstrom. Beides ist freigestellt,
 * und drei kurze Werkzeuge brauchen es nicht. Spricht die Fassung 2026-07-28 und die drei davor.
 */
class McpServer(private val lists: ListService) {

    suspend fun handle(userId: UUID, text: String, header: (String) -> String?): McpReply {
        val request = runCatching { Json.parseToJsonElement(text) }.getOrNull() ?: return error(null, -32700, "Kein gültiges JSON")
        if (request !is JsonObject) return error(null, -32600, "Nur einzelne Nachrichten")
        val method = request.text("method") ?: return error(request["id"], -32600, "method fehlt")
        // Mitteilungen erwarten keine Antwort.
        val id = request["id"]?.takeIf { it != JsonNull } ?: return McpReply(HttpStatusCode.Accepted, null)
        val params = request["params"] as? JsonObject ?: JsonObject(emptyMap())

        val inBody = (params["_meta"] as? JsonObject)?.text("$META/protocolVersion")
        val inHeader = header("MCP-Protocol-Version")
        val version = inBody ?: inHeader
        if (version != null && version != MODERN && version !in LEGACY) {
            return error(id, -32022, "Unsupported protocol version") {
                putJsonArray("supported") { (listOf(MODERN) + LEGACY).forEach { add(JsonPrimitive(it)) } }
                put("requested", version)
            }
        }
        val modern = version == MODERN
        if (modern) mismatch(method, params, inBody, inHeader, header)?.let { return error(id, -32020, "Header mismatch: $it") }

        return when (method) {
            "server/discover" -> result(id) {
                putJsonArray("supportedVersions") { (listOf(MODERN) + LEGACY).forEach { add(JsonPrimitive(it)) } }
                putJsonObject("capabilities") { putJsonObject("tools") {} }
                putJsonObject("_meta") { put("$META/serverInfo", SERVER_INFO) }
                put("instructions", INSTRUCTIONS)
                cacheable()
            }
            "tools/list" -> result(id) {
                put("tools", TOOLS)
                cacheable()
            }
            "tools/call" -> call(id, userId, params)
            "initialize" -> if (modern) unknown(id, true) else result(id) {
                put("protocolVersion", params.text("protocolVersion")?.takeIf { it in LEGACY } ?: LEGACY.first())
                putJsonObject("capabilities") { putJsonObject("tools") {} }
                put("serverInfo", SERVER_INFO)
                put("instructions", INSTRUCTIONS)
            }
            "ping" -> if (modern) unknown(id, true) else result(id) {}
            else -> unknown(id, modern)
        }
    }

    /** Ab 2026-07-28 stehen Methode und Werkzeug auch im Kopf der Anfrage und müssen zum Inhalt passen. */
    private fun mismatch(method: String, params: JsonObject, inBody: String?, inHeader: String?, header: (String) -> String?): String? = when {
        inBody != inHeader -> "MCP-Protocol-Version"
        header("Mcp-Method") != method -> "Mcp-Method"
        method == "tools/call" && header("Mcp-Name")?.let(::decodeHeader) != params.text("name") -> "Mcp-Name"
        else -> null
    }

    private fun decodeHeader(value: String): String? =
        if (!value.startsWith("=?base64?") || !value.endsWith("?=")) value
        else runCatching { Base64.getDecoder().decode(value.removePrefix("=?base64?").removeSuffix("?=")).decodeToString() }.getOrNull()

    private suspend fun call(id: JsonElement, userId: UUID, params: JsonObject): McpReply {
        val arguments = params["arguments"] as? JsonObject ?: JsonObject(emptyMap())
        val (text, failed) = try {
            when (val name = params.text("name")) {
                "add_items" -> lists.add(userId, newItems(arguments))
                "show_lists" -> lists.show(userId)
                "remove_items" -> lists.remove(userId, names(arguments), clean(arguments.text("list"), 80))
                else -> return error(id, -32602, "Unknown tool: $name")
            } to false
        } catch (e: ToolException) {
            e.message to true
        }
        return result(id) {
            putJsonArray("content") { addJsonObject { put("type", "text"); put("text", text) } }
            put("isError", failed)
        }
    }

    private fun newItems(arguments: JsonObject): List<NewItem> {
        val rows = arguments["items"] as? JsonArray ?: throw ToolException("items fehlt")
        if (rows.isEmpty() || rows.size > MAX_ITEMS) throw ToolException("Bitte 1 bis $MAX_ITEMS Artikel auf einmal")
        val common = clean(arguments.text("list"), 80)
        return rows.map { row ->
            val item = row as? JsonObject ?: throw ToolException("Jeder Artikel braucht einen Namen")
            val name = clean(item.text("name"), 120)?.takeIf { it.any(Char::isLetterOrDigit) } ?: throw ToolException("Jeder Artikel braucht einen Namen")
            val quantity = item.text("quantity")?.let { given ->
                given.replace(',', '.').toBigDecimalOrNull()?.takeIf { it.abs() < MAX_QUANTITY }?.setScale(3, RoundingMode.HALF_UP)?.takeIf { it.signum() > 0 }
                    ?: throw ToolException("Die Menge „${given.take(20)}“ bei „$name“ ist keine Zahl zwischen 0 und 100000")
            }
            // Eine Einheit ohne Menge sagt nichts.
            val unit = if (quantity == null) null else clean(item.text("unit"), 20)?.let(::normalizeUnit)
            NewItem(name, quantity, unit, clean(item.text("note"), 300), clean(item.text("list"), 80) ?: common)
        }
    }

    private fun names(arguments: JsonObject): List<String> {
        val names = (arguments["names"] as? JsonArray).orEmpty().mapNotNull { clean((it as? JsonPrimitive)?.contentOrNull, 120) }
        if (names.isEmpty() || names.size > MAX_ITEMS) throw ToolException("Bitte 1 bis $MAX_ITEMS Namen angeben")
        return names
    }

    private fun clean(text: String?, max: Int): String? = text?.replace(Regex("[\\s\\p{Cntrl}]+"), " ")?.trim()?.take(max)?.trim()?.ifEmpty { null }

    private fun JsonObjectBuilder.cacheable() {
        put("ttlMs", 3_600_000)
        put("cacheScope", "public")
    }

    private fun result(id: JsonElement, build: JsonObjectBuilder.() -> Unit) = McpReply(
        HttpStatusCode.OK,
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            putJsonObject("result") { put("resultType", "complete"); build() }
        },
    )

    private fun unknown(id: JsonElement, modern: Boolean) = error(id, -32601, "Method not found", if (modern) HttpStatusCode.NotFound else HttpStatusCode.OK)

    private fun error(id: JsonElement?, code: Int, message: String, status: HttpStatusCode = if (code == -32602) HttpStatusCode.OK else HttpStatusCode.BadRequest, data: (JsonObjectBuilder.() -> Unit)? = null) =
        McpReply(
            status,
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", id ?: JsonNull)
                putJsonObject("error") {
                    put("code", code)
                    put("message", message)
                    if (data != null) putJsonObject("data", data)
                }
            },
        )

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private companion object {
        val MAX_QUANTITY = BigDecimal(100_000)

        val SERVER_INFO = buildJsonObject {
            put("name", "hamstern")
            put("title", "Hamstern")
            put("version", API_VERSION)
        }

        const val INSTRUCTIONS =
            "Hamstern ist die gemeinsame Einkaufsliste des Haushalts. Nutze add_items, sobald jemand etwas auf die Einkaufsliste oder zu Hamstern setzen will. " +
                "Nennt die Person keinen Laden, lass list weg und frag nicht nach: Der Artikel kommt dann in alle Läden, die ihn führen. Was Hamstern nicht kennt, landet unter „Noch zu verteilen“."

        val TOOLS: JsonElement = Json.parseToJsonElement(
            """
            [
              {
                "name": "add_items",
                "title": "Artikel eintragen",
                "description": "Trägt einen oder mehrere Artikel in die Einkaufsliste Hamstern ein. Alle Artikel in einem Aufruf schicken. Was schon offen auf der Liste steht, wird nicht doppelt eingetragen; eine neue Menge ersetzt dann die alte.",
                "inputSchema": {
                  "type": "object",
                  "properties": {
                    "items": {
                      "type": "array", "minItems": 1, "maxItems": $MAX_ITEMS,
                      "items": {
                        "type": "object",
                        "properties": {
                          "name": {"type": "string", "description": "Nur der Artikel auf Deutsch, möglichst allgemein, ohne Menge. Beispiel: Milch"},
                          "quantity": {"type": "number", "description": "Menge, nur wenn genannt"},
                          "unit": {"type": "string", "description": "Einheit zur Menge: g, kg, ml, l, Stück, Packung, Flasche, Dose, Glas, Becher, Beutel, Bund, Kasten. Weglassen bei einfachen Anzahlen"},
                          "note": {"type": "string", "description": "Zusatz, den die Person genannt hat, etwa eine Sorte oder Marke"},
                          "list": {"type": "string", "description": "Laden oder Liste nur für diesen Artikel, wenn er von den anderen abweicht"}
                        },
                        "required": ["name"]
                      }
                    },
                    "list": {"type": "string", "description": "Name eines Ladens (etwa Rewe) oder einer Liste für alle Artikel, wenn sie nur dorthin sollen. Weglassen, wenn die Person keinen genannt hat: Dann kommen sie in alle Läden, die sie führen"}
                  },
                  "required": ["items"]
                },
                "annotations": {"readOnlyHint": false, "destructiveHint": false, "idempotentHint": true, "openWorldHint": false}
              },
              {
                "name": "show_lists",
                "title": "Listen ansehen",
                "description": "Zeigt alle gemeinsamen Einkaufslisten aus Hamstern mit den offenen Artikeln und die bekannten Läden.",
                "inputSchema": {"type": "object", "additionalProperties": false},
                "annotations": {"readOnlyHint": true, "openWorldHint": false}
              },
              {
                "name": "remove_items",
                "title": "Artikel entfernen",
                "description": "Nimmt offene Artikel von der Einkaufsliste, wenn die Person sie doch nicht braucht. Nicht zum Abhaken beim Einkaufen.",
                "inputSchema": {
                  "type": "object",
                  "properties": {
                    "names": {"type": "array", "minItems": 1, "maxItems": $MAX_ITEMS, "items": {"type": "string"}, "description": "Namen der Artikel"},
                    "list": {"type": "string", "description": "Laden oder Liste, wenn der Artikel nur dort verschwinden soll. In anderen Läden bleibt er stehen"}
                  },
                  "required": ["names"]
                },
                "annotations": {"readOnlyHint": false, "destructiveHint": true, "idempotentHint": true, "openWorldHint": false}
              }
            ]
            """,
        )
    }
}
