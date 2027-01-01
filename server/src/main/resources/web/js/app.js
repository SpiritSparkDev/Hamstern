// Die Seite: zeigt den Bestand, nimmt Klicks und Eingaben an und gibt sie an logic.js weiter.
import { connectDialog } from './connect.js';
import { byId, h, icon, replaceContent, toast } from './dom.js';
import { householdDialog, joinDialog, pendingInvite } from './household.js';
import { Book, GROUPINGS, SORTINGS, isEmptyPlace, place } from './logic.js';
import { categoryTile } from './looks.js';
import { describeNeeds, dayOf, needsOf } from './meals.js';
import { badge, entryBox, itemDialog, nameDialog, paint, placePicker, sign, stepper } from './parts.js';
import { newPlanner, needsBox } from './planner.js';
import { Session, Sync } from './sync.js';
import { countItems, formatQuantity, normalize, splitEntries } from './text.js';

const ALL = 'alle'; // Kennung der Ansicht mit allen Artikeln
const PLANNER = 'gerichte'; // Kennung des Gerichte-Planers
const MAX_BOUGHT = 30;
const MAX_ON_CARD = 6; // mehr zeigt erst die Liste selbst
const MAX_QUICK_SHOPS = 6; // Läden zum direkten Antippen neben jedem Artikel

let book;
let sync;
let picked = new Set(); // ausgewählte Artikel im Topf
let target = place(); // wohin sie sollen
let view = null; // was in der Mitte steht: null = Übersicht, sonst die Kennung einer Liste oder eines Ladens ohne Liste
let drag = null; // { ids, from } solange gezogen wird
let renderLater = false;
let cards = new Map();
let open = null; // die Liste, die gerade groß zu sehen ist: { key, render }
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
  if (pendingInvite()) setRegistering(true);
}

function setRegistering(on) {
  registering = on;
  const invited = !!pendingInvite();
  loginForm.querySelectorAll('[data-register]').forEach((row) => { row.hidden = !on; });
  // Die Einladung ersetzt den Registrierungscode.
  if (invited) loginForm.querySelector('[data-code]').hidden = true;
  loginForm.elements.name.required = on;
  loginForm.elements.password.autocomplete = on ? 'new-password' : 'current-password';
  loginForm.elements.password.minLength = on ? 10 : -1;
  loginForm.querySelector('.main').textContent = on ? 'Konto anlegen' : 'Anmelden';
  byId('login-switch').textContent = on ? 'Ich habe schon ein Konto' : 'Neues Konto anlegen';
  if (invited) byId('login-hint').textContent = `Du bist in einen gemeinsamen Haushalt eingeladen. ${on ? 'Leg dir ein eigenes Konto an' : 'Melde dich an'}, dann geht es weiter.`;
  else byId('login-hint').textContent = on ? 'Mit diesem Konto meldest du dich danach auch in der App an.' : 'Melde dich mit demselben Konto an wie in der App.';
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
    if (registering) await session.register(name.value.trim(), email.value.trim(), password.value, code.value.trim(), pendingInvite());
    else await session.login(email.value.trim(), password.value);
    password.value = '';
    enter();
  } catch (error) {
    byId('login-error').textContent = error.message;
  } finally {
    button.disabled = false;
  }
});

byId('connect').addEventListener('click', () => connectDialog(session, () => toast('Dein Handy ist jetzt verbunden.')));

byId('household').addEventListener('click', () => householdDialog(session, () => { start(); toast('Du hast den Haushalt verlassen.'); }));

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

/** Nach dem Anmelden. Eine Einladung kommt zuerst, damit kein eigener Haushalt entsteht, den man gleich wieder zusammenlegt. */
function enter() {
  const code = pendingInvite();
  if (!code) return start();
  sync?.stop();
  byId('login').hidden = true;
  joinDialog(session, code, (message) => { start(); if (message) toast(message); });
}

function start() {
  sync?.stop();
  byId('login').hidden = true;
  byId('page').hidden = false;
  book = new Book();
  picked = new Set();
  target = place();
  cards = new Map();
  open = null;
  view = location.hash.slice(1) || null;
  byId('cards').replaceChildren();
  byId('list').replaceChildren();
  byId('inbox-entry').replaceChildren(entryBox(book, 'Was fehlt? Zum Beispiel 2 l Milch, 6 Eier', (text, look) => addAll(book.inbox?.id, text, null, look)));
  setStatus('loading');
  const mine = book;
  load('catalog.json').then((catalog) => {
    if (book !== mine) return;
    book.useCatalog(catalog);
    if (sync.revision != null) update();
  }).catch(() => {});
  load('sortiment.json').then((data) => { if (book === mine) book.useAssortment(data); }).catch(() => {});
  sync = new Sync(session, book, {
    onStatus: setStatus,
    onRejected: (error) => toast(`Nicht gespeichert: ${error.message}`),
    onChange: update,
  });
  sync.run().catch(() => {});
}

