// Runs the real server on a throwaway folder. node --test test/
import test from 'node:test'; import assert from 'node:assert/strict'; import fs from 'node:fs'; import os from 'node:os'; import path from 'node:path'; import { spawn } from 'node:child_process'; import { fileURLToPath } from 'node:url';
import { nextDate } from '../public/dates.js'; import { cents, safeName, parseNote, writeNote } from '../server/vault.mjs';
const HERE = path.dirname(fileURLToPath(import.meta.url)), DATA = fs.mkdtempSync(path.join(os.tmpdir(), 'everkit-')), PORT = 18000 + process.pid % 2000, V = path.join(DATA, 'vault');
let proc, jar = '';
const start = () => new Promise(ok => { proc = spawn(process.execPath, [path.join(HERE, '../server/server.mjs')], { env: { ...process.env, DATA_DIR: DATA, PORT, KEEP_ROOT: '1' }, stdio: ['ignore', 'pipe', 'inherit'] }); proc.stdout.on('data', d => /running/.test(d) && ok()); });
const stop = sig => new Promise(ok => { proc.on('exit', ok); proc.kill(sig); });
async function call(m, p, b, { raw, status = 200, head } = {}) {
  const r = await fetch(`http://127.0.0.1:${PORT}/api/${p}`, { method: m, headers: { cookie: jar, 'x-everkit': '1', ...head }, body: raw ? b : b && JSON.stringify(b) });
  const c = r.headers.get('set-cookie'); if (c) jar = c.split(';')[0]; if (raw === 'out') return r; const j = await r.json(); assert.equal(r.status, status, `${m} ${p}: ${JSON.stringify(j).slice(0, 300)}`); return j;
}
const add = async d => (await call('POST', 'items', d)).items[0]; const today = '2026-12-30';
test.before(start); test.after(async () => { await stop('SIGKILL'); fs.rmSync(DATA, { recursive: true }); });

