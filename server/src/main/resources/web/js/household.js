// Gemeinsamer Haushalt: wer dazugehört, einladen, beitreten, verlassen.
import { byId, h, icon, toast } from './dom.js';
import { openDialog } from './parts.js';

const KEY = 'hamstern-invite';
const PREFIX = '#einladung=';

/**
 * Der Code aus einem Einladungslink, solange er noch nicht beantwortet ist. Er übersteht das Neuladen, denn dazwischen
 * liegt vielleicht erst noch die Anmeldung. Aus der Adresse verschwindet er gleich.
 */
export function pendingInvite() {
  if (location.hash.startsWith(PREFIX)) {
    sessionStorage.setItem(KEY, location.hash.slice(PREFIX.length));
    history.replaceState(null, '', location.pathname);
  }
  return sessionStorage.getItem(KEY);
}

export const forgetInvite = () => sessionStorage.removeItem(KEY);

const names = (list) => new Intl.ListFormat('de').format(list);

/** Fragt nach, bevor die eigenen Listen mit denen der anderen zusammenkommen. Ruft am Ende immer onDone auf. */
export async function joinDialog(session, code, onDone) {
  let preview;
  try {
    preview = await session.request('/household/invite/check', { method: 'POST', body: { code } });
  } catch (error) {
    // Ohne Verbindung bleibt die Einladung für das nächste Mal liegen.
    if (error.status !== 0) forgetInvite();
    if (error.status !== 401) onDone(error.message);
    return;
  }
  const problem = h('p', { class: 'error', role: 'alert' });
  let joined = false;
  openDialog('Gemeinsamer Haushalt', h('div', { class: 'connect' },
    h('p', {}, h('strong', {}, preview.from), ' lädt dich ein, die Einkaufslisten zu teilen.', preview.members.length > 1 && ` Dabei sind schon ${names(preview.members)}.`),
    h('ul', { class: 'plain-list' },
      h('li', {}, 'Ihr seht und ändert dieselben Listen, jeder mit seinem eigenen Konto.'),
      h('li', {}, 'Deine bisherigen gemeinsamen Listen kommen dazu und sind dann für alle sichtbar.'),
      h('li', {}, 'Private Listen siehst weiterhin nur du.')),
    problem,
  ), { save: 'Beitreten', onSave: () => {
    const button = byId('dialog').querySelector('footer .main');
    button.disabled = true;
    problem.textContent = '';
    session.request('/household/join', { method: 'POST', body: { code } }).then(() => {
      joined = true;
      byId('dialog').close();
    }).catch((error) => {
      problem.textContent = error.message;
      button.disabled = false;
    });
    return false;
  } });
  byId('dialog').addEventListener('close', () => {
    forgetInvite();
    onDone(joined ? `Du teilst dir jetzt die Listen mit ${names(preview.members)}.` : null);
  }, { once: true });
}

/** Wer dazugehört. onLeft läuft, nachdem man den Haushalt verlassen hat. */
export function householdDialog(session, onLeft) {
  const people = h('ul', { class: 'members' }, h('li', { class: 'muted' }, 'Einen Moment …'));
  const invite = h('div', { class: 'invite' });
  const problem = h('p', { class: 'error', role: 'alert' });
  const leave = h('button', { type: 'button', class: 'plain danger', hidden: true, onclick: () => attempt(async () => {
    if (!confirm('Haushalt verlassen? Du behältst eine Kopie der gemeinsamen Listen. Änderungen der anderen siehst du danach nicht mehr, und sie deine auch nicht.')) return;
    await session.request('/household/leave', { method: 'POST' });
    byId('dialog').close();
    onLeft();
  }) }, 'Haushalt verlassen');

  const attempt = async (action) => {
    problem.textContent = '';
    try { await action(); } catch (error) { problem.textContent = error.message; }
  };

  const showInvite = () => attempt(async () => {
    const { url, qr, expiresAt } = await session.request('/household/invite', { method: 'POST' });
    const link = h('input', { value: url, readonly: true, 'aria-label': 'Link zur Einladung', onfocus: () => link.select() });
    const share = navigator.share
      ? h('button', { type: 'button', class: 'main', onclick: () => navigator.share({ title: 'Hamstern', text: 'Lass uns die Einkaufslisten teilen:', url }).catch(() => {}) }, 'Link verschicken')
      : h('button', { type: 'button', class: 'main', onclick: () => {
        link.select();
        navigator.clipboard.writeText(url).then(() => toast('Link kopiert')).catch(() => {});
      } }, 'Link kopieren');
    const until = new Date(expiresAt).toLocaleDateString('de', { weekday: 'long', day: 'numeric', month: 'long' });
    invite.replaceChildren(
      h('p', {}, 'Lass diesen Code mit der Handykamera scannen, oder schick den Link.'),
      h('div', { class: 'qr' }, h('img', { src: `data:image/svg+xml,${encodeURIComponent(qr)}`, alt: 'QR-Code mit der Einladung', width: '280', height: '280' })),
      link, share,
      h('p', { class: 'muted' }, `Die Einladung gilt für eine Person und bis ${until}. Ein eigenes Konto legt sie dabei gleich an, den Registrierungscode braucht sie nicht.`),
    );
    share.focus();
  });
  invite.replaceChildren(
    h('p', { class: 'muted' }, 'Ihr teilt euch alle Listen, jeder mit seinem eigenen Konto. Private Listen sieht nur, wem sie gehören.'),
    h('button', { type: 'button', class: 'soft', onclick: showInvite }, icon('plus'), 'Jemanden einladen'));

  openDialog('Haushalt', h('div', { class: 'connect' }, people, invite, problem, leave), { save: 'Schließen', onSave: () => {} });
  attempt(async () => {
    const { members } = await session.request('/household');
    people.replaceChildren(...members.map(({ name, me }) => h('li', {}, h('span', { class: 'sign', 'aria-hidden': 'true' }, [...name][0]?.toUpperCase() ?? ''), name, me && h('span', { class: 'muted' }, 'du'))));
    leave.hidden = members.length < 2;
  });
}
