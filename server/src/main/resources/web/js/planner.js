// Gerichte-Planer: sieben Tage mit Mahlzeiten, ihre Zutaten und der Weg auf die Einkaufsliste. Gerechnet wird in meals.js.
import { h, icon, replaceContent, toast } from './dom.js';
import { categoryTile } from './looks.js';
import {
  SLOTS, addDays, dayOf, deleteDish, deleteMeal, describeNeeds, dishes, findDish, mergeEntries, missingFor, needsOf, plannedMeals, saveDish, saveMeal, scaleQuantity,
  shopFor, shortDay, stateOf, totalText,
} from './meals.js';
import { entryBox, openDialog } from './parts.js';
import { UNIT_CHOICES, capitalize, formatNumber, formatQuantity, normalize, parseEntry, parseQuantity, splitEntries } from './text.js';

const DAYS = 7;
const MAX_DISHES = 8; // gespeicherte Gerichte zum Antippen beim Planen
const STATES = { home: 'zu Hause', list: 'auf der Einkaufsliste', bought: 'eingekauft' };

const today = () => dayOf(Date.now());
const longDay = (day) => new Date(`${day}T12:00:00`).toLocaleDateString('de', { weekday: 'long', day: 'numeric', month: 'long' });
const dayAndMonth = (day) => new Date(`${day}T12:00:00`).toLocaleDateString('de', { day: 'numeric', month: 'long' });
const countIngredients = (n) => (n === 1 ? '1 Zutat' : `${n} Zutaten`);

/** Wofür ein Artikel gebraucht wird, für das Fenster des Artikels. Leer, wenn für nichts Geplantes. */
export function needsBox(book, item) {
  const needs = needsOf(book, item.id);
  if (!needs.length) return null;
  const total = needs.length > 1 && totalText(needs.map((need) => need.entry));
  return h('div', { class: 'wide needs' },
    h('h3', {}, icon('tools-kitchen-2'), 'Gebraucht für'),
    h('ul', {}, needs.map(({ meal, entry }) => h('li', {}, h('span', {}, `${meal.name}, ${shortDay(meal.day, today())}`), h('span', { class: 'amount' }, formatQuantity(entry.quantity, entry.unit) ?? 'ohne Menge')))),
    total && h('p', { class: 'needs-total' }, h('span', {}, 'Zusammen'), h('span', { class: 'amount' }, total)));
}

