// Regeln der Webseite. Start im Ordner server: node --test src/test/js/
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { beforeEach, test } from 'node:test';
import { Book, place } from '../../main/resources/web/js/logic.js';
import { COLORS, ICONS } from '../../main/resources/web/js/looks.js';
import { addAmount, deleteMeal, describeNeeds, dishes, missingFor, needsOf, plannedMeals, saveDish, saveMeal, scaleQuantity, shopFor, stateOf, subtractAmount, totalText } from '../../main/resources/web/js/meals.js';
import { formatQuantity, lastEntry, parseEntry, parseQuantity, splitEntries, stepQuantity } from '../../main/resources/web/js/text.js';

const read = (file) => JSON.parse(readFileSync(new URL(`../../main/resources/web/${file}`, import.meta.url)));
const catalog = read('catalog.json');
const assortment = read('sortiment.json');
const shops = assortment.chains;
let clock;
let book;
const chain = (name) => book.chains.find((c) => c.name === name).id;
const named = (name) => book.items.filter((item) => item.name === name);
const on = (list) => book.itemsFor(list).filter((item) => !item.checked).map((item) => item.name);

beforeEach(() => {
  clock = Date.parse('2026-12-26T20:00:00Z');
  book = new Book(() => (clock += 1000));
  book.load({ me_id: null, tables: {} });
  book.prepare(catalog);
});

test('reads quantities like the app', () => {
  const cases = {
    '2 Milch': ['Milch', 2, null], '2x Milch': ['Milch', 2, null], '500g Mehl': ['Mehl', 500, 'g'], '1,5 l Cola': ['Cola', 1.5, 'l'],
    '3 Dosen Mais': ['Mais', 3, 'Dose'], 'Milch 2x': ['Milch', 2, null], '7up': ['7up', null, null], 'Vitamin B 12': ['Vitamin B 12', null, null],
    'Milch': ['Milch', null, null], 'constructor 2 x': ['constructor', 2, null],
  };
  for (const [text, [name, quantity, unit]] of Object.entries(cases)) assert.deepEqual(parseEntry(text), { name, quantity, unit }, text);
  assert.deepEqual(splitEntries('1,5 l Milch, 6 Eier und 3 Zwiebeln; Salz und Pfeffer'), ['1,5 l Milch', '6 Eier', '3 Zwiebeln', 'Salz und Pfeffer']);
  assert.equal(lastEntry('Milch, 2 Ei'), '2 Ei');
  assert.equal(formatQuantity(2, 'Dose'), '2 Dosen');
  assert.equal(formatQuantity(1.5, null), '1,5×');
  assert.deepEqual(['1,5', '0', 'x', '', '-1'].map(parseQuantity), [1.5, null, null, null, null]);
});

test('a new account starts with catalog, household and inbox', () => {
  assert.equal(book.needsStart, false);
  assert.deepEqual(book.chains.map((c) => c.name), ['Asia-Markt', 'dm', 'Edeka', 'Globus', 'Kaufland', 'Lidl', 'Netto', 'Rewe', 'Rossmann', 'Simmel']);
  const { tables } = book.export();
  assert.equal(tables.category[0].updated_at, catalog.category[0].updated_at);
  assert.equal(tables.chain_category.length, catalog.chain_category.length);
  assert.equal(tables.shopping_list[0].is_inbox, true);
});

test('adds with quantity and category, and knows what is already there', () => {
  assert.equal(book.quickAdd(book.inbox.id, '2 l kastanienmehl').kind, 'added');
  const [item] = named('Kastanienmehl');
  assert.deepEqual([item.quantity, item.unit, item.product_id], [2, 'l', null]);
  assert.equal(book.category(item.category_id).name, book.category(book.products.exact('Mehl').category_id).name);
  assert.equal(book.quickAdd(book.inbox.id, '3 Kastanienmehl').kind, 'exists');
  assert.equal(named('Kastanienmehl')[0].quantity, 3);
  assert.equal(book.quickAdd(book.inbox.id, '  '), null);
});

test('catalog products reach the own data only once they are used', () => {
  assert.equal(book.products.exact('Kürbiskernöl').name, 'Kürbiskernöl');
  assert.equal(book.export().tables.product, undefined);
  book.quickAdd(book.inbox.id, 'Kürbiskernöl');
  const { tables } = book.export();
  assert.deepEqual(tables.product.map((row) => row.name), ['Kürbiskernöl']);
  assert.equal(tables.item[0].product_id, tables.product[0].id);
});

