import { h, btn, dialog, toast } from './ui.js';
import { nextDate } from './dates.js';
export { nextDate };

const T = (k, l, t = 'text', o) => ({ k, l, t, o });
const brand = [T('brand', 'Brand'), T('model', 'Model'), T('serial', 'Serial number'), T('barcode', 'Barcode')];
/** The same kinds and field names as the Android app, so both read the same files. "start" is new here. */
export const KINDS = {
  project: { one: 'Project', many: 'Projects', icon: 'assignment', route: 'projects', about: 'Something you are working on',
    fields: [T('status', 'Status', 'choice', { idea: 'Idea', active: 'Active', hold: 'On hold', done: 'Done', archived: 'Archived' }), T('start', 'Start', 'date'), T('deadline', 'Deadline', 'date'), T('budget', 'Budget', 'money'), T('goal', 'Goal', 'long')], parent: ['project', 'Part of a bigger project'] },
  task: { one: 'To-do', many: 'To-dos', icon: 'task_alt', route: 'todos', about: 'Something to get done' },
  note: { one: 'Note', many: 'Notes', icon: 'description', route: 'notes', about: 'Write something down' },
  equipment: { one: 'Equipment', many: 'Equipment', icon: 'handyman', route: 'equipment', about: 'Tools and machines, with their history', parent: ['place', 'Where it is kept'], log: true,
    fields: [...brand, T('bought', 'Bought', 'date'), T('paid', 'Price paid', 'money'), T('warranty', 'Warranty ends', 'date'), T('usage', 'Hours or distance'), T('condition', 'Condition')] },
  item: { one: 'Item', many: 'Inventory', icon: 'inventory_2', route: 'inventory', about: 'Things you own, and what they are worth', parent: ['place', 'Where it is'],
    fields: [T('qty', 'How many', 'number'), T('value', 'Cost to replace one', 'money'), T('source', 'Where that price came from', 'choice', { quote: 'Written quote', shop: 'Shop price', valuer: 'Technician or valuer', estimate: 'My estimate' }), T('shop', 'Shop or link'), T('priced', 'Priced on', 'date'), T('paid', 'Price paid', 'money'), T('bought', 'Bought', 'date'), ...brand, T('condition', 'Condition'), T('box', 'Moving box')],
    more: [T('damage', 'What happened to it', 'long'), T('outcome', 'What you are asking for', 'choice', { replace: 'Replace', repair: 'Repair' }), T('tech', 'Looked at by'), T('techOn', 'Looked at on', 'date'), T('finding', 'What they found', 'long')] },
  place: { one: 'Location', many: 'Locations', icon: 'place', route: 'locations', about: 'Rooms, shelves and boxes', fields: [], parent: ['place', 'Inside'] },
  device: { one: 'Network device', many: 'Network', icon: 'lan', route: 'network', about: 'Servers, computers and what runs on them', parent: ['device', 'Runs on'], log: true,
    fields: [T('type', 'What it is', 'choice', { server: 'Server', pc: 'Computer', nas: 'Storage', router: 'Router', switch: 'Switch', wifi: 'Wi-Fi point', vm: 'Virtual machine', container: 'Container', other: 'Something else' }), T('host', 'Name on the network'), T('ip', 'IP address'), T('mac', 'MAC address'), T('where', 'Where it is'), T('os', 'System and version'), T('serial', 'Serial number'), T('hardware', 'Hardware', 'long'), T('services', 'Services and their ports, one on each line', 'long'), T('storage', 'Drives and shares', 'long'), T('cables', 'Cables: which port goes where', 'long'), T('config', 'Settings files and where they are', 'long'), T('backup', 'What is backed up, and where', 'long'), T('restore', 'How to bring it back, step by step', 'long')] },
};
export const STATUS = KINDS.project.fields[0].o;
export const LOG = { note: 'Note', cost: 'Cost', service: 'Service', fault: 'Fault', fix: 'Fix' };

export const S = { items: new Map(), kit: [], version: 0, problems: [], autoError: null };
export class ApiError extends Error { constructor(m, status, data) { super(m); this.status = status; this.data = data; } }
export async function api(method, path, body, raw) {
  let r;
  try { r = await fetch('/api/' + path, { method, headers: { 'X-EverKit': '1', ...(body && !raw ? { 'Content-Type': 'application/json' } : {}) }, body: raw ? body : body ? JSON.stringify(body) : undefined }); }
  catch { throw new ApiError('The server cannot be reached. Nothing was saved.', 0, {}); }
  const d = await r.json().catch(() => ({}));
  if (!r.ok) { if (r.status === 401) window.dispatchEvent(new Event('signedout')); throw new ApiError(d.error || 'Something went wrong on the server.', r.status, d); }
  return d;
}
export async function load() { const s = await api('GET', 'state'); take(s); if (!S.kit.length) S.kit = await api('GET', 'kit'); }
export function take(s) { S.items = new Map(s.items.map(i => [i.id, i])); S.version = s.version; S.problems = s.problems; S.autoError = s.autoError; }
/** Sends one change and puts the answer in place. */
export async function change(method, path, body) {
  const r = await api(method, path, body); for (const i of r.items) S.items.set(i.id, i);
  // Another window saved something in between, so fetch the rest too.
  if (r.version !== S.version + r.items.length) await load(); else S.version = r.version;
  return r.items[0];
}
export const patch = (it, more) => change('PUT', 'items/' + it.id, { ...it, ...more });
export const attempt = async fn => { try { return await fn(); } catch (e) { if (!(e instanceof ApiError)) console.error(e); toast(e.message); if (e.status === 409) { await load().catch(() => {}); window.dispatchEvent(new Event('redraw')); } return undefined; } };

