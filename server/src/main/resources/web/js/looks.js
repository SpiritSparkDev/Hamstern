// Auswahl von Kategorie, Icon und Farbe für einen Artikel.
import { h, icon } from './dom.js';

/** Alle wählbaren Icons: [Gruppe, { Kennung: Name }]. Dieselbe Liste hat die App in ui/components/Looks.kt. */
export const ICONS = [
  ['Lebensmittel', {
    apple: 'Apfel', cherry: 'Kirsche', lemon: 'Zitrone', melon: 'Melone', avocado: 'Avocado', carrot: 'Möhre',
    pepper: 'Paprika', mushroom: 'Pilz', salad: 'Salat', leaf: 'Blatt', nut: 'Nuss', bread: 'Brot',
    baguette: 'Baguette', wheat: 'Getreide', cheese: 'Käse', milk: 'Milch', egg: 'Ei', 'egg-fried': 'Spiegelei',
    meat: 'Fleisch', sausage: 'Wurst', pig: 'Schwein', fish: 'Fisch', pizza: 'Pizza', burger: 'Burger', soup: 'Suppe',
    'bowl-spoon': 'Schüssel', salt: 'Gewürz', snowflake: 'Tiefgekühlt', 'ice-cream': 'Eis', cake: 'Kuchen',
    cookie: 'Keks', candy: 'Bonbon',
  }],
  ['Getränke', {
    bottle: 'Flasche', 'glass-full': 'Glas', coffee: 'Kaffee', teapot: 'Tee', mug: 'Becher', beer: 'Bier',
    'glass-champagne': 'Sekt', 'glass-cocktail': 'Cocktail',
  }],
  ['Haushalt', {
    basket: 'Korb', package: 'Paket', 'shopping-bag': 'Einkaufstasche', 'paper-bag': 'Papiertüte',
    spray: 'Sprühflasche', bucket: 'Eimer', wiper: 'Wischer', droplet: 'Tropfen', 'wash-machine': 'Waschmaschine',
    'toilet-paper': 'Toilettenpapier', 'tools-kitchen-2': 'Besteck', cooker: 'Herd', microwave: 'Mikrowelle',
    blender: 'Mixer', fridge: 'Kühlschrank', grill: 'Grill', candle: 'Kerze', flame: 'Flamme', lamp: 'Lampe',
    bulb: 'Glühbirne', armchair: 'Sessel', bed: 'Bett', window: 'Fenster',
  }],
  ['Pflege und Gesundheit', {
    bath: 'Bad', dental: 'Zahn', brush: 'Bürste', perfume: 'Parfüm', 'razor-electric': 'Rasierer', pill: 'Tablette',
    bandage: 'Pflaster', 'vaccine-bottle': 'Medizin', eyeglass: 'Brille', heart: 'Herz',
  }],
  ['Baby und Kind', {
    diaper: 'Windel', 'baby-bottle': 'Babyflasche', 'baby-carriage': 'Kinderwagen', 'horse-toy': 'Schaukelpferd',
    lego: 'Spielfigur', puzzle: 'Puzzle', backpack: 'Rucksack',
  }],
  ['Kleidung', {
    shirt: 'T-Shirt', jacket: 'Jacke', hanger: 'Kleiderbügel', shoe: 'Schuh', sock: 'Socke', tie: 'Krawatte',
    umbrella: 'Regenschirm', 'needle-thread': 'Nadel', yarn: 'Wolle',
  }],
  ['Technik und Büro', {
    'device-laptop': 'Laptop', 'device-mobile': 'Handy', 'device-tv': 'Fernseher', 'device-gamepad': 'Spielkonsole',
    headphones: 'Kopfhörer', camera: 'Kamera', printer: 'Drucker', 'battery-2': 'Batterie', plug: 'Stecker',
    clock: 'Uhr', notebook: 'Heft', book: 'Buch', mail: 'Brief', scissors: 'Schere',
  }],
  ['Werkzeug und Garten', {
    hammer: 'Hammer', tool: 'Schraubenschlüssel', bolt: 'Blitz', paint: 'Farbroller', 'ruler-2': 'Lineal',
    ladder: 'Leiter', key: 'Schlüssel', shovel: 'Schaufel', 'garden-cart': 'Schubkarre', 'plant-2': 'Topfpflanze',
    seedling: 'Keimling', flower: 'Blume', cactus: 'Kaktus', tree: 'Baum', bug: 'Käfer',
  }],
  ['Tiere', {
    paw: 'Pfote', dog: 'Hund', cat: 'Katze', 'dog-bowl': 'Futternapf', bone: 'Knochen', 'fish-bone': 'Gräte',
  }],
  ['Freizeit und Feiern', {
    gift: 'Geschenk', balloon: 'Luftballon', confetti: 'Konfetti', 'christmas-tree': 'Weihnachtsbaum', cards: 'Karten',
    music: 'Musik', 'ball-football': 'Fußball', trophy: 'Pokal', bike: 'Fahrrad', car: 'Auto',
    'gas-station': 'Tankstelle', tent: 'Zelt', sun: 'Sonne', star: 'Stern', tag: 'Etikett', 'map-pin': 'Ort',
  }],
];

