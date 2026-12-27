'use strict';
// Exercise the extension's registered editor actions with the real fixture files and
// a small in-memory host. There is no editor process and no model transport.
const test = require('node:test');
const assert = require('node:assert/strict');
const path = require('node:path');
const fs = require('node:fs/promises');
const { createRequire } = require('node:module');
const { compileFunction } = require('node:vm');

const root = path.resolve(__dirname, '../example-luma');
const entry = path.resolve(__dirname, '../vscode/extension.js');
const uri = file => ({scheme: 'file', fsPath: file, toString() { return 'file:' + file; }});
const inert = () => ({dispose() {}});
async function document(file) {
    const text = (await fs.readFile(file, 'utf8')).replace(/\r\n/g, '\n');
    const lines = text.split('\n');
    return {
        uri: uri(file), version: 1, lineCount: lines.length, getText: () => text,
        lineAt(line) {
            assert.ok(line >= 0 && line < lines.length);
            return { text: lines[line], range: { start:{ line, character:0 }, end:{ line, character:lines[line].length } } };
        }
    };
}
for (const language of ['zh-cn', 'en']) test('native editor references and stale actions · ' + language, async () => {
    const doc = await document(path.join(root,'images','loader.py'));
    const actions = new Map(), warnings = [], visits = [], events = [];
    let lens, pick, loaded = 0;
    const book = path.join(root, '.habitat', 'project.hab');
    const before = await fs.readFile(book);
    const host = {
        env: { language }, StatusBarAlignment: {Right:1}, QuickPickItemKind: {Separator:-1},
        EventEmitter: class { fire(){ events.push(1); } dispose(){} },
        ThemeColor: class {}, RelativePattern: class {}, Uri: {file:uri},
        Range: class { constructor(start,end){this.start=start;this.end=end;} },
        CodeLens: class { constructor(range,command){this.range=range;this.command=command;} },
        commands: { registerCommand(id,run){actions.set(id,run);return inert();} },
        languages: {
            registerCodeLensProvider(selector,provider){lens=provider;return inert();},
            registerHoverProvider:inert
        },
        workspace: {
            isTrusted:true, textDocuments:[doc],
            getWorkspaceFolder:()=>({uri:uri(root)}),
            createFileSystemWatcher:()=>({onDidChange:inert,onDidCreate:inert,onDidDelete:inert,dispose(){}}),
            onDidChangeTextDocument:inert,onDidCloseTextDocument:inert,onDidChangeWorkspaceFolders:inert,
            async openTextDocument(dest){loaded++; return document(dest.fsPath);}
        },
        window: {
            activeTextEditor:{document:doc,selection:{active:{line:11}}},
            createStatusBarItem:()=>({show(){},hide(){},dispose(){}}),onDidChangeActiveTextEditor:inert,
            showQuickPick:items=>pick(items),
            showWarningMessage:msg=>warnings.push(msg),
            showTextDocument:(dest,opts)=>visits.push([path.basename(dest.uri.fsPath),opts.selection.start.line+1])
        }
    };
    const extension = {exports:{}}, resolve = createRequire(entry);
    const load = name => {
        if (name==='vscode') return host;
        if (name==='./codex') return {Client:class{constructor(){throw new Error('unexpected Codex');}}};
        return resolve(name);
    };
    compileFunction(await fs.readFile(entry,'utf8'),['require','module'],{filename:entry})(load,extension);
    const subscriptions=[];
    extension.exports.activate({subscriptions,workspaceState:{get:(_,fallback)=>fallback,update:async()=>{}}});
    try {
        const rows = await lens.provideCodeLenses(doc,{isCancellationRequested:false});
        assert.deepEqual(rows.map(r=>r.range.start.line+1),[10,12,17]);
        const inspect = actions.get('habitat.inspect');
        const args=rows[0].command.arguments;
        pick = items => {
            const groups=items.filter(it=>it.kind===-1);
            assert.deepEqual(groups.map(g=>g.label),language==='en'?['Implementation  2','Related tests  6']:['相关实现  2','相关测试  6']);
            const source = items.slice(items.indexOf(groups[0])+1,items.indexOf(groups[1]));
            const tests = items.slice(items.indexOf(groups[1])+1);
            assert.deepEqual(source.map(it=>it.anchor.path).sort(),['images/network.py','storage.py']);
            assert.equal(tests.length,6);
            assert.ok(tests.every(it=>it.anchor.path==='test_loader.py'&&it.label.startsWith('$(beaker) ')));
            return tests.find(it=>it.anchor.first===61);
        };
        await inspect(...args);
        assert.deepEqual(visits,[['test_loader.py',61]],warnings.join(' '));
        pick = items => items.find(it=>it.line===14);
        await inspect(...args);
        assert.deepEqual(visits.at(-1),['loader.py',14]);
        pick = items => items.find(it=>it.anchor?.path==='storage.py');
        await inspect(...args);
        assert.deepEqual(visits.at(-1),['storage.py',5]);
        assert.equal(warnings.length,0);
        pick = items => {doc.version++;return items.find(it=>it.anchor);};
        await inspect(...args);
        assert.equal(warnings.length,1);
        assert.equal(visits.length,3);
        assert.equal(loaded,2);
        host.workspace.isTrusted=false;
        assert.deepEqual(await lens.provideCodeLenses(doc,{}),[]);
        assert.deepEqual(await fs.readFile(book),before);
    } finally {
        for (const s of subscriptions) s.dispose();
        await extension.exports.deactivate();
    }
});
