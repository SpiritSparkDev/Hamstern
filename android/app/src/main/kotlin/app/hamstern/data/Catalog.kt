package app.hamstern.data

import app.hamstern.domain.normalize
import app.hamstern.domain.parseEntry
import java.time.Instant
import java.util.UUID

/**
 * Startdaten: Kategorien in drei Ebenen, die fünf Startketten und generische Produkte.
 *
 * Die IDs entstehen aus dem Namen und sind damit auf jedem Gerät und dem Server gleich.
 * Bestehende Namen deshalb nicht umbenennen (das ergäbe eine neue Zeile), nur ergänzen.
 */
object Catalog {
    /** Fester Zeitpunkt, damit jede spätere Änderung gegen die Startdaten gewinnt. */
    private val EPOCH: Instant = Instant.parse("2026-01-01T00:00:00Z")

    fun stableId(kind: String, name: String): String =
        UUID.nameUUIDFromBytes("hamstern:$kind:${normalize(name).replace(' ', '-')}".toByteArray()).toString()

    fun categoryId(name: String) = stableId("category", name)
    fun chainId(name: String) = stableId("chain", name)

    /** Drei Beispiele zum Loslegen, für vier Personen. Sie lassen sich ändern und löschen. */
    val templates: List<Pair<Template, List<TemplateItem>>> by lazy {
        listOf(
            "Grillabend" to "8 Bratwurst; 4 Grillkäse; 1 Baguette; 1 kg Kartoffeln; 1 Kopfsalat; 500 g Tomaten; 1 Gurke; Grillsauce; Ketchup; Grillkohle; 8 Flaschen Bier; 2 l Limonade",
            "Pfannkuchen" to "500 g Mehl; 1 l Milch; 6 Eier; Salz; Butter; Marmelade",
            "Spaghetti Bolognese" to "500 g Spaghetti; 500 g Hackfleisch; 2 Dosen Gehackte Tomaten; 2 Zwiebeln; 2 Möhren; Knoblauch; Tomatenmark; 100 g Parmesan",
        ).map { (name, rows) ->
            val id = stableId("template", name)
            Template(id, name, servings = 4, createdBy = null, updatedAt = EPOCH) to
                rows.split("; ").mapIndexed { i, row -> parseEntry(row).let { TemplateItem(id, i, it.name, it.quantity, it.unit) } }
        }
    }

