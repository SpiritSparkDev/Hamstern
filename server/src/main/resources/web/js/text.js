// Texte verstehen und schreiben: Mengen, Einheiten, Produktsuche. Entspricht domain/Text.kt in der App.

/** Vergleichsform: klein, ohne Umlaute und Akzente, Sonderzeichen als Leerzeichen. */
export function normalize(text) {
  return text.trim().toLowerCase().replaceAll('ß', 'ss').normalize('NFD')
    .replace(/\p{M}+/gu, '').replace(/[^a-z0-9]+/g, ' ').trim();
}

const UNITS = {
  g: 'g', gramm: 'g', kg: 'kg', kilo: 'kg', ml: 'ml', l: 'l', liter: 'l',
  stück: 'Stück', stk: 'Stück', packung: 'Packung', packungen: 'Packung', pck: 'Packung', pack: 'Packung',
  dose: 'Dose', dosen: 'Dose', flasche: 'Flasche', flaschen: 'Flasche', glas: 'Glas', gläser: 'Glas',
  kiste: 'Kiste', kisten: 'Kiste', kasten: 'Kasten', kästen: 'Kasten', beutel: 'Beutel', becher: 'Becher', bund: 'Bund',
  tüte: 'Tüte', tüten: 'Tüte', rolle: 'Rolle', rollen: 'Rolle', tafel: 'Tafel', tafeln: 'Tafel',
};
const unitOf = (word) => (Object.hasOwn(UNITS, word) ? UNITS[word] : null);

/** Einheiten für die Auswahl im Formular. */
export const UNIT_CHOICES = ['Stück', 'Packung', 'g', 'kg', 'ml', 'l', 'Flasche', 'Dose', 'Glas', 'Becher', 'Beutel', 'Bund', 'Kasten'];

const PLURALS = {
  Packung: 'Packungen', Dose: 'Dosen', Flasche: 'Flaschen', Glas: 'Gläser', Kiste: 'Kisten', Kasten: 'Kästen',
  Tüte: 'Tüten', Rolle: 'Rollen', Tafel: 'Tafeln',
};

const LEADING = /^(\d{1,4}(?:[.,]\d{1,3})?)\s*(x\s+|×\s*)?(.+)$/i;
const TRAILING = /^(.+?)\s+(\d{1,4}(?:[.,]\d{1,3})?)\s*(x|×|[a-zäöüß]+)?$/i;
const toNumber = (text) => Number(text.replace(',', '.'));

/** Versteht "2 Milch", "2x Milch", "500g Mehl", "1,5 l Cola", "3 Dosen Mais" und "Milch 2x". */
export function parseEntry(input) {
  const text = input.trim().replace(/\s+/g, ' ');
  const front = LEADING.exec(text);
  if (front) {
    const quantity = toNumber(front[1]);
    const rest = front[3];
    const word = rest.split(' ', 1)[0];
    const unit = unitOf(word.toLowerCase().replace(/\.+$/, ''));
    const name = unit ? rest.slice(word.length).trim() : rest;
    // "7up" ist ein Name, "500g Mehl" und "2 Milch" sind Mengen.
    const separated = unit || front[2] || text[front[1].length] === ' ';
    if (separated && name && quantity > 0) return { name, quantity, unit };
  }
  const back = TRAILING.exec(text);
  if (back) {
    const quantity = toNumber(back[2]);
    const suffix = (back[3] ?? '').toLowerCase();
    const unit = unitOf(suffix);
    // Eine nackte Zahl am Ende gehört eher zum Namen ("Vitamin B 12").
    if (quantity > 0 && (unit || suffix === 'x' || suffix === '×')) return { name: back[1], quantity, unit };
  }
  return { name: text, quantity: null, unit: null };
}

/** Höchstens drei Nachkommastellen, so genau speichert auch der Server. Ungültiges wird null. */
export function parseQuantity(text) {
  const trimmed = text.trim().replace(',', '.');
  const value = Math.round(Number(trimmed) * 1000) / 1000;
  return trimmed && value > 0 && value < 100000 ? value : null;
}

export const formatNumber = (value) => String(Math.round(value * 1000) / 1000).replace('.', ',');

