// Gerichte-Planer: Mahlzeiten je Tag, ihre Zutaten und was davon auf die Einkaufsliste gehört. Kennt die Oberfläche nicht.
// Entspricht domain/Meals.kt und dem Abschnitt „Gerichte-Planer“ in data/Repository.kt der App, dazu assistants/MealService.kt des Servers. Immer alle ändern.
import { capitalize, formatQuantity, joinNames, normalize } from './text.js';

/** Wann am Tag. Leer = ohne Angabe. Von jedem darf ein Tag beliebig viele haben. */
export const SLOTS = { breakfast: 'Frühstück', lunch: 'Mittagessen', dinner: 'Abendessen', snack: 'Zwischendurch' };
const SLOT_ORDER = [...Object.keys(SLOTS), null];

// --- Mengen -------------------------------------------------------------------------------------

const MEASURES = { g: ['g', 1], kg: ['g', 1000], ml: ['ml', 1], l: ['ml', 1000], Stück: [null, 1] };
const LARGE = { g: 'kg', ml: 'l' };
const measure = (unit) => MEASURES[unit] ?? [unit ?? null, 1];
const round = (value) => Math.round(value * 1000) / 1000;
const NOTHING = { quantity: null, unit: null };

/** Lässt sich zusammenzählen: 500 g und 1 kg ja, 500 g und 2 Stück nicht. */
export const isSameKind = (a, b) => measure(a.unit)[0] === measure(b.unit)[0];

function combine(a, b, sign) {
  const [base, factor] = measure(a.unit);
  const value = a.quantity * factor + sign * b.quantity * measure(b.unit)[1];
  if (!LARGE[base]) return { quantity: round(value), unit: a.unit ?? b.unit };
  return value >= 1000 ? { quantity: round(value / 1000), unit: LARGE[base] } : { quantity: round(value), unit: base };
}

/** Zählt zusammen. Was nicht zusammenpasst, lässt die erste Menge, wie sie ist. */
export function addAmount({ quantity, unit }, more) {
  const amount = { quantity, unit };
  if (more.quantity == null) return amount;
  if (quantity == null) return { quantity: more.quantity, unit: more.unit };
  return isSameKind(amount, more) ? combine(amount, more, 1) : amount;
}

/** Zieht ab. Bleibt nichts übrig, ist die Menge leer. */
export function subtractAmount({ quantity, unit }, less) {
  const amount = { quantity, unit };
  if (quantity == null || less.quantity == null || !isSameKind(amount, less)) return amount;
  const rest = combine(amount, less, -1);
  return rest.quantity > 0 ? rest : NOTHING;
}

/** Zusammengezählt, je Art eine Menge: 500 g und 2 Stück bleiben zwei. */
export function totals(amounts) {
  const sums = [];
  for (const amount of amounts) {
    if (amount.quantity == null) continue;
    const index = sums.findIndex((sum) => isSameKind(sum, amount));
    if (index < 0) sums.push({ quantity: amount.quantity, unit: amount.unit });
    else sums[index] = addAmount(sums[index], amount);
  }
  return sums;
}

export const totalText = (amounts) => totals(amounts).map((sum) => formatQuantity(sum.quantity, sum.unit)).join(' + ');

/** Rechnet eine Zutat auf eine andere Personenzahl um. Stückzahlen werden aufgerundet, halbe Eier gibt es nicht. */
export function scaleQuantity(quantity, unit, from, to) {
  if (quantity == null || from === to || from <= 0) return quantity;
  const exact = quantity * to / from;
  if (unit === 'g' || unit === 'ml') return exact >= 50 ? Math.round(exact / 5) * 5 : Math.max(Math.round(exact), 1);
  if (unit === 'kg' || unit === 'l') return Math.max(Math.round(exact * 20) / 20, 0.05);
  return Math.ceil(exact - 1e-6);
}

/** Dieselbe Zutat zweimal in einer Mahlzeit wird zu einer, wenn sich die Mengen zusammenzählen lassen. */
export function mergeEntries(entries) {
  const merged = [];
  for (const entry of entries) {
    const index = merged.findIndex((other) => normalize(other.name) === normalize(entry.name) && (other.quantity == null || entry.quantity == null || isSameKind(other, entry)));
    if (index < 0) merged.push(entry);
    else merged[index] = { ...merged[index], ...addAmount(merged[index], entry) };
  }
  return merged;
}

// --- Tage ---------------------------------------------------------------------------------------

