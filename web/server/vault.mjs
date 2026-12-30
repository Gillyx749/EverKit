// The vault: a folder of plain files in EverKit's own format (schema 1). The folder is the authority;
// everything held in memory here can be rebuilt from it.
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { nextDate } from '../public/dates.js';

export const KINDS = { project: 'Projects', equipment: 'Equipment', item: 'Inventory', place: 'Places', device: 'Network' };
const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;
const DATE = /^\d{4}-\d{2}-\d{2}$/;
const REPEATS = ['none', 'daily', 'weekly', 'monthly', 'yearly'];
const LOGS = ['note', 'cost', 'service', 'fault', 'fix'];
const KEEP = 20;

export class Problem extends Error {
  constructor(message, status = 400, extra = {}) { super(message); this.status = status; this.extra = extra; }
}
const bad = m => { throw new Problem(m); };
const sha = b => crypto.createHash('sha256').update(b).digest('hex');
export const isId = s => typeof s === 'string' && UUID.test(s);
export const isDate = s => {
  if (typeof s !== 'string' || !DATE.test(s)) return false;
  const d = new Date(s + 'T00:00:00Z');
  return !isNaN(d) && d.toISOString().slice(0, 10) === s;
};
const isInstant = s => typeof s === 'string' && /^\d{4}-\d\d-\d\dT[\d:.]+(Z|[+-]\d\d:\d\d)$/.test(s) && !isNaN(Date.parse(s));

