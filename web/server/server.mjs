import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import zlib from 'node:zlib';
import { pipeline } from 'node:stream/promises';
import { promisify } from 'node:util';
import { fileURLToPath } from 'node:url';
import { Vault, Problem, safeName, isDate } from './vault.mjs';
import * as backup from './backup.mjs';
import { makeSync } from './sync.mjs';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const DATA = path.resolve(process.env.DATA_DIR || '/data');
const PORT = Number(process.env.PORT || 8080);
const MAX_UPLOAD = Number(process.env.MAX_UPLOAD_MB || 500) * 1024 * 1024;
const KEEP_AUTO = 7;
fs.mkdirSync(DATA, { recursive: true });

// Started as root in the container: hand the data folder to an ordinary user, then stop being root.
if (process.getuid?.() === 0 && process.env.KEEP_ROOT !== '1') {
  const uid = Number(process.env.PUID || 1000), gid = Number(process.env.PGID || 1000);
  const own = p => { const s = fs.lstatSync(p); if (s.uid !== uid || s.gid !== gid) fs.lchownSync(p, uid, gid); if (s.isDirectory()) for (const f of fs.readdirSync(p)) own(path.join(p, f)); };
  own(DATA); process.setgroups([gid]); process.setgid(gid); process.setuid(uid);
}
process.umask(0o077);

const VAULT = path.join(DATA, 'vault'), PRIVATE = path.join(DATA, 'server'), BACKUPS = path.join(DATA, 'backups');
for (const d of [PRIVATE, BACKUPS]) fs.mkdirSync(d, { recursive: true });
if (!fs.existsSync(VAULT)) { // a restore was cut short between its two renames
  const old = fs.readdirSync(DATA).filter(f => f.startsWith('vault-old-')).sort().pop(); if (old) fs.renameSync(path.join(DATA, old), VAULT);
}
for (const f of fs.readdirSync(DATA)) if (/^vault-(new|old)-/.test(f)) fs.rmSync(path.join(DATA, f), { recursive: true, force: true });
for (const f of fs.readdirSync(BACKUPS)) if (f.endsWith('.part')) fs.rmSync(path.join(BACKUPS, f), { force: true });
let vault = new Vault(VAULT);

/** One change at a time, and none while a backup or restore runs. */
let tail = Promise.resolve();
const lock = fn => { const r = tail.then(fn); tail = r.catch(() => {}); return r; };

// ---- Sign-in ----
const scrypt = promisify(crypto.scrypt);
const AUTH = path.join(PRIVATE, 'auth.json'), SESSIONS = path.join(PRIVATE, 'sessions.json');
const readJson = (f, d) => { try { return JSON.parse(fs.readFileSync(f, 'utf8')); } catch { return d; } };
const writeJson = (f, v) => { fs.writeFileSync(f + '.tmp', JSON.stringify(v), { mode: 0o600 }); fs.renameSync(f + '.tmp', f); };
let auth = readJson(AUTH, null), sessions = readJson(SESSIONS, {});
if (!auth && fs.existsSync(AUTH)) { console.error('server/auth.json is damaged. Delete it to choose a new password.'); process.exit(1); }
const DAYS = 30, tokenHash = t => crypto.createHash('sha256').update(t).digest('hex');
async function setPassword(p) {
  if (typeof p !== 'string' || p.length < 8 || p.length > 200) throw new Problem('Use a password of at least 8 characters.');
  const salt = crypto.randomBytes(16); const key = await scrypt(p, salt, 32, { N: 32768, r: 8, p: 1, maxmem: 64e6 });
  auth = { salt: salt.toString('hex'), key: key.toString('hex') }; sessions = {}; writeJson(AUTH, auth); writeJson(SESSIONS, sessions);
}
async function rightPassword(p) {
  if (typeof p !== 'string' || p.length > 200) return false;
  return crypto.timingSafeEqual(await scrypt(p, Buffer.from(auth.salt, 'hex'), 32, { N: 32768, r: 8, p: 1, maxmem: 64e6 }), Buffer.from(auth.key, 'hex'));
}
if (!auth && process.env.EVERKIT_PASSWORD) await setPassword(process.env.EVERKIT_PASSWORD);
const cookie = req => /(?:^|;\s*)everkit=([\w-]+)/.exec(req.headers.cookie || '')?.[1];
const signedIn = req => { const c = cookie(req); return !!auth && !!c && sessions[tokenHash(c)] > Date.now(); };
function startSession(req, res) {
  const t = crypto.randomBytes(32).toString('base64url'); const now = Date.now();
  for (const k of Object.keys(sessions)) if (sessions[k] < now) delete sessions[k];
  sessions[tokenHash(t)] = now + DAYS * 864e5; writeJson(SESSIONS, sessions);
  res.setHeader('Set-Cookie', `everkit=${t}; HttpOnly; SameSite=Strict; Path=/; Max-Age=${DAYS * 86400}${req.headers['x-forwarded-proto'] === 'https' ? '; Secure' : ''}`);
}
const tries = new Map();
function limit(req) {
  const ip = req.socket.remoteAddress, now = Date.now(); const l = (tries.get(ip) || []).filter(t => now - t < 15 * 60e3);
  if (l.length >= 10) throw new Problem('Too many wrong tries. Wait 15 minutes, then try again.', 429);
  l.push(now); tries.set(ip, l); if (tries.size > 1000) tries.delete(tries.keys().next().value);
}

