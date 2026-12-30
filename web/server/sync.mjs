// What the phone app talks to. The phone starts everything and decides what goes where; this side
// only hands out what a project is made of, takes files and items in, and refuses to write over
// anything the phone has not seen.
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { pipeline } from 'node:stream/promises';
import { Problem, safeName, isId } from './vault.mjs';
import { stamp } from './backup.mjs';

const sha = b => crypto.createHash('sha256').update(b).digest('hex');
const HASH = /^[0-9a-f]{64}$/;
const CODE = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789'; // none that look alike
const code = () => Array.from({ length: 8 }, () => CODE[crypto.randomInt(CODE.length)]).join('');
const hashFile = async f => { const h = crypto.createHash('sha256'); for await (const c of fs.createReadStream(f)) h.update(c); return h.digest('hex'); };

/** Everything that belongs to a project: its parts, what is linked to any of them, and the places those things are in. */
export function bundle(vault, id) {
  const all = [...vault.items.values()].filter(i => !i.trashed), by = new Map(all.map(i => [i.id, i])), out = new Map();
  const add = i => { if (i && !out.has(i.id)) { out.set(i.id, i); return true; } return false; };
  const grow = p => { if (add(p)) for (const c of all) if (c.kind === 'project' && c.parent === p.id) grow(c); };
  if (by.get(id)?.kind !== 'project') return out;
  grow(by.get(id)); const parts = [...out.keys()];
  for (const p of parts) {
    for (const l of by.get(p).links || []) if (by.get(l)?.kind !== 'project') add(by.get(l));
    for (const i of all) if (i.kind !== 'project' && i.links?.includes(p)) add(i);
  }
  for (const i of [...out.values()]) if (i.kind !== 'project') for (let at = by.get(i.parent); add(at); at = by.get(at.parent)) { /* up to the top */ }
  return out;
}
/** Files an item uses: the ones attached, and any named in the text of a note. */
export function filesOf(i) {
  const l = new Set((i.attachments || []).filter(a => a.startsWith('Attachments/')));
  for (const m of (i.body || '').matchAll(/Attachments\/[^\s)"'<>\]]+/g)) { let p = m[0]; try { p = decodeURI(p); } catch { /* as typed */ } l.add(p); }
  return [...l];
}

export function makeSync({ DATA, PRIVATE, vault, lock, body, limit, clear, sendFile, attach, readJson, writeJson }) {
  const DEVICES = path.join(PRIVATE, 'devices.json'), EPOCH = path.join(PRIVATE, 'epoch.json'), PARTS = path.join(PRIVATE, 'sync-parts'), KEPT = path.join(DATA, 'phone-backups');
  for (const d of [PARTS, KEPT]) fs.mkdirSync(d, { recursive: true });
  for (const f of fs.readdirSync(PARTS)) if (Date.now() - fs.statSync(path.join(PARTS, f)).mtimeMs > 14 * 864e5) fs.rmSync(path.join(PARTS, f)); // given up on
  for (const d of fs.readdirSync(KEPT)) for (const f of fs.readdirSync(path.join(KEPT, d))) if (f.endsWith('.part')) fs.rmSync(path.join(KEPT, d, f));
  if (fs.existsSync(DEVICES) && !Array.isArray(readJson(DEVICES, null))) { console.error('server/devices.json is damaged. Delete it, then connect the phones again.'); process.exit(1); }
  let devices = readJson(DEVICES, []), epoch = readJson(EPOCH, null), waiting = null;
  /** Changes when a backup is restored here, so that phones stop trusting what they remember of the last sync. */
  const newEpoch = () => { epoch = crypto.randomUUID(); writeJson(EPOCH, epoch); };
  if (!epoch) newEpoch();

  const sums = new Map();
  async function sumOf(rel, fresh) {
    let st; try { st = fs.statSync(vault().full(rel)); } catch { return null; } if (!st.isFile()) return null;
    const old = sums.get(rel); if (!fresh && old && old.size === st.size && old.at === st.mtimeMs) return { size: st.size, sha256: old.sha256 };
    const sha256 = await hashFile(vault().full(rel)); sums.set(rel, { size: st.size, at: st.mtimeMs, sha256 }); return { size: st.size, sha256 };
  }
  const room = need => { const s = fs.statfsSync(DATA); if (s.bavail * s.bsize < need + 200e6) throw new Problem('The server does not have enough free space for that. Nothing was changed.', 507); };
  const active = new Map();
  /** One writer for each file. A connection that died without saying so is cut off when the phone tries again. */
  async function alone(key, req, fn) {
    const old = active.get(key); if (old) { old.req.destroy(); await old.done.catch(() => {}); }
    req.setTimeout(120e3, () => req.destroy()); const me = { req, done: null }; me.done = fn(); active.set(key, me);
    try { return await me.done; } finally { if (active.get(key) === me) active.delete(key); }
  }
  const hello = () => ({ app: 'everkit-web', sync: 1, vault: vault().id, epoch });
  function who(req) {
    const k = /^Bearer ([\w-]{40,60})$/.exec(req.headers.authorization || '')?.[1]; const d = k && devices.find(x => x.hash === sha(k));
    if (!d) throw new Problem('This phone is not connected to the server any more. Connect it again with a new code.', 401);
    if (Date.now() - Date.parse(d.seen) > 60e3) { d.seen = new Date().toISOString(); writeJson(DEVICES, devices); }
    return d;
  }

  // ---- What the phone asks for ----
  async function phone(req, res, url, p, m, ok) {
    if (p[0] === 'pair' && m === 'POST') {
      const b = await body(req); limit(req); const typed = String(b.code || '').toUpperCase().replace(/[^A-Z0-9]/g, '');
      if (!waiting || waiting.until < Date.now() || !crypto.timingSafeEqual(Buffer.from(sha(typed)), Buffer.from(sha(waiting.code)))) throw new Problem('That code is not right, or it has run out. Make a new one in EverKit on the computer, under Backup and settings.', 403);
      waiting = null; clear(req); const key = crypto.randomBytes(32).toString('base64url'), now = new Date().toISOString();
      devices.push({ id: crypto.randomUUID(), name: String(b.name || 'Phone').replace(/\s+/g, ' ').trim().slice(0, 60) || 'Phone', hash: sha(key), created: now, seen: now }); writeJson(DEVICES, devices);
      return ok({ ...hello(), key });
    }
    const me = who(req);
    if (p[0] === 'hello') return ok({ ...hello(), name: me.name });
    if (p[0] === 'projects' && m === 'GET') {
      const v = vault(), size = f => { try { return fs.statSync(v.full(f)).size; } catch { return 0; } };
      return ok({ ...hello(), projects: [...v.items.values()].filter(i => i.kind === 'project' && !i.trashed).map(i => { const all = [...bundle(v, i.id).values()]; return { id: i.id, title: i.title, status: i.fields?.status || '', parent: i.parent || '', updated: i.updated, items: all.length, bytes: [...new Set(all.flatMap(filesOf))].reduce((n, f) => n + size(f), 0) }; }) });
    }
    if (p[0] === 'bundle' && m === 'POST') {
      const b = await body(req); if (!isId(b.project) || !Array.isArray(b.ids || [])) throw new Problem('That was not understood.');
      const { items, found } = await lock(() => {
        // Before a phone removes its copy, what is on the disk counts and not what is remembered here.
        const v = vault(); if (b.fresh) { let same = true; for (const [, x] of v.meta) { try { if (sha(fs.readFileSync(v.full(x.path))) !== x.hash) same = false; } catch { same = false; } } if (!same) v.load(); }
        const all = bundle(v, b.project); const inside = new Set(all.keys()); for (const id of b.ids || []) if (v.items.has(id)) all.set(id, v.items.get(id));
        return { items: [...all.values()], found: inside };
      });
      const files = {}; for (const f of new Set(items.flatMap(filesOf))) files[f] = await sumOf(f, !!b.fresh);
      return ok({ ...hello(), items, inside: [...found], files });
    }
    if (p[0] === 'items' && m === 'POST') {
      const b = await body(req, 60e6); if (!Array.isArray(b.items)) throw new Problem('That was not understood.');
      return ok({ ...hello(), results: await lock(() => b.items.map(({ item, base }) => {
        const v = vault(), id = item?.id;
        try { return { id, item: v.accept(item, base ?? null) }; } catch (e) { if (!(e instanceof Problem)) throw e; return e.status === 409 ? { id, changed: true } : { id, error: e.message }; }
      })) });
    }
    if (p[0] === 'file' && (m === 'GET' || m === 'HEAD')) {
      const rel = url.searchParams.get('path') || ''; if (!rel.startsWith('Attachments/') || rel.split('/').includes('..')) throw new Problem('That file is not here.', 404);
      return sendFile(req, res, vault().full(rel), { 'Content-Type': 'application/octet-stream', 'Cache-Control': 'no-store' });
    }
    if (p[0] === 'upload' && HASH.test(p[1] || '')) {
      const h = p[1], part = path.join(PARTS, h), size = () => { try { return fs.statSync(part).size; } catch { return 0; } };
      if (m === 'GET') return ok({ size: size() });
      if (m === 'PUT') {
        const total = Number(url.searchParams.get('size')), at = Number(url.searchParams.get('offset')); if (!Number.isSafeInteger(total) || !Number.isSafeInteger(at) || total < 0) throw new Problem('That was not understood.');
        return ok(await alone(h, req, async () => {
          if (at !== size()) return { size: size() }; room(total - at); let n = at;
          await pipeline(req, async function* (src) { for await (const c of src) { n += c.length; if (n > total) throw new Problem('More arrived than was announced.'); yield c; } }, fs.createWriteStream(part, { flags: 'a' }));
          return { size: size() };
        }));
      }
      if (m === 'POST') { // all of it is here: check it, and give it a name in the vault
        const b = await body(req); const name = safeName(String(b.name || 'File').split(/[\\/]/).pop()), e = path.extname(name).slice(0, 13), stem = name.slice(0, name.length - path.extname(name).length) || 'File';
        const same = async () => { const v = vault(); for (const f of v.walk('Attachments')) { const s = path.posix.basename(f); if (s === name || s.startsWith(stem)) { const x = await sumOf(f); if (x?.sha256 === h) return f; } } return null; };
        if (!fs.existsSync(part) && b.size === 0) fs.writeFileSync(part, '');
        const there = await same(); if (there) { fs.rmSync(part, { force: true }); return ok({ path: there }); }
        if (size() !== b.size) return ok({ size: size() });
        if (await hashFile(part) !== h) { fs.rmSync(part, { force: true }); throw new Problem('That file did not arrive as it was sent, so it was not kept. Sync again.', 422); }
        const fd = fs.openSync(part, 'r+'); fs.fsyncSync(fd); fs.closeSync(fd);
        return ok({ path: await lock(() => { const v = vault(); fs.mkdirSync(v.full('Attachments'), { recursive: true }); const rel = v.free('Attachments', stem, e); fs.renameSync(part, v.full(rel)); return rel; }) });
      }
    }
    if (p[0] === 'have' && m === 'POST') { // which of these files are already here, whatever they are called
      const b = await body(req); const want = new Map((b.files || []).map(f => [f.sha256, f.size])), sizes = new Set(want.values()), out = {};
      for (const f of vault().walk('Attachments')) { let st; try { st = fs.statSync(vault().full(f)); } catch { continue; } if (!sizes.has(st.size)) continue; const x = await sumOf(f); if (x && want.has(x.sha256)) out[x.sha256] ??= f; }
      return ok({ files: out });
    }
    if (p[0] === 'backup' && m === 'PUT') {
      const total = Number(url.searchParams.get('about') || 0); room(total); const dir = path.join(KEPT, me.id); fs.mkdirSync(dir, { recursive: true }); fs.writeFileSync(path.join(dir, 'name.txt'), me.name);
      const name = `EverKit-phone-${stamp()}.everkit`, tmp = path.join(dir, name + '.part');
      return ok(await alone('backup ' + me.id, req, async () => {
        try {
          await pipeline(req, fs.createWriteStream(tmp, { flags: 'wx' }));
          const fd = fs.openSync(tmp, 'r+'), top = Buffer.alloc(8); fs.readSync(fd, top, 0, 8, 0); fs.fsyncSync(fd); fs.closeSync(fd);
          if (top.toString() !== 'EVKSEAL1') throw new Problem('Only a backup with a passphrase is kept here.');
          const sha256 = await hashFile(tmp);
          const size = fs.statSync(tmp).size; fs.renameSync(tmp, path.join(dir, name)); return { name, size, sha256 };
        } catch (e) { fs.rmSync(tmp, { force: true }); throw e; }
      }));
    }
    if (p[0] === 'backup' && m === 'DELETE') { const f = path.join(KEPT, me.id, path.basename(p[1] || '')); if (!/^[\w-]+\.everkit$/.test(p[1] || '')) throw new Problem('That was not understood.'); fs.rmSync(f, { force: true }); return ok({}); }
    if (p[0] === 'leave' && m === 'POST') { devices = devices.filter(d => d !== me); writeJson(DEVICES, devices); return ok({}); }
    throw new Problem('Not found.', 404);
  }

  // ---- What the settings page asks for, once signed in ----
  const kept = () => fs.readdirSync(KEPT).flatMap(d => { const dir = path.join(KEPT, d); let name = 'Phone'; try { name = fs.readFileSync(path.join(dir, 'name.txt'), 'utf8'); } catch { /* unnamed */ } return fs.readdirSync(dir).filter(f => f.endsWith('.everkit')).map(f => { const s = fs.statSync(path.join(dir, f)); return { id: `${d}/${f}`, phone: name, name: f, size: s.size, at: s.mtime.toISOString() }; }); }).sort((a, b) => b.at.localeCompare(a.at));
  async function admin(req, res, p, m, ok) {
    if (p[0] === 'phones') {
      if (m === 'GET') return ok({ phones: devices.map(({ hash, ...d }) => d), backups: kept(), waiting: !!waiting && waiting.until > Date.now() });
      if (m === 'POST') { waiting = { code: code(), until: Date.now() + 15 * 60e3 }; return ok({ code: waiting.code.slice(0, 4) + '-' + waiting.code.slice(4) }); }
      if (m === 'DELETE') { devices = devices.filter(d => d.id !== p[1]); writeJson(DEVICES, devices); return ok({}); }
    }
    if (p[0] === 'phone-backups') {
      const one = kept().find(k => k.id === p.slice(1).join('/')); if (!one) throw new Problem('That backup is not here.', 404); const f = path.join(KEPT, one.id);
      if (m === 'DELETE') { fs.rmSync(f); return ok({}); }
      return sendFile(req, res, f, { 'Content-Type': 'application/octet-stream', 'Content-Disposition': attach(one.name), 'Cache-Control': 'no-store' });
    }
    throw new Problem('Not found.', 404);
  }
  return { phone, admin, newEpoch };
}
