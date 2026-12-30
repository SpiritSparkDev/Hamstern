// Die Regeln von Hamstern: eintragen, verteilen, abhaken, ändern. Kennt weder die Oberfläche noch das Netz.
// Entspricht data/Repository.kt in der App. Wer hier etwas ändert, sollte prüfen, ob die App dasselbe tut.
import { ProductIndex, capitalize, joinNames, normalize, otherNames, parseEntry } from './text.js';

const SHOP_COLORS = ['#7A4FBF', '#D9622B', '#1F8A8A', '#B83280', '#5B6B2F', '#3D5A80'];
const HALF_DAY = 12 * 60 * 60 * 1000;

/** Tabellen, die die Webseite braucht. Alles andere (Kassenzettel, Laufwege, Zahlungen …) lässt sie in Ruhe. */
const TABLES = ['person', 'household', 'category', 'chain', 'product', 'shopping_list', 'item', 'template', 'meal'];

/** Zutaten: Die Reihenfolge im Feld ist die Spalte position. */
const ingredients = (table, key) => ({
  table, key, sort: (a, b) => a.position - b.position, pack: (id, entry, position) => ({ [key]: id, position, ...entry }),
  unpack: ({ [key]: id, position, ...entry }) => entry,
});

/** Untertabellen hängen als Feld an ihrer Zeile und werden mit ihr zusammen übertragen. */
const CHILDREN = {
  template: { items: ingredients('template_item', 'template_id') },
  meal: { items: ingredients('meal_item', 'meal_id') },
  item: {
    chain_ids: { table: 'item_chain', pack: (id, chain) => ({ item_id: id, chain_id: chain }), key: 'item_id', unpack: (row) => row.chain_id },
    requesters: {
      table: 'item_requester', key: 'item_id', unpack: (row) => ({ person_id: row.person_id, share: Number(row.share) }),
      pack: (id, who) => ({ item_id: id, person_id: who.person_id, share: who.share }),
    },
  },
  chain: {
    category_ids: { table: 'chain_category', pack: (id, category) => ({ chain_id: id, category_id: category }), key: 'chain_id', unpack: (row) => row.category_id },
  },
};

const DAY = 24 * 60 * 60 * 1000;

/** Wonach sich alle Artikel zusammen gruppieren und sortieren lassen. Entspricht domain/Overview.kt in der App. */
export const GROUPINGS = { category: 'Kategorie', subcategory: 'Unterkategorie', place: 'Laden oder Liste', wisher: 'Auf Wunsch von', adder: 'Eingetragen von', none: 'Ohne Gruppen' };
export const SORTINGS = { name: 'Name', category: 'Kategorie', newest: 'Neueste zuerst', oldest: 'Älteste zuerst' };
export const UNDISTRIBUTED = 'inbox';
const NO_CATEGORY = 'no-category';

const time = (text) => (text ? Date.parse(text) : 0);
const byName = (a, b) => a.name.localeCompare(b.name, 'de');
const byAge = (a, b) => time(a.created_at) - time(b.created_at) || (a.id < b.id ? -1 : 1);

/** Wohin ein Artikel gehört: höchstens ein Anlass, beliebig viele Läden. Beides leer = noch nicht verteilt. */
export const place = (occasionId = null, chainIds = []) => ({ occasionId, chainIds: [...chainIds] });
export const isEmptyPlace = (p) => !p.occasionId && p.chainIds.length === 0;

/** Der ganze Bestand. Zeilen werden nie verändert, sondern ersetzt; alles Geänderte wartet in `dirty` auf den Server. */
export class Book {
  constructor(now = () => Date.now()) {
    this.now = now;
    this.rows = Object.fromEntries(TABLES.map((table) => [table, new Map()]));
    this.dirty = new Map();
    this.meId = null;
    this.touched = null;
    this.version = 0;
    this.catalog = null;
    this.stock = new Map();
    this.aliases = new Map();
  }

  // --- Laden und Übertragen ---------------------------------------------------------------------

  /** Übernimmt den Stand des Servers. Was noch nicht übertragen ist, bleibt obenauf. */
  load(document) {
    const tables = document.tables;
    this.meId = document.me_id ?? null;
    for (const table of TABLES) {
      const fields = Object.entries(CHILDREN[table] ?? {});
      const rows = new Map((tables[table] ?? []).map((row) => [row.id, { ...row, ...Object.fromEntries(fields.map(([field]) => [field, []])) }]));
      for (const [field, child] of fields) {
        const all = tables[child.table] ?? [];
        for (const row of child.sort ? all.toSorted(child.sort) : all) rows.get(row[child.key])?.[field].push(child.unpack(row));
      }
      this.rows[table] = rows;
    }
    for (const { table, row } of this.dirty.values()) {
      const known = this.rows[table].get(row.id);
      if (!known || time(known.updated_at) <= time(row.updated_at)) this.rows[table].set(row.id, row);
    }
    this.version++;
  }