/** Tage sind Texte wie "2026-12-30", in der Zeitzone des Geräts. */
export function dayOf(time) {
  const date = new Date(time);
  return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`;
}
const noon = (day) => new Date(`${day}T12:00:00`);
export function addDays(day, count) {
  const date = noon(day);
  date.setDate(date.getDate() + count);
  return dayOf(date);
}

const WEEKDAYS = ['So', 'Mo', 'Di', 'Mi', 'Do', 'Fr', 'Sa'];
/** Kurz für Hinweise: "heute", "morgen", "Fr" und ab einer Woche "Fr 9.1." */
export function shortDay(day, today) {
  if (day === today) return 'heute';
  if (day === addDays(today, 1)) return 'morgen';
  if (day === addDays(today, -1)) return 'gestern';
  const date = noon(day);
  const weekday = WEEKDAYS[date.getDay()];
  return day > today && day < addDays(today, 7) ? weekday : `${weekday} ${date.getDate()}.${date.getMonth() + 1}.`;
}

// --- Nachsehen ----------------------------------------------------------------------------------

/** Alle geplanten Mahlzeiten, nach Tag, Tageszeit und Anlage. */
export const plannedMeals = (book) => book.cached('meals', () => book.live('meal').toSorted((a, b) =>
  (a.day < b.day ? -1 : a.day > b.day ? 1 : 0) || SLOT_ORDER.indexOf(a.slot ?? null) - SLOT_ORDER.indexOf(b.slot ?? null) ||
  Date.parse(a.created_at) - Date.parse(b.created_at) || (a.id < b.id ? -1 : 1)));

/** Gespeicherte Gerichte. In der App heißen sie Vorlagen und Rezepte. */
export const dishes = (book) => book.live('template').toSorted((a, b) => a.name.localeCompare(b.name, 'de'));
export const findDish = (book, name) => book.live('template').find((dish) => normalize(dish.name) === normalize(name)) ?? null;

/** Wofür ein Artikel gebraucht wird: [{ meal, entry }], nächste Mahlzeit zuerst. */
export function needsOf(book, itemId) {
  const all = book.cached('needs', () => {
    const found = new Map();
    for (const meal of plannedMeals(book)) {
      for (const entry of meal.items) if (entry.item_id && !entry.at_home) found.set(entry.item_id, [...(found.get(entry.item_id) ?? []), { meal, entry }]);
    }
    return found;
  });
  return all.get(itemId) ?? [];
}

/** "Lasagne (heute, 500 g) und Suppe (Fr, 200 g)". Bei nur einer Mahlzeit steht die Menge schon am Artikel. */
export function describeNeeds(needs, today) {
  return joinNames(needs.map(({ meal, entry }) => {
    const amount = needs.length > 1 && formatQuantity(entry.quantity, entry.unit);
    return `${meal.name} (${[shortDay(meal.day, today), amount].filter(Boolean).join(', ')})`;
  }));
}

/** Wie weit eine Zutat ist: 'home' = zu Hause, 'list' = auf der Einkaufsliste, 'bought' = gekauft, 'missing' = noch nirgends. */
export function stateOf(book, entry) {
  if (entry.at_home) return 'home';
  const item = book.item(entry.item_id);
  if (!item) return 'missing';
  return item.checked ? 'bought' : 'list';
}

/** Der offene Artikel, zu dem eine Zutat dazukommt. Anlässe und private Listen bleiben getrennt. */
const openItem = (book, name) => book.items.find((item) => !item.checked && normalize(item.name) === normalize(name) && !book.isPrivate(item.list_id) && !book.isOccasion(item.list_id)) ?? null;

/** Was für diese Mahlzeiten noch fehlt, jede Zutat einmal: [{ key, name, uses: [{ meal, entry }], item }]. item = steht schon offen da. */
export function missingFor(book, meals) {
  const found = new Map();
  for (const meal of meals) {
    for (const entry of meal.items) {
      if (stateOf(book, entry) !== 'missing') continue;
      const key = normalize(entry.name);
      if (!found.has(key)) found.set(key, { key, name: entry.name, uses: [], item: openItem(book, entry.name) });
      found.get(key).uses.push({ meal, entry });
    }
  }
  return [...found.values()];
}

// --- Ändern -------------------------------------------------------------------------------------

const putAmount = (book, item, { quantity, unit }) => {
  if (item.quantity !== quantity || item.unit !== unit) book.put('item', { ...item, quantity, unit });
};

/** Eine Zutat fällt weg. Ihr Anteil am Artikel auch, und steht der nur ihretwegen da, verschwindet er ganz. */
function release(book, mealId, entry) {
  const item = book.item(entry.item_id);
  if (!item || item.checked) return;
  const others = needsOf(book, item.id).filter((need) => need.meal.id !== mealId || need.entry !== entry);
  if (!others.length && entry.item_created) return book.deleteItem(item.id);
  const rest = subtractAmount(item, entry);
  // Bleibt nichts übrig, zählt, was die anderen brauchen, etwa bei einer anderen Einheit.
  putAmount(book, item, rest.quantity == null ? totals(others.map((need) => need.entry))[0] ?? rest : rest);
}

/**
 * Speichert eine Mahlzeit. draft: { day, slot, name, servings, items: [{ name, quantity, unit, at_home }] }. Steht eine Zutat
 * schon auf der Einkaufsliste, ändert sich dort die Menge mit. Gekauftes bleibt gekauft.
 */
export function saveMeal(book, id, draft) {
  const old = book.find('meal', id);
  const rest = [...(old?.items ?? [])];
  const items = mergeEntries(draft.items).map((entry) => {
    const index = rest.findIndex((other) => normalize(other.name) === normalize(entry.name));
    const known = index < 0 ? null : rest.splice(index, 1)[0];
    const next = { name: capitalize(entry.name.trim()).slice(0, 120), quantity: entry.quantity ?? null, unit: entry.unit ?? null, at_home: !!entry.at_home, item_id: null, item_created: false };
    if (!known) return next;
    const item = book.item(known.item_id);
    if (next.at_home) release(book, id, known);
    else if (item) {
      if (!item.checked && (known.quantity !== next.quantity || known.unit !== next.unit)) {
        const others = needsOf(book, item.id).filter((need) => need.entry !== known);
        const without = subtractAmount(item, known);
        putAmount(book, item, addAmount(without.quantity == null ? totals(others.map((need) => need.entry))[0] ?? without : without, next));
      }
      return { ...next, item_id: known.item_id, item_created: known.item_created };
    }
    return next;
  });
  rest.forEach((entry) => release(book, id, entry));
  return book.put('meal', {
    ...(old ?? { id: crypto.randomUUID(), created_by: book.meId, created_at: book.stamp(), deleted_at: null }),
    day: draft.day, slot: draft.slot || null, name: draft.name.trim().slice(0, 80), servings: draft.servings, items,
  });
}

export function deleteMeal(book, id) {
  const meal = book.find('meal', id);
  if (!meal) return;
  // Zuerst löschen, dann zählt sie bei „wofür noch“ nicht mehr mit.
  book.put('meal', { ...meal, deleted_at: book.stamp() });
  meal.items.forEach((entry) => release(book, id, entry));
}

/** Setzt Zutaten aus missingFor auf die Einkaufsliste, jede einmal mit der ganzen Menge. `atHome` sind die, die noch da sind. */
export function shopFor(book, wanted, atHome = []) {
  const links = new Map(); // Zutat -> was sich an ihr ändert
  for (const { name, uses } of wanted) {
    const { kind, id } = book.add(book.inbox.id, name);
    const needs = needsOf(book, id);
    const created = kind === 'added' || (needs.length > 0 && needs.every((need) => need.entry.item_created));
    putAmount(book, book.item(id), uses.reduce((sum, { entry }) => addAmount(sum, entry), book.item(id)));
    uses.forEach(({ entry }) => links.set(entry, { item_id: id, item_created: created, at_home: false }));
  }
  atHome.forEach(({ uses }) => uses.forEach(({ entry }) => links.set(entry, { item_id: null, item_created: false, at_home: true })));
  for (const meal of new Set([...wanted, ...atHome].flatMap(({ uses }) => uses.map((use) => use.meal)))) {
    book.put('meal', { ...meal, items: meal.items.map((entry) => ({ ...entry, ...links.get(entry) })) });
  }
}

/** Speichert ein Gericht zum Wiederverwenden. Gibt es den Namen schon, gilt die neue Fassung. */
export function saveDish(book, { name, servings, items }) {
  const old = findDish(book, name);
  return book.put('template', {
    ...(old ?? { id: crypto.randomUUID(), visibility: 'household', created_by: book.meId, deleted_at: null }),
    name: name.trim().slice(0, 80), servings,
    items: mergeEntries(items).map((entry) => ({ name: capitalize(entry.name.trim()).slice(0, 120), quantity: entry.quantity ?? null, unit: entry.unit ?? null })),
  });
}

export function deleteDish(book, id) {
  const dish = book.find('template', id);
  if (dish) book.put('template', { ...dish, deleted_at: book.stamp() });
}
