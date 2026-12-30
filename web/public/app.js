import { h, icon, btn, iconBtn, field, toast, dialog, ask, fold, markdown, fileUrl, size, solve } from './ui.js';
import * as D from './data.js';
import { S, KINDS, STATUS, LOG, api, change, patch, attempt, live, linked, projectsOf, children, today, addDays, day, money, cents, href, kindOf, isKnowledge, byDue, byTitle, byUpdated, status } from './data.js';

const app = document.getElementById('app');
const go = to => { if (location.hash === to) draw(); else location.hash = to; };
const plural = (n, one, many = one + 's') => `${n} ${n === 1 ? one : many}`;
const NAV = [['', 'Home', 'home'], ['projects', 'Projects', 'assignment'], ['todos', 'To-dos', 'task_alt'], ['notes', 'Notes', 'description'], ['calendar', 'Calendar', 'calendar_month'], ['knowledge', 'Knowledge', 'menu_book'], null,
  ['equipment', 'Equipment', 'handyman'], ['inventory', 'Inventory', 'inventory_2'], ['locations', 'Locations', 'place'], ['network', 'Network', 'lan'], null, ['trash', 'Trash', 'delete'], ['settings', 'Backup and settings', 'settings']];
const ABOUT = { calendar: 'Due dates and deadlines by month', knowledge: 'Your articles and the built-in guides', equipment: 'Tools and machines, with their history', inventory: 'Things you own', locations: 'Rooms, shelves and boxes', network: 'Servers, computers and what runs on them', trash: 'Bring back something you deleted', settings: 'Backups, theme and password' };