  /** Alles Geänderte in dem Format, in dem auch die App ihre Daten schickt. */
  export(changes = this.dirty) {
    const tables = {};
    const push = (table, row) => (tables[table] ??= []).push(row);
    for (const { table, row } of changes.values()) {
      const plain = { ...row };
      for (const [field, child] of Object.entries(CHILDREN[table] ?? {})) {
        delete plain[field];
        row[field].forEach((value, position) => push(child.table, child.pack(row.id, value, position)));
      }
      push(table, plain);
    }
    // personal: Private Listen gehören zum eigenen Konto und kommen nur mit, wenn man danach fragt.
    return { format: 'hamstern-export', version: 1, personal: true, exported_at: this.stamp(), me_id: this.meId, tables };
  }

  pending() {
    return new Map(this.dirty);
  }

  /** Vergisst, was übertragen ist. Inzwischen erneut Geändertes bleibt. */
  confirm(sent) {
    for (const [key, change] of sent) if (this.dirty.get(key) === change) this.dirty.delete(key);
  }

  stamp(after) {
    // Immer jünger als die bekannte Fassung, auch wenn die Uhr dieses Rechners nachgeht.
    return new Date(Math.max(this.now(), after ? time(after) + 1 : 0)).toISOString();
  }

  put(table, row) {
    const old = this.rows[table].get(row.id);
    if (this.touched && !this.touched.has(row.id)) this.touched.set(row.id, { table, old, row });
    this.putRaw(table, { ...row, updated_at: this.stamp(old?.updated_at) });
    return this.rows[table].get(row.id);
  }

  putRaw(table, row) {
    this.rows[table].set(row.id, row);
    this.dirty.set(`${table} ${row.id}`, { table, row });
    this.version++;
  }

  /** Führt eine Änderung aus und gibt sie so zurück, dass sie sich rückgängig machen lässt. */
  change(action) {
    this.touched = new Map();
    try {
      const result = action();
      const touched = [...this.touched.values()];
      const revert = ({ table, old, row }) => this.put(table, old ?? { ...this.rows[table].get(row.id), deleted_at: this.stamp() });
      const isNewList = ({ table, old }) => table === 'shopping_list' && !old;
      const undo = () => {
        touched.filter((entry) => !isNewList(entry)).forEach(revert);
        // Steht inzwischen anderes auf der neuen Liste, bleibt sie, sonst verschwände es mit ihr.
        touched.filter((entry) => isNewList(entry) && this.list(entry.row.id) && this.itemsFor(this.list(entry.row.id)).length === 0).forEach(revert);
      };
      return { result, undo };
    } finally {
      this.touched = null;
    }
  }

  // --- Nachsehen --------------------------------------------------------------------------------

  /** Rechnet etwas nur neu aus, wenn sich seitdem etwas geändert hat. */
  cached(name, compute) {
    this.cache ??= new Map();
    const hit = this.cache.get(name);
    if (hit?.version === this.version) return hit.value;
    const value = compute();
    this.cache.set(name, { version: this.version, value });
    return value;
  }

  live(table) {
    return this.cached(table, () => [...this.rows[table].values()].filter((row) => !row.deleted_at));
  }

  get persons() { return this.live('person').toSorted(byName); }
  get chains() { return this.live('chain').toSorted(byName); }
  get categories() { return this.live('category').toSorted((a, b) => a.position - b.position); }
  get allLists() { return this.live('shopping_list').toSorted(byAge); }
  get lists() { return this.allLists.filter((list) => !list.is_inbox); }
  get inbox() { return this.allLists.find((list) => list.is_inbox) ?? null; }
  get shopLists() { return this.lists.filter((list) => this.chain(list.default_chain_id)); }
  get occasions() { return this.lists.filter((list) => !list.default_chain_id); }

  /** Artikel auf vorhandenen Listen, älteste zuerst. */
  get items() {
    return this.cached('items', () => this.live('item').filter((item) => this.list(item.list_id)).sort(byAge));
  }

  get products() {
    return this.cached('products', () => {
      const usage = new Map();
      for (const item of this.items) usage.set(normalize(item.name), (usage.get(normalize(item.name)) ?? 0) + 1);
      const start = this.catalog?.product.filter((row) => !this.rows.product.has(row.id)) ?? [];
      return new ProductIndex([...this.live('product'), ...start], usage);
    });
  }

  find(table, id) {
    const row = id ? this.rows[table].get(id) : null;
    return row && !row.deleted_at ? row : null;
  }

