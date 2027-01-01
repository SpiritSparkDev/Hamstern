# API v1

Basis: `https://<domain>/api/v1`. JSON, Fehler immer als `{"error": "<code>", "message": "<Text>"}`.
Geschützte Endpunkte brauchen `Authorization: Bearer <accessToken>`.

## Anmeldung

| Methode | Pfad | Body | Antwort |
|---|---|---|---|
| POST | `/auth/register` | `name`, `email`, `password` (≥ 10 Zeichen), `registrationCode`? oder `inviteCode`? | 201 `TokenResponse` |
| POST | `/auth/login` | `email`, `password` | 200 `TokenResponse` |
| POST | `/auth/code` | `code` aus dem QR-Code der Webseite | 200 `TokenResponse`, 401 `invalid_login_code` |
| POST | `/auth/refresh` | `refreshToken` | 200 `TokenResponse` (neues Refresh-Token, altes wird ungültig) |
| POST | `/auth/logout` | `refreshToken` | 204 |

`TokenResponse`: `accessToken`, `refreshToken`, `expiresIn` (Sekunden), `user`.

Die App speichert das Refresh-Token und holt sich vor Ablauf des Access-Tokens (oder nach einer 401)
ein neues Paar. Kam die Antwort nicht an, darf sie das alte Refresh-Token noch einmal schicken,
solange das neue unbenutzt ist. Sonst (`refresh_token_reused`) gilt es als gestohlen: Alle Sitzungen des Kontos sind
beendet und die App muss neu anmelden.

Rate-Limit: 10 Anfragen pro Minute und IP auf register/login/code/refresh (429 `rate_limited`).

## Eigenes Konto (angemeldet)

| Methode | Pfad | Body | Antwort |
|---|---|---|---|
| GET | `/me` | | `User` |
| PATCH | `/me` | `name` | `User` |
| POST | `/me/password` | `currentPassword`, `newPassword` | 204, beendet alle Sitzungen und trennt alle Assistenten |
| PUT | `/me/avatar` | Bilddaten (JPEG/PNG, ≤ 5 MB) als Body | `User` |
| DELETE | `/me/avatar` | | 204 |
| DELETE | `/me` | `password` | 204, löscht Konto, Profilfoto und private Listen, die gemeinsamen erst mit dem letzten Konto des Haushalts |
| GET | `/users/{id}/avatar` | | JPEG |

`User`: `id`, `name`, `email`, `hasAvatar`, `createdAt`.

## App per QR-Code anmelden (angemeldet)

| Methode | Pfad | Antwort |
|---|---|---|
| POST | `/login-code` | 201 `text` (Inhalt des QR-Codes), `qr` (fertig als SVG), `expiresIn` (Sekunden) |
| GET | `/login-code` | `state`: `open`, `used` oder `none` |
| DELETE | `/login-code` | 204, der Code gilt nicht mehr |

`text` ist `hamstern:login:1:<code>:<PUBLIC_URL>`. Die App schickt `code` an `/auth/code` dieser Adresse. Pro Konto gilt
nur der neueste Code, fünf Minuten lang und nur einmal. Ein neues Passwort macht ihn ungültig.

## Gemeinsamer Haushalt (angemeldet)

| Methode | Pfad | Body | Antwort |
|---|---|---|---|
| GET | `/household` | | `members`: `name`, `me` |
| POST | `/household/invite` | | 201 `url` (Link, steckt auch im QR-Code), `qr` (SVG), `expiresAt` |
| DELETE | `/household/invite` | | 204, die offene Einladung gilt nicht mehr |
| POST | `/household/invite/check` | `code` | `from`, `members` (Namen), 404 `invalid_invite`, 409 `already_member` |
| POST | `/household/join` | `code` | `members` |
| POST | `/household/leave` | | `members`, 409 `not_shared` |

