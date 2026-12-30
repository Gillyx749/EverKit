// The phone's side of the conversation, played by hand against the real server.
import test from 'node:test'; import assert from 'node:assert/strict'; import fs from 'node:fs'; import os from 'node:os'; import path from 'node:path'; import net from 'node:net'; import crypto from 'node:crypto'; import { spawn } from 'node:child_process'; import { fileURLToPath } from 'node:url';
const HERE = path.dirname(fileURLToPath(import.meta.url)), DATA = fs.mkdtempSync(path.join(os.tmpdir(), 'everkit-sync-')), PORT = 20500 + process.pid % 2000, V = path.join(DATA, 'vault');
let proc, jar = '', key = '';
const start = () => new Promise(ok => { proc = spawn(process.execPath, [path.join(HERE, '../server/server.mjs')], { env: { ...process.env, DATA_DIR: DATA, PORT, KEEP_ROOT: '1' }, stdio: ['ignore', 'pipe', 'inherit'] }); proc.stdout.on('data', d => /running/.test(d) && ok()); });
const stop = () => new Promise(ok => { proc.on('exit', ok); proc.kill('SIGKILL'); });
async function call(m, p, b, { status = 200, raw, web, k = key } = {}) {
  const r = await fetch(`http://127.0.0.1:${PORT}/api/${p}`, { method: m, headers: { 'x-everkit': '1', ...(web ? { cookie: jar } : { authorization: 'Bearer ' + k }) }, body: Buffer.isBuffer(b) ? b : b && JSON.stringify(b) });
  const c = r.headers.get('set-cookie'); if (c) jar = c.split(';')[0]; if (raw) return r; const j = await r.json(); assert.equal(r.status, status, `${m} ${p}: ${JSON.stringify(j).slice(0, 300)}`); return j;
}
const web = (m, p, b, o) => call(m, p, b, { web: true, ...o }), add = async d => (await web('POST', 'items', d)).items[0], sha = b => crypto.createHash('sha256').update(b).digest('hex');
const id = n => `00000000-0000-4000-8000-${String(n).padStart(12, '0')}`, at = '2026-12-30T01:00:00Z';
test.before(start); test.after(async () => { await stop(); fs.rmSync(DATA, { recursive: true }); });