  item(id) { return this.find('item', id); }
  list(id) { return this.find('shopping_list', id); }
  chain(id) { return this.find('chain', id); }
  person(id) { return this.find('person', id); }
  category(id) { return this.find('category', id); }
  isPrivate(id) { return this.list(id)?.visibility === 'private'; }
  isInbox(id) { return this.list(id)?.is_inbox === true; }
  isOccasion(id) { const list = this.list(id); return !!list && !list.is_inbox && !list.default_chain_id; }

  /** Der Bereich im Laden (mittlere Ebene), zu dem eine Kategorie gehört. */
  area(categoryId) {
    let category = this.category(categoryId);
    while (category && category.level !== 2) category = this.category(category.parent_id);
    return category;
  }

  /** Offene Artikel ohne Laden und Anlass, neueste zuerst. */
  get undistributed() {
    return this.items.filter((item) => !item.checked && this.isInbox(item.list_id)).reverse();
  }

  /**
   * Was auf dieser Liste steht. Ein Artikel gehört zu genau einer Liste, erscheint aber bei jedem Laden, in dem es ihn
   * geben soll. Deshalb ist er nach dem Abhaken überall erledigt.
   */
  itemsFor(list) {
    const chainId = list.default_chain_id;
    // Gibt es für eine Kette mehrere Listen, zeigt nur die erste auch Artikel von anderswo.
    if (!chainId || this.listForChain(chainId)?.id !== list.id) return this.items.filter((item) => item.list_id === list.id);
    return this.items.filter((item) => item.list_id === list.id ||
      (item.chain_ids.includes(chainId) && !this.isInbox(item.list_id) && this.list(item.list_id).default_chain_id !== chainId));
  }

  /** Reihenfolge wie im Laden: nach Bereich, darin nach Name. */
  inOrder(items) {
    const position = (item) => this.area(item.category_id)?.position ?? Infinity;
    return [...items].sort((a, b) => (position(a) - position(b) || 0) || byName(a, b));
  }

  /** Die gemeinsame Liste eines Ladens. Eine private für denselben Laden zählt nicht. */
  listForChain(chainId) {
    return this.lists.find((list) => list.default_chain_id === chainId && list.visibility === 'household') ?? null;
  }

  placeOf(item) {
    const chainId = this.list(item.list_id)?.default_chain_id;
    return place(this.isOccasion(item.list_id) ? item.list_id : null, new Set([...item.chain_ids, ...(chainId ? [chainId] : [])]));
  }

  /** "Rewe und Lidl", mit Anlass "Silvester (Rewe)", oder leer, wenn nichts davon mehr existiert. */
  describe(p) {
    const shops = joinNames(this.chains.filter((chain) => p.chainIds.includes(chain.id)).map((chain) => chain.name));
    const occasion = this.list(p.occasionId)?.name;
    if (!occasion) return shops;
    return shops ? `${occasion} (${shops})` : occasion;
  }

  /**
   * Welche Läden einen Artikel führen: laut Sortiment, angenommenes eingeschlossen, oder weil er dort schon einmal stand.
   * Bei Unbekanntem leer.
   */
  carriers(name) {
    const key = normalize(name);
    const noted = this.cached('noted', () => {
      const found = new Map();
      for (const item of this.items) {
        const known = found.get(normalize(item.name)) ?? new Set();
        this.placeOf(item).chainIds.forEach((chainId) => known.add(chainId));
        found.set(normalize(item.name), known);
      }
      return found;
    });
    if (!key) return [];
    const names = [...this.stock.values()].some((stock) => stock.has(key)) ? [key] : otherNames(key, this.aliases);
    return this.chains.map((chain) => chain.id).filter((id) => names.some((other) => this.stock.get(id)?.has(other)) || noted.get(key)?.has(id));
  }

  /** Wo ein Artikel dieses Namens zuletzt stand, oder null. */
  lastPlace(name) {
    const places = this.cached('lastPlace', () => {
      // items ist nach Anlage sortiert, der letzte Eintrag gewinnt.
      const found = this.items.filter((item) => !this.isInbox(item.list_id)).map((item) => [normalize(item.name), this.placeOf(item)]);
      return new Map(found);
    });
    const last = places.get(normalize(name));
    return last && this.describe(last) ? last : null;
  }