    // "# grob | icon", "## mittel | icon", "- fein | icon: Produkte"
    private val SOURCE = """
        # Nahrungsmittel | basket
        ## Obst und Gemüse | apple
        - Obst | apple: Äpfel, Bananen, Birnen, Orangen, Mandarinen, Zitronen, Limetten, Grapefruit, Weintrauben, Kiwis, Ananas, Mango, Melone, Pfirsiche, Nektarinen, Pflaumen, Aprikosen, Kirschen, Granatapfel
        - Beeren | apple: Erdbeeren, Himbeeren, Heidelbeeren, Brombeeren, Johannisbeeren
        - Gemüse | carrot: Tomaten, Gurke, Paprika, Möhren, Zucchini, Aubergine, Brokkoli, Blumenkohl, Kohlrabi, Weißkohl, Rotkohl, Rosenkohl, Wirsing, Spargel, Sellerie, Fenchel, Radieschen, Rettich, Rote Bete, Kürbis, Mais, Avocado, Champignons, Pilze, Bohnen, Lauch
        - Kartoffeln und Zwiebeln | plant-2: Kartoffeln, Süßkartoffeln, Zwiebeln, Rote Zwiebeln, Frühlingszwiebeln, Knoblauch, Ingwer
        - Salat und Kräuter | leaf: Kopfsalat, Eisbergsalat, Feldsalat, Rucola, Spinat, Salatmischung, Petersilie, Schnittlauch, Basilikum, Dill, Koriander, Minze, Suppengrün
        ## Backwaren und Frühstück | bread
        - Brot | bread: Brot, Vollkornbrot, Toastbrot, Baguette, Knäckebrot, Fladenbrot, Wraps
        - Brötchen und Gebäck | bread: Brötchen, Aufbackbrötchen, Brezeln, Croissants, Burgerbrötchen, Kuchen, Donuts
        - Müsli und Getreide | bowl-spoon: Müsli, Haferflocken, Cornflakes, Granola, Grieß
        - Aufstriche | tools-kitchen-2: Marmelade, Honig, Schokocreme, Erdnussbutter, Vegetarischer Aufstrich
        ## Teigwaren | wheat
        - Nudeln | wheat: Nudeln, Spaghetti, Penne, Fusilli, Lasagneplatten, Suppennudeln, Spätzle, Gnocchi, Tortellini, Asianudeln
        - Teig | wheat: Blätterteig, Pizzateig, Hefeteig, Mürbeteig
        ## Fleisch und Fisch | meat
        - Huhn | meat: Hähnchenbrust, Hähnchenschenkel, Ganzes Hähnchen, Putenbrust
        - Rind | meat: Rinderhackfleisch, Rindersteak, Rinderbraten, Gulasch, Rouladen
        - Schwein | pig: Schnitzel, Schweinebraten, Hackfleisch, Kotelett, Speck, Kassler
        - Wurst und Aufschnitt | sausage: Salami, Kochschinken, Rohschinken, Wurst, Bratwurst, Wiener Würstchen, Leberwurst, Fleischwurst, Aufschnitt
        - Fisch | fish: Lachs, Räucherlachs, Forelle, Fischfilet, Garnelen, Hering
        ## Kühlregal und Molkereiprodukte | milk
        - Milch und Sahne | milk: Milch, H-Milch, Laktosefreie Milch, Buttermilch, Sahne, Schmand, Crème fraîche, Saure Sahne, Kondensmilch, Kakao gekühlt
        - Joghurt und Quark | bowl-spoon: Joghurt, Naturjoghurt, Skyr, Quark, Pudding, Milchreis
        - Käse | cheese: Käse, Gouda, Scheibenkäse, Reibekäse, Frischkäse, Mozzarella, Feta, Parmesan, Camembert, Hüttenkäse, Grillkäse
        - Butter und Eier | egg: Butter, Margarine, Eier
        - Vegane Alternativen | leaf: Hafermilch, Sojamilch, Mandelmilch, Tofu, Hummus, Veganer Aufschnitt
        ## Tiefkühlprodukte | snowflake
        - Tiefkühlgemüse und Obst | snowflake: Tiefkühlgemüse, Tiefkühlspinat, Tiefkühlerbsen, Tiefkühlbeeren, Tiefkühlkräuter
        - Tiefkühlgerichte | pizza: Tiefkühlpizza, Pommes, Kroketten, Fischstäbchen, Tiefkühlfisch, Chicken Nuggets, Tiefkühlbrötchen, Tiefkühllasagne
        - Eis | ice-cream: Eis, Eiswürfel
        ## Vorräte und Gewürze | soup
        - Konserven | soup: Gehackte Tomaten, Passierte Tomaten, Tomatenmark, Mais in der Dose, Kidneybohnen, Kichererbsen, Linsen, Erbsen, Thunfisch, Gewürzgurken, Oliven, Sauerkraut, Kokosmilch, Suppe, Brühe
        - Reis und Hülsenfrüchte | bowl-spoon: Reis, Risottoreis, Couscous, Bulgur, Quinoa, Rote Linsen
        - Backzutaten | cake: Mehl, Zucker, Puderzucker, Brauner Zucker, Backpulver, Hefe, Vanillezucker, Speisestärke, Kuvertüre, Gemahlene Mandeln, Rosinen, Paniermehl
        - Öl und Essig | droplet: Olivenöl, Sonnenblumenöl, Rapsöl, Essig, Balsamico
        - Gewürze | pepper: Salz, Pfeffer, Paprikapulver, Curry, Zimt, Oregano, Kreuzkümmel, Muskat, Chili
        - Saucen | bottle: Ketchup, Mayonnaise, Senf, Sojasauce, Pesto, Tomatensauce, Grillsauce, Salatdressing
        ## Getränke | bottle
        - Wasser | droplet: Wasser, Mineralwasser, Stilles Wasser
        - Saft und Limonade | glass-full: Saft, Apfelsaft, Orangensaft, Cola, Limonade, Eistee, Energydrink, Sirup, Schorle
        - Kaffee und Tee | coffee: Kaffee, Kaffeebohnen, Kaffeepads, Espresso, Tee, Früchtetee, Kakao, Filtertüten
        - Bier, Wein und Spirituosen | beer: Bier, Alkoholfreies Bier, Radler, Weißwein, Rotwein, Sekt, Spirituosen
        ## Snacks | cookie
        - Süßigkeiten | candy: Schokolade, Gummibärchen, Bonbons, Kaugummi, Schokoriegel, Pralinen
        - Kekse und Riegel | cookie: Kekse, Müsliriegel, Waffeln, Reiswaffeln, Lebkuchen
        - Salziges und Nüsse | cookie: Chips, Salzstangen, Cracker, Popcorn, Nüsse, Erdnüsse, Cashews, Mandeln, Studentenfutter
        # Nicht-Nahrungsmittel | package
        ## Haushalt und Hygiene | spray
        - Papier und Folien | toilet-paper: Toilettenpapier, Küchenrolle, Papiertaschentücher, Servietten, Backpapier, Alufolie, Frischhaltefolie, Gefrierbeutel, Müllbeutel
        - Putzen und Spülen | spray: Spülmittel, Spülmaschinentabs, Klarspüler, Spülmaschinensalz, Allzweckreiniger, Badreiniger, WC-Reiniger, Glasreiniger, Entkalker, Schwämme, Putztücher
        - Wäsche | wash-machine: Waschmittel, Colorwaschmittel, Feinwaschmittel, Weichspüler, Fleckenentferner
        - Körperpflege | bath: Duschgel, Shampoo, Spülung, Seife, Deo, Bodylotion, Handcreme, Gesichtscreme, Sonnencreme, Rasierklingen, Rasierschaum, Wattepads, Wattestäbchen
        - Mundpflege | dental: Zahnpasta, Zahnbürste, Zahnseide, Mundspülung
        - Damenhygiene | droplet: Tampons, Binden, Slipeinlagen
        - Gesundheit | pill: Pflaster, Schmerztabletten, Hustenbonbons, Vitamine, Nasenspray
        - Baby | diaper: Windeln, Feuchttücher, Babynahrung, Babymilch
        - Haushaltswaren | bulb: Batterien, Glühbirnen, Kerzen, Streichhölzer, Feuerzeug, Grillkohle
        ## Tierbedarf | paw
        - Tierfutter | bone: Katzenfutter, Hundefutter, Vogelfutter, Hundeleckerli
        - Tierzubehör | paw: Katzenstreu, Einstreu
        ## Elektronik | device-laptop
        - Geräte | headphones: Kopfhörer, Lautsprecher, Tastatur, Computermaus, USB-Stick
        - Kabel und Zubehör | battery-2: Ladekabel, Ladegerät, HDMI-Kabel, Druckerpatronen, Speicherkarte, Verlängerungskabel
        ## Kleidung | shirt
        - Oberbekleidung | hanger: T-Shirt, Pullover, Hose, Jacke, Kleid
        - Wäsche und Socken | shirt: Socken, Unterwäsche, Schlafanzug, Strumpfhose
        - Schuhe | shoe: Schuhe, Hausschuhe, Gummistiefel
    """.trimIndent()