test('an existing account gets new categories once, but not what was deleted', () => {
  const [gone, missing] = ['Kosmetik', 'Pflanzen und Garten'].map((name) => catalog.category.find((row) => row.name === name));
  const tables = { category: catalog.category.filter((row) => row !== missing).map((row) => (row === gone ? { ...row, deleted_at: row.updated_at } : row)) };
  book = new Book(() => (clock += 1000));
  book.load({ me_id: null, tables });
  assert.equal(book.addStartData(), false);
  book.useCatalog(catalog);
  assert.equal(book.addStartData(), true);
  assert.deepEqual(book.export().tables.category, [missing]);
  assert.equal(book.category(gone.id), null);
  assert.equal(book.addStartData(), false);
});

test('an existing account gets new shops, but keeps deleted ones deleted and its own of the same name', () => {
  const [dm, rossmann, lidl] = ['dm', 'Rossmann', 'Lidl'].map((name) => catalog.chain.find((row) => row.name === name));
  const own = { ...dm, id: crypto.randomUUID(), name: 'DM', created_by: null };
  const others = catalog.chain.filter((row) => ![dm, rossmann, lidl].includes(row));
  book = new Book(() => (clock += 1000));
  book.load({ me_id: null, tables: { category: catalog.category, chain: [...others, own, { ...lidl, deleted_at: lidl.updated_at }] } });
  book.useCatalog(catalog);
  assert.equal(book.addStartData(), true);
  const { tables } = book.export();
  assert.deepEqual(tables.chain.map((row) => row.name), ['Rossmann']);
  assert.deepEqual(tables.chain_category, catalog.chain_category.filter((row) => row.chain_id === rossmann.id));
  assert.deepEqual([book.chain(own.id).name, book.chain(lidl.id)], ['DM', null]);
  assert.equal(book.addStartData(), false);
});

test('the assortment only names known products of known shops', () => {
  assert.deepEqual(shops.map((shop) => book.chain(shop.chain_id).name), shops.map((shop) => shop.name));
  for (const shop of shops) {
    const names = [...shop.found, ...shop.assumed];
    assert.deepEqual(names.filter((name) => !book.products.exact(name)), [], shop.name);
    assert.equal(new Set(names).size, names.length, shop.name);
  }
  // Ein Tipp trägt den Namen unverändert ein, auch von Hand getippt.
  assert.deepEqual(catalog.product.filter(({ name }) => splitEntries(name).length !== 1 || parseEntry(name).name !== name).map(({ name }) => name), []);
});

test('the assortment groups by area and knows what is on the list', () => {
  const [rewe, lidl] = [chain('Rewe'), chain('Lidl')];
  const data = { found: ['Gin', 'Äpfel', 'Birnen'], assumed: ['Tomaten'] };
  const list = book.shopList(rewe);
  const { id } = book.quickAdd(list.id, 'Birnen');
  book.quickAdd(list.id, 'Omas Kompott');
  book.assign(id, place(null, [rewe, lidl]));
  const shown = () => book.assortment(rewe, data).map(({ area, count, open, groups }) => [area?.name ?? null, count, open, groups.map((g) => g.products.map((p) => p.name + (p.assumed ? '?' : '') + (p.item ? '!' : '')))]);
  assert.deepEqual(shown(), [
    ['Obst und Gemüse', 3, 1, [['Äpfel', 'Birnen!'], ['Tomaten?']]],
    ['Getränke', 1, 0, [['Gin']]],
    [null, 1, 1, [['Omas Kompott!']]],
  ]);

  book.removeFromShop(id, rewe);
  assert.deepEqual(book.placeOf(book.item(id)).chainIds, [lidl]);
  book.removeFromShop(id, lidl);
  assert.equal(book.item(id), null);

  // Ein eigener Laden ohne Angaben zeigt, was zu seinen Abteilungen passt.
  const own = book.addShop('Hofladen').default_chain_id;
  book.put('chain', { ...book.chain(own), category_ids: [book.categories.find((c) => c.name === 'Obst und Gemüse').id] });
  assert.deepEqual(book.assortment(own, null).map(({ area }) => area.name), ['Obst und Gemüse']);
});

test('one item in several shops is done everywhere', () => {
  const { id } = book.quickAdd(book.inbox.id, 'Milch');
  book.assign(id, place(null, [chain('Rewe'), chain('Lidl')]));
  const [rewe, lidl] = ['Rewe', 'Lidl'].map((name) => book.listForChain(chain(name)));
  assert.deepEqual([on(rewe), on(lidl), book.undistributed], [['Milch'], ['Milch'], []]);
  assert.equal(book.describe(book.lastPlace('milch')), 'Lidl und Rewe');
  assert.equal(book.quickAdd(book.inbox.id, 'Milch').listName, 'Lidl und Rewe');
  book.setChecked(id, true);
  assert.deepEqual([on(rewe), on(lidl)], [[], []]);
  assert.ok(book.export().tables.item[0].checked_at);
});