// ---- Built-in articles ----
const KIT = path.join(HERE, '../kit');
const kit = fs.readFileSync(path.join(KIT, 'index.txt'), 'utf8').split(/\r?\n/).filter(Boolean).map(f => {
  const raw = fs.readFileSync(path.join(KIT, f), 'utf8').replace(/\r\n/g, '\n');
  if (f.endsWith('.json')) { const g = JSON.parse(raw); return { ...g, id: 'kit:' + g.id, kind: 'guide' }; }
  const end = raw.indexOf('\n---', 3); const a = { kind: 'article', formulas: [], sources: [], also: [], see: [], body: raw.slice(end + 4).trim() };
  for (const line of raw.slice(4, end).split('\n')) {
    const i = line.indexOf(':'), k = line.slice(0, i), v = line.slice(i + 1).trim();
    if (k === 'formula') a.formulas.push(JSON.parse(v)); else if (k === 'source') a.sources.push(JSON.parse(v));
    else if (k === 'also') a.also = v.split(',').map(s => s.trim()).filter(Boolean); else if (k === 'see') a.see = v.split(',').map(s => 'kit:' + s.trim());
    else if (k === 'id') a.id = 'kit:' + v; else if (k === 'revision') a.revision = Number(v); else a[k] = v;
  }
  return a;
});

// ---- Helpers ----
const TYPES = { html: 'text/html; charset=utf-8', js: 'text/javascript; charset=utf-8', css: 'text/css; charset=utf-8', svg: 'image/svg+xml', webmanifest: 'application/manifest+json', json: 'application/json',
  png: 'image/png', jpg: 'image/jpeg', jpeg: 'image/jpeg', gif: 'image/gif', webp: 'image/webp', avif: 'image/avif', pdf: 'application/pdf', txt: 'text/plain; charset=utf-8', md: 'text/plain; charset=utf-8', log: 'text/plain; charset=utf-8', csv: 'text/plain; charset=utf-8', mp4: 'video/mp4', webm: 'video/webm', mp3: 'audio/mpeg', m4a: 'audio/mp4', wav: 'audio/wav', ogg: 'audio/ogg' };
