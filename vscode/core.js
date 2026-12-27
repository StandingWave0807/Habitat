'use strict';

// No editor or provider dependencies. Coordinates and signatures match ProjectNotes.java.
const { createHash } = require('node:crypto');
const path = require('node:path');
const fs = require('node:fs');
const conflict = require('./evidence');
const trail = require('./trail');
const shared = path.join(__dirname, 'habitat-writing.json');
const contract = require(fs.existsSync(shared) ? shared :
    path.join(__dirname, '../src/META-INF/habitat-writing.json'));
const { limits } = contract;
const maxNotes = 500;
const digest = text => createHash('sha256').update(text, 'utf8').digest('hex');
const normalize = text => text.replace(/^\uFEFF/, '').replace(/\r\n?/g, '\n');
const sig = n => digest(n.text + '\n' + n.logic.join('\n'));
const automatic = n => !n.translation && !n.comment && n.generated === sig(n);
const sourceTypes = new Set('java kt kts scala py pyi go rs c h cpp hpp cc cs swift js jsx ts tsx mjs vue rb php sh ps1 bat cmd sql html'.split(' '));
const ignored = new Set(('node_modules vendor venv env __pycache__ dist build out target generated coverage site-packages bin obj third_party pods ' +
    'external packages deps artifacts cache tmp-cache bower_components libs lib64 jdk jre __pypackages__').split(' '));
const sensitive = /(?:^|[./_-])(?:secrets?|credentials?|passwords?|private[-_]?keys?|tokens?|api[-_]?keys?)(?:[./_-]|$)/i;
const safePart = part => !!part && !part.startsWith('.') && part.trim() === part && !part.endsWith('.') &&
    !/^(?:con|prn|aux|nul|com\d|lpt\d)(?:\..*)?$/i.test(part) && !/[:\\\p{Cc}\p{Cf}]/u.test(part) && !ignored.has(part.toLowerCase());
