# Hamstern für Android

Kotlin, Jetpack Compose, Room. Läuft vollständig ohne Server und spricht nur mit gekoppelten Handys
im eigenen WLAN und, wenn man will, mit dem eigenen Hamstern-Server.
Mindestens Android 8.0.

## Was schon geht

- Alles in ein Feld eintippen: Es kommt gleich in alle Läden, die es laut Sortiment führen (`data/Assortments.kt`).
  Unbekanntes landet in einem gemeinsamen Topf und wird von Hand verteilt
- Eine Liste pro Laden im Tab „Läden“, dazu eigene Listen für Anlässe, mit Schnelleingabe („2x Hafermilch“, „500g Mehl“) und Vorschlägen
- „Alle Artikel“ auf der Startseite zeigt alles Offene auf einmal, nach Kategorie, Laden oder Person gruppiert, sortierbar
  und filterbar (`domain/Overview.kt`, auf der Webseite `overview()` in `js/logic.js`)
- Rund 1.900 generische Produkte in drei Kategorie-Ebenen, eigene kommen beim Benutzen dazu
- Kategorie, Icon und Farbe für eigene Artikel, gleich beim Eintippen oder später am Artikel. Hamstern merkt sie sich
- Artikel mit Menge, Notiz, Ketten, „Nur dort kaufen“ und „Auf Wunsch von“
- Einkaufen: Kette oder Filiale wählen, nach Kategorie filtern. Was auf der Liste eines anderen Ladens steht, es hier
  laut früheren Einkäufen aber auch gibt, ist farbig markiert mit einsortiert
- Artikel per Wischen oder über die drei Punkte vor dem Namen zu anderen Läden und Anlässen verschieben
- Nach dem Einkauf den Kassenzettel fotografieren oder importieren (PDF oder Bild). So wächst pro Laden ein Sortiment mit
  Preisen; Preise lassen sich auch von Hand eintragen
- Voraussichtliche Kosten vor und während des Einkaufs
- Laufweg einer Filiale aufnehmen; danach ist die Liste so sortiert, wie man durch den Laden läuft.
  Reihenfolge, Zwischenstopps und ausgeblendete Bereiche lassen sich von Hand anpassen
- Barcode scannen und einmalig einem Produkt zuordnen (zxing-cpp, auf dem Gerät). Ein Produkt kann viele Barcodes haben,
  etwa von jeder Eigenmarke einen; am Artikel lassen sie sich ansehen, ergänzen und entfernen
- Listen mit anderen Handys im selben WLAN abgleichen (Koppeln per QR-Code) oder als Datei schicken, etwa mit Quick Share
- Ein Artikel kann in mehreren Läden stehen und ist nach einmal Abhaken überall erledigt
- „2 l Milch, 6 Eier“ trägt zwei Artikel ein; ein Widget zeigt Offenes und führt direkt zum Eingabefeld
- Geteilten Text übernehmen, etwa eine diktierte Liste von einem KI-Assistenten, mit Vorschau (`domain/SharedList.kt`)
- Link zu einem Online-Shop am Artikel, auch über das Teilen-Menü des Shops; Seiten werden nie abgerufen
- Vorlagen und Rezepte, umgerechnet auf die Personenzahl
- Gerichte-Planer: beliebig viele Mahlzeiten je Tag mit Zutaten. Gleiche Zutaten stehen einmal auf der Einkaufsliste, mit
  der Summe und dem Hinweis, wofür sie gebraucht werden. Antippen im Laden zeigt die Mengen je Mahlzeit und ändert sie
- Schlägt vor, was nach dem eigenen Rhythmus wieder fällig ist
- „Gab's nicht“ schiebt einen Artikel beim Einkaufen zum nächsten Laden
- Vergleicht die letzten Preise der Läden, auch pro Kilo oder Liter
- Zu zweit einkaufen mit gemeinsamem Wagen, danach abrechnen, wer wem etwas schuldet
- Sicherung als JSON speichern und einspielen, dazu täglich automatisch in Download/Hamstern (letzte sieben)

Zusatzfunktionen lassen sich unter Einstellungen > Funktionen einzeln oder gruppenweise abschalten (`data/Features.kt`).
Abschalten blendet nur aus und gilt pro Gerät, Daten werden nicht gelöscht.

Noch nicht gebaut: Abgleich im Hintergrund, Einladungen zu einzelnen Listen.

## Abgleich mit dem Server

`sync/ServerSync.kt` läuft, solange die App offen ist. Eigene Änderungen gehen nach etwa zwei Sekunden hinaus, fremde
kommen nach höchstens zehn Sekunden an, auch Artikel, die ein KI-Assistent einträgt. Ausgetauscht wird derselbe Export
wie im WLAN, dazu die eigenen privaten Listen (`Tables.forServer`), die dort nur das eigene Konto sieht. Verbunden wird nur
über HTTPS. Unter „Gemeinsamer Haushalt“ teilen sich mehrere Konten die Listen, eingeladen wird per QR-Code oder Link.