`url` ist `<PUBLIC_URL>/#einladung=<code>`. Der Code gilt sieben Tage und einmal; pro Haushalt gilt nur der neueste. Als `inviteCode`
beim Registrieren ersetzt er den Registrierungscode, beigetreten wird trotzdem erst mit `/household/join`. Beitreten nimmt die
bisherigen Listen mit, Verlassen eine Kopie der gemeinsamen. Danach zählt eine höhere `revision`, daran merken es alle Geräte.

## Abgleich (angemeldet)

| Methode | Pfad | Body | Antwort |
|---|---|---|---|
| POST | `/sync` | JSON-Export der App (≤ 10 MB) | gemeinsamer Stand im selben Format, dazu `revision` und `me_id` (Person zu diesem Konto, fehlt vor dem ersten Abgleich mit einer App) |
| GET | `/sync/revision` | | `{"revision": 42}`, 0 vor dem ersten Abgleich |

Format und Regeln stehen in [docs/schema](../docs/schema/README.md). Ein Aufruf reicht: Der Server führt die Daten
zusammen und schickt alles zurück, die App übernimmt es nach denselben Regeln. Solange sie offen ist, fragt sie alle
zehn Sekunden nach `revision` und gleicht nur ab, wenn sich die Zahl geändert hat.

Mit `"personal": true` neben `tables` gehen auch private Listen hin und zurück, sichtbar nur für das eigene Konto. Ohne
(Apps bis 0.9) nimmt der Server keine an und schickt keine.

## Assistenten verwalten (angemeldet)

| Methode | Pfad | Antwort |
|---|---|---|
| GET | `/assistants` | `url` (Adresse für den Assistenten), `assistants`: `id`, `name`, `connectedAt`, `lastUsedAt`? |
| DELETE | `/assistants/{id}` | 204, der Zugriff endet sofort |

## Schnittstelle für Assistenten

Nicht unter `/api/v1`, sondern direkt unter der Domain. Assistenten finden alles über die ersten beiden Adressen selbst.

| Pfad | Zweck |
|---|---|
| `/.well-known/oauth-protected-resource/mcp`, `/.well-known/oauth-authorization-server` | Beschreibung (RFC 9728, RFC 8414) |
| `/oauth/register` | Assistent meldet sich an (RFC 7591). Erlaubt sind nur Rücksprünge zu Claude, ChatGPT, Gemini und zum eigenen Rechner |
| `/oauth/authorize` | Seite, auf der man mit E-Mail und Passwort zustimmt |
| `/oauth/token` | Code oder Refresh-Token gegen Tokens tauschen, PKCE (S256) ist Pflicht |
| `/mcp` | Model Context Protocol über POST, Fassungen 2026-07-28, 2025-11-25, 2025-06-18 und 2025-03-26 |

Werkzeuge: `add_items` (Artikel eintragen, ohne Laden in alle Läden, die ihn führen, Unbekanntes unter „Noch zu verteilen“), `show_lists`, `remove_items`.
Für den Gerichte-Planer: `show_meals` (Plan und gespeicherte Gerichte), `plan_meals`, `change_meal`, `remove_meals` und `shop_meals`
(fehlende Zutaten auf die Einkaufsliste, gleiche einmal mit der Summe). Private Listen sehen Assistenten nicht. Ein Token für Assistenten gilt nur für `/mcp`, eines der App nur für `/api/v1`.
Access-Tokens gelten eine Stunde. Rate-Limit: 120 Anfragen pro Minute und IP, für die Zustimmung 10.

## Fehlercodes

`bad_request`, `invalid_name`, `invalid_email`, `weak_password`, `email_taken`,
`invalid_registration_code`, `invalid_credentials`, `invalid_login_code`, `unauthorized`, `invalid_refresh_token`,
`refresh_token_expired`, `refresh_token_reused`, `invalid_image`, `image_too_large`,
`invalid_export`, `unsupported_version`, `invalid_data`, `too_large`, `forbidden_origin`,
`invalid_invite`, `already_member`, `not_shared`, `rate_limited`, `not_found`, `internal`.