export const live = kind => [...S.items.values()].filter(i => !i.trashed && (!kind || i.kind === kind));
export const kitOf = id => S.kit.find(k => k.id === id);
export const isKnowledge = n => n.kind === 'note' && /^Knowledge(\/|$)/.test(n.folder || '');
/** Everything linked to this, whichever side the link was made from. */
export function linked(id) {
  const me = S.items.get(id); const out = new Map();
  for (const l of me?.links || []) { const x = l.startsWith('kit:') ? kitOf(l) : S.items.get(l); if (x && !x.trashed) out.set(l, x); }
  for (const i of S.items.values()) if (!i.trashed && i.id !== id && i.links?.includes(id)) out.set(i.id, i);
  return [...out.values()];
}
export const projectsOf = id => linked(id).filter(x => x.kind === 'project');
export const children = id => live().filter(i => i.parent === id);
export function pathOf(id) { const n = [], seen = new Set(); while (id && !seen.has(id)) { seen.add(id); const r = S.items.get(id); if (!r || r.trashed) break; n.unshift(r.title); id = r.parent; } return n.join(' / '); }
export const inside = (id, top) => { const seen = new Set(); while (id && !seen.has(id)) { if (id === top) return true; seen.add(id); id = S.items.get(id)?.parent; } return false; };

const p2 = n => String(n).padStart(2, '0');
export const iso = d => `${d.getFullYear()}-${p2(d.getMonth() + 1)}-${p2(d.getDate())}`;
export const today = () => iso(new Date());
export const addDays = (s, n) => { const [y, m, d] = s.split('-').map(Number); return iso(new Date(y, m - 1, d + n)); };
export const toDate = s => { const [y, m, d] = s.split('-').map(Number); return new Date(y, m - 1, d); };
export const okDate = s => /^\d{4}-\d\d-\d\d$/.test(s || '') && iso(toDate(s)) === s;
export function day(s) {
  if (!okDate(s)) return s || ''; const t = today();
  if (s === t) return 'Today'; if (s === addDays(t, 1)) return 'Tomorrow'; if (s === addDays(t, -1)) return 'Yesterday';
  return toDate(s).toLocaleDateString('en-AU', { weekday: 'short', day: 'numeric', month: 'short', ...(s.slice(0, 4) !== t.slice(0, 4) ? { year: 'numeric' } : {}) });
}
export const when = s => new Date(s).toLocaleString('en-AU', { day: 'numeric', month: 'short', year: 'numeric', hour: 'numeric', minute: '2-digit' });
export const clock = s => { const [H, M] = s.split(':').map(Number); return `${H % 12 || 12}:${p2(M)} ${H < 12 ? 'am' : 'pm'}`; };
export const cents = s => { const t = String(s ?? '').replace(/[,$ ]/g, ''); if (!/^(\d+(\.\d{0,2})?|\.\d{1,2})$/.test(t)) return null; const [a, b = ''] = t.split('.'); return Number(a || 0) * 100 + Number((b + '00').slice(0, 2)); };
export const money = c => '$' + (c / 100).toLocaleString('en-AU', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
export const spent = r => (r.log || []).reduce((n, l) => n + (cents(l.amount) || 0), 0);
export const status = p => p.fields?.status || 'active';
export const qty = i => { const n = parseInt(i.fields?.qty, 10); return n >= 0 ? n : 1; };

const RANK = { high: 0, normal: 1, low: 2 };
export const byDue = (a, b) => (a.due || '9999').localeCompare(b.due || '9999') || (a.remind || '99').localeCompare(b.remind || '99') || RANK[a.priority || 'normal'] - RANK[b.priority || 'normal'] || a.title.localeCompare(b.title);
export const byTitle = (a, b) => a.title.localeCompare(b.title, undefined, { numeric: true });
export const byUpdated = (a, b) => b.updated.localeCompare(a.updated);
export const kindOf = x => x.kind === 'article' ? { one: 'Built-in article', icon: 'menu_book' } : x.kind === 'guide' ? { one: 'Troubleshooting guide', icon: 'help' } : isKnowledge(x) ? { one: 'My article', icon: 'lightbulb' } : KINDS[x.kind];
export const href = x => (x.id.startsWith('kit:') ? '#/kit/' : '#/i/') + x.id;

/** Titles first, then everything else that was written down. Every word must be somewhere. */
export function search(q, kinds) {
  const w = q.toLowerCase().split(/\s+/).filter(Boolean); if (!w.length) return [];
  const out = [];
  for (const x of [...live(), ...S.kit]) {
    if (kinds && !kinds.includes(x.kind)) continue;
    const t = x.title.toLowerCase(); const files = (x.attachments || []).join(' ');
    const all = [t, x.body, x.details, x.notes, x.about, (x.also || []).join(' '), (x.tags || []).join(' '), x.folder, files, Object.values(x.fields || {}).join(' '), (x.custom || []).map(c => c.label + ' ' + c.value).join(' '), (x.cards || []).map(c => c.title + ' ' + c.text).join(' '), (x.log || []).map(l => l.text).join(' '), (x.kind === 'task' ? x.steps || [] : []).map(l => l.text).join(' ')].join('\n').toLowerCase();
    if (!w.every(k => all.includes(k))) continue;
    out.push([w.every(k => t.includes(k)) ? (t.startsWith(w[0]) ? 0 : 1) : 2, x]);
  }
  return out.sort((a, b) => a[0] - b[0] || byTitle(a[1], b[1])).map(o => o[1]);
}