  /**
   * Was oft gekauft wurde und gerade auf keiner Liste steht, Häufigstes zuerst. Mit chainId nur, was zuletzt dort stand.
   * Nur ein Vorschlag zum Antippen, den Rhythmus ("Wieder fällig?") rechnet die App aus.
   */
  often(chainId = null, limit = 8) {
    const all = this.cached('often', () => {
      const open = new Set(this.items.filter((item) => !item.checked).map((item) => normalize(item.name)));
      const found = new Map();
      for (const item of this.items) {
        const key = normalize(item.name);
        if (!item.checked || open.has(key)) continue;
        const known = found.get(key);
        const newer = !known || time(item.checked_at) >= known.last;
        found.set(key, {
          name: newer ? item.name : known.name, category_id: newer ? item.category_id : known.category_id,
          icon: newer ? item.icon : known.icon, color: newer ? item.color : known.color,
          times: (known?.times ?? 0) + 1, last: Math.max(known?.last ?? 0, time(item.checked_at)),
        });
      }
      return [...found.values()].filter((entry) => entry.times > 1).sort((a, b) => b.times - a.times || b.last - a.last);
    });
    return all.filter((entry) => !chainId || this.lastPlace(entry.name)?.chainIds.includes(chainId)).slice(0, limit);
  }

  /** Offene Artikel nach Bereichen im Laden: [{ area, items }]. Ohne Kategorie kommt zuletzt, mit area = null. */
  byArea(items) {
    const groups = [];
    for (const item of this.inOrder(items)) {
      const area = this.area(item.category_id) ?? null;
      if (groups.length === 0 || groups.at(-1).area?.id !== area?.id) groups.push({ area, items: [] });
      groups.at(-1).items.push(item);
    }
    return groups;
  }

  /** Alle Kennungen, unter denen ein Artikel in einem Filter zu finden ist. */
  facets(item) {
    const { occasionId, chainIds } = this.placeOf(item);
    const places = [...chainIds, occasionId].filter((id) => this.chain(id) ?? this.list(id));
    const categories = [];
    for (let category = this.category(item.category_id); category; category = this.category(category.parent_id)) if (category.level < 3) categories.push(category.id);
    return {
      places: places.length ? places : [UNDISTRIBUTED],
      categories: categories.length ? categories : [NO_CATEGORY],
      persons: [...new Set([item.added_by, ...item.requesters.map((who) => who.person_id)])].filter((id) => this.person(id)),
    };
  }

  /**
   * Alles, was gebraucht wird, egal für welchen Laden. `filter`: { query, places, categories, persons, bought }, die drei mittleren
   * sind Mengen von Kennungen; innerhalb einer Menge reicht ein Treffer, zusammen müssen alle passen.
   * Antwort: { total, open, groups: [{ key, title, place, items }], bought, choices }. Nach Laden gruppiert steht ein Artikel bei jedem
   * Laden, in dem es ihn gibt. `choices` sind je Filter die Möglichkeiten mit Anzahl: [{ id, name, count }].
   */
  overview({ group = 'category', sort = 'name', filter = {} } = {}) {
    const recent = this.items.filter((item) => !item.checked || (filter.bought && this.now() - time(item.checked_at) < DAY));
    const facets = new Map(recent.map((item) => [item, this.facets(item)]));
    const query = normalize(filter.query ?? '');
    const matches = (item) => (!query || normalize(`${item.name} ${item.note ?? ''}`).includes(query)) &&
      ['places', 'categories', 'persons'].every((kind) => !filter[kind]?.size || facets.get(item)[kind].some((id) => filter[kind].has(id)));
    const shown = this.sorted(recent.filter(matches), sort);
    const open = shown.filter((item) => !item.checked);

    const count = (kind, id) => recent.filter((item) => facets.get(item)[kind].includes(id)).length;
    // Ausgewähltes bleibt stehen, auch wenn gerade nichts mehr darunter fällt. Sonst ließe es sich nicht abwählen.
    const choices = (kind, all) => all.map(({ id, name }) => ({ id, name, count: count(kind, id) })).filter((choice) => choice.count || filter[kind]?.has(choice.id));
    const places = [...this.chains, ...this.occasions, { id: UNDISTRIBUTED, name: 'Noch zu verteilen' }];
    const persons = this.persons;
    return {
      total: recent.filter((item) => !item.checked).length,
      open,
      // Wer nur Lidl sehen will, braucht nicht noch einmal dieselben Artikel unter Rewe.
      groups: this.grouped(open, group, filter.places?.size ? places.filter(({ id }) => filter.places.has(id)) : places, persons),
      bought: shown.filter((item) => item.checked).sort((a, b) => time(b.checked_at) - time(a.checked_at)),
      choices: {
        places: choices('places', places),
        categories: choices('categories', [...this.categories.filter((category) => category.level < 3), { id: NO_CATEGORY, name: 'Ohne Kategorie' }]),
        persons: persons.length > 1 ? choices('persons', persons) : [],
      },
    };
  }