export function formatQuantity(quantity, unit) {
  if (quantity == null) return unit ?? null;
  if (!unit) return `${formatNumber(quantity)}×`;
  return `${formatNumber(quantity)} ${quantity > 1 ? PLURALS[unit] ?? unit : unit}`;
}

const STEPS = { g: 50, ml: 50, kg: 0.5, l: 0.5 };

/** Die nächste Menge beim Antippen von + (1) oder − (-1). Keine Angabe zählt wie einmal, weniger als ein Schritt geht nicht. */
export function stepQuantity(quantity, unit, direction) {
  const step = STEPS[unit] ?? 1;
  const next = Math.round(((quantity ?? (STEPS[unit] ? 0 : 1)) + direction * step) * 1000) / 1000;
  return next >= step && next < 100000 ? next : quantity;
}

// Kommas in Zahlen ("1,5 l") trennen nicht.
const SEPARATORS = /\s*(?:(?<!\d),|,(?!\d)|[;\n]|\s+und\s+(?=\d))\s*/i;

/** Teilt "2 l Milch, 6 Eier und 3 Zwiebeln" in einzelne Einträge. "Salz und Pfeffer" bleibt zusammen. */
export const splitEntries = (input) => input.split(SEPARATORS).map((part) => part.trim()).filter(Boolean);

/** Der Teil, an dem gerade geschrieben wird. */
export const lastEntry = (input) => input.split(SEPARATORS).at(-1);

/**
 * Unter welchen Vergleichsformen ein Artikel im Sortiment stehen kann, wenn er dort nicht genau so heißt: laut `aliases`
 * ("Klopapier" ist Toilettenpapier), sonst als Einzahl oder Mehrzahl. Gleich in Text.kt des Servers und der App.
 */
export function otherNames(key, aliases) {
  if (aliases.has(key)) return aliases.get(key);
  const ends = ['n', 'en', 'e', 's'];
  return [...ends.map((end) => key + end), ...ends.filter((end) => key.endsWith(end)).map((end) => key.slice(0, -end.length))]
    .filter((other) => Math.min(other.length, key.length) >= 4);
}

/** "Rewe, Lidl und Edeka" */
export const joinNames = (names) => (names.length < 2 ? names.join('') : `${names.slice(0, -1).join(', ')} und ${names.at(-1)}`);

export const capitalize = (text) => text.charAt(0).toUpperCase() + text.slice(1);

export const countItems = (n) => (n === 1 ? '1 Artikel' : `${n} Artikel`);

/** Produktsuche und Kategorie-Vorschlag über alle bekannten Produkte. */
export class ProductIndex {
  constructor(products, usage = new Map()) {
    this.usage = usage;
    this.byKey = new Map();
    // Eigene Produkte schlagen gleichnamige aus dem Startkatalog.
    for (const product of [...products].sort((a, b) => (a.created_by == null) - (b.created_by == null))) {
      const key = normalize(product.name);
      if (!this.byKey.has(key)) this.byKey.set(key, product);
    }
  }

  exact(name) {
    return this.byKey.get(normalize(name)) ?? null;
  }

  search(query, limit = 6) {
    const q = normalize(query);
    if (!q) return [];
    const rank = (key) => (key === q ? 0 : key.startsWith(q) ? 1 : key.includes(` ${q}`) ? 2 : q.length >= 3 && key.includes(q) ? 3 : null);
    return [...this.byKey].map(([key, product]) => ({ key, product, rank: rank(key), used: this.usage.get(key) ?? 0 }))
      .filter((hit) => hit.rank != null)
      .sort((a, b) => a.rank - b.rank || b.used - a.used || a.key.length - b.key.length || (a.key < b.key ? -1 : 1))
      .slice(0, limit).map((hit) => hit.product);
  }

  /**
   * Bestes bekanntes Produkt für freien Text. Deutsche Zusammensetzungen tragen die Bedeutung hinten
   * ("Dinkelmehl" ist Mehl), deshalb zählt der längste passende Wortschluss.
   */
  guess(name) {
    const exact = this.exact(name);
    if (exact) return exact;
    const words = normalize(name).split(' ');
    let best = null;
    for (const [key, product] of this.byKey) {
      if (key.length < 3 || key.length <= (best?.key.length ?? 0)) continue;
      if (words.some((word) => word === key || (key.length >= 4 && word.endsWith(key)))) best = { key, product };
    }
    return best?.product ?? null;
  }
}