/** A file name that works on Windows, Android, macOS and Linux. */
export function safeName(title) {
  let s = String(title).replace(/[\x00-\x1f\\/:*?"<>|\x7f]/g, ' ').replace(/\s+/g, ' ').replace(/^[ .]+|[ .]+$/g, '');
  while (Buffer.byteLength(s) > 120) s = [...s].slice(0, -1).join('');
  s = s.replace(/^[ .]+|[ .]+$/g, '');
  if (!s) return 'Untitled';
  return /^(con|prn|aux|nul|com\d|lpt\d)(\..*)?$/i.test(s) ? '_' + s : s;
}

/** Whole cents from what someone typed, or null. */
export function cents(s) {
  const t = String(s).replace(/[,$ ]/g, '');
  if (!/^(\d+(\.\d{0,2})?|\.\d{1,2})$/.test(t)) return null;
  const [a, b = ''] = t.split('.');
  const n = Number(a || 0) * 100 + Number((b + '00').slice(0, 2));
  return n <= 1e14 ? n : null;
}
const plain = c => `${Math.floor(c / 100)}.${String(c % 100).padStart(2, '0')}`;

// ---- Notes: Markdown with a short header ----
export function parseNote(raw) {
  const text = raw.replace(/^\uFEFF/, '');
  const none = { body: text, tags: [], attachments: [], links: [], extra: [] };
  if (!/^---\r?\n/.test(text)) return none;
  let pos = text.indexOf('\n') + 1; const lines = []; let closed = false;
  while (pos < text.length) {
    let end = text.indexOf('\n', pos);
    const line = (end < 0 ? text.slice(pos) : text.slice(pos, end)).replace(/\r$/, '');
    pos = end < 0 ? text.length : end + 1;
    if (line === '---') { closed = true; break; }
    lines.push(line);
  }
  if (!closed) return none;
  const n = { ...none, extra: [], body: text.slice(pos) };
  const ours = lines.includes('everkit: note/1');
  const scalar = s => { if (s.startsWith('"')) { try { return String(JSON.parse(s)); } catch { return s; } } return s.replace(/^'(.*)'$/, '$1'); };
  for (const line of lines) {
    if (line === 'everkit: note/1') continue;
    const i = line.indexOf(':'); const key = i < 0 ? '' : line.slice(0, i); const v = line.slice(i + 1).trim();
    let ok = false;
    if (key === 'title' && v) { n.title = scalar(v); ok = true; }
    else if (ours) {
      if (key === 'id' && isId(v)) { n.id = v; ok = true; }
      else if (['created', 'updated', 'trashed'].includes(key) && isInstant(v)) { n[key] = v; ok = true; }
      else if (key === 'revision' && /^\d+$/.test(v)) { n.revision = Number(v); ok = true; }
      else if (key === 'trashedFrom') { n.trashedFrom = scalar(v); ok = true; }
      else if (['tags', 'attachments', 'links'].includes(key)) { try { const l = JSON.parse(v); if (Array.isArray(l)) { n[key] = l.map(String); ok = true; } } catch { /* kept below */ } }
    }
    if (!ok) n.extra.push(line);
  }
  return n;
}
export function writeNote(n) {
  const l = ['---', 'everkit: note/1', `id: ${n.id}`, `title: ${JSON.stringify(n.title)}`, `created: ${n.created}`, `updated: ${n.updated}`, `revision: ${n.revision}`, `tags: ${JSON.stringify(n.tags)}`];
  if (n.attachments.length) l.push(`attachments: ${JSON.stringify(n.attachments)}`);
  if (n.links.length) l.push(`links: ${JSON.stringify(n.links)}`);
  if (n.trashed) l.push(`trashed: ${n.trashed}`);
  if (n.trashedFrom) l.push(`trashedFrom: ${JSON.stringify(n.trashedFrom)}`);
  return [...l, ...n.extra, '---', ''].join('\n') + n.body;
}

const strings = v => Array.isArray(v) && v.every(x => typeof x === 'string');
function parseJson(raw, kind) {
  const o = JSON.parse(raw.replace(/^\uFEFF/, ''));
  if (o.format !== (kind === 'task' ? 'everkit-task/1' : 'everkit-record/1') || !isId(o.id) || typeof o.title !== 'string' || !isInstant(o.created)) throw new Error('format');
  if (kind !== 'task' && o.kind !== kind) throw new Error('kind');
  for (const k of ['links', 'attachments']) if (o[k] !== undefined && !strings(o[k])) throw new Error(k);
  for (const k of ['log', 'custom', 'cards']) if (kind !== 'task' && o[k] !== undefined && !Array.isArray(o[k])) throw new Error(k);
  if (kind === 'task' && o.steps !== undefined && !(Array.isArray(o.steps) && o.steps.every(s => typeof s?.text === 'string'))) throw new Error('steps');
  if (o.fields !== undefined && kind !== 'task' && (typeof o.fields !== 'object' || !o.fields)) throw new Error('fields');
  return { ...o, kind, links: o.links || [], updated: o.updated || o.created, revision: o.revision || 1 };
}

const str = (v, name, max = 200_000) => { if (v == null) return ''; if (typeof v !== 'string') bad(`${name} is not text.`); if (v.length > max) bad(`${name} is too long.`); return v; };
const title = v => str(v, 'The title', 500).replace(/\s+/g, ' ').trim();
const idList = v => { if (v == null) return []; if (!strings(v)) bad('The links are not valid.'); return [...new Set(v)].filter(x => isId(x) || /^kit:[\w-]+$/.test(x)); };

export class Vault {
  constructor(root) { this.root = root; this.items = new Map(); this.meta = new Map(); this.problems = []; this.version = 1; this.open(); }

  full(rel) {
    const p = path.resolve(this.root, rel);
    if (path.isAbsolute(rel) || !p.startsWith(this.root + path.sep)) throw new Problem('That path is not allowed.');
    return p;
  }
  /** Writes beside the target, flushes, then swaps it in, so a power cut leaves the old file or the new one, never half. */
  write(rel, data) {
    const p = this.full(rel); fs.mkdirSync(path.dirname(p), { recursive: true });
    const tmp = path.join(path.dirname(p), `.${crypto.randomUUID()}.tmp`);
    try {
      const fd = fs.openSync(tmp, 'wx');
      try { fs.writeFileSync(fd, data); fs.fsyncSync(fd); } finally { fs.closeSync(fd); }
      fs.renameSync(tmp, p);
    } catch (e) { fs.rmSync(tmp, { force: true }); throw e; }
    try { const d = fs.openSync(path.dirname(p), 'r'); try { fs.fsyncSync(d); } finally { fs.closeSync(d); } } catch { /* not supported everywhere */ }
  }
  walk(rel) {
    const out = []; let list;
    try { list = fs.readdirSync(path.join(this.root, rel), { withFileTypes: true }); } catch { return out; }
    for (const e of list) {
      const p = rel ? `${rel}/${e.name}` : e.name;
      if (e.isDirectory()) out.push(...this.walk(p)); else if (e.isFile()) out.push(p);
    }
    return out;
  }

  open() {
    fs.mkdirSync(this.root, { recursive: true });
    const marker = path.join(this.root, 'everkit-vault.json');
    if (!fs.existsSync(marker)) {
      if (fs.readdirSync(this.root).some(f => !f.startsWith('.'))) throw new Problem('The vault folder has files in it but no everkit-vault.json, so nothing was changed.');
      for (const d of ['Notes/Inbox', 'Notes/Knowledge', 'Attachments', 'Trash', 'Records/Tasks']) fs.mkdirSync(path.join(this.root, d), { recursive: true });
      this.write('everkit-vault.json', JSON.stringify({ format: 'everkit-vault', schema: 1, id: crypto.randomUUID(), created: new Date().toISOString(), createdBy: 'EverKit Web 1.1.1' }, null, 4));
    }
    let m; try { m = JSON.parse(fs.readFileSync(marker, 'utf8')); } catch { throw new Problem('everkit-vault.json is damaged. Nothing was changed.'); }
    if (m.format !== 'everkit-vault' || !isId(m.id)) throw new Problem('everkit-vault.json is damaged. Nothing was changed.');
    if (m.schema !== 1) throw new Problem('This vault was made by a newer version of EverKit. Nothing was changed.');
    this.id = m.id;
    this.load();
  }

  load() {
    this.items.clear(); this.meta.clear(); this.problems = [];
    for (const f of this.walk('')) if (/(^|\/)\.[0-9a-f-]{36}\.tmp$/.test(f)) fs.rmSync(this.full(f), { force: true }); // left by a power cut
    for (const dir of ['Notes', 'Trash']) for (const p of this.walk(dir).sort()) if (/\.md$/i.test(p)) this.read(p, 'note');
    for (const [kind, dir] of [['task', 'Tasks'], ...Object.entries(KINDS)]) for (const p of this.walk('Records/' + dir).sort()) if (/\.json$/i.test(p)) this.read(p, kind);
    this.version++;
  }
  decode(p, kind, buf) {
    const raw = buf.toString('utf8');
    if (kind !== 'note') return parseJson(raw, kind);
    if (!Buffer.from(raw).equals(buf)) throw new Error('not UTF-8');
    const n = parseNote(raw); const st = fs.statSync(this.full(p)).mtime.toISOString();
    const h = sha(p); // a steady ID for files that carry none
    const own = !!n.id;
    const trash = p.startsWith('Trash/');
    return { ...n, kind, id: n.id || `${h.slice(0, 8)}-${h.slice(8, 12)}-4${h.slice(13, 16)}-8${h.slice(17, 20)}-${h.slice(20, 32)}`, stored: own,
      title: n.title || path.posix.basename(p).replace(/\.md$/i, ''), created: n.created || st, updated: n.updated || st, revision: n.revision || 1,
      trashed: trash ? n.trashed || st : undefined, folder: trash ? '' : path.posix.dirname(p).replace(/^Notes\/?/, '') };
  }
  read(p, kind) {
    try {
      const buf = fs.readFileSync(this.full(p)); const it = this.decode(p, kind, buf);
      if (this.items.has(it.id)) {
        if (kind !== 'note') { this.problems.push(`${p}: another file has the same ID. It was left alone.`); return; }
        const h = sha(p + it.id); it.id = `${h.slice(0, 8)}-${h.slice(8, 12)}-4${h.slice(13, 16)}-8${h.slice(17, 20)}-${h.slice(20, 32)}`; it.stored = false;
      }
      this.items.set(it.id, it); this.meta.set(it.id, { path: p, hash: sha(buf) });
    } catch { this.problems.push(`${p}: could not be read, so it was left alone.`); }
  }
  get(id) { return this.items.get(id) || (() => { throw new Problem('That is no longer here.', 404); })(); }

  /** Refuses to write over a change this copy has not seen, whether made in another window or straight in the folder. */
  guard(id, base) {
    const it = this.get(id); const m = this.meta.get(id); let buf = null;
    try { buf = fs.readFileSync(this.full(m.path)); } catch { /* removed by hand */ }
    if (!buf) { this.load(); throw new Problem('The file for this was moved or removed outside EverKit. Nothing was saved.', 409); }
    if (sha(buf) !== m.hash) { this.load(); throw new Problem('This was changed outside EverKit. Nothing was saved.', 409, { item: this.items.get(id) }); }
    if (base !== undefined && base !== it.revision) throw new Problem('This was changed in another window. Nothing was saved.', 409, { item: it });
    return { it, m, buf };
  }
  free(dir, name, ext, except) {
    let used = []; try { used = fs.readdirSync(this.full(dir)); } catch { /* new folder */ }
    const taken = new Set(used.map(f => f.toLowerCase())); if (except && path.posix.dirname(except) === dir) taken.delete(path.posix.basename(except).toLowerCase());
    for (let i = 1; ; i++) { const f = `${name}${i > 1 ? ' ' + i : ''}${ext}`; if (!taken.has(f.toLowerCase())) return `${dir}/${f}`; }
  }
  put(it, old, buf) {
    let p, data;
    if (it.kind === 'note') {
      if (it.trashed) p = old && old.path.startsWith('Trash/') ? old.path : this.free('Trash', safeName(it.title), '.md');
      else {
        const dir = ['Notes', ...(it.folder || '').split('/').filter(Boolean).map(safeName)].join('/');
        it.folder = dir.replace(/^Notes\/?/, '');
        const same = old && path.posix.dirname(old.path) === dir && this.items.get(it.id)?.title === it.title;
        p = same ? old.path : this.free(dir, safeName(it.title), '.md', old?.path);
      }
      it.stored = true; data = writeNote(it);
    } else {
      p = old?.path || `Records/${it.kind === 'task' ? 'Tasks' : KINDS[it.kind]}/${it.id}.json`;
      const { kind, ...rest } = it; const o = { format: kind === 'task' ? 'everkit-task/1' : 'everkit-record/1', ...rest };
      if (kind !== 'task') o.kind = kind;
      for (const k of Object.keys(o)) if (o[k] === undefined || o[k] === '' && k !== 'title' || Array.isArray(o[k]) && !o[k].length) delete o[k];
      data = JSON.stringify(o, null, 4);
    }
    data = Buffer.from(data);
    if (old && buf && it.kind === 'note' && !it.trashed) this.keepVersion(it.id, this.items.get(it.id).revision, buf);
    this.write(p, data);
    if (!fs.readFileSync(this.full(p)).equals(data)) throw new Problem('The saved file did not read back correctly. Check the server\'s disk.', 500);
    if (old && old.path !== p) {
      // On a disk that ignores case, "Van.md" and "van.md" are the same file and must not be removed.
      const ino = f => { try { return fs.statSync(this.full(f)).ino; } catch { return null; } };
      if (ino(old.path) !== ino(p)) fs.rmSync(this.full(old.path), { force: true });
    }
    this.items.set(it.id, it); this.meta.set(it.id, { path: p, hash: sha(data) }); this.version++;
    fs.rmSync(path.join(this.root, 'AppData/checkpoint.json'), { force: true }); // it describes files as they were
    return it;
  }

  // ---- Earlier versions of notes ----
  keepVersion(id, rev, buf) {
    const dir = `AppData/Revisions/${id}`;
    this.write(`${dir}/${rev}.md`, buf);
    const all = this.versionNumbers(id); for (const n of all.slice(KEEP)) fs.rmSync(this.full(`${dir}/${n}.md`), { force: true });
  }
  versionNumbers(id) { return this.walk(`AppData/Revisions/${id}`).map(p => Number(path.posix.basename(p, '.md'))).filter(Number.isInteger).sort((a, b) => b - a); }
  versions(id) {
    if (!isId(id)) bad('Not a note.');
    return this.versionNumbers(id).map(n => { const v = parseNote(fs.readFileSync(this.full(`AppData/Revisions/${id}/${n}.md`), 'utf8')); return { revision: n, title: v.title || 'Untitled', updated: v.updated, body: v.body }; });
  }

  // ---- Changes ----
  /** Checks what the browser sent and lays it over the existing item. Anything EverKit does not know is kept. */
  merge(kind, now, d) {
    const t = title(d.title); if (!t) bad('Give it a title first.');
    const it = { ...now, kind, title: t };
    if (d.links !== undefined) it.links = idList(d.links).filter(x => x !== now.id);
    if (d.attachments !== undefined && kind !== 'task') {
      if (!strings(d.attachments) || d.attachments.some(a => !a.startsWith('Attachments/') || a.includes('..'))) bad('The attachments are not valid.');
      it.attachments = [...new Set(d.attachments)];
    }
    if (kind === 'note') {
      it.body = str(d.body, 'The note', 5_000_000).replace(/\r\n/g, '\n');
      it.tags = [...new Set((strings(d.tags) ? d.tags : []).map(x => x.trim().replace(/^#/, '')).filter(Boolean))];
      it.folder = str(d.folder, 'The folder', 300);
    } else if (kind === 'task') {
      it.details = str(d.details, 'The details');
      const due = d.due || undefined, remind = due && d.remind || undefined, repeat = due && d.repeat || 'none';
      if (due && !isDate(due)) bad('The due date is not valid.');
      if (remind && !/^([01]\d|2[0-3]):[0-5]\d$/.test(remind)) bad('The reminder time is not valid.');
      if (!REPEATS.includes(repeat)) bad('The repeat is not valid.');
      const priority = d.priority || 'normal'; if (!['low', 'normal', 'high'].includes(priority)) bad('The priority is not valid.');
      for (const k of ['allocated', 'completed']) if (d[k] !== undefined) { if (d[k] && !isDate(d[k])) bad(`The ${k} date is not valid.`); it[k] = d[k] || undefined; }
      if (it.completed && !it.done && repeat === 'none') it.done = new Date().toISOString(); // a completed date ticks it off too
      if (d.steps !== undefined) it.steps = (Array.isArray(d.steps) ? d.steps : []).map(s => ({ text: str(s?.text, 'A step', 2000).trim(), done: !!s?.done })).filter(s => s.text);
      it.anchor = repeat === 'none' ? undefined : due === now.due && repeat === (now.repeat || 'none') ? now.anchor || due : due;
      Object.assign(it, { due, remind, priority, repeat: repeat === 'none' ? undefined : repeat });
      if (d.stage !== undefined) { if (!['todo', 'doing', 'waiting'].includes(d.stage)) bad('That column does not exist.'); it.stage = d.stage === 'todo' ? undefined : d.stage; }
    } else {
      it.notes = str(d.notes, 'The notes');
      const f = {}; for (const [k, v] of Object.entries(d.fields || {})) { if (!/^\w{1,40}$/.test(k) || k === '__proto__') bad('A field name is not valid.'); if (str(v, k).trim()) f[k] = v.trim(); }
      for (const [k, v] of Object.entries(f)) {
        if (v === now.fields?.[k]) continue; // something unreadable that was already there is kept
        if (['start', 'deadline', 'bought', 'warranty', 'priced', 'techOn'].includes(k) && !isDate(v)) bad(`"${v}" is not a date.`);
        if (['budget', 'paid', 'value'].includes(k)) { const c = cents(v); if (c === null) bad(`"${v}" is not an amount.`); f[k] = plain(c); }
      }
      it.fields = Object.keys(f).length ? f : undefined;
      it.custom = (Array.isArray(d.custom) ? d.custom : []).map(c => ({ label: str(c?.label, 'A field name', 200).trim(), value: str(c?.value, 'A field') })).filter(c => c.label || c.value);
      it.cards = (Array.isArray(d.cards) ? d.cards : []).map(c => ({ title: str(c?.title, 'A card').trim(), text: str(c?.text, 'A card') })).filter(c => c.title || c.text);
      it.log = (Array.isArray(d.log) ? d.log : []).map(l => {
        if (!l || !isDate(l.date) || !LOGS.includes(l.kind)) bad('A log line is not valid.');
        const o = { ...l, text: str(l.text, 'A log line') };
        if (l.amount != null && l.amount !== '') { const c = cents(l.amount); if (c === null) bad(`"${l.amount}" is not an amount.`); o.amount = plain(c); } else delete o.amount;
        if (l.kind === 'cost' && o.amount === undefined) bad('Type an amount for the cost.');
        return o;
      });
      if (d.parent) {
        const p = this.items.get(d.parent); const want = kind === 'project' ? 'project' : kind === 'device' ? 'device' : 'place';
        if (d.parent !== now.parent && p?.kind !== want) bad('That cannot hold this.');
        const seen = new Set(); for (let at = d.parent; at && !seen.has(at); at = this.items.get(at)?.parent) { if (at === now.id) bad('Something cannot be inside itself.'); seen.add(at); }
        it.parent = d.parent;
      } else it.parent = undefined;
    }
    return it;
  }
  create(d) {
    const kind = d.kind; if (kind !== 'note' && kind !== 'task' && !Object.hasOwn(KINDS, kind)) bad('Unknown kind.');
    const now = new Date().toISOString(); const id = isId(d.id) && !this.items.has(d.id) ? d.id : crypto.randomUUID();
    const base = { id, created: now, updated: now, revision: 1, links: [], attachments: [], ...(kind === 'note' ? { extra: /^kit:[\w-]+@\d+$/.test(d.basedOn || '') ? [`basedOn: ${d.basedOn}`] : [], tags: [] } : {}) };
    return this.put(this.merge(kind, base, d));
  }
  save(id, d) {
    const { it, m, buf } = this.guard(id, d.revision);
    if (it.trashed) bad('This is in Trash. Restore it first.');
    return this.put({ ...this.merge(it.kind, it, d), updated: new Date().toISOString(), revision: it.revision + 1 }, m, buf);
  }
  /** Takes an item from a phone as it is, unlike [save], which checks what someone typed. [base] is the revision the phone last saw, or null if it saw none. */
  accept(d, base) {
    const kind = d?.kind; if (!isId(d?.id) || kind !== 'note' && kind !== 'task' && !Object.hasOwn(KINDS, kind)) bad('That was not understood.');
    const cur = this.items.get(d.id); if ((cur ? cur.revision : null) !== base) throw new Problem('Changed here in the meantime.', 409);
    let it;
    if (kind === 'note') {
      for (const k of ['title', 'body']) if (typeof d[k] !== 'string') bad(`The note's ${k} is not text.`);
      for (const k of ['tags', 'links', 'attachments', 'extra']) if (d[k] !== undefined && !strings(d[k])) bad(`The note's ${k} are not valid.`);
      if ((d.extra || []).some(l => /[\r\n]/.test(l) || l === '---') || !isInstant(d.created) || !isInstant(d.updated)) bad('The note is not valid.');
      if (d.trashed && !isInstant(d.trashed)) bad('The note is not valid.');
      it = { kind, id: d.id, title: d.title, body: d.body, tags: d.tags || [], links: d.links || [], attachments: d.attachments || [], extra: d.extra || [], folder: d.trashed ? '' : str(d.folder, 'The folder', 1000), created: d.created, updated: d.updated,
        trashed: d.trashed || undefined, trashedFrom: d.trashed ? (cur && !cur.trashed ? this.meta.get(cur.id).path : cur?.trashedFrom || `Notes/${d.folder ? d.folder + '/' : ''}x.md`) : undefined };
    } else {
      try { const { format, ...rest } = d; it = parseJson(JSON.stringify({ ...rest, format: kind === 'task' ? 'everkit-task/1' : 'everkit-record/1' }), kind); delete it.format; } catch { bad('That item could not be read.'); }
    }
    if ((it.attachments || []).some(a => a.split('/').includes('..') || a.startsWith('/'))) bad('The attachments are not valid.');
    it.revision = (cur?.revision || 0) + 1;
    if (!cur) return this.put(it);
    const { m, buf } = this.guard(d.id);
    if (cur.kind === kind) return this.put(it, m, buf);
    const now = this.put(it); fs.rmSync(this.full(m.path), { force: true }); return now; // equipment that was an inventory item moves to the other folder
  }
  touch(id, change) {
    const { it, m } = this.guard(id);
    return this.put({ ...it, ...change, updated: new Date().toISOString(), revision: it.revision + 1 }, m);
  }
  tick(id, today) {
    const t = this.get(id); if (t.kind !== 'task') bad('Not a to-do.'); if (!isDate(today)) bad('The date is not valid.');
    if (t.done) return this.touch(id, { done: undefined, completed: undefined });
    const now = new Date().toISOString();
    if (!t.repeat || t.repeat === 'none' || !t.due) return this.touch(id, { done: now, completed: t.completed || today });
    return this.touch(id, { due: nextDate(t.anchor || t.due, t.repeat, t.due > today ? t.due : today), lastDone: now, stage: undefined, steps: t.steps?.map(s => ({ ...s, done: false })) }); // the next time round starts with nothing ticked
  }
  stage(id, to, today) {
    const t = this.get(id);
    if (t.kind === 'project') { if (!['idea', 'active', 'hold', 'done', 'archived'].includes(to)) bad('Unknown status.'); return this.touch(id, { fields: { ...t.fields, status: to } }); }
    if (t.kind !== 'task') bad('That cannot be moved.');
    if (to === 'done') return t.done ? t : this.tick(id, today);
    if (!['todo', 'doing', 'waiting'].includes(to)) bad('Unknown column.');
    return this.touch(id, { done: undefined, completed: t.done ? undefined : t.completed, stage: to === 'todo' ? undefined : to });
  }
  link(a, b, on) {
    if (a.startsWith('kit:')) [a, b] = [b, a];
    if (a === b) bad('Something cannot be linked to itself.');
    const x = this.get(a); const y = b.startsWith('kit:') ? null : this.items.get(b);
    if (on) {
      if (!y && !/^kit:[\w-]+$/.test(b)) throw new Problem('That is no longer here.', 404);
      if (y && y.kind === 'note' && !y.stored) this.touch(b, {}); // so that its ID survives a rename
      return x.links.includes(b) || y?.links.includes(a) ? [x] : [this.touch(a, { links: [...x.links, b] })];
    }
    const out = [];
    if (x.links.includes(b)) out.push(this.touch(a, { links: x.links.filter(l => l !== b) }));
    if (y?.links.includes(a)) out.push(this.touch(b, { links: y.links.filter(l => l !== a) }));
    return out;
  }
  trash(id) {
    const { it, m } = this.guard(id); if (it.trashed) return it;
    return this.touch(id, { trashed: new Date().toISOString(), ...(it.kind === 'note' ? { trashedFrom: m.path } : {}) });
  }
  restore(id) {
    const it = this.get(id); if (!it.trashed) return it;
    const from = it.trashedFrom || '';
    const folder = /^Notes\/(.+)\/[^/]+$/.exec(from)?.[1] || '';
    return this.touch(id, { trashed: undefined, ...(it.kind === 'note' ? { trashedFrom: undefined, folder: folder.split('/').includes('..') ? '' : folder } : {}) });
  }
  purge(id) {
    const { it, m } = this.guard(id); if (!it.trashed) bad('Only things in Trash can be deleted for good.');
    fs.rmSync(this.full(m.path), { force: true }); fs.rmSync(this.full(`AppData/Revisions/${id}`), { recursive: true, force: true });
    this.items.delete(id); this.meta.delete(id); this.version++;
  }
  /** Attached files that nothing uses any more, not even something in Trash or an earlier version. */
  unused() {
    const text = [...this.items.values()].map(i => JSON.stringify(i)).join('\n') + this.walk('AppData/Revisions').map(p => fs.readFileSync(this.full(p), 'utf8')).join('\n');
    return this.walk('Attachments').filter(p => !text.includes(JSON.stringify(p).slice(1, -1)) && !text.includes(encodeURI(p)));
  }
}
