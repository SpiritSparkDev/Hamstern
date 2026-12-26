// Die Seite: zeigt den Bestand, nimmt Klicks und Eingaben an und gibt sie an logic.js weiter.
import { connectDialog } from './connect.js';
import { byId, h, icon, replaceContent, toast } from './dom.js';
import { Book, isEmptyPlace, place } from './logic.js';
import { badge, categoryTile, entryBox, itemDialog, nameDialog, paint, placePicker } from './parts.js';
import { Session, Sync } from './sync.js';
import { countItems, formatQuantity, splitEntries } from './text.js';

const MAX_BOUGHT = 30;

let book;
let sync;
let picked = new Set(); // ausgewählte Artikel im Topf
let target = place(); // wohin sie sollen
let view = 'inbox'; // auf dem Handy ist immer nur eine Liste zu sehen
let drag = null; // { ids, from } solange gezogen wird
let renderLater = false;
let columns = new Map();
const session = new Session(showLogin);

// --- Anmelden -----------------------------------------------------------------------------------

const loginForm = byId('login-form');
let registering = false;

function showLogin() {
  sync?.stop();
  sync = null;
  book = null;
  byId('dialog').close();
  byId('page').hidden = true;
  byId('login').hidden = false;
}

function setRegistering(on) {
  registering = on;
  loginForm.querySelectorAll('[data-register]').forEach((row) => { row.hidden = !on; });
  loginForm.elements.name.required = on;
  loginForm.elements.password.autocomplete = on ? 'new-password' : 'current-password';
  loginForm.elements.password.minLength = on ? 10 : -1;
  loginForm.querySelector('.main').textContent = on ? 'Konto anlegen' : 'Anmelden';
  byId('login-switch').textContent = on ? 'Ich habe schon ein Konto' : 'Neues Konto anlegen';
  byId('login-hint').textContent = on ? 'Mit diesem Konto meldest du dich danach auch in der App an.' : 'Melde dich mit demselben Konto an wie in der App.';
  byId('login-error').textContent = '';
}

byId('login-switch').addEventListener('click', () => setRegistering(!registering));

loginForm.addEventListener('submit', async (event) => {
  event.preventDefault();
  const { name, email, password, code } = loginForm.elements;
  const button = loginForm.querySelector('.main');
  byId('login-error').textContent = '';
  button.disabled = true;
  try {
    if (registering) await session.register(name.value.trim(), email.value.trim(), password.value, code.value.trim());
    else await session.login(email.value.trim(), password.value);
    password.value = '';
    start();
  } catch (error) {
    byId('login-error').textContent = error.message;
  } finally {
    button.disabled = false;
  }
});

byId('connect').addEventListener('click', () => connectDialog(session, () => toast('Dein Handy ist jetzt verbunden.')));

byId('logout').addEventListener('click', () => {
  if (book.pending().size && !confirm('Eine Änderung ist noch nicht gespeichert und ginge verloren. Trotzdem abmelden?')) return;
  session.logout();
});

// --- Starten und Abgleichen ---------------------------------------------------------------------

const STATUS = { loading: 'Lädt …', saving: 'Speichert …', saved: 'Gespeichert', offline: 'Keine Verbindung' };

function setStatus(status) {
  byId('status').textContent = STATUS[status];
  byId('status').dataset.status = status;
}

function start() {
  byId('login').hidden = true;
  byId('page').hidden = false;
  book = new Book();
  picked = new Set();
  target = place();
  view = 'inbox';
  columns = new Map();
  byId('lists').replaceChildren();
  byId('inbox-entry').replaceChildren(entryBox(book, 'Was fehlt? Zum Beispiel: 2 l Milch, 6 Eier', (text) => addAll(book.inbox?.id, text)));
  setStatus('loading');
  sync = new Sync(session, book, {
    onStatus: setStatus,
    onRejected: (error) => toast(`Nicht gespeichert: ${error.message}`),
    onChange: () => (book.needsStart ? prepare() : render()),
  });
  sync.run().catch(() => {});
}

/** Neues Konto ohne Daten: mit dem Startkatalog beginnen. */
async function prepare() {
  const mine = book;
  try {
    const catalog = await (await fetch('catalog.json')).json();
    if (book !== mine || !book.needsStart) return;
    book.prepare(catalog);
    commit();
  } catch {
    setStatus('offline');
  }
}

function commit() {
  render();
  sync.run().catch(() => {});
}

