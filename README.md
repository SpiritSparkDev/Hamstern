# Hamstern

Geteilte Einkaufslisten für Android mit Ladenbezug: Artikel hängen an Ketten und Kategorien,
der Einkaufsmodus zeigt nur, was man im aktuellen Laden kaufen kann, und die App lernt den
Laufweg jeder Filiale. Alle Daten liegen auf dem eigenen Server, ohne Google-Dienste.

| Ordner | Inhalt |
|---|---|
| `server/` | Ktor-Server (Kotlin, JVM 21), PostgreSQL über Exposed + Flyway |
| `deploy/` | Docker Compose mit PostgreSQL und Caddy (automatisches HTTPS), Backup-Skript |
| `android/` | Android-App (Kotlin, Compose), läuft auch ganz ohne Server |
| `docs/schema/` | Gemeinsames Datenbankschema von App und Server |

## Was der Server kann

- Konten: Registrieren, Anmelden, Abmelden, Profil (Name, Profilfoto), Passwort ändern, Konto löschen
- Passwörter als Argon2id-Hash, Access-Token (JWT, 15 Min.) plus rotierendes Refresh-Token (60 Tage)
  mit Erkennung gestohlener Tokens
- App per QR-Code anmelden: Die Webseite zeigt ihn unter „App verbinden“, Adresse und Passwort muss man am Handy nicht eintippen
- Optionaler Registrierungscode, damit sich nur Familie und Freunde anmelden können
- Abgleich mit der App: gleiche Listen auf allen Handys, von überall
- Gemeinsamer Haushalt: mehrere Konten teilen sich die Listen, Einladung per QR-Code oder Link
- Private Listen gleichen sich nur mit dem eigenen Konto ab. Die anderen im Haushalt und Assistenten sehen sie nicht
- Webseite für den PC unter der eigenen Domain: eintragen, mit einem Klick auf Läden und Listen verteilen, nach Abteilungen sortiert abhaken, mit demselben Konto wie die App
- Neue Artikel ohne genannten Laden kommen von selbst in alle Läden, die sie laut Sortiment führen, egal ob über Webseite, App oder Assistent
- Gerichte-Planer auf Webseite und App: Mahlzeiten je Tag planen, Gerichte speichern, Zutaten mit einem Klick auf die Einkaufsliste. Dort steht, wofür jede Zutat gebraucht wird
- Sortiment je Laden auf der Webseite: nach Abteilungen, durchsuchbar, ein Tipp setzt das Produkt auf die Liste. Die Namen stammen
  aus einer einmaligen Durchsicht der Händler-Webseiten (Dezember 2026), ohne Marken, Preise und Mengen
- Anbindung für KI-Assistenten: „Setz Toast und Sahne auf die Einkaufsliste“ oder „Plan am Freitag Lasagne und kauf die Zutaten ein“ (MCP mit OAuth 2.1)
- Profilfotos werden neu kodiert (entfernt EXIF/GPS) und auf 512 px verkleinert
- Rate-Limit auf Anmelde-Endpunkten, Health-Check unter `/health`

API-Übersicht: [server/API.md](server/API.md)

## Auf dem eigenen Server starten

Voraussetzungen: Docker mit Compose-Plugin, Ports 80 und 443 frei, ein DNS-Eintrag (A/AAAA)
deiner Domain bzw. Subdomain auf den Server.

```bash
git clone https://github.com/SpiritSparkDev/Hamstern.git /opt/hamstern
cd /opt/hamstern/deploy
sudo ./setup.sh                       # fragt nach der Domain, erzeugt die Passwörter und startet alles
curl https://<deine-domain>/health    # {"status":"ok","database":"ok",...}
```

Caddy holt das Let's-Encrypt-Zertifikat beim ersten Aufruf selbst. Datenbank und Server sind von
außen nicht erreichbar, nur Caddy auf 80/443.

**Update:** `git pull && docker compose up -d --build` (Datenbank-Migrationen laufen beim Start automatisch).

**Backup:** `deploy/backup.sh` sichert Datenbank und Uploads nach `deploy/backups/` und hält 14 Tage vor.
Als täglicher Cronjob:

```
0 3 * * * cd /opt/hamstern/deploy && ./backup.sh >> backups/backup.log 2>&1
```

Wiederherstellen: `docker compose exec -T db pg_restore -U hamstern -d hamstern --clean < backups/db_<datum>.dump`

### Mit Portainer

[`deploy/docker-compose.portainer.yml`](deploy/docker-compose.portainer.yml) ist ein eigener Stack für Portainer, hinter Plesk oder
einem anderen Webserver, mit täglicher Sicherung. In Portainer: Stacks > Add stack, Name `hamstern`, „Git repository“, Compose path
`deploy/docker-compose.portainer.yml`, dazu die Umgebungsvariablen `DOMAIN`, `DB_PASSWORD`, `JWT_SECRET` (≥ 32 Zeichen) und
`REGISTRATION_CODE`. Hamstern läuft danach unter `127.0.0.1:8090`. Update: im Stack auf „Pull and redeploy“.

**Automatisch per Git-Push:** Im Stack „GitOps updates“ mit „Webhook“ einschalten und die Adresse auf GitHub unter Settings > Webhooks
als „Payload URL“ eintragen (nur das Ereignis „push“). Portainer baut neu, sobald sich der Zweig aus „Repository reference“ ändert.
Die Adresse ist geheim und gehört nicht ins Repository.