test('typing it for a second shop joins both, unless a quantity is given', () => {
  const rewe = book.shopList(chain('Rewe'));
  const lidl = book.shopList(chain('Lidl'));
  book.quickAdd(rewe.id, 'Butter');
  assert.equal(book.quickAdd(lidl.id, 'Butter').kind, 'joined');
  assert.equal(named('Butter').length, 1);
  book.quickAdd(rewe.id, 'Eier');
  assert.equal(book.quickAdd(lidl.id, '6 Eier').kind, 'added');
  assert.equal(named('Eier').length, 2);
});

test('dragging moves between shops and keeps the occasion', () => {
  const rewe = book.shopList(chain('Rewe'));
  const lidl = book.shopList(chain('Lidl'));
  const party = book.newList('Silvester');
  const { id } = book.quickAdd(rewe.id, 'Sekt');
  book.move(id, rewe, lidl);
  assert.deepEqual([on(rewe), on(lidl)], [[], ['Sekt']]);
  book.move(id, lidl, party);
  assert.equal(book.describe(book.placeOf(book.item(id))), 'Silvester (Lidl)');
  book.move(id, lidl, rewe);
  assert.equal(book.describe(book.placeOf(book.item(id))), 'Silvester (Rewe)');
  book.move(id, party, book.inbox);
  assert.deepEqual(book.undistributed.map((item) => item.id), [id]);
});

test('deleting a shop list keeps what another shop also has, and undo restores all', () => {
  const rewe = book.shopList(chain('Rewe'));
  const both = book.quickAdd(rewe.id, 'Milch').id;
  book.assign(both, place(null, [chain('Rewe'), chain('Lidl')]));
  book.quickAdd(rewe.id, 'Brot');
  const { undo } = book.change(() => book.deleteList(rewe.id));
  assert.deepEqual(on(book.listForChain(chain('Lidl'))), ['Milch']);
  assert.equal(named('Brot').length, 0);
  undo();
  assert.deepEqual(on(book.listForChain(chain('Rewe'))).sort(), ['Brot', 'Milch']);
});

test('undo removes what was new', () => {
  const { undo } = book.change(() => book.quickAdd(book.inbox.id, 'Milch'));
  undo();
  assert.equal(named('Milch').length, 0);
  assert.ok(book.export().tables.item[0].deleted_at);
});

test('unchecking an old purchase buys it again', () => {
  const { id } = book.quickAdd(book.shopList(chain('Rewe')).id, 'Milch');
  book.setChecked(id, true);
  clock += 24 * 3600 * 1000;
  book.setChecked(id, false);
  assert.deepEqual(named('Milch').map((item) => item.checked), [true, false]);
  assert.deepEqual(named('Milch')[1].chain_ids, [chain('Rewe')]);
});

test('editing learns the category', () => {
  const { id } = book.quickAdd(book.inbox.id, 'Milch');
  const other = book.categories.find((c) => c.name === 'Tiefkühlprodukte').id;
  const { name, quantity, unit, note, url, requesters } = book.item(id);
  book.updateItem(id, { name, quantity, unit, note, url, requesters, only_at_chain: true, category_id: other, place: place() });
  assert.equal(book.item(id).only_at_chain, false);
  assert.equal(book.products.exact('Milch').category_id, other);
});

test('what changes while saving stays, and the known row is always outbid', () => {
  const { id } = book.quickAdd(book.inbox.id, 'Milch');
  const sent = book.pending();
  const answer = book.export(sent);
  book.quickAdd(book.inbox.id, '2 Milch');
  book.confirm(sent);
  book.load(answer);
  assert.equal(book.item(id).quantity, 2);
  assert.equal(book.pending().size, 1);

  // Die Uhr dieses Rechners geht nach.
  const ahead = book.export();
  ahead.tables.item[0].updated_at = '2027-03-01T00:00:00.123456+00:00';
  book.confirm(book.pending());
  book.load({ ...answer, tables: { ...answer.tables, item: ahead.tables.item } });
  book.setChecked(id, true);
  assert.ok(Date.parse(book.export().tables.item[0].updated_at) > Date.parse('2027-03-01T00:00:00.123Z'));
});