/** Ändern, anzeigen, speichern. Mit `text` erscheint eine Meldung mit "Rückgängig". */
function change(action, text) {
  const mine = book;
  const { result, undo } = book.change(action);
  commit();
  if (text) toast(text, 'Rückgängig', () => { if (book === mine) { undo(); commit(); } });
  return result;
}

addEventListener('beforeunload', (event) => { if (book?.pending().size) event.preventDefault(); });

// --- Eintragen ----------------------------------------------------------------------------------

function addAll(listId, text, evenIfElsewhere = false) {
  if (!listId) return toast('Einen Moment, die Listen laden noch.');
  const entries = splitEntries(text).slice(0, 200);
  const results = change(() => entries.map((entry) => ({ entry, ...book.quickAdd(listId, entry, evenIfElsewhere) })));
  const elsewhere = results.filter((r) => r.kind === 'elsewhere');
  const known = results.filter((r) => r.kind === 'exists' || r.kind === 'joined');
  if (elsewhere.length) {
    const message = elsewhere.length === 1 ? `${elsewhere[0].name} steht schon auf ${elsewhere[0].listName}` : `${countItems(elsewhere.length)} stehen schon auf anderen Listen`;
    toast(message, 'Trotzdem eintragen', () => change(() => elsewhere.forEach((r) => book.quickAdd(listId, r.entry, true))));
  } else if (known.length === 1 && known[0].kind === 'joined') {
    toast(`${known[0].name} gilt jetzt für ${book.describe(book.placeOf(book.item(known[0].id)))}`);
  } else if (known.length) {
    toast(known.length === 1 ? `${known[0].name} steht schon auf der Liste` : `${countItems(known.length)} standen schon auf der Liste`);
  }
}

// --- Anzeigen -----------------------------------------------------------------------------------

function render() {
  if (!book) return;
  if (drag) {
    renderLater = true;
    return;
  }
  renderInbox();
  renderLists();
  renderTabs();
}

function edit(item) {
  itemDialog(book, item,
    (draft) => change(() => book.updateItem(item.id, draft)),
    () => change(() => book.deleteItem(item.id), `${item.name} gelöscht`));
}

/** Eine Zeile. `list` ist die Liste, in der sie gerade steht. */
function itemRow(item, list, control, extra) {
  const where = book.placeOf(item);
  const shops = book.chains.filter((chain) => where.chainIds.includes(chain.id));
  const others = shops.filter((chain) => chain.id !== list.default_chain_id);
  const occasion = where.occasionId && where.occasionId !== list.id ? book.list(where.occasionId).name : null;
  const wishers = item.requesters.map((who) => book.person(who.person_id)?.name).filter(Boolean);
  const details = [formatQuantity(item.quantity, item.unit), item.note, wishers.length && `für ${wishers.join(', ')}`, occasion, extra].filter(Boolean).join(' · ');
  return h('li', {
    class: `item ${item.checked ? 'done' : ''}`, draggable: !item.checked,
    ondragstart: (event) => startDrag(event, item, list), ondragend: endDrag,
  },
  control,
  h('button', { type: 'button', class: 'item-main', 'data-key': `edit ${item.id}`, onclick: () => edit(item) },
    categoryTile(book, item.category_id),
    h('span', { class: 'item-text' }, h('span', { class: 'item-name' }, item.name), details && h('span', { class: 'item-details' }, details)),
    h('span', { class: 'badges' }, item.only_at_chain ? shops.map((chain) => badge(chain, true)) : others.map((chain) => badge(chain)))),
  /^https?:/i.test(item.url ?? '') && h('a', { class: 'round quiet', href: item.url, target: '_blank', rel: 'noopener noreferrer', 'aria-label': `Link zu ${item.name}` }, icon('link')));
}

function renderInbox() {
  const items = book.undistributed;
  picked = new Set(items.filter((item) => picked.has(item.id)).map((item) => item.id));
  const known = items.map((item) => ({ item, last: book.lastPlace(item.name) }));
  byId('inbox-count').textContent = items.length || '';
  byId('inbox-empty').hidden = items.length > 0 || !book.inbox;
  replaceContent(byId('inbox-items'), known.map(({ item, last }) => {
    const box = h('input', {
      type: 'checkbox', class: 'pick', checked: picked.has(item.id), 'aria-label': `${item.name} auswählen`, 'data-key': `pick ${item.id}`,
      onchange: () => { if (box.checked) picked.add(item.id); else picked.delete(item.id); renderPicked(items); },
    });
    return itemRow(item, book.inbox, box, last && `zuletzt ${book.describe(last)}`);
  }));

  const repeat = known.filter((row) => row.last);
  const again = byId('as-last-time');
  again.hidden = repeat.length === 0;
  again.textContent = `Wie beim letzten Mal verteilen (${repeat.length})`;
  again.onclick = () => change(() => repeat.forEach(({ item, last }) => book.assign(item.id, last)), `${countItems(repeat.length)} verteilt`);
  renderPicked(items);
}