  sorted(items, sort) {
    if (sort === 'newest') return items.toSorted((a, b) => byAge(b, a));
    if (sort === 'oldest') return items.toSorted(byAge);
    const position = (item) => this.category(item.category_id)?.position ?? Infinity;
    return items.toSorted((a, b) => (sort === 'category' && (position(a) - position(b) || 0)) || byName(a, b));
  }

  grouped(items, group, places, persons) {
    if (group === 'none') return items.length ? [{ key: 'all', title: null, items }] : [];
    const kinds = {
      category: [[...this.categories, { id: null, name: 'Ohne Kategorie' }], (item) => [(this.area(item.category_id) ?? this.category(item.category_id))?.id ?? null]],
      subcategory: [[...this.categories, { id: null, name: 'Ohne Kategorie' }], (item) => [this.category(item.category_id)?.id ?? null]],
      place: [places, (item) => this.facets(item).places],
      wisher: [[...persons, { id: null, name: 'Für alle' }], (item) => { const ids = item.requesters.map((who) => who.person_id).filter((id) => this.person(id)); return ids.length ? ids : [null]; }],
      adder: [[...persons, { id: null, name: 'Unbekannt' }], (item) => [this.person(item.added_by)?.id ?? null]],
    };
    const [all, keysOf] = kinds[group];
    return all.map(({ id, name }) => ({ key: id ?? 'other', title: name, place: group === 'place' ? id : null, items: items.filter((item) => keysOf(item).includes(id)) }))
      .filter((entry) => entry.items.length);
  }

  /**
   * Was es in einem Laden gibt, nach Bereich und Kategorie: [{ area, count, open, groups: [{ category, products }] }].
   * `data` ist sein Eintrag aus sortiment.json. Ohne ihn zählt alles aus den Bereichen des Ladens als angenommen. Dazu kommt,
   * was dort schon notiert oder gekauft wurde. Ein Produkt: { name, category_id, assumed, item }, item = steht dort gerade offen.
   */
  assortment(chainId, data) {
    const found = new Map();
    const add = (name, assumed, categoryId) => {
      const key = normalize(name);
      if (!found.has(key)) found.set(key, { name, assumed, category_id: this.products.exact(name)?.category_id ?? categoryId ?? null, item: null });
      return found.get(key);
    };
    if (data) {
      data.found.forEach((name) => add(name, false));
      data.assumed.forEach((name) => add(name, true));
    } else {
      const areas = new Set(this.chain(chainId)?.category_ids);
      for (const product of this.catalog?.product ?? []) if (areas.has(this.area(product.category_id)?.id)) add(product.name, true);
    }
    for (const item of this.items) {
      if (!item.chain_ids.includes(chainId) && this.list(item.list_id).default_chain_id !== chainId) continue;
      const product = add(item.name, false, item.category_id);
      product.assumed = false;
      if (!item.checked) product.item = item;
    }
    const order = (category) => category?.position ?? Infinity;
    const groupBy = (rows, of) => [...Map.groupBy(rows, of)].sort(([a], [b]) => (order(a) - order(b) || 0));
    return groupBy(found.values(), (product) => this.area(product.category_id) ?? null).map(([area, products]) => ({
      area, count: products.length, open: products.filter((product) => product.item).length,
      groups: groupBy(products, (product) => this.category(product.category_id)).map(([category, rows]) => ({ category, products: rows.sort(byName) })),
    }));
  }

  /** Nimmt einen Artikel aus einem Laden. In anderen Läden und bei seinem Anlass bleibt er stehen. */
  removeFromShop(id, chainId) {
    const { occasionId, chainIds } = this.placeOf(this.item(id));
    const rest = place(occasionId, chainIds.filter((other) => other !== chainId));
    if (isEmptyPlace(rest)) this.deleteItem(id);
    else this.assign(id, rest);
  }

  /** In den letzten zwölf Stunden abgehakt, gehört also noch zu diesem Einkauf. */
  justBought(items) {
    return items.filter((item) => item.checked && this.now() - time(item.checked_at) < HALF_DAY);
  }

  // --- Anfangen ---------------------------------------------------------------------------------

  /**
   * Der Startkatalog. Seine Produkte stehen zur Auswahl, ohne in den eigenen Daten zu liegen: Dorthin kommt eines erst,
   * wenn es auf einer Liste steht. Sonst müsste jedes Gerät bei jedem Abgleich alle übertragen.
   */
  useCatalog(catalog) {
    this.catalog = catalog;
    this.version++;
  }

  /** Was die Läden führen, der Inhalt von sortiment.json. Danach verteilen sich neue Artikel von selbst. */
  useAssortment({ chains, aliases }) {
    this.aliases = new Map(Object.entries(aliases ?? {}).map(([name, names]) => [normalize(name), names.map(normalize)]));
    this.stock = new Map(chains.map((shop) => [shop.chain_id, new Set([...shop.found, ...shop.assumed].map(normalize))]));
  }

