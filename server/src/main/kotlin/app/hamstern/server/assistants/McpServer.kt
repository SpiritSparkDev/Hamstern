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
import java.time.LocalDate
import java.util.Base64
import java.util.UUID

/** Fassung ohne Handschlag: Jede Anfrage nennt ihre Version selbst. */
private const val MODERN = "2026-07-28"

/** Ältere Fassungen beginnen mit "initialize". Neueste zuerst. */
private val LEGACY = listOf("2025-11-25", "2025-06-18", "2025-03-26")

private const val META = "io.modelcontextprotocol"
private const val MAX_ITEMS = 100
private const val MAX_MEALS = 50

class McpReply(val status: HttpStatusCode, val body: JsonObject?)

/**
 * Model Context Protocol über einfache POST-Anfragen, ohne Sitzungen und ohne Ereignisstrom. Beides ist freigestellt,
 * und kurze Werkzeuge brauchen es nicht. Spricht die Fassung 2026-07-28 und die drei davor.
 */
class McpServer(private val lists: ListService, private val meals: MealService) {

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
                "remove_items" -> lists.remove(userId, names(arguments, "names"), clean(arguments.text("list"), 80))
                "show_meals" -> meals.show(userId, period(arguments))
                "plan_meals" -> meals.plan(userId, rows(arguments, "meals", MAX_MEALS).map(::newMeal), arguments.flag("add_to_shopping_list"))
                "change_meal" -> meals.change(userId, mealRef(arguments), mealChange(arguments))
                "remove_meals" -> meals.remove(userId, rows(arguments, "meals", MAX_MEALS).map(::mealRef))
                "shop_meals" -> meals.shop(userId, period(arguments), names(arguments, "meals", optional = true), names(arguments, "at_home", optional = true))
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
            val quantity = quantity(item, name)
            // Eine Einheit ohne Menge sagt nichts.
            val unit = if (quantity == null) null else clean(item.text("unit"), 20)?.let(::normalizeUnit)
            NewItem(name, quantity, unit, clean(item.text("note"), 300), clean(item.text("list"), 80) ?: common)
        }
    }

    private fun quantity(row: JsonObject, name: String): BigDecimal? = row.text("quantity")?.let { given ->
        given.replace(',', '.').toBigDecimalOrNull()?.takeIf { it.abs() < MAX_QUANTITY }?.setScale(3, RoundingMode.HALF_UP)?.takeIf { it.signum() > 0 }
            ?: throw ToolException("Die Menge „${given.take(20)}“ bei „$name“ ist keine Zahl zwischen 0 und 100000")
    }

    // --- Gerichte-Planer ---

    private fun JsonObject.flag(key: String) = text(key) == "true"

    private fun rows(arguments: JsonObject, key: String, max: Int): List<JsonObject> {
        val rows = (arguments[key] as? JsonArray).orEmpty().map { it as? JsonObject ?: throw ToolException("$key: Jeder Eintrag muss ein Objekt sein") }
        if (rows.isEmpty() || rows.size > max) throw ToolException("Bitte 1 bis $max Einträge in $key")
        return rows
    }

    private fun day(arguments: JsonObject, key: String): LocalDate? = clean(arguments.text(key), 40)?.let {
        runCatching { LocalDate.parse(it) }.getOrNull() ?: throw ToolException("„$it“ ist kein Tag. Bitte als JJJJ-MM-TT angeben, zum Beispiel 2027-01-15")
    }

    private fun number(arguments: JsonObject, key: String, max: Int): Int? = arguments.text(key)?.let {
        it.toIntOrNull()?.takeIf { n -> n in 1..max } ?: throw ToolException("$key muss eine ganze Zahl von 1 bis $max sein")
    }

    private fun slot(arguments: JsonObject): String? = clean(arguments.text("slot"), 20)?.let {
        it.takeIf { it in SLOTS } ?: throw ToolException("slot muss eines davon sein: ${SLOTS.keys.joinToString()}")
    }

    private fun period(arguments: JsonObject) = Period(day(arguments, "from"), number(arguments, "days", 60) ?: 7)

    private fun mealName(row: JsonObject, key: String = "name"): String =
        clean(row.text(key), 80)?.takeIf { it.any(Char::isLetterOrDigit) } ?: throw ToolException("Jede Mahlzeit braucht einen Namen")

    private fun mealRef(row: JsonObject) = MealRef(mealName(row), day(row, "day"))

    private fun ingredients(row: JsonObject, key: String): List<Ingredient>? = (row[key] as? JsonArray)?.also { if (it.size > MAX_ITEMS) throw ToolException("Höchstens $MAX_ITEMS Zutaten") }?.map {
        val item = it as? JsonObject ?: throw ToolException("Jede Zutat braucht einen Namen")
        val name = clean(item.text("name"), 120)?.takeIf { it.any(Char::isLetterOrDigit) } ?: throw ToolException("Jede Zutat braucht einen Namen")
        val quantity = quantity(item, name)
        Ingredient(name.replaceFirstChar(Char::uppercase), Measure(quantity, if (quantity == null) null else clean(item.text("unit"), 20)?.let(::normalizeUnit)), item.flag("at_home"))
    }

    private fun newMeal(row: JsonObject) = NewMeal(
        mealName(row), day(row, "day") ?: throw ToolException("Bei „${mealName(row)}“ fehlt der Tag (day)"), slot(row), number(row, "servings", 50), ingredients(row, "ingredients"), row.flag("save_as_dish"),
    )

    private fun mealChange(arguments: JsonObject) = MealChange(
        if ("new_name" in arguments) mealName(arguments, "new_name") else null, day(arguments, "new_day"), slot(arguments), number(arguments, "servings", 50),
        ingredients(arguments, "set_ingredients").orEmpty(), names(arguments, "remove_ingredients", optional = true),
    )

    private fun names(arguments: JsonObject, key: String, optional: Boolean = false): List<String> {
        val names = (arguments[key] as? JsonArray).orEmpty().mapNotNull { clean((it as? JsonPrimitive)?.contentOrNull, 120) }
        if (names.isEmpty() && optional) return names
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
                "Nennt die Person keinen Laden, lass list weg und frag nicht nach: Der Artikel kommt dann in alle Läden, die ihn führen. Was Hamstern nicht kennt, landet unter „Noch zu verteilen“. " +
                "Dazu gehört ein Gerichte-Planer mit Mahlzeiten je Tag. Nutze plan_meals, wenn jemand Essen plant, und shop_meals, um die Zutaten auf die Einkaufsliste zu setzen."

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
              },
              {
                "name": "show_meals",
                "title": "Gerichte-Planer ansehen",
                "description": "Zeigt die geplanten Mahlzeiten mit Zutaten und ob diese schon auf der Einkaufsliste stehen, dazu die gespeicherten Gerichte und das heutige Datum. Vor dem Planen aufrufen, wenn unklar ist, was schon geplant oder gespeichert ist.",
                "inputSchema": {
                  "type": "object",
                  "properties": {
                    "from": {"type": "string", "description": "Erster Tag als JJJJ-MM-TT, sonst heute"},
                    "days": {"type": "integer", "minimum": 1, "maximum": 60, "description": "Anzahl Tage, sonst 7"}
                  }
                },
                "annotations": {"readOnlyHint": true, "openWorldHint": false}
              },
              {
                "name": "plan_meals",
                "title": "Mahlzeiten planen",
                "description": "Plant eine oder mehrere Mahlzeiten. Ein Tag darf beliebig viele haben. Alle in einem Aufruf schicken. Steht dieselbe Mahlzeit an dem Tag schon im Plan, wird sie geändert statt doppelt geplant.",
                "inputSchema": {
                  "type": "object",
                  "properties": {
                    "meals": {
                      "type": "array", "minItems": 1, "maxItems": $MAX_MEALS,
                      "items": {
                        "type": "object",
                        "properties": {
                          "name": {"type": "string", "description": "Name des Gerichts. Beispiel: Lasagne"},
                          "day": {"type": "string", "description": "Tag als JJJJ-MM-TT"},
                          "slot": {"type": "string", "enum": ["breakfast", "lunch", "dinner", "snack"], "description": "Tageszeit, nur wenn genannt oder klar"},
                          "servings": {"type": "integer", "minimum": 1, "maximum": 50, "description": "Personen. Weglassen, wenn nicht genannt"},
                          "ingredients": {
                    "type": "array", "maxItems": $MAX_ITEMS,
                    "description": "Alle Zutaten. Weglassen, wenn es ein gespeichertes Gericht mit diesem Namen gibt: Dann werden dessen Zutaten auf die Personenzahl umgerechnet. Sonst eigene übliche Zutaten und Mengen vorschlagen",
                    "items": {
                      "type": "object",
                      "properties": {
                        "name": {"type": "string", "description": "Nur die Zutat auf Deutsch, möglichst allgemein, ohne Menge. Beispiel: Hackfleisch"},
                        "quantity": {"type": "number", "description": "Menge für die ganze Mahlzeit, nicht je Person"},
                        "unit": {"type": "string", "description": "Einheit wie bei add_items. Weglassen bei einfachen Anzahlen"},
                        "at_home": {"type": "boolean", "description": "true, wenn die Person sagt, dass sie die Zutat noch hat"}
                      },
                      "required": ["name"]
                    }
                  },
                          "save_as_dish": {"type": "boolean", "description": "true, wenn das Gericht zum Wiederverwenden gespeichert werden soll. Ein gespeichertes mit demselben Namen wird ersetzt"}
                        },
                        "required": ["name", "day"]
                      }
                    },
                    "add_to_shopping_list": {"type": "boolean", "description": "true, wenn die Person die Zutaten auch einkaufen will. Sonst weglassen und danach anbieten"}
                  },
                  "required": ["meals"]
                },
                "annotations": {"readOnlyHint": false, "destructiveHint": false, "idempotentHint": true, "openWorldHint": false}
              },
              {
                "name": "change_meal",
                "title": "Mahlzeit ändern",
                "description": "Ändert eine geplante Mahlzeit: verschieben, umbenennen, andere Personenzahl (Mengen werden umgerechnet), einzelne Zutaten dazu oder weg. Die Einkaufsliste ändert sich mit.",
                "inputSchema": {
                  "type": "object",
                  "properties": {
                    "name": {"type": "string", "description": "Jetziger Name der Mahlzeit"},
                    "day": {"type": "string", "description": "Jetziger Tag als JJJJ-MM-TT, nötig, wenn sie mehrmals geplant ist"},
                    "new_name": {"type": "string"},
                    "new_day": {"type": "string", "description": "Neuer Tag als JJJJ-MM-TT"},
                    "slot": {"type": "string", "enum": ["breakfast", "lunch", "dinner", "snack"], "description": "Tageszeit, nur wenn genannt oder klar"},
                    "servings": {"type": "integer", "minimum": 1, "maximum": 50, "description": "Personen. Neue Personenzahl"},
                    "set_ingredients": {
                    "type": "array", "maxItems": $MAX_ITEMS,
                    "description": "Zutaten, die dazukommen. Gibt es sie in der Mahlzeit schon, gilt die neue Menge",
                    "items": {
                      "type": "object",
                      "properties": {
                        "name": {"type": "string", "description": "Nur die Zutat auf Deutsch, möglichst allgemein, ohne Menge. Beispiel: Hackfleisch"},
                        "quantity": {"type": "number", "description": "Menge für die ganze Mahlzeit, nicht je Person"},
                        "unit": {"type": "string", "description": "Einheit wie bei add_items. Weglassen bei einfachen Anzahlen"},
                        "at_home": {"type": "boolean", "description": "true, wenn die Person sagt, dass sie die Zutat noch hat"}
                      },
                      "required": ["name"]
                    }
                  },
                    "remove_ingredients": {"type": "array", "maxItems": $MAX_ITEMS, "items": {"type": "string"}, "description": "Namen der Zutaten, die wegfallen"}
                  },
                  "required": ["name"]
                },
                "annotations": {"readOnlyHint": false, "destructiveHint": true, "idempotentHint": true, "openWorldHint": false}
              },
              {
                "name": "remove_meals",
                "title": "Mahlzeiten streichen",
                "description": "Streicht geplante Mahlzeiten. Was nur ihretwegen auf der Einkaufsliste steht, verschwindet dort auch. Gespeicherte Gerichte bleiben.",
                "inputSchema": {
                  "type": "object",
                  "properties": {
                    "meals": {
                      "type": "array", "minItems": 1, "maxItems": $MAX_MEALS,
                      "items": {"type": "object", "properties": {"name": {"type": "string"}, "day": {"type": "string", "description": "Tag als JJJJ-MM-TT, nötig, wenn sie mehrmals geplant ist"}}, "required": ["name"]}
                    }
                  },
                  "required": ["meals"]
                },
                "annotations": {"readOnlyHint": false, "destructiveHint": true, "idempotentHint": true, "openWorldHint": false}
              },
              {
                "name": "shop_meals",
                "title": "Zutaten einkaufen",
                "description": "Setzt die fehlenden Zutaten geplanter Mahlzeiten auf die Einkaufsliste, gleiche Zutaten einmal mit der Summe. Dafür nicht add_items nehmen, sonst fehlt der Hinweis, wofür eine Zutat gebraucht wird.",
                "inputSchema": {
                  "type": "object",
                  "properties": {
                    "from": {"type": "string", "description": "Erster Tag als JJJJ-MM-TT, sonst heute"},
                    "days": {"type": "integer", "minimum": 1, "maximum": 60, "description": "Anzahl Tage, sonst 7"},
                    "meals": {"type": "array", "maxItems": $MAX_MEALS, "items": {"type": "string"}, "description": "Nur diese Mahlzeiten, sonst alle im Zeitraum"},
                    "at_home": {"type": "array", "maxItems": $MAX_ITEMS, "items": {"type": "string"}, "description": "Zutaten, die noch zu Hause sind und nicht gekauft werden"}
                  }
                },
                "annotations": {"readOnlyHint": false, "destructiveHint": false, "idempotentHint": true, "openWorldHint": false}
              }
            ]
            """,
        )
    }
}
