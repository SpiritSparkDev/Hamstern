// Zeigt den QR-Code, mit dem sich die App ohne Adresse und Passwort anmeldet.
import { byId, h } from './dom.js';
import { openDialog } from './parts.js';

const POLL_MS = 2000;

let cleanup = Promise.resolve();

export function connectDialog(session, onConnected) {
  const box = h('div', { class: 'qr', 'aria-live': 'polite' });
  let open = true;
  let timer;

  const showProblem = (text) => box.replaceChildren(h('p', {}, text), h('button', { type: 'button', class: 'soft', onclick: showCode }, 'Neuen QR-Code zeigen'));

  async function showCode() {
    box.replaceChildren(h('p', { class: 'muted' }, 'Einen Moment …'));
    try {
      await cleanup;
      const { qr, expiresIn } = await session.request('/login-code', { method: 'POST' });
      if (!open) return;
      box.replaceChildren(h('img', { src: `data:image/svg+xml,${encodeURIComponent(qr)}`, alt: 'QR-Code zum Anmelden in der App', width: '280', height: '280' }));
      watch(Date.now() + expiresIn * 1000);
    } catch (error) {
      if (open) showProblem(error.message);
    }
  }

  function watch(until) {
    timer = setTimeout(async () => {
      let state = 'open';
      try {
        ({ state } = await session.request('/login-code'));
      } catch { /* Beim nächsten Mal wieder. */ }
      if (!open) return;
      if (state === 'used') {
        byId('dialog').close();
        onConnected();
      } else if (state === 'none' || Date.now() > until) {
        showProblem('Der QR-Code ist abgelaufen.');
      } else {
        watch(until);
      }
    }, POLL_MS);
  }

  openDialog('App verbinden', h('div', { class: 'connect' },
    h('ol', {},
      h('li', {}, 'Öffne Hamstern auf dem Handy.'),
      h('li', {}, 'Tippe auf Einstellungen und dann auf „Server und Assistenten“.'),
      h('li', {}, 'Tippe auf „QR-Code scannen“ und halte das Handy vor diesen Code.')),
    box,
    h('p', { class: 'muted' }, 'Wer den Code scannt, ist mit deinem Konto angemeldet. Er gilt fünf Minuten und nur einmal.'),
  ), { save: 'Schließen', onSave: () => {} });
  const started = showCode();
  byId('dialog').addEventListener('close', () => {
    open = false;
    clearTimeout(timer);
    // Ein nicht benutzter Code soll nicht weiter gelten.
    cleanup = started.then(() => session.request('/login-code', { method: 'DELETE' })).catch(() => {});
  }, { once: true });
}