test('plus and minus step in sensible amounts', () => {
  assert.deepEqual([[null, null, 1], [2, null, -1], [1, null, -1], [null, null, -1]].map((args) => stepQuantity(...args)), [2, 1, 1, null]);
  assert.deepEqual([[500, 'g', 1], [50, 'g', -1], [1.5, 'l', -1], [null, 'kg', 1]].map((args) => stepQuantity(...args)), [550, 50, 1, 0.5]);
  const { id } = book.quickAdd(book.inbox.id, '2 l Milch');
  book.setQuantity(id, 2.5);
  assert.deepEqual([book.item(id).quantity, book.item(id).unit], [2.5, 'l']);
});

test('suggests what was bought often and is not on a list', () => {
  const buy = (list, name) => book.setChecked(book.quickAdd(list.id, name).id, true);
  const [rewe, lidl] = ['Rewe', 'Lidl'].map((name) => book.shopList(chain(name)));
  for (let i = 0; i < 3; i++) buy(rewe, 'Milch');
  for (let i = 0; i < 2; i++) buy(lidl, 'Brot');
  buy(lidl, 'Sekt');
  const names = (id) => book.often(id).map((entry) => entry.name);
  assert.deepEqual([names(), names(chain('Lidl'))], [['Milch', 'Brot'], ['Brot']]);
  book.quickAdd(book.inbox.id, 'milch');
  assert.deepEqual(names(), ['Brot']);
});

test('groups by area, and only recent purchases count for this trip', () => {
  const rewe = book.shopList(chain('Rewe'));
  for (const name of ['Xyzzy', 'Milch', 'Bananen', 'Äpfel']) book.quickAdd(rewe.id, name);
  const groups = book.byArea(book.itemsFor(rewe));
  assert.deepEqual(groups.map((group) => group.items.map((item) => item.name)), [['Äpfel', 'Bananen'], ['Milch'], ['Xyzzy']]);
  assert.equal(groups.at(-1).area, null);
  book.setChecked(named('Milch')[0].id, true);
  assert.equal(book.justBought(book.itemsFor(rewe)).length, 1);
  clock += 13 * 3600 * 1000;
  assert.equal(book.justBought(book.itemsFor(rewe)).length, 0);
});

test('private lists stay apart from the shared shops', () => {
  const list = book.newList('Geschenke', null, false, true);
  assert.deepEqual([list.visibility, list.household_id], ['private', null]);
  book.quickAdd(list.id, 'Ring');
  // Eine eigene Kategorie würde ein Produkt anlegen, das alle im Haushalt sehen.
  const [ring] = named('Ring');
  const [category] = book.categories.filter((c) => c.level === 3);
  book.updateItem(ring.id, { name: 'Ring', category_id: category.id, place: place(list.id) });
  assert.equal(named('Ring')[0].category_id, category.id);
  assert.equal([...book.rows.product.values()].some((product) => product.name === 'Ring'), false);

  // Eine private Liste für einen Laden ersetzt nicht dessen gemeinsame.
  const own = book.newList('Meins bei Rewe', chain('Rewe'), false, true);
  assert.equal(book.listForChain(chain('Rewe')), null);
  book.quickAdd(own.id, 'Milch');
  const shop = book.shopList(chain('Rewe'));
  assert.notEqual(shop.id, own.id);
  assert.equal(book.quickAdd(shop.id, 'Milch').kind, 'added');
  assert.deepEqual([on(own), on(book.list(shop.id))], [['Milch'], ['Milch']]);

  book.setPrivate(list.id, false);
  assert.deepEqual([book.list(list.id).visibility, book.list(list.id).household_id], ['household', book.householdId]);
  book.setPrivate(book.inbox.id, true);
  assert.equal(book.inbox.visibility, 'household');
  assert.equal(book.export().personal, true);
});

