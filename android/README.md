# Hamstern für Android

Kotlin, Jetpack Compose, Room. Läuft vollständig ohne Server und ohne Internet-Berechtigung.
Mindestens Android 8.0.

## Was schon geht

- Erst alles in einen gemeinsamen Topf eintippen, danach auf Läden und Listen verteilen
- Listen, auf Wunsch fest für eine Kette, mit Schnelleingabe („2x Hafermilch“, „500g Mehl“) und Vorschlägen
- Rund 380 generische Produkte in drei Kategorie-Ebenen, eigene kommen beim Benutzen dazu
- Artikel mit Menge, Notiz, Ketten, „Nur dort kaufen“ und „Auf Wunsch von“
- Einkaufsmodus: Kette oder Filiale wählen, nach Kategorie filtern, Artikel aus allen Listen zusammengeführt
- Laufweg einer Filiale aufnehmen; danach ist die Liste so sortiert, wie man durch den Laden läuft.
  Reihenfolge, Zwischenstopps und ausgeblendete Bereiche lassen sich von Hand anpassen
- Barcode scannen und einmalig einem Produkt zuordnen (zxing-cpp, auf dem Gerät)
- Sicherung als JSON speichern und einspielen

Mit dem Server kommen: Konten, gemeinsame Listen auf mehreren Geräten, QR-Einladungen, Echtzeit-Abgleich.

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
| `ui` | Compose-Bildschirme |

Das Datenbankschema ist mit dem Server abgestimmt, siehe [docs/schema](../docs/schema/README.md).

Icons: [Tabler Icons](https://tabler.io/icons) (MIT), umgewandelt mit `tools/tabler_to_vector.py`.