function eligible(file) {
    if (typeof file !== 'string' || file.length > 1024 || !file.split('/').every(safePart) || sensitive.test(file)) return false;
    const leaf = file.toLowerCase().split('/').at(-1);
    return !/\.(min\.js|generated\.cs)$/.test(leaf) && leaf.includes('.') && sourceTypes.has(leaf.split('.').at(-1));
}
function rules(lang) {
    return [contract.style[lang], ...contract.instructions, 'Example only, one entry per line in source 1.',
        JSON.stringify(contract.exampleSource), JSON.stringify(contract.examples[lang])].join('\n');
}
function numbered(sources) {
    return sources.map((s, i) => ({ source: i + 1, path: s.path, lines: s.rows.map((v, n) => (n + 1) + ' ' + v) }));
}
const object = o => o && typeof o === 'object' && !Array.isArray(o);
const fields = (o, keys) => object(o) && Object.keys(o).length === keys.length && keys.every(k => Object.hasOwn(o, k));
const between = (i, lo, hi) => Number.isInteger(i) && i >= lo && i <= hi;
const codeLine = row => !!row?.trim() && !/^(?:[{}();,\s]+$|#|\/\/|\/\*|\*\s|\*\/|"""|'''|<!--)/.test(row.trim());
function nontrivial(text) {
    return text.split('\n').filter(codeLine).length >= 5 && /^\s*(?:if|elif|when|switch|case|for|while|try|except|catch|match)\b/m.test(text);
}
const padding = /^(?:你好|小伙伴|咱们|让我们|你可以把|想象一下|我们来看看|大家想一想|试想一下|猜猜|顾名思义|这里|这儿|不难看出|众所周知|简单来说|通俗地说|接下来|正在(?:构建|修改|编写)|这一步|接着|然后|最后(?![一两二三四五六七八九十的项行列页]| *[0-9])再?|先来|可以看到|换句话说|也就是说|说白了|举个例子|其实|注意看|好在|别忘了|这[段个](?:代码|函数|方法|类|模块)(?:用于|负责|主要|实现|定义|首先|通过|的作用))|拿到|看一下|看一眼|搞定|搞错|搞不清|就好了|就行了?|你会|你要|我们[把先来需会]|[啦喔哦嘛呗呀哟呢吧啊哈][，。！!~～…\s]*$|[!！~～]$|[\u{1F300}-\u{1FAFF}]/u;
const chat = /^(?:so|basically|here|then|now|next|first off|finally|notice|just|simply|you|we|let['’]s|imagine|as you can see|of course|great question|this (?:function|method|code) (?:simply|is responsible for))\b|\b(?:you(?:r|['’]ll)?|we['’]ll|voil[aà]|easy peasy|super easy|pretty much|go ahead)\b/i;
const boast = /所有测试(?:均|已|全部)?通过|已通过(?:所有|全部)?测试|绝对安全|百分之百可靠|保驾护航|完美解决|赋能业务|确保系统稳定|提高代码质量|便于后续维护|all tests (?:have )?passed|100% reliable|never fails/i;
const structure = /^(?:(?:定义|声明|创建|调用|执行|返回|初始化|遍历|导入|注册|设置)(?:了)?(?:一个|函数|方法|变量|类|参数|接口|对象|模块|常量|实例|字段|列表|返回值)?\s*)?[A-Za-z_$][\w.$]*(?:\((?:[^()]|\([^()]*\))*\))?(?:\s*(?:→|->|,|，|、|和)\s*[\w.$]+(?:\((?:[^()]|\([^()]*\))*\))?)*(?:函数|类|方法|接口|变量|模块|参数)?[。.!！]?$/;
const token = name => new RegExp('(?<![\\w$])' + name.replace(/[.$]/g, '\\$&') + '(?![\\w$])');
function branchIssue(text, row) {
    const m = row.trim().match(/^if\s+(\w+)\s+is\s+(not\s+)?None\s*:\s*(?:#.*)?$/);
    if (m && new RegExp('^(?:当|若|if\\s+|when\\s+)?\\s*' + m[1] + '\\s*' + (m[2] ? '(?:为|是|is)' : '(?:不为|不是|is\\s+not)') +
        '\\s*None(?:\\s*时\\s*[,，]?|[,，])\\s*(?:直接|立即|会|则|the function |it )?(?:返回|进入该分支|returns?\\b|enters?\\b)', 'i').test(text)) return 'condition';
    const flag = row.trim().match(/^if\s+(not\s+)?(\w+)\s*:\s*(?:#.*)?$/);
    if (flag && new RegExp('^(?:当|若|if\\s+)?\\s*' + flag[2] + '\\s*(?:为|是|is)\\s*' + (flag[1] ? '(?:真|true)' : '(?:假|false)') +
        '(?:\\s*时\\s*[,，]?|[,，])\\s*(?:读取|执行|进入|调用|reads?\\b|runs?\\b|calls?\\b)', 'i').test(text)) return 'condition';
    return null;
}
const comparison = /(?<![\w.])([a-zA-Z_$][\w$]*)\s*(>=|<=|==|!=|>|<|≥|≤)\s*(-?\d+(?:\.\d+)?)(?!\w|\.\w)/g;
const normalizeOp = op => op.replace('≥', '>=').replace('≤', '<=');
const comparisons = s => [...s.matchAll(comparison)].map(m => m[1] + normalizeOp(m[2]) + m[3]);
const negated = { '>=': '<', '>': '<=', '<=': '>', '<': '>=', '==': '!=', '!=': '==' };
const simpleReturn = /^return\s+[^;{}]+;$/;
// Same bounded proof as GuidePolicy.returnCondition. Keep jumps on the cited return.
function returnCondition(file, rows, at) {
    if (at < 1) return '';
    const row = rows[at].trim(), previous = rows[at - 1].trim();
    if (file.endsWith('.py') && row.startsWith('return ') && previous.startsWith('if ') && previous.endsWith(':') &&
        rows[at].indexOf(row) > rows[at - 1].indexOf(previous)) {
        const test = previous.slice(3, -1).trim();
        return test && test.match(comparison)?.[0] === test ? test : '';
    }
    if (!file.endsWith('.java') || !simpleReturn.test(row)) return '';
    const fallthrough = previous === '}', guard = fallthrough ? at - 3 : at - 1;
    if (guard < 0 || (fallthrough && (!guard || !simpleReturn.test(rows[at - 2].trim())))) return '';
    const test = rows[guard].trim().match(/^if\s*\(([^()]+)\)\s*\{$/)?.[1].trim();
    const match = test && test.matchAll(comparison).next().value;
    if (!match || match[0] !== test) return '';
    if (!fallthrough) return test;
    const args = rows[guard - 1].trim().match(/(?<![\w$])[\w$]+\s*\(([^()]*)\)\s*\{$/)?.[1].split(',');
    if (!args?.some(arg => arg.trim().match(/^(?:final\s+)?(?:byte|short|int|long|char)\s+([\w$]+)$/)?.[1] === match[1])) return '';
    return match[1] + negated[normalizeOp(match[2])] + match[3];
}
function issue(text, row, code, lang, main, condition = '') {
    if (!codeLine(row) || typeof text !== 'string' || !text.trim() || [...text].length > (main ? limits.maxSummary : limits.maxStep) ||
        [...text.trim()].length < (main ? (lang === 'en' ? 6 : 4) : 2) || /[\p{Cc}\p{Cf}\u2028\u2029\x60]|<<<|^(?:L\d+\b|#{1,6}\s|[-*•]\s|[①-⑨]|\d+[、)]\s*)/u.test(text)) return 'format';
    text = text.trim();
    const lower = text.toLowerCase();
    if (contract.informal[lang].some(word => lower.includes(word)) || padding.test(text) || boast.test(text) || structure.test(text) || /[?？]$|[\p{L}0-9]？/u.test(text) ||
        (lang === 'zh' ? !/\p{Script=Han}/u.test(text) : chat.test(text) || (text.match(/\b[A-Za-z]{2,}\b/g) || []).length < 2)) return 'style';
    for (const m of text.matchAll(/(?<![\w$])[A-Za-z_$][\w$]*(?:\.[A-Za-z_$][\w$]*)*/g)) {
        const name = m[0];
        if (name.length > 1 && (/[_.]/.test(name) || text[m.index + name.length] === '(') &&
            !/^(e\.g|i\.e)$/i.test(name) && !token(name).test(code)) return 'symbol';
    }
    const claims = comparisons(text);
    if (claims.length) {
        const supported = comparisons(condition ? row + '\n' + condition : row);
        if (claims.some(term => !supported.includes(term))) return 'condition';
    }
    const direct = row.trim().match(/^return\s+(None|null|\[\s*]|\{\s*})\s*;?$/);
    const claim = text.match(lang === 'zh'
        ? /(?:^|[，,。]|时)\s*(不会|不|从不|绝不)?(?:会|直接|立即)?返回(?:一个)?\s*(None|null|空列表|空字典|\[\]|\{\})(?=[，,。；;\s]|$)/
        : /(?:^|[, ]+)(?:(not|never|cannot|doesn['’]t|won['’]t)\s+)?(?:returns?|yields?)\s+(?:an? )?(None|null|empty list|empty dict(?:ionary)?|\[\]|\{\})(?=[.,;\s]|$)/i);
    if (direct && claim) {
        const mentioned = claim[2].replace(/空列表|empty list/i, '[]').replace(/空字典|empty dict(?:ionary)?/i, '{}');
        if ((direct[1].replace(/\s/g, '').toLowerCase() === mentioned.toLowerCase()) === !!claim[1]) return 'return';
    }
    if (branchIssue(text, row)) return 'condition';
    if (/^except\s+(?!BaseException)[\w.]+(?:\s+as\s+\w+)?\s*:$/.test(row.trim()) &&
        /^(?:this (?:handler|branch) )?(?:handles|catches) (?:all|every|any) exceptions?\b|^(?:此处|该分支|这里|该处理器)?(?:会|将)?(?:捕获|拦截|处理)(?:所有|全部|任意|一切)(?:类型的)?异常/i.test(text)) return 'exception';
    return null;
}
const crosses = (a, b) => a.path === b.path && (a.first === b.first || a.digest === b.digest ||
    (a.first < b.first ? b.first <= a.last && a.last < b.last : a.first <= b.last && b.last < a.last));
function parse(body, sources, lang) {
    if (!fields(body, ['notes']) || !Array.isArray(body.notes) || body.notes.length > limits.maxNotes) throw new Error('format');
    const notes = [], issues = [];
    let firstIssue;
    for (const raw of body.notes) {
        try {
            if (!fields(raw, ['source', 'first', 'last', 'line', 'text', 'steps']) || !between(raw.source, 1, sources.length) ||
                !Array.isArray(raw.steps) || raw.steps.length > limits.maxSteps) throw new Error('format');
            const src = sources[raw.source - 1], { first, last, steps } = raw;
            if (!eligible(src.path) || !between(first, 1, src.rows.length) || !between(last, first, src.rows.length) ||
                !codeLine(src.rows[first - 1]) || !src.rows[last - 1].trim()) throw new Error('range');
            const rows = src.rows.slice(first - 1, last), code = rows.join('\n');
            if (nontrivial(code) && new Set(steps.map(s => s?.line)).size < 2) throw new Error('branches');
            const evidence = [], seen = new Set();
            const check = (s, main) => {
                if (!main && !fields(s, ['line', 'text'])) throw new Error('format');
                if (!between(s.line, first, last)) throw new Error('range');
                const error = issue(s.text, src.rows[s.line - 1], code, lang, main, returnCondition(src.path, rows, s.line - first)) ||
                    conflict(s.text.trim(), src.path, rows, s.line - first);
                if (error) {
                    firstIssue ??= { code: error, file: src.path, line: src.start + s.line - 1 };
                    throw new Error(error);
                }
                if (s.line > first && src.rows[s.line - 1].trimStart().startsWith('return ') &&
                    branchIssue(s.text.trim(), src.rows[s.line - 2])) throw new Error('condition');
                const key = s.text.replace(/[\s\p{P}]+/gu, '');
                if (seen.has(key)) throw new Error('duplicate');
                seen.add(key);
                evidence.push(s.line - first + 1);
                return s.text.trim();
            };
            const anchor = { path: src.path, first: src.start + first - 1, last: src.start + last - 1, digest: digest(code) };
            const n = { anchor, text: check(raw, true), logic: steps.map(s => check(s, false)), evidence };
            if (notes.some(old => crosses(old.anchor, anchor) || (old.anchor.path === src.path && old.text === n.text))) throw new Error('duplicate');
            const pins = trail.capture(src.path, src.rows, first - 1, last - 1);
            if (pins) n.trail = pins;
            n.generated = sig(n);
            notes.push(n);
        } catch (e) { issues.push(e.message); }
    }
    return { notes, issues, firstIssue };
}
function validBook(book) {
    const plain = (s, max) => typeof s === 'string' && s.trim() && s.length <= max && !/[\p{Cc}]/u.test(s);
    const body = n => object(n) && plain(n.text, 2400) && Array.isArray(n.logic) && n.logic.length <= 5 && n.logic.every(t => plain(t, 180));
    return object(book) && book.format === 'habitat.notes' && book.version === 1 && Array.isArray(book.notes) && book.notes.length <= maxNotes &&
        (!book.embedded || (Array.isArray(book.embedded) && book.embedded.length <= 2000)) &&
        book.notes.every(n => {
            if (!body(n) || (n.translation && !body(n.translation))) return false;
            const a = n.anchor;
            return object(a) && eligible(a.path) && between(a.first, 1, 250001) && between(a.last, a.first, 250001) &&
                /^[a-f0-9]{64}$/.test(a.digest) && (!a.label || plain(a.label, 180));
        });
}
function view(note, literal) {
    const b = (literal && note.translation) || note;
    const span = note.anchor.last - note.anchor.first + 1;
    const evidence = Array.isArray(b.evidence) && b.evidence.length === b.logic.length + 1 &&
        b.evidence.every(i => between(i, 1, span)) ? b.evidence.map(i => note.anchor.first + i - 1) : [];
    return { text: b.text, logic: b.logic, evidence, anchor: note.anchor };
}
// Recompute warnings on the open editor text. Reading never changes the book.
function review(local, located, rows) {
    const updated = new Map(located.map(n => [n.anchor.digest, n.anchor]));
    const anchors = local.filter(automatic).map(n => n.anchor);
    const inside = (a, b) => !!(a && b && a.first > b.first && a.last <= b.last);
    const changed = new Set();
    for (const child of anchors) {
        const current = updated.get(child.digest);
        if (current && anchors.some(outer => inside(child, outer) !== inside(current, updated.get(outer.digest))))
            changed.add(child.digest);
    }
    const checks = new Map(), conditions = new Map();
    for (const note of located) {
        const a = note.anchor;
        if (changed.has(a.digest) || a.last > rows.length) continue;
        if (trail.valid(note.trail, a.last - a.first + 1) && note.trail.guard &&
            note.trail.guard !== trail.control(a.path, rows, a.first - 1)) {
            conditions.set(a.digest, trail.controlLine(a.path, rows, a.first - 1));
            changed.add(a.digest);
            continue;
        }
        if (!automatic(note) && !note.translation) continue;
        const block = rows.slice(a.first - 1, a.last);
        for (const literal of note.translation ? [false,true] : [false]) {
            const reading = view(note, literal);
            for (const [i, line] of reading.evidence.entries()) {
                const text = i ? reading.logic[i-1] : reading.text;
                const code = conflict(text, a.path, block, line - a.first) || conflict.caution(text, a.path, block, line - a.first);
                if (code) { checks.set(a.digest, {code, line}); break; }
            }
            if (checks.has(a.digest)) break;
        }
    }

    return { missing: local.length - located.length, changed, checks, conditions };
}
function sourceIndex(raw) {
    const text = normalize(raw);
    const rows = text.split('\n'), offsets = [0];
    for (const row of rows) offsets.push(offsets.at(-1) + row.length + 1);
    const padded = '\n' + text + '\n';
    const slice = (first, last) => text.slice(offsets[first - 1], offsets[last] - 1);
    let budget = 32000000, probes = 80000;
    function unique(content) {
        const needle = '\n' + content + '\n';
        return padded.indexOf(needle) === padded.lastIndexOf(needle);
    }
    // Match SourceIndex.resolveAll. One scan per span, independent of note order.
    function locateAll(anchors, failed) {
        const found = new Map(), pending = new Map();
        for (const a of anchors) {
            const span = a.last - a.first;
            if (!between(span, 0, rows.length - 1) || !between(a.first, 1, 250001) || !between(a.last, a.first, 250001) ||
                !eligible(a.path) || !/^[a-f0-9]{64}$/.test(a.digest)) continue;
            if (a.last <= rows.length) {
                const match = slice(a.first, a.last);
                if (match.length <= 100000 && match.trim() && digest(match) === a.digest) {
                    if (unique(match)) found.set(a, a);
                    else failed?.set(a,'MULTIPLE');
                    continue;
                }
            }
            if (!pending.has(span)) pending.set(span, new Map());
            const wanted = pending.get(span);
            if (!wanted.has(a.digest)) wanted.set(a.digest, []);
            wanted.get(a.digest).push(a);
        }
        for (const [span, wanted] of [...pending].sort(([a], [b]) => a - b)) {
            for (let start = 1; wanted.size && start <= rows.length - span; start++) {
                const candidate = slice(start, start + span);
                if (!candidate || candidate.length > 100000) continue;
                if ((budget -= candidate.length) < 0 || --probes < 0) {
                    if (failed) for (const a of anchors)
                        if (!failed.has(a) && !found.has(a) && pending.has(a.last - a.first) &&
                            a.last - a.first >= span && pending.get(a.last-a.first).has(a.digest)) failed.set(a, 'LIMIT');
                    return found;
                }
                if (!candidate.trim()) continue;
                const hash = digest(candidate), hits = wanted.get(hash);
                if (!hits) continue;
                wanted.delete(hash);
                if (unique(candidate)) for (const a of hits) found.set(a, { ...a, first: start, last: start + span });
                else if (failed) for (const a of hits) failed.set(a, 'MULTIPLE');
            }
        }
        return found;
    }
    const locate = a => locateAll([a]).get(a) ?? null;
    function notesFor(notes, file) {
        const local = notes.filter(n => n.anchor.path === file);
        const found = locateAll(local.map(n => n.anchor));
        return local.flatMap(n => {
            const anchor = found.get(n.anchor);
            return anchor ? [{ ...n, anchor }] : [];
        });
    }
    // Only local code sees any enclosing condition outside the requested span.
    function forSave(notes, file) {
        return notesFor(notes, file).map(note => {
            const data = trail.capture(file,rows,note.anchor.first - 1,note.anchor.last - 1);
            if (data) note.trail = data;
            else delete note.trail;
            return note;
        });
    }
    function available({first,last}, occupied) {
        const block = slice(first,last);
        return block.length <= 100000 && block.trim() && !occupied.has(digest(block)) && unique(block);
    }
    return { locate, locateAll, notesFor, forSave, available, rows, slice };
}
// This index is prepared only on request. Hints can highlight a range, but
// cannot make a note current or authorize a write.
function reviewList(book, file, raw, hints = {}, linked) {
    if (!validBook(book) || !eligible(file) || raw.length > 250000) throw new Error('unsafe');
    const local = book.notes.filter(n => n.anchor.path === file);
    const index = sourceIndex(raw), failed = new Map();
    const occupied = new Set(local.map(n => n.anchor.digest));
    const resolved = index.locateAll(local.map(n => n.anchor),failed);
    const skipped = [...failed.keys()].filter(a => failed.get(a) === 'LIMIT');
    if (skipped.length) {
        for (const a of skipped) failed.delete(a);
        const more = sourceIndex(raw).locateAll(skipped,failed);
        for (const [a,found] of more) resolved.set(a,found);
    }
    const located = local.filter(n => resolved.has(n.anchor)).map(n => ({...n,anchor:resolved.get(n.anchor)}));
    const summary = linked || review(local,located,index.rows);
    let suggest;
    const entries = [];
    for (const note of local) {
        const a = note.anchor, current = resolved.get(a);
        if (current) {
            const check = summary.checks.get(a.digest);
            const reason = summary.changed.has(a.digest) ? 'CONTEXT' : check?.link ? 'LINK' : check ? 'CLAIM' : skipped.includes(a) ? 'LOCATED' : '';
            if (reason) entries.push({note,reason,current,check,condition:summary.conditions.get(a.digest)});
        } else {
            const reason = failed.get(a) || 'CHANGED';
            let candidate;
            if (reason === 'CHANGED') {
                suggest ??= trail.candidates(file,index.rows);
                candidate = suggest(note,hints);
                if (candidate && !index.available(candidate,occupied)) candidate = null;
            }
            entries.push({note,reason,candidate});
        }
    }
    return entries.sort((a,b) => a.note.anchor.first - b.note.anchor.first);
}
// A changed, identifiable enclosing condition can be adopted explicitly without
// discarding still-current citations. This cannot dismiss a lost enclosing note.
function acceptContext(book, note, file, raw, first, last) {
    const row = reviewList(book,file,raw).find(v => v.note === note);
    if (!(row?.condition >= 0) || row.current.first !== first || row.current.last !== last ||
        book.notes.filter(n => n.anchor.path === file && n.anchor.digest === note.anchor.digest).length !== 1)
        throw new Error('stale');
    const [updated] = sourceIndex(raw).forSave([note],file);
    if (!updated || !updated.trail?.guard || updated.trail.guard === note.trail.guard) throw new Error('stale');
    return {...book,notes:book.notes.map(n => n === note ? updated : n)};
}
function relink(book, note, file, raw, first, last) {
    if (!validBook(book) || !eligible(file) || raw.length > 250000 || !book.notes.includes(note) ||
        file !== note.anchor.path || book.notes.filter(n => n.anchor.path === file && n.anchor.digest === note.anchor.digest).length !== 1)
        throw new Error('stale');
    const before = sourceIndex(raw), failures = new Map();
    if (before.locateAll([note.anchor], failures).size || failures.get(note.anchor) === 'LIMIT') throw new Error('stale');
    if (!between(first, 1, before.rows.length) || !between(last, first, before.rows.length)) throw new Error('selection');
    const code = before.slice(first,last);
    if (!code.trim() || code.length > 100000) throw new Error('selection');
    const anchor = {...note.anchor, first, last, digest:digest(code)};
    if (!sourceIndex(raw).locate(anchor) || book.notes.some(n => n.anchor.path === file && n.anchor.digest === anchor.digest))
        throw new Error('occupiedRange');
    // Relinking is a manual decision. Never let a later automated pass
    // replace the reviewed text. Old relative citations no longer apply.
    const replacement = {...note,anchor};
    delete replacement.generated;
    delete replacement.evidence;
    delete replacement.trail;
    if (note.translation) {
        replacement.translation = {...note.translation};
        delete replacement.translation.evidence;
    }
    const pins = trail.capture(file,before.rows,first-1,last-1);
    if (pins) replacement.trail = pins;
    return {...book,notes:book.notes.map(n => n === note ? replacement : n)};
}
// Only entries uniquely located inside the old selection belong to this edit.
// The replacement may shrink, move its branches, or leave some lines identical.
function replacedNotes(book, incoming, replaced, revision) {
    const removed = new Set();
    if (!replaced || !incoming.length || incoming.some(n => n.anchor.path !== replaced.path)) return removed;
    const { path: file, digest: previous, original } = replaced;
    let { first, last } = replaced;
    const index = original === undefined ? null : sourceIndex(original);
    if (index) {
        if (!between(first, 1, index.rows.length) || !between(last, first, index.rows.length) ||
            digest(index.slice(first, last)) !== previous) throw new Error('stale');
    } else {
        // A digest alone identifies a saved block, not the extent of the new code.
        const parent = book.notes.find(n => n.anchor.path === file && n.anchor.digest === previous);
        if (!parent || incoming.some(n => n.anchor.path === file && n.anchor.digest === previous)) return removed;
        if (!revision || !incoming.some(n => n.anchor.path === file && n.anchor.first === parent.anchor.first)) {
            if (automatic(parent)) removed.add(parent);
            return removed;
        }
        ({ first, last } = parent.anchor);
    }
    const local = book.notes.filter(n => n.anchor.path === file && automatic(n) && n.anchor.last - n.anchor.first <= last - first);
    const resolved = index?.locateAll(local.map(n => n.anchor));
    for (const note of local) {
        const old = resolved ? resolved.get(note.anchor) : note.anchor;
        if (old && old.first >= first && old.last <= last) removed.add(note);
    }
    return removed;
}
function merge(book, incoming, { fillOnly = false, replaced, revision = false } = {}) {
    if (!validBook(book)) throw new Error('book');
    const removed = replacedNotes(book, incoming, fillOnly ? null : replaced, revision);
    let notes = book.notes.filter(n => !removed.has(n)), saved = 0, noRoom = 0;
    for (const input of incoming) {
        const n = { ...input, anchor: { ...input.anchor }, generated: sig(input) };
        const a = n.anchor;
        const previous = !fillOnly && replaced?.path === a.path ? replaced.digest : null;
        const matches = old => old.anchor.path === a.path && old.anchor.digest === a.digest;
        if (notes.some(old => !automatic(old) && (matches(old) || (!revision && old.anchor.path === a.path &&
            (old.anchor.digest === previous || (old.anchor.first === a.first && old.anchor.last === a.last)))))) continue;
        const same = notes.find(matches);
        if (same && (fillOnly || (!n.logic.length && same.logic.length) || (!n.evidence && same.evidence))) continue;
        const label = (same ?? book.notes.find(matches))?.anchor.label;
        if (label) n.anchor.label = label;
        if (same && same.generated === n.generated && JSON.stringify(n.evidence) === JSON.stringify(same.evidence) &&
            a.first === same.anchor.first && a.last === same.anchor.last && trail.same(n.trail,same.trail)) continue;
        const next = notes.filter(old => !matches(old));
        if (next.length >= maxNotes) {
            if (fillOnly) { noRoom++; continue; }
            throw new Error('capacity');
        }
        notes = [...next, n];
        saved++;
    }
    const result = saved ? { ...book, notes } : book;
    if (!validBook(result)) throw new Error('book');
    return { book: result, saved, kept: incoming.length - saved - noRoom, noRoom };
}
const declaration = /^[ \t]{0,8}(?:(?:public|private|protected|final|static|export|async|override|internal|abstract|suspend)[ \t]+)*(?:(?:class|def|fun|fn|func|function|interface|struct|enum|record)[ \t]+|(?:void|[A-Za-z_][\w.,<>?\[\]]*)[ \t]+\w+[ \t]*\()/;
const preamble = /^(?:package\s|import\s|from\s+\S+\s+import\s|using\s|@\w|[})\],;]+$|(?:export\s+)?(?:class|interface|namespace)\s+[^;{]+\{?\s*$)/;
function divide(file, raw, notes) {
    const text = normalize(raw);
    const index = sourceIndex(text), covered = new Set(), refs = index.notesFor(notes, file), { rows } = index;
    for (const { anchor: a } of refs) for (let i = a.first; i <= a.last; i++) covered.add(i - 1);
    const parts = [], hash = digest(text);
    for (let first = 0; first < rows.length;) {
        let end = first, chars = 0, cut = -1;
        while (end < rows.length && end - first < limits.chunkLines && chars + rows[end].length + 1 <= limits.chunkChars) {
            if (end > first && declaration.test(rows[end])) cut = end;
            chars += rows[end++].length + 1;
        }
        if (end === first) throw new Error('long');
        if (end < rows.length && cut > first) end = cut;
        const block = rows.slice(first, end);
        if (block.some((r, i) => !covered.has(first + i) && codeLine(r) && !preamble.test(r.trim())))
            parts.push({ path: file, hash, start: first + 1, count: block.length, size: block.join('\n').length + 1 });
        first = end;
    }
    return parts;
}
function batch(parts) {
    let size = 0, group = [];
    const out = [];
    for (const part of parts) {
        if (group.length >= limits.batchSources || size + part.size > limits.batchChars) {
            out.push(group); group = []; size = 0;
        }
        group.push(part); size += part.size;
    }
    if (group.length) out.push(group);
    return out;
}
module.exports = { contract, limits, maxNotes, digest, normalize, eligible, safePart, rules, numbered, parse, sourceIndex, crosses,
    automatic, view, review, reviewList, acceptContext, relink, validBook, merge, divide, batch, issue, nontrivial };