test('something new goes to every shop that carries it', () => {
  book.useAssortment({ chains: [{ chain_id: chain('Rewe'), found: ['Milch', 'Gin'], assumed: [] }, { chain_id: chain('Lidl'), found: [], assumed: ['Milch'] }] });
  const party = book.newList('Silvester');
  const { result, undo } = book.change(() => book.quickAdd(book.inbox.id, '2 milch'));
  assert.deepEqual([result.kind, result.shops], ['added', 'Lidl und Rewe']);
  const [rewe, lidl] = ['Rewe', 'Lidl'].map((name) => book.listForChain(chain(name)));
  assert.deepEqual([on(rewe), on(lidl), book.undistributed, named('Milch').length], [['Milch'], ['Milch'], [], 1]);

  // Noch einmal: nachfragen, mit Menge nur die Menge ändern.
  assert.equal(book.quickAdd(book.inbox.id, 'Milch').kind, 'elsewhere');
  assert.equal(book.quickAdd(book.inbox.id, '3 Milch').kind, 'exists');
  assert.deepEqual(named('Milch').map((item) => item.quantity), [3]);
  assert.equal(book.quickAdd(book.inbox.id, '3 Milch', true).kind, 'added');
  assert.equal(named('Milch').length, 2);
  undo();
  assert.equal(named('Milch').length, 1);

  // Wer Laden oder Anlass nennt, meint nur diesen. Unbekanntes wartet, bis es einmal zugeteilt war.
  book.quickAdd(book.shopList(chain('Netto')).id, 'Gin');
  assert.deepEqual(named('Gin')[0].chain_ids, [chain('Netto')]);
  book.quickAdd(party.id, 'Gin');
  assert.deepEqual(named('Gin')[1].chain_ids, []);
  const { id, shops: none } = book.quickAdd(book.inbox.id, 'Omas Kompott');
  assert.deepEqual([none, book.undistributed.map((item) => item.id)], ['', [id]]);
  book.assign(id, place(null, [chain('Edeka')]));
  book.setChecked(id, true);
  assert.equal(book.quickAdd(book.inbox.id, 'Omas Kompott').shops, 'Edeka');
});

test('the real assortment covers everyday things', () => {
  book.useAssortment(assortment);
  assert.equal(book.quickAdd(book.inbox.id, 'Milch').shops, 'Edeka, Globus, Kaufland, Lidl, Netto, Rewe und Simmel');
  for (const name of ['Banane', 'Gurken', 'Avocados', 'Zwiebel', 'Ei', 'Klopapier', 'Toast', 'Wein']) assert.ok(book.carriers(name).length > 2, name);
  assert.equal(book.describe(place(null, book.carriers('Wimpernserum'))), 'dm und Rossmann');
  assert.equal(book.describe(place(null, book.carriers('Gochujang'))), 'Asia-Markt');
  assert.deepEqual(book.carriers('Omas Kompott'), []);
  // Andere Wörter führen zu bekannten Produkten und sind nicht selbst welche.
  assert.deepEqual(Object.values(assortment.aliases).flat().filter((name) => !book.products.exact(name)), []);
  assert.deepEqual(Object.keys(assortment.aliases).filter((name) => book.products.exact(name)), []);
});

test('private lists stay out of the automatic distribution', () => {
  book.useAssortment({ chains: [{ chain_id: chain('Rewe'), found: ['Milch'], assumed: [] }] });
  const own = book.newList('Meins bei Lidl', chain('Lidl'), false, true);
  book.quickAdd(own.id, 'Milch');
  // Die Milch auf der privaten Liste sieht im Haushalt sonst niemand, also kommt sie noch einmal zu den Läden.
  assert.deepEqual([book.quickAdd(book.inbox.id, '2 Milch').shops, named('Milch').length], ['Lidl und Rewe', 2]);
  assert.deepEqual([on(own), named('Milch').find((item) => item.list_id === own.id).quantity], [['Milch'], null]);
});

test('a new item gets category, icon and color, and keeps them for next time', () => {
  const household = book.categories.find((category) => category.name === 'Haushalt und Hygiene').id;
  const look = { category_id: household, icon: 'hammer', color: 3 };
  const of = ({ category_id, icon, color }) => ({ category_id, icon, color });
  const { id } = book.addWithLook(book.inbox.id, '2x Fugenkratzer', look);
  assert.deepEqual(of(book.item(id)), look);
  assert.equal(book.item(id).quantity, 2);
  book.deleteItem(id);
  assert.deepEqual(of(named('Fugenkratzer')[0] ?? book.item(book.quickAdd(book.inbox.id, 'fugenkratzer').id)), look);

  // Nur das Icon geändert, dann Icon und Farbe wieder wie die Kategorie.
  const item = named('Fugenkratzer')[0];
  const edit = (change) => book.updateItem(item.id, { ...of(book.item(item.id)), name: 'Fugenkratzer', place: place(), ...change });
  edit({ icon: 'tool' });
  assert.deepEqual(of(book.products.exact('Fugenkratzer')), { ...look, icon: 'tool' });
  edit({ icon: null, color: null });
  assert.deepEqual(of(book.products.exact('Fugenkratzer')), { category_id: household, icon: null, color: null });
});

