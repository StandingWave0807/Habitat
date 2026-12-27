'use strict';
// Exercise the packaged command handlers in a real, temporary VS Code editor. Replace only
// user prompts, command registrations and the model transport. No sentinels or test hooks ship.
const vs = require('vscode');
const path = require('node:path');
const fs = require('node:fs/promises');
const { createRequire } = require('node:module');
const { compileFunction } = require('node:vm');
const assert = require('node:assert/strict');

module.exports = async function workflow(plugin, root, log) {
    assert.match(path.basename(path.dirname(root)), /^vs-habitat-[a-f0-9]{10}$/);
    assert.equal(path.relative(path.dirname(root), plugin.extensionPath).split(path.sep)[0], 'extensions');
    const entry = path.join(plugin.extensionPath, 'extension.js');
    const imported = createRequire(entry);
    const actions = new Map(), messages = [], warnings = [], subscriptions = [];
    const token = new vs.CancellationTokenSource();
    const request = '将返回值改为 2';
    let tool, count=0, edit, reviewMode, offered, promptSeen, undoSeen, checkContext=false;
    const one = 'def value(): return 1', two = 'def value(): return 2';
    const name='clean.py', file=vs.Uri.file(path.join(root,name));
    await fs.writeFile(file.fsPath, one, { flag:'wx' });
    let editor=await vs.window.showTextDocument(await vs.workspace.openTextDocument(file),{preview:false});
    const doc=editor.document;
    const notes = text => [{source:1,first:1,last:1,line:1,text,steps:[]}];
    const answer = n => notes('value 的返回值为 '+n+'。');
    const pair = require('./guide-revisions.json');
    class Fixed {
        async ask({sources,instruction,lang}) {
            assert.equal(lang,'zh');
            assert.equal(sources.length,1);
            if (sources[0].path === 'refresh.py') {
                const i = count++ - 4;
                assert.equal(sources[0].rows.join('\n'), i ? pair.responses[i - 1].replacement : pair.before.trimEnd());
                return structuredClone(pair.responses[i]);
            }
            assert.equal(sources[0].path,name);
            ++count;
            if(!instruction){
                assert.equal(sources[0].rows[0],one);
                return {notes:answer(1)};
            }
            assert.equal(instruction,request);
            if(edit==='stale')editor.selection=new vs.Selection(0,0,0,0);
            return edit==='valid'?{replacement:two,notes:answer(2)}:
                {replacement:one,notes:edit==='invalid'?notes('我们拿到值就行啦。'):answer(1)};
        }
        async close(){}
    }
    const noop=()=>new vs.Disposable(()=>{});
    const facade={
        Uri:vs.Uri, QuickPickItemKind:vs.QuickPickItemKind,
        Selection:vs.Selection,TextEditorRevealType:vs.TextEditorRevealType,ThemeColor:vs.ThemeColor,
        env:vs.env,workspace:vs.workspace,Range:vs.Range,RelativePattern:vs.RelativePattern,EventEmitter:vs.EventEmitter,StatusBarAlignment:vs.StatusBarAlignment,
        ProgressLocation:vs.ProgressLocation,LanguageModelToolResult:vs.LanguageModelToolResult,LanguageModelTextPart:vs.LanguageModelTextPart,
        lm:{registerTool(name,value){assert.equal(name,'habitat_documentCode');tool=value;return noop();}},
        commands:{registerCommand(name,handler){actions.set(name,handler);return noop();}},
        languages:{registerCodeLensProvider:noop,registerHoverProvider:noop},
        window:{
            get activeTextEditor(){return vs.window.activeTextEditor;},
            showTextDocument:(...args)=>vs.window.showTextDocument(...args),
            createStatusBarItem:()=>({show(){},hide(){},dispose(){}}),onDidChangeActiveTextEditor:noop,
            setStatusBarMessage:noop,showInputBox:async()=>request,
            withProgress:(_,task)=>task({report(){}},token.token),
            showQuickPick:async items=>{
                const tests=items.filter(item=>item.anchor?.path==='test_loader.py');
                if(tests.length){
                    assert.equal(tests.length,6);
                    assert.ok(items.some(it=>it.kind===vs.QuickPickItemKind.Separator&&it.label.endsWith('6')));
                    assert.ok(tests.every(item=>item.label.startsWith('$(beaker) ')));
                    return tests.find(item=>item.anchor.first===61);
                }
                assert.ok(reviewMode);
                if(checkContext){
                    offered=items.find(item=>item.row.reason==='CONTEXT');
                    assert.equal(offered?.row.condition,2);
                    return offered;
                }
                offered=items.find(item=>item.row.reason==='CHANGED');
                assert.ok(offered?.row.candidate);
                return offered;
            },
            showInformationMessage:async(text,opts,accept)=>{
                if(reviewMode && opts?.modal){
                    assert.ok(opts.detail.includes(offered.row.note.text));
                    if(checkContext)assert.ok(opts.detail.includes('L2   if use and cached is not None:'));
                    promptSeen=true;
                    assert.ok(accept,'expected link confirmation, not plain text');
                    if(reviewMode==='stale')vs.window.activeTextEditor.selection=new vs.Selection(0,0,0,0);
                    if(reviewMode==='cancel')return;
                    return accept;
                }
                if(reviewMode && typeof opts==='string'){
                    undoSeen=true;
                    return reviewMode==='undo'?opts:undefined;
                }
                messages.push(text);
                if(opts?.modal){assert.ok(opts.detail.includes(name));return accept;}
            },
            showWarningMessage:async message=>{warnings.push(message);}
        }
    };
    const loaded={exports:{}};
    const run=compileFunction(await fs.readFile(entry,'utf8'), ['module','require'],{filename:entry});
    run(loaded, name=> name==='vscode'?facade:name==='./codex'?{Client:Fixed}:imported(name));
    const state={get:(_,fallback)=>fallback,update:async()=>{}};
    const store=imported('./storage');
    const currentNotes=async()=> (await store.load(root)).book.notes.filter(n=>n.anchor.path===name);
    const select=()=>{editor.selection=new vs.Selection(0,0,0,doc.lineAt(0).text.length);};
    try{
        loaded.exports.activate({subscriptions,workspaceState:state});
        const loader=await vs.workspace.openTextDocument(vs.Uri.file(path.join(root,'images','loader.py')));
        const branch=await vs.window.showTextDocument(loader,{preview:false,selection:new vs.Range(11,0,11,0)});
        const hit=JSON.parse(await fs.readFile(path.join(root,'.habitat','project.hab'),'utf8')).notes
            .find(n=>n.anchor.path==='images/loader.py'&&n.anchor.first===12);
        await actions.get('habitat.inspect')(hit.anchor.digest,branch.document.uri.toString(),branch.document.version);
        const test=vs.window.activeTextEditor;
        assert.equal(path.basename(test.document.fileName),'test_loader.py',JSON.stringify(warnings));
        assert.equal(test.selection.start.line,60);
        assert.match(test.document.lineAt(60).text,/test_empty_bytes_are_a_cache_hit/);
        assert.equal(count,0);
        await log('Branch details listed six related tests and opened the empty-bytes regression at line 61 without a model.');
        editor=await vs.window.showTextDocument(doc,{preview:false});
        await actions.get('habitat.documentScope')(file);
        assert.equal(count,1);
        assert.equal(warnings.length,0,JSON.stringify(warnings));
        assert.equal(messages.length,2);
        assert.equal((await currentNotes())[0].text,answer(1)[0].text);
        assert.equal(doc.getText(),one);
        await actions.get('habitat.documentScope')(file);
        assert.equal(count,1,'already covered file sent again');
        select();edit='valid';await actions.get('habitat.rewrite')();
        assert.equal(warnings.length,0,JSON.stringify(warnings));
        assert.equal(doc.getText(),two);
        assert.equal((await currentNotes()).length,1);
        assert.equal((await currentNotes())[0].text,answer(2)[0].text);
        assert.equal(await fs.readFile(file.fsPath,'utf8'),one,'editor forced a save');
        for(edit of ['invalid','stale']){
            select();await actions.get('habitat.rewrite')();
            assert.equal(doc.getText(),two);
            assert.equal((await currentNotes())[0].text,answer(2)[0].text);
        }
        assert.equal(warnings.length,2);
        assert.equal(count,4,'unexpected generation');
        await log('Packaged backfill and editor rewrite ran against fixed replies. Repeat, stale selection and invalid response checked.');
        const input={file:name,first:1,expected:one,notes:answer(1)};
        assert.ok(tool.prepareInvocation().confirmationMessages.title);
        await assert.rejects(tool.invoke({input},token.token));
        input.expected=two;
        input.notes=notes('value 返回固定的整数 2。');
        const reply=await tool.invoke({input},token.token);
        assert.match(reply.content[0].value,/Saved 1/);
        assert.equal((await currentNotes())[0].text,input.notes[0].text);
        assert.equal(count,4,'the agent tool requested another model');
        assert.equal(doc.getText(),two);
        await log('Agent-submitted notes verified against the active unsaved selection. No additional model call.');
        const target = vs.Uri.file(path.join(root, 'refresh.py'));
        await fs.writeFile(target.fsPath, pair.before, {flag:'wx'});
        const other = await vs.window.showTextDocument(await vs.workspace.openTextDocument(target));
        const core = imported('./core');
        const preserved = (await store.load(root)).book.notes;
        for (const [i, response] of pair.responses.entries()) {
            other.selection = new vs.Selection(0, 0, other.document.lineCount - 1, 0);
            await actions.get('habitat.rewrite')();
            assert.equal(warnings.length, 2, JSON.stringify(warnings));
            const text = core.normalize(other.document.getText());
            assert.equal(text, response.replacement + '\n');
            assert.ok(await other.document.save());
            const saved = (await store.load(root)).book.notes;
            assert.deepEqual(saved.filter(n => n.anchor.path !== 'refresh.py'), preserved);
            const current = saved.filter(n => n.anchor.path === 'refresh.py');
            assert.equal(current.length, 2);
            const visible = core.sourceIndex(text).notesFor(current, 'refresh.py');
            assert.deepEqual(visible.map(n => n.anchor.first), i ? [1,6] : [1,11]);
            assert.deepEqual(visible.map(n => n.text), response.notes.map(n => n.text));
            if (!i) {
                const preview = async (next, expected, flagged) => {
                    const doc = other.document;
                    assert.ok(await other.edit(b => b.replace(new vs.Range(doc.positionAt(0), doc.positionAt(doc.getText().length)), next)));
                    for (let attempt = 0; attempt < 40; attempt++) {
                        const rows = (await vs.commands.executeCommand('vscode.executeCodeLensProvider', target))
                            .filter(r => r.command?.command === 'habitat.inspect');
                        if (rows.length === expected &&
                            rows.some(r => /^\$\(warning\) (待复核|Review) · /.test(r.command.title)) === flagged) return;
                        await new Promise(resolve => setTimeout(resolve, 100));
                    }
                    assert.fail('External edit did not refresh contextual warnings');
                };
                await preview(pair.responses[1].replacement + '\n', 1, true);
                await preview(text, 2, false);
                assert.deepEqual((await store.load(root)).book.notes, saved);
                assert.equal(count, 5);
                await log('External edits marked the surviving child for review and restored it without a request or a book change.');
            }
        }
        assert.equal(count, 6);
        await log('Recorded rewrites persisted at [1,11] then [1,6], with no orphan or unrelated changes.');
        const back = await vs.window.showTextDocument(doc);
        const prepare = store.withPrepared;
        const pathToBook = path.join(root, '.habitat', 'project.hab');
        const previous = await fs.readFile(pathToBook,'utf8');
        const userText = '# concurrent edit';
        let afterEdit = 0;
        try {
            store.withPrepared = (base, raw, data, guard, apply) =>
                prepare(base, raw, edit === 'full' ? {...data, tooLarge:'x'.repeat(2000001)} : data, guard,
                    commit => apply(async current => {
                        assert.equal(doc.getText(), one);
                        afterEdit++;
                        if (edit === 'bookRace') await fs.writeFile(pathToBook, previous+' ');
                        if (edit === 'typing') await back.edit(edit => edit.insert(doc.lineAt(0).range.end, userText));
                        return commit(current);
                    }));
            const before = doc.version;
            for(edit of ['full','bookRace','typing']) {
                back.selection = new vs.Selection(0,0,0,doc.lineAt(0).text.length);
                await actions.get('habitat.rewrite')();
                if (edit === 'full') assert.equal(doc.version, before, 'edited before storage was ready');
                if (edit === 'bookRace') assert.match(warnings.at(-1), /恢复改写前|original code was restored/);
                if (edit === 'typing') assert.match(warnings.at(-1), /未自动回退|left in place/);
                assert.equal(doc.getText(), edit === 'typing' ? one+userText : two);
                assert.equal(await fs.readFile(pathToBook,'utf8'), edit === 'full' ? previous : previous+' ');
            }
            assert.equal(afterEdit,2);
            assert.equal(count,9);
            assert.equal(warnings.length,5);
            assert.equal(await fs.readFile(file.fsPath, 'utf8'),one);
            assert.ok(!(await fs.readdir(path.dirname(pathToBook))).some(f => f.endsWith('.tmp')));
        } finally { store.withPrepared = prepare; }
        await log('Full book left code untouched. Concurrent book write restored only our edit. Concurrent typing was preserved.');
        const reader=await vs.window.showTextDocument(other.document);
        const beforeLink=await store.load(root);
        const changed=pair.responses[1].replacement.replace('cached = store.get(key)','cached = store.get(key)  # local');
        assert.ok(await reader.edit(b=>b.replace(new vs.Range(0,0,reader.document.lineCount-1,0),changed+'\n')));
        const snapshot=reader.document.getText();
        for (reviewMode of ['cancel','stale','undo','confirm']) {
            promptSeen=undoSeen=false;
            const oldWarnings=warnings.length;
            // Wait for the workbench to apply the initial cursor position.
            // Preview, cancel and confirm still run immediately in the host.
            const here=new vs.Selection(4,0,4,0);
            const active=await vs.window.showTextDocument(other.document,{selection:here,viewColumn:reader.viewColumn});
            assert.ok(active===reader&&active.selection.isEqual(here),'native cursor not ready');
            await actions.get('habitat.review')();
            assert.equal(warnings.length,oldWarnings+(reviewMode==='stale'?1:0),reviewMode+' '+warnings.at(-1));
            assert.ok(promptSeen,'confirmation never opened '+reviewMode);
            assert.equal(undoSeen,reviewMode==='undo'||reviewMode==='confirm','link was not committed as expected '+reviewMode);
            const after=await store.load(root);
            assert.equal(reader.document.getText(),snapshot);
            if(reviewMode==='cancel')assert.ok(reader.selection.isEmpty&&reader.selection.active.line===4);
            if(reviewMode!=='confirm')assert.deepEqual(after.book,beforeLink.book,reviewMode);
            else {
                const reviewed=after.book.notes.find(n=>n.anchor.path==='refresh.py'&&n.anchor.first===1);
                assert.equal(reviewed.text,offered.row.note.text);
                assert.equal(reviewed.generated,undefined);
                assert.equal(reviewed.evidence,undefined);
                assert.equal(core.sourceIndex(snapshot).notesFor(after.book.notes,'refresh.py').length,2);
            }
        }
        assert.equal(warnings.length,6,JSON.stringify(warnings));
        assert.equal(count,9);
        await log('Review selection verified in the editor. Cancel, stale selection, undo and confirm preserved source and made no request.');
        const guard='guard.py', guardFile=vs.Uri.file(path.join(root,guard));
        const old='def lookup(cached, use):\n    if cached is not None:\n        return cached\n    return None\n';
        const source=old.replace('if cached','if use and cached');
        const sample={anchor:{path:guard,first:3,last:3,digest:core.digest('        return cached')},
            text:'缓存命中时返回原值。',logic:[],evidence:[1]};
        const base=await store.load(root);
        const guarded=core.merge(base.book,core.sourceIndex(old).forSave([sample],guard)).book;
        await store.save(root,base.raw,guarded);
        await fs.writeFile(guardFile.fsPath,source,{flag:'wx'});
        const guardDoc=await vs.workspace.openTextDocument(guardFile);
        checkContext=true;
        for (reviewMode of ['cancel','stale','undo','confirm']){
            promptSeen=undoSeen=false;
            const here=new vs.Selection(0,0,0,5);
            const ed=await vs.window.showTextDocument(guardDoc,{preview:false,selection:here});
            assert.ok(ed.selection.isEqual(here));
            const start=warnings.length;
            await actions.get('habitat.review')();
            assert.equal(warnings.length,start+(reviewMode==='stale'?1:0),reviewMode+' '+warnings.at(-1));
            assert.ok(promptSeen,'missing context confirmation');
            assert.equal(undoSeen,reviewMode==='undo'||reviewMode==='confirm');
            if(reviewMode==='cancel')assert.ok(ed.selection.isEqual(here));
            const updated=(await store.load(root)).book;
            assert.equal(guardDoc.getText(),source);
            if(reviewMode!=='confirm')assert.deepEqual(updated,guarded);
            else {
                assert.equal(core.reviewList(updated,guard,source).length,0);
                const [retained]=core.sourceIndex(source).notesFor(updated.notes,guard);
                assert.deepEqual(retained.evidence,[1]);
                assert.ok(core.automatic(retained)&&retained.text===sample.text);
            }
        }
        assert.equal(count,9);
        await log('Confirmed the guard against the current document. Cancel, stale selection and undo preserved the old guard. Citations and AI origin retained.');
    }finally{
        token.dispose();
        for(const item of subscriptions)item.dispose();
        await loaded.exports.deactivate();
    }
};