test('dates, money and names', () => {
  assert.equal(nextDate('2027-01-31', 'monthly', '2027-01-31'), '2027-02-28'); assert.equal(nextDate('2027-01-31', 'monthly', '2027-02-28'), '2027-03-31'); assert.equal(nextDate('2024-02-29', 'yearly', '2027-03-01'), '2028-02-29'); assert.equal(nextDate('2020-01-01', 'daily', today), '2026-12-31'); assert.equal(nextDate('2026-12-01', 'weekly', today), '2027-01-05');
  assert.equal(cents('1,234.5'), 123450); assert.equal(cents('19.99'), 1999); assert.equal(cents('-5'), null); assert.equal(cents('abc'), null); assert.equal(safeName('a/b: c?'), 'a b c'); assert.equal(safeName('CON'), '_CON'); assert.equal(safeName('..'), 'Untitled');
  const odd = '---\neverkit: note/1\nid: 11111111-1111-4111-8111-111111111111\ntitle: "A \\"q\\""\nfuture: kept\n---\nBody\n---\nmore'; const n = parseNote(odd); assert.equal(n.title, 'A "q"'); assert.deepEqual(n.extra, ['future: kept']); assert.match(writeNote({ ...n, created: 'c', updated: 'u', revision: 1 }), /future: kept\n---\nBody\n---\nmore$/);
});
test('sign-in is needed', async () => {
  await call('GET', 'state', null, { status: 401 }); await call('POST', 'setup', { password: 'short' }, { status: 400 }); await call('POST', 'setup', { password: 'a good password' }); await call('POST', 'setup', { password: 'another password' }, { status: 403 });
  const mine = jar; jar = ''; await call('GET', 'files/Attachments/x', null, { status: 401 }); await call('GET', 'backups', null, { status: 401 }); await call('POST', 'login', { password: 'wrong one' }, { status: 403 }); jar = mine; await call('POST', 'items', { kind: 'note', title: 'x' }, { status: 403, head: { 'x-everkit': '0' } });
});
let P, N, T;
test('save, link, rename and keep versions', async () => {
  P = await add({ kind: 'project', title: 'Van fitout', fields: { status: 'active', budget: '1,000', deadline: '2027-02-01' } }); assert.equal(P.fields.budget, '1000.00');
  N = await add({ kind: 'note', title: 'Wiring', body: 'one', folder: 'Van/Electrical', tags: ['12v'], links: [P.id] }); assert.ok(fs.existsSync(path.join(V, 'Notes/Van/Electrical/Wiring.md')));
  N = (await call('PUT', 'items/' + N.id, { ...N, title: 'Wiring plan', body: 'two' })).items[0]; assert.ok(!fs.existsSync(path.join(V, 'Notes/Van/Electrical/Wiring.md'))); assert.ok(fs.existsSync(path.join(V, 'Notes/Van/Electrical/Wiring plan.md')));
  const v = await call('GET', `items/${N.id}/versions`); assert.equal(v[0].body, 'one'); await call('PUT', 'items/' + N.id, { ...N, revision: 1 }, { status: 409 });
  const again = await add({ kind: 'note', title: 'Wiring plan', body: '', folder: 'Van/Electrical' }); assert.ok(fs.existsSync(path.join(V, 'Notes/Van/Electrical/Wiring plan 2.md'))); assert.notEqual(again.id, N.id);
  await call('POST', 'links', { a: P.id, b: N.id, on: false }); await call('POST', 'links', { a: 'kit:ohms-law', b: P.id, on: true }); const s = await call('GET', 'state'); assert.deepEqual(s.items.find(i => i.id === P.id).links, ['kit:ohms-law']); assert.deepEqual(s.items.find(i => i.id === N.id).links, []);
  await call('PUT', 'items/' + P.id, { ...s.items.find(i => i.id === P.id), log: [{ date: today, kind: 'cost', text: 'Timber', amount: '45.5' }] }); assert.equal(JSON.parse(fs.readFileSync(path.join(V, `Records/Projects/${P.id}.json`))).log[0].amount, '45.50');
  for (const bad of [{ fields: { deadline: '2027-02-30' } }, { fields: { budget: 'lots' } }, { log: [{ date: 'x', kind: 'cost', text: '' }] }, { title: ' ' }, { attachments: ['../../etc/passwd'] }]) await call('POST', 'items', { kind: 'project', title: 'Bad', ...bad }, { status: 400 });
  const kid = await add({ kind: 'project', title: 'Kid', parent: P.id }); const now = (await call('GET', 'state')).items.find(i => i.id === P.id); await call('PUT', 'items/' + P.id, { ...now, parent: kid.id }, { status: 400 });
});
test('to-dos repeat, tick and move', async () => {
  T = await add({ kind: 'task', title: 'Service', due: '2026-12-01', repeat: 'monthly', remind: '09:00' }); T = (await call('POST', `items/${T.id}/tick`, { today })).items[0]; assert.equal(T.due, '2027-01-01'); assert.equal(T.done, undefined);
  let o = await add({ kind: 'task', title: 'Once' }); o = (await call('POST', `items/${o.id}/stage`, { to: 'doing', today })).items[0]; assert.equal(o.stage, 'doing'); o = (await call('POST', `items/${o.id}/stage`, { to: 'done', today })).items[0]; assert.ok(o.done); await call('POST', 'items', { kind: 'task', title: 'x', due: '2026-13-01' }, { status: 400 });
  let c = await add({ kind: 'task', title: 'Steps', allocated: '2026-12-01', steps: [{ text: ' Measure ', done: true }, { text: '' }, { text: 'Cut' }] }); assert.deepEqual(c.steps, [{ text: 'Measure', done: true }, { text: 'Cut', done: false }]); c = (await call('POST', `items/${c.id}/tick`, { today })).items[0]; assert.equal(c.completed, today); c = (await call('POST', `items/${c.id}/tick`, { today })).items[0]; assert.equal(c.completed, undefined); assert.equal(c.allocated, '2026-12-01');
  c = await add({ kind: 'task', title: 'Weekly', due: today, repeat: 'weekly', steps: [{ text: 'a', done: true }] }); c = (await call('POST', `items/${c.id}/tick`, { today })).items[0]; assert.equal(c.steps[0].done, false); assert.equal(c.completed, undefined);
  c = await add({ kind: 'task', title: 'Finished earlier', completed: '2026-12-20' }); assert.ok(c.done); assert.equal(c.completed, '2026-12-20'); c = await add({ kind: 'task', title: 'Comes back', due: today, repeat: 'weekly', completed: today }); assert.equal(c.done, undefined);
});
test('changes made in the folder are never overwritten', async () => {
  const f = path.join(V, 'Notes/Van/Electrical/Wiring plan.md'); fs.writeFileSync(f, fs.readFileSync(f, 'utf8') + ' by hand'); const s = (await call('GET', 'state')).items.find(i => i.id === N.id); await call('PUT', 'items/' + N.id, { ...s, body: 'mine' }, { status: 409 }); assert.match(fs.readFileSync(f, 'utf8'), /by hand$/);
  fs.writeFileSync(path.join(V, 'Notes/Plain.md'), 'No header'); fs.writeFileSync(path.join(V, 'Records/Tasks/broken.json'), '{'); const r = await call('POST', 'rescan', {}); assert.ok(r.items.some(i => i.title === 'Plain')); assert.equal(r.problems.length, 1); assert.equal(fs.readFileSync(path.join(V, 'Notes/Plain.md'), 'utf8'), 'No header'); fs.rmSync(path.join(V, 'Records/Tasks/broken.json'));
});
test('files', async () => {
  const a = await call('POST', 'files?name=' + encodeURIComponent('../photo 1.png'), Buffer.from('pic'), { raw: true }); assert.match(a.path, /^Attachments\/[^/]+\.png$/); const b = await call('POST', 'files?name=page.html', Buffer.from('<script>'), { raw: true });
  const r = await call('GET', 'files/' + b.path, null, { raw: 'out' }); assert.match(r.headers.get('content-disposition'), /^attachment/); assert.equal(r.headers.get('content-type'), 'application/octet-stream');
  const part = await call('GET', 'files/' + encodeURI(a.path), null, { raw: 'out', head: { range: 'bytes=1-1' } }); assert.equal(part.status, 206); assert.equal(await part.text(), 'i'); assert.equal((await call('GET', 'files/Attachments/..%2f..%2fserver%2fauth.json', null, { raw: 'out' })).status >= 400, true);
  await add({ kind: 'note', title: 'With photo', body: '', attachments: [a.path] }); assert.deepEqual((await call('GET', 'unused')).map(x => x.path), [b.path]);
});
test('trash, backup, restore and restart', async () => {
  await call('DELETE', 'items/' + N.id); assert.ok(fs.readdirSync(path.join(V, 'Trash')).length); let r = (await call('POST', `items/${N.id}/restore`, {})).items[0]; assert.equal(r.folder, 'Van/Electrical'); await call('DELETE', `items/${N.id}/forever`, null, { status: 400 });
  const b = await call('POST', 'backups', {}); await call('DELETE', 'items/' + P.id); await call('DELETE', 'trash'); assert.ok(!(await call('GET', 'state')).items.some(i => i.id === P.id));
  const zip = Buffer.from(await (await call('GET', 'backups/' + b.name, null, { raw: 'out' })).arrayBuffer()); const hurt = Buffer.from(zip); hurt[hurt.indexOf('pic')] ^= 255; await call('POST', 'backups/upload', hurt, { raw: true, status: 400 }); assert.ok(!(await call('GET', 'state')).items.some(i => i.id === P.id));
  await call('POST', 'backups/upload', zip, { raw: true }); const s = await call('GET', 'state'); assert.ok(s.items.some(i => i.id === P.id)); assert.ok(s.items.some(i => i.id === N.id)); assert.ok((await call('GET', 'backups')).list.some(x => x.name.startsWith('before-restore')));
  await Promise.all(Array.from({ length: 30 }, (_, i) => add({ kind: 'note', title: 'Many', body: String(i) }))); await stop('SIGKILL'); await start(); const t = await call('GET', 'state'); assert.equal(t.items.filter(i => i.title === 'Many').length, 30); assert.equal(t.items.length, s.items.length + 30); assert.deepEqual(t.problems, []);
});
test('wrong passwords are limited', async () => { let last; for (let i = 0; i < 12; i++) last = await call('POST', 'login', { password: 'nope nope' }, { raw: 'out' }).catch(() => 0); assert.ok(last); let r; for (let i = 0; i < 12; i++) r = await fetch(`http://127.0.0.1:${PORT}/api/login`, { method: 'POST', headers: { 'x-everkit': '1' }, body: '{"password":"nope"}' }); assert.equal(r.status, 429); });