/** Die Ansicht. `change` ändert, zeigt und speichert, siehe app.js. */
export function newPlanner(book, change) {
  let start = today();
  const range = h('p', { class: 'muted' });
  const move = (count) => { start = count ? addDays(start, count) : today(); render(); };
  const now = h('button', { type: 'button', class: 'plain', onclick: () => move(0) }, 'Heute');
  const banner = h('div', { class: 'panel shop-for', hidden: true });
  const days = h('div', { class: 'days' });
  const saved = h('section', { class: 'group dishes', 'aria-label': 'Gespeicherte Gerichte' });

  const plan = (day, meal, dish) => mealDialog(book, change, { day, meal, dish });

  const mealRow = (meal) => {
    const states = meal.items.map((entry) => stateOf(book, entry));
    const missing = states.filter((state) => state === 'missing').length;
    const status = !meal.items.length ? 'Noch keine Zutaten'
      : missing ? `${missing} von ${countIngredients(meal.items.length)} noch nicht auf der Einkaufsliste`
        : states.includes('list') ? `${countIngredients(meal.items.length)}, alles auf der Einkaufsliste` : `${countIngredients(meal.items.length)}, alles da`;
    return h('li', {}, h('button', { type: 'button', class: 'meal', 'data-key': `meal ${meal.id}`, onclick: () => plan(meal.day, meal) },
      h('span', { class: 'item-text' },
        meal.slot && h('span', { class: 'meal-slot' }, SLOTS[meal.slot] ?? meal.slot),
        h('span', { class: 'item-name' }, meal.name),
        h('span', { class: 'item-details' }, status)),
      icon('chevron-right')));
  };

  const dayPanel = (day, meals) => h('section', { class: `panel day ${day === today() ? 'today' : ''} ${day < today() ? 'past' : ''}` },
    h('header', {}, h('h3', {}, day === today() ? `Heute, ${dayAndMonth(day)}` : longDay(day)),
      h('button', { type: 'button', class: 'plain add-meal', 'data-key': `add ${day}`, 'aria-label': `Mahlzeit am ${longDay(day)} planen`, onclick: () => plan(day) }, icon('plus'), 'Mahlzeit')),
    meals.length > 0 && h('ul', {}, meals.map(mealRow)));

  const dishRow = (dish) => h('li', { class: 'item' },
    h('span', { class: 'item-text' }, h('span', { class: 'item-name' }, dish.name), h('span', { class: 'item-details' }, dish.items.map((entry) => entry.name).join(', '))),
    h('button', { type: 'button', class: 'soft', 'aria-label': `${dish.name} planen`, 'data-key': `plan ${dish.id}`, onclick: () => plan(start < today() ? today() : start, null, dish) }, 'Planen'),
    h('button', { type: 'button', class: 'round quiet', 'aria-label': `${dish.name} löschen`, 'data-key': `drop ${dish.id}`, onclick: () => change(() => deleteDish(book, dish.id), `${dish.name} gelöscht`) }, icon('trash')));

  function render() {
    const shown = Array.from({ length: DAYS }, (_, i) => addDays(start, i));
    const short = (day) => new Date(`${day}T12:00:00`).toLocaleDateString('de', { day: 'numeric', month: 'short' });
    range.textContent = `${short(shown[0])} bis ${short(shown.at(-1))}`;
    now.hidden = start === today();
    const meals = plannedMeals(book).filter((meal) => meal.day >= shown[0] && meal.day <= shown.at(-1));
    replaceContent(days, shown.map((day) => dayPanel(day, meals.filter((meal) => meal.day === day))));

    // Was gestern gekocht wurde, muss niemand mehr einkaufen.
    const ahead = meals.filter((meal) => meal.day >= today());
    const missing = missingFor(book, ahead);
    banner.hidden = !missing.length;
    replaceContent(banner, [
      h('p', {}, missing.length === 1 ? '1 Zutat steht noch nicht auf der Einkaufsliste.' : `${missing.length} Zutaten stehen noch nicht auf der Einkaufsliste.`),
      h('button', { type: 'button', class: 'main', 'data-key': 'shop', onclick: () => shopDialog(book, change, ahead) }, 'Zutaten einkaufen'),
    ]);

    const all = dishes(book);
    saved.hidden = !all.length;
    replaceContent(saved, [h('h3', {}, 'Gespeicherte Gerichte'), h('ul', { class: 'items panel' }, all.map(dishRow))]);
  }

  return {
    key: 'gerichte',
    children: [
      h('header', { class: 'list-head' }, h('div', { class: 'list-title' }, h('h2', {}, 'Gerichte-Planer'), range), now,
        h('button', { type: 'button', class: 'round quiet back', 'aria-label': 'Sieben Tage zurück', onclick: () => move(-DAYS) }, icon('chevron-right')),
        h('button', { type: 'button', class: 'round quiet', 'aria-label': 'Sieben Tage weiter', onclick: () => move(DAYS) }, icon('chevron-right'))),
      banner, days, saved,
    ],
    render,
  };
}

