// Bausteine der Oberfläche: Eingabefeld mit Vorschlägen, Auswahl von Läden und Listen, Fenster zum Bearbeiten.
import { byId, h, icon } from './dom.js';
import { place } from './logic.js';
import { categoryTile, lookFields } from './looks.js';
import { UNIT_CHOICES, capitalize, formatNumber, formatQuantity, lastEntry, normalize, parseEntry, parseQuantity, stepQuantity } from './text.js';

const hex = (color) => `#${(color & 0xffffff).toString(16).padStart(6, '0')}`;

/** Setzt die Farbe eines Ladens und dazu helle oder dunkle Schrift. */
export function paint(element, chain) {
  const channel = (shift) => {
    const value = ((chain.color >> shift) & 255) / 255;
    return value <= 0.03928 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4;
  };
  const light = 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0) > 0.4;
  element.style.setProperty('--shop', hex(chain.color));
  element.style.setProperty('--on-shop', light ? '#231A0E' : '#FFFFFF');
  return element;
}

export const badge = (chain, only = false) => paint(h('span', { class: 'badge' }, only ? `nur ${chain.name}` : chain.name), chain);

/** Quadrat in der Farbe des Ladens mit seinem Anfangsbuchstaben. Listen ohne Laden bekommen ein neutrales. */
export function sign(name, chain) {
  const element = h('span', { class: chain ? 'sign shop' : 'sign', 'aria-hidden': 'true' }, [...name][0]?.toUpperCase() ?? '');
  return chain ? paint(element, chain) : element;
}

/** Menge mit − und +. onStep bekommt die neue Menge. */
export function stepper(item, onStep) {
  const button = (direction, label, name) => {
    const next = stepQuantity(item.quantity, item.unit, direction);
    return h('button', {
      type: 'button', class: 'round quiet step', 'aria-label': `${label}: ${item.name}`, 'data-key': `${name} ${item.id}`,
      disabled: next === item.quantity, onclick: () => onStep(next),
    }, icon(name));
  };
  return h('span', { class: 'stepper' }, button(-1, 'Weniger', 'minus'), h('span', { class: 'amount' }, formatQuantity(item.quantity, item.unit)), button(1, 'Mehr', 'plus'));
}

let entryCount = 0;
/**
 * Eingabefeld. onSubmit bekommt den ganzen Text, auch "2 l Milch, 6 Eier". Wird etwas Neues mit Kategorie, Icon und Farbe
 * angelegt, bekommt es nur diesen Eintrag und als zweites das Aussehen. Mit `inDialog` steht das Feld in einem Fenster:
 * Dort öffnet sich kein zweites, und Neues wird einfach mit seinem Namen übernommen.
 */
export function entryBox(book, label, onSubmit, inDialog = false) {
  const listId = `suggestions-${++entryCount}`;
  const list = h('ul', { class: 'suggestions', id: listId, role: 'listbox', hidden: true });
  const input = h('input', {
    type: 'text', placeholder: label, 'aria-label': label, maxlength: '1000', autocomplete: 'off', enterkeyhint: 'done',
    role: 'combobox', 'aria-expanded': 'false', 'aria-controls': listId, 'aria-autocomplete': 'list',
  });
  let hits = [];
  let active = -1;

  // Damit nichts doppelt gekauft wird: Vorschläge zeigen, wo etwas schon steht.
  const already = (product) => {
    const item = book.items.find((other) => !other.checked && normalize(other.name) === normalize(product.name));
    return item && h('span', { class: 'already' }, book.isInbox(item.list_id) ? 'noch zu verteilen' : `steht auf ${book.describe(book.placeOf(item))}`);
  };

  const show = (products) => {
    hits = products;
    active = -1;
    list.replaceChildren(...hits.map((product, i) => h('li', {
      role: 'option', id: `${listId}-${i}`, 'aria-selected': 'false',
      // Vor dem Verlassen des Felds, sonst wäre die Liste schon zu.
      onpointerdown: (event) => { event.preventDefault(); take(product); },
    }, product.isNew
      ? [h('span', { class: 'tile' }, icon('plus')), h('span', { class: 'new-item' }, `„${product.name}“ neu anlegen`, h('small', {}, 'mit Kategorie, Icon und Farbe'))]
      : [categoryTile(book, product.category_id, product), h('span', {}, product.name)], already(product))));
    list.hidden = hits.length === 0;
    input.setAttribute('aria-expanded', String(hits.length > 0));
    input.removeAttribute('aria-activedescendant');
  };
  const select = (index) => {
    active = (index + hits.length) % hits.length;
    [...list.children].forEach((option, i) => option.setAttribute('aria-selected', String(i === active)));
    input.setAttribute('aria-activedescendant', `${listId}-${active}`);
  };
  const submit = () => {
    const text = input.value;
    if (!text.trim()) return;
    input.value = '';
    show([]);
    onSubmit(text);
    input.focus();
  };
  const take = (product) => {
    const typed = lastEntry(input.value);
    if (product.isNew) {
      newItemDialog(book, product.name, (look) => {
        input.value = input.value.slice(0, input.value.length - typed.length);
        onSubmit(typed, look);
      });
      return;
    }
    const { quantity, unit } = parseEntry(typed);
    const amount = quantity == null ? '' : `${formatNumber(quantity)} ${unit ?? 'x'} `;
    input.value = input.value.slice(0, input.value.length - typed.length) + amount + product.name;
    submit();
  };

  input.addEventListener('input', () => {
    const name = capitalize(parseEntry(lastEntry(input.value)).name).slice(0, 120);
    const isNew = !inDialog && name.length > 1 && !book.products.exact(name);
    show([...book.products.search(name), ...(isNew ? [{ isNew, name }] : [])]);
  });
  input.addEventListener('blur', () => show([]));
  input.addEventListener('keydown', (event) => {
    if (event.isComposing) return;
    if (event.key === 'ArrowDown' && hits.length) { event.preventDefault(); select(active + 1); }
    if (event.key === 'ArrowUp' && hits.length) { event.preventDefault(); select(active < 0 ? hits.length - 1 : active - 1); }
    if (event.key === 'Escape') show([]);
  });
  return h('form', {
    class: 'entry', novalidate: true,
    onsubmit: (event) => { event.preventDefault(); event.stopPropagation(); if (active >= 0) take(hits[active]); else submit(); },
  }, input, h('button', { type: 'submit', class: 'round', 'aria-label': 'Eintragen' }, icon('plus')), list);
}