// ---- Small shared pieces ----
const top = (title, back, ...actions) => h('div', { class: 'top' }, back && iconBtn('back', 'Back', () => history.length > 1 ? history.back() : go(typeof back === 'string' ? back : '#/')), h('div', { class: 'grow' }, typeof title === 'string' ? h('h1', {}, title) : title), actions);
const head = (title, ...right) => h('div', { class: 'row' }, h('h2', { class: 'grow' }, title), right);
const li = (x, sub, ...right) => h('div', { class: 'row' }, h('a', { class: 'li grow', href: href(x) }, h('span', { class: 'badge' }, icon(kindOf(x).icon)), h('span', { class: 'grow' }, h('div', { class: 't' }, x.title), sub && h('div', { class: 'dim small' }, sub))), right);
const chips = (list, on, pick) => h('div', { class: 'chips' }, list.map(([k, l]) => h('button', { type: 'button', class: 'chip' + (k === on ? ' on' : ''), 'aria-pressed': String(k === on), onclick: () => pick(k) }, l)));
const none = t => h('p', { class: 'empty' }, t);
const excerpt = n => (n.body || '').replace(/<[^>]*>/g, ' ').replace(/!\[[^\]]*\]\([^)]*\)/g, '').replace(/\]\([^)]*\)/g, '').replace(/[#*_`>|[\]]/g, '').replace(/\s+/g, ' ').trim().slice(0, 110);
const after = async fn => { const r = await attempt(fn); if (r !== undefined) draw(); return r; };
/** Asks which project when one is needed. */
const projects = () => live('project').filter(p => !['done', 'archived'].includes(status(p))).sort(byTitle);
const select = (value, options, props = {}) => h('select', { ...props, value }, options.map(([v, l]) => h('option', { value: v }, l)));

function taskRow(t, hideProject) {
  const late = !t.done && t.due && t.due < today(); const ps = hideProject ? [] : projectsOf(t.id);
  const bits = [t.due && h('span', { class: late ? 'bad' : '' }, day(t.due) + (t.remind ? ', ' + D.clock(t.remind) : '')), t.repeat && t.repeat !== 'none' && 'Repeats ' + t.repeat, t.priority === 'high' && h('span', { class: 'warn' }, 'High priority'), t.priority === 'low' && 'Low priority', t.steps?.length > 0 && `${t.steps.filter(s => s.done).length} of ${plural(t.steps.length, 'step')}`, t.done && t.completed && 'Completed ' + day(t.completed), t.allocated && 'Allocated ' + day(t.allocated), !t.done && t.stage && (t.stage === 'doing' ? 'Doing' : 'Waiting'), ...ps.map(p => p.title)].filter(Boolean);
  return h('div', { class: 'row' + (t.done ? ' done' : '') },
    h('button', { type: 'button', class: 'check' + (t.done ? ' on' : ''), role: 'checkbox', 'aria-checked': String(!!t.done), 'aria-label': t.title, onclick: async () => {
      const r = await after(() => change('POST', `items/${t.id}/tick`, { today: today() })); if (r && !r.done && !t.done) toast(`Done. Next one: ${day(r.due)}.`);
    } }, svgTick()),
    h('a', { class: 'li grow', href: href(t) }, h('span', { class: 'grow' }, h('div', { class: 't' }, t.title), bits.length > 0 && h('div', { class: 'dim small' }, bits.flatMap((b, i) => i ? [' · ', b] : [b])))));
}
function svgTick() { const s = icon('add'); s.firstChild.setAttribute('d', 'M9 16.2 4.8 12l-1.4 1.4L9 19 21 7l-1.4-1.4z'); return s; }

function quickTask(link) {
  const input = h('input', { class: 'in1', id: 'quick', placeholder: 'Add a to-do and press Enter', 'aria-label': 'Add a to-do', maxlength: 500 });
  return h('form', { class: 'row', onsubmit: async e => { e.preventDefault(); const title = input.value.trim(); if (!title) return; input.disabled = true;
    const r = await attempt(() => change('POST', 'items', { kind: 'task', title, links: link ? [link] : [] })); if (r) { draw(); document.getElementById('quick')?.focus(); } else input.disabled = false; } }, input, h('button', { class: 'btn' }, 'Add'));
}

// ---- Files ----
async function upload(files) {
  const out = [];
  for (const f of files) { toast(`Adding ${f.name}…`); const r = await attempt(() => api('POST', 'files?name=' + encodeURIComponent(f.name), f, true)); if (r) out.push(r.path); }
  return out;
}
const pickFiles = (accept, then) => { const i = h('input', { type: 'file', multiple: true, accept }); i.addEventListener('change', () => i.files.length && then([...i.files])); i.click(); };
const isPic = p => /\.(png|jpe?g|gif|webp|avif)$/i.test(p);
const fileName = p => p.slice(p.lastIndexOf('/') + 1);
const thumbs = (list, remove) => h('div', { class: 'thumbs' }, list.map(p => h('div', { class: 'thumb' }, h('a', { href: fileUrl(p), target: '_blank', rel: 'noopener', title: fileName(p) }, isPic(p) ? h('img', { src: fileUrl(p), alt: '', loading: 'lazy' }) : icon('attach_file')), h('div', { class: 'n clip' }, fileName(p)), remove && iconBtn('close', 'Take off ' + fileName(p), () => remove(p), 'x'))));
function filesSection(it) {
  const addTo = async fs => { const got = await upload(fs); if (got.length) await after(() => patch(S.items.get(it.id), { attachments: [...(S.items.get(it.id).attachments || []), ...got] })); };
  const list = it.attachments || [];
  const box = h('section', { class: 'card stack' }, head('Photos and files', btn('Add', () => pickFiles('', addTo), 'sm', 'attach_file')),
    list.length ? thumbs(list, async p => { if (await ask('Take this file off?', `${fileName(p)} stays in your data folder until you clear unused files in Settings.`, 'Take it off')) after(() => patch(it, { attachments: list.filter(x => x !== p) })); }) : none('Nothing here yet. You can also drop files on this box.'));
  box.addEventListener('dragover', e => { if (e.dataTransfer.types.includes('Files')) e.preventDefault(); }); box.addEventListener('drop', e => { if (e.dataTransfer.files.length) { e.preventDefault(); addTo([...e.dataTransfer.files]); } });
  return box;
}

// ---- Linking ----
function pickItem(title, { kinds, not = [] } = {}) {
  return dialog(title, close => {
    const list = h('div', { class: 'list' }); const input = h('input', { type: 'search', placeholder: 'Search', 'aria-label': 'Search', autofocus: true });
    const show = () => { const found = (input.value.trim() ? D.search(input.value, kinds) : live().filter(x => !kinds || kinds.includes(x.kind)).sort(byUpdated)).filter(x => !not.includes(x.id) && !x.done).slice(0, 25);
      list.replaceChildren(...found.map(x => h('button', { type: 'button', class: 'li', onclick: () => close(x.id) }, h('span', { class: 'badge' }, icon(kindOf(x).icon)), h('span', { class: 'grow' }, h('div', { class: 't' }, x.title), h('div', { class: 'dim small' }, kindOf(x).one)))), ...(found.length ? [] : [none('Nothing found.')])); };
    input.addEventListener('input', show); show(); return h('div', { class: 'stack' }, h('div', { class: 'search' }, icon('search'), input), list);
  });
}
const linkTo = async (id, kinds) => { const other = await pickItem('Link to', { kinds, not: [id, ...linked(id).map(x => x.id)] }); if (other) after(() => change('POST', 'links', { a: id, b: other, on: true })); };
const unlinkBtn = (id, x) => iconBtn('close', `Remove the link to ${x.title}`, () => after(async () => (await change('POST', 'links', { a: id, b: x.id, on: false })) || true));
const subOf = x => x.kind === 'note' ? (isKnowledge(x) ? 'My article' : excerpt(x)) : x.kind === 'item' || x.kind === 'equipment' ? D.pathOf(x.parent) || KINDS[x.kind].one : x.kind === 'project' ? STATUS[status(x)] : x.kind === 'task' ? (x.done ? 'Done' : x.due ? day(x.due) : 'To-do') : kindOf(x).one;
function linksSection(it, skip = () => false, title = 'Linked to') {
  const l = linked(it.id).filter(x => !skip(x)).sort((a, b) => a.kind.localeCompare(b.kind) || byTitle(a, b));
  return h('section', { class: 'card stack' }, head(title, btn('Link', () => linkTo(it.id), 'sm', 'link')), l.length ? h('div', { class: 'list' }, l.map(x => li(x, subOf(x), unlinkBtn(it.id, x)))) : none('No links yet.'));
}

// ---- Home ----
function home() {
  const t = today(), open = live('task').filter(x => !x.done).sort(byDue); const due = open.filter(x => x.due && x.due <= addDays(t, 7)); const late = due.filter(x => x.due <= t).length;
  const act = live('project').filter(p => status(p) === 'active').sort((a, b) => (a.fields?.deadline || '9999').localeCompare(b.fields?.deadline || '9999') || byUpdated(a, b));
  const notes = live('note').sort(byUpdated).slice(0, 6), inbox = live('note').filter(n => n.folder === 'Inbox').length;
  const warn = [S.problems.length && `${plural(S.problems.length, 'file')} could not be read. See Settings.`, S.autoError && `The last automatic backup failed: ${S.autoError}`].filter(Boolean);
  const start = !act.length && !open.length && !notes.length;
  return h('div', { class: 'stack' }, h('div', { class: 'top' }, h('div', { class: 'grow' }, h('h1', {}, 'Home'), h('p', { class: 'dim' }, new Date().toLocaleDateString('en-AU', { weekday: 'long', day: 'numeric', month: 'long' })))), searchBox(),
    warn.map(w => h('p', { class: 'card bad' }, w)),
    start && h('section', { class: 'card stack' }, h('h3', {}, 'Start with a project'), h('p', { class: 'dim' }, 'Its to-dos, notes, files, costs and equipment all come together on one page.'), h('div', {}, btn('Start a project', () => go('#/new/project'), 'main', 'add'))),
    h('div', { class: 'cols' },
      h('div', { class: 'stack' }, head('Active projects', h('a', { class: 'link', href: '#/projects' }, 'All')), act.length ? h('div', { class: 'grid' }, act.slice(0, 8).map(projectCard)) : none('No active projects.'),
        head('Recent notes', inbox > 0 && h('a', { class: 'link', href: '#/notes?folder=Inbox' }, `${inbox} in the inbox`), h('a', { class: 'link', href: '#/notes' }, 'All')), notes.length ? h('div', { class: 'list' }, notes.map(n => li(n, projectsOf(n.id).map(p => p.title).join(', ') || excerpt(n)))) : none('No notes yet.')),
      h('div', { class: 'card stack' }, head(late ? `To do, ${late} due` : 'To do', h('a', { class: 'link', href: '#/todos' }, 'All')), quickTask(), h('div', {}, (due.length ? due : open).slice(0, 10).map(x => taskRow(x))), !open.length && none('Nothing left to do.'), due.length === 0 && open.length > 0 && h('p', { class: 'dim small' }, 'Nothing is due in the next week.'))));
}
function progress(p) { const t = linked(p.id).filter(x => x.kind === 'task'); return { all: t.length, done: t.filter(x => x.done).length, next: t.filter(x => !x.done).sort(byDue)[0] }; }
function projectCard(p) {
  const g = progress(p), dl = p.fields?.deadline;
  return h('a', { class: 'card pcard', href: href(p) }, h('div', { class: 'row' }, h('span', { class: 'badge' }, icon('assignment')), h('h3', { class: 'grow' }, p.title)),
    g.all > 0 && h('div', { class: 'bar', role: 'img', 'aria-label': `${g.done} of ${g.all} to-dos done` }, h('i', { style: `width:${100 * g.done / g.all}%` })),
    h('div', { class: 'dim small' }, g.all ? `${plural(g.all - g.done, 'to-do')} left` + (g.next ? `. Next: ${g.next.title}` : '') : 'No to-dos yet'),
    dl && h('div', { class: 'small ' + (dl < today() && status(p) !== 'done' ? 'bad' : 'dim') }, 'Deadline ' + day(dl)));
}
function searchBox(q = '') {
  const i = h('input', { type: 'search', id: 'q', placeholder: 'Search everything', 'aria-label': 'Search everything', value: q });
  return h('form', { class: 'search', role: 'search', onsubmit: e => { e.preventDefault(); if (i.value.trim()) go('#/search?q=' + encodeURIComponent(i.value.trim())); } }, icon('search'), i);
}
function searchPage(q) {
  const text = q.get('q') || '', found = D.search(text), groups = Map.groupBy ? Map.groupBy(found, x => kindOf(x).one) : found.reduce((m, x) => m.set(kindOf(x).one, [...(m.get(kindOf(x).one) || []), x]), new Map());
  return h('div', { class: 'stack' }, top('Search', true), searchBox(text), h('p', { class: 'dim' }, found.length ? plural(found.length, 'result') : 'Nothing found. Try fewer or shorter words.'),
    [...groups].map(([k, l]) => h('section', { class: 'card stack' }, h('h2', {}, `${k} (${l.length})`), h('div', { class: 'list' }, l.slice(0, 30).map(x => li(x, x.about || subOf(x))), l.length > 30 && none(`${l.length - 30} more. Add a word to narrow it down.`)))));
}

// ---- Projects ----
function projectsPage(q) {
  const view = q.get('view') || 'list', all = live('project').sort(byTitle); const set = v => go('#/projects?view=' + v);
  return h('div', { class: 'stack' }, top('Projects', false, btn('New project', () => go('#/new/project'), 'main', 'add')), chips([['list', 'List'], ['board', 'Board'], ['timeline', 'Timeline']], view, set),
    !all.length ? none('No projects yet.') : view === 'board' ? board(all, Object.entries(STATUS), status, p => [h('a', { href: href(p) }, p.title), p.fields?.deadline && h('span', { class: 'dim small' }, day(p.fields.deadline)), (g => g.all > 0 && h('span', { class: 'dim small' }, `${g.done} of ${g.all} done`))(progress(p))])
      : view === 'timeline' ? timeline(all) : Object.entries(STATUS).sort((a, b) => ['active', 'idea', 'hold', 'done', 'archived'].indexOf(a[0]) - ['active', 'idea', 'hold', 'done', 'archived'].indexOf(b[0])).map(([k, l]) => { const some = all.filter(p => status(p) === k); return some.length > 0 && fold('projects-' + k, k === 'active' || k === 'idea', h('h2', { class: 'grow' }, `${l} (${some.length})`), () => h('div', { class: 'grid' }, some.map(projectCard))); }));
}
function board(items, columns, where, card) {
  const move = (id, to) => { const x = S.items.get(id); if (where(x) !== to) after(() => change('POST', `items/${id}/stage`, { to, today: today() })); };
  return h('div', { class: 'board' }, columns.map(([k, l]) => {
    const here = items.filter(x => where(x) === k);
    const c = h('section', { class: 'col', 'aria-label': l }, h('h2', {}, `${l} (${here.length})`), here.slice(0, 60).map(x => h('div', { class: 'bc', draggable: 'true', ondragstart: e => { e.dataTransfer.setData('text/everkit', x.id); e.dataTransfer.effectAllowed = 'move'; } }, card(x), select(k, columns, { 'aria-label': `Move ${x.title}`, onchange: e => move(x.id, e.target.value) }))));
    c.addEventListener('dragover', e => { if (e.dataTransfer.types.includes('text/everkit')) { e.preventDefault(); c.classList.add('over'); } }); c.addEventListener('dragleave', e => { if (!c.contains(e.relatedTarget)) c.classList.remove('over'); });
    c.addEventListener('drop', e => { e.preventDefault(); c.classList.remove('over'); const id = e.dataTransfer.getData('text/everkit'); if (S.items.has(id)) move(id, k); }); return c;
  }));
}
function timeline(all) {
  const t = today(), shown = all.filter(p => status(p) !== 'archived'); const f = (p, k) => D.okDate(p.fields?.[k]) ? p.fields[k] : null;
  const rows = shown.filter(p => f(p, 'start') || f(p, 'deadline')).map(p => { const s = f(p, 'start') || [D.iso(new Date(p.created)), f(p, 'deadline')].sort()[0]; const e = f(p, 'deadline'); return { p, s, e: e || [addDays(t, 30), addDays(s, 30)].sort()[1], open: !e }; }).sort((a, b) => a.s.localeCompare(b.s));
  const rest = shown.filter(p => !rows.some(r => r.p === p)); if (!rows.length) return none('Give a project a start date or a deadline and it will show here.');
  const from = addDays([...rows.map(r => r.s), t].sort()[0], -5), to = addDays([...rows.map(r => r.e), t].sort().pop(), 14); const n = s => Math.round((D.toDate(s) - D.toDate(from)) / 864e5), total = n(to), pc = s => 100 * n(s) / total;
  const months = []; for (let d = D.toDate(from.slice(0, 8) + '01'); D.iso(d) < to; d = new Date(d.getFullYear(), d.getMonth() + 1, 1)) if (D.iso(d) >= from) months.push(D.iso(d)); const step = Math.ceil(months.length / 14);
  return h('div', { class: 'stack' }, h('div', { class: 'card tl' }, h('div', { class: 'in', style: `min-width:${Math.max(680, Math.min(total * 4, 3000))}px` }, months.filter((_, i) => i % step === 0).map(m => h('div', { class: 'mon', style: `left:${pc(m)}%` }, D.toDate(m).toLocaleDateString('en-AU', { month: 'short', year: '2-digit' }))), h('div', { class: 'now', style: `left:${pc(t)}%`, title: 'Today' }),
    rows.map(r => h('div', { class: 'r' }, h('a', { class: 'b' + (r.open ? ' openend' : ''), href: href(r.p), style: `left:${pc(r.s)}%;width:${pc(r.e) - pc(r.s)}%`, title: `${r.p.title}: ${day(r.s)} to ${r.open ? 'no deadline' : day(r.e)}` }, r.p.title))))),
    h('p', { class: 'dim small' }, 'The red line is today. A bar that fades out has no deadline.'), rest.length > 0 && h('section', { class: 'stack' }, h('h2', {}, 'No dates yet'), h('div', { class: 'list' }, rest.map(p => li(p, STATUS[status(p)])))));
}
function projectPage(p) {
  const l = linked(p.id), tasks = l.filter(x => x.kind === 'task').sort(byDue), notes = l.filter(x => x.kind === 'note' && !isKnowledge(x)).sort(byUpdated), know = l.filter(x => ['article', 'guide'].includes(x.kind) || isKnowledge(x)), gear = l.filter(x => ['equipment', 'item', 'device', 'place'].includes(x.kind)), subs = children(p.id), more = l.filter(x => x.kind === 'project');
  const done = tasks.filter(t => t.done), g = progress(p), f = p.fields || {}, costs = (p.log || []).filter(x => cents(x.amount)), total = D.spent(p), budget = cents(f.budget);
  return h('div', { class: 'stack' }, itemTop(p, select(status(p), Object.entries(STATUS), { class: 'btn', 'aria-label': 'Status', onchange: e => after(() => change('POST', `items/${p.id}/stage`, { to: e.target.value, today: today() })) })),
    h('div', { class: 'row wrap dim small' }, p.parent && S.items.get(p.parent) && h('a', { class: 'chip', href: '#/i/' + p.parent }, 'Part of ' + S.items.get(p.parent).title), f.start && `Started ${day(f.start)}`, f.deadline && h('span', { class: f.deadline < today() && status(p) !== 'done' ? 'bad' : '' }, `Deadline ${day(f.deadline)}`), g.all > 0 && `${g.done} of ${plural(g.all, 'to-do')} done`),
    g.all > 0 && h('div', { class: 'bar' }, h('i', { style: `width:${100 * g.done / g.all}%` })),
    h('div', { class: 'cols' }, h('div', { class: 'stack' },
      (f.goal || p.notes || p.custom?.length > 0) && h('section', { class: 'card stack' }, f.goal && h('div', {}, h('h2', {}, 'Goal'), h('p', { style: 'white-space:pre-wrap' }, f.goal)), p.notes && h('div', {}, h('h2', {}, 'Description'), markdown(p.notes)), facts((p.custom || []).map(c => [c.label, c.value]))),
      h('section', { class: 'card stack' }, head('To-dos', tasks.length > 0 && h('a', { class: 'link', href: '#/todos?view=board&project=' + p.id }, 'Board'), btn('With details', () => go('#/new/task?link=' + p.id), 'sm', 'add')), quickTask(p.id), h('div', {}, tasks.filter(t => !t.done).map(t => taskRow(t, true))), done.length > 0 && fold('done-' + p.id, false, h('span', { class: 'grow dim' }, `Done (${done.length})`), () => done.sort(byUpdated).map(t => taskRow(t, true)))),
      h('section', { class: 'card stack' }, head('Notes', btn('Link', () => linkTo(p.id, ['note']), 'sm', 'link'), btn('New', () => go('#/new/note?link=' + p.id), 'sm', 'add')), notes.length ? h('div', { class: 'list' }, notes.map(n => li(n, excerpt(n), unlinkBtn(p.id, n)))) : none('No notes yet.')),
      logSection(p, 'Project log')),
    h('div', { class: 'stack' },
      h('section', { class: 'card stack' }, head('Costs', btn('Add', () => addLog(p, 'cost'), 'sm', 'add')), h('div', {}, h('div', { style: 'font-size:24px;font-weight:500' }, money(total)), budget != null && h('div', { class: total > budget ? 'bad' : 'dim' }, total > budget ? `${money(total - budget)} over the ${money(budget)} budget` : `${money(budget - total)} left of ${money(budget)}`)), budget > 0 && h('div', { class: 'bar' + (total > budget ? ' over' : '') }, h('i', { style: `width:${Math.min(100, 100 * total / budget)}%` })),
        costs.length > 0 && fold('costs-' + p.id, costs.length < 6, h('span', { class: 'grow dim' }, plural(costs.length, 'cost')), () => costs.sort((a, b) => b.date.localeCompare(a.date)).map(c => h('div', { class: 'row', style: 'padding:5px 0' }, h('span', { class: 'grow' }, c.text || 'Cost', h('span', { class: 'dim small' }, ' · ' + day(c.date))), money(cents(c.amount)))))),
      h('section', { class: 'card stack' }, head('Knowledge', btn('Link', () => linkTo(p.id, ['article', 'guide', 'note']), 'sm', 'link')), know.length ? h('div', { class: 'list' }, know.map(x => li(x, kindOf(x).one, unlinkBtn(p.id, x)))) : none('Link articles and guides you need here.')),
      h('section', { class: 'card stack' }, head('Equipment and things', btn('Link', () => linkTo(p.id, ['equipment', 'item', 'device', 'place']), 'sm', 'link')), gear.length ? h('div', { class: 'list' }, gear.map(x => li(x, subOf(x), unlinkBtn(p.id, x)))) : none('Nothing linked yet.')),
      filesSection(p),
      h('section', { class: 'card stack' }, head('Related projects', btn('Link', () => linkTo(p.id, ['project']), 'sm', 'link')), subs.length + more.length ? h('div', { class: 'list' }, subs.map(x => li(x, 'Part of this project')), more.map(x => li(x, STATUS[status(x)], unlinkBtn(p.id, x)))) : none('None yet.')))));
}
const facts = list => { const l = list.filter(([, v]) => v); return l.length > 0 && h('dl', { class: 'two', style: 'margin:0' }, l.map(([k, v]) => h('div', {}, h('dt', { class: 'dim small' }, k), h('dd', { style: 'margin:0;white-space:pre-wrap;overflow-wrap:anywhere' }, /^https?:\/\/\S+$/.test(v) ? h('a', { href: v, target: '_blank', rel: 'noopener noreferrer' }, v) : v)))); };

// ---- Dated log ----
async function addLog(it, kind, index) {
  const old = index == null ? null : it.log[index]; const kinds = it.kind === 'project' ? ['note', 'cost'] : ['service', 'fault', 'fix', 'note', 'cost'];
  const r = await dialog(old ? 'Change this entry' : kind === 'cost' ? 'Add a cost' : 'Add to the log', close => {
    const date = h('input', { type: 'date', value: old?.date || today(), required: true }), k = select(old?.kind || kind || kinds[0], kinds.map(x => [x, LOG[x]])), text = h('textarea', { rows: 3, value: old?.text || '', autofocus: true }), amount = h('input', { inputmode: 'decimal', value: old?.amount || '', placeholder: '0.00' }), err = h('p', { class: 'bad', role: 'alert' });
    return h('form', { class: 'form', onsubmit: e => { e.preventDefault(); const a = amount.value.trim(); if (a && cents(a) == null) { err.textContent = 'Type the amount as dollars and cents, like 12.50.'; return; } if (k.value === 'cost' && !a) { err.textContent = 'Type an amount for the cost.'; return; } if (!a && !text.value.trim()) { err.textContent = 'Write something first.'; return; } close({ ...old, date: date.value, kind: k.value, text: text.value.trim(), amount: a || undefined }); } },
      field('What happened', text), h('div', { class: 'two' }, field('Kind', k), field('Date', date), field('Amount in dollars, if any', amount)), err, h('div', { class: 'end' }, old && btn('Remove', () => close('remove'), 'risk'), h('button', { class: 'btn main' }, 'Save')));
  });
  if (!r) return; const log = [...(it.log || [])]; if (r === 'remove') log.splice(index, 1); else if (old) log[index] = r; else log.push(r);
  after(() => patch(it, { log }));
}
function logSection(it, title) {
  const l = (it.log || []).map((x, i) => [x, i]).sort((a, b) => b[0].date.localeCompare(a[0].date) || b[1] - a[1]);
  const row = ([x, i]) => h('button', { type: 'button', class: 'li', onclick: () => addLog(it, null, i) }, h('span', { class: 'grow' }, h('div', { class: 'dim small' }, `${day(x.date)} · ${LOG[x.kind] || x.kind}`), h('div', { style: 'white-space:pre-wrap;overflow-wrap:anywhere' }, x.text)), cents(x.amount) ? h('span', {}, money(cents(x.amount))) : null);
  return h('section', { class: 'card stack' }, head(title, btn('Add', () => addLog(it), 'sm', 'add')), l.length ? h('div', { class: 'list' }, l.slice(0, 6).map(row), l.length > 6 && fold('log-' + it.id, false, h('span', { class: 'grow dim' }, `Earlier (${l.length - 6})`), () => l.slice(6).map(row))) : none('Nothing logged yet.'));
}

// ---- To-dos ----
function todosPage(q) {
  const view = q.get('view') || 'list', pid = q.get('project') || '', t = today(); const url = (v, p) => `#/todos?view=${v}${p ? '&project=' + p : ''}`;
  const all = live('task').filter(x => !pid || projectsOf(x.id).some(p => p.id === pid)).sort(byDue), open = all.filter(x => !x.done), done = all.filter(x => x.done).sort((a, b) => b.done.localeCompare(a.done));
  const groups = [['Overdue', open.filter(x => x.due && x.due < t)], ['Today', open.filter(x => x.due === t)], ['Next 7 days', open.filter(x => x.due > t && x.due <= addDays(t, 7))], ['Later', open.filter(x => x.due > addDays(t, 7))], ['No date', open.filter(x => !x.due)]];
  const ps = live('project').sort(byTitle);
  return h('div', { class: 'stack' }, top('To-dos', false, btn('New to-do', () => go('#/new/task' + (pid ? '?link=' + pid : '')), 'main', 'add')),
    h('div', { class: 'row wrap' }, chips([['list', 'List'], ['board', 'Board']], view, v => go(url(v, pid))), ps.length > 0 && select(pid, [['', 'All projects'], ...ps.map(p => [p.id, p.title])], { class: 'btn', 'aria-label': 'Project', style: 'max-width:240px', onchange: e => go(url(view, e.target.value)) })),
    view === 'board' ? board([...open, ...done.slice(0, 20)], [['todo', 'To do'], ['doing', 'Doing'], ['waiting', 'Waiting'], ['done', 'Done']], x => x.done ? 'done' : x.stage || 'todo', x => [h('a', { href: href(x) }, x.title), x.due && h('span', { class: 'small ' + (!x.done && x.due < t ? 'bad' : 'dim') }, day(x.due)), !pid && projectsOf(x.id).map(p => h('span', { class: 'dim small' }, p.title))])
      : [h('div', { class: 'card stack' }, quickTask(pid || undefined)), groups.map(([l, some]) => some.length > 0 && fold('todo-' + l, true, h('h2', { class: 'grow' + (l === 'Overdue' ? ' bad' : '') }, `${l} (${some.length})`), () => some.map(x => taskRow(x)))), !open.length && none('Nothing left to do.'), done.length > 0 && fold('todo-done', false, h('h2', { class: 'grow' }, `Done (${done.length})`), () => done.slice(0, 100).map(x => taskRow(x)))]);
}
const stepsList = t => h('div', { class: 'stack', role: 'group', 'aria-label': 'Checklist' }, h('h2', {}, `Checklist, ${t.steps.filter(s => s.done).length} of ${t.steps.length}`), t.steps.map((s, i) => h('div', { class: 'row' + (s.done ? ' done' : '') },
  h('button', { type: 'button', class: 'check' + (s.done ? ' on' : ''), role: 'checkbox', 'aria-checked': String(!!s.done), 'aria-label': s.text, onclick: () => after(() => patch(t, { steps: t.steps.map((x, n) => n === i ? { ...x, done: !x.done } : x) })) }, svgTick()), h('span', { class: 'grow t' }, s.text))));
const taskPage = t => h('div', { class: 'stack' }, itemTop(t, btn(t.done ? 'Not done yet' : 'Mark as done', async () => { const r = await after(() => change('POST', `items/${t.id}/tick`, { today: today() })); if (r && !r.done && !t.done) toast(`Done. Next one: ${day(r.due)}.`); }, t.done ? '' : 'main')),
  h('div', { class: 'cols' }, h('section', { class: 'card stack' }, facts([['Due', t.due && day(t.due) + (t.remind ? ', reminder at ' + D.clock(t.remind) : '')], ['Repeats', t.repeat !== 'none' && t.repeat], ['Priority', t.priority && t.priority !== 'normal' && t.priority], ['Column', t.stage && !t.done && (t.stage === 'doing' ? 'Doing' : 'Waiting')], ['Allocated', t.allocated && day(t.allocated)], ['Completed', t.completed && day(t.completed)], ['Done', t.done && D.when(t.done)], ['Last done', t.lastDone && D.when(t.lastDone)]]) || h('p', { class: 'dim' }, 'No date set.'), t.steps?.length > 0 && stepsList(t), t.details && markdown(t.details)), linksSection(t)));

// ---- Calendar ----
let picked = null;
function calendarPage(q) {
  const t = today(), m = /^\d{4}-\d\d$/.test(q.get('m') || '') ? q.get('m') : t.slice(0, 7); const first = D.toDate(m + '-01'); const start = addDays(m + '-01', -((first.getDay() + 6) % 7)); const last = addDays(start, 41);
  const ev = new Map(); const put = (d, x, l, late) => { if (d >= start && d <= last) { if (!ev.has(d)) ev.set(d, []); ev.get(d).push({ x, l, late }); } };
  for (const x of live('task')) if (x.due && !x.done) { put(x.due, x, x.title, x.due < t); if (x.repeat && x.repeat !== 'none') for (let d = x.due, i = 0; i < 42; i++) { d = D.nextDate(x.anchor || x.due, x.repeat, d); if (d > last) break; if (d >= start) put(d, x, x.title); } }
  for (const p of live('project')) if (!['archived', 'done'].includes(status(p))) { if (D.okDate(p.fields?.start)) put(p.fields.start, p, p.title + ' starts'); if (D.okDate(p.fields?.deadline)) put(p.fields.deadline, p, p.title + ' deadline', p.fields.deadline < t); }
  for (const e of live('equipment')) if (D.okDate(e.fields?.warranty)) put(e.fields.warranty, e, e.title + ' warranty ends');
  if (!picked || picked.slice(0, 7) !== m) picked = t.slice(0, 7) === m ? t : m + '-01'; const mon = n => { const d = new Date(first.getFullYear(), first.getMonth() + n, 1); go('#/calendar?m=' + D.iso(d).slice(0, 7)); };
  const list = ev.get(picked) || [];
  return h('div', { class: 'stack' }, top(first.toLocaleDateString('en-AU', { month: 'long', year: 'numeric' }), false, btn('Today', () => { picked = null; go('#/calendar'); }, 'sm'), iconBtn('back', 'Month before', () => mon(-1)), (b => { b.firstChild.style.transform = 'scaleX(-1)'; return b; })(iconBtn('back', 'Month after', () => mon(1)))),
    h('div', { class: 'cal' }, ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'].map(d => h('div', { class: 'h' }, d)), Array.from({ length: 42 }, (_, i) => { const d = addDays(start, i), l = ev.get(d) || []; return h('button', { type: 'button', class: 'day' + (d.slice(0, 7) !== m ? ' out' : '') + (d === t ? ' today' : '') + (d === picked ? ' pick' : ''), 'aria-label': `${day(d)}, ${l.length} on this day`, onclick: () => { if (d.slice(0, 7) !== m) { picked = d; go('#/calendar?m=' + d.slice(0, 7)); } else { picked = d; draw(); } } }, h('span', {}, String(Number(d.slice(8)))), l.slice(0, 3).map(e => h('span', { class: 'e' + (e.late ? ' late' : '') }, e.l)), l.length > 3 && h('span', { class: 'dim' }, `+${l.length - 3}`)); })),
    h('section', { class: 'card stack' }, head(day(picked), btn('Add a to-do', () => go('#/new/task?due=' + picked), 'sm', 'add')), list.length ? list.map(e => li(e.x, e.l === e.x.title ? projectsOf(e.x.id).map(p => p.title).join(', ') || KINDS[e.x.kind].one : e.l)) : none('Nothing on this day.')));
}

// ---- Notes ----
function notesPage(q) {
  const folder = q.get('folder'), tag = q.get('tag'), all = live('note').filter(n => !isKnowledge(n)); const tags = [...new Set(all.flatMap(n => n.tags))].sort((a, b) => a.localeCompare(b));
  const count = new Map(); for (const n of all) count.set(n.folder, (count.get(n.folder) || 0) + 1);
  const row = n => li(n, [projectsOf(n.id).map(p => p.title).join(', '), excerpt(n)].filter(Boolean).join(' · ')); const some = tag != null ? all.filter(n => n.tags.includes(tag)) : folder != null ? all.filter(n => n.folder === folder) : null;
  return h('div', { class: 'stack' }, top(tag != null ? '#' + tag : folder != null ? folder || 'Loose notes' : 'Notes', some ? '#/notes' : false, btn('New note', () => go('#/new/note' + (folder ? '?folder=' + encodeURIComponent(folder) : '')), 'main', 'add')),
    tags.length > 0 && !some && fold('tags', tags.length < 15, h('h2', { class: 'grow' }, `Tags (${tags.length})`), () => h('div', { class: 'chips' }, tags.map(x => h('a', { class: 'chip', href: '#/notes?tag=' + encodeURIComponent(x) }, '#' + x)))),
    !all.length ? none('No notes yet.') : some ? h('div', { class: 'list' }, some.sort(byUpdated).map(row), !some.length && none('Empty.'))
      : [...count].sort((a, b) => (a[0] !== 'Inbox') - (b[0] !== 'Inbox') || a[0].localeCompare(b[0])).map(([f, n]) => fold('folder-' + f, count.size < 4 || f === 'Inbox', h('span', { class: 'row grow' }, h('span', { class: 'badge' }, icon(f === 'Inbox' ? 'inbox' : 'folder')), h('span', { class: 'grow' }, h('h3', {}, f || 'Loose notes'), h('div', { class: 'dim small' }, plural(n, 'note') + (f === 'Inbox' ? ' waiting to be sorted' : '')))), () => h('div', { class: 'list' }, all.filter(x => x.folder === f).sort(byUpdated).slice(0, 25).map(row), n > 25 && h('a', { class: 'link', href: '#/notes?folder=' + encodeURIComponent(f) }, `Show all ${n}`)))));
}
const notePage = n => { const from = n.extra?.find(x => x.startsWith('basedOn: '))?.slice(9).split('@'), orig = from && D.kitOf(from[0]);
  return h('div', { class: 'stack' }, itemTop(n, iconBtn('history', 'Earlier versions', () => versions(n))), h('div', { class: 'row wrap dim small' }, h('a', { class: 'chip', href: isKnowledge(n) ? '#/knowledge' : '#/notes?folder=' + encodeURIComponent(n.folder) }, icon('folder', 's'), n.folder || 'Loose notes'), n.tags.map(t => h('a', { class: 'chip', href: '#/notes?tag=' + encodeURIComponent(t) }, '#' + t)), 'Changed ' + D.when(n.updated), orig && h('a', { href: href(orig) }, orig.revision > Number(from[1]) ? 'The original article has changed since' : 'Copied from a built-in article')),
    h('div', { class: 'cols' }, h('article', { class: 'card' }, n.body.trim() ? markdown(n.body) : none('This note is empty.')), h('div', { class: 'stack' }, linksSection(n), filesSection(n)))); };
async function versions(n) {
  const v = await attempt(() => api('GET', `items/${n.id}/versions`)); if (!v) return;
  const pick = await dialog('Earlier versions', close => v.length ? h('div', { class: 'stack' }, h('p', { class: 'dim' }, 'The last 20 versions are kept. Bringing one back keeps the current one too.'), v.map((x, i) => fold(`v-${n.id}-${x.revision}`, i === 0, h('span', { class: 'grow' }, h('h3', {}, x.title), h('span', { class: 'dim small' }, x.updated ? D.when(x.updated) : '')), () => h('div', { class: 'stack' }, h('div', { class: 'card', style: 'max-height:40vh;overflow:auto' }, markdown(x.body)), h('div', {}, btn('Bring this version back', () => close(x), 'sm')))))) : none('There are no earlier versions yet. One is kept each time you change the note.'));
  if (pick && await after(() => patch(S.items.get(n.id), { title: pick.title, body: pick.body }))) toast('That version is back.');
}

// ---- Things: equipment, inventory, locations, network ----
function thingsPage(kind) {
  const k = KINDS[kind], all = live(kind).sort(byTitle); const topBar = top(k.many, false, btn('New', () => go('#/new/' + kind), 'main', 'add')); if (!all.length) return h('div', { class: 'stack' }, topBar, none(`Nothing here yet. ${k.about}.`));
  if (kind === 'place' || kind === 'device') {
    const ids = new Set(all.map(x => x.id)); const tree = (list, depth) => list.map(x => { const kids = all.filter(y => y.parent === x.id); const things = kind === 'place' ? live().filter(y => ['item', 'equipment'].includes(y.kind) && y.parent === x.id).length : 0;
      return h('div', { style: `padding-left:${Math.min(depth, 6) * 22}px` }, li(x, kind === 'place' ? plural(things, 'thing') + ' here' : [k.fields[0].o[x.fields?.type], x.fields?.ip, x.fields?.host].filter(Boolean).join(' · ')), depth < 20 && tree(kids, 1)); });
    return h('div', { class: 'stack' }, topBar, tree(all.filter(x => !ids.has(x.parent)), 0));
  }
  const total = kind === 'item' ? all.reduce((n, i) => n + (cents(i.fields?.value) || 0) * D.qty(i), 0) : 0; const by = new Map(); for (const x of all) { const p = D.pathOf(x.parent); by.set(p, [...(by.get(p) || []), x]); }
  return h('div', { class: 'stack' }, topBar, h('p', { class: 'dim' }, plural(all.length, 'thing') + (total ? `. To replace everything: ${money(total)}.` : '')), [...by].sort((a, b) => !a[0] - !b[0] || a[0].localeCompare(b[0])).map(([p, l]) => fold(kind + '-' + p, by.size < 5, h('span', { class: 'row grow' }, h('span', { class: 'badge' }, icon('place')), h('span', { class: 'grow' }, h('h3', {}, p || 'No location'), h('div', { class: 'dim small' }, plural(l.length, 'thing')))), () => h('div', { class: 'list' }, l.map(x => li(x, [D.qty(x) !== 1 && kind === 'item' && `${D.qty(x)} of them`, x.fields?.brand, x.fields?.model].filter(Boolean).join(' · ')))))));
}
function thingPage(x) {
  const k = KINDS[x.kind], show = f => { const v = x.fields?.[f.k]; return [f.l, v && (f.t === 'money' && cents(v) != null ? money(cents(v)) : f.t === 'date' ? day(v) : f.t === 'choice' ? f.o[v] || v : v)]; }; const kids = children(x.id).sort(byTitle);
  return h('div', { class: 'stack' }, itemTop(x), x.parent && S.items.get(x.parent) && h('div', {}, h('a', { class: 'chip', href: '#/i/' + x.parent }, icon(KINDS[S.items.get(x.parent).kind].icon, 's'), D.pathOf(x.parent))),
    x.cards?.length > 0 && h('div', { class: 'grid' }, x.cards.map(c => h('div', { class: 'card' }, h('h3', {}, c.title), h('p', { style: 'white-space:pre-wrap' }, c.text)))),
    h('div', { class: 'cols' }, h('div', { class: 'stack' }, h('section', { class: 'card stack' }, facts([...k.fields.map(show), ...(k.more || []).map(show), ...(x.custom || []).map(c => [c.label, c.value])]) || (!x.notes && none('No details yet.')), x.notes && markdown(x.notes)),
      kids.length > 0 && h('section', { class: 'card stack' }, h('h2', {}, x.kind === 'device' ? 'Runs on this' : 'Kept here'), h('div', { class: 'list' }, kids.map(y => li(y, KINDS[y.kind].one)))), k.log && logSection(x, 'History')), h('div', { class: 'stack' }, linksSection(x), filesSection(x))));
}

// ---- Item page ----
const itemTop = (x, ...more) => top(h('div', {}, h('h1', {}, x.title), h('div', { class: 'dim small' }, kindOf(x).one)), '#/' + KINDS[x.kind].route, h('div', { class: 'row wrap', style: 'justify-content:flex-end' }, more, iconBtn('edit', 'Edit', () => go('#/edit/' + x.id)), iconBtn('delete', 'Move to Trash', () => trash(x))));
async function trash(x) {
  if (await attempt(async () => (await change('DELETE', 'items/' + x.id)) || true) === undefined) return;
  history.replaceState(null, '', '#/' + KINDS[x.kind].route); draw(); toast(`${x.title} is in Trash.`, 'Undo', () => after(() => change('POST', `items/${x.id}/restore`, {})));
}
function itemPage(id) {
  const x = S.items.get(id); if (!x) return h('div', { class: 'stack' }, top('Not here', true), none('This was deleted, or the link is old.'));
  if (x.trashed) return h('div', { class: 'stack' }, top(x.title, '#/trash'), h('p', {}, 'This is in Trash.'), h('div', {}, btn('Restore', () => after(() => change('POST', `items/${x.id}/restore`, {})), 'main')));
  return { project: projectPage, task: taskPage, note: notePage }[x.kind]?.(x) || thingPage(x);
}

// ---- Editing ----
let leave = null; // set while a form is open, so that nothing redraws over it
const drafts = { get: k => { try { return JSON.parse(localStorage.getItem('draft:' + k)); } catch { return null; } }, set: (k, v) => { try { localStorage.setItem('draft:' + k, JSON.stringify(v)); } catch { /* full or private */ } }, drop: k => { try { localStorage.removeItem('draft:' + k); } catch { /* fine */ } } };
function editPage(kind, it, q) {
  const k = KINDS[kind], key = it ? it.id : 'new-' + kind, isNew = !it; const link = q.get('link'); let rev = it?.revision;
  const from = it || { title: q.get('title') || '', links: link ? [link] : [], due: q.get('due') || '', folder: q.get('folder') ?? (kind === 'note' ? 'Inbox' : ''), tags: [], attachments: q.get('files') ? JSON.parse(q.get('files')) : [], fields: kind === 'project' ? { status: 'active' } : {}, parent: q.get('parent') || '' };
  const holder = h('div', {}); let saved = false, touched = false, read;
  const build = v => {
    const reads = []; const inp = (name, el) => { reads.push(o => { o[name] = el.value; }); return el; }; const F = {}; const title = inp('title', h('input', { value: v.title || '', required: true, maxlength: 500, autofocus: isNew })); const parts = [field(kind === 'task' ? 'What needs doing' : 'Title', title)];
    let belongs;
    if (isNew && kind !== 'project' && projects().length) { const now = v.links?.[0] || ''; const opts = [['', 'No project'], ...projects().map(p => [p.id, p.title])]; if (now && !opts.some(o => o[0] === now)) { const x = S.items.get(now) || D.kitOf(now); if (x) opts.push([now, x.title]); } belongs = select(now, opts); reads.push(o => { o.links = belongs.value ? [belongs.value] : []; }); } else reads.push(o => { o.links = v.links || []; });
    if (kind === 'note') {
      const folders = [...new Set(['Inbox', 'Knowledge', ...live('note').map(n => n.folder)])].filter(Boolean).sort(); const body = h('textarea', { class: 'body', value: v.body || '', 'aria-label': 'Note', spellcheck: 'true' }); let files = v.attachments || []; const fileBox = h('div', {}); const showFiles = () => fileBox.replaceChildren(files.length ? thumbs(files, p => { files = files.filter(x => x !== p); showFiles(); keep(); }) : ''); showFiles();
      const insert = got => { files = [...files, ...got]; showFiles(); const pics = got.filter(isPic).map(p => `![${fileName(p)}](${encodeURI(p).replace(/[()]/g, c => c === '(' ? '%28' : '%29')})`).join('\n'); if (pics) body.setRangeText('\n' + pics + '\n', body.selectionStart, body.selectionEnd, 'end'); keep(); };
      body.addEventListener('paste', async e => { const f = [...e.clipboardData.files]; if (f.length) { e.preventDefault(); insert(await upload(f)); } });
      reads.push(o => { o.body = body.value; o.attachments = files; }); const tags = h('input', { value: (v.tags || []).join(', '), placeholder: 'van, electrical' }); reads.push(o => { o.tags = tags.value.split(',').map(s => s.trim()).filter(Boolean); });
      parts.push(h('div', { class: 'two' }, field('Folder', inp('folder', h('input', { value: v.folder || '', list: 'folders', placeholder: 'Type a new name to make one' }))), field('Tags, with commas between', tags), belongs && field('Belongs to', belongs)), h('datalist', { id: 'folders' }, folders.map(f => h('option', { value: f }))), editorTools(body, () => pickFiles('', async f => insert(await upload(f)))), fileBox);
    } else if (kind === 'task') {
      const due = inp('due', h('input', { type: 'date', value: v.due || '' })), remind = inp('remind', h('input', { type: 'time', value: v.remind || '' })), rep = inp('repeat', select(v.repeat || 'none', [['none', 'Does not repeat'], ['daily', 'Every day'], ['weekly', 'Every week'], ['monthly', 'Every month'], ['yearly', 'Every year']])); const off = () => { remind.disabled = rep.disabled = !due.value; }; due.addEventListener('input', off); off();
      parts.push(h('div', { class: 'two' }, field('Due', due), field('Remind me at', remind), field('Repeat', rep), field('Priority', inp('priority', select(v.priority || 'normal', [['high', 'High'], ['normal', 'Normal'], ['low', 'Low']]))), field('Column', inp('stage', select(v.stage || 'todo', [['todo', 'To do'], ['doing', 'Doing'], ['waiting', 'Waiting']]))), field('Allocated on', inp('allocated', h('input', { type: 'date', value: v.allocated || '' }))), field('Completed on', inp('completed', h('input', { type: 'date', value: v.completed || '' }))), belongs && field('Belongs to', belongs)));
      let steps = (v.steps || []).map(s => ({ ...s })); const sbox = h('div', { class: 'stack' }); const at = i => sbox.querySelectorAll('input[type=text]')[i]?.focus(); const addStep = () => { steps.push({ text: '', done: false }); showSteps(); at(steps.length - 1); };
      const showSteps = () => sbox.replaceChildren(...steps.map((s, i) => h('div', { class: 'row' }, h('input', { type: 'checkbox', checked: s.done, 'aria-label': 'Done: ' + (s.text || 'new step'), style: 'width:22px;height:22px;flex:none', onchange: e => { s.done = e.target.checked; } }), h('input', { type: 'text', class: 'in1', 'aria-label': 'Step ' + (i + 1), value: s.text, maxlength: 2000, oninput: e => { s.text = e.target.value; }, onkeydown: e => { if (e.key === 'Enter') { e.preventDefault(); addStep(); } } }), iconBtn('close', 'Remove this step', () => { steps.splice(i, 1); showSteps(); keep(); }))), btn('Add a step', addStep, 'sm', 'add')); showSteps(); reads.push(o => { o.steps = steps; });
      parts.push(h('h2', {}, 'Checklist'), sbox, field('Details', inp('details', h('textarea', { rows: 5, value: v.details || '' }))));
    } else {
      const make = f => { const val = v.fields?.[f.k] || ''; const el = f.t === 'long' ? h('textarea', { rows: 3, value: val }) : f.t === 'choice' ? select(val, [...(f.k === 'status' ? [] : [['', 'Not set']]), ...Object.entries(f.o), ...(val && !f.o[val] ? [[val, val]] : [])]) : h('input', { type: f.t === 'date' && (!val || D.okDate(val)) ? 'date' : 'text', inputmode: f.t === 'money' ? 'decimal' : f.t === 'number' ? 'numeric' : null, placeholder: f.t === 'money' ? '0.00' : null, value: val }); F[f.k] = el; return field(f.l, el); };
      const short = k.fields.filter(f => f.t !== 'long'), long = k.fields.filter(f => f.t === 'long'); const pick = k.parent && live(k.parent[0]).filter(p => !it || !D.inside(p.id, it.id)); let custom = (v.custom || []).map(c => ({ ...c })); const cbox = h('div', { class: 'stack' });
      const showCustom = () => cbox.replaceChildren(...custom.map((c, i) => h('div', { class: 'row' }, h('input', { class: 'in1', 'aria-label': 'Field name', placeholder: 'Name', value: c.label, style: 'max-width:38%', oninput: e => { c.label = e.target.value; } }), h('input', { class: 'in1', 'aria-label': 'Value', placeholder: 'Value', value: c.value, oninput: e => { c.value = e.target.value; } }), iconBtn('close', 'Remove this field', () => { custom.splice(i, 1); showCustom(); keep(); }))), btn('Add your own field', () => { custom.push({ label: '', value: '' }); showCustom(); cbox.querySelectorAll('input')[custom.length * 2 - 2].focus(); }, 'sm', 'add')); showCustom();
      let cards = (v.cards || []).map(c => ({ ...c })); const kbox = h('div', { class: 'stack' }); const showCards = () => kbox.replaceChildren(...cards.map((c, i) => h('div', { class: 'row' }, h('input', { class: 'in1', 'aria-label': 'Card title', placeholder: 'Title', value: c.title, style: 'max-width:38%', oninput: e => { c.title = e.target.value; } }), h('input', { class: 'in1', 'aria-label': 'Card text', placeholder: 'What to remember', value: c.text, oninput: e => { c.text = e.target.value; } }), iconBtn('close', 'Remove this card', () => { cards.splice(i, 1); showCards(); keep(); }))), btn('Add a quick card', () => { cards.push({ title: '', text: '' }); showCards(); }, 'sm', 'add')); showCards();
      parts.push(h('div', { class: 'two' }, short.slice(0, 8).map(make), pick?.length > 0 && field(k.parent[1], inp('parent', select(v.parent || '', [['', 'Nowhere set'], ...pick.map(p => [p.id, D.pathOf(p.id)]).sort((a, b) => a[1].localeCompare(b[1]))]))), belongs && field('Belongs to', belongs)));
      const extra = [...short.slice(8), ...long.slice(kind === 'project' ? 1 : 0)]; if (kind === 'project') parts.push(make(long[0])); parts.push(field(kind === 'project' ? 'Description' : 'Notes', inp('notes', h('textarea', { rows: 5, value: v.notes || '' }))));
      const lazy = list => h('div', { class: 'stack' }, h('div', { class: 'two' }, list.map(make))); if (extra.length) { const m = lazy(extra); parts.push(fold('more-' + kind, extra.some(f => v.fields?.[f.k]), h('h2', { class: 'grow' }, 'More details'), () => m)); } if (k.more) { const m = lazy(k.more); parts.push(fold('claim', k.more.some(f => v.fields?.[f.k]), h('h2', { class: 'grow' }, 'Insurance claim'), () => m)); }
      if (kind === 'equipment') parts.push(h('h2', {}, 'Quick cards'), h('p', { class: 'dim small' }, 'Short things you keep forgetting, shown at the top of the page.'), kbox); parts.push(h('h2', {}, 'Your own fields'), cbox);
      reads.push(o => { o.fields = { ...v.fields }; for (const [n, el] of Object.entries(F)) o.fields[n] = el.value; o.custom = custom; o.cards = cards; if (!pick?.length) o.parent = v.parent || ''; });
    }
    read = () => { const o = {}; reads.forEach(r => r(o)); return o; };
    const err = h('p', { class: 'bad', role: 'alert' }), save = h('button', { class: 'btn main' }, 'Save');
    return h('form', { class: 'form', style: kind === 'note' ? 'max-width:none' : null, oninput: () => keep(), onchange: () => keep(), onsubmit: async e => {
      e.preventDefault(); if (save.disabled) return; save.disabled = true; err.textContent = ''; const data = read();
      const send = () => isNew ? change('POST', 'items', { kind, ...data, basedOn: q.get('basedOn') || undefined }) : change('PUT', 'items/' + it.id, { ...it, ...data, links: S.items.get(it.id)?.links || data.links, revision: rev });
      try {
        let r; try { r = await send(); } catch (x) {
          if (x.status !== 409) throw x; await D.load(); const now = S.items.get(it.id); if (!now) throw new D.ApiError('This was deleted somewhere else. Your text is still here, so you can copy it.', 409, {});
          const mine = await dialog('This changed somewhere else', close => h('div', { class: 'stack' }, h('p', {}, `“${now.title}” was saved from another window or device while you were editing.` + (kind === 'note' ? ' If you keep yours, theirs stays under Earlier versions.' : ' If you keep yours, it replaces theirs.')), h('div', { class: 'end' }, btn('Use theirs', () => close(false)), btn('Keep mine', () => close(true), 'main'))));
          if (mine === undefined) { save.disabled = false; return; } if (!mine) { r = now; } else { rev = now.revision; it = now; r = await send(); }
        }
        saved = true; drafts.drop(key); leave = null; toast('Saved.'); history.replaceState(null, '', isNew && link && S.items.get(link)?.kind === 'project' ? '#/i/' + link : '#/i/' + r.id); draw();
      } catch (x) { err.textContent = x.message; save.disabled = false; err.scrollIntoView({ block: 'nearest' }); }
    } }, parts, h('div', { class: 'savebar' }, save, btn('Cancel', async () => { if (touched && !await ask('Drop your changes?', 'What you typed here will be lost.', 'Drop them', true)) return; saved = true; drafts.drop(key); leave = null; if (history.length > 1) history.back(); else go('#/'); })), err);
  };
  let timer; const keep = () => { touched = true; clearTimeout(timer); timer = setTimeout(() => { if (!saved) drafts.set(key, { rev, data: read() }); }, 400); };
  leave = () => { clearTimeout(timer); if (touched && !saved) { drafts.set(key, { rev, data: read() }); toast('Your changes were kept as a draft.', 'Go back', () => go(it ? '#/edit/' + it.id : '#/new/' + kind)); } };
  holder.append(build(from)); const d = drafts.get(key); let offer = null;
  if (d) offer = h('div', { class: 'remind', style: 'position:static' }, h('span', { class: 'grow' }, 'You have unsaved changes from earlier.'), btn('Use them', () => { offer.remove(); rev = d.rev ?? rev; touched = true; holder.replaceChildren(build({ ...from, ...d.data, links: d.data.links?.length ? d.data.links : from.links })); }, 'sm main'), btn('Throw away', () => { drafts.drop(key); offer.remove(); }, 'sm'));
  return h('div', {}, top(isNew ? `New ${k.one.toLowerCase()}` : 'Edit ' + k.one.toLowerCase(), true), offer, holder);
}
function editorTools(t, addFile) {
  const wrap = (a, b = a) => { const s = t.selectionStart, e = t.selectionEnd, x = t.value.slice(s, e); t.setRangeText(a + x + b, s, e, 'end'); if (!x) t.setSelectionRange(s + a.length, s + a.length); t.focus(); t.dispatchEvent(new Event('input', { bubbles: true })); };
  const line = p => { const s = t.value.lastIndexOf('\n', t.selectionStart - 1) + 1; let e = t.value.indexOf('\n', t.selectionEnd); if (e < 0) e = t.value.length; t.setRangeText(t.value.slice(s, e).split('\n').map((l, i) => typeof p === 'function' ? p(i) + l : l.startsWith(p) ? l.slice(p.length) : p + l).join('\n'), s, e, 'end'); t.focus(); t.dispatchEvent(new Event('input', { bubbles: true })); };
  const b = (label, title, fn) => h('button', { type: 'button', title, 'aria-label': title, onclick: fn }, label); const view = h('div', { class: 'preview', hidden: true });
  const eye = b('Preview', 'Preview', () => { const on = view.hidden; view.hidden = !on; t.hidden = on; eye.classList.toggle('on', on); eye.textContent = on ? 'Write' : 'Preview'; if (on) view.replaceChildren(markdown(t.value)); });
  t.addEventListener('keydown', e => { if ((e.ctrlKey || e.metaKey) && 'bi'.includes(e.key)) { e.preventDefault(); wrap(e.key === 'b' ? '**' : '*'); } });
  return h('div', {}, h('div', { class: 'tools', role: 'toolbar', 'aria-label': 'Formatting' }, b(h('b', {}, 'B'), 'Bold', () => wrap('**')), b(h('i', {}, 'I'), 'Italic', () => wrap('*')), b('H', 'Heading', () => line('## ')), b('• List', 'List', () => line('- ')), b('1.', 'Numbered list', () => line(i => `${i + 1}. `)), b(icon('checklist', 's'), 'Checklist', () => line('- [ ] ')), b('“ ”', 'Quote', () => line('> ')), b('</>', 'Code', () => { const x = t.value.slice(t.selectionStart, t.selectionEnd); x.includes('\n') ? wrap('```\n', '\n```') : wrap('`'); }),
    b(icon('link', 's'), 'Link to something in EverKit', async () => { const s = t.selectionStart, e = t.selectionEnd, id = await pickItem('Link to'); if (!id) return; const x = S.items.get(id) || D.kitOf(id); t.setRangeText(`[${(t.value.slice(s, e) || x.title).replace(/[[\]]/g, '')}](everkit://item/${id})`, s, e, 'end'); t.focus(); t.dispatchEvent(new Event('input', { bubbles: true })); }), b(icon('attach_file', 's'), 'Add photos or files', addFile), h('span', { class: 'grow' }), eye), h('label', {}, t), view);
}

// ---- Add something new ----
async function addNew() {
  const here = /^#\/i\/([\w-]+)$/.exec(location.hash)?.[1]; const p = S.items.get(here)?.kind === 'project' ? here : null; const q = p ? '?link=' + p : '';
  const pick = await dialog('What do you want to add?', close => h('div', { class: 'stack' }, p && h('p', { class: 'dim' }, `It will belong to ${S.items.get(p).title}.`), h('div', { class: 'tiles' }, [['note', 'Note', 'note_add'], ['task', 'To-do', 'add_task'], ['project', 'Project', 'assignment'], ['files', 'Photos or files', 'image'], ['cost', 'Cost', 'payments'], ['log', 'Log entry', 'history'], ['article', 'Knowledge article', 'lightbulb'], ['equipment', 'Equipment', 'handyman'], ['item', 'Item', 'inventory_2'], ['place', 'Location', 'place'], ['device', 'Network device', 'lan']].map(([k, l, i]) => h('button', { type: 'button', class: 'tile', onclick: () => close(k) }, icon(i), l)))));
  if (!pick) return; const chosen = async () => p || (projects().length ? pickItem('Which project?', { kinds: ['project'] }) : (toast('Start a project first.'), null));
  if (pick === 'cost' || pick === 'log') { const id = await chosen(); if (id) addLog(S.items.get(id), pick === 'cost' ? 'cost' : 'note'); }
  else if (pick === 'files') pickFiles('', async fs => { const got = await upload(fs); if (!got.length) return; if (p) after(() => patch(S.items.get(p), { attachments: [...(S.items.get(p).attachments || []), ...got] })); else go('#/new/note?title=' + encodeURIComponent(fileName(got[0]).replace(/\.\w+$/, '')) + '&files=' + encodeURIComponent(JSON.stringify(got))); });
  else if (pick === 'article') go('#/new/note' + (q || '?') + (q ? '&' : '') + 'folder=Knowledge'); else if (pick === 'project') go('#/new/project' + (p ? '?parent=' + p : '')); else go('#/new/' + pick + q);
}

// ---- Knowledge ----
function knowledgePage() {
  const mine = live('note').filter(isKnowledge).sort(byTitle), guides = S.kit.filter(k => k.kind === 'guide'), arts = S.kit.filter(k => k.kind === 'article'); const packs = [...new Set(arts.map(a => a.pack))].sort(); const info = { 'Storage and backup': ['backup', 'RAID, file systems and safe copies'], Networking: ['lan', 'Addresses, ports and DNS'], Electronics: ['lightbulb', "Ohm's law, resistors and LEDs"], Connectors: ['link', 'Which pin does what'], Workshop: ['handyman', 'Threads and materials'], Commands: ['info', 'Commands worth keeping at hand'] };
  const sec = (key, open, ic, title, sub, l) => fold('k-' + key, open, h('span', { class: 'row grow' }, h('span', { class: 'badge' }, icon(ic)), h('span', { class: 'grow' }, h('h3', {}, title), h('div', { class: 'dim small' }, `${sub} (${l.length})`))), () => h('div', { class: 'list' }, l.map(x => li(x, x.about || excerpt(x), x.formulas?.length > 0 && h('span', { class: 'chip' }, 'Calculator'))), !l.length && none('None yet.')));
  return h('div', { class: 'stack' }, top('Knowledge', false, btn('New article', () => go('#/new/note?folder=Knowledge'), 'main', 'add')), searchBox(), sec('mine', true, 'lightbulb', 'My articles', 'What you have written down to keep', mine), sec('guides', false, 'help', 'Troubleshooting guides', 'Find a fault one question at a time', guides), h('h2', {}, 'Built-in articles'), packs.map(p => sec(p, false, info[p]?.[0] || 'menu_book', p, info[p]?.[1] || 'Articles', arts.filter(a => a.pack === p))));
}
const show = n => { const r = Number(n.toPrecision(6)); return Math.abs(r) >= 1e15 || r && Math.abs(r) < 1e-6 ? r.toExponential() : r.toLocaleString('en-AU', { maximumFractionDigits: 10 }); };
function calculator(f) {
  const out = h('p', { style: 'font-size:20px;font-weight:500', role: 'status' }); const ins = f.variables.map(v => h('input', { inputmode: 'decimal', placeholder: 'For example ' + f.example[v.symbol] }));
  const run = () => { const vals = {}; for (const [i, v] of f.variables.entries()) { const s = ins[i].value.trim().replace(/,/g, ''); if (!s) { out.textContent = ''; return; } const x = Number(s); const bad = !Number.isFinite(x) ? 'is not a number' : v.min != null && x < v.min ? `cannot be less than ${v.min}` : v.max != null && x > v.max ? `cannot be more than ${v.max}` : v.whole && x % 1 ? 'has to be a whole number' : ''; if (bad) { out.textContent = `${v.name} ${bad}.`; return; } vals[v.symbol] = x; } const r = solve(f.expression, vals); out.textContent = Number.isFinite(r) ? `${f.result}: ${show(r)} ${f.unit}` : 'That cannot be worked out. Check for a zero.'; };
  ins.forEach(i => i.addEventListener('input', run)); return h('section', { class: 'card stack' }, h('h2', {}, f.title), h('div', { class: 'two' }, f.variables.map((v, i) => field(`${v.name}${v.unit ? ` (${v.unit})` : ''}`, ins[i]))), out);
}
function kitPage(id) {
  const a = D.kitOf(id); if (!a) return h('div', {}, top('Not here', '#/knowledge')); const used = linked(id); const linkBtn = btn('Link', () => linkTo(id), 'sm', 'link');
  const side = h('div', { class: 'stack' }, h('section', { class: 'card stack' }, head('Linked to', linkBtn), used.length ? h('div', { class: 'list' }, used.map(x => li(x, subOf(x), unlinkBtn(id, x)))) : none('Link this to a project that needs it.')), a.see?.length > 0 && h('section', { class: 'card stack' }, h('h2', {}, 'See also'), h('div', { class: 'list' }, a.see.map(D.kitOf).filter(Boolean).map(x => li(x, x.about)))), h('section', { class: 'card stack small' }, h('h2', {}, 'Sources'), a.sources.map(s => h('p', {}, h('a', { href: s.url, target: '_blank', rel: 'noopener noreferrer' }, s.title), h('span', { class: 'dim' }, `, ${s.by}`)))));
  const copy = () => attempt(async () => { const f = a.formulas.length ? '\n\n## Formulas\n' + a.formulas.map(x => `- ${x.title}: \`${x.expression}\` (${x.unit})\n`).join('') : ''; const r = await change('POST', 'items', { kind: 'note', title: a.title, folder: 'Knowledge', body: a.body + f + '\n\n## Sources\n' + a.sources.map(s => `- [${s.title}](${s.url}), ${s.by}, read ${s.seen}\n`).join(''), basedOn: `${a.id}@${a.revision}`, tags: [] }); go('#/i/' + r.id); toast('This copy is yours to change.'); });
  return h('div', { class: 'stack' }, top(h('div', {}, h('h1', {}, a.title), h('div', { class: 'dim small' }, a.about)), '#/knowledge', a.kind === 'article' && btn('Make my own copy', copy, 'sm')), h('div', { class: 'cols' }, h('div', { class: 'stack' }, a.kind === 'guide' ? guide(a) : [h('article', { class: 'card stack' }, a.applies && h('p', { class: 'dim small' }, 'Applies to: ' + a.applies), markdown(a.body)), a.formulas.map(calculator)]), side));
}
function guide(g) {
  const box = h('section', { class: 'card stack' }); const step = path => { const s = g.steps[path.at(-1)], ans = Object.entries(s.answers || {}); box.replaceChildren(h('h3', {}, s.text), s.why ? h('p', { class: 'dim' }, s.why) : '', h('div', { class: 'stack' }, ans.map(([t, n]) => btn(t, () => step([...path, n])))), h('div', { class: 'row' }, path.length > 1 ? btn('Back a step', () => step(path.slice(0, -1)), 'sm') : '', path.length > 1 ? btn('Start again', () => step([g.start]), 'sm') : '')); }; step([g.start]); return box;
}

// ---- Trash, settings, more ----
function trashPage() {
  const l = [...S.items.values()].filter(x => x.trashed).sort((a, b) => b.trashed.localeCompare(a.trashed));
  return h('div', { class: 'stack' }, top('Trash', false, l.length > 0 && btn('Empty Trash', async () => { if (await ask('Empty Trash?', `${plural(l.length, 'thing')} will be deleted for good. Only a backup could bring them back.`, 'Delete for good', true)) after(async () => { await api('DELETE', 'trash'); await D.load(); return true; }); }, 'risk')),
    l.length ? h('div', { class: 'list' }, l.map(x => h('div', { class: 'row wrap li' }, h('span', { class: 'badge' }, icon(kindOf(x).icon)), h('div', { class: 'grow' }, h('div', { class: 't' }, x.title), h('div', { class: 'dim small' }, `${kindOf(x).one}, deleted ${D.when(x.trashed)}`)), btn('Restore', () => after(() => change('POST', `items/${x.id}/restore`, {})), 'sm'), iconBtn('delete', `Delete ${x.title} for good`, async () => { if (await ask('Delete for good?', `“${x.title}” will be gone. Only a backup could bring it back.`, 'Delete for good', true)) after(async () => { await api('DELETE', `items/${x.id}/forever`); await D.load(); return true; }); })))) : none('Trash is empty. Things you delete wait here until you empty it.'));
}
/** Phones that may sync with this server, and the backups they sent. */
function phonesCard() {
  const box = h('div', { class: 'stack' }, h('p', { class: 'dim' }, 'Loading…')); let had = null, timer;
  const show = async code => {
    const r = await attempt(() => api('GET', 'phones')); if (!r) return;
    if (code && had !== null && r.phones.length > had) { code = null; toast('The phone is connected.'); }
    had = r.phones.length; clearTimeout(timer); if (code && r.waiting) timer = setTimeout(() => box.isConnected && show(code), 3000); else code = null;
    const line = (t, sub, ...b) => h('div', { class: 'row wrap' }, h('div', { class: 'grow' }, h('div', {}, t), h('div', { class: 'dim small' }, sub)), b);
    box.replaceChildren(
      code ? h('div', { class: 'stack', role: 'status' }, h('p', {}, 'In EverKit on the phone, open Vault, then Server, and type:'), h('p', {}, 'Address: ', h('strong', {}, location.origin)), h('p', {}, 'Code: ', h('strong', { style: 'font-size:1.6em;letter-spacing:.08em' }, code)), h('p', { class: 'dim' }, 'The code works once, for 15 minutes. To sync away from home, use the address this server has in Tailscale.')) : '',
      ...r.phones.map(p => line(p.name, `Connected ${D.when(p.created)}. Last used ${D.when(p.seen)}.`, btn('Cancel its access', async () => { if (await ask('Cancel access for ' + p.name + '?', 'It can no longer sync or open archived projects until you connect it again. Nothing is deleted, here or on the phone.', 'Cancel its access', true)) { await attempt(() => api('DELETE', 'phones/' + p.id)); show(); } }, 'sm'))),
      r.phones.length ? '' : none('No phone is connected yet.'),
      r.backups.length ? h('h3', {}, 'Backups from phones') : '',
      ...r.backups.map(b => line(D.when(b.at), `${b.phone}, ${size(b.size)}. Opens only with its passphrase.`, h('a', { class: 'btn sm', href: '/api/phone-backups/' + b.id, download: b.name }, 'Download'), iconBtn('delete', 'Delete this phone backup', async () => { if (await ask('Delete this phone backup?', `${b.phone}, ${D.when(b.at)}`, 'Delete', true)) { await attempt(() => api('DELETE', 'phone-backups/' + b.id)); show(); } }))));
  };
  show();
  return h('section', { class: 'card stack' }, head('Phones', btn('Connect a phone', async () => { const r = await attempt(() => api('POST', 'phones', {})); if (r) show(r.code); }, 'sm')), h('p', { class: 'dim' }, 'The phone app sends the projects you choose, and brings your changes back. Backups from phones stay until you delete them.'), box);
}
function settingsPage() {
  const list = h('div', { class: 'stack' }, h('p', { class: 'dim' }, 'Loading…')); let theme = document.documentElement.dataset.theme || 'auto';
  const restored = r => { drafts && toast(`Restored ${plural(r.files, 'file')}. What was here before is saved as ${r.safety}.`); };
  const restore = async (name, run) => { if (!await ask('Restore this backup?', `Everything now in EverKit is replaced by ${name}. A backup of the current state is made first.`, 'Restore', true)) return; toast('Restoring. Keep this page open.'); after(async () => { const r = await run(); await D.load(); restored(r); return true; }); };
  const showList = async () => { const r = await attempt(() => api('GET', 'backups')); if (!r) return; const label = n => n.startsWith('auto-') ? 'Automatic' : n.startsWith('before-') ? 'Made before a restore' : 'Made by you';
    list.replaceChildren(r.autoError ? h('p', { class: 'bad' }, 'The last automatic backup failed: ' + r.autoError) : '', ...r.list.map(b => h('div', { class: 'row wrap' }, h('div', { class: 'grow' }, h('div', {}, D.when(b.at)), h('div', { class: 'dim small' }, `${label(b.name)}, ${size(b.size)}`)), h('a', { class: 'btn sm', href: '/api/backups/' + b.name, download: b.name }, 'Download'), btn('Restore', () => restore('the backup from ' + D.when(b.at), () => api('POST', `backups/${b.name}/restore`, {})), 'sm'), iconBtn('delete', 'Delete this backup', async () => { if (await ask('Delete this backup?', D.when(b.at), 'Delete', true)) { await attempt(() => api('DELETE', 'backups/' + b.name)); showList(); } }))), r.list.length ? '' : none('No backups yet. The first automatic one is made about a minute after the server starts.')); };
  showList(); const old = h('input', { type: 'password', autocomplete: 'current-password', required: true }), fresh = h('input', { type: 'password', autocomplete: 'new-password', required: true, minlength: 8 });
  const notify = !('Notification' in window) || !window.isSecureContext ? h('p', {}, 'This page is not on a secure (https) address, so the browser does not allow pop-up notifications. Reminders still appear at the top of EverKit while it is open.') : Notification.permission === 'granted' ? h('p', {}, 'On. They appear while EverKit is open in a tab.') : Notification.permission === 'denied' ? h('p', {}, 'Blocked in your browser\'s settings for this site.') : h('div', {}, btn('Turn on notifications', async () => { await Notification.requestPermission(); draw(); }));
  return h('div', { class: 'stack', style: 'max-width:820px' }, top('Backup and settings'),
    S.problems.length > 0 && h('section', { class: 'card stack' }, h('h2', { class: 'bad' }, 'Files left alone'), S.problems.slice(0, 50).map(p => h('p', { class: 'small' }, p))),
    h('section', { class: 'card stack' }, head('Backups', btn('Back up now', async e => { const b = e.currentTarget; b.disabled = true; const r = await attempt(() => api('POST', 'backups', {})); b.disabled = false; if (r) { toast('Backup made and checked.'); showList(); } }, 'main sm', 'backup')), h('p', { class: 'dim' }, 'EverKit makes one a day when something has changed, and keeps the last 7. They sit on the same server as your data, so download one now and then to keep somewhere else.'), list, h('div', {}, btn('Restore from a file', () => pickFiles('.zip', ([f]) => restore(f.name, () => api('POST', 'backups/upload', f, true)))))),
    phonesCard(),
    h('section', { class: 'card stack' }, h('h2', {}, 'Theme'), chips([['auto', 'Same as my device'], ['light', 'Light'], ['dark', 'Dark']], theme, t => { try { if (t === 'auto') { localStorage.removeItem('theme'); delete document.documentElement.dataset.theme; } else { localStorage.setItem('theme', t); document.documentElement.dataset.theme = t; } } catch { document.documentElement.dataset.theme = t; } draw(); })),
    h('section', { class: 'card stack' }, h('h2', {}, 'Reminder notifications'), notify),
    h('section', { class: 'card stack' }, h('h2', {}, 'Data folder'), h('p', { class: 'dim' }, 'If you change files in the folder yourself, have EverKit read them again. Unused files are attachments that nothing points to any more.'), h('div', { class: 'row wrap' }, btn('Read the folder again', () => after(async () => { D.take(await api('POST', 'rescan', {})); toast('Done.'); return true; })), btn('Clear unused files', async () => { const u = await attempt(() => api('GET', 'unused')); if (!u) return; if (!u.length) return toast('There are no unused files.'); if (await ask('Delete unused files?', `${plural(u.length, 'file')}, ${size(u.reduce((n, x) => n + x.size, 0))}: ${u.slice(0, 8).map(x => fileName(x.path)).join(', ')}${u.length > 8 ? '…' : ''}. A draft you have not saved could still need a file you just added.`, 'Delete', true)) { await attempt(() => api('DELETE', 'unused', { paths: u.map(x => x.path) })); toast('Done.'); } }))),
    h('section', { class: 'card stack' }, h('h2', {}, 'Password'), h('form', { class: 'form', onsubmit: async e => { e.preventDefault(); if (await attempt(() => api('POST', 'password', { old: old.value, password: fresh.value }))) { old.value = fresh.value = ''; toast('Password changed. Other devices are signed out.'); } } }, h('div', { class: 'two' }, field('Current password', old), field('New password, 8 characters or more', fresh)), h('div', { class: 'row' }, h('button', { class: 'btn' }, 'Change password'), btn('Sign out', async () => { await attempt(() => api('POST', 'logout', {})); location.reload(); })))), h('p', { class: 'dim small' }, 'EverKit Web 1.1.1'));
}
const morePage = () => h('div', { class: 'stack' }, top('More'), h('div', { class: 'list' }, NAV.filter(n => n && ABOUT[n[0]]).map(([r, l, i]) => h('a', { class: 'li', href: '#/' + r }, h('span', { class: 'badge' }, icon(i)), h('span', { class: 'grow' }, h('div', { class: 't' }, l), h('div', { class: 'dim small' }, ABOUT[r]))))));

// ---- Reminders ----
const seen = () => { try { return JSON.parse(localStorage.getItem('reminded')) || {}; } catch { return {}; } };
function remindNow() {
  const now = new Date(), s = seen(), stamp = D.iso(now) + 'T' + now.toTimeString().slice(0, 5); const due = live('task').filter(t => !t.done && t.due && t.remind && `${t.due}T${t.remind}` <= stamp && t.due >= addDays(D.iso(now), -1) && s[t.id] !== `${t.due}T${t.remind}`);
  const bar = document.getElementById('reminders'); if (!bar) return; const mark = t => { const m = seen(); m[t.id] = `${t.due}T${t.remind}`; for (const k of Object.keys(m)) if (!S.items.has(k)) delete m[k]; try { localStorage.setItem('reminded', JSON.stringify(m)); } catch { /* fine */ } };
  bar.replaceChildren(...due.map(t => h('div', { class: 'remind', role: 'alert' }, icon('event'), h('b', { class: 'grow' }, t.title, h('span', { class: 'small', style: 'font-weight:400' }, ` ${day(t.due)}, ${D.clock(t.remind)}`)), btn('Done', () => { mark(t); after(() => change('POST', `items/${t.id}/tick`, { today: today() })); }, 'sm'), btn('OK', () => { mark(t); remindNow(); }, 'sm'))));
  document.title = (due.length ? `(${due.length}) ` : '') + 'EverKit';
  if ('Notification' in window && Notification.permission === 'granted') for (const t of due) { const k = t.id + t.due + t.remind; if (told.has(k)) continue; told.add(k); try { new Notification(t.title, { body: 'EverKit reminder, ' + D.clock(t.remind), icon: '/icon.svg', tag: k }); } catch { /* some phones refuse */ } }
}
const told = new Set();

// ---- Frame and routes ----
const PAGES = { '': home, projects: projectsPage, todos: todosPage, notes: notesPage, calendar: calendarPage, knowledge: knowledgePage, equipment: () => thingsPage('equipment'), inventory: () => thingsPage('item'), locations: () => thingsPage('place'), network: () => thingsPage('device'), trash: trashPage, settings: settingsPage, more: morePage, search: searchPage };
let lastHash = null;
function draw() {
  if (!document.querySelector('.shell')) return; const [path, query = ''] = location.hash.replace(/^#\/?/, '').split('?'), q = new URLSearchParams(query), [page, id] = path.split('/'); const same = lastHash === location.hash, y = scrollY; const inBoard = document.querySelector('.board')?.scrollLeft; const typed = document.getElementById('quick')?.value;
  if (leave) { const l = leave; leave = null; l(); }
  const x = S.items.get(id); const cur = page === 'i' || page === 'edit' ? x && (isKnowledge(x) ? 'knowledge' : KINDS[x.kind].route) : page === 'kit' ? 'knowledge' : page === 'new' ? KINDS[id]?.route : page; let view;
  try { view = page === 'i' ? itemPage(id) : page === 'kit' ? kitPage(id) : page === 'edit' ? x && !x.trashed ? editPage(x.kind, x, q) : itemPage(id) : page === 'new' && Object.hasOwn(KINDS, id) ? editPage(id, null, q) : (PAGES[page] || home)(q); } catch (e) { console.error(e); view = h('p', { class: 'card bad' }, 'This page could not be shown. Your data is safe on the server.'); }
  for (const a of document.querySelectorAll('[data-r]')) { const r = a.dataset.r, on = r === cur || r === 'more' && ABOUT[cur]; a.classList.toggle('on', !!on); on ? a.setAttribute('aria-current', 'page') : a.removeAttribute('aria-current'); }
  document.getElementById('view').replaceChildren(view); document.querySelector('.fab').hidden = page === 'edit' || page === 'new'; document.querySelector('.fab').style.display = page === 'edit' || page === 'new' ? 'none' : '';
  if (same) { scrollTo(0, y); const b = document.querySelector('.board'); if (b && inBoard) b.scrollLeft = inBoard; const qk = document.getElementById('quick'); if (qk && typed && document.activeElement !== qk) qk.value = quickSent === typed ? '' : typed; } else { scrollTo(0, 0); if (page === 'new' || page === 'edit') view.querySelector('[autofocus]')?.focus(); } quickSent = null; lastHash = location.hash; remindNow();
}
let quickSent = null; document.addEventListener('submit', () => { quickSent = document.getElementById('quick')?.value ?? null; }, true);
const navLink = ([r, l, i], cls) => h('a', { class: cls, href: '#/' + r, 'data-r': r }, cls ? icon(i) : h('span', {}, icon(i)), l);
function frame() {
  app.replaceChildren(h('div', { class: 'shell' }, h('nav', { class: 'side', 'aria-label': 'Main' }, h('a', { class: 'brand', href: '#/' }, h('img', { src: '/icon.svg', alt: '' }), 'EverKit'), NAV.map(n => n ? navLink(n, 'n') : h('hr'))), h('main', {}, h('div', { id: 'reminders' }), h('div', { id: 'view' }))), h('button', { type: 'button', class: 'fab', onclick: addNew }, icon('add'), 'Add something new'), h('nav', { class: 'bottom', 'aria-label': 'Main' }, [...NAV.slice(0, 4), ['more', 'More', 'apps']].map(n => navLink(n))));
}
function signIn(setup) {
  const p = h('input', { type: 'password', autofocus: true, required: true, minlength: setup ? 8 : null, autocomplete: setup ? 'new-password' : 'current-password' }), again = setup && h('input', { type: 'password', required: true, autocomplete: 'new-password' }), err = h('p', { class: 'bad', role: 'alert' }), b = h('button', { class: 'btn main' }, setup ? 'Save and start' : 'Sign in');
  app.replaceChildren(h('div', { class: 'login' }, h('form', { onsubmit: async e => { e.preventDefault(); err.textContent = ''; if (setup && p.value !== again.value) { err.textContent = 'The two passwords are different.'; return; } b.disabled = true; try { await api('POST', setup ? 'setup' : 'login', { password: p.value }); await start(); } catch (x) { err.textContent = x.message; b.disabled = false; } } }, h('img', { src: '/icon.svg', alt: '' }), h('h1', {}, setup ? 'Welcome to EverKit' : 'EverKit'), setup && h('p', { class: 'dim' }, 'Choose a password. Anyone who can open this address will need it.'), field('Password', p), again && field('Password again', again), err, b))); p.focus();
}
let running = false;
async function start() { const s = await api('GET', 'session'); if (!s.signedIn) return signIn(s.setup); await D.load(); frame(); running = true; lastHash = null; draw(); }
async function refresh() { if (!running) return; try { const v = await api('GET', 'version'); if (v.version !== S.version) { await D.load(); if (!leave && !document.querySelector('dialog') && !/^(INPUT|TEXTAREA|SELECT)$/.test(document.activeElement?.tagName)) draw(); } } catch { /* offline for now */ } remindNow(); }
addEventListener('hashchange', () => running && draw()); addEventListener('redraw', () => running && !leave && draw());
addEventListener('signedout', () => { if (running) { running = false; if (leave) { leave(); leave = null; } document.querySelectorAll('dialog').forEach(d => d.close()); signIn(false); } });
addEventListener('beforeunload', () => { if (leave) leave(); }); document.addEventListener('visibilitychange', () => { if (!document.hidden) refresh(); }); setInterval(refresh, 30e3);
start().catch(e => app.replaceChildren(h('div', { class: 'login' }, h('p', { class: 'bad' }, e.message), btn('Try again', () => location.reload()))));
