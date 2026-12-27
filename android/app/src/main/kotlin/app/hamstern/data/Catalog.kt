package app.hamstern.data

import app.hamstern.domain.normalize
import app.hamstern.domain.parseEntry
import java.time.Instant
import java.util.UUID

/**
 * Startdaten: Kategorien in drei Ebenen, die fünf Startketten und generische Produkte. Die Produktnamen stammen aus einer
 * einmaligen Durchsicht der Händler-Webseiten im Dezember 2026, verallgemeinert und ohne Marken, Preise und Mengen.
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

    // "# grob | icon", "## mittel | icon", "- fein | icon: Produkte". Neue Kategorien ans Ende, dafür darf ein Bereich noch
    // einmal vorkommen: Die Position ergibt sich aus der Reihenfolge, und bestehende sollen ihre behalten.
    private val SOURCE = """
        # Nahrungsmittel | basket
        ## Obst und Gemüse | apple
        - Obst | apple: Äpfel, Bananen, Birnen, Orangen, Mandarinen, Zitronen, Limetten, Grapefruit, Weintrauben, Kiwis, Ananas, Mango, Melone, Pfirsiche, Nektarinen, Pflaumen, Aprikosen, Kirschen, Granatapfel, Clementinen, Blutorangen, Pomelo, Papaya, Kaki, Litschis, Passionsfrucht, Physalis, Drachenfrucht, Kokosnuss, Feigen, Datteln, Mirabellen, Zwetschgen, Rhabarber, Quitten, Wassermelone, Honigmelone, Kochbananen, Obstsalat, Bergpfirsiche
        - Beeren | apple: Erdbeeren, Himbeeren, Heidelbeeren, Brombeeren, Johannisbeeren, Stachelbeeren, Preiselbeeren, Cranberries, Beerenmischung
        - Gemüse | carrot: Tomaten, Gurke, Paprika, Möhren, Zucchini, Aubergine, Brokkoli, Blumenkohl, Kohlrabi, Weißkohl, Rotkohl, Rosenkohl, Wirsing, Spargel, Sellerie, Fenchel, Radieschen, Rettich, Rote Bete, Kürbis, Mais, Avocado, Champignons, Pilze, Bohnen, Lauch, Cherrytomaten, Rispentomaten, Strauchtomaten, Fleischtomaten, Minigurken, Spitzpaprika, Mini-Paprika, Peperoni, Chilischoten, Romanesco, Chinakohl, Pak Choi, Grünkohl, Spitzkohl, Mangold, Chicorée, Artischocken, Pastinaken, Petersilienwurzel, Schwarzwurzeln, Knollensellerie, Staudensellerie, Steckrüben, Meerrettich, Zuckerschoten, Zuckermais, Grüne Bohnen, Bundmöhren, Grüner Spargel, Hokkaido, Butternut-Kürbis, Kräuterseitlinge, Austernpilze, Shiitake, Pfifferlinge, Steinpilze, Sojasprossen, Edamame, Maronen, Okraschoten
        - Kartoffeln und Zwiebeln | plant-2: Kartoffeln, Süßkartoffeln, Zwiebeln, Rote Zwiebeln, Frühlingszwiebeln, Knoblauch, Ingwer, Festkochende Kartoffeln, Mehligkochende Kartoffeln, Drillinge, Schalotten, Kurkuma
        - Salat und Kräuter | leaf: Kopfsalat, Eisbergsalat, Feldsalat, Rucola, Spinat, Salatmischung, Petersilie, Schnittlauch, Basilikum, Dill, Koriander, Minze, Suppengrün, Romanasalat, Eichblattsalat, Lollo Rosso, Endiviensalat, Radicchio, Mini-Romana, Rosmarin, Thymian, Salbei, Estragon, Kresse, Bärlauch, Zitronengras, Babyspinat
        ## Backwaren und Frühstück | bread
        - Brot | bread: Brot, Vollkornbrot, Toastbrot, Baguette, Knäckebrot, Fladenbrot, Wraps, Roggenbrot, Weißbrot, Mischbrot, Körnerbrot, Dinkelbrot, Schwarzbrot, Pumpernickel, Eiweißbrot, Vollkorntoast, Buttertoast, Sandwichtoast, Ciabatta, Zwieback, Glutenfreies Brot, Pitabrot, Naan, Kräuterbaguette, Tortillas, Laugenstangen, Bauernbrot, Grissini, Focaccia, Knoblauchbaguette
        - Brötchen und Gebäck | bread: Brötchen, Aufbackbrötchen, Brezeln, Croissants, Burgerbrötchen, Kuchen, Donuts, Laugenbrötchen, Roggenbrötchen, Mehrkornbrötchen, Milchbrötchen, Toastbrötchen, Berliner, Muffins, Franzbrötchen, Rosinenbrötchen, Hefezopf, Marmorkuchen, Zitronenkuchen, Schokokuchen, Apfelkuchen, Käsekuchen, Torte, Tortenboden, Schokobrötchen, Stollen, Brownies, Apfeltaschen, Baumkuchen
        - Müsli und Getreide | bowl-spoon: Müsli, Haferflocken, Cornflakes, Granola, Grieß, Knuspermüsli, Früchtemüsli, Schokomüsli, Porridge, Overnight Oats, Dinkelflocken, Haferkleie, Schokoflakes, Weizenkleie, Polenta, Hirse, Leinsamen, Chiasamen, Haferriegel, Amaranth, Grünkern, Hanfsamen, Bircher Müsli, Protein-Müsli
        - Aufstriche | tools-kitchen-2: Marmelade, Honig, Schokocreme, Erdnussbutter, Vegetarischer Aufstrich, Erdbeermarmelade, Kirschmarmelade, Aprikosenmarmelade, Pflaumenmus, Gelee, Nuss-Nougat-Creme, Mandelmus, Tahin, Ahornsirup, Agavendicksaft, Zuckerrübensirup, Karamellcreme, Streichcreme, Schokoladenaufstrich
        ## Teigwaren | wheat
        - Nudeln | wheat: Nudeln, Spaghetti, Penne, Fusilli, Lasagneplatten, Suppennudeln, Spätzle, Gnocchi, Tortellini, Asianudeln, Vollkornnudeln, Dinkelnudeln, Farfalle, Rigatoni, Tagliatelle, Bandnudeln, Linguine, Makkaroni, Eiernudeln, Glasnudeln, Reisnudeln, Ramen-Nudeln, Mie-Nudeln, Udon-Nudeln, Cannelloni, Ravioli, Maultaschen, Schupfnudeln, Orecchiette, Kritharaki, Tortiglioni, Glutenfreie Nudeln, Linsennudeln, Spaghettini, Cappelletti, Spiralnudeln, Suppenmuscheln
        - Teig | wheat: Blätterteig, Pizzateig, Hefeteig, Mürbeteig, Flammkuchenteig, Filoteig, Strudelteig, Kuchenteig, Plätzchenteig, Sonntagsbrötchen, Waffelteig, Pfannkuchenteig, Kloßteig, Kartoffelpufferteig
        ## Fleisch und Fisch | meat
        - Huhn | meat: Hähnchenbrust, Hähnchenschenkel, Ganzes Hähnchen, Putenbrust, Hähnchenflügel, Hähnchengeschnetzeltes, Hähnchenkeulen, Putenschnitzel, Putengeschnetzeltes, Geflügelhackfleisch, Suppenhuhn, Ente, Gans, Entenbrust, Chicken Wings, Putensteak
        - Rind | meat: Rinderhackfleisch, Rindersteak, Rinderbraten, Gulasch, Rouladen, Entrecôte, Rumpsteak, Rinderfilet, Roastbeef, Tafelspitz, Suppenfleisch, Beinscheibe, Tatar, Burger-Patties, Rindergeschnetzeltes, Kalbsschnitzel, Kalbfleisch, Sauerbraten, Hüftsteak, Lammfleisch, Lammkoteletts, Lammkeule, Wildfleisch, Kaninchen, Rinderleber
        - Schwein | pig: Schnitzel, Schweinebraten, Hackfleisch, Kotelett, Speck, Kassler, Schweinefilet, Schweinegeschnetzeltes, Schweinegulasch, Nackensteak, Spareribs, Schweinebauch, Schweinehackfleisch, Gemischtes Hackfleisch, Mett, Cordon bleu, Eisbein, Schweinelende, Minutensteak, Grillfleisch, Frikadellen, Schinkenwürfel, Speckwürfel, Bacon, Pulled Pork, Schweinenacken, Fleischspieße, Gyros, Mettenden, Bauchspeck
        - Wurst und Aufschnitt | sausage: Salami, Kochschinken, Rohschinken, Wurst, Bratwurst, Wiener Würstchen, Leberwurst, Fleischwurst, Aufschnitt, Mortadella, Lyoner, Bierschinken, Jagdwurst, Teewurst, Mettwurst, Cervelatwurst, Chorizo, Serrano-Schinken, Parmaschinken, Schwarzwälder Schinken, Lachsschinken, Bratenaufschnitt, Blutwurst, Weißwurst, Bockwurst, Cabanossi, Minisalami, Sülze, Leberkäse, Corned Beef, Fleischsalat, Geflügelsalat, Krakauer, Knacker, Pastete, Nürnberger Rostbratwürstchen, Geflügelwurst, Pfeffersalami, Landjäger, Beef Jerky, Paprikawurst, Currywurst, Grillwurst, Zwiebelmettwurst
        - Fisch | fish: Lachs, Räucherlachs, Forelle, Fischfilet, Garnelen, Hering, Seelachsfilet, Kabeljau, Zander, Scholle, Rotbarsch, Pangasius, Dorade, Thunfischsteak, Matjes, Rollmops, Bismarckhering, Räuchermakrele, Räucherforelle, Graved Lachs, Stremellachs, Meeresfrüchte, Muscheln, Tintenfisch, Surimi, Krabben, Heringssalat, Krabbensalat, Kaviar, Sushi, Lachsfilet, Bratheringe, Aal, Karpfen, Flusskrebse, Sprotten
        ## Kühlregal und Molkereiprodukte | milk
        - Milch und Sahne | milk: Milch, H-Milch, Laktosefreie Milch, Buttermilch, Sahne, Schmand, Crème fraîche, Saure Sahne, Kondensmilch, Kakao gekühlt, Vollmilch, Fettarme Milch, Frische Milch, Bio-Milch, Schlagsahne, Kochsahne, Sprühsahne, Kaffeesahne, Dickmilch, Kefir, Ayran, Molke, Bananenmilch, Erdbeermilch, Proteindrink, Eiskaffee, Mascarpone, Laktosefreie Sahne, Ziegenmilch, Milchmischgetränk
        - Joghurt und Quark | bowl-spoon: Joghurt, Naturjoghurt, Skyr, Quark, Pudding, Milchreis, Fruchtjoghurt, Griechischer Joghurt, Trinkjoghurt, Laktosefreier Joghurt, Magerquark, Sahnequark, Fruchtquark, Kräuterquark, Proteinpudding, Schokopudding, Vanillepudding, Grießpudding, Rote Grütze, Götterspeise, Vanillesauce, Mousse au Chocolat, Tiramisu, Tzatziki, Kinderjoghurt, Milchschnitten, Panna cotta, Crème brûlée, Vanillejoghurt, Quarkdessert, Erdbeerjoghurt, Kokosjoghurt
        - Käse | cheese: Käse, Gouda, Scheibenkäse, Reibekäse, Frischkäse, Mozzarella, Feta, Parmesan, Camembert, Hüttenkäse, Grillkäse, Emmentaler, Butterkäse, Tilsiter, Edamer, Bergkäse, Cheddar, Brie, Gorgonzola, Blauschimmelkäse, Ziegenkäse, Ziegenfrischkäse, Hirtenkäse, Halloumi, Burrata, Ricotta, Pecorino, Grana Padano, Harzer Käse, Schmelzkäse, Schmelzkäsescheiben, Raclettekäse, Fonduekäse, Ofenkäse, Back-Camembert, Kräuterfrischkäse, Schafskäse, Mini-Mozzarella, Geriebener Mozzarella, Käsewürfel, Käsesnack, Laktosefreier Käse, Gruyère, Manchego, Limburger, Romadur, Räucherkäse, Maasdamer, Rahmkäse, Pizzakäse
        - Butter und Eier | egg: Butter, Margarine, Eier, Bio-Eier, Freilandeier, Kräuterbutter, Streichfett, Gesalzene Butter, Laktosefreie Butter, Schmalz, Butterschmalz, Gekochte Eier, Joghurtbutter, Pflanzenfett
        - Vegane Alternativen | leaf: Hafermilch, Sojamilch, Mandelmilch, Tofu, Hummus, Veganer Aufschnitt, Kokosdrink, Reisdrink, Barista-Haferdrink, Sojajoghurt, Veganer Joghurt, Vegane Sahne, Hafersahne, Sojasahne, Veganer Käse, Veganer Frischkäse, Vegane Butter, Räuchertofu, Seitan, Tempeh, Falafel, Veganes Hackfleisch, Vegane Burger, Vegane Schnitzel, Vegane Nuggets, Vegane Würstchen, Vegane Mayonnaise, Vegetarische Frikadellen, Sojagranulat, Veganer Pudding, Ei-Ersatz, Linsenbratlinge, Erbsendrink, Veganer Fisch
        ## Tiefkühlprodukte | snowflake
        - Tiefkühlgemüse und Obst | snowflake: Tiefkühlgemüse, Tiefkühlspinat, Tiefkühlerbsen, Tiefkühlbeeren, Tiefkühlkräuter, Tiefkühlbrokkoli, Tiefkühlbohnen, Tiefkühlrosenkohl, Tiefkühlblumenkohl, Tiefkühlpilze, Tiefkühlhimbeeren, Tiefkühlerdbeeren, Tiefkühlheidelbeeren, Tiefkühlmango, Pfannengemüse, Rahmspinat, Kaisergemüse, Tiefkühlzwiebeln, Tiefkühlkirschen, Tiefkühlrotkohl, Tiefkühlgrünkohl, Tiefkühlkarotten
        - Tiefkühlgerichte | pizza: Tiefkühlpizza, Pommes, Kroketten, Fischstäbchen, Tiefkühlfisch, Chicken Nuggets, Tiefkühlbrötchen, Tiefkühllasagne, Flammkuchen, Tiefkühlbaguettes, Wedges, Süßkartoffelpommes, Rösti, Kartoffelpuffer, Tiefkühlgarnelen, Tiefkühllachs, Backfisch, Tiefkühlhähnchen, Hähnchenschnitzel, Frühlingsrollen, Tiefkühlburger, Pizzasnacks, Gemüsepfanne, Tiefkühlkuchen, Tiefkühltorte, Tiefkühlcroissants, Windbeutel, Germknödel, Apfelstrudel, Tiefkühlbrezeln, Kaiserschmarrn, Zwiebelringe, Mozzarella-Sticks, Gyoza, Röstinchen, Calamari, Herzoginkartoffeln, Bratkartoffeln, Chili-Cheese-Nuggets
        - Eis | ice-cream: Eis, Eiswürfel, Vanilleeis, Schokoladeneis, Erdbeereis, Eis am Stiel, Waffeleis, Wassereis, Sorbet, Eisbecher, Veganes Eis, Fruchteis, Eistorte, Eiskonfekt, Frozen Yogurt
        ## Vorräte und Gewürze | soup
        - Konserven | soup: Gehackte Tomaten, Passierte Tomaten, Tomatenmark, Mais in der Dose, Kidneybohnen, Kichererbsen, Linsen, Erbsen, Thunfisch, Gewürzgurken, Oliven, Sauerkraut, Kokosmilch, Suppe, Brühe, Weiße Bohnen, Schwarze Bohnen, Grüne Bohnen im Glas, Erbsen und Möhren, Champignons in der Dose, Rotkohl im Glas, Rote Bete im Glas, Mixed Pickles, Silberzwiebeln, Cornichons, Getrocknete Tomaten, Kapern, Peperoni im Glas, Artischockenherzen, Gegrillte Paprika, Ananas in der Dose, Pfirsiche in der Dose, Mandarinen in der Dose, Kirschen im Glas, Birnen in der Dose, Fruchtcocktail, Apfelmus, Sardinen, Makrelenfilet, Heringsfilet, Sardellen, Würstchen im Glas, Dosenwurst, Baked Beans, Spargel im Glas, Bambussprossen, Weinblätter, Tomatenpaprika, Gemüsebrühe, Hühnerbrühe, Rinderbrühe, Fond, Kokoscreme, Gurkensalat im Glas, Schwarze Oliven, Grüne Oliven, Weiße Riesenbohnen, Jackfruit, Apfelkompott, Senfgurken, Selleriesalat, Jalapeños, Paprikamark, Pfefferonen, Rindfleisch in der Dose
        - Reis und Hülsenfrüchte | bowl-spoon: Reis, Risottoreis, Couscous, Bulgur, Quinoa, Rote Linsen, Basmatireis, Jasminreis, Naturreis, Parboiled Reis, Sushireis, Kochbeutelreis, Wildreis, Berglinsen, Tellerlinsen, Getrocknete Kichererbsen, Getrocknete Bohnen, Getrocknete Erbsen, Kartoffelpüree, Kartoffelklöße, Semmelknödel, Expressreis, Buchweizen, Perlgraupen, Langkornreis, Zartweizen, Grüne Linsen
        - Backzutaten | cake: Mehl, Zucker, Puderzucker, Brauner Zucker, Backpulver, Hefe, Vanillezucker, Speisestärke, Kuvertüre, Gemahlene Mandeln, Rosinen, Paniermehl, Dinkelmehl, Vollkornmehl, Roggenmehl, Weizenmehl, Pizzamehl, Glutenfreies Mehl, Mandelmehl, Trockenhefe, Frische Hefe, Natron, Gelatine, Agar-Agar, Tortenguss, Sahnesteif, Gelierzucker, Hagelzucker, Kandiszucker, Rohrzucker, Würfelzucker, Süßstoff, Stevia, Erythrit, Birkenzucker, Backkakao, Schokotropfen, Schokostreusel, Zuckerstreusel, Kuchenglasur, Marzipanrohmasse, Kokosraspel, Gehackte Mandeln, Gemahlene Haselnüsse, Gehackte Haselnüsse, Krokant, Mohn, Zitronat, Orangeat, Puddingpulver, Backmischung, Brotbackmischung, Vanilleschote, Vanilleextrakt, Backaroma, Lebensmittelfarbe, Backoblaten, Panko, Semmelwürfel, Pinienkerne, Sonnenblumenkerne, Kürbiskerne, Sesam, Sauerteig, Backdekoration, Fondant, Zuckerschrift, Nougat, Pfannkuchenmischung, Zitronensaft, Weinstein-Backpulver, Gehobelte Mandeln, Gestiftete Mandeln, Tortencreme, Milchreispulver, Grießbreipulver, Vanillesaucenpulver, Tassenkuchen, Kokosblütenzucker
        - Öl und Essig | droplet: Olivenöl, Sonnenblumenöl, Rapsöl, Essig, Balsamico, Kürbiskernöl, Leinöl, Walnussöl, Sesamöl, Kokosöl, Erdnussöl, Traubenkernöl, Bratöl, Distelöl, Chiliöl, Apfelessig, Weißweinessig, Rotweinessig, Kräuteressig, Essigessenz, Balsamicocreme, Reisessig, Knoblauchöl
        - Gewürze | pepper: Salz, Pfeffer, Paprikapulver, Curry, Zimt, Oregano, Kreuzkümmel, Muskat, Chili, Meersalz, Jodsalz, Kräutersalz, Himalayasalz, Schwarzer Pfeffer, Weißer Pfeffer, Bunter Pfeffer, Cayennepfeffer, Geräuchertes Paprikapulver, Chiliflocken, Chilipulver, Currypulver, Garam Masala, Kurkumapulver, Knoblauchpulver, Zwiebelpulver, Röstzwiebeln, Majoran, Getrockneter Thymian, Getrockneter Rosmarin, Getrocknetes Basilikum, Getrocknete Petersilie, Kräuter der Provence, Italienische Kräuter, Lorbeerblätter, Wacholderbeeren, Nelken, Kardamom, Sternanis, Kümmel, Koriandersamen, Fenchelsamen, Senfkörner, Safran, Piment, Bohnenkraut, Liebstöckel, Salatkräuter, Brathähnchengewürz, Grillgewürz, Steakgewürz, Gyrosgewürz, Hackfleischgewürz, Fischgewürz, Pizzagewürz, Lebkuchengewürz, Kartoffelgewürz, Zimtstangen, Gemüsegewürz, Sumach, Pfefferkörner, Zwiebelgranulat, Steinsalz, Gewürzsalz, Ingwer gemahlen, Trüffelsalz
        - Saucen | bottle: Ketchup, Mayonnaise, Senf, Sojasauce, Pesto, Tomatensauce, Grillsauce, Salatdressing, Remoulade, Aioli, Currysauce, Barbecuesauce, Knoblauchsauce, Cocktailsauce, Süß-saure Sauce, Sweet-Chili-Sauce, Chilisauce, Worcestersauce, Fischsauce, Austernsauce, Teriyakisauce, Hoisinsauce, Sriracha, Sambal Oelek, Currypaste, Misopaste, Wasabi, Sahnemeerrettich, Süßer Senf, Dijonsenf, Honigsenf, Curryketchup, Gewürzketchup, Hamburgersauce, Bratensauce, Sauce Hollandaise, Jägersauce, Rahmsauce, Bolognesesauce, Arrabbiata-Sauce, Carbonarasauce, Käsesauce, Rotes Pesto, Salsa, Guacamole, Balsamico-Dressing, Joghurtdressing, Caesar-Dressing, Croutons, Saucenbinder, Schokosauce, Karamellsauce, Harissa, Ajvar, Relish, Mango-Chutney, Pizzasauce, Pfeffersauce, Nudelsauce, Dessertsauce, Sour Cream, Paprikasauce
        ## Getränke | bottle
        - Wasser | droplet: Wasser, Mineralwasser, Stilles Wasser, Medium-Mineralwasser, Heilwasser, Wasser mit Geschmack, Tonic Water, Destilliertes Wasser, Bitter Lemon, Ginger Ale, Ginger Beer
        - Saft und Limonade | glass-full: Saft, Apfelsaft, Orangensaft, Cola, Limonade, Eistee, Energydrink, Sirup, Schorle, Multivitaminsaft, Traubensaft, Kirschsaft, Ananassaft, Tomatensaft, Möhrensaft, Rote-Bete-Saft, Cranberrysaft, Johannisbeersaft, Maracujasaft, Grapefruitsaft, Birnensaft, Mangosaft, Gemüsesaft, Sauerkrautsaft, Smoothie, Ingwershot, Apfelschorle, Cola light, Zitronenlimonade, Orangenlimonade, Malzbier, Isotonisches Getränk, Kombucha, Kokoswasser, Holunderblütensirup, Himbeersirup, Cola-Mix, Kinderpunsch, Pfirsichsaft, Limettensaft, Aronia-Saft, Grenadine, Fassbrause, Trinkpäckchen, Fruchtnektar
        - Kaffee und Tee | coffee: Kaffee, Kaffeebohnen, Kaffeepads, Espresso, Tee, Früchtetee, Kakao, Filtertüten, Filterkaffee, Gemahlener Kaffee, Kaffeekapseln, Espressobohnen, Entkoffeinierter Kaffee, Löslicher Kaffee, Cappuccinopulver, Malzkaffee, Grüner Tee, Schwarzer Tee, Kräutertee, Pfefferminztee, Kamillentee, Fencheltee, Ingwertee, Rooibostee, Chai-Tee, Weißer Tee, Matcha, Erkältungstee, Trinkschokolade, Earl Grey, Hagebuttentee, Kaffeefilter, Teefilter, Chai Latte, Brennnesseltee, Loser Tee, Kaffeesirup, Instanttee
        - Bier, Wein und Spirituosen | beer: Bier, Alkoholfreies Bier, Radler, Weißwein, Rotwein, Sekt, Spirituosen, Pils, Weizenbier, Helles, Kölsch, Altbier, Schwarzbier, Starkbier, Craft-Bier, Alkoholfreies Weizenbier, Roséwein, Prosecco, Champagner, Alkoholfreier Sekt, Alkoholfreier Wein, Glühwein, Federweißer, Weinschorle, Cider, Apfelwein, Portwein, Sherry, Wermut, Gin, Wodka, Rum, Whisky, Weinbrand, Cognac, Tequila, Grappa, Likör, Kräuterlikör, Eierlikör, Kaffeelikör, Obstbrand, Kornbrand, Ouzo, Aperitif, Mixgetränk in der Dose, Crémant, Fruchtwein, Alkoholfreie Spirituosen, Sahnelikör, Raki, Sambuca, Pastis, Bourbon, Bowle, Sangria
        ## Snacks | cookie
        - Süßigkeiten | candy: Schokolade, Gummibärchen, Bonbons, Kaugummi, Schokoriegel, Pralinen, Vollmilchschokolade, Zartbitterschokolade, Weiße Schokolade, Nussschokolade, Fruchtgummi, Lakritz, Lutscher, Karamellbonbons, Kaubonbons, Traubenzucker, Marshmallows, Schokolinsen, Schokonüsse, Schokoküsse, Marzipan, Schokoladeneier, Überraschungseier, Brausepulver, Minzschokolade, Pfefferminzbonbons, Toffee, Adventskalender, Schokoladenweihnachtsmann, Osterhase, Zuckerwatte, Schokorosinen, Zuckerfreie Bonbons, Geleefrüchte, Waffelriegel, Esspapier, Weingummi, Schokobonbons, Fruchtbonbons
        - Kekse und Riegel | cookie: Kekse, Müsliriegel, Waffeln, Reiswaffeln, Lebkuchen, Butterkekse, Schokokekse, Cookies, Doppelkekse, Haferkekse, Spekulatius, Zimtsterne, Dominosteine, Vanillekipferl, Printen, Löffelbiskuits, Amarettini, Waffelröllchen, Mürbegebäck, Proteinriegel, Fruchtriegel, Nussriegel, Eiswaffeln, Russisch Brot, Gebäckmischung, Belgische Waffeln, Maiswaffeln, Schokoreiswaffeln, Glutenfreie Kekse, Makronen, Shortbread, Karamellkekse, Kinderkekse, Pfeffernüsse, Cantuccini, Baiser, Madeleines, Müslikekse, Vollkornkekse, Spritzgebäck, Waffelgebäck, Schaumgebäck
        - Salziges und Nüsse | cookie: Chips, Salzstangen, Cracker, Popcorn, Nüsse, Erdnüsse, Cashews, Mandeln, Studentenfutter, Paprikachips, Salzchips, Tortilla-Chips, Erdnussflips, Salzbrezeln, Käsegebäck, Gemüsechips, Linsenchips, Stapelchips, Kesselchips, Brotchips, Walnüsse, Haselnüsse, Pistazien, Macadamianüsse, Paranüsse, Pekannüsse, Nussmischung, Geröstete Erdnüsse, Gebrannte Mandeln, Wasabi-Nüsse, Trockenfrüchte, Getrocknete Aprikosen, Getrocknete Datteln, Getrocknete Feigen, Getrocknete Pflaumen, Getrocknete Cranberries, Getrocknete Mango, Bananenchips, Apfelchips, Mikrowellenpopcorn, Snackmischung, Reiscracker, Dip, Salsa-Dip, Popcornmais, Maissnacks, Kichererbsensnack, Krabbenchips, Cashewmus
        # Nicht-Nahrungsmittel | package
        ## Haushalt und Hygiene | spray
        - Papier und Folien | toilet-paper: Toilettenpapier, Küchenrolle, Papiertaschentücher, Servietten, Backpapier, Alufolie, Frischhaltefolie, Gefrierbeutel, Müllbeutel, Feuchtes Toilettenpapier, Kosmetiktücher, Biomüllbeutel, Butterbrotpapier, Butterbrottüten, Eiswürfelbeutel, Bratschlauch, Dauerbackfolie, Tischdecke, Pappteller, Pappbecher, Trinkhalme, Muffinförmchen, Zahnstocher, Staubsaugerbeutel, Bienenwachstücher, Einweggeschirr
        - Putzen und Spülen | spray: Spülmittel, Spülmaschinentabs, Klarspüler, Spülmaschinensalz, Allzweckreiniger, Badreiniger, WC-Reiniger, Glasreiniger, Entkalker, Schwämme, Putztücher, Spülbürste, Spültücher, Topfreiniger, Mikrofasertücher, Küchenreiniger, Fettlöser, Backofenreiniger, Bodenreiniger, Essigreiniger, Scheuermilch, Rohrreiniger, WC-Steine, WC-Bürste, Desinfektionsmittel, Desinfektionstücher, Schimmelentferner, Kalkreiniger, Schmutzradierer, Edelstahlreiniger, Kunststoffreiniger, Teppichreiniger, Staubtücher, Staubwedel, Gummihandschuhe, Einmalhandschuhe, Wischmopp, Putzeimer, Besen, Zitronensäure, Hygienereiniger, Brillenputztücher, Grillreiniger, Abzieher, Spülmaschinenpulver, Soda, Fugenreiniger, Lederpflege
        - Wäsche | wash-machine: Waschmittel, Colorwaschmittel, Feinwaschmittel, Weichspüler, Fleckenentferner, Vollwaschmittel, Flüssigwaschmittel, Waschmittelpods, Schwarzwaschmittel, Wollwaschmittel, Gallseife, Hygienespüler, Wäscheduft, Wäschestärke, Farbfangtücher, Textilfarbe, Entfärber, Wäscheklammern, Wäscheleine, Wäscheständer, Trocknertücher, Textilerfrischer, Fusselrolle, Sportwaschmittel, Gardinenwaschmittel, Waschmaschinenreiniger, Imprägnierspray, Wäschekorb, Kleiderbügel
        - Körperpflege | bath: Duschgel, Shampoo, Spülung, Seife, Deo, Bodylotion, Handcreme, Gesichtscreme, Sonnencreme, Rasierklingen, Rasierschaum, Wattepads, Wattestäbchen, Haarkur, Trockenshampoo, Haarspray, Haargel, Haarwachs, Haarfarbe, Haaröl, Kindershampoo, Haarbürste, Kamm, Haargummis, Flüssigseife, Handdesinfektion, Badezusatz, Schaumbad, Badesalz, Körperöl, Bodybutter, Fußcreme, Lippenpflege, Gesichtswasser, Reinigungsgel, Mizellenwasser, Gesichtsmaske, Peeling, Augencreme, Tagescreme, Nachtcreme, After-Sun-Lotion, Selbstbräuner, Rasierer, Einwegrasierer, Rasiergel, Aftershave, Enthaarungscreme, Wachsstreifen, Bartöl, Deo-Roller, Deospray, Deocreme, Parfüm, Eau de Toilette, Nagelschere, Nagelfeile, Nagelknipser, Pinzette, Hornhautentferner, Anti-Schuppen-Shampoo, Antitranspirant, Sonnenspray, Allzweckcreme, Waschlappen, Hautcreme, Duschöl, Rasierseife, Festes Shampoo, Haarlack, Schaumfestiger, Elektrorasierer, Lockenstab
        - Mundpflege | dental: Zahnpasta, Zahnbürste, Zahnseide, Mundspülung, Kinderzahnpasta, Kinderzahnbürste, Elektrische Zahnbürste, Aufsteckbürsten, Interdentalbürsten, Zahnseidesticks, Zungenreiniger, Haftcreme, Mundspray, Handzahnbürste
        - Damenhygiene | droplet: Tampons, Binden, Slipeinlagen, Nachtbinden, Menstruationstasse, Periodenunterwäsche, Intimwaschlotion, Inkontinenzeinlagen, Intimtücher
        - Gesundheit | pill: Pflaster, Schmerztabletten, Hustenbonbons, Vitamine, Nasenspray, Blasenpflaster, Wundsalbe, Desinfektionsspray, Fieberthermometer, Halstabletten, Hustensaft, Erkältungsbad, Meerwasser-Nasenspray, Nasensalbe, Wärmepflaster, Wärmflasche, Vitamin C, Vitamin D, Vitamin B12, Magnesium, Calcium, Zink, Eisen, Omega-3-Kapseln, Multivitamintabletten, Brausetabletten, Proteinpulver, Kreatin, Johanniskraut, Baldrian, Sodbrennen-Tabletten, Kondome, Gleitgel, Schwangerschaftstest, Ohrstöpsel, Atemschutzmaske, Flohsamenschalen, Kollagen, Biotin, Melatonin, Franzbranntwein, Schmerzgel, Augentropfen, Heilerde, Japanisches Heilpflanzenöl, Nahrungsergänzung, Trinkmahlzeit
        - Baby | diaper: Windeln, Feuchttücher, Babynahrung, Babymilch, Höschenwindeln, Schwimmwindeln, Babygläschen, Obstgläschen, Quetschbeutel, Babybrei, Getreidebrei, Folgemilch, Kindermilch, Babykekse, Babysnacks, Babytee, Babypuder, Babyöl, Babycreme, Wundschutzcreme, Babyshampoo, Babylotion, Babyflaschen, Schnuller, Beißring, Stilleinlagen, Wickelunterlagen, Lätzchen, Töpfchen, Babywaschmittel, Trinklernbecher
        - Haushaltswaren | bulb: Batterien, Glühbirnen, Kerzen, Streichhölzer, Feuerzeug, Grillkohle, Knopfzellen, Akkus, Teelichter, Duftkerzen, Stumpenkerzen, Grabkerzen, Grillanzünder, Kaminanzünder, Raumduft, Lufterfrischer, Mückenschutz, Mückenstecker, Insektenspray, Mottenschutz, Ameisenköder, Fliegenfänger, Schuhcreme, Einlegesohlen, Kühltasche, Kühlakkus, Klebehaken, Aufbewahrungsbox, Mülleimer, Holzbriketts, Kaminholz, Wasserfilter, Mausefalle, Sekundenkleber, Klebeband, Paketband, Räucherkerzen, Zeckenschutz, Zigaretten, Tabak, E-Zigarette, Kuchenkerzen, Handtuch, Duschtuch, Kopfkissen, Seifenspender, Zahnputzbecher, Bilderrahmen, Fußmatte, Malerkrepp, Cuttermesser, Holzleim, Eiskratzer, Arbeitshandschuhe, Streusalz
        ## Tierbedarf | paw
        - Tierfutter | bone: Katzenfutter, Hundefutter, Vogelfutter, Hundeleckerli, Katzennassfutter, Katzentrockenfutter, Katzensnacks, Katzenmilch, Hundenassfutter, Hundetrockenfutter, Kauknochen, Hundekekse, Kittenfutter, Hamsterfutter, Kaninchenfutter, Meerschweinchenfutter, Nagersnacks, Heu, Fischfutter, Meisenknödel, Wildvogelfutter, Zahnpflege-Snacks für Hunde, Seniorenfutter für Katzen
        - Tierzubehör | paw: Katzenstreu, Einstreu, Klumpstreu, Hundekotbeutel, Hundeleine, Halsband, Hundespielzeug, Katzenspielzeug, Futternapf, Hundebett, Katzentoilette, Kratzbaum, Vogelsand, Fellbürste, Transportbox, Kleintierstreu, Katzengras
        ## Elektronik | device-laptop
        - Geräte | headphones: Kopfhörer, Lautsprecher, Tastatur, Computermaus, USB-Stick, Wecker, Taschenrechner, Wasserkocher, Toaster, Bügeleisen, Handmixer, Stabmixer, Kaffeemaschine, Küchenwaage, Personenwaage, Rasierapparat, Staubsauger, Milchaufschäumer
        - Kabel und Zubehör | battery-2: Ladekabel, Ladegerät, HDMI-Kabel, Druckerpatronen, Speicherkarte, Verlängerungskabel, Mehrfachsteckdose, Powerbank, Druckerpapier, Fotopapier, Zeitschaltuhr, Kfz-Ladegerät
        ## Kleidung | shirt
        - Oberbekleidung | hanger: T-Shirt, Pullover, Hose, Jacke, Kleid, Regenjacke, Mütze, Schal, Handschuhe
        - Wäsche und Socken | shirt: Socken, Unterwäsche, Schlafanzug, Strumpfhose, Bademantel, Sportsocken
        - Schuhe | shoe: Schuhe, Hausschuhe, Gummistiefel, Kinderschuhe
        ## Kühlregal und Molkereiprodukte | milk
        - Feinkost und frische Gerichte | bowl-spoon: Kartoffelsalat, Nudelsalat, Krautsalat, Eiersalat, Farmersalat, Gurkensalat, Reissalat, Hirtensalat, Käsesalat, Antipasti, Eingelegte Oliven, Frischkäse-Peperoni, Kräuterdip, Sandwich, Frische Pizza, Pfannkuchen, Burger, Mini-Frikadellen, Quiche, Couscoussalat, Taboulé, Reibekuchen, Gemüsesalat, Waldorfsalat, Sandwichcreme
        ## Vorräte und Gewürze | soup
        - Fertiggerichte und Fixprodukte | soup: Eintopf, Linseneintopf, Erbseneintopf, Gulaschsuppe, Hühnersuppe, Tomatensuppe, Kartoffelsuppe, Chili con Carne, Instantnudeln, Instantsuppe, Tütensuppe, Nudelgericht, Reisgericht, Fix für Bolognese, Fix für Gulasch, Fix für Lasagne, Fix für Chili con Carne, Fix für Geschnetzeltes, Nudelauflauf-Fix, Königsberger Klopse, Kohlrouladen, Suppeneinlage, Backerbsen, Grießklößchen, Nori-Blätter, Reispapier, Sushi-Ingwer, Kroepoek, Pizza-Kit, Nudelsuppe, Hühnerfrikassee, Rindergulasch in der Dose, Labskaus, Tassensuppe, Ochsenschwanzsuppe, Pilzsuppe, Gemüsesuppe, Kürbissuppe, Bohneneintopf, Kartoffeleintopf, Ragout fin, Kaltschale
        ## Haushalt und Hygiene | spray
        - Kosmetik | bath: Wimperntusche, Lippenstift, Lipgloss, Lidschatten, Eyeliner, Kajalstift, Make-up, Concealer, Puder, Rouge, Nagellack, Nagellackentferner, Augenbrauenstift, Make-up-Entferner, Kosmetikpinsel, Kosmetikspiegel, Künstliche Wimpern, Highlighter, Lippenkonturenstift
        - Küche und Geschirr | tools-kitchen-2: Kochtopf, Bratpfanne, Auflaufform, Bräter, Backform, Springform, Muffinblech, Backblech, Teigroller, Schneebesen, Teigschaber, Rührschüssel, Küchenmesser, Schneidebrett, Sparschäler, Küchenreibe, Dosenöffner, Flaschenöffner, Korkenzieher, Küchenschere, Pfannenwender, Kochlöffel, Schöpfkelle, Messbecher, Teller, Müslischalen, Tassen, Trinkgläser, Sektgläser, Besteck, Messer, Gabeln, Löffel, Trinkflasche, Thermobecher, Thermoskanne, Wasserkaraffe, Frischhaltedosen, Brotdose, Einmachgläser, Geschirrtücher, Topflappen, Schürze, Platzsets, Untersetzer, Gewürzmühle, Salzstreuer, Pizzastein, Ausstechformen, Spritzbeutel, Eiswürfelform, Kaffeebecher, Teekanne, Abtropfgestell, Tablett, Grillzange, Tortenplatte, Kinderbesteck, Knoblauchpresse, Brotmesser, Backpinsel, Pizzaschneider, Kartoffelstampfer, Zitruspresse, Teesieb, Küchenthermometer, Kastenform, Gugelhupfform, Vorratsdosen, Heißluftfritteuse, Raclette-Gerät
        - Schreibwaren und Partybedarf | package: Kugelschreiber, Bleistifte, Buntstifte, Filzstifte, Textmarker, Radiergummi, Anspitzer, Lineal, Schere, Klebestift, Schreibblock, Schulheft, Collegeblock, Notizbuch, Haftnotizen, Ordner, Schnellhefter, Briefumschläge, Geschenkpapier, Geschenkband, Geschenktüte, Glückwunschkarte, Geburtstagskerzen, Luftballons, Luftschlangen, Kalender, Zeitschrift, Zeitung, Spielzeug, Kartenspiel, Puzzle, Knete, Malbuch, Gutscheinkarte, Wunderkerzen, Feuerwerk, Lichterkette, Christbaumkugeln, Wasserfarben, Seifenblasen, Permanentmarker, Versandtaschen, Partydekoration, Sammelkarten, Klebefilm
        - Pflanzen und Garten | plant-2: Schnittblumen, Rosen, Tulpen, Zimmerpflanze, Orchidee, Topfpflanze, Kräutertopf, Blumenerde, Blumenzwiebeln, Gießkanne, Weihnachtsstern, Adventskranz, Weihnachtsbaum
    """.trimIndent()

    val categories: List<Category>
    val products: List<Product>

    /** Die Produkte in dem Zustand, in dem jedes Gerät sie anlegt. */
    val untouched: Set<Product> by lazy { products.toSet() }

    init {
        val cats = mutableListOf<Category>()
        val prods = mutableListOf<Product>()
        var coarse = ""
        var mid = ""
        fun add(level: Int, parent: String?, head: String): String {
            val (name, icon) = head.split(" | ")
            val id = categoryId(name)
            if (cats.any { it.id == id }) return id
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