/** Läden (mehrere) und Liste (höchstens eine) auswählen. onChange bekommt den neuen Ort. */
export function placePicker(book, current, onChange) {
  const box = h('div', { class: 'picker' });
  const chip = (label, on, toggle, chain) => {
    const button = h('button', { type: 'button', class: chain ? 'chip shop' : 'chip', 'aria-pressed': String(on), 'data-key': label, onclick: toggle }, label);
    return chain ? paint(button, chain) : button;
  };
  const draw = () => {
    const focused = box.contains(document.activeElement) ? document.activeElement.dataset.key : null;
    const update = (next) => { current = next; draw(); onChange(next); };
    const shops = book.chains.map((chain) => {
      const on = current.chainIds.includes(chain.id);
      return chip(chain.name, on, () => update(place(current.occasionId, on ? current.chainIds.filter((id) => id !== chain.id) : [...current.chainIds, chain.id])), chain);
    });
    const occasions = book.occasions.map((list) => {
      const on = current.occasionId === list.id;
      return chip(list.name, on, () => update(place(on ? null : list.id, current.chainIds)));
    });
    box.replaceChildren(h('div', { class: 'chips', role: 'group', 'aria-label': 'Läden' }, shops), occasions.length > 0 && h('div', { class: 'chips', role: 'group', 'aria-label': 'Listen' }, occasions) || '');
    if (focused) [...box.querySelectorAll('button')].find((button) => button.dataset.key === focused)?.focus();
  };
  draw();
  return box;
}

/** Öffnet ein Fenster mit Formular. onSave läuft beim Speichern, `more` sind weitere Knöpfe. */
export function openDialog(title, content, { save = 'Speichern', onSave, more = [] }) {
  const dialog = byId('dialog');
  const close = () => dialog.close();
  const form = h('form', { onsubmit: (event) => { event.preventDefault(); if (onSave() !== false) close(); } },
    h('header', {}, h('h2', {}, title), h('button', { type: 'button', class: 'round quiet', 'aria-label': 'Schließen', onclick: close }, icon('x'))),
    content,
    h('footer', {}, more.map(([label, action]) => h('button', { type: 'button', class: 'plain danger', onclick: () => { close(); action(); } }, label)), h('button', { type: 'submit', class: 'main' }, save)),
  );
  dialog.replaceChildren(form);
  dialog.showModal();
}

/** Mit `option` ({ label, checked }) steht darunter ein Kästchen, onSave bekommt es als zweites. */
export function nameDialog(title, name, save, onSave, more, option) {
  const input = h('input', { value: name, maxlength: '80', required: true, autocomplete: 'off' });
  const box = option && h('input', { type: 'checkbox', checked: option.checked });
  openDialog(title, h('div', { class: 'connect' }, h('label', {}, 'Name', input), box && h('label', { class: 'check' }, box, option.label)), {
    save, more, onSave: () => (input.value.trim() ? onSave(input.value.trim(), box?.checked) : false),
  });
  input.select();
}