    val categories: List<Category>
    val products: List<Product>

    init {
        val cats = mutableListOf<Category>()
        val prods = mutableListOf<Product>()
        var coarse = ""
        var mid = ""
        fun add(level: Int, parent: String?, head: String): String {
            val (name, icon) = head.split(" | ")
            val id = categoryId(name)
            cats += Category(id, parent, level, name, icon, cats.size, EPOCH)
            return id
        }
        SOURCE.lineSequence().filter { it.isNotBlank() }.forEach { line ->
            when {
                line.startsWith("## ") -> mid = add(2, coarse, line.drop(3))
                line.startsWith("# ") -> coarse = add(1, null, line.drop(2))
                else -> {
                    val fine = add(3, mid, line.drop(2).substringBefore(": "))
                    line.substringAfter(": ").split(", ").forEach { name ->
                        prods += Product(stableId("product", name), name, fine, createdBy = null, updatedAt = EPOCH)
                    }
                }
            }
        }
        categories = cats
        products = prods
    }

    private val GROCERY_AREAS = listOf(
        "Obst und Gemüse", "Backwaren und Frühstück", "Teigwaren", "Fleisch und Fisch",
        "Kühlregal und Molkereiprodukte", "Tiefkühlprodukte", "Vorräte und Gewürze", "Getränke", "Snacks",
        "Haushalt und Hygiene", "Tierbedarf",
    )

    val chains: List<Pair<Chain, List<ChainCategory>>> = listOf(
        "Netto" to 0xFFFFD500, "Globus" to 0xFF4E8B2B, "Edeka" to 0xFF1D4F9C, "Rewe" to 0xFFC4122F, "Lidl" to 0xFF0B63B5,
    ).map { (name, color) ->
        val id = chainId(name)
        Chain(id, name, color.toInt(), createdBy = null, updatedAt = EPOCH) to
            GROCERY_AREAS.map { ChainCategory(id, categoryId(it)) }
    }
}