/** Was auf die Einkaufsliste soll. Gleiche Zutaten stehen einmal da, mit der ganzen Menge. */
function shopDialog(book, change, meals) {
  const wanted = missingFor(book, meals);
  const rows = wanted.map((want) => {
    const box = h('input', { type: 'checkbox', checked: true, onchange: () => count() });
    const product = book.products.guess(want.name);
    const total = totalText(want.uses.map((use) => use.entry));
    const already = want.item && `Steht schon${want.item.quantity == null ? '' : ` mit ${formatQuantity(want.item.quantity, want.item.unit)}`} auf der Liste${total ? ', das kommt dazu' : ''}`;
    return { want, box, row: h('label', { class: 'want' }, box, categoryTile(book, product?.category_id, product ?? undefined),
      h('span', { class: 'item-text' }, h('span', { class: 'item-name' }, want.name), h('span', { class: 'item-details' }, `Für ${describeNeeds(want.uses, today())}`), already && h('span', { class: 'item-details' }, already)),
      total && h('span', { class: 'amount' }, total)) };
  });
  const count = () => {
    const chosen = rows.filter((row) => row.box.checked).length;
    document.querySelector('#dialog footer .main').textContent = chosen ? `${countIngredients(chosen)} eintragen` : 'Alles zu Hause';
  };
  openDialog('Zutaten einkaufen', h('div', { class: 'wants' }, h('p', { class: 'muted' }, 'Nimm den Haken weg, wenn noch genug zu Hause ist.'), rows.map((row) => row.row)), {
    onSave: () => {
      const chosen = rows.filter((row) => row.box.checked).map((row) => row.want);
      const atHome = rows.filter((row) => !row.box.checked).map((row) => row.want);
      change(() => shopFor(book, chosen, atHome), chosen.length ? `${countIngredients(chosen.length)} auf die Einkaufsliste gesetzt` : 'Als vorhanden vermerkt');
    },
  });
  count();
}