/** Ein Artikel, den Hamstern noch nicht kennt, gleich mit Kategorie, Icon und Farbe. onSave bekommt das Aussehen. */
function newItemDialog(book, name, onSave) {
  const guess = book.products.guess(name);
  const look = lookFields(book, { category_id: guess?.category_id, icon: guess?.icon, color: guess?.color }, true);
  openDialog(`„${name}“ neu anlegen`, h('div', { class: 'fields' }, look.element), { save: 'Eintragen', onSave: () => onSave(look.value()) });
}

/** Alle Angaben zu einem Artikel. */
export function itemDialog(book, item, onSave, onDelete, needs) {
  let target = book.placeOf(item);
  const name = h('input', { value: item.name, maxlength: '120', required: true, autocomplete: 'off' });
  const quantity = h('input', { value: item.quantity == null ? '' : formatNumber(item.quantity), inputmode: 'decimal', autocomplete: 'off' });
  const units = item.unit && !UNIT_CHOICES.includes(item.unit) ? [...UNIT_CHOICES, item.unit] : UNIT_CHOICES;
  const unit = h('select', {}, h('option', { value: '' }, 'Ohne'), units.map((u) => h('option', { value: u, selected: u === item.unit }, u)));
  const look = lookFields(book, item);
  const note = h('input', { value: item.note ?? '', maxlength: '300', autocomplete: 'off' });
  const url = h('input', { value: item.url ?? '', type: 'url', maxlength: '2000', pattern: '[hH][tT][tT][pP][sS]?://.+', title: 'Beginnt mit https://', autocomplete: 'off' });
  const only = h('input', { type: 'checkbox', checked: item.only_at_chain });
  const onlyRow = h('label', { class: 'check' }, only, 'Nur dort kaufen, nirgends sonst');
  const showOnly = () => { onlyRow.hidden = target.chainIds.length === 0; };
  const shares = new Map(item.requesters.map((who) => [who.person_id, who.share]));
  const people = book.persons.map((person) => {
    const box = h('input', { type: 'checkbox', checked: shares.has(person.id) });
    return { person, box, row: h('label', { class: 'check' }, box, person.name) };
  });
  const picker = placePicker(book, target, (next) => { target = next; showOnly(); });
  showOnly();
  quantity.addEventListener('input', () => quantity.setCustomValidity(''));

  const step = (direction, label, name) => h('button', {
    type: 'button', class: 'round soft', 'aria-label': label,
    onclick: () => {
      const next = stepQuantity(parseQuantity(quantity.value), unit.value || null, direction);
      quantity.value = next == null ? '' : formatNumber(next);
      quantity.setCustomValidity('');
    },
  }, icon(name));
  // Selten gebraucht, deshalb zugeklappt, außer es steht schon etwas drin.
  const more = h('details', { class: 'wide more', open: Boolean(item.url) || shares.size > 0 }, h('summary', {}, 'Mehr Angaben'), h('div', { class: 'more-fields' },
    h('label', {}, 'Link zum Produkt', url),
    people.length > 1 && h('fieldset', {}, h('legend', {}, 'Auf Wunsch von'), h('div', { class: 'chips' }, people.map((p) => p.row)))));
  // Zugeklappt könnte der Browser einen Fehler im Link nicht zeigen.
  url.addEventListener('invalid', () => { more.open = true; });

  openDialog('Artikel bearbeiten', h('div', { class: 'fields' },
    h('label', { class: 'wide' }, 'Name', name),
    h('div', { class: 'quantity' }, h('label', {}, 'Menge', quantity), step(-1, 'Weniger', 'minus'), step(1, 'Mehr', 'plus')), h('label', {}, 'Einheit', unit),
    needs,
    look.element,
    h('fieldset', { class: 'wide' }, h('legend', {}, 'Wohin'), picker, onlyRow),
    h('label', { class: 'wide' }, 'Notiz', note),
    more,
  ), {
    more: [['Löschen', onDelete]],
    onSave: () => {
      const amount = parseQuantity(quantity.value);
      if (quantity.value.trim() && amount == null) {
        quantity.setCustomValidity('Bitte eine Zahl eintragen, zum Beispiel 1,5');
        quantity.reportValidity();
        return false;
      }
      if (!name.value.trim()) return false;
      onSave({
        name: name.value.trim(), quantity: amount, unit: unit.value || null, ...look.value(), note: note.value.trim() || null,
        url: url.value.trim() || null, only_at_chain: only.checked, place: target,
        requesters: people.filter((p) => p.box.checked).map((p) => ({ person_id: p.person.id, share: shares.get(p.person.id) ?? 1 })),
      });
    },
  });
}