const INLINE = new Set(['png', 'jpg', 'jpeg', 'gif', 'webp', 'avif', 'pdf', 'txt', 'md', 'log', 'csv', 'mp4', 'webm', 'mp3', 'm4a', 'wav', 'ogg']); // never html or svg, which can run scripts
const ext = p => path.extname(p).slice(1).toLowerCase();
function send(req, res, status, value) {
  let b = Buffer.from(JSON.stringify(value)); res.setHeader('Content-Type', TYPES.json); res.setHeader('Cache-Control', 'no-store');
  if (b.length > 2000 && /\bgzip\b/.test(req.headers['accept-encoding'] || '')) { b = zlib.gzipSync(b); res.setHeader('Content-Encoding', 'gzip'); }
  res.setHeader('Content-Length', b.length); res.writeHead(status); res.end(b);
}
async function body(req, max = 12e6) {
  const c = []; let n = 0; for await (const b of req) { n += b.length; if (n > max) throw new Problem('That is too large.', 413); c.push(b); }
  try { const o = JSON.parse(Buffer.concat(c)); if (o && typeof o === 'object') return o; } catch { /* below */ } throw new Problem('That was not understood.');
}
async function receive(req, file, max) {
  let n = 0;
  try { await pipeline(req, async function* (src) { for await (const b of src) { n += b.length; if (n > max) throw new Problem(`That file is larger than the ${Math.round(max / 1048576)} MB limit.`, 413); yield b; } }, fs.createWriteStream(file, { flags: 'wx' })); }
  catch (e) { fs.rmSync(file, { force: true }); throw e; }
  const fd = fs.openSync(file, 'r+'); fs.fsyncSync(fd); fs.closeSync(fd);
}
function sendFile(req, res, file, headers) {
  let st; try { st = fs.statSync(file); } catch { throw new Problem('That file is not here.', 404); } if (!st.isFile()) throw new Problem('That file is not here.', 404);
  for (const [k, v] of Object.entries(headers)) res.setHeader(k, v);
  res.setHeader('Accept-Ranges', 'bytes'); let start = 0, end = st.size - 1, status = 200;
  const r = /^bytes=(\d*)-(\d*)$/.exec(req.headers.range || '');
  if (r && (r[1] || r[2])) {
    if (r[1]) { start = Number(r[1]); if (r[2]) end = Math.min(end, Number(r[2])); } else start = Math.max(0, st.size - Number(r[2]));
    if (start > end) { res.setHeader('Content-Range', `bytes */${st.size}`); res.writeHead(416); return res.end(); }
    status = 206; res.setHeader('Content-Range', `bytes ${start}-${end}/${st.size}`);
  }
  res.setHeader('Content-Length', Math.max(0, end - start + 1)); res.writeHead(status);
  if (req.method === 'HEAD' || st.size === 0) return res.end();
  return pipeline(fs.createReadStream(file, { start, end }), res).catch(() => {});
}
const attach = n => `attachment; filename*=UTF-8''${encodeURIComponent(n).replace(/['()*]/g, c => '%' + c.charCodeAt(0).toString(16))}`;

// ---- Backups ----
const listBackups = () => fs.readdirSync(BACKUPS).filter(f => f.endsWith('.zip')).map(f => { const s = fs.statSync(path.join(BACKUPS, f)); return { name: f, size: s.size, at: s.mtime.toISOString() }; }).sort((a, b) => b.at.localeCompare(a.at));
const backupPath = n => { if (!/^[\w.-]+\.zip$/.test(n) || !fs.existsSync(path.join(BACKUPS, n))) throw new Problem('That backup is not here.', 404); return path.join(BACKUPS, n); };
let autoError = null, savedVersion = readJson(path.join(PRIVATE, 'auto.json'), null);
async function auto() {
  try {
    const newest = listBackups().find(b => b.name.startsWith('auto-'));
    if (newest && Date.now() - Date.parse(newest.at) < 23.5 * 3600e3) return;
    await lock(async () => {
      // Nothing changed since the last one: another copy would only push out older, useful ones.
      const sum = crypto.createHash('sha256'); for (const [id, m] of [...vault.meta].sort((a, b) => a[0].localeCompare(b[0]))) sum.update(id + m.hash);
      const now = sum.digest('hex'); if (newest && savedVersion === now) return;
      const need = vault.walk('').reduce((n, f) => n + fs.statSync(vault.full(f)).size, 0), disk = fs.statfsSync(DATA);
      if (disk.bavail * disk.bsize < need + 1e9) throw new Problem('there is not enough free space on the server.'); // a full disk would stop saving too
      await backup.make(vault, BACKUPS, 'auto'); savedVersion = now; writeJson(path.join(PRIVATE, 'auto.json'), now);
    });
    for (const b of listBackups().filter(b => b.name.startsWith('auto-')).slice(KEEP_AUTO)) fs.rmSync(path.join(BACKUPS, b.name));
    autoError = null;
  } catch (e) { autoError = e.message; console.error('Automatic backup failed:', e.message); }
}
async function restore(file) {
  const id = crypto.randomUUID(), fresh = path.join(DATA, 'vault-new-' + id), old = path.join(DATA, 'vault-old-' + id);
  try {
    const info = await backup.check(file, fresh); new Vault(fresh); // must open before anything is replaced
    return await lock(async () => {
      const safety = await backup.make(vault, BACKUPS, 'before-restore'); // the way back
      fs.renameSync(VAULT, old); try { fs.renameSync(fresh, VAULT); vault = new Vault(VAULT); sync.newEpoch(); } catch (e) { fs.rmSync(VAULT, { recursive: true, force: true }); fs.renameSync(old, VAULT); vault = new Vault(VAULT); throw e; }
      fs.rmSync(old, { recursive: true, force: true }); return { ...info, safety };
    });
  } finally { fs.rmSync(fresh, { recursive: true, force: true }); }
}