### Die Webseite anpassen

HTML, CSS und die Regeln (`js/logic.js`) liegen offen auf dem Server: bei Portainer unter `/opt/hamstern/web`, sonst in
`deploy/web`. Änderungen gelten nach dem Neuladen im Browser, ohne neues Image und ohne Neustart. Ein Update überschreibt nichts
Geändertes, sondern legt die neue Fassung als `….neu` daneben. Mehr dazu in der `LIESMICH.md` im selben Ordner. Datenbank,
Anmeldung, Abgleich und die Schnittstelle für Assistenten stecken im Server und brauchen einen Neubau.

### Mit Plesk oder einem anderen Webserver

Sind Port 80 und 443 schon vergeben, merkt `setup.sh` das und startet ohne Caddy (`docker-compose.proxy.yml`).
Hamstern ist dann nur auf dem Server selbst unter `127.0.0.1:8090` erreichbar.

- **Plesk:** Subdomain anlegen, Let's-Encrypt-Zertifikat ausstellen, dann unter „Docker-Proxy-Regeln“ eine Regel
  hinzufügen: URL leer, Container `hamstern-server-1`, Port 8080 -> 8090.
- **nginx:** Vorlage in `deploy/nginx-beispiel.conf`.

Zeigt ein eigener Proxy auf den Server, muss er auch `/mcp`, `/oauth/` und `/.well-known/` durchreichen und
`X-Forwarded-For` setzen. Dann `BEHIND_PROXY=true` lassen; ist der Server direkt erreichbar, muss es `false` sein.

## App und Assistenten verbinden

1. In der App unter Einstellungen > Server und Assistenten die Domain eintragen und ein Konto anlegen. Weitere Handys
   melden sich mit demselben Konto an.
2. Die Adresse für Assistenten ist `https://<deine-domain>/mcp`. Sie steht auch in der App zum Kopieren.

| Assistent | So geht es (Stand Dezember 2026) |
|---|---|
| Claude | Im Browser unter Connectors einen eigenen Connector („Add custom connector“) mit der Adresse anlegen. Geht in jedem Tarif, kostenlos mit einem Connector, und danach auch in der Handy-App. [Anleitung](https://support.claude.com/en/articles/11175166) |
| ChatGPT | Eigene Verbindungen, die etwas eintragen dürfen, gibt es nur in Business, Enterprise und Edu und nur im Browser. [Anleitung](https://help.openai.com/en/articles/12584461) |
| Gemini | Eigene Verbindungen gibt es bisher nur in den USA und auf Englisch. [Anleitung](https://support.google.com/gemini/answer/17209137) |

Für ChatGPT und Gemini bleibt sonst der Weg über „Teilen“ in der App des Assistenten und dann Hamstern.

Der Assistent öffnet eine Seite des eigenen Servers, auf der man mit E-Mail und Passwort zustimmt. Er sieht nur die
gemeinsamen Listen. Trennen geht jederzeit in der App. Eine Firewall muss Aufrufe der Assistenten durchlassen, Claude
kommt aus `160.79.104.0/21`.

## Zu zweit oder mit der Familie

1. Auf der Webseite unter „Haushalt“ oder in der App unter Einstellungen > Server und Assistenten auf „Jemanden einladen“ tippen.
2. Die andere Person scannt den QR-Code mit der Handykamera oder in der App, oder bekommt den Link geschickt. Sie legt sich
   ein eigenes Konto an (ohne Registrierungscode) und bestätigt.

Eine Einladung gilt sieben Tage und für eine Person, eine neue ersetzt die alte. Beim Beitreten kommen die bisherigen
gemeinsamen Listen beider Seiten zusammen. Wer den Haushalt verlässt, behält eine Kopie davon. Private Listen liegen unverschlüsselt in
der Datenbank: Wer den Server betreibt, könnte sie dort lesen.

## Lokal entwickeln

```bash
cd server
./gradlew test          # braucht Docker (Testcontainers) oder TEST_DATABASE_URL/_USER/_PASSWORD
DATABASE_URL=jdbc:postgresql://localhost:5432/hamstern DATABASE_USER=... DATABASE_PASSWORD=... \
JWT_SECRET=$(openssl rand -base64 48) WEB_DIR=src/main/resources/web ./gradlew run
node --test src/test/js/logic.test.mjs     # Regeln der Webseite
```

Mit diesem `WEB_DIR` gelten Änderungen an der Webseite direkt aus dem Quelltext. Sie rechnet im Browser und spricht dieselbe
Schnittstelle wie die App. Wer eine Regel ändert, ändert `web/js/logic.js` und `Repository.kt` in der App.

Umgebungsvariablen des Servers: `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD`, `JWT_SECRET` (≥ 32 Zeichen),
`PUBLIC_URL`, `REGISTRATION_CODE`, `DATA_DIR` (Uploads), `WEB_DIR` (Ordner der Webseite), `PORT`, `BEHIND_PROXY`, `ACCESS_TOKEN_MINUTES`, `REFRESH_TOKEN_DAYS`, `AUTH_ATTEMPTS_PER_MINUTE`.