/** Eine Mahlzeit planen oder ändern. `dish` füllt sie mit einem gespeicherten Gericht. */
function mealDialog(book, change, { day, meal, dish }) {
  const name = h('input', { value: meal?.name ?? '', maxlength: '80', required: true, autocomplete: 'off', placeholder: 'Zum Beispiel Lasagne' });
  const date = h('input', { type: 'date', value: day, required: true });
  const slot = h('select', {}, h('option', { value: '' }, 'Ohne Angabe'), Object.entries(SLOTS).map(([value, label]) => h('option', { value, selected: value === (meal ? meal.slot : null) }, label)));
  const servings = h('input', { type: 'number', min: '1', max: '50', required: true, value: String(meal?.servings ?? dish?.servings ?? 4) });
  let entries = (meal?.items ?? []).map((entry) => ({ ...entry }));
  // Umgerechnet wird immer von hier aus, sonst wüchse der Rundungsfehler mit jedem Klick.
  let base = { servings: Number(servings.value), entries };
  const rebase = () => { base = { servings: Number(servings.value) || base.servings, entries: entries.map((entry) => ({ ...entry })) }; };

  const suggestions = h('div', { class: 'wide', role: 'group', 'aria-label': 'Gespeicherte Gerichte' });
  const list = h('ul', { class: 'wide ingredients' });
  const keep = h('input', { type: 'checkbox' });
  const keepText = h('span', {});

  const fill = (chosen) => {
    name.value = chosen.name;
    const people = Number(servings.value) || chosen.servings;
    base = { servings: chosen.servings, entries: chosen.items.map((entry) => ({ ...entry })) };
    entries = base.entries.map((entry) => ({ ...entry, quantity: scaleQuantity(entry.quantity, entry.unit, chosen.servings, people) }));
    draw();
  };
  const drawName = () => {
    const query = normalize(name.value);
    // Wer schon Zutaten hat, will sie nicht aus Versehen ersetzen.
    const hits = entries.length ? [] : dishes(book).filter((row) => normalize(row.name).includes(query)).slice(0, MAX_DISHES);
    suggestions.hidden = !hits.length;
    suggestions.replaceChildren(h('h3', {}, 'Gespeicherte Gerichte'), h('div', { class: 'chips' }, hits.map((row) => h('button', { type: 'button', class: 'chip often-chip', onclick: () => fill(row) }, row.name))));
    keepText.textContent = findDish(book, name.value) ? 'Gespeichertes Gericht mit diesem Stand überschreiben' : 'Als Gericht speichern, um es wieder zu planen';
  };
  const ingredient = (entry) => {
    const product = book.products.guess(entry.name);
    const state = STATES[stateOf(book, entry)];
    const quantity = h('input', { value: entry.quantity == null ? '' : formatNumber(entry.quantity), inputmode: 'decimal', autocomplete: 'off', 'aria-label': `Menge ${entry.name}`, oninput: () => {
      const value = parseQuantity(quantity.value);
      quantity.setCustomValidity(quantity.value.trim() && value == null ? 'Bitte eine Zahl eintragen, zum Beispiel 1,5' : '');
      entry.quantity = value;
      rebase();
    } });
    const units = entry.unit && !UNIT_CHOICES.includes(entry.unit) ? [...UNIT_CHOICES, entry.unit] : UNIT_CHOICES;
    const unit = h('select', { 'aria-label': `Einheit ${entry.name}`, onchange: () => { entry.unit = unit.value || null; rebase(); } }, h('option', { value: '' }, '×'), units.map((u) => h('option', { value: u, selected: u === entry.unit }, u)));
    const home = h('button', { type: 'button', class: 'chip mini', 'aria-pressed': String(!!entry.at_home), 'aria-label': `${entry.name} ist zu Hause`, onclick: () => { entry.at_home = !entry.at_home; rebase(); draw(); } }, 'zu Hause');
    return h('li', {},
      categoryTile(book, product?.category_id, product ?? undefined),
      h('span', { class: 'item-text' }, h('span', { class: 'item-name' }, entry.name), state && !entry.at_home && h('span', { class: 'item-details' }, state)),
      h('span', { class: 'ingredient-fields' }, quantity, unit, home,
        h('button', { type: 'button', class: 'round quiet', 'aria-label': `${entry.name} entfernen`, onclick: () => { entries = entries.filter((other) => other !== entry); rebase(); draw(); } }, icon('x'))));
  };
  const draw = () => { drawName(); list.replaceChildren(...entries.map(ingredient)); };

  const add = (text) => {
    const added = splitEntries(text).map(parseEntry).filter((entry) => entry.name).map((entry) => ({ ...entry, name: capitalize(entry.name).slice(0, 120), at_home: false }));
    entries = mergeEntries([...entries, ...added]);
    rebase();
    draw();
  };
  const entry = entryBox(book, 'Zutat, zum Beispiel 500 g Hackfleisch', add, true);
  const pending = () => entry.querySelector('input').value;

  name.addEventListener('input', drawName);
  servings.addEventListener('input', () => {
    const people = Number(servings.value);
    if (!Number.isInteger(people) || people < 1) return;
    entries = base.entries.map((row) => ({ ...row, quantity: scaleQuantity(row.quantity, row.unit, base.servings, people) }));
    draw();
  });

  openDialog(meal ? 'Mahlzeit bearbeiten' : 'Mahlzeit planen', h('div', { class: 'fields' },
    h('label', { class: 'wide' }, 'Was gibt es?', name),
    suggestions,
    h('label', {}, 'Tag', date), h('label', {}, 'Wann', slot),
    h('label', {}, 'Für wie viele Personen', servings),
    h('h3', { class: 'wide' }, 'Zutaten'),
    h('div', { class: 'wide' }, entry),
    list,
    h('label', { class: 'check wide' }, keep, keepText),
  ), {
    more: meal ? [['Löschen', () => change(() => deleteMeal(book, meal.id), `${meal.name} gelöscht`)]] : [],
    onSave: () => {
      if (!name.value.trim()) return false;
      // Getippt, aber nicht mit + übernommen: Das war trotzdem gemeint.
      if (pending().trim()) add(pending());
      const draft = { day: date.value, slot: slot.value || null, name: name.value.trim(), servings: Number(servings.value), items: entries };
      let result;
      change(() => {
        result = saveMeal(book, meal?.id ?? null, draft);
        if (keep.checked) saveDish(book, draft);
      });
      const missing = missingFor(book, [result]).length;
      if (missing && result.day >= today()) toast(`${result.name} ist geplant.`, `${countIngredients(missing)} einkaufen`, () => shopDialog(book, change, [book.find('meal', result.id)].filter(Boolean)));
      else toast(`${result.name} ist geplant.`);
    },
  });
  draw();
  if (dish) fill(dish);
  if (!meal && !dish) name.focus();
}