`ServerSyncTest` und `ServerFlowTest` sprechen mit einem echten Server und werden ohne ihn übersprungen:

```bash
HAMSTERN_TEST_SERVER=http://localhost:8080 ./gradlew testDebugUnitTest --tests '*Server*'
```

Anmelden geht mit Adresse, E-Mail und Passwort oder mit dem QR-Code, den die Webseite unter „App verbinden“ zeigt.
Er enthält die Adresse und einen Code, der fünf Minuten und nur einmal gilt, kein Passwort.

## Abgleich im WLAN

Solange die App offen ist, melden sich gekoppelte Geräte per mDNS (`NsdManager`), tauschen den JSON-Export aus und führen
ihn wie eine Sicherung zusammen. Der QR-Code enthält einen 256-Bit-Schlüssel; beide Seiten weisen sich damit aus, die
Daten sind mit AES-256-GCM verschlüsselt (`sync/Channel.kt`). Private Listen werden nie übertragen.

Bekannte Grenzen: Der Schlüssel gilt für alle gekoppelten Geräte zusammen. Wer eine geteilte Liste nachträglich auf
privat stellt, holt sie von den anderen Geräten nicht zurück. Ab targetSdk 37 braucht der Abgleich zusätzlich die
Berechtigung `ACCESS_LOCAL_NETWORK`.

Gemeinsam einkaufen läuft über denselben Abgleich. Beide Handys brauchen also dasselbe WLAN oder den Hotspot von einem
der beiden, und Hamstern muss auf beiden offen sein. Von überall geht es mit dem Server.

## Abrechnung

`domain/Settlement.kt` berechnet die Schulden bei jeder Anzeige neu aus Kassenzetteln, Preisen, Anteilen und Zahlungen,
gespeichert wird kein Kontostand. Artikel „auf Wunsch von“ zahlen diese Personen nach ihren Anteilen, alles andere alle zu
gleichen Teilen, die zu dem Zeitpunkt schon dabei waren. Artikel privater Listen zählen nicht.

## Kassenzettel

Alles läuft auf dem Gerät (`receipt/`, `domain/Receipt.kt`), Bild und Text werden nicht gespeichert.

1. Aus PDFs kommt der Text direkt (PdfBox-Android). Fotos und reine Bild-PDFs liest Tesseract mit deutschen Sprachdaten.
2. `parseReceipt` erkennt Artikel, Mengen, Rabatte, Pfand, Datum und Summe. Stimmt die Summe nicht, sagt die App das.
3. `matchReceipt` ordnet die Zeilen dem Einkauf zu: zuerst nach früher bestätigten Abkürzungen, dann nach Ähnlichkeit.
4. Man prüft das Ergebnis; erst dann werden Preise gespeichert.

Die Testzettel sind nachgebaut. Tesseract4Android kommt von jitpack.io, die Texterkennung selbst läuft nur auf einem
echten Gerät und nicht in den Tests.

## Bauen und testen

JDK 17 oder neuer und das Android-SDK (`ANDROID_HOME` oder `local.properties`).

```bash
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest    # Logik, Datenbank und ein ganzer Einkauf durch die Oberfläche
```

Die Test-APK enthält nur arm64, damit sie klein bleibt. Für einen Emulator: `./gradlew assembleDebug -Pabi=x86_64`.

Die Oberflächentests laufen ohne Emulator (Robolectric) und legen Screenshots in `app/build/screenshots` ab.
Unter Linux braucht der Build eine UTF-8-Umgebung (`LC_ALL=C.UTF-8`), weil Testnamen Umlaute enthalten.

Die CI hängt an jeden Pull Request eine installierbare APK. Sie ist mit `app/debug.keystore` signiert,
einem absichtlich öffentlichen Test-Schlüssel, damit sich neue Test-Versionen über alte installieren lassen.
Für eine richtige Veröffentlichung braucht es einen eigenen, geheimen Schlüssel.

## Aufbau

| Paket | Inhalt |
|---|---|
| `data` | Room-Tabellen, Repository, Startkatalog, Export und Import |
| `domain` | Reine Logik ohne Android: Einkaufsfilter, Laufweg, Texteingabe, Produktsuche |
| `receipt` | Kassenzettel lesen: PDF, Foto, Texterkennung |
| `sync` | Abgleich von Handy zu Handy und mit dem Server |
| `widget` | Widget für den Startbildschirm |
| `ui` | Compose-Bildschirme |

Das Datenbankschema ist mit dem Server abgestimmt, siehe [docs/schema](../docs/schema/README.md).

Icons: [Tabler Icons](https://tabler.io/icons) (MIT), umgewandelt mit `tools/tabler_to_vector.py`.