/** Alles, was nur von der Auswahl abhängt. */
function renderPicked(items) {
  const all = byId('pick-all');
  all.hidden = items.length < 2;
  all.textContent = picked.size === items.length ? 'Keine auswählen' : 'Alle auswählen';
  all.onclick = () => { picked = new Set(picked.size === items.length ? [] : items.map((item) => item.id)); renderInbox(); };

  byId('distribute').hidden = picked.size === 0;
  if (picked.size === 0) return;
  target = place(book.list(target.occasionId)?.id, target.chainIds.filter((id) => book.chain(id)));
  byId('distribute-title').textContent = `${countItems(picked.size)}: Wohin damit?`;
  const go = byId('distribute-go');
  const showTarget = () => {
    go.disabled = isEmptyPlace(target);
    go.textContent = isEmptyPlace(target) ? 'Laden oder Liste wählen' : `Auf ${book.describe(target)} setzen`;
  };
  byId('distribute-place').replaceChildren(placePicker(book, target, (next) => { target = next; showTarget(); }));
  go.onclick = () => {
    const ids = [...picked];
    const to = target;
    picked = new Set();
    target = place();
    change(() => ids.forEach((id) => book.assign(id, to)), `${countItems(ids.length)} auf ${book.describe(to)}`);
  };
  showTarget();
}

function renderLists() {
  const lists = [...book.shopLists.toSorted((a, b) => a.name.localeCompare(b.name, 'de')), ...book.occasions];
  const container = byId('lists');
  for (const [id, column] of columns) {
    if (id !== 'shops' && !lists.some((list) => list.id === id)) {
      column.section.remove();
      columns.delete(id);
    }
  }
  const sections = lists.map((list) => {
    const column = columns.get(list.id) ?? newColumn(list);
    columns.set(list.id, column);
    column.render(list);
    return column.section;
  });
  const shops = columns.get('shops') ?? newShops();
  columns.set('shops', shops);
  shops.render();
  sections.push(shops.section);
  // Nur bei neuer Reihenfolge umhängen, sonst verlöre das Eingabefeld den Fokus.
  if (sections.some((section, i) => container.children[i] !== section)) container.replaceChildren(...sections);
}

function newColumn({ id }) {
  const title = h('h2', { id: `title-${id}` });
  const count = h('span', { class: 'count' });
  const items = h('ul', { class: 'items' });
  const empty = h('p', { class: 'empty' }, 'Nichts offen');
  const bought = h('ul', { class: 'items' });
  const summary = h('summary', {});
  const details = h('details', { class: 'bought' }, summary, bought);
  const section = h('section', { class: 'column', 'data-view': id, 'aria-labelledby': `title-${id}` },
    h('header', {}, title, count, h('button', { type: 'button', class: 'round quiet', 'aria-label': 'Liste bearbeiten', onclick: () => editList(id) }, icon('pencil'))),
    entryBox(book, 'Artikel eintragen', (text) => addAll(id, text)), items, empty, details);
  acceptDrop(section, () => book.list(id));

  const checkRow = (item, list) => itemRow(item, list, h('button', {
    type: 'button', class: 'checkmark', role: 'checkbox', 'aria-checked': String(item.checked), 'aria-label': `${item.name} abhaken`, 'data-key': `check ${item.id}`,
    onclick: () => change(() => book.setChecked(item.id, !item.checked)),
  }, icon('check')));

  return {
    section,
    render(list) {
      const all = book.itemsFor(list);
      const open = book.inOrder(all.filter((item) => !item.checked));
      const done = all.filter((item) => item.checked).sort((a, b) => Date.parse(b.checked_at) - Date.parse(a.checked_at));
      const chain = book.chain(list.default_chain_id);
      title.textContent = list.name;
      count.textContent = open.length || '';
      section.classList.toggle('shop', !!chain);
      if (chain) paint(section, chain);
      empty.hidden = open.length > 0;
      details.hidden = done.length === 0;
      summary.textContent = `Eingekauft (${done.length})`;
      replaceContent(items, open.map((item) => checkRow(item, list)));
      replaceContent(bought, done.slice(0, MAX_BOUGHT).map((item) => checkRow(item, list)));
    },
  };
}