const files = new Map();
/** Eine Datei mit Daten, nur einmal geholt. Nach einem Fehler beim nächsten Mal noch einmal. */
function load(path) {
  if (!files.has(path)) {
    files.set(path, fetch(path).then((response) => {
      if (!response.ok) throw new Error(`${path}: ${response.status}`);
      return response.json();
    }).catch((error) => { files.delete(path); throw error; }));
  }
  return files.get(path);
}

/** Nach jedem Abgleich. */
function update() {
  if (book.needsStart) prepare();
  else if (book.addStartData()) commit();
  else render();
}

/** Neues Konto ohne Daten: mit dem Startkatalog beginnen. */
async function prepare() {
  const mine = book;
  try {
    const catalog = await load('catalog.json');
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

/** `getList` legt die Liste eines Ladens erst an, wenn wirklich etwas daraufkommt. `look`: Kategorie, Icon und Farbe für etwas Neues. */
function addAll(listId, text, getList, look) {
  if (!listId && !getList) return toast('Einen Moment, die Listen laden noch.');
  const entries = splitEntries(text).slice(0, 200);
  const mine = book;
  const enter = (entry, anyway) => (look ? book.addWithLook(listId, entry, look, anyway) : book.quickAdd(listId, entry, anyway));
  const { result: results, undo } = book.change(() => {
    listId ??= getList().id;
    return entries.map((entry) => ({ entry, ...enter(entry) }));
  });
  commit();
  const distributed = results.filter((r) => r.kind === 'added' && r.shops);
  const elsewhere = results.filter((r) => r.kind === 'elsewhere');
  const known = results.filter((r) => r.kind === 'exists' || r.kind === 'joined');
  if (elsewhere.length) {
    const message = elsewhere.length === 1 ? `${elsewhere[0].name} steht schon auf ${elsewhere[0].listName}` : `${countItems(elsewhere.length)} stehen schon auf anderen Listen`;
    toast(message, 'Trotzdem eintragen', () => change(() => elsewhere.forEach((r) => enter(r.entry, true))));
  } else if (known.length === 1 && known[0].kind === 'joined') {
    toast(`${known[0].name} gilt jetzt für ${book.describe(book.placeOf(book.item(known[0].id)))}`);
  } else if (known.length) {
    toast(known.length === 1 ? `${known[0].name} steht schon auf der Liste` : `${countItems(known.length)} standen schon auf der Liste`);
  } else if (results.length === 1 && results[0].kind === 'added' && !look && book.isInbox(listId) && !distributed.length) {
    toast(`${results[0].name} kennt Hamstern noch nicht. Tippe an, wo es das gibt.`);
  } else if (distributed.length) {
    const message = distributed.length === 1 ? `${distributed[0].name} steht jetzt auf ${distributed[0].shops}` : `${countItems(distributed.length)} auf die passenden Läden verteilt`;
    toast(message, 'Rückgängig', () => { if (book === mine) { undo(); commit(); } });
  }
}

// --- Anzeigen -----------------------------------------------------------------------------------

function render() {
  if (!book) return;
  if (drag) {
    renderLater = true;
    return;
  }
  const current = resolve(view);
  // Beim Start sind die Listen noch nicht da, dann bleibt die gewünschte Ansicht stehen.
  if (view && !current && book.inbox) view = null;
  renderNav(current);
  byId('overview').hidden = !!current;
  byId('list').hidden = !current;
  document.title = current ? `${current.name} · Hamstern` : 'Hamstern';
  if (current) {
    if (open?.key !== current.key) {
      open = current.key === ALL ? newAllView() : current.key === PLANNER ? newPlanner(book, change) : newListView(current);
      byId('list').replaceChildren(...open.children);
    }
    open.render(current);
  } else {
    open = null;
    renderInbox();
    renderCards();
  }
}

/** Was hinter einer Kennung steckt. `list` fehlt, solange für einen Laden noch nichts notiert ist. */
function resolve(id) {
  if (id === ALL) return { key: ALL, name: 'Alle Artikel' };
  if (id === PLANNER) return { key: PLANNER, name: 'Gerichte-Planer' };
  const chain = book.chain(id) ?? book.chain(book.list(id)?.default_chain_id);
  const list = book.chain(id) ? book.listForChain(id) : book.list(id);
  if (list?.is_inbox || (!list && !chain)) return null;
  // Bleibt gleich, wenn der Laden seine Liste bekommt, sonst verlöre das Eingabefeld den Fokus.
  const key = chain && (!list || book.listForChain(chain.id)?.id === list.id) ? chain.id : list.id;
  return { key, list, chain, name: list?.name ?? chain.name };
}

/** Wechselt die Ansicht. Steht in der Adresse, damit "Zurück" und Neuladen funktionieren. */
function show(id) {
  if ((id ?? '') === location.hash.slice(1)) return;
  if (id) location.hash = id;
  else history.pushState(null, '', location.pathname);
  changeView();
}

function changeView() {
  // Einladungslink in einem Fenster, das schon offen ist.
  if (book && location.hash.startsWith('#einladung=')) return enter();
  const next = location.hash.slice(1) || null;
  if (!book || next === view) return;
  view = next;
  render();
  scrollTo(0, 0);
  document.querySelector('.nav [aria-current]')?.scrollIntoView({ block: 'nearest', inline: 'center' });
}
addEventListener('popstate', changeView);

// "/" springt ins Eingabefeld, wie in vielen To-do-Listen.
addEventListener('keydown', (event) => {
  if (event.key !== '/' || event.ctrlKey || event.metaKey || event.altKey || !book || byId('dialog').open) return;
  if (event.target.closest?.('input, select, textarea')) return;
  event.preventDefault();
  document.querySelector('.view:not([hidden]) .entry-bar input')?.focus();
});

function renderNav(current) {
  const openCount = (list) => (list ? book.itemsFor(list).filter((item) => !item.checked).length : 0);
  const row = (id, name, mark, count, props = {}) => h('button', {
    type: 'button', class: `nav-row ${count ? '' : 'nothing'}`, 'aria-current': (current?.key ?? null) === id && 'page', 'data-key': id ?? 'overview', onclick: () => show(id), ...props,
  }, mark, h('span', { class: 'nav-name' }, name), count > 0 && h('span', { class: 'count' }, String(count)));
  const target = (button, name, getList) => { acceptDrop(button, name, getList); return button; };
  const group = (name, rows, add) => h('div', { class: 'nav-group', role: 'group', 'aria-label': name }, h('h2', {}, name), rows, add);
  const add = (label, key, onclick) => h('button', { type: 'button', class: 'nav-row add', 'data-key': key, onclick }, icon('plus'), h('span', {}, label));

  const shops = book.chains.map((chain) => ({ chain, list: book.listForChain(chain.id) }));
  const extra = book.shopLists.filter((list) => !book.isPrivate(list.id) && book.listForChain(list.default_chain_id).id !== list.id); // zweite Liste für dieselbe Kette
  const personal = book.lists.filter((list) => book.isPrivate(list.id));
  const shopRow = ({ chain, list }) => target(row(chain.id, list?.name ?? chain.name, sign(chain.name, chain), openCount(list)), chain.id, () => book.shopList(chain.id));
  const listRow = (list) => target(row(list.id, list.name, sign(list.name, book.chain(list.default_chain_id)), openCount(list)), list.id, () => book.list(list.id));

  replaceContent(byId('nav'), [
    target(row(null, 'Übersicht', icon('home'), book.undistributed.length), 'inbox', () => book.inbox),
    row(ALL, 'Alle Artikel', icon('list-details'), book.items.filter((item) => !item.checked).length),
    row(PLANNER, 'Gerichte-Planer', icon('tools-kitchen-2'), 0, { class: 'nav-row' }),
    group('Läden', [...shops.map(shopRow), ...extra.map(listRow)], add('Laden hinzufügen', 'add-shop', () => nameDialog('Laden hinzufügen', '', 'Hinzufügen', (name) => { show(change(() => book.addShop(name)).default_chain_id); }))),
    group('Listen für Anlässe', book.occasions.filter((list) => !book.isPrivate(list.id)).map(listRow), add('Neue Liste', 'add-list', () => newList(false))),
    group('Nur für dich', personal.map(listRow), add('Neue private Liste', 'add-private', () => newList(true))),
  ]);
}

const PRIVATE = 'Privat, nur du siehst diese Liste';

function newList(isPrivate) {
  nameDialog('Neue Liste', '', 'Anlegen', (name, only) => { show(change(() => book.newList(name, null, false, only)).id); }, [], { label: PRIVATE, checked: isPrivate });
}

const privateMark = () => h('span', { class: 'private' }, icon('lock'), 'privat');

function edit(item) {
  itemDialog(book, item,
    (draft) => change(() => book.updateItem(item.id, draft)),
    () => change(() => book.deleteItem(item.id), `${item.name} gelöscht`),
    needsBox(book, item));
}

/** Eine Zeile. `list` ist die Liste, in der sie gerade steht. `compact` lässt die Mengenknöpfe weg. */
function itemRow(item, list, control, { extra, tail, compact } = {}) {
  const where = book.placeOf(item);
  const shops = book.chains.filter((chain) => where.chainIds.includes(chain.id));
  const others = shops.filter((chain) => chain.id !== list.default_chain_id);
  const occasion = where.occasionId && where.occasionId !== list.id ? book.list(where.occasionId).name : null;
  const wishers = item.requesters.map((who) => book.person(who.person_id)?.name).filter(Boolean);
  const details = [item.note, wishers.length && `für ${wishers.join(', ')}`, occasion, extra].filter(Boolean).join(' · ');
  const amount = formatQuantity(item.quantity, item.unit);
  const needs = !compact && describeNeeds(needsOf(book, item.id), dayOf(Date.now()));
  return h('li', {
    class: `item ${item.checked ? 'done' : ''}`, draggable: !item.checked,
    ondragstart: (event) => startDrag(event, item, list), ondragend: endDrag,
  },
  control,
  h('button', { type: 'button', class: 'item-main', 'data-key': `edit ${item.id}`, onclick: () => edit(item) },
    categoryTile(book, item.category_id, item),
    h('span', { class: 'item-text' }, h('span', { class: 'item-name' }, item.name), details && h('span', { class: 'item-details' }, details),
      needs && h('span', { class: 'item-details item-needs' }, icon('tools-kitchen-2'), h('span', {}, `Für ${needs}`))),
    h('span', { class: 'badges' }, item.only_at_chain ? shops.map((chain) => badge(chain, true)) : others.map((chain) => badge(chain))),
    (compact || item.checked) && amount && h('span', { class: 'amount' }, amount)),
  !compact && !item.checked && stepper(item, (quantity) => change(() => book.setQuantity(item.id, quantity))),
  /^https?:/i.test(item.url ?? '') && h('a', { class: 'round quiet', href: item.url, target: '_blank', rel: 'noopener noreferrer', 'aria-label': `Link zu ${item.name}` }, icon('link')),
  tail);
}

/** Zeile mit rundem Haken. Er füllt sich erst kurz, bevor die Zeile verschwindet, damit man sieht, was man getroffen hat. */
function checkRow(item, list, options) {
  const button = h('button', {
    type: 'button', class: 'checkmark', role: 'checkbox', 'aria-checked': String(item.checked), 'aria-label': `${item.name} abhaken`, 'data-key': `check ${item.id}`,
    onclick: () => {
      const mine = book;
      const { undo } = book.change(() => book.setChecked(item.id, !item.checked));
      sync.run().catch(() => {});
      if (item.checked || matchMedia('(prefers-reduced-motion: reduce)').matches) render();
      else {
        button.disabled = true;
        button.setAttribute('aria-checked', 'true');
        button.closest('.item').classList.add('leaving');
        setTimeout(render, 280);
      }
      if (!item.checked) toast(`${item.name} eingekauft`, 'Rückgängig', () => { if (book === mine) { undo(); commit(); } });
    },
  }, icon('check'));
  return itemRow(item, list, button, options);
}

/** Oft Gekauftes zum Antippen. Leer, solange es nichts vorzuschlagen gibt. */
function renderOften(box, entries, onPick) {
  box.hidden = entries.length === 0;
  replaceContent(box, [h('h3', {}, 'Oft gekauft'), h('div', { class: 'chips' }, entries.map((entry) => h('button', {
    type: 'button', class: 'chip often-chip', 'data-key': `often ${entry.name}`, onclick: () => onPick(entry.name),
  }, categoryTile(book, entry.category_id, entry), entry.name)))]);
}

// --- Übersicht: eintragen, verteilen, alle Listen im Blick ------------------------------------------

/** Ein Tipp genügt für einen einzelnen Laden. Steht der Artikel schon mal irgendwo, ist das hervorgehoben. */
function quickShops(item, last, shops) {
  const send = (to) => { picked.delete(item.id); change(() => book.assign(item.id, to), `${item.name} auf ${book.describe(to)}`); };
  const single = last && !last.occasionId && last.chainIds.length === 1 && shops.some((chain) => chain.id === last.chainIds[0]);
  return h('div', { class: 'quick', role: 'group', 'aria-label': `${item.name} verteilen` },
    last && !single && h('button', { type: 'button', class: 'chip mini last', 'data-key': `last ${item.id}`, title: 'Wie beim letzten Mal', onclick: () => send(last) }, book.describe(last)),
    shops.map((chain) => {
      const again = single && last.chainIds[0] === chain.id;
      return paint(h('button', {
        type: 'button', class: `chip mini shop ${again ? 'last' : ''}`, 'data-key': `to ${chain.id} ${item.id}`, title: again ? 'Wie beim letzten Mal' : null, onclick: () => send(place(null, [chain.id])),
      }, chain.name), chain);
    }));
}

function renderInbox() {
  const items = book.undistributed;
  picked = new Set(items.filter((item) => picked.has(item.id)).map((item) => item.id));
  const known = items.map((item) => ({ item, last: book.lastPlace(item.name) }));
  // Bei vielen Läden nur die mit einer Liste, die übrigen gibt es über die Auswahl.
  const shops = (book.chains.length > MAX_QUICK_SHOPS ? book.chains.filter((chain) => book.listForChain(chain.id)) : book.chains).slice(0, MAX_QUICK_SHOPS);
  byId('inbox-count').textContent = items.length || '';
  byId('inbox-empty').hidden = items.length > 0 || !book.inbox;
  renderOften(byId('inbox-often'), book.often(), (name) => addAll(book.inbox?.id, name));
  replaceContent(byId('inbox-items'), known.map(({ item, last }) => {
    const box = h('input', {
      type: 'checkbox', class: 'pick', checked: picked.has(item.id), 'aria-label': `${item.name} auswählen`, 'data-key': `pick ${item.id}`,
      onchange: () => { if (box.checked) picked.add(item.id); else picked.delete(item.id); renderPicked(items); },
    });
    return itemRow(item, book.inbox, box, { tail: quickShops(item, last, shops) });
  }));

  const repeat = known.filter((row) => row.last);
  const again = byId('as-last-time');
  again.hidden = repeat.length < 2;
  again.textContent = `Wie zuletzt verteilen (${repeat.length})`;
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

function renderCards() {
  // Läden, in denen gerade nichts offen ist, stehen nur links.
  const shops = book.shopLists.filter((list) => book.itemsFor(list).some((item) => !item.checked));
  const lists = [...shops.toSorted((a, b) => a.name.localeCompare(b.name, 'de')), ...book.occasions];
  const container = byId('cards');
  for (const id of [...cards.keys()]) if (!lists.some((list) => list.id === id)) cards.delete(id);
  const sections = lists.map((list) => {
    if (!cards.has(list.id)) cards.set(list.id, newCard(list));
    const card = cards.get(list.id);
    card.render(list);
    return card.section;
  });
  // Nur bei neuer Reihenfolge umhängen, sonst verlöre das Eingabefeld den Fokus.
  if (sections.length !== container.children.length || sections.some((section, i) => container.children[i] !== section)) container.replaceChildren(...sections);
}

/** Eine Liste in klein. Ein Klick auf den Kopf öffnet sie. */
function newCard({ id }) {
  const head = h('button', { type: 'button', class: 'card-head', onclick: () => show(resolve(id).key) });
  const preview = h('p', { class: 'preview' });
  const items = h('ul', { class: 'items' });
  const more = h('button', { type: 'button', class: 'plain', onclick: () => show(resolve(id).key) });
  const foot = h('div', { class: 'card-foot' });
  const closed = h('button', { type: 'button', class: 'plain add-here', onclick: () => {
    const entry = entryBox(book, 'Artikel eintragen', (text, look) => addAll(id, text, null, look));
    // Wieder zuklappen, wenn das Feld leer verlassen wird.
    entry.addEventListener('focusout', (event) => { if (!entry.contains(event.relatedTarget) && !entry.querySelector('input').value) foot.replaceChildren(closed); });
    foot.replaceChildren(entry);
    entry.querySelector('input').focus();
  } }, icon('plus'), 'Artikel');
  foot.append(closed);
  const section = h('section', { class: 'panel card' }, head, preview, items, more, foot);
  acceptDrop(section, id, () => book.list(id));

  return {
    section,
    render(list) {
      const rest = book.inOrder(book.itemsFor(list).filter((item) => !item.checked));
      const chain = book.chain(list.default_chain_id);
      // Ein einzelner verborgener Artikel wäre so lang wie der Hinweis auf ihn.
      const shown = rest.length > MAX_ON_CARD + 1 ? rest.slice(0, MAX_ON_CARD) : rest;
      section.setAttribute('aria-label', list.name);
      head.replaceChildren(sign(list.name, chain), h('h2', {}, list.name), book.isPrivate(list.id) ? privateMark() : '', h('span', { class: 'count' }, rest.length ? String(rest.length) : ''), icon('chevron-right'));
      preview.textContent = rest.length ? rest.map((item) => item.name).join(', ') : 'Nichts offen';
      preview.classList.toggle('nothing', rest.length === 0);
      replaceContent(items, shown.map((item) => checkRow(item, list, { compact: true })));
      more.hidden = shown.length === rest.length;
      more.textContent = `${rest.length - shown.length} weitere anzeigen`;
    },
  };
}

// --- Eine Liste groß: zum Einkaufen, nach Bereichen im Laden --------------------------------------------

function newListView({ key }) {
  const now = () => resolve(key);
  const mark = h('span', { class: 'mark' });
  const title = h('h2', {});
  const progress = h('p', { class: 'muted' });
  const bar = h('progress', { class: 'bar', max: 1, 'aria-label': 'Eingekauft' });
  const pencil = h('button', { type: 'button', class: 'round quiet', 'aria-label': 'Liste bearbeiten', onclick: () => editList(now().list.id) }, icon('pencil'));
  const often = h('section', { class: 'often', 'aria-label': 'Oft gekauft' });
  const add = (text, look) => { const { list, chain } = now(); addAll(list?.id, text, () => book.shopList(chain.id), look); };
  const groups = h('div', { class: 'groups' });
  const empty = h('p', { class: 'empty' });
  const bought = h('ul', { class: 'items' });
  const summary = h('summary', {});
  const details = h('details', { class: 'bought panel' }, summary, bought);
  const shopping = h('div', { class: 'tab' }, bar, h('div', { class: 'entry-bar' }, entryBox(book, 'Artikel eintragen', add)), often, groups, empty, details);
  // Jeder Laden hat ein zweites Blatt mit allem, was es dort gibt.
  const assortment = now().chain ? newAssortment(key) : null;
  const tab = (label, showAssortment) => h('button', { type: 'button', 'aria-pressed': String(!showAssortment), onclick: () => {
    shopping.hidden = showAssortment;
    assortment.element.hidden = !showAssortment;
    tabs.forEach((button) => button.setAttribute('aria-pressed', String((button === tabs[1]) === showAssortment)));
    render();
    scrollTo(0, 0);
  } }, label);
  const tabs = assortment ? [tab('Einkaufsliste', false), tab('Sortiment', true)] : [];

  return {
    key,
    children: [
      h('header', { class: 'list-head' }, mark, h('div', { class: 'list-title' }, title, progress), pencil),
      ...(assortment ? [h('div', { class: 'tabs', role: 'group', 'aria-label': 'Ansicht' }, tabs), shopping, assortment.element] : [shopping]),
    ],
    render({ list, chain, name }) {
      if (assortment && !assortment.element.hidden) assortment.render();
      const all = list ? book.itemsFor(list) : [];
      const rest = all.filter((item) => !item.checked);
      const done = all.filter((item) => item.checked).sort((a, b) => Date.parse(b.checked_at) - Date.parse(a.checked_at));
      const inCart = book.justBought(done).length;
      const total = rest.length + inCart;
      if (chain) paint(bar, chain);
      mark.replaceChildren(sign(name, chain));
      title.textContent = name;
      progress.textContent = inCart ? `${inCart} von ${total} eingekauft` : rest.length ? `${countItems(rest.length)} offen` : 'Nichts offen';
      if (list && book.isPrivate(list.id)) progress.append(' · ', privateMark());
      bar.hidden = inCart === 0;
      bar.value = total ? inCart / total : 0;
      pencil.hidden = !list;
      empty.hidden = rest.length > 0;
      empty.textContent = inCart ? 'Alles eingekauft.' : 'Hier steht noch nichts.';
      renderOften(often, chain ? book.often(chain.id) : [], add);
      replaceContent(groups, book.byArea(rest).map(({ area, items }) => h('section', { class: 'group' },
        h('h3', {}, area?.name ?? 'Ohne Kategorie'), h('ul', { class: 'items panel' }, items.map((item) => checkRow(item, list))))));
      details.hidden = done.length === 0;
      summary.textContent = `Eingekauft (${done.length})`;
      replaceContent(bought, done.slice(0, MAX_BOUGHT).map((item) => checkRow(item, list)));
    },
  };
}

// --- Alle Artikel: was man insgesamt braucht, zum Gruppieren, Sortieren und Filtern ------------------------

/** Gruppierung und Sortierung merkt sich der Browser. Filter nicht, sonst fehlt beim nächsten Mal scheinbar etwas. */
const VIEW_KEY = 'hamstern-alle-artikel';
function savedView() {
  try {
    const { group, sort } = JSON.parse(localStorage.getItem(VIEW_KEY)) ?? {};
    return { group: group in GROUPINGS ? group : 'category', sort: sort in SORTINGS ? sort : 'name' };
  } catch {
    return { group: 'category', sort: 'name' };
  }
}

/** Steht für „keine bestimmte Liste“: Jede Zeile zeigt dann alle ihre Läden, und Ziehen fügt einen Laden hinzu. */
const ANYWHERE = { id: ALL, is_inbox: false, default_chain_id: null };

function newAllView() {
  const options = savedView();
  const noFilter = () => ({ query: '', places: new Set(), categories: new Set(), persons: new Set(), bought: false });
  let filter = noFilter();

  const progress = h('p', { class: 'muted' });
  const search = h('input', { type: 'search', placeholder: 'Suchen', 'aria-label': 'In allen Artikeln suchen', autocomplete: 'off', enterkeyhint: 'search', oninput: () => { filter.query = search.value; render(); } });
  const selects = {};
  const choose = (label, name, choices) => {
    const select = selects[name] = h('select', { onchange: () => {
      options[name] = select.value;
      try { localStorage.setItem(VIEW_KEY, JSON.stringify(options)); } catch { /* Dann gilt es nur bis zum Neuladen. */ }
      render();
    } }, Object.entries(choices).map(([value, text]) => h('option', { value, selected: value === options[name] }, text)));
    return h('label', {}, label, select);
  };
  const filterButton = h('button', { type: 'button', class: 'filter-button', 'aria-expanded': 'false', 'aria-controls': 'all-filter', onclick: () => {
    panel.hidden = !panel.hidden;
    filterButton.setAttribute('aria-expanded', String(!panel.hidden));
  } });
  const panel = h('div', { class: 'panel filter', id: 'all-filter', hidden: true });
  const result = h('span', { role: 'status' });
  const reset = h('div', { class: 'filter-result' }, result, h('button', { type: 'button', class: 'plain', onclick: () => { filter = noFilter(); search.value = ''; render(); } }, 'Filter zurücksetzen'));
  const groups = h('div', { class: 'groups' });
  const empty = h('p', { class: 'empty' });

  const chips = (title, kind, choices) => choices.length > 0 && h('div', { role: 'group', 'aria-label': title }, h('h3', {}, title), h('div', { class: 'chips' }, choices.map(({ id, name, count }) => {
    const chain = kind === 'places' && book.chain(id);
    const chip = h('button', { type: 'button', class: chain ? 'chip shop' : 'chip', 'aria-pressed': String(filter[kind].has(id)), 'data-key': `${kind} ${id}`, onclick: () => {
      if (!filter[kind].delete(id)) filter[kind].add(id);
      render();
    } }, `${name} (${count})`);
    return chain ? paint(chip, chain) : chip;
  })));
  const boughtBox = () => {
    const box = h('input', { type: 'checkbox', checked: filter.bought, 'data-key': 'bought', onchange: () => { filter.bought = box.checked; render(); } });
    return h('label', { class: 'check' }, box, 'Auch Eingekauftes der letzten 24 Stunden');
  };
  const section = (key, title, items, list) => {
    const rows = items.map((item) => checkRow(item, list, { extra: list === ANYWHERE && !item.checked && book.isInbox(item.list_id) && 'noch zu verteilen' }));
    // Derselbe Artikel kann in mehreren Gruppen stehen, der Fokus soll in seiner bleiben.
    rows.forEach((row) => row.querySelectorAll('[data-key]').forEach((element) => { element.dataset.key = `${key} ${element.dataset.key}`; }));
    return h('section', { class: 'group' }, title && h('h3', {}, title, ' ', h('span', { class: 'count' }, String(items.length))), h('ul', { class: 'items panel' }, rows));
  };

  return {
    key: ALL,
    children: [
      h('header', { class: 'list-head' }, h('div', { class: 'list-title' }, h('h2', {}, 'Alle Artikel'), progress)),
      h('div', { class: 'entry-bar' }, entryBox(book, 'Was fehlt? Zum Beispiel 2 l Milch, 6 Eier', (text) => addAll(book.inbox?.id, text))),
      h('div', { class: 'toolbar' }, search, choose('Gruppieren', 'group', GROUPINGS), choose('Sortieren', 'sort', SORTINGS), filterButton),
      panel, reset, groups, empty,
    ],
    render() {
      const { total, open: rest, groups: found, bought, choices } = book.overview({ ...options, filter });
      // Allein führen die Gruppen nach Personen zu nichts.
      for (const option of selects.group.options) option.hidden = book.persons.length < 2 && ['wisher', 'adder'].includes(option.value) && !option.selected;
      progress.textContent = total ? `${countItems(total)} offen` : 'Nichts offen';
      const active = filter.places.size + filter.categories.size + filter.persons.size + Number(filter.bought);
      filterButton.replaceChildren(icon('filter'), active ? `Filter (${active})` : 'Filter');
      filterButton.classList.toggle('active', active > 0);
      replaceContent(panel, [chips('Läden und Listen', 'places', choices.places), chips('Kategorien', 'categories', choices.categories), chips('Von oder für', 'persons', choices.persons), boughtBox()].filter(Boolean));
      reset.hidden = !active && !filter.query.trim();
      result.textContent = `${rest.length} von ${total} Artikeln`;
      replaceContent(groups, [
        ...found.map((entry) => section(entry.key, entry.title, entry.items, book.listForChain(entry.place) ?? book.list(entry.place) ?? ANYWHERE)),
        ...(bought.length ? [section('bought', 'Eingekauft', bought, ANYWHERE)] : []),
      ]);
      empty.hidden = rest.length + bought.length > 0;
      empty.textContent = total ? 'Dazu passt gerade nichts.' : 'Hier steht noch nichts. Was du einträgst, kommt gleich in alle Läden, die es führen.';
    },
  };
}

// --- Sortiment: alles, was es in einem Laden gibt, zum Antippen ----------------------------------------

function newAssortment(chainId) {
  const opened = new Set(); // aufgeklappte Bereiche
  let data; // undefined, solange es lädt
  const note = h('p', { class: 'muted note' });
  const areas = h('div', { class: 'areas' });
  const nothing = h('p', { class: 'empty', hidden: true });
  const search = h('input', { type: 'search', placeholder: 'Im Sortiment suchen', 'aria-label': 'Im Sortiment suchen', autocomplete: 'off', enterkeyhint: 'search', oninput: () => draw() });
  const element = h('div', { class: 'tab', hidden: true }, h('div', { class: 'entry-bar' }, search), note, areas, nothing);

  const toggle = ({ name, item }) => {
    if (item) return change(() => book.removeFromShop(item.id, chainId), `${item.name} von der Liste genommen`);
    const result = change(() => book.add(book.shopList(chainId).id, name));
    if (result.kind === 'joined') toast(`${name} gilt jetzt für ${book.describe(book.placeOf(book.item(result.id)))}`);
  };

  const chip = (product, mixed) => h('button', {
    type: 'button', class: `chip product ${mixed && product.assumed ? 'assumed' : ''}`, 'aria-pressed': String(!!product.item), 'data-key': `product ${product.name}`,
    title: mixed && product.assumed ? 'Angenommen, nicht auf der Webseite gesehen' : null, onclick: () => toggle(product),
  }, icon(product.item ? 'check' : 'plus'), product.name);

  function draw() {
    const query = normalize(search.value);
    const all = book.assortment(chainId, data);
    const mixed = (data?.found.length ?? 0) > 0;
    const total = all.reduce((sum, { count }) => sum + count, 0);
    note.textContent = `${total.toLocaleString('de')} Produkte. ${data?.note ?? 'Für diesen Laden gibt es noch keine eigenen Angaben. Hier steht alles, was zu seinen Abteilungen passt.'}`;

    const shown = !query ? all : all.map((entry) => {
      const groups = entry.groups.map((group) => ({ ...group, products: group.products.filter((product) => normalize(product.name).includes(query)) })).filter((group) => group.products.length);
      return { ...entry, groups, count: groups.reduce((sum, group) => sum + group.products.length, 0) };
    }).filter((entry) => entry.count);
    nothing.hidden = shown.length > 0;
    nothing.textContent = `Nichts gefunden für „${search.value.trim()}“. Eintragen kannst du es trotzdem auf der Einkaufsliste.`;

    replaceContent(areas, shown.map(({ area, count, open: noted, groups }) => {
      const id = area?.id ?? '';
      const isOpen = !!query || opened.has(id);
      // Zugeklapptes bleibt leer, sonst stünden immer alle Produkte im Dokument.
      const body = isOpen && h('div', { class: 'area-body' }, groups.map(({ category, products }) => h('section', {},
        h('h4', {}, category?.name ?? 'Ohne Kategorie'), h('div', { class: 'chips' }, products.map((product) => chip(product, mixed))))));
      return h('section', { class: 'panel area' },
        h('h3', {}, h('button', {
          type: 'button', class: 'area-head', 'aria-expanded': String(isOpen), 'data-key': `area ${id}`, disabled: !!query,
          onclick: () => { if (!opened.delete(id)) opened.add(id); draw(); },
        }, categoryTile(book, area?.id), h('span', { class: 'area-name' }, area?.name ?? 'Ohne Kategorie'),
        noted > 0 && h('span', { class: 'noted' }, `${noted} auf der Liste`), h('span', { class: 'count' }, String(count)), icon('chevron-right'))),
        body);
    }));
  }

  return {
    element,
    render() {
      if (data !== undefined) return draw();
      load('sortiment.json').then(({ chains }) => { data = chains.find((entry) => entry.chain_id === chainId) ?? null; draw(); })
        .catch(() => { note.textContent = 'Das Sortiment konnte nicht geladen werden.'; });
    },
  };
}

function editList(id) {
  const list = book.list(id);
  // Eine Liste, die jemand anderes angelegt hat, nimmt man ihm nicht einfach weg.
  const mine = !list.owner_id || list.owner_id === book.meId;
  nameDialog('Liste bearbeiten', list.name, 'Speichern', (name, only) => {
    change(() => { if (name !== list.name) book.renameList(id, name); if (only !== undefined) book.setPrivate(id, only); });
  }, [['Liste löschen', () => { show(null); change(() => book.deleteList(id), `Liste ${list.name} gelöscht`); }]],
  mine && !list.default_chain_id ? { label: PRIVATE, checked: book.isPrivate(id) } : null);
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

/** `name` ist die Kennung des Ziels, damit ein Artikel nicht auf seine eigene Liste gezogen wird. */
function acceptDrop(element, name, getList) {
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
    if (name === (from.is_inbox ? 'inbox' : from.id) || name === from.default_chain_id) return;
    let title;
    const { undo } = book.change(() => {
      const list = getList();
      title = list.name;
      ids.forEach((id) => book.move(id, from, list));
    });
    const mine = book;
    commit();
    toast(`${ids.length === 1 ? book.item(ids[0])?.name ?? 'Artikel' : countItems(ids.length)} auf ${title}`, 'Rückgängig', () => { if (book === mine) { undo(); commit(); } });
  });
}
acceptDrop(byId('inbox'), 'inbox', () => book.inbox);

// ------------------------------------------------------------------------------------------------

if (session.data) enter();
else showLogin();
