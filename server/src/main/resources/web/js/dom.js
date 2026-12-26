// Kleine Helfer für die Oberfläche. Text landet immer als Text im Dokument, nie als HTML.

/** h('button', { class: 'main', onclick: save }, 'Speichern') */
export function h(tag, props = {}, ...children) {
  const element = document.createElement(tag);
  for (const [key, value] of Object.entries(props)) {
    if (value == null || value === false) continue;
    if (key.startsWith('on')) element.addEventListener(key.slice(2), value);
    else if (key in element && key !== 'list' && typeof value !== 'string') element[key] = value;
    else if (key === 'value') element.value = value;
    else element.setAttribute(key, value === true ? '' : value);
  }
  element.append(...children.flat().filter((child) => child != null && child !== false));
  return element;
}

export function icon(name) {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  const use = document.createElementNS('http://www.w3.org/2000/svg', 'use');
  use.setAttribute('href', `img/icons.svg#${name}`);
  svg.setAttribute('class', 'icon');
  svg.setAttribute('aria-hidden', 'true');
  svg.append(use);
  return svg;
}

export const byId = (id) => document.getElementById(id);

/** Tauscht den Inhalt aus und lässt den Fokus auf dem Element mit demselben data-key. */
export function replaceContent(parent, children) {
  const key = parent.contains(document.activeElement) ? document.activeElement.dataset.key : null;
  parent.replaceChildren(...children);
  if (key) [...parent.querySelectorAll('[data-key]')].find((element) => element.dataset.key === key)?.focus();
}

let hideToast;
/** Kurze Meldung unten. Mit Knopf bleibt sie länger. */
export function toast(text, label, action) {
  const box = byId('toast');
  clearTimeout(hideToast);
  const hide = () => { box.hidden = true; };
  box.replaceChildren(h('span', {}, text), ...(label ? [h('button', { type: 'button', onclick: () => { hide(); action(); } }, label)] : []));
  box.hidden = false;
  hideToast = setTimeout(hide, label ? 9000 : 4000);
}