test('the look also reaches an item that is already on a list', () => {
  const rewe = book.shopList(chain('Rewe'));
  const { id } = book.quickAdd(rewe.id, 'Fugenkratzer');
  assert.equal(book.addWithLook(book.inbox.id, 'Fugenkratzer', { category_id: null, icon: 'tool', color: 1 }).kind, 'elsewhere');
  assert.equal(book.item(id).icon, 'tool');
  assert.equal(book.addWithLook(rewe.id, 'Fugenkratzer', { category_id: null, icon: 'paint', color: 1 }).id, id);
  assert.equal(book.item(id).icon, 'paint');
  assert.deepEqual(book.placeOf(book.item(id)).chainIds, [chain('Rewe')]);
});

test('app and website offer the same icons and colors, and every icon has a picture', () => {
  const svg = readFileSync(new URL('../../main/resources/web/img/icons.svg', import.meta.url), 'utf8');
  const app = readFileSync(new URL('../../../../android/app/src/main/kotlin/app/hamstern/ui/components/Looks.kt', import.meta.url), 'utf8');
  const web = ICONS.flatMap(([, icons]) => Object.entries(icons));
  assert.deepEqual([...app.matchAll(/LookIcon\("([^"]+)", "([^"]+)"/g)].map((found) => [found[1], found[2]]), web);
  assert.deepEqual([...app.split('LOOK_COLORS')[1].matchAll(/"([^"]+)"/g)].map((found) => found[1]), COLORS);
  for (const [id] of web) assert.ok(svg.includes(`<symbol id="${id}"`), id);
  for (const { icon } of catalog.category) assert.ok(web.some(([id]) => id === icon), icon);
});

test('shows everything that is needed, grouped, sorted and filtered', () => {
  const rewe = chain('Rewe');
  const lidl = chain('Lidl');
  const add = (name, target) => { const { id } = book.quickAdd(book.inbox.id, name); book.assign(id, target); return id; };
  add('Milch', place(null, [rewe, lidl]));
  const apples = add('Äpfel', place(null, [rewe]));
  const party = book.newList('Party');
  add('Bier', place(party.id, [lidl]));
  add('Seife', place());
  book.setChecked(add('Brot', place(null, [rewe])), true);
  const names = (options) => book.overview(options).groups.map(({ title, items }) => [title, items.map((item) => item.name)]);
  const only = (filter) => book.overview({ sort: 'name', filter }).open.map((item) => item.name);

  assert.deepEqual(names(), [['Obst und Gemüse', ['Äpfel']], ['Kühlregal und Molkereiprodukte', ['Milch']], ['Getränke', ['Bier']], ['Haushalt und Hygiene', ['Seife']]]);
  assert.deepEqual(names({ group: 'place' }), [['Lidl', ['Bier', 'Milch']], ['Rewe', ['Äpfel', 'Milch']], ['Party', ['Bier']], ['Noch zu verteilen', ['Seife']]]);
  assert.deepEqual(names({ group: 'none', sort: 'newest' }), [[null, ['Seife', 'Bier', 'Äpfel', 'Milch']]]);
  assert.deepEqual(names({ group: 'none', sort: 'oldest' }), [[null, ['Milch', 'Äpfel', 'Bier', 'Seife']]]);
  assert.deepEqual(names({ group: 'none', sort: 'category' }), [[null, ['Äpfel', 'Milch', 'Bier', 'Seife']]]);
  assert.deepEqual(names({ group: 'wisher' }), [['Für alle', ['Äpfel', 'Bier', 'Milch', 'Seife']]]);

  const food = book.categories.find((category) => category.name === 'Nahrungsmittel').id;
  assert.deepEqual(only({ places: new Set([rewe]) }), ['Äpfel', 'Milch']);
  assert.deepEqual(only({ places: new Set([rewe, party.id]) }), ['Äpfel', 'Bier', 'Milch']);
  assert.deepEqual(only({ places: new Set([lidl]), categories: new Set([food]), query: 'mil' }), ['Milch']);
  assert.deepEqual(names({ group: 'place', filter: { places: new Set([rewe]) } }), [['Rewe', ['Äpfel', 'Milch']]]);
  assert.deepEqual(only({ places: new Set(['inbox']) }), ['Seife']);
  assert.deepEqual([book.overview().total, book.overview().bought.length], [4, 0]);
  assert.deepEqual(book.overview({ filter: { bought: true } }).bought.map((item) => item.name), ['Brot']);

  // Der Filter bleibt abwählbar, auch wenn dort nichts mehr offen ist.
  const filter = { places: new Set([rewe]) };
  assert.equal(book.overview({ filter }).choices.places.find((choice) => choice.id === rewe).count, 2);
  book.setChecked(apples, true);
  named('Milch').forEach((item) => book.setChecked(item.id, true));
  assert.deepEqual(book.overview({ filter }).groups, []);
  assert.equal(book.overview({ filter }).choices.places.find((choice) => choice.id === rewe).count, 0);
});

// --- Gerichte-Planer ------------------------------------------------------------------------------

const eat = (text, more = {}) => ({ ...parseEntry(text), at_home: false, ...more });
const plan = (day, name, items, id = null) => saveMeal(book, id, { day, slot: 'dinner', name, servings: 4, items: items.map((item) => (typeof item === 'string' ? eat(item) : item)) });
const shop = () => shopFor(book, missingFor(book, plannedMeals(book)));
const amount = (name) => { const [item] = named(name); return item && [item.quantity, item.unit]; };
const meal = (name) => plannedMeals(book).find((row) => row.name === name);

test('amounts of the same kind add up, others stay apart', () => {
  assert.deepEqual(addAmount({ quantity: 500, unit: 'g' }, { quantity: 1, unit: 'kg' }), { quantity: 1.5, unit: 'kg' });
  assert.deepEqual(addAmount({ quantity: 2, unit: null }, { quantity: 1, unit: 'Stück' }), { quantity: 3, unit: 'Stück' });
  assert.deepEqual(addAmount({ quantity: 500, unit: 'g' }, { quantity: 2, unit: null }), { quantity: 500, unit: 'g' });
  assert.deepEqual(subtractAmount({ quantity: 1.5, unit: 'l' }, { quantity: 700, unit: 'ml' }), { quantity: 800, unit: 'ml' });
  assert.deepEqual(subtractAmount({ quantity: 200, unit: 'g' }, { quantity: 500, unit: 'g' }), { quantity: null, unit: null });
  assert.equal(totalText([{ quantity: 500, unit: 'g' }, { quantity: 2, unit: null }, { quantity: 300, unit: 'g' }, { quantity: null, unit: null }]), '800 g + 2×');
});

test('meals of one day are unlimited and sorted by time of day', () => {
  const add = (day, slot, name) => saveMeal(book, null, { day, slot, name, servings: 2, items: [] });
  add('2026-12-31', 'dinner', 'Raclette');
  add('2026-12-31', null, 'Irgendwann');
  add('2026-12-31', 'breakfast', 'Müsli');
  add('2026-12-31', 'dinner', 'Bowle');
  add('2026-12-30', 'snack', 'Kuchen');
  assert.deepEqual(plannedMeals(book).map((row) => row.name), ['Kuchen', 'Müsli', 'Raclette', 'Bowle', 'Irgendwann']);
});

test('shared ingredients become one item that knows what it is for', () => {
  book.useAssortment(assortment);
  plan('2026-12-30', 'Lasagne', ['500 g Hackfleisch', '2 Zwiebeln', 'Salz']);
  plan('2027-01-01', 'Chili', ['1 kg Hackfleisch', '3 Zwiebeln']);
  assert.deepEqual(missingFor(book, plannedMeals(book)).map((want) => [want.name, want.uses.length]), [['Hackfleisch', 2], ['Zwiebeln', 2], ['Salz', 1]]);
  shop();
  assert.deepEqual(amount('Hackfleisch'), [1.5, 'kg']);
  assert.deepEqual(amount('Zwiebeln'), [5, null]);
  assert.ok(named('Hackfleisch')[0].chain_ids.includes(chain('Rewe')));
  assert.equal(describeNeeds(needsOf(book, named('Hackfleisch')[0].id), '2026-12-30'), 'Lasagne (heute, 500 g) und Chili (Fr, 1 kg)');
  assert.equal(describeNeeds(needsOf(book, named('Salz')[0].id), '2026-12-29'), 'Lasagne (morgen)');
  assert.deepEqual(missingFor(book, plannedMeals(book)), []);
});

test('changing or deleting a meal changes the shopping list with it', () => {
  plan('2026-12-30', 'Lasagne', ['500 g Hackfleisch', 'Salz']);
  plan('2027-01-01', 'Chili', ['400 g Hackfleisch', '2 Dosen Mais']);
  shop();
  plan('2027-01-01', 'Chili', ['600 g Hackfleisch'], meal('Chili').id);
  assert.deepEqual(amount('Hackfleisch'), [1.1, 'kg']);
  assert.equal(amount('Mais'), undefined);
  const { undo } = book.change(() => deleteMeal(book, meal('Lasagne').id));
  assert.deepEqual(amount('Hackfleisch'), [600, 'g']);
  assert.equal(amount('Salz'), undefined);
  undo();
  assert.deepEqual(amount('Hackfleisch'), [1.1, 'kg']);
  assert.deepEqual(amount('Salz'), [null, null]);
  assert.equal(needsOf(book, named('Hackfleisch')[0].id).length, 2);
});

test('what was on the list before the plan stays there', () => {
  book.quickAdd(book.inbox.id, '1 l Milch');
  book.quickAdd(book.inbox.id, 'Mehl');
  plan('2026-12-30', 'Pfannkuchen', ['500 ml Milch', '500 g Mehl', '2 Eier']);
  assert.deepEqual(missingFor(book, plannedMeals(book)).map((want) => want.item?.name ?? null), ['Milch', 'Mehl', null]);
  shop();
  assert.deepEqual(amount('Milch'), [1.5, 'l']);
  deleteMeal(book, meal('Pfannkuchen').id);
  assert.deepEqual([amount('Milch'), amount('Mehl'), amount('Eier')], [[1, 'l'], [null, null], undefined]);
});

test('units that do not match keep both needs visible', () => {
  plan('2026-12-30', 'Suppe', ['500 g Möhren']);
  plan('2026-12-31', 'Salat', ['2 Möhren']);
  shop();
  assert.deepEqual(amount('Möhren'), [500, 'g']);
  deleteMeal(book, meal('Suppe').id);
  assert.deepEqual(amount('Möhren'), [2, null]);
});

test('at home, bought and missing', () => {
  plan('2026-12-30', 'Lasagne', ['500 g Hackfleisch', 'Salz', 'Käse']);
  const [meat, salt, cheese] = missingFor(book, plannedMeals(book));
  shopFor(book, [meat, cheese], [salt]);
  const states = () => meal('Lasagne').items.map((entry) => stateOf(book, entry));
  assert.deepEqual(states(), ['list', 'home', 'list']);
  book.setChecked(named('Hackfleisch')[0].id, true);
  book.deleteItem(named('Käse')[0].id);
  assert.deepEqual(states(), ['bought', 'home', 'missing']);
  // Gekauftes bleibt gekauft, auch wenn sich die Mahlzeit ändert.
  plan('2026-12-30', 'Lasagne', [eat('700 g Hackfleisch'), eat('Käse', { at_home: true })], meal('Lasagne').id);
  assert.deepEqual(states(), ['bought', 'home']);
  assert.deepEqual(amount('Hackfleisch'), [500, 'g']);
});

test('an occasion list stays apart from the plan', () => {
  const party = book.newList('Party');
  book.quickAdd(party.id, '3 Käse');
  plan('2026-12-30', 'Auflauf', ['1 Käse']);
  shop();
  assert.deepEqual(named('Käse').map((item) => item.quantity).sort(), [1, 3]);
});

test('dishes are saved once per name and scaled to the number of people', () => {
  saveDish(book, { name: 'Lasagne', servings: 4, items: [eat('500 g Hackfleisch'), eat('250 g Hackfleisch'), eat('3 Eier')] });
  saveDish(book, { name: 'lasagne', servings: 2, items: [eat('300 g Hackfleisch')] });
  assert.equal(dishes(book).length, 1);
  assert.deepEqual(dishes(book)[0].items, [{ name: 'Hackfleisch', quantity: 300, unit: 'g' }]);
  assert.deepEqual([scaleQuantity(500, 'g', 4, 6), scaleQuantity(3, null, 4, 2), scaleQuantity(1, 'l', 4, 1), scaleQuantity(null, null, 4, 1)], [750, 2, 0.25, null]);
});

test('meals and dishes survive the way to the server and back in order', () => {
  plan('2026-12-30', 'Lasagne', ['Salz', '500 g Hackfleisch', 'Käse']);
  saveDish(book, { name: 'Lasagne', servings: 4, items: meal('Lasagne').items });
  shop();
  const sent = JSON.parse(JSON.stringify(book.export()));
  assert.deepEqual(sent.tables.meal_item.map((row) => row.position), [0, 1, 2]);
  assert.ok(sent.tables.meal_item.every((row) => row.meal_id && row.item_id && row.item_created === true && row.at_home === false));
  sent.tables.meal_item.reverse();
  sent.tables.template_item.reverse();
  const other = new Book(() => clock);
  other.load({ me_id: null, tables: sent.tables });
  assert.deepEqual(plannedMeals(other)[0].items.map((entry) => entry.name), ['Salz', 'Hackfleisch', 'Käse']);
  assert.deepEqual(dishes(other)[0].items.map((entry) => entry.name), ['Salz', 'Hackfleisch', 'Käse']);
  assert.equal(needsOf(other, other.items.find((item) => item.name === 'Salz').id).length, 1);
});
