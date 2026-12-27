'use strict';
const fs = require('node:fs/promises');
const path = require('node:path');
const assert = require('node:assert/strict');

async function test(file, stage) {
    const core = require(path.join(stage, 'extension', 'core'));
    const storage = require(path.join(stage, 'extension', 'storage'));
    const cases = JSON.parse(await fs.readFile(file, 'utf8'));
    for (const item of cases) {
        const rows = item.code.split('\n'), states = [item.path];
        for (const text of item.claims) {
            const reply = {notes:[{source:1, first:1, last:rows.length, line:item.line, text, steps:item.steps}]};
            const parsed = core.parse(reply, [{path:item.path, start:1, rows}], 'zh');
            if (!parsed.notes.length) { states.push('blocked'); continue; }
            const root = await fs.mkdtemp(path.join(stage, 'vs-'));
            const merged = core.merge(storage.freshBook(), parsed.notes, {fillOnly:true});
            assert.equal(merged.saved, 1);
            await storage.save(root, null, merged.book);
            const {book} = await storage.load(root);
            const found = core.sourceIndex(item.code).notesFor(book.notes, item.path);
            assert.equal(found.length, 1, item.path);
            assert.equal(found[0].text, text);
            const {changed, checks} = core.review(book.notes, found, rows);
            states.push(changed.size || checks.size ? 'advised' : 'accepted');
        }
        console.log(states.join('\t'));
    }
}

test(...process.argv.slice(2)).catch(error => { console.error(error); process.exitCode = 1; });
