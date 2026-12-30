# Datenbankschema

Die App speichert lokal in SQLite, der Server in PostgreSQL, beide mit denselben Tabellen und Spalten. Nur der Server
hat zusätzlich überall `space_id`, dazu `owner_user_id` und `shared_once` an Listen und Artikeln.

| Datei | Zweck |
|---|---|
| [`V2__listen_und_laeden.sql`](../../server/src/main/resources/db/migration/V2__listen_und_laeden.sql) | PostgreSQL-Schema, eine Flyway-Migration des Servers |
| [`V4__gemeinsamer_haushalt.sql`](../../server/src/main/resources/db/migration/V4__gemeinsamer_haushalt.sql) | Einladungen und Eigentümer privater Listen, nur auf dem Server |
| [`V5__icon_und_farbe.sql`](../../server/src/main/resources/db/migration/V5__icon_und_farbe.sql) | Icon und Farbe an Artikel und Produkt |
| [`V6__gerichte_planer.sql`](../../server/src/main/resources/db/migration/V6__gerichte_planer.sql) | Geplante Mahlzeiten und ihre Zutaten |
| `import.sql` | Spielt einen JSON-Export der App in eine leere Datenbank ein, nur für die Prüfung |
| `check.sh` | Prüft Schema und Export gegen ein echtes PostgreSQL, läuft auch in der CI |

Die App-Seite steht in `android/app/src/main/kotlin/app/hamstern/data/Entities.kt`. Wer eine Seite ändert, ändert
beide und dazu `server/.../sync/SyncTables.kt`; `check.sh` schlägt sonst fehl.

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

Beim Abgleich (`POST /api/v1/sync`) schickt die App dasselbe Format und bekommt den gemeinsamen Stand so zurück. Mit
`"personal": true` sind die eigenen privaten Listen dabei. An andere Handys gehen sie nie.

## Trennung auf dem Server

Startkategorien, Startketten und Katalogprodukte haben auf jedem Gerät dieselbe ID, und jeder Haushalt darf sie ändern.
Deshalb gehört auf dem Server jede Zeile zu einem `space`, und `space_id` steckt in jedem Schlüssel und jedem Verweis.
`space_member` verbindet ein Konto mit seinem `space`. Mehrere Konten im selben `space` sind ein gemeinsamer Haushalt. `space.revision` zählt jede Änderung.

## Regeln für den Abgleich

- **IDs** sind UUIDs und entstehen auf dem Gerät. Startkategorien, Startketten und Katalogprodukte haben auf jedem
  Gerät dieselbe ID, weil sie aus dem Namen berechnet wird.
- **Konflikte:** Pro Zeile gewinnt das jüngste `updated_at`. Startdaten tragen ein festes altes Datum, jede echte
  Änderung schlägt sie also.
- **Löschen** setzt nur `deleted_at`, damit andere Geräte es mitbekommen.
- **Untertabellen** ohne `updated_at` (`item_chain`, `item_requester`, `chain_category`, `walk_event`, `layout_zone`, `template_item`, `meal_item`)
  gehören zu ihrer Elternzeile und werden mit ihr zusammen ersetzt. `household_member` wird nur ergänzt.
- **Lose Verweise** (SQLite erzwingt sie nicht) leert der Server, oder er lässt die Zeile weg, wenn sie ohne das Ziel
  keinen Sinn ergibt.
- **Fehlende Felder** `icon` und `color` lässt der Server, wie sie sind. So nimmt eine ältere App, die sie nicht kennt, einem
  Artikel nicht sein Aussehen.
- **Private Listen** gehören auf dem Server einem Konto (`owner_user_id`), nicht einer Person, denn welche Person man ist, behauptet
  das Gerät. Private Artikel verweisen nur auf Produkte, die ohnehin geteilt sind.
- **Gemeinsames wird privat:** Die anderen Geräte bekommen dafür eine gelöschte Zeile ohne Namen, gemerkt über `shared_once`.
- **Private Vorlagen** bleiben auf dem Handy. Kommen doch welche an, verwirft sie der Server.
- **Doppeltes zusammenlegen:** Bringen zwei Geräte je einen Haushalt, einen Topf oder eine gleichnamige Laden-Liste mit,
  bleibt der Haushalt mit der kleinsten ID und die älteste Liste. So kommen alle Geräte zum selben Ergebnis.

## Abweichungen vom Projektplan

- **`person` statt `user`** bei allen Verweisen. Ohne Server gibt es noch keine Konten, und auch später kauft man für
  Leute ohne Konto ein. Welche Person zu welchem Konto gehört, steht in `space_member`; `person.user_id` bleibt leer.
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
- **`meal` und `meal_item`** sind geplante Mahlzeiten je Tag. Gespeicherte Gerichte zum Wiederverwenden sind Vorlagen.
  `meal_item.item_id` zeigt auf den Artikel der Einkaufsliste, mehrere Zutaten dürfen auf denselben zeigen. Daraus ergibt
  sich, wofür er gebraucht wird. Der Verweis steht an der Zutat, damit eine ältere App ihn beim Ändern des Artikels nicht löscht.
- **`payment` statt eines Kontostands.** Wer wem etwas schuldet, folgt aus `receipt` (`person_id` hat bezahlt, `other_cents`
  zählt für alle), `price`, `item_requester.share` und `payment`. Von Hand eingetragene Preise nach einem Einkauf bilden
  einen `receipt` mit `source = 'manual'`. Vor `household_member.joined_at` zahlt niemand mit.
- **Kein Eintrag für abgeschaltete Funktionen und Sicherungen.** Das sind Einstellungen des Geräts.
- `list_member` für Einladungen zu einzelnen Listen (Party) kommt in einer späteren Migration.
