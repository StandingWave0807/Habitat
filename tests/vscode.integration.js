'use strict';
// This test entry point is only launched with a fresh user-data directory and a copy of Luma.
const vs = require('vscode');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const { setTimeout: pause } = require('node:timers/promises');

exports.run = async () => {
    const root = vs.workspace.workspaceFolders[0].uri.fsPath;
    const home = path.dirname(root);
    assert.equal(path.basename(root), 'Luma');
    assert.match(path.basename(home), /^vs-habitat-[\da-f]{10}$/);
    const result = path.join(home, 'result.txt');
    const log = line => fs.appendFile(result, line + '\n');
    try {
        const plugin = vs.extensions.getExtension('StandingWave0807.habitat-notes');
        assert.ok(plugin, 'VSIX not installed in the disposable profile');
        await plugin.activate();
        assert.equal(plugin.packageJSON.version, require('../vscode/package.json').version);
        const commands = await vs.commands.getCommands();
        for (const name of ['inspect','rewrite','documentScope','documentProject','toggle','style','review'])
            assert.ok(commands.includes('habitat.' + name), name);
        await log('Installed VSIX activated with seven commands.');
        const file = vs.Uri.file(path.join(root, 'images', 'loader.py'));
        const book = path.join(root, '.habitat', 'project.hab');
        const original = await fs.readFile(book);
        const doc = await vs.workspace.openTextDocument(file);
        const editor = await vs.window.showTextDocument(doc);
        const lenses = async () => (await vs.commands.executeCommand('vscode.executeCodeLensProvider', file))
            .filter(l => l.command?.command === 'habitat.inspect');
        const eventually = async (test, what) => {
            for (let i = 0; i < 70; i++) {
                const rows = await lenses();
                if (test(rows)) return rows;
                await pause(120);
            }
            throw new Error(what+' · '+(await lenses()).map(r=>r.command.title).join(' | '));
        };
        const rows = await eventually(r => r.length === 3, 'missing CodeLens');
        assert.deepEqual(rows.map(l => l.range.start.line + 1), [10,12,17]);
        assert.match(rows[0].command.title, /load_image/);
        assert.ok(rows[0].command.tooltip.includes('L14'));
        assert.match(rows[0].command.tooltip,/行为未经验证|Behavior unverified/);
        const hover = await vs.commands.executeCommand('vscode.executeHoverProvider', file, new vs.Position(9, 4));
        assert.ok(hover.some(h => h.contents.some(t => t.value?.includes('L14'))));
        await log('Native CodeLens at 10/12/17 and hover with L14 citation.');
        await vs.commands.executeCommand('habitat.toggle');
        await eventually(r => r.length === 0, 'toggle hide');
        await vs.commands.executeCommand('habitat.toggle');
        await vs.commands.executeCommand('habitat.style');
        await eventually(r => r.length === 3 && r[0].command.title !== rows[0].command.title &&
            r[0].command.tooltip.includes('cache.get'), 'walkthrough');
        await vs.commands.executeCommand('habitat.style');
        await eventually(r => r.length === 3 && r[0].command.title === rows[0].command.title, 'reference');
        assert.deepEqual(await fs.readFile(book), original);
        await log('Hide, show and change reading without changing project.hab.');
        const target = await vs.workspace.openTextDocument(vs.Uri.file(path.join(root,'storage.py')));
        const initial = target.getText();
        const writeTarget = async text => {
            const change = new vs.WorkspaceEdit();
            change.replace(target.uri, new vs.Range(new vs.Position(0,0),target.positionAt(target.getText().length)),text);
            assert.ok(await vs.workspace.applyEdit(change));
        };
        assert.doesNotMatch(rows[0].command.title, /storage\.py/);
        try {
            await writeTarget(initial.replace('return path.read_bytes() if','return (path.read_bytes() or None) if'));
            assert.ok(target.isDirty && target.getText() !== initial, 'no unsaved dependency edit');
            await eventually(r => r.length === 3 && r[0].command.title.includes('storage.py') &&
                !r[1].command.title.includes('storage.py'), 'unsaved direct dependency');
            assert.equal(vs.window.activeTextEditor.document,doc);
        } finally { await writeTarget(initial); }
        await eventually(r => r.length === 3 && r[0].command.title === rows[0].command.title, 'restored dependency');
        assert.deepEqual(await fs.readFile(book),original);
        await log('Direct linked change indicated on the original caller, cleared after restoring storage.py without a book edit.');
        const old = doc.getText();
        const nl = doc.eol === vs.EndOfLine.CRLF ? '\r\n' : '\n';
        const replace = async text => {
            assert.ok(await editor.edit(builder => builder.replace(new vs.Range(new vs.Position(0, 0), doc.positionAt(doc.getText().length)), text)));
        };
        try {
            await replace('# prefix' + nl + old);
            await eventually(r => r.length === 3 && r[0].range.start.line === 10 && r[0].command.tooltip.includes('L15'), 'moved');
            await replace(old + nl + old);
            await eventually(r => r.length === 0, 'duplicate');
            await replace(old.replace('cached is not None', 'cached'));
            await eventually(r => r.length === 1 && r[0].range.start.line === 16, 'stale');
        } finally { await replace(old); }
        await eventually(r => r.length === 3, 'restored');
        assert.deepEqual(await fs.readFile(book), original);
        assert.equal(doc.getText(), old);
        const external = JSON.parse(original.toString('utf8'));
        external.notes.find(n=>n.anchor.path==='images/loader.py').text='外部编辑器保存的人工说明。';
        try {
            await fs.writeFile(book,JSON.stringify(external));
            await eventually(r=>r.length===3&&r[0].command.title.startsWith('外部编辑器'),'external note update');
        } finally {await fs.writeFile(book,original);}
        await eventually(r=>r.length===3&&r[0].command.title===rows[0].command.title,'external note restore');
        await log('External changes to the shared book reached CodeLens on the active file.');
        await log('Moved, duplicate, edited and restored blocks checked on unsaved document. No model requests.');
        await require('./vscode.workflow')(plugin, root, log);
        await log('PASS');
    } catch (e) { await log('FAIL ' + e.stack); throw e; }
};