// ---- Phones ----
const sync = makeSync({ DATA, PRIVATE, vault: () => vault, lock, body, limit, clear: req => tries.delete(req.socket.remoteAddress), sendFile, attach, readJson, writeJson });

// ---- Requests ----
const state = () => ({ version: vault.version, vault: vault.id, items: [...vault.items.values()], problems: vault.problems, autoError });
async function api(req, res, url) {
  const p = url.pathname.slice(5).split('/').map(decodeURIComponent), m = req.method, ok = v => send(req, res, 200, v);
  if (m !== 'GET' && m !== 'HEAD' && req.headers['x-everkit'] !== '1') throw new Problem('Refused.', 403); // another site cannot send this header
  if (p[0] === 'health') return ok({ ok: true });
  if (p[0] === 'session' && m === 'GET') return ok({ setup: !auth, signedIn: signedIn(req) });
  if (p[0] === 'setup' && m === 'POST') { const b = await body(req); if (auth) throw new Problem('A password is already set.', 403); await setPassword(b.password); startSession(req, res); return ok({}); }
  if (p[0] === 'login' && m === 'POST') { const b = await body(req); if (!auth) throw new Problem('Choose a password first.'); limit(req); if (!await rightPassword(b.password)) throw new Problem('That password is not right.', 403); tries.delete(req.socket.remoteAddress); startSession(req, res); return ok({}); }
  if (p[0] === 'sync') return sync.phone(req, res, url, p.slice(1), m, ok); // has keys of its own
  if (!signedIn(req)) throw new Problem('Sign in first.', 401);
  if (p[0] === 'phones' || p[0] === 'phone-backups') return sync.admin(req, res, p, m, ok);
  if (p[0] === 'logout' && m === 'POST') { delete sessions[tokenHash(cookie(req))]; writeJson(SESSIONS, sessions); return ok({}); }
  if (p[0] === 'password' && m === 'POST') { const b = await body(req); limit(req); if (!await rightPassword(b.old)) throw new Problem('The current password is not right.', 403); await setPassword(b.password); tries.delete(req.socket.remoteAddress); startSession(req, res); return ok({}); }
  if (p[0] === 'version') return ok({ version: vault.version });
  if (p[0] === 'state') return ok(state());
  if (p[0] === 'kit') return ok(kit);
  if (p[0] === 'rescan' && m === 'POST') return ok(await lock(() => { vault.load(); return state(); }));

  const change = async fn => { const r = await lock(fn); const items = Array.isArray(r) ? r : r ? [r] : []; return ok({ version: vault.version, items }); };
  if (p[0] === 'items') {
    if (m === 'POST' && p.length === 1) { const b = await body(req); return change(() => vault.create(b)); }
    const id = p[1];
    if (m === 'PUT' && p.length === 2) { const b = await body(req); return change(() => vault.save(id, b)); }
    if (m === 'DELETE' && p.length === 2) return change(() => vault.trash(id));
    if (m === 'DELETE' && p[2] === 'forever') return change(() => { vault.purge(id); });
    if (m === 'GET' && p[2] === 'versions') return ok(vault.versions(id));
    if (m === 'POST') { const b = await body(req); const f = { restore: () => vault.restore(id), tick: () => vault.tick(id, b.today), stage: () => { if (!isDate(b.today)) throw new Problem('The date is not valid.'); return vault.stage(id, b.to, b.today); } }[p[2]]; if (f) return change(f); }
  }
  if (p[0] === 'links' && m === 'POST') { const b = await body(req); if (typeof b.a !== 'string' || typeof b.b !== 'string') throw new Problem('That was not understood.'); return change(() => vault.link(b.a, b.b, !!b.on)); }
  if (p[0] === 'trash' && m === 'DELETE') return change(() => { for (const i of [...vault.items.values()]) if (i.trashed) vault.purge(i.id); });

  if (p[0] === 'files') {
    if (m === 'POST') {
      const name = safeName(url.searchParams.get('name') || 'File'); const tmp = path.join(PRIVATE, `upload-${crypto.randomUUID()}`);
      await receive(req, tmp, MAX_UPLOAD);
      try { return ok({ path: await lock(() => { const e = path.extname(name); fs.mkdirSync(vault.full('Attachments'), { recursive: true }); const rel = vault.free('Attachments', name.slice(0, name.length - e.length) || 'File', e); fs.renameSync(tmp, vault.full(rel)); return rel; }) }); }
      finally { fs.rmSync(tmp, { force: true }); }
    }
    const rel = p.slice(1).join('/'); if (!rel.startsWith('Attachments/') || rel.split('/').includes('..')) throw new Problem('That file is not here.', 404);
    const e = ext(rel), show = INLINE.has(e) && !url.searchParams.has('download');
    return sendFile(req, res, vault.full(rel), { 'Content-Type': show ? TYPES[e] : 'application/octet-stream', 'Content-Disposition': show ? 'inline' : attach(path.basename(rel)), 'Cache-Control': 'private, max-age=3600', ...(e === 'pdf' ? { 'Content-Security-Policy': "default-src 'none'; object-src 'self'; style-src 'unsafe-inline'" } : { 'Content-Security-Policy': "default-src 'none'; img-src 'self'; media-src 'self'; style-src 'unsafe-inline'; sandbox" }) });
  }
  if (p[0] === 'unused') {
    const list = await lock(() => vault.unused());
    if (m === 'GET') return ok(list.map(f => ({ path: f, size: fs.statSync(vault.full(f)).size })));
    if (m === 'DELETE') { const b = await body(req); await lock(() => { const now = new Set(vault.unused()); for (const f of b.paths || []) if (now.has(f)) fs.rmSync(vault.full(f), { force: true }); }); return ok({}); }
  }
  if (p[0] === 'backups') {
    if (m === 'GET' && !p[1]) return ok({ list: listBackups(), autoError });
    if (m === 'GET' || m === 'HEAD') return sendFile(req, res, backupPath(p[1]), { 'Content-Type': 'application/zip', 'Content-Disposition': attach(p[1]), 'Cache-Control': 'no-store' });
    if (m === 'DELETE') { fs.rmSync(backupPath(p[1])); return ok({}); }
    if (m === 'POST' && !p[1]) return ok({ name: await lock(() => backup.make(vault, BACKUPS, 'everkit')) });
    if (m === 'POST' && p[1] === 'upload') { const tmp = path.join(PRIVATE, `restore-${crypto.randomUUID()}`); try { await receive(req, tmp, 50 * 1024 ** 3); return ok(await restore(tmp)); } finally { fs.rmSync(tmp, { force: true }); } }
    if (m === 'POST' && p[2] === 'restore') return ok(await restore(backupPath(p[1])));
  }
  throw new Problem('Not found.', 404);
}