  /**
   * Bringt neue Kategorien und Läden des Startkatalogs in einen vorhandenen Bestand, einmal nach dem Anmelden. Gelöschtes
   * bleibt gelöscht, und wer einen Laden dieses Namens schon selbst angelegt hat, behält seinen. Antwort: Kam etwas dazu?
   */
  addStartData() {
    if (!this.catalog || this.completed) return false;
    this.completed = true;
    const missing = this.catalog.category.filter((row) => !this.rows.category.has(row.id) && (!row.parent_id || this.category(row.parent_id)));
    missing.forEach((row) => this.putRaw('category', row));
    const own = new Set(this.chains.map((chain) => normalize(chain.name)));
    const chains = this.startChains().filter((chain) => !this.rows.chain.has(chain.id) && !own.has(normalize(chain.name)));
    chains.forEach((chain) => this.putRaw('chain', { ...chain, category_ids: chain.category_ids.filter((id) => this.category(id)) }));
    return missing.length + chains.length > 0;
  }

  /** Die Läden des Startkatalogs, jeder mit seinen Bereichen. */
  startChains() {
    const { chain, chain_category: areas } = this.catalog;
    return chain.map((row) => ({ ...row, category_ids: areas.filter((area) => area.chain_id === row.id).map((area) => area.category_id) }));
  }

  /** Übernimmt ein Produkt aus dem Startkatalog in die eigenen Daten, damit ein Artikel darauf verweisen darf. */
  keep(product) {
    if (product && !this.rows.product.has(product.id)) this.putRaw('product', product);
    return product;
  }

  /** Ohne Handy beginnen: Kategorien, Läden, Haushalt und Topf anlegen. Kommt später eine App dazu, legt sie Doppeltes zusammen. */
  prepare(catalog) {
    if (catalog) this.useCatalog(catalog);
    if (this.rows.category.size === 0 && catalog) {
      for (const [table, rows] of [['category', catalog.category], ['chain', this.startChains()]]) {
        rows.filter((row) => !this.rows[table].has(row.id)).forEach((row) => this.putRaw(table, row));
      }
    }
    if (this.live('household').length === 0) {
      this.put('household', { id: crypto.randomUUID(), name: 'Mein Haushalt', created_by: this.meId, deleted_at: null });
    }
    if (!this.inbox) this.newList('Noch zu verteilen', null, true);
  }

  get needsStart() {
    return !this.inbox || this.live('household').length === 0;
  }

  // --- Listen und Läden -------------------------------------------------------------------------

  get householdId() {
    return this.live('household').toSorted((a, b) => (a.id < b.id ? -1 : 1))[0]?.id ?? null;
  }

  newList(name, chainId = null, isInbox = false, isPrivate = false) {
    return this.put('shopping_list', {
      id: crypto.randomUUID(), name: name.trim(), owner_id: this.meId, is_inbox: isInbox,
      visibility: isPrivate ? 'private' : 'household', household_id: isPrivate ? null : this.householdId,
      default_chain_id: chainId, created_at: this.stamp(), deleted_at: null,
    });
  }

  renameList(id, name) {
    const list = this.list(id);
    if (list && name.trim()) this.put('shopping_list', { ...list, name: name.trim() });
  }

  /** Privat sieht eine Liste nur das eigene Konto. War sie gemeinsam, verschwindet sie bei den anderen. */
  setPrivate(id, isPrivate) {
    const list = this.list(id);
    if (!list || list.is_inbox || this.isPrivate(id) === isPrivate) return;
    this.put('shopping_list', { ...list, visibility: isPrivate ? 'private' : 'household', household_id: isPrivate ? null : this.householdId });
  }

  /** Löscht eine Liste. Artikel, die es auch in einem anderen Laden geben soll, bleiben dort stehen. */
  deleteList(id) {
    const list = this.list(id);
    if (!list) return;
    const chainId = list.default_chain_id;
    const items = chainId ? this.items.filter((item) => !item.checked && item.chain_ids.includes(chainId)) : [];
    this.put('shopping_list', { ...list, deleted_at: this.stamp() });
    for (const item of items) {
      const occasionId = this.isOccasion(item.list_id) ? item.list_id : null;
      const rest = item.chain_ids.filter((other) => other !== chainId);
      if (occasionId || rest.length) this.assign(item.id, place(occasionId, rest));
    }
  }

  /** Jeder Laden bekommt eine Liste, sobald er gebraucht wird. */
  shopList(chainId) {
    const chain = this.chain(chainId);
    return this.listForChain(chainId) ?? (chain && this.newList(chain.name, chainId));
  }

