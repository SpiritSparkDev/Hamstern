# Datenbankschema

Die App speichert lokal in SQLite, der Server später in PostgreSQL, beide mit denselben Tabellen und Spalten.

| Datei | Zweck |
|---|---|
| `V2__listen_und_laeden.sql` | PostgreSQL-Schema, als nächste Flyway-Migration für den Server gedacht (V1 legt `app_user` und `refresh_token` an) |
| `import.sql` | Spielt einen JSON-Export der App in eine leere Datenbank ein |
| `check.sh` | Prüft Schema und Export gegen ein echtes PostgreSQL, läuft auch in der CI |

Die App-Seite steht in `android/app/src/main/kotlin/app/hamstern/data/Entities.kt`. Wer eine Seite ändert, ändert
beide; `check.sh` schlägt sonst fehl.

## Übertragung als JSON

„Sicherung speichern“ in der App schreibt alles, was der Server braucht:

```json
{
  "format": "hamstern-export",
  "version": 1,
  "exported_at": "2026-12-22T11:00:00Z",
  "me_id": "UUID der Person, der das Gerät gehört",
  "tables": { "person": [ ... ], "shopping_list": [ ... ], "item": [ ... ] }
}
```

Jeder Schlüssel unter `tables` ist ein Tabellenname, jedes Feld ein Spaltenname. Zeitpunkte sind ISO 8601 in UTC.
PostgreSQL liest das direkt mit `jsonb_populate_recordset`.

## Regeln für den Abgleich

- **IDs** sind UUIDs und entstehen auf dem Gerät. Startkategorien, Startketten und Katalogprodukte haben auf jedem
  Gerät dieselbe ID, weil sie aus dem Namen berechnet wird.
- **Konflikte:** Pro Zeile gewinnt das jüngste `updated_at`. Startdaten tragen ein festes altes Datum, jede echte
  Änderung schlägt sie also.
- **Löschen** setzt nur `deleted_at`, damit andere Geräte es mitbekommen.
- **Untertabellen** ohne `updated_at` (`item_chain`, `item_requester`, `chain_category`, `walk_event`, `layout_zone`, `template_item`)
  gehören zu ihrer Elternzeile und werden mit ihr zusammen ersetzt. `household_member` wird nur ergänzt.
- **Doppeltes zusammenlegen:** Bringen zwei Geräte je einen Haushalt, einen Topf oder eine gleichnamige Laden-Liste mit,
  bleibt der Haushalt mit der kleinsten ID und die älteste Liste. So kommen alle Geräte zum selben Ergebnis.

## Abweichungen vom Projektplan

- **`person` statt `user`** bei allen Verweisen. Ohne Server gibt es noch keine Konten, und auch später kauft man für
  Leute ohne Konto ein. `person.user_id` verknüpft beim ersten Anmelden mit `app_user`.
- **Keine Tabellen für gelernte Werte** (`zone_category`, `avg_position`, `seen_count`). Sie ergeben sich vollständig aus
  `walk` und `walk_event`. Die Reihenfolge entsteht aus paarweisen Vergleichen statt aus der mittleren Position, damit
  ein kurzer Einkauf im hinteren Teil des Ladens sie nicht verschiebt.
- **Zehnter Bereich „Vorräte und Gewürze“** für Mehl, Reis, Konserven und Saucen, dazu Tierbedarf, Elektronik und Kleidung.
- **`shopping_list.is_inbox`** kennzeichnet den gemeinsamen Topf, in den man zuerst alles eintippt. So hat jeder Artikel
  immer eine Liste, und der Topf wird wie jede Haushaltsliste geteilt.
- **`item.checked_chain_id`** hält fest, bei welcher Kette etwas gekauft wurde, auch ohne Filiale. Zusammen mit
  `item_chain` ergibt sich daraus, welche Produkte es wo gibt; eine eigene Tabelle dafür ist nicht nötig.
- **`receipt` und `price` statt `receipt`, `receipt_line` und `receipt_alias`.** Ein Preis entsteht vom Kassenzettel oder von
  Hand und ist in beiden Fällen dieselbe Zeile; `receipt_id` ist dann gesetzt oder leer. Gespeichert werden nur Zeilen, die
  einem Produkt zugeordnet sind. `price.raw_text` hält fest, wie das Produkt auf dem Zettel der Kette heißt, daraus ergibt
  sich der Alias. Das Sortiment einer Kette sind alle Produkte mit einem Preis oder einem Kauf dort. Bild und Volltext des
  Zettels werden nicht aufbewahrt.
- **Listen für Anlässe** sind gewöhnliche Listen ohne `default_chain_id`. Wo ein Artikel daraus gekauft wird, steht in
  `item_chain`.
- **`shopping_trip`** hält fest, wer gerade wo einkauft. Offene Einträge, die älter als vier Stunden sind, gelten als vergessen.
- **`template` und `template_item`** sind Vorlagen und Rezepte. Die drei Beispiele haben wie der Startkatalog feste IDs.
- **`payment` statt eines Kontostands.** Wer wem etwas schuldet, folgt aus `receipt` (`person_id` hat bezahlt, `other_cents`
  zählt für alle), `price`, `item_requester.share` und `payment`. Von Hand eingetragene Preise nach einem Einkauf bilden
  einen `receipt` mit `source = 'manual'`. Vor `household_member.joined_at` zahlt niemand mit.
- **Kein Eintrag für abgeschaltete Funktionen und Sicherungen.** Das sind Einstellungen des Geräts.
- `list_member` und `invite` gibt es nur auf dem Server.
