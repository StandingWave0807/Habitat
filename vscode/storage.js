'use strict';

const fs = require('node:fs/promises');
const { randomUUID } = require('node:crypto');
const path = require('node:path');
const c = require('./core');
const decoder = new TextDecoder('utf-8', { fatal: true });
const freshBook = () => ({ format: 'habitat.notes', version: 1, notes: [] });
const reject = () => { throw new Error('unsafe'); };
const check = (token) => { if (token?.isCancellationRequested) throw new Error('cancelled'); };

function relative(root, file) {
    const value = path.relative(root, file);
    if (path.isAbsolute(value) || value === '..' || value.startsWith('..' + path.sep)) reject();
    return value.split(path.sep).join('/');
}
async function checked(root, file, kind = 'source', optional = false) {
    if (kind === 'source' && !c.eligible(file)) reject();
    if (kind === 'folder' && file && !file.split('/').every(c.safePart)) reject();
    if (kind === 'book' && !['.habitat', '.habitat/atlas.json', '.habitat/project.hab', '.habitat/recovery.local.json'].includes(file)) reject();
    const parts = file ? file.split('/') : [];
    const base = await fs.realpath(root);
    let current = base;
    for (const [i, part] of parts.entries()) {
        current = path.join(current, part);
        let info;
        try { info = await fs.lstat(current); }
        catch (e) { if (optional && e.code === 'ENOENT') return null; throw e; }
        const directory = i < parts.length - 1 || kind === 'folder' || file === '.habitat';
        if (info.isSymbolicLink() || !(directory ? info.isDirectory() : info.isFile())) reject();
        if (!directory && info.size > (kind === 'book' ? 2000000 : 1000000)) reject();
    }
    if (path.relative(current, await fs.realpath(current)) !== '') reject();
    return current;
}
async function readSource(root, file) {
    const full = await checked(root, file);
    const meta = await fs.lstat(full);
    const raw = await fs.readFile(full);
    const after = await fs.lstat(full);
    if (after.isSymbolicLink() || meta.ino !== after.ino || meta.mtimeMs !== after.mtimeMs || raw.length !== after.size) reject();
    const text = c.normalize(decoder.decode(raw));
    if (text.length > 250000 || text.includes('\0')) reject();
    return { text, version: [after.ino, after.mtimeMs, after.size].join('/') };
}
async function readSidecar(root, name) {
    const real = await checked(root, '.habitat/' + name, 'book', true);
    if (!real) return null;
    const bytes = await fs.readFile(real);
    if (bytes.length > 2000000) throw new Error('book');
    return decoder.decode(bytes);
}
async function recovery(root) {
    try {
        const data=JSON.parse(await readSidecar(root,'recovery.local.json'));
        if (data?.format === 'habitat.recovery' && data.version === 1 && data.items &&
            typeof data.items === 'object' && !Array.isArray(data.items) && Object.keys(data.items).length <= c.maxNotes) return data.items;
    } catch { /* Optional hints must not prevent reading a valid book. */ }
    return {};
}
async function load(root) {
    let raw, book;
    try {
        raw = await readSidecar(root, 'project.hab');
        book = raw === null ? freshBook() : JSON.parse(raw);
        if (!c.validBook(book)) throw new Error();
    } catch { throw new Error('book'); }
    return { raw, book };
}
async function save(root, original, data, guard = () => true) {
    return withPrepared(root, original, data, guard, commit => commit(guard));
}
// Write and sync the candidate before touching an editor. A concurrent edit to
// the book must be checked again after any asynchronous work in apply().
async function withPrepared(root, original, data, guard, apply) {
    const text = JSON.stringify(data, null, 2) + '\n';
    if (!c.validBook(data) || Buffer.byteLength(text) > 2000000) throw new Error('capacity');
    if (!guard()) throw new Error('stale');
    const folder = path.join(root, '.habitat');
    try { await fs.mkdir(folder); } catch (e) { if (e.code !== 'EEXIST') throw e; }
    const real = await checked(root, '.habitat', 'book');
    const to = path.join(real, 'project.hab'), temp = path.join(real, 'notes-' + randomUUID() + '.tmp');
    const handle = await fs.open(temp, 'wx', 0o600);
    try {
        try { await handle.writeFile(text); await handle.sync(); } finally { await handle.close(); }
        if ((await readSidecar(root, 'project.hab')) !== original || !guard()) throw new Error('stale');
        return await apply(async current => {
            if ((await readSidecar(root, 'project.hab')) !== original || !current()) throw new Error('stale');
            if (original === null) await fs.link(temp, to);
            else await fs.rename(temp, to);
            return text;
        });
    } finally { await fs.unlink(temp).catch(() => {}); }
}
// Scan metadata and read one file at a time. Only the confirmed batch retains source text.
async function plan(root, scope, book, dirty, token) {
    check(token);
    if (typeof scope !== 'string' || scope && !scope.split('/').every(c.safePart)) reject();
    if (book.notes.length >= c.maxNotes) throw new Error('capacity');
    const files = [], parts = [], paths = [];
    let partial = false, skipped = 0, scanned = 0;
    async function visit(dir, depth) {
        check(token);
        if (depth > 20) { partial = true; return; }
        const base = await checked(root, dir, 'folder');
        const entries = await fs.readdir(base, { withFileTypes: true });
        for (const e of entries) {
            if (++scanned > 16000 || files.length >= 2000) { partial = true; return; }
            if (!c.safePart(e.name) || e.isSymbolicLink()) continue;
            const file = dir ? dir + '/' + e.name : e.name;
            if (e.isDirectory()) {
                try { await visit(file, depth + 1); } catch { check(token); partial = true; }
            } else if (e.isFile() && c.eligible(file)) files.push(file);
        }
    }
    const parent = scope ? await checked(root, scope.split('/').slice(0, -1).join('/'), 'folder') : root;
    if (scope && (await fs.lstat(path.join(parent, path.basename(scope)))).isFile()) {
        if (!c.eligible(scope)) reject();
        files.push(scope);
    } else await visit(scope, 0);
    for (const file of files.sort()) {
        check(token);
        if (dirty.has(file)) { skipped++; continue; }
        try {
            const { text, version } = await readSource(root, file);
            const fragments = c.divide(file, text, book.notes);
            if (fragments.length) paths.push(file);
            for (const fragment of fragments) parts.push({ ...fragment, version });
        } catch { skipped++; }
    }
    return { paths, skipped, partial, batches: c.batch(parts) };
}
async function snapshot(root, batch, dirty) {
    const files = new Map();
    for (const p of batch) {
        if (dirty.has(p.path) || files.has(p.path)) continue;
        try {
            const current = await readSource(root, p.path);
            if (current.version === p.version && c.digest(current.text) === p.hash) files.set(p.path, current.text);
        } catch { /* No longer readable or no longer eligible. */ }
    }
    return files;
}
async function fill(root, reviewed, baseline, host, token, lang, report) {
    let { book, raw } = baseline;
    for (const [i, group] of reviewed.batches.entries()) {
        check(token);
        if (book.notes.length >= c.maxNotes) { report.unsent = reviewed.batches.length - i; return; }
        if (await readSidecar(root, 'project.hab') !== raw || !host.ready()) throw new Error('stale');
        host.progress(i, reviewed.batches.length);
        const before = await snapshot(root, group, host.dirty());
        const sources = group.filter(p => before.has(p.path) && !host.dirty().has(p.path)).map(p => ({
            path: p.path, start: p.start, rows: before.get(p.path).split('\n').slice(p.start - 1, p.start - 1 + p.count)
        }));
        report.changed += group.length - sources.length;
        if (!sources.length) continue;
        check(token);
        report.turns++;
        const body = await host.ask(sources);
        check(token);
        const { notes, issues, firstIssue } = c.parse(body, sources, lang);
        if (firstIssue) report.firstIssue ??= firstIssue;
        report.rejected += issues.length;
        if (!notes.length) { report.empty++; continue; }
        const after = await snapshot(root, group, host.dirty());
        report.changed += sources.filter(s => !after.has(s.path)).length;
        const valid = [];
        for (const [file, text] of after) {
            const proposed = notes.filter(n => n.anchor.path === file);
            if (!proposed.length) continue;
            const index = c.sourceIndex(text), located = index.forSave(proposed, file);
            const present = index.notesFor(book.notes, file);
            report.rejected += proposed.length - located.length;
            for (const n of located) {
                if (present.some(old => c.crosses(old.anchor, n.anchor))) report.kept++;
                else valid.push(n);
            }
        }
        if (!valid.length) continue;
        check(token);
        const merged = c.merge(book, valid, { fillOnly: true });
        if (merged.saved) {
            const affected = new Set(valid.map(n => n.anchor.path));
            raw = await save(root, raw, merged.book, () => !token.isCancellationRequested && host.ready() &&
                ![...host.dirty()].some(f => affected.has(f)));
            book = merged.book;
            report.saved += merged.saved;
            host.refresh();
        }
        report.kept += merged.kept;
        if (merged.noRoom) report.noRoom = (report.noRoom || 0) + merged.noRoom;
    }
}
// Only the primary recorded anchor of a confirmed direct call. No transitive
// traversal, inferred edges, project scan or model request on a passive open.
async function directCalls(root, file, located) {
    if (!located.length) return [];
    try {
        const raw = await readSidecar(root, 'atlas.json');
        if (!raw) return [];
        const {nodes, edges} = JSON.parse(raw);
        if (!Array.isArray(nodes) || !Array.isArray(edges) || nodes.length > 500 || edges.length > 2000) return [];
        const digests = new Set(located.filter(n => n.anchor.path === file).map(n => n.anchor.digest));
        const local = new Map(), targets = new Map(), calls = new Map();
        for (const node of nodes) {
            if (node.note || node.state === 0 || !Array.isArray(node.anchors) || !node.anchors.length || typeof node.id !== 'string') continue;
            targets.set(node.id, node.anchors[0]);
            const owners = node.anchors.filter(a => a.path === file && digests.has(a.digest));
            if (owners.length) local.set(node.id, owners.map(a => a.digest));
        }
        for (const edge of edges) {
            if (edge.inferred !== false || edge.relation !== 'call' || !local.has(edge.from)) continue;
            const a = targets.get(edge.to);
            if (!a || a.path === file || !c.eligible(a.path) || !/^[a-f0-9]{64}$/.test(a.digest) ||
                !Number.isInteger(a.first) || !Number.isInteger(a.last) || a.first < 1 || a.last < a.first || a.last > 250001) continue;
            if (calls.size >= 4 && !calls.has(a)) continue;
            if (!calls.has(a)) calls.set(a, new Set());
            for (const owner of local.get(edge.from)) calls.get(a).add(owner);
        }
        return [...calls];
    } catch { return []; }
}
function testPath(file) {
    const name = file.slice(file.lastIndexOf('/') + 1);
    return /(?:^|\/)(?:tests?|__tests__|specs?|androidtest)\//i.test(file) ||
        /^(?:test_.*|.*[._-](?:test|spec))\.[^.]+$/i.test(name) ||
        /^(?:Test[A-Z].*|.*(?:Tests?|Spec|IT))\.[^.]+$/.test(name);
}
// Only a located note or its located parent can supply an explicit test link.
// The destination is checked against the editor buffer when the user opens it.
function relatedTests(nodes, anchor, located) {
    const sources = new Set(located.map(n => n.anchor).filter(a => a.path === anchor.path &&
        a.first <= anchor.first && a.last >= anchor.last && a.digest).map(a => a.digest));
    if (!sources.has(anchor.digest)) return [];
    const tests = new Map();
    for (const node of nodes) {
        if (node.note || node.state === 0 || !Array.isArray(node.anchors) ||
            !node.anchors.some(a => a.path === anchor.path && sources.has(a.digest))) continue;
        for (const a of node.anchors) {
            if (a.path === anchor.path || !c.eligible(a.path) || !testPath(a.path) ||
                !/^[a-f0-9]{64}$/.test(a.digest) || !Number.isInteger(a.first) || !Number.isInteger(a.last) ||
                a.first < 1 || a.last < a.first) continue;
            const id = a.path + '#' + a.digest;
            const title = typeof a.label === 'string' && a.label.trim() ? a.label.trim() : a.path;
            if (!tests.has(id)) tests.set(id, { title: title.slice(0, 100), anchor: a, test: true });
            if (tests.size === 8) return [...tests.values()];
        }
    }
    return [...tests.values()];
}
async function links(root, anchor, index, located) {
    try {
        const raw = await readSidecar(root, 'atlas.json');
        if (!raw) return [];
        const { nodes, edges } = JSON.parse(raw);
        if (!Array.isArray(nodes) || !Array.isArray(edges) || nodes.length > 500 || edges.length > 2000) return [];
        const tests = located ? relatedTests(nodes, anchor, located) : [];
        const targets = new Set(), local = new Set(), unique = new Set(), result = [];
        for (const node of nodes) {
            if (node.note || node.state === 0 || !Array.isArray(node.anchors) || !node.anchors.some(a => {
                if (a.path !== anchor.path) return false;
                const linked = index.locate(a);
                return linked && linked.first === anchor.first && linked.last <= anchor.last;
            })) continue;
            local.add(node.id);
            for (const e of edges) if (e.inferred === false && e.from === node.id) targets.add(e.to);
        }
        // Implementation links and test entries are separate groups, as in the JetBrains inlay.
        for (const node of [...nodes.filter(n => targets.has(n.id)), ...nodes.filter(n => local.has(n.id))]) {
            if (node.note || node.state === 0 || !Array.isArray(node.anchors)) continue;
            for (const a of node.anchors) {
                const label = a.label || node.title;
                if (typeof label !== 'string' || a.path === anchor.path || !c.eligible(a.path) || !/^[a-f0-9]{64}$/.test(a.digest) ||
                    unique.has(a.path) || !Number.isInteger(a.first) || !Number.isInteger(a.last) ||
                    a.first < 1 || a.last < a.first || a.last > 250001) continue;
                if (testPath(a.path)) continue;
                result.push({ title: label.slice(0, 100), anchor: a });
                unique.add(a.path);
                if (result.length === 3) return result.concat(tests);
            }
        }
        return result.concat(tests);
    } catch { return []; }
}
module.exports = { relative, checked, readSource, load, recovery, save, withPrepared, plan, fill, links, directCalls, freshBook, check };