test('a phone needs a code, once, and its key opens nothing else', async () => {
  await web('POST', 'setup', { password: 'a good password' }); await call('POST', 'sync/pair', { code: '' }, { status: 403 });
  const { code } = await web('POST', 'phones', {}); assert.match(code, /^[A-Z2-9]{4}-[A-Z2-9]{4}$/); await call('POST', 'sync/pair', { code: 'AAAA-AAAA' }, { status: 403 });
  const r = await call('POST', 'sync/pair', { code: code.toLowerCase().replace('-', ' '), name: 'S10' }); key = r.key; assert.ok(r.epoch && r.vault); await call('POST', 'sync/pair', { code }, { status: 403 });
  assert.equal((await call('GET', 'sync/hello')).name, 'S10'); await call('GET', 'state', null, { status: 401 }); await call('GET', 'phones', null, { status: 401 }); await call('GET', 'sync/hello', null, { status: 401, k: 'x'.repeat(43) }); await web('GET', 'sync/hello', null, { status: 401 });
  assert.ok(!fs.readFileSync(path.join(DATA, 'server/devices.json'), 'utf8').includes(key)); assert.ok(!JSON.stringify(await web('GET', 'phones')).includes('hash'));
});
test('a project is handed out with what belongs to it, and nothing else', async () => {
  const shed = await add({ kind: 'place', title: 'Shed' }), shelf = await add({ kind: 'place', title: 'Shelf', parent: shed.id }), drill = await add({ kind: 'equipment', title: 'Drill', parent: shelf.id });
  const p = await add({ kind: 'project', title: 'Van', links: [drill.id] }), part = await add({ kind: 'project', title: 'Van wiring', parent: p.id }), todo = await add({ kind: 'task', title: 'Crimp', links: [part.id] }), other = await add({ kind: 'project', title: 'Boat', links: [drill.id] }); await add({ kind: 'note', title: 'Boat note', body: '', links: [other.id, drill.id] });
  const b = await call('POST', 'sync/bundle', { project: p.id, ids: [other.id, id(1)] }); assert.deepEqual(new Set(b.inside), new Set([p, part, todo, drill, shelf, shed].map(i => i.id))); assert.equal(b.items.length, 7);
  assert.equal((await call('GET', 'sync/projects')).projects.find(x => x.id === p.id).items, 6);
});
test('items are taken as they are, and never over an unseen change', async () => {
  const note = { kind: 'note', id: id(10), title: 'Fit check', body: 'It fits', folder: 'Van/Doors', tags: ['fit'], links: [], extra: ['mine: kept'], created: at, updated: at }, rec = { kind: 'project', id: id(11), title: 'From the phone', fields: { status: 'active', budget: 'about 500' }, log: [{ date: '2026-12-30', kind: 'cost', text: 'Bolts', amount: '4.50' }], created: at, updated: at, future: { a: 1 } };
  let r = (await call('POST', 'sync/items', { items: [{ item: note, base: null }, { item: rec, base: null }, { item: { ...rec, id: 'x' }, base: null }, { item: { ...rec, id: id(12), log: 'no' }, base: null }] })).results; assert.ok(r[0].item && r[1].item && r[2].error && r[3].error);
  assert.match(fs.readFileSync(path.join(V, 'Notes/Van/Doors/Fit check.md'), 'utf8'), /mine: kept/); assert.deepEqual(JSON.parse(fs.readFileSync(path.join(V, `Records/Projects/${id(11)}.json`))).future, { a: 1 }); assert.equal(r[1].item.fields.budget, 'about 500');
  const now = (await web('PUT', 'items/' + note.id, { ...r[0].item, body: 'Changed on the computer' })).items[0]; r = (await call('POST', 'sync/items', { items: [{ item: { ...note, body: 'x' }, base: 1 }, { item: note, base: null }] })).results; assert.ok(r[0].changed && r[1].changed); assert.match(fs.readFileSync(path.join(V, 'Notes/Van/Doors/Fit check.md'), 'utf8'), /Changed on the computer$/);
  r = (await call('POST', 'sync/items', { items: [{ item: { ...note, body: 'Both' }, base: now.revision }] })).results; assert.equal(r[0].item.revision, now.revision + 1); assert.equal((await web('GET', `items/${note.id}/versions`))[0].body, 'Changed on the computer');
  const e = { kind: 'item', id: id(13), title: 'Saw', created: at, updated: at }; await call('POST', 'sync/items', { items: [{ item: e, base: null }] }); await call('POST', 'sync/items', { items: [{ item: { ...e, kind: 'equipment' }, base: 1 }] }); assert.ok(fs.existsSync(path.join(V, `Records/Equipment/${e.id}.json`)) && !fs.existsSync(path.join(V, `Records/Inventory/${e.id}.json`)));
  for (const x of [{ ...note, id: id(14), folder: '../../..' }, { ...note, id: id(15), folder: '/etc' }]) await call('POST', 'sync/items', { items: [{ item: x, base: null }] }); assert.deepEqual(fs.readdirSync(DATA).sort(), ['backups', 'phone-backups', 'server', 'vault']);
});
test('a file carries on after the line drops, and is never kept twice', async () => {
  const f = crypto.randomBytes(3_000_000), h = sha(f), u = `sync/upload/${h}`;
  await new Promise(done => { const s = net.connect(PORT, '127.0.0.1', () => { s.write(`PUT /api/${u}?size=${f.length}&offset=0 HTTP/1.1\r\nHost: x\r\nX-EverKit: 1\r\nAuthorization: Bearer ${key}\r\nContent-Length: ${f.length}\r\n\r\n`); s.write(f.subarray(0, 1_000_000), () => setTimeout(() => { s.destroy(); setTimeout(done, 200); }, 300)); }); });
  const got = (await call('GET', u)).size; assert.ok(got > 0 && got < f.length); assert.equal((await call('POST', u, { name: 'door.jpg', size: f.length })).path, undefined);
  assert.equal((await call('PUT', `${u}?size=${f.length}&offset=0`, f)).size, got); assert.equal((await call('PUT', `${u}?size=${f.length}&offset=${got}`, f.subarray(got))).size, f.length);
  const a = (await call('POST', u, { name: '../../door.jpg', size: f.length })).path; assert.equal(a, 'Attachments/door.jpg'); assert.equal((await call('POST', u, { name: 'door.jpg', size: f.length })).path, a); assert.deepEqual((await call('POST', 'sync/have', { files: [{ sha256: h, size: f.length }] })).files, { [h]: a });
  const other = Buffer.from('other'); await call('PUT', `sync/upload/${sha(other)}?size=5&offset=0`, other); assert.equal((await call('POST', 'sync/upload/' + sha(other), { name: 'door.jpg', size: 5 })).path, 'Attachments/door 2.jpg');
  const bad = sha(Buffer.from('zzz')); await call('PUT', `sync/upload/${bad}?size=5&offset=0`, other); await call('POST', 'sync/upload/' + bad, { name: 'x', size: 5 }, { status: 422 }); assert.deepEqual(fs.readdirSync(path.join(DATA, 'server/sync-parts')), []);
  const back = Buffer.from(await (await call('GET', 'sync/file?path=' + encodeURIComponent(a), null, { raw: true })).arrayBuffer()); assert.equal(sha(back), h); for (const p of ['Attachments/../everkit-vault.json', '../server/auth.json']) assert.ok((await call('GET', 'sync/file?path=' + encodeURIComponent(p), null, { raw: true })).status >= 400);
  const p = { kind: 'project', id: id(20), title: 'Pics', attachments: [a], created: at, updated: at }; await call('POST', 'sync/items', { items: [{ item: p, base: null }] }); assert.equal((await call('POST', 'sync/bundle', { project: p.id, fresh: true })).files[a].sha256, h);
  fs.writeFileSync(path.join(V, a), Buffer.concat([f.subarray(0, -1), Buffer.from([f.at(-1) ^ 1])])); assert.notEqual((await call('POST', 'sync/bundle', { project: p.id, fresh: true })).files[a].sha256, h); fs.rmSync(path.join(V, a)); assert.equal((await call('POST', 'sync/bundle', { project: p.id, fresh: true })).files[a], null);
});
test('a restore here changes the epoch; a cancelled phone is out', async () => {
  const e = (await call('GET', 'sync/hello')).epoch; const { name } = await web('POST', 'backups', {}); await web('POST', `backups/${name}/restore`, {}); assert.notEqual((await call('GET', 'sync/hello')).epoch, e);
  await call('PUT', 'sync/backup?about=10', Buffer.from('PK plain zip'), { status: 400 }); const b = Buffer.concat([Buffer.from('EVKSEAL1'), crypto.randomBytes(500)]); assert.equal((await call('PUT', 'sync/backup?about=600', b)).sha256, sha(b));
  let l = await web('GET', 'phones'); assert.equal(l.backups.length, 1); assert.equal(l.backups[0].phone, 'S10'); assert.equal(sha(Buffer.from(await (await web('GET', 'phone-backups/' + l.backups[0].id, null, { raw: true })).arrayBuffer())), sha(b)); await web('GET', 'phone-backups/..%2f..%2fserver%2fauth.json', null, { status: 404 });
  await stop(); await start(); await call('GET', 'sync/hello'); await web('DELETE', 'phones/' + l.phones[0].id); await call('GET', 'sync/hello', null, { status: 401 });
});
