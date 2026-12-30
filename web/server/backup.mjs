// Backups: a ZIP of the vault folder, with a list of every file and its SHA-256 as the last entry.
// This is the same layout as the EverKit Android app's own backups.
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { pipeline } from 'node:stream/promises';
import { Transform } from 'node:stream';
import yazl from 'yazl';
import yauzl from 'yauzl';
import { Problem } from './vault.mjs';

const LIST = 'everkit-backup.json';
const skip = p => /^(AppData\/Journal|Backups)(\/|$)/i.test(p) || p === 'AppData/checkpoint.json' || /(^|\/)\.[^/]*\.tmp$/.test(p);
const hashFile = async f => { const h = crypto.createHash('sha256'); for await (const c of fs.createReadStream(f)) h.update(c); return h.digest('hex'); };
export const stamp = () => { const d = new Date(), p = n => String(n).padStart(2, '0'); return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}-${p(d.getHours())}${p(d.getMinutes())}${p(d.getSeconds())}`; };

/** The caller must hold the lock, so that nothing changes while this runs. */
export async function make(vault, dir, prefix) {
  fs.mkdirSync(dir, { recursive: true });
  const name = `${prefix}-${stamp()}.zip`; const tmp = path.join(dir, `.${name}.part`);
  try {
    const zip = new yazl.ZipFile(); const files = {};
    const done = pipeline(zip.outputStream, fs.createWriteStream(tmp));
    for (const p of vault.walk('').filter(p => !skip(p)).sort()) {
      const f = vault.full(p); files[p] = { size: fs.statSync(f).size, sha256: await hashFile(f) };
      zip.addFile(f, p, { compress: !/\.(jpe?g|png|webp|gif|mp4|mov|zip|pdf|mp3|m4a|heic|sealed)$/i.test(p) });
    }
    zip.addBuffer(Buffer.from(JSON.stringify({ format: 'everkit-backup/1', vault: vault.id, schema: 1, created: new Date().toISOString(), leftOut: [], files }, null, 2)), LIST);
    zip.end(); await done;
    const fd = fs.openSync(tmp, 'r+'); fs.fsyncSync(fd); fs.closeSync(fd);
    await check(tmp);
    fs.renameSync(tmp, path.join(dir, name)); return name;
  } catch (e) { fs.rmSync(tmp, { force: true }); throw e; }
}

const open = f => new Promise((ok, no) => yauzl.open(f, { lazyEntries: true, autoClose: false }, (e, z) => e ? no(new Problem('That is not a ZIP file EverKit can read.')) : ok(z)));
const stream = (z, e) => new Promise((ok, no) => z.openReadStream(e, (x, s) => x ? no(x) : ok(s)));

/** Reads every file in the backup and compares it with the list. Writes the files into `to` if given. */
export async function check(file, to) {
  const z = await open(file); const got = {}; let list = null;
  try {
    await new Promise((ok, no) => {
      z.on('error', no); z.on('end', ok);
      z.on('entry', e => { (async () => {
        const p = e.fileName;
        if (p.endsWith('/')) return;
        if (p === LIST) {
          if (e.uncompressedSize > 200e6) throw new Problem('The backup\'s file list is not valid.');
          const c = []; for await (const b of await stream(z, e)) c.push(b); list = JSON.parse(Buffer.concat(c)); return;
        }
        if (Object.hasOwn(got, p)) throw new Problem(`The backup holds ${p} twice.`);
        const h = crypto.createHash('sha256'); let size = 0;
        const count = new Transform({ transform(b, _, cb) { h.update(b); size += b.length; cb(null, b); } });
        const src = await stream(z, e);
        if (to) {
          const out = path.resolve(to, p); if (!out.startsWith(path.resolve(to) + path.sep)) throw new Problem('The backup holds a path that is not allowed.');
          fs.mkdirSync(path.dirname(out), { recursive: true }); await pipeline(src, count, fs.createWriteStream(out, { flags: 'wx' }));
        } else { count.resume(); await pipeline(src, count); }
        got[p] = { size, sha256: h.digest('hex') };
      })().then(() => z.readEntry(), no); });
      z.readEntry();
    });
  } catch (e) { throw e instanceof Problem ? e : new Problem('The backup is damaged: ' + e.message); } finally { z.close(); }
  if (list?.format !== 'everkit-backup/1' || !list.files) throw new Problem('That ZIP is not an EverKit backup.');
  const names = Object.keys(list.files);
  if (names.length !== Object.keys(got).length) throw new Problem('The backup is incomplete.');
  for (const p of names) if (got[p]?.sha256 !== list.files[p].sha256) throw new Problem(`The backup is damaged at ${p}.`);
  if (!got['everkit-vault.json']) throw new Problem('That backup holds no vault.');
  return { files: names.length, created: list.created };
}