const PUBLIC = path.join(HERE, '../public');
const server = http.createServer(async (req, res) => {
  res.setHeader('X-Content-Type-Options', 'nosniff'); res.setHeader('Referrer-Policy', 'no-referrer'); res.setHeader('X-Frame-Options', 'SAMEORIGIN');
  try {
    const url = new URL(req.url, 'http://x');
    if (url.pathname.startsWith('/api/')) return await api(req, res, url);
    if (req.method !== 'GET' && req.method !== 'HEAD') throw new Problem('Not found.', 404);
    const f = path.resolve(PUBLIC, '.' + (url.pathname === '/' ? '/index.html' : decodeURIComponent(url.pathname))); if (!f.startsWith(PUBLIC + path.sep)) throw new Problem('Not found.', 404);
    res.setHeader('Content-Security-Policy', "default-src 'self'; img-src 'self' data: blob:; media-src 'self'; style-src 'self' 'unsafe-inline'; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'self'");
    await sendFile(req, res, f, { 'Content-Type': TYPES[ext(f)] || 'application/octet-stream', 'Cache-Control': 'no-cache' });
  } catch (e) {
    const known = e instanceof Problem, uri = e instanceof URIError; if (req.aborted || req.destroyed && e.code === 'ECONNRESET') return res.destroy(); if (!known && !uri) console.error(e);
    if (res.headersSent) return res.destroy();
    const full = e.code === 'ENOSPC';
    send(req, res, known ? e.status : uri ? 400 : 500, { error: known ? e.message : full ? 'The server\'s disk is full. Nothing was saved.' : 'Something went wrong on the server. Nothing was saved.', ...(known ? e.extra : {}) });
  }
});
server.requestTimeout = 0; // large uploads over slow Wi-Fi
for (const f of fs.readdirSync(PRIVATE)) if (/^(upload|restore)-/.test(f)) fs.rmSync(path.join(PRIVATE, f), { force: true });
server.listen(PORT, () => console.log(`EverKit is running on port ${PORT}. ${vault.items.size} items, ${vault.problems.length} files left alone.`));
setTimeout(auto, 60e3); setInterval(auto, 3600e3);
const stop = () => { server.close(); lock(() => process.exit(0)); };
process.on('SIGTERM', stop); process.on('SIGINT', stop);