/** Farben .tint-0 bis .tint-12 aus hamstern.css, in dieser Reihenfolge. */
export const COLORS = ['Grün', 'Orange', 'Gelb', 'Rot', 'Blau', 'Türkis', 'Braun', 'Indigo', 'Pink', 'Smaragd', 'Beige', 'Grau', 'Lila'];

/** Farbiges Kästchen mit dem Bild der Kategorie. look: { icon, color }, wenn etwas anderes gewählt ist. */
export function categoryTile(book, categoryId, look) {
  const areas = book.categories.filter((category) => category.level === 2);
  const index = look?.color ?? areas.indexOf(book.area(categoryId));
  const known = ICONS.some(([, icons]) => Object.hasOwn(icons, look?.icon ?? ''));
  return h('span', { class: `tile ${index < 0 ? '' : `tint-${index % COLORS.length}`}` }, icon((known && look.icon) || (book.category(categoryId)?.icon ?? 'package')));
}

function categorySelect(book, selected) {
  const option = (category, prefix = '') => h('option', { value: category.id, selected: category.id === selected }, prefix + category.name);
  const areas = book.categories.filter((category) => category.level === 2);
  return h('select', {}, h('option', { value: '' }, 'Keine'), areas.map((area) => h('optgroup', { label: area.name },
    option(area, 'Allgemein: '), book.categories.filter((category) => category.parent_id === area.id).map((category) => option(category)))));
}

/**
 * Felder für Kategorie, Icon und Farbe. Antwort: { element, value() }, value liefert { category_id, icon, color }.
 * Leer heißt bei Icon und Farbe: wie die Kategorie.
 */
export function lookFields(book, { category_id: categoryId, icon: iconName, color }, open = false) {
  const look = { icon: iconName ?? null, color: color ?? null };
  const category = categorySelect(book, categoryId);
  const preview = h('span', { class: 'look-preview', 'aria-hidden': 'true' });
  const choices = [];
  const choice = (field, value, name, attributes, ...children) => {
    const button = h('button', { type: 'button', ...attributes, onclick: () => { look[field] = value; draw(); } }, ...children);
    if (name) { button.setAttribute('aria-label', name); button.title = name; }
    choices.push({ button, field, value });
    return button;
  };
  const draw = () => {
    preview.replaceChildren(categoryTile(book, category.value || null, look));
    for (const { button, field, value } of choices) button.setAttribute('aria-pressed', String(look[field] === value));
  };
  category.addEventListener('change', draw);
  const element = h('div', { class: 'wide look' },
    h('div', { class: 'look-head' }, preview, h('label', {}, 'Kategorie', category)),
    h('details', { class: 'more', open }, h('summary', {}, 'Icon und Farbe'), h('div', { class: 'more-fields' },
      h('fieldset', {}, h('legend', {}, 'Farbe'), h('div', { class: 'swatches' },
        choice('color', null, null, { class: 'chip mini' }, 'Wie die Kategorie'),
        COLORS.map((name, i) => choice('color', i, name, { class: `swatch tint-${i}` }, icon('check'))))),
      h('fieldset', {}, h('legend', {}, 'Icon'), h('div', { class: 'icon-choices' },
        choice('icon', null, null, { class: 'chip mini' }, 'Wie die Kategorie'),
        ICONS.map(([group, icons]) => h('div', { role: 'group', 'aria-label': group }, h('h3', {}, group), h('div', { class: 'icon-grid' },
          Object.entries(icons).map(([id, name]) => choice('icon', id, name, { class: 'icon-choice' }, icon(id)))))))))));
  draw();
  return { element, value: () => ({ category_id: category.value || null, ...look }) };
}
