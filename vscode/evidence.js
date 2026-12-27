'use strict';

// Reject contradictions only on recognizable local paths. No code evaluation,
// type inference, call graph traversal, or inspection outside the cited block.
const path = require('node:path');
const fs = require('node:fs');
const file = path.join(__dirname, 'habitat-evidence.json');
const grammar = require(fs.existsSync(file) ? file : path.join(__dirname, '../src/META-INF/habitat-evidence.json'));
const compile = (rules, flags) => Object.fromEntries(Object.entries(rules).map(([key, re]) => [key, new RegExp(re, flags)]));
const src = compile(grammar.source, ''), claim = compile(grammar.claim, 'i');
const observations = Object.entries(grammar.observations)
    .map(([key,[shape,check]])=>({key,shape:new RegExp(shape),check:new RegExp(check,'i')}));
const ops = new Map(Object.entries(grammar.comparisons).flatMap(([op, words]) => words.map(word => [word, op])));
const types = new Map(Object.entries(grammar.returns).flatMap(([type, words]) => words.map(word => [word, type])));
const words = [...ops.keys()].sort((a, b) => b.length - a.length).join('|');
const boundary = new RegExp('(?<![A-Za-z不未非])(?<!not )(?<!no )(' + words + ')' + grammar.claim.boundary, 'gi');
const indent = row => row.length - row.trimStart().length;
const line = (rows, i) => rows[i]?.length <= 512 ? rows[i].trim() : '';
const testAt = (op, k, x) => ({ '>': x > k, '>=': x >= k, '<': x < k, '<=': x <= k })[op];
const samples = k => [k-1, k, k+1];
const shadowed = rows => rows.some(row => row.length > 512 || src.assignBuiltin.test(row));

// A weaker sufficient condition can be true. Require exclusivity for that case.
function guardConflict(text, rows, at, java) {
    for (const i of [at, at - 1]) {
        const test = (java ? src.javaGuard : src.pyGuard).exec(line(rows, i));
        const exit = src.number.exec(line(rows, i + 1));
        if (!test || !exit || (!java && indent(rows[i + 1]) <= indent(rows[i]))) continue;
        for (const [, phrase, limit, value] of text.matchAll(boundary)) {
            const op = ops.get(phrase.toLowerCase());
            if (+value !== +exit[1]) continue;
            for (const x of [...samples(+limit), ...samples(+test[3])]) {
                const actual = testAt(test[2], +test[3], x), stated = testAt(op, +limit, x);
                if ((stated && !actual) || (actual && !stated && claim.exclusive.test(text))) return true;
            }
        }
    }
    return false;
}

function pair(match, java) {
    if (!match || !!match[1] !== java) return null;
    const a = Number(match[3]), b = Number(match[4]);
    if (Number.isNaN(a) === Number.isNaN(b)) return null;
    return { op: match[2], value: Number.isNaN(a) ? b : a };
}
// Return a local contradiction, an instruction to inspect the exact statement,
// or neither. No source program or model is executed to make this decision.
const clear = Object.freeze({});
const compare = (same, conflict) => same ? clear : { conflict };
function clamp(text, row, java) {
    if (!row.startsWith('return ')) return clear;
    const expr = row.slice(7).replace(/;$/, '').trim();
    const m = src.minMax.exec(expr), inner = pair(m, java);
    if (!inner) return clear;
    const reduced = expr.slice(0, m.index) + '_' + expr.slice(m.index + m[0].length);
    const outerMatch = src.minMax.exec(reduced), outer = pair(outerMatch, java);
    if (!outer || outerMatch[0] !== reduced || inner.op === outer.op) return clear;
    const [lo, hi] = inner.op === 'max' ? [inner.value, outer.value] : [outer.value, inner.value];
    if (lo > hi) return clear;
    if (claim.negative.test(text)) return { check:'bounds' };
    for (const [key,expected] of [['boundedMin',lo],['boundedMax',hi]]) {
        const value = claim[key].exec(text);
        if (value) return compare(+(value[1] ?? value[2]) === expected, 'bounds');
    }
    const low = claim.lower.exec(text), high = claim.upper.exec(text), range = claim.range.exec(text);
    if ((low && +low[1] !== lo) || (high && +high[1] !== hi) || (range && (+range[1] !== lo || +range[2] !== hi)))
        return { conflict:'bounds' };
    let known = low || high || range;
    for (const [, phrase, limit, value] of text.matchAll(boundary)) {
        const op = ops.get(phrase.toLowerCase());
        for (const x of [...samples(+limit), lo, hi]) {
            if (testAt(op, +limit, x) && +value !== Math.max(lo, Math.min(hi, x))) return { conflict:'bounds' };
        }
        known = true;
    }
    return known ? clear : { check:'bounds' };
}


