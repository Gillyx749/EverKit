import { ICONS } from './icons.js';
/** Builds an element. Text always goes in as text, so nothing someone typed can become markup. */
export function h(tag, props, ...kids) {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(props || {})) {
    if (v == null || v === false) continue;
    if (k.startsWith('on')) e.addEventListener(k.slice(2), v); else if (k === 'class') e.className = v; else if (k === 'value') e.value = v; else if (k === 'style') e.style.cssText = v; else e.setAttribute(k, v === true ? '' : v);
  }
  add(e, kids); if (tag === 'select' && props?.value != null) e.value = props.value; return e;
}
const add = (e, kids) => { for (const k of kids.flat(9)) if (k != null && k !== false) e.append(k); };
export function icon(name, cls = '') {
  const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg'); s.setAttribute('viewBox', '0 0 24 24'); s.setAttribute('class', 'i ' + cls); s.setAttribute('aria-hidden', 'true');
  const p = document.createElementNS('http://www.w3.org/2000/svg', 'path'); p.setAttribute('d', ICONS[name] || ''); s.append(p); return s;
}
export const btn = (text, onclick, cls = '', ic) => h('button', { type: 'button', class: 'btn ' + cls, onclick }, ic && icon(ic, 's'), text);
export const iconBtn = (name, label, onclick, cls = '') => h('button', { type: 'button', class: 'icon ' + cls, 'aria-label': label, title: label, onclick }, icon(name));
export const field = (label, input) => h('label', { class: 'f' }, label, input);

export function toast(text, action, run) {
  const t = h('div', { class: 'toast' }, text, action && h('button', { onclick: () => { t.remove(); run(); } }, action));
  const box = document.getElementById('toasts'); for (const o of [...box.children]) if (o.textContent === t.textContent) o.remove(); while (box.children.length > 2) box.firstChild.remove(); box.append(t); setTimeout(() => t.remove(), action ? 9000 : 5000);
}
/** A dialog that settles with whatever `close` is given, or undefined if dismissed. */
export function dialog(title, make) {
  return new Promise(done => {
    let value; const d = h('dialog', { 'aria-label': title }); const close = v => { value = v; d.close(); };
    d.append(h('div', { class: 'stack' }, h('div', { class: 'row' }, h('h2', { class: 'grow' }, title), iconBtn('close', 'Close', () => close())), make(close)));
    d.addEventListener('close', () => { d.remove(); done(value); }); document.body.append(d); d.showModal();
  });
}
export const ask = (title, text, yes, risk) => dialog(title, close => h('div', { class: 'stack' }, h('p', {}, text), h('div', { class: 'end' }, btn('Cancel', () => close(false)), btn(yes, () => close(true), risk ? 'risk' : 'main'))));

/** A section that folds, and remembers whether it was open. */
export function fold(key, open, head, body) {
  let on = open; try { const s = localStorage.getItem('fold:' + key); if (s) on = s === '1'; } catch { /* private window */ }
  const inside = h('div', { class: 'in' }); const b = h('button', { type: 'button', 'aria-expanded': String(on) }, head, icon('expand_more', 'e')); const f = h('div', { class: 'fold' + (on ? ' open' : '') }, b, inside);
  const show = () => { inside.hidden = !on; if (on && !inside.firstChild) add(inside, [body()]); }; show();
  b.addEventListener('click', () => { on = !on; f.classList.toggle('open', on); b.setAttribute('aria-expanded', String(on)); try { localStorage.setItem('fold:' + key, on ? '1' : '0'); } catch { /* fine */ } show(); });
  return f;
}
export function markdown(text) {
  const d = h('div', { class: 'md' });
  d.innerHTML = window.DOMPurify.sanitize(window.marked.parse(text || '', { gfm: true, breaks: true }), { FORBID_TAGS: ['style', 'form', 'button', 'textarea', 'select', 'iframe'], FORBID_ATTR: ['style', 'id', 'name', 'class'], ALLOWED_URI_REGEXP: /^(?:(?:https?|mailto|tel|everkit):|[^a-z]|[a-z+.\-]+(?:[^a-z+.\-:]|$))/i });
  const file = u => { try { u = decodeURI(u); } catch { /* as typed */ } return fileUrl(u); };
  for (const i of d.querySelectorAll('img')) { const s = i.getAttribute('src') || ''; if (s.startsWith('Attachments/')) i.src = file(s); i.loading = 'lazy'; }
  for (const a of d.querySelectorAll('a')) { const s = a.getAttribute('href') || ''; const inner = /^everkit:\/\/item\/([\w:-]+)$/.exec(s); if (inner) a.href = '#/i/' + inner[1]; else if (s.startsWith('Attachments/')) a.href = file(s); if (!s.startsWith('#') && !inner) { a.target = '_blank'; a.rel = 'noopener noreferrer'; } }
  return d;
}
export const fileUrl = p => '/api/files/' + p.split('/').map(encodeURIComponent).join('/');
export const size = n => n < 1024 ? n + ' B' : n < 1048576 ? (n / 1024).toFixed(0) + ' KB' : n < 1073741824 ? (n / 1048576).toFixed(1) + ' MB' : (n / 1073741824).toFixed(2) + ' GB';

/** Works out the built-in formulas: numbers, names, + - * / ^, brackets and exp(). */
export function solve(src, vars) {
  const t = src.match(/\d+(?:\.\d+)?|[A-Za-z]\w*|[-+*/^()]/g); let i = 0;
  const atom = () => { const x = t[i++]; if (x === '(') { const v = sum(); i++; return v; } if (x === '-') return -power(); if (/^\d/.test(x)) return +x; if (t[i] === '(') { i++; const v = sum(); i++; if (x === 'exp') return Math.exp(v); if (x === 'sqrt') return Math.sqrt(v); throw new Error(x); } if (!(x in vars)) throw new Error(x); return vars[x]; };
  const power = () => { const a = atom(); if (t[i] === '^') { i++; return a ** power(); } return a; };
  const product = () => { let a = power(); while (t[i] === '*' || t[i] === '/') a = t[i++] === '*' ? a * power() : a / power(); return a; };
  const sum = () => { let a = product(); while (t[i] === '+' || t[i] === '-') a = t[i++] === '+' ? a + product() : a - product(); return a; };
  return sum();
}