  addShop(name) {
    const known = this.chains.find((chain) => normalize(chain.name) === normalize(name));
    const color = SHOP_COLORS[this.chains.length % SHOP_COLORS.length];
    const chain = known ?? this.put('chain', {
      id: crypto.randomUUID(), name: name.trim(), color: parseInt(`FF${color.slice(1)}`, 16) | 0, created_by: this.meId, deleted_at: null,
      category_ids: this.categories.filter((category) => category.level === 2).map((category) => category.id),
    });
    return this.shopList(chain.id);
  }

  // --- Artikel ----------------------------------------------------------------------------------

  /**
   * Schnelleingabe: "2x Hafermilch". Menge und Kategorie werden soweit möglich ergänzt.
   * Im Topf kommt Neues gleich in alle Läden, die es führen. `evenIfElsewhere` trägt es auch dann ein, wenn es schon woanders steht.
   * Antwort: { kind: 'added' | 'exists' | 'joined' | 'elsewhere', name, listName?, shops? } oder null bei leerem Text.
   */
  quickAdd(listId, text, evenIfElsewhere = false) {
    const parsed = parseEntry(text);
    if (!parsed.name) return null;
    if (!evenIfElsewhere && this.isInbox(listId)) {
      // Wer "Milch" eintippt, soll erfahren, dass sie schon auf der Rewe-Liste steht.
      const key = normalize(parsed.name);
      const others = this.items.filter((item) => !item.checked && !this.isInbox(item.list_id) && normalize(item.name) === key);
      const other = others.find((item) => !this.isOccasion(item.list_id)) ?? others[0];
      // Mit Menge ist bei einem Laden gemeint, wie viel es werden soll. Das erledigt add.
      if (other && (parsed.quantity == null || this.isOccasion(other.list_id))) return { kind: 'elsewhere', id: other.id, name: other.name, listName: this.describe(this.placeOf(other)) || this.list(other.list_id).name };
    }
    return this.add(listId, capitalize(parsed.name).slice(0, 120), parsed.quantity, parsed.unit, evenIfElsewhere);
  }

  add(listId, name, quantity = null, unit = null, evenIfElsewhere = false) {
    const key = normalize(name);
    const chainId = this.list(listId).default_chain_id;
    const same = this.items.filter((item) => !item.checked && normalize(item.name) === key);
    // Dasselbe bei einem anderen Laden. Anlässe zählen nicht, dort soll es getrennt bleiben.
    // Private Listen auch nicht: Was nur dort steht, sieht sonst niemand im Haushalt.
    const inShops = this.isPrivate(listId) ? [] : same.filter((item) => item.list_id !== listId && !this.isPrivate(item.list_id) && this.list(item.list_id).default_chain_id);
    const elsewhere = chainId ? inShops : [];
    const inbox = this.isInbox(listId);
    const distributed = inbox && !evenIfElsewhere ? inShops[0] : null;
    const existing = same.find((item) => item.list_id === listId) ?? distributed ?? elsewhere.find((item) => item.chain_ids.includes(chainId));
    if (existing) {
      if (quantity != null) this.put('item', { ...existing, quantity, unit });
      return { kind: 'exists', id: existing.id, name: existing.name };
    }
    // Mit eigener Menge ist wohl ein zweiter Einkauf gemeint, ohne reicht es, ihn hier oder dort zu bekommen.
    if (elsewhere.length && quantity == null && !elsewhere[0].only_at_chain) {
      const item = elsewhere[0];
      this.assign(item.id, place(null, [...item.chain_ids, chainId]));
      return { kind: 'joined', id: item.id, name: item.name };
    }
    const shops = inbox ? this.carriers(name) : [];
    const product = this.products.guess(name);
    // Nur verknüpfen, wenn es wirklich dieses Produkt ist, nicht bloß eine Vermutung zur Kategorie.
    const known = product && normalize(product.name) === key ? this.keep(product) : null;
    const item = this.put('item', {
      id: crypto.randomUUID(), list_id: listId, name, quantity, unit, category_id: product?.category_id ?? null,
      icon: product?.icon ?? null, color: product?.color ?? null, note: null, url: null,
      product_id: known?.id ?? null,
      only_at_chain: false, added_by: this.meId, checked: false, checked_by: null, checked_at: null, checked_store_id: null, checked_chain_id: null,
      created_at: this.stamp(), deleted_at: null, chain_ids: chainId ? [chainId] : [], requesters: [],
    });
    if (shops.length) this.assign(item.id, place(null, shops));
    return { kind: 'added', id: item.id, name, shops: this.describe(place(null, shops)) };
  }

