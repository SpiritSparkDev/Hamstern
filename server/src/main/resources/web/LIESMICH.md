# Die Webseite von Hamstern

Diese Dateien gelten sofort: ändern, speichern, im Browser neu laden. Kein Neubau und kein Neustart nötig.

| Datei | Inhalt |
|---|---|
| `index.html` | Gerüst der Seite |
| `css/hamstern.css` | Aussehen, Farben stehen ganz oben |
| `js/logic.js` | Regeln: eintragen, verteilen, abhaken, ändern |
| `js/meals.js`, `js/planner.js` | Gerichte-Planer: Regeln und Oberfläche |
| `js/text.js` | Versteht Eingaben wie „2 l Milch“, sucht Produkte |
| `js/app.js`, `js/parts.js`, `js/dom.js` | Oberfläche: Übersicht, alle Artikel, Listen, Seitenleiste, Fenster |
| `js/looks.js` | Icons und Farben zur Auswahl für einen Artikel |
| `js/household.js` | Gemeinsamer Haushalt: einladen, beitreten, verlassen |
| `js/connect.js` | QR-Code, mit dem sich die App anmeldet |
| `js/sync.js` | Anmeldung und Abgleich mit dem Server |
| `catalog.json` | Startkatalog: Kategorien, Läden und rund 2.200 Produkte |
| `sortiment.json` | Was es in welchem Laden gibt. `found` steht auf seiner Webseite, `assumed` ist angenommen, `note` erscheint über der Liste. Danach verteilen sich neue Artikel. `aliases` sind andere Wörter für Produkte (Klopapier) |
| `img/` | Hamster und Symbole |

- **Zurück zum Original:** Datei löschen. Es gilt sofort die mitgelieferte Fassung, nach einem Neustart liegt sie wieder hier.
- **Nach einem Update** werden nur Dateien erneuert, die du nicht geändert hast. Neben deinen eigenen liegt die neue
  Fassung als `….neu`. Bring beide zusammen, denn die Dateien greifen ineinander. Danach kannst du sie löschen.
- **Nichts Fremdes:** Der Browser lädt aus Sicherheitsgründen nur Dateien aus diesem Ordner, also keine Skripte oder
  Schriften von anderswo und kein `style="…"` im HTML.
- Die App hat ihre eigene Fassung der Regeln. Eine Änderung hier ändert die App nicht.