function refersTo(prefix, callee) {
    const named = claim.otherCall.exec(prefix);
    return !named || named[0].split('(')[0] === callee;
}
function calls(result, callee) {
    return [claim.target, claim.passive].some(pattern => pattern.exec(result)?.[1] === callee);
}
function afterThrow(text, rows, at, java) {
    const thrown = claim.throws.exec(text);
    if (!thrown) return false;
    const prefix = text.slice(0, thrown.index), result = text.slice(thrown.index + thrown[0].length);
    if (claim.negative.test(text) || claim.alternative.test(prefix)) return false;
    const first = src.call.exec(line(rows, at)), next = src.call.exec(line(rows, at + 1));
    if (first && next && first[1] !== next[1] && indent(rows[at]) === indent(rows[at + 1]) &&
        refersTo(prefix, first[1]) && (calls(result, next[1]) || (src.writeTarget.test(next[1]) && claim.laterWrite.test(result))) &&
        !rows.some((r, i) => i !== at + 1 && r.includes(next[1] + '('))) return true;
    // One complete Java method, with no enclosing catch or finally.
    if (!java || at < 4 || !claim.nullResult.test(result) || !src.handler.test(line(rows, at - 1)) ||
        !src.delegated.test(line(rows, at - 2)) || !/^try\s*\{$/.test(line(rows, at - 3)) ||
        !src.method.test(line(rows, at - 4)) || line(rows, at + 1) !== '}' || line(rows, at + 2) !== '}') return false;
    const returned = src.delegated.exec(line(rows, at));
    return !!returned && refersTo(prefix, returned[1]);
}
function afterReturn(text, rows, at) {
    const empty = claim.empty.exec(text);
    if (!empty || claim.negative.test(text) || claim.alternative.test(text)) return false;
    const result = text.slice(empty.index + empty[0].length);
    for (const i of [at, at - 1, at - 2]) {
        const guard = src.notNone.exec(line(rows, i));
        if (!guard || src.returned.exec(line(rows, i + 1))?.[1] !== guard[1]) continue;
        const later = src.call.exec(line(rows, i + 2));
        if (later && indent(rows[i + 1]) > indent(rows[i]) && indent(rows[i + 2]) <= indent(rows[i]) &&
            calls(result, later[1])) return true;
    }
    return false;
}
function interval(text, expr) {
    const notation = claim.intervalNotation.exec(text);
    if (notation) {
        if (+expr[1] >= +expr[5]) return { check:'threshold' };
        const left = '[【'.includes(notation[1]), right = ']】'.includes(notation[4]);
        return compare(+expr[1] === +notation[2] && +expr[5] === +notation[3] &&
            left === (expr[2] === '<=') && right === (expr[4] === '<='), 'threshold');
    }
    const inside = n => testAt(expr[2], n, +expr[1]) && testAt(expr[4], +expr[5], n);
    for (const key of ['memberPair','closed','membership']) {
        const match = claim[key].exec(text);
        if (!match) continue;
        const [a,b] = match.slice(1).filter(v => v !== undefined).map(Number);
        return compare(inside(a) && inside(b) !== (key === 'membership'), 'threshold');
    }
    return { check:'threshold' };
}
function direct(text, rows, at) {
    if (at > 1 || at !== rows.length-1) return clear;
    const parameter = src.oneArgument.exec(line(rows, 0))?.[1];
    if (at === 1 && !parameter) return clear;
    const row = line(rows, at);
    for (const [key, [support, oppose, action, check]] of Object.entries(grammar.directions)) {
        const expr = src[key].exec(row);
        if (!expr || (at && parameter !== expr[1]) || (row.includes('sorted(') && shadowed(rows))) continue;
        const agrees = claim[support].test(text), opposes = claim[oppose].test(text);
        if (!claim.negative.test(text) && claim[grammar.opposites[key]].test(text)) return { conflict:'direction' };
        if (claim[action].test(text) && !claim.qualified.test(text) && agrees !== opposes)
            return compare(agrees, 'direction');
        return { check };
    }
    const range = src.interval.exec(row);
    if (range && (!at || parameter === range[3])) return interval(text, range);
    // Advisory only. A named built-in might be shadowed or an operator overloaded.
    if (!claim.negative.test(text)) for (const {key,shape,check} of observations) {
        const expr = shape.exec(row);
        if (expr && (!at || parameter === expr[1]) && check.test(text)) return {check:key};
    }
    return clear;
}

function localResult(text, rows, at, java) {
    const row = line(rows, at);
    if (claim.negative.test(text)) return null;
    if (src.constantDiscount.test(row) && claim.scales.test(text)) return 'fixed';
    if (java) return null;
    if (src.slice.test(row) && claim.tail.test(text)) return 'slice';
    const conversion = src.conversion.exec(row), named = claim.returnsType.exec(text);
    if (conversion && named && types.get(named[1].toLowerCase()) !== conversion[1] && !shadowed(rows)) return 'type';
    if (row === 'raise' && claim.discarded.test(text)) {
        const i = src.call.test(line(rows, at - 1)) ? at - 2 : at - 1;
        if (src.handlerPy.test(line(rows, i)) && indent(rows[i]) < indent(rows[at]) &&
            !rows.some(r => r.trimStart().startsWith('finally:'))) return 'rethrow';
    }
    return null;
}
module.exports = function conflict(text, path, rows, at) {
    const java = path.endsWith('.java');
    if ((!java && !path.endsWith('.py')) || text.length > 180 || !line(rows, at)) return null;
    if (guardConflict(text, rows, at, java)) return 'threshold';
    if ((java || !shadowed(rows)) && clamp(text, line(rows, at), java).conflict) return 'bounds';
    if (!java) {
        const reading = direct(text, rows, at);
        if (reading.conflict) return reading.conflict;
    }
    if (afterThrow(text, rows, at, java)) return 'thrown';
    if (!java && afterReturn(text, rows, at)) return 'earlyExit';
    return localResult(text, rows, at, java);
};
// These interpretations depend on other code. Preserve the text and indicate
// where to check the assumption, without rejecting either interpretation.
module.exports.messages = Object.fromEntries(Object.entries(grammar.observations)
    .map(([key,[,,zh,en]])=>[key,[zh,en]]));
module.exports.caution = function (text, path, rows, at) {
    if (text.length > 180 || !line(rows, at)) return null;
    const java = path.endsWith('.java');
    if (!java && !path.endsWith('.py')) return null;
    if (java || !shadowed(rows)) {
        const bounds = clamp(text, line(rows, at), java);
        if (bounds.check) return bounds.check;
    }
    if (src.boolExit.test(line(rows, at)) && claim.authorization.test(text)) return 'caller';
    if (!path.endsWith('.py')) return null;
    const reading = direct(text, rows, at);
    if (reading.check) return reading.check;
    if (src.totalAdjustment.test(line(rows, at)) &&
        (claim.adjustment.test(text) || claim.outerUnit.test(text) || !claim.unitMath.test(text))) return 'unit';
    if (at < 1 || indent(rows[at - 1]) >= indent(rows[at])) return null;
    const guard = src.notNone.exec(line(rows, at - 1)), value = src.returned.exec(line(rows, at)),
        fallback = src.returned.exec(line(rows, at + 1));
    if (guard && value && fallback && guard[1] === value[1] && value[1] !== fallback[1] &&
        indent(rows[at - 1]) === indent(rows[at + 1]) && claim.emptyInput.test(text)) {
        const named = id => new RegExp('(?<![A-Za-z0-9_])'+id+'(?![A-Za-z0-9_])').test(text);
        if (claim.resultOrigin.test(text) || !named(value[1]) || named(fallback[1]) || claim.negative.test(text))

            return 'origin';
    }
    if (src.lockContext.test(line(rows, at - 1)) && claim.lockState.test(text)) return 'lock';
    if (src.handlerPy.test(line(rows, at - 1)) && src.fallback.test(line(rows, at)) && claim.lookup.test(text)) return 'callee';
    return null;
};