  /** Ordnet einen Artikel einem Anlass und beliebig vielen Läden zu. */
  assign(id, target) {
    const item = this.item(id);
    if (!item) return;
    const chainIds = [...new Set(target.chainIds)].filter((chainId) => this.chain(chainId));
    const shops = chainIds.map((chainId) => this.shopList(chainId));
    const current = this.list(item.list_id);
    // Bleibt möglichst, wo er ist, sonst würde der Abgleich unnötig viel übertragen.
    const stays = current && chainIds.includes(current.default_chain_id) ? current : null;
    const home = this.list(target.occasionId) ?? stays ?? shops[0] ?? this.inbox;
    this.put('item', { ...item, list_id: home.id, chain_ids: chainIds, only_at_chain: item.only_at_chain && chainIds.length > 0 });
  }

  /** Ziehen mit der Maus: aus `from` heraus nach `to`. Weitere Läden und der Anlass bleiben, wenn sie nicht gemeint sind. */
  move(id, from, to) {
    const item = this.item(id);
    if (!item || from?.id === to.id) return;
    const now = this.placeOf(item);
    if (to.is_inbox) return this.assign(id, place());
    if (!to.default_chain_id) return this.assign(id, place(to.id, now.chainIds));
    this.assign(id, place(now.occasionId, [...now.chainIds.filter((chainId) => chainId !== from?.default_chain_id), to.default_chain_id]));
  }

  setChecked(id, checked) {
    const item = this.item(id);
    if (!item || item.checked === checked) return;
    if (!checked && this.now() - time(item.checked_at) > HALF_DAY) {
      // Wieder nötig, nicht verklickt: Der alte Kauf bleibt stehen, sonst ginge der Rhythmus verloren.
      this.put('item', {
        ...item, id: crypto.randomUUID(), checked: false, checked_by: null, checked_at: null, checked_store_id: null, checked_chain_id: null,
        added_by: this.meId, created_at: this.stamp(),
      });
      return;
    }
    this.put('item', { ...item, checked, checked_by: checked ? this.meId : null, checked_at: checked ? this.stamp() : null, checked_store_id: null, checked_chain_id: null });
  }

  setQuantity(id, quantity) {
    const item = this.item(id);
    if (item && item.quantity !== quantity) this.put('item', { ...item, quantity });
  }

  /**
   * Trägt etwas ein und legt dabei Kategorie, Icon und Farbe fest. look: { category_id, icon, color }. Steht es schon
   * irgendwo, bekommt es das Aussehen dort.
   */
  addWithLook(listId, text, look, evenIfElsewhere = false) {
    const result = this.quickAdd(listId, text, evenIfElsewhere);
    const item = this.item(result?.id);
    if (item) this.updateItem(item.id, { ...look, name: item.name, place: this.placeOf(item) });
    return result;
  }

  /** draft: name, quantity, unit, category_id, icon, color, note, url, only_at_chain, requesters, place */
  updateItem(id, draft) {
    const old = this.item(id);
    if (!old) return;
    const { place: target, ...fields } = draft;
    // Eigene Produkte sehen alle im Haushalt, und ihr Name könnte ein Geschenk verraten.
    const isPrivate = this.isPrivate(target.occasionId ?? old.list_id);
    const product = this.keep(isPrivate ? this.products.exact(draft.name) : this.learnLook(draft.name, draft, old));
    this.put('item', { ...old, ...fields, product_id: product?.id ?? null });
    this.assign(id, target);
  }

  deleteItem(id) {
    const item = this.item(id);
    if (item) this.put('item', { ...item, deleted_at: this.stamp() });
  }

  /** Merkt sich selbst gewählte Kategorie, Icon und Farbe als eigenes Produkt, damit sie nächstes Mal stimmen. */
  learnLook(name, draft, old) {
    const known = this.products.exact(name);
    // Eine Kategorie wegzulassen verlernt sie nicht, Icon und Farbe schon: Dann gelten wieder die der Kategorie.
    const look = { category_id: draft.category_id ?? known?.category_id ?? null, icon: draft.icon ?? null, color: draft.color ?? null };
    const same = (row) => look.category_id === (row?.category_id ?? null) && look.icon === (row?.icon ?? null) && look.color === (row?.color ?? null);
    if (same(known) || (same(old) && normalize(name) === normalize(old.name))) return known;
    // Ohne Person (noch kein Handy verbunden) lässt sich Eigenes nicht vom Startkatalog unterscheiden.
    if (known && (known.created_by || !this.meId)) return this.put('product', { ...known, ...look });
    return this.put('product', { id: crypto.randomUUID(), name, ...look, created_by: this.meId, deleted_at: null });
  }
}
