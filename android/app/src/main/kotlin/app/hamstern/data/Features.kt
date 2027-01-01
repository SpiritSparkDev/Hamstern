package app.hamstern.data

enum class FeatureGroup(val title: String) {
    ENTRY("Eintippen und Planen"),
    SHOPPING("Einkaufen"),
    PRICES("Preise und Kosten"),
    TOGETHER("Gemeinsam"),
    DEVICE("Dieses Handy"),
}

/**
 * Zusatzfunktionen, die sich in den Einstellungen abschalten lassen. Abschalten blendet nur aus, gelöscht wird nichts.
 * Der Name jedes Eintrags wird gespeichert, deshalb nicht umbenennen.
 */
enum class Feature(val group: FeatureGroup, val title: String, val text: String, private val needsName: String? = null) {
    MULTI_ENTRY(FeatureGroup.ENTRY, "Mehreres auf einmal", "„2 l Milch, 6 Eier“ wird zu zwei Artikeln"),
    AUTO_SHOPS(FeatureGroup.ENTRY, "Gleich in alle Läden", "Neue Artikel kommen sofort in jeden Laden, der sie führt, statt unter „Noch zu verteilen“"),
    ALL_ITEMS(FeatureGroup.ENTRY, "Alle Artikel", "Zeigt alles, was du brauchst, in einer Liste zum Gruppieren, Sortieren und Filtern"),
    SHARED_LIST(FeatureGroup.ENTRY, "Listen aus anderen Apps", "Nimmt geteilten Text an, zum Beispiel eine diktierte Liste von einem KI-Assistenten"),
    LINKS(FeatureGroup.ENTRY, "Links zu Online-Shops", "Merkt sich am Artikel einen Link, zum Beispiel zu Amazon"),
    REGULAR(FeatureGroup.ENTRY, "Regelmäßiges vorschlagen", "Erinnert an das, was nach deinem Rhythmus wieder fällig ist"),
    TEMPLATES(FeatureGroup.ENTRY, "Vorlagen und Rezepte", "Legt alle Zutaten auf einmal auf die Liste, passend zur Personenzahl"),
    MEALS(FeatureGroup.ENTRY, "Gerichte-Planer", "Plant Mahlzeiten für jeden Tag und zeigt auf der Einkaufsliste, wofür du was brauchst"),
    OCCASIONS(FeatureGroup.ENTRY, "Listen für Anlässe", "Sammelt alles für eine Feier oder den Urlaub. Vorhandene Listen bleiben sichtbar"),
    BARCODE(FeatureGroup.ENTRY, "Barcode scannen", "Artikel mit der Kamera eintragen"),

    OTHER_SHOPS(FeatureGroup.SHOPPING, "Artikel anderer Läden", "Zeigt farbig, was für einen anderen Laden notiert ist, es hier aber auch gibt"),
    ROUTE(FeatureGroup.SHOPPING, "Laufweg", "Lernt den Weg durch die Filiale und sortiert danach"),
    NOT_FOUND(FeatureGroup.SHOPPING, "„Gab's nicht“", "Schiebt einen Artikel zu einem anderen Laden, wenn er ausverkauft ist"),

    PRICES(FeatureGroup.PRICES, "Preise und voraussichtliche Kosten", "Merkt sich Preise und schätzt, was der Einkauf kostet"),
    RECEIPTS(FeatureGroup.PRICES, "Kassenzettel einlesen", "Per Foto, Bild oder PDF, nur auf diesem Handy", "PRICES"),
    CHEAPEST(FeatureGroup.PRICES, "Günstigster Laden", "Vergleicht die letzten Preise, auch pro Kilo oder Liter", "PRICES"),

    REQUESTERS(FeatureGroup.TOGETHER, "Auf Wunsch von", "Hält fest, für wen ein Artikel ist"),
    SETTLEMENT(FeatureGroup.TOGETHER, "Abrechnung", "Rechnet aus, wer wem wie viel schuldet", "PRICES"),
    SERVER(FeatureGroup.TOGETHER, "Eigener Server", "Gleicht von überall ab und nimmt Artikel von Claude und anderen Assistenten an"),
    SYNC(FeatureGroup.TOGETHER, "Abgleich im WLAN", "Hält die Listen gekoppelter Handys gleich"),
    LIVE(FeatureGroup.TOGETHER, "Gemeinsam einkaufen", "Zeigt, wer gerade einkauft und was schon im Wagen liegt", "SYNC"),

    WIDGET(FeatureGroup.DEVICE, "Widget", "Offene Artikel auf dem Startbildschirm des Handys"),
    BACKUP(FeatureGroup.DEVICE, "Automatische Sicherung", "Speichert deine Daten täglich im Ordner Download/Hamstern"),
    ;

    /** Ohne diese Funktion ergibt diese hier keinen Sinn. */
    val needs: Feature? get() = needsName?.let(::valueOf)
}

/** Alles, was nicht abgeschaltet ist und dessen Grundlage nicht abgeschaltet ist. */
fun activeFeatures(off: Set<Feature>): Set<Feature> = Feature.entries.filterTo(mutableSetOf()) { it !in off && it.needs.let { n -> n == null || n !in off } }
