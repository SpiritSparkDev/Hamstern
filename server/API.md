# API v1

Basis: `https://<domain>/api/v1`. JSON, Fehler immer als `{"error": "<code>", "message": "<Text>"}`.
Geschützte Endpunkte brauchen `Authorization: Bearer <accessToken>`.

## Anmeldung

| Methode | Pfad | Body | Antwort |
|---|---|---|---|
| POST | `/auth/register` | `name`, `email`, `password` (≥ 10 Zeichen), `registrationCode`? | 201 `TokenResponse` |
| POST | `/auth/login` | `email`, `password` | 200 `TokenResponse` |
| POST | `/auth/refresh` | `refreshToken` | 200 `TokenResponse` (neues Refresh-Token, altes wird ungültig) |
| POST | `/auth/logout` | `refreshToken` | 204 |

`TokenResponse`: `accessToken`, `refreshToken`, `expiresIn` (Sekunden), `user`.

Die App speichert das Refresh-Token und holt sich vor Ablauf des Access-Tokens (oder nach einer 401)
ein neues Paar. Wird ein bereits benutztes Refresh-Token erneut geschickt (`refresh_token_reused`),
sind alle Sitzungen des Kontos beendet und die App muss neu anmelden.

Rate-Limit: 10 Anfragen pro Minute und IP auf register/login/refresh (429 `rate_limited`).

## Eigenes Konto (angemeldet)

| Methode | Pfad | Body | Antwort |
|---|---|---|---|
| GET | `/me` | | `User` |
| PATCH | `/me` | `name` | `User` |
| POST | `/me/password` | `currentPassword`, `newPassword` | 204, beendet alle Sitzungen |
| PUT | `/me/avatar` | Bilddaten (JPEG/PNG, ≤ 5 MB) als Body | `User` |
| DELETE | `/me/avatar` | | 204 |
| DELETE | `/me` | `password` | 204, löscht Konto und Profilfoto |
| GET | `/users/{id}/avatar` | | JPEG |

`User`: `id`, `name`, `email`, `hasAvatar`, `createdAt`.

## Fehlercodes

`bad_request`, `invalid_name`, `invalid_email`, `weak_password`, `email_taken`,
`invalid_registration_code`, `invalid_credentials`, `unauthorized`, `invalid_refresh_token`,
`refresh_token_expired`, `refresh_token_reused`, `invalid_image`, `image_too_large`,
`rate_limited`, `not_found`, `internal`.
