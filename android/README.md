# Hamstern für Android

Kotlin, Jetpack Compose, Room. Läuft vollständig ohne Server und spricht nur mit gekoppelten Handys
im eigenen WLAN.
Mindestens Android 8.0.

## Was schon geht

- Erst alles in einen gemeinsamen Topf eintippen, danach auf Läden und Listen verteilen
- Eine Liste pro Laden, dazu auf Wunsch eigene, mit Schnelleingabe („2x Hafermilch“, „500g Mehl“) und Vorschlägen
- Rund 380 generische Produkte in drei Kategorie-Ebenen, eigene kommen beim Benutzen dazu
- Artikel mit Menge, Notiz, Ketten, „Nur dort kaufen“ und „Auf Wunsch von“
- Einkaufen: Kette oder Filiale wählen, nach Kategorie filtern. Was auf der Liste eines anderen Ladens steht, es hier
  laut früheren Einkäufen aber auch gibt, ist farbig markiert mit einsortiert
- Laufweg einer Filiale aufnehmen; danach ist die Liste so sortiert, wie man durch den Laden läuft.
  Reihenfolge, Zwischenstopps und ausgeblendete Bereiche lassen sich von Hand anpassen
- Barcode scannen und einmalig einem Produkt zuordnen (zxing-cpp, auf dem Gerät)
- Listen mit anderen Handys im selben WLAN abgleichen (Koppeln per QR-Code) oder als Datei schicken, etwa mit Quick Share
- Sicherung als JSON speichern und einspielen

Mit dem Server kommen: Konten, Abgleich von überall und im Hintergrund, Einladungen zu einzelnen Listen.

## Abgleich im WLAN

Solange die App offen ist, melden sich gekoppelte Geräte per mDNS (`NsdManager`), tauschen den JSON-Export aus und führen
ihn wie eine Sicherung zusammen. Der QR-Code enthält einen 256-Bit-Schlüssel; beide Seiten weisen sich damit aus, die
Daten sind mit AES-256-GCM verschlüsselt (`sync/Channel.kt`). Private Listen werden nie übertragen.

Bekannte Grenzen: Der Schlüssel gilt für alle gekoppelten Geräte zusammen. Wer eine geteilte Liste nachträglich auf
privat stellt, holt sie von den anderen Geräten nicht zurück. Ab targetSdk 37 braucht der Abgleich zusätzlich die
Berechtigung `ACCESS_LOCAL_NETWORK`.

## Bauen und testen

JDK 17 oder neuer und das Android-SDK (`ANDROID_HOME` oder `local.properties`).

```bash
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest    # Logik, Datenbank und ein ganzer Einkauf durch die Oberfläche
```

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
| `sync` | Abgleich von Handy zu Handy |
| `ui` | Compose-Bildschirme |

Das Datenbankschema ist mit dem Server abgestimmt, siehe [docs/schema](../docs/schema/README.md).

Icons: [Tabler Icons](https://tabler.io/icons) (MIT), umgewandelt mit `tools/tabler_to_vector.py`.
