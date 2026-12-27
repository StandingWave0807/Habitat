'use strict';

// Match NoteTrail.java. Only the review picker uses a proposed range.
// The digest locator never treats a pin as proof of a current match.
const { createHash } = require('node:crypto');
const hash = (file, line) => createHash('sha256').update(file + '\n' + line, 'utf8').digest('hex');
const hex = value => typeof value === 'string' && /^[a-f0-9]{64}$/.test(value);
const useful = text => text.length >= 5 && text.length <= 512 && /[\p{L}\p{Nd}]/u.test(text) && !/^(?:#|\/\/|\/\*|\*)/.test(text);
function valid(trail, size) {
    if (!trail || !Array.isArray(trail.pins) || trail.pins.length > 8 || (trail.guard != null && !hex(trail.guard))) return false;
    let last = -3;
    for (const pin of trail.pins) {
        if (!pin || !Number.isInteger(pin.offset) || pin.offset <= last || pin.offset > size + 1 || !hex(pin.hash)) return false;
        last = pin.offset;
    }
    return true;
}
function control(file, rows, start) {
    const line = controlLine(file, rows, start);
    return line < 0 ? null : hash(file, line ? rows[line - 1].trim() : '');
}
function controlLine(file, rows, start) {
    if (start < 0 || start >= rows.length || !/\.(py|java)$/.test(file)) return -1;
    const depth = rows[start].length - rows[start].trimStart().length;
    for (let i = start - 1; i >= Math.max(0, start - 48) && depth > 0; i--) {
        const raw = rows[i], row = raw.trim();
        if (!row || /^(?:#|\/\/)/.test(row) || raw.length - raw.trimStart().length >= depth) continue;
        if (row.length > 512 || !/^(?:}\s*)?(?:if|elif|else|except|catch|finally|for|while|try|with|switch|match|case|synchronized)\b/.test(row)) break;
        return i + 1;
    }
    return depth > 0 ? 0 : -1;
}

function capture(file, rows, first, last) {
    if (first < 0 || last < first || last >= rows.length) return;
    const guard = control(file, rows, first), positions = [], pins = [];
    for (let i = Math.max(0, first - 2); i <= Math.min(last + 2, rows.length - 1); i++)
        if (useful(rows[i].trim())) positions.push(i);
    const count = Math.min(8, positions.length);
    if (count < 2 && !guard) return;
    for (let i = 0; i < count; i++) {
        const at = positions[Math.floor(i * (positions.length - 1) / Math.max(1, count - 1))];
        pins.push({offset:at - first, hash:hash(file, rows[at].trim())});
    }
    return guard ? {guard, pins} : {pins};
}
function candidates(file, rows) {
    const lines = new Map();
    if (rows.length <= 50000) for (const [i, raw] of rows.entries()) {
        const row = raw.trim();
        if (!useful(row)) continue;
        const key = hash(file, row);
        lines.set(key, lines.has(key) ? 0 : i + 1);
    }
    return (note, hints) => {
        const a = note.anchor, span = a.last - a.first;
        const trail = note.trail ?? hints?.[hash(file,a.digest)];
        if (!valid(trail, span + 1)) return null;
        let count = 0, inner = 0, first, last, previous = 0, head, tail;
        for (const pin of trail.pins) {
            const row = lines.get(pin.hash);
            if (!row) continue;
            if (row <= previous) return null;
            if (pin.offset >= 0 && pin.offset <= span) inner++;
            if (count++ === 0) { first = row - pin.offset; head = pin.offset; }
            previous = row;
            last = row + (span - pin.offset);
            tail = pin.offset;
        }
        const edge = Math.min(4, Math.floor(span / 3));
        if (count < 2 || count * 2 < trail.pins.length || (span >= 3 && inner < 2) || (!span && first !== last) ||
            head > edge || tail < span - edge ||
            first < 1 || last < first || last > rows.length || Math.abs(last - first - span) > Math.max(5, Math.floor(span / 2)) ||
            !/[\p{L}\p{Nd}]/u.test(rows[first - 1]) || !rows[last - 1].trim()) return null;
        return {first, last};
    };
}
function same(a, b) {
    if (a == null || b == null) return a == null && b == null;
    return (a.guard ?? null) === (b.guard ?? null) && Array.isArray(a.pins) && Array.isArray(b.pins) &&
        a.pins.length === b.pins.length && a.pins.every((pin,i) =>
            pin?.offset === b.pins[i]?.offset && pin?.hash === b.pins[i]?.hash);
}
module.exports = { valid, control, controlLine, capture, candidates, same };
