package app.hamstern.server.assistants

import io.ktor.util.escapeHTML

/** Die Seite, auf der man einem Assistenten den Zugriff erlaubt. */
fun consentPage(request: AuthorizationRequest, error: String?, email: String = ""): String {
    val name = request.client.name.escapeHTML()
    val hidden = listOfNotNull(
        "response_type" to "code",
        "client_id" to request.client.id.toString(),
        "redirect_uri" to request.redirectUri,
        "code_challenge" to request.challenge,
        "code_challenge_method" to "S256",
        request.state?.let { "state" to it },
    ).joinToString("\n") { (key, value) -> """<input type="hidden" name="$key" value="${value.escapeHTML()}">""" }
    val warning = if (request.isLocal) "<p class=\"error\">Der Zugriff geht an ein Programm auf diesem Rechner. Erlaube ihn nur, wenn du es gerade selbst gestartet hast.</p>" else ""
    return page(
        "$name verbinden",
        """
        <h1>$name mit Hamstern verbinden?</h1>
        <p>Der Assistent darf dann deine gemeinsamen Listen lesen, Artikel eintragen, offene Artikel entfernen und den Gerichte-Planer lesen und ändern. Private Listen sieht er nicht.</p>
        <p class="note">Weiter geht es bei <strong>${request.host.escapeHTML()}</strong>. Trennen kannst du die Verbindung jederzeit in der App unter Einstellungen, „Eigener Server“.</p>
        $warning
        <form method="post" action="/oauth/authorize">
        $hidden
        <label for="email">E-Mail</label>
        <input id="email" name="email" type="email" autocomplete="username" value="${email.escapeHTML()}" required${if (email.isEmpty()) " autofocus" else ""}>
        <label for="password">Passwort</label>
        <input id="password" name="password" type="password" autocomplete="current-password" required${if (email.isEmpty()) "" else " autofocus"}>
        ${error?.let { "<p class=\"error\" role=\"alert\">${it.escapeHTML()}</p>" }.orEmpty()}
        <button type="submit">Zugriff erlauben</button>
        </form>
        <p><a href="${request.redirect("error" to "access_denied").escapeHTML()}">Abbrechen</a></p>
        """.trimIndent(),
    )
}

fun errorPage(message: String): String = page("Hamstern", "<h1>Das hat nicht geklappt</h1><p>${message.escapeHTML()}</p>")

private fun page(title: String, body: String) = """
<!doctype html>
<html lang="de">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>$title</title>
<style>
:root { color-scheme: light dark; --bg: #fbf7ef; --fg: #2b2118; --soft: #6b5d4f; --line: #8c7d6d; --field: #fff; --main: #f2b23e; --on-main: #2b2118; --bad: #a3261b; }
@media (prefers-color-scheme: dark) { :root { --bg: #1b1713; --fg: #f1e8dc; --soft: #bdb0a1; --line: #8c7d6d; --field: #26211b; --bad: #ffb4a9; } }
* { box-sizing: border-box; }
body { margin: 0; padding: 32px 20px; background: var(--bg); color: var(--fg); font: 17px/1.5 system-ui, sans-serif; }
main { max-width: 420px; margin: 0 auto; }
h1 { font-size: 26px; line-height: 1.25; margin: 0 0 12px; overflow-wrap: anywhere; }
.note { color: var(--soft); font-size: 15px; }
.error { color: var(--bad); font-weight: 600; }
label { display: block; margin: 16px 0 6px; font-weight: 600; }
input { width: 100%; font: inherit; padding: 12px; border: 1px solid var(--line); border-radius: 10px; background: var(--field); color: inherit; }
button { width: 100%; margin: 24px 0 4px; padding: 14px; border: 0; border-radius: 12px; background: var(--main); color: var(--on-main); font: inherit; font-weight: 700; cursor: pointer; }
a { color: inherit; }
:focus-visible { outline: 3px solid var(--main); outline-offset: 2px; }
</style>
</head>
<body><main>
$body
</main></body>
</html>
""".trimStart()