/** Läden, für die noch nichts notiert ist. Anklicken oder etwas daraufziehen legt ihre Liste an. */
function newShops() {
  const chips = h('div', { class: 'chips' });
  const section = h('section', { class: 'column more-shops', 'data-view': 'shops', 'aria-label': 'Weitere Läden' }, h('header', {}, h('h2', {}, 'Weitere Läden')), chips);
  return {
    section,
    render() {
      const unused = book.chains.filter((chain) => !book.listForChain(chain.id));
      replaceContent(chips, [
        ...unused.map((chain) => {
          const button = paint(h('button', { type: 'button', class: 'chip shop', 'data-key': chain.id, onclick: () => openShop(() => book.shopList(chain.id)) }, chain.name), chain);
          acceptDrop(button, () => book.shopList(chain.id));
          return button;
        }),
        h('button', { type: 'button', class: 'chip', 'data-key': 'other', onclick: () => nameDialog('Laden hinzufügen', '', 'Hinzufügen', (name) => { openShop(() => book.addShop(name)); }) }, 'Anderer Laden …'),
      ]);
    },
  };
}

function openShop(action) {
  show(change(action).id);
}

function editList(id) {
  const list = book.list(id);
  nameDialog('Liste bearbeiten', list.name, 'Speichern', (name) => { change(() => book.renameList(id, name)); },
    [['Liste löschen', () => change(() => book.deleteList(id), `Liste ${list.name} gelöscht`)]]);
}

byId('new-list').addEventListener('click', () => nameDialog('Neue Liste', '', 'Anlegen', (name) => { show(change(() => book.newList(name)).id); }));

// --- Schmale Bildschirme: eine Liste auf einmal ----------------------------------------------------

function show(id) {
  view = id;
  renderTabs();
  if (id !== 'inbox') document.querySelector(`[data-view="${id}"]`)?.scrollIntoView({ block: 'nearest', inline: 'nearest' });
}

function renderTabs() {
  const sections = [...document.querySelectorAll('.column')];
  if (!sections.some((section) => section.dataset.view === view)) view = 'inbox';
  sections.forEach((section) => section.classList.toggle('current', section.dataset.view === view));
  replaceContent(byId('tabs'), sections.map((section) => {
    const id = section.dataset.view;
    const title = id === 'inbox' ? 'Neu' : section.querySelector('h2').textContent;
    const count = section.querySelector('.count')?.textContent;
    return h('button', { type: 'button', 'aria-pressed': String(id === view), 'data-key': id, onclick: () => show(id) }, count ? `${title} (${count})` : title);
  }));
}

// --- Ziehen mit der Maus --------------------------------------------------------------------------

function startDrag(event, item, list) {
  drag = { ids: list.is_inbox && picked.has(item.id) ? [...picked] : [item.id], from: list };
  event.dataTransfer.effectAllowed = 'move';
  event.dataTransfer.setData('text/plain', item.name);
  // Erst nach dem Start, sonst bricht Chrome das Ziehen ab, weil sich die Seite verschiebt.
  setTimeout(() => document.body.classList.toggle('dragging', !!drag));
}

function endDrag() {
  drag = null;
  document.body.classList.remove('dragging');
  document.querySelectorAll('.over').forEach((element) => element.classList.remove('over'));
  if (renderLater) {
    renderLater = false;
    render();
  }
}

function acceptDrop(element, getList) {
  element.addEventListener('dragover', (event) => {
    if (!drag) return;
    event.preventDefault();
    event.dataTransfer.dropEffect = 'move';
    element.classList.add('over');
  });
  element.addEventListener('dragleave', (event) => { if (!element.contains(event.relatedTarget)) element.classList.remove('over'); });
  element.addEventListener('drop', (event) => {
    if (!drag) return;
    event.preventDefault();
    const { ids, from } = drag;
    endDrag();
    if (element.dataset.view === (from.is_inbox ? 'inbox' : from.id)) return;
    let name;
    const { undo } = book.change(() => {
      const list = getList();
      name = list.name;
      ids.forEach((id) => book.move(id, from, list));
    });
    const mine = book;
    commit();
    toast(`${ids.length === 1 ? book.item(ids[0])?.name ?? 'Artikel' : countItems(ids.length)} auf ${name}`, 'Rückgängig', () => { if (book === mine) { undo(); commit(); } });
  });
}
acceptDrop(byId('inbox'), () => book.inbox);

// ------------------------------------------------------------------------------------------------

if (session.data) start();
else showLogin();
