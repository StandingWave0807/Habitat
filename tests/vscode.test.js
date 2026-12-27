'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const { PassThrough } = require('node:stream');
const path = require('node:path');
const os = require('node:os');
const fs = require('node:fs/promises');
const c = require('../vscode/core');
const s = require('../vscode/storage');
const { Client, executable } = require('../vscode/codex');
const fixture = c.contract;
const source = fixture.exampleSource.join('\n');
const files = [{ path: 'loader.py', start: 10, rows: fixture.exampleSource }];
const good = () => structuredClone(fixture.examples.zh);
const example = () => c.parse(good(), files, 'zh').notes;
const report = () => ({ turns:0, saved:0, kept:0, changed:0, rejected:0, empty:0 });
const luma = path.resolve(__dirname, '../example-luma');
const empty = () => new Set();
const host = ask => ({ask, ready: () => true, dirty: empty, progress() {}, refresh() {}});
const temp = async t => {
    const root = await fs.mkdtemp(path.join(os.tmpdir(), 'habitat-notes-test-'));
    t.after(async () => {
        assert.equal(path.dirname(root), path.resolve(os.tmpdir()));
        assert.match(path.basename(root), /^habitat-notes-test-[a-z0-9]{6}$/i);
        await fs.rm(root, { recursive:true, force:true, maxRetries:2 });
    });
    return root;
};
test('Selection inside a changed condition is still found but needs review, without storing source', () => {
    const file='guard.py', body='    return cached', code='if ready:\n'+body;
    const note={anchor:{path:file,first:2,last:2,digest:c.digest(body)},text:'命中缓存时返回已存的记录。',logic:[],evidence:[1]};
    const original={format:'habitat.notes',version:1,notes:[]};
    const saved=c.merge(original,c.sourceIndex(code).forSave([note],file)).book;
    const raw=JSON.stringify(saved), restored=JSON.parse(raw);
    assert.doesNotMatch(raw,/ready|cached/);
    assert.equal(note.trail,undefined);
    for(const text of [code,'\n\n'+code,'if expired:\n'+body,'def lookup():\n'+body,code]){
        const rows=c.reviewList(restored,file,text);
        if(text.endsWith(code))assert.equal(rows.length,0);
        else {
            assert.equal(rows.length,1);
            assert.equal(rows[0].reason,'CONTEXT');
            assert.equal(rows[0].current.first,2);
        }
    }
    const changed='\nif active:\n'+body, target=restored.notes[0];
    const adopted=c.acceptContext(restored,target,file,changed,3,3);
    assert.equal(c.reviewList(adopted,file,changed).length,0);
    assert.equal(c.reviewList(adopted,file,code)[0].condition,1);
    assert.equal(c.reviewList(adopted,file,'def method():\n'+body)[0].condition,0);
    assert.deepEqual(adopted.notes[0].evidence,target.evidence);
    assert.equal(adopted.notes[0].anchor.first,3);
    assert.equal(adopted.notes[0].generated,target.generated);
    assert.equal(JSON.stringify(restored),raw);
    for (const [src,start] of [[code,2],[changed,2],[changed+'\n'+body,3]]) {
        assert.throws(()=>c.acceptContext(restored,target,file,src,start,start),/stale/);
    }
    const plain=c.sourceIndex('def lookup():\n'+body).forSave([note],file);
    assert.equal(c.reviewList({...original,notes:plain},file,code)[0].reason,'CONTEXT');
    assert.equal(c.merge(restored,plain,{fillOnly:true}).saved,0);
    const updated=c.merge(restored,plain);
    assert.equal(updated.saved,1,'explicit same-wording update must refresh the guard');
    assert.equal(c.reviewList(updated.book,file,'def lookup():\n'+body).length,0);
    assert.equal(c.merge(updated.book,plain).saved,0);
    assert.equal(JSON.stringify(restored),raw);
});
test('A hint only previews a unique span. Relink preserves both texts and discards stale citations', () => {
    const file='fetch.py', rows='def value(name):\n    existing = read(name)\n    return existing';
    const old={anchor:{path:file,first:1,last:3,label:'fetch',digest:c.digest(rows)},
        text:'从存储读取指定记录。',logic:[],comment:{raw:'# raw',block:false},evidence:[1],
        translation:{text:'调用 read(name) 并返回读取结果。',logic:[],evidence:[2]}};
    const edited=rows.replace('read(name)','read(name.strip())');
    const book={format:'habitat.notes',version:1,notes:c.sourceIndex(rows).forSave([old],file)}, original=JSON.stringify(book);
    const key=c.digest(file+'\n'+old.anchor.digest), [note]=book.notes;
    const plain={...book,notes:[old]};
    assert.equal(c.reviewList(plain,file,edited,{[key]:{pins:[{offset:0,hash:'bad'}]}})[0].candidate,null);
    for(const entry of [c.reviewList(book,file,edited)[0], c.reviewList(plain,file,edited,{[key]:note.trail})[0]]){
        assert.deepEqual(entry.candidate,{first:1,last:3});
        assert.equal(entry.current,undefined);
    }
    assert.equal(c.sourceIndex(edited).notesFor(book.notes,file).length,0);
    const [updated]=c.relink(book,note,file,edited,1,3).notes;
    assert.equal(updated.anchor.label,'fetch');
    assert.equal(updated.translation.text,old.translation.text);
    assert.deepEqual(updated.comment,old.comment);
    assert.equal(updated.evidence,undefined);
    assert.equal(updated.translation.evidence,undefined);
    assert.equal(c.automatic(updated),false);
    const more=rows+'\n'+rows;
    const [twice]=c.reviewList(book,file,more);
    assert.equal(twice.reason,'MULTIPLE');
    assert.equal(twice.candidate,undefined);
    for(const text of [rows,more,edited+'\n'+edited])assert.throws(()=>c.relink(book,note,file,text,1,3));
    assert.equal(JSON.stringify(book),original);
});
test('Previously stored machine claims and alternate readings are rechecked without replacing manual text', () => {
    const file='fresh.py', code='return sorted(values)';
    const note={anchor:{path:file,first:1,last:1,digest:c.digest(code)},text:'按降序排列输入值。',logic:[],evidence:[1]};
    const book={format:'habitat.notes',version:1,notes:[]};
    const result=c.merge(book,[note]).book;
    assert.equal(c.reviewList(result,file,code)[0].reason,'CLAIM');
    assert.equal(c.reviewList({...book,notes:[note]},file,code).length,0);
    const manual={...note,text:'保留人工文字。',translation:{text:note.text,logic:[],evidence:[1]}};
    assert.equal(c.reviewList({...book,notes:[manual]},file,code)[0].reason,'CLAIM');
});
const token = () => ({
    isCancellationRequested:false,
    onCancellationRequested(callback) { this.cancel = () => { this.isCancellationRequested = true; callback(); }; return {dispose(){}}; }
});

test('same bilingual contract, local input rows, persisted signature and rebased evidence', () => {
    for (const lang of ['zh','en']) {
        const { notes, issues } = c.parse(fixture.examples[lang], files, lang);
        assert.equal(notes.length,3);
        assert.deepEqual(issues,[]);
        assert.equal(notes[0].anchor.first,10);
        assert.equal(notes[0].anchor.last,17);
        assert.equal(notes[0].anchor.digest,c.digest(source));
        assert.deepEqual(c.view(notes[0]).evidence,[11,13,15,16]);
        assert.ok(notes.every(c.automatic));
        assert.match(c.rules(lang),/force_refresh/);
        assert.equal(c.numbered(files)[0].lines[0],'1 '+fixture.exampleSource[0]);
        const crlf = ('# header\n'+source).replaceAll('\n','\r\n');
        const moved = c.sourceIndex(crlf).notesFor(notes,'loader.py');
        assert.equal(moved.length,3);
        assert.deepEqual(c.view(moved[0]).evidence,[3,5,7,8]);
        assert.equal(c.sourceIndex(crlf+'\n'+source).notesFor(notes,'loader.py').length,0);
        assert.equal(c.sourceIndex(source.replace('cached is not None','cached')).notesFor(notes,'loader.py').length,1);
    }
});

test('malformed, colloquial, unsupported and contradictory claims never become notes', () => {
    const reject = mutate => {
        const packet=good(); mutate(packet.notes[0]);
        const out=c.parse(packet,files,'zh');
        assert.ok(out.issues.length,JSON.stringify(packet));
        assert.ok(out.notes.every(n=>n.anchor.first!==10));
    };
    for (const text of ['你只要拿到缓存就行了。','这里可以取得缓存。','调用 cache.get(url)。','① 读取缓存。','先来读取缓存。','缓存失效时调用 fetch_data()。','This code works.','旧值无法读取！','读取缓存\n返回数据','读取缓存时，所有测试均通过。']) reject(n=>n.text=text);
    reject(n=>n.steps=[]);
    reject(n=>n.first='1');
    reject(n=>n.file='other.py');
    reject(n=>n.source=2);
    reject(n=>n.steps[1].line=9);
    reject(n=>n.steps[1]=n.steps[0]);
    reject(n=>n.steps[0].text='cached 为 None 时返回缓存。');
    reject(n=>n.steps[0]={line:5,text:'cached 为 None 时，返回缓存。'});
    reject(n=>n.steps.forEach(step=>step.line=4));
    reject(n=>n.text='读取失败后，您可以运行备用路径。');
    reject(n=>n.text='force_refresh 为真时读取缓存。');
    assert.throws(()=>c.parse({notes:null},files,'zh'),/format/);
    assert.throws(()=>c.parse({...good(),admin:true},files,'zh'),/format/);
    const partial=good(); partial.notes[2].line=1;
    const out=c.parse(partial,files,'zh');
    assert.equal(out.notes.length,2);
    assert.equal(out.issues.length,1);
    const claim=(text,code,lang='zh')=>c.issue(text,code,code,lang,true);
    assert.equal(claim('n > 5 时触发限流。','if n >= 5:'),'condition');
    assert.equal(claim('n ≥ 5 时触发限流。','if n >= 5:'),null);
    assert.equal(claim('请求失败时返回空列表。','return None'),'return');
    assert.equal(claim('捕获所有异常并返回空值。','except IOError:'),'exception');
    assert.equal(claim('Here we return the value.','return x','en'),'style');
    assert.equal(claim('cached 为 None 时，转入下载流程。','if cached is not None:'),null);
    assert.equal(claim('该方法返回缓存值。','"""Read value"""'),'format');
    assert.equal(claim('The function simply puts it here.','return x','en'),'style');
});

test('bilingual contradictions depend on the cited implementation, including changed code', () => {
    for (const sample of require('./guide-evidence.json')) for (const lang of ['zh', 'en']) {
        const check = (code, text, issues) => {
            const rows = code.split('\n');
            const steps = (sample.steps || []).map(([line, zh, en]) => ({ line, text: lang === 'zh' ? zh : en }));
            const packet = { notes: [{ source: 1, first: 1, last: rows.length, line: sample.line, text, steps }] };
            const result = c.parse(packet, [{ path: sample.path, start: 11, rows }], lang);
            assert.deepEqual(result.issues, issues, text);
            if (issues.length) assert.deepEqual(result.firstIssue, { code: issues[0], file: sample.path, line: 10 + sample.line });
            assert.equal(result.notes.length, 1 - issues.length, text);
        };
        check(sample.code, sample[lang][0], []);
        check(sample.code, sample[lang][1], [sample.issue]);
        if (sample.counter) check(sample.counter, sample[lang][1], []);
    }
});

test('uncertain business meaning prompts review, preserving both interpretations and human text', () => {
    for (const sample of require('./guide-review.json')) for (const lang of ['zh','en']) {
        const rows = sample.code.split('\n');
        for (const [i,text] of sample[lang].entries()) {
            const raw = {source:1,first:1,last:rows.length,line:sample.line,text,steps:[]};
            const { notes, issues } = c.parse({notes:[raw]},[{path:sample.path,start:1,rows}],lang);
            assert.deepEqual(issues,[],text);
            const check = c.review(notes,notes,rows).checks.get(notes[0].anchor.digest);
            assert.deepEqual(check,i === sample[lang].length - 1 ? undefined : {code:sample.check,line:sample.line}, text);
            const manual = [{...notes[0], generated:null}];
            assert.equal(c.review(manual,manual,rows).checks.size, 0);
        }
    }
});
test('capacity counts unsaved notes separately and stops before sending the next batch', async t => {
    const root = await temp(t);
    for (let i = 0; i < 6; i++) await fs.writeFile(path.join(root, 'code' + i + '.py'), source);
    const book = s.freshBook();
    for (let i = 1; i < c.maxNotes; i++)
        book.notes.push({anchor: {path: 'old.py', first: i, last: i, digest: c.digest('old' + i)}, text: '原说明 ' + i, logic: []});
    await s.save(root, null, book);
    const plan = await s.plan(root, '', book, empty(), token());
    assert.equal(plan.batches.length, 2);
    const summary = report();
    let requests = 0;
    await s.fill(root, plan, await s.load(root), host(async () => { requests++; return good(); }), token(), 'zh', summary);
    assert.equal(requests, 1);
    assert.deepEqual(summary, { ...report(), saved: 1, turns: 1, noRoom: 2, unsent: 1 });
    const saved = (await s.load(root)).book.notes;
    assert.equal(saved.length, c.maxNotes);
    assert.deepEqual(saved.slice(0, -1), book.notes);
});

test('a file full of stale anchors cannot hide short unique moves with the same span', () => {
    const raw = 'same\n'.repeat(3000) + 'step(value)\nfinish()\n' + 'same\n'.repeat(3000);
    const note = (s, first = 1) => ({ anchor: { path: 'work.py', first, last: first, digest: c.digest(s) } });
    const moved = note('step(value)'), last = note('finish()'), ambiguous = note('same', 3002);
    const stale = Array.from({ length: 24 }, (_, i) => note('old_' + i));
    for (const notes of [[...stale, moved, ambiguous, last], [moved, ambiguous, last, ...stale]]) {
        assert.deepEqual(c.sourceIndex(raw).notesFor(notes, 'work.py').map(n => n.anchor.first), [3001, 3002]);
    }
});

test('shared contrast cases for conditions, exceptions, returned values and formal voice', () => {
    for (const sample of require('./guide-claims.json')) {
        const rows=sample.code.split('\n');
        for (const lang of ['zh','en']) for (const [i,text] of sample[lang].entries()) {
            const packet={notes:[{source:1,first:1,last:rows.length,line:sample.line,text,steps:[]}]};
            const result=c.parse(packet,[{path:sample.path ?? 'claim.py',start:1,rows}],lang);
            assert.equal(result.issues.length,i,text);
            assert.equal(result.notes.length,1-i,text);
        }
    }
});

test('prepare before editor writes, recheck after them and discard every abandoned candidate', async t => {
    const root = await temp(t), book = {...s.freshBook(), notes:example()};
    const before = await s.save(root, null, book);
    const directory = path.join(root, '.habitat'), file = path.join(directory, 'project.hab');
    let edits = 0;
    const stage = (raw, data, guard, task) => s.withPrepared(root, raw, data, guard, async commit => {
        edits++; return task(commit);
    });
    await assert.rejects(stage(before, {...book, extra:'x'.repeat(2000001)}, () => true), /capacity/);
    await assert.rejects(stage(before, book, () => false), /stale/);
    await assert.rejects(stage(null, book, () => true), /stale/);
    assert.equal(edits, 0);
    await assert.rejects(stage(before, book, () => true, async () => { throw new Error('refused'); }), /refused/);
    await assert.rejects(stage(before, book, () => true, commit => commit(() => false)), /stale/);
    assert.equal(await fs.readFile(file,'utf8'), before);
    await assert.rejects(stage(before, book, () => true, async commit => {
        await fs.writeFile(file, before+' ');
        await commit(() => true);
    }), /stale/);
    assert.equal(edits,3);
    assert.equal(await fs.readFile(file,'utf8'), before+' ');
    assert.deepEqual(await fs.readdir(directory), ['project.hab']);
});

test('manual text, translations, imported comments and anchor labels survive maintenance', () => {
    const old=example()[0], newer={...old, text:'缓存读取受 force_refresh 参数控制。'};
    const book={...s.freshBook(),notes:[old]};
    const manual={...old,text:'保留人工说明。'};
    const changed={...newer,anchor:{...old.anchor,digest:c.digest('other')}};
    const revised=c.merge({...book,notes:[manual]},[changed],{revision:true,replaced:old.anchor});
    assert.deepEqual(revised.book.notes[0],manual);
    assert.equal(revised.book.notes.length,2);
    assert.equal(c.merge({...book,notes:[manual]},[newer],{revision:true,replaced:old.anchor}).saved,0);
    assert.equal(c.merge(book,[newer],{fillOnly:true}).saved,0);
    for (const protectedNote of [{...old,text:'我的原稿。'}, {...old,translation:{text:'手工翻译。',logic:[]}}, {...old,comment:{}}]) {
        const original={...book,notes:[protectedNote]};
        const merged=c.merge(original,[newer]);
        assert.equal(merged.kept,1);
        assert.deepEqual(merged.book,original);
    }
    old.anchor.label='缓存读取';
    const saved=c.merge(book,[newer]);
    assert.equal(saved.saved,1);
    assert.equal(saved.book.notes[0].anchor.label,'缓存读取');
    assert.equal(c.merge(saved.book,[newer]).saved,0);
    assert.equal(c.merge(saved.book,[{...newer,logic:[],evidence:[1]}]).saved,0);
    assert.equal(c.merge(book,example().slice(1),{fillOnly:true}).book.notes.length,3);
});

test('retire only verified automatic entries in the old selection, even without a parent note', () => {
    const [one,two] = require('./guide-revisions.json').responses;
    const file = 'refresh.py';
    const parse = (v,start) => c.parse({notes:v.notes}, [{path:file,start,rows:v.replacement.split('\n')}], 'zh').notes;
    const [parent,branch] = parse(one,1), fresh = parse(two,2);
    const original = '# moved\n'+one.replacement+'\nend()';
    const local = [parent,branch];
    assert.deepEqual(c.review(local, c.sourceIndex(original).notesFor(local,file),original.split('\n')),
        {missing:0, changed:new Set(),checks:new Map(),conditions:new Map()});
    const detached = c.sourceIndex(two.replacement).notesFor(local,file);
    assert.deepEqual(c.review(local,detached,two.replacement.split('\n')),
        {missing:1, changed:new Set([branch.anchor.digest]),checks:new Map(),conditions:new Map()});
    assert.throws(()=>c.acceptContext({...s.freshBook(),notes:local},branch,file,two.replacement,6,8),/stale/);
    assert.equal(detached[0].text,branch.text);
    const handwritten = {...branch, text:'手工保留原有说明。'};
    const movedManual=c.sourceIndex(original).notesFor([handwritten],file);
    assert.equal(movedManual[0].anchor.first,handwritten.anchor.first+1);
    assert.equal(c.review([parent,handwritten],movedManual,original.split('\n')).changed.size,0);
    const replaced = {path:file,first:2,last:13,original,digest:c.digest(one.replacement)};
    const settings = {revision:true,replaced};
    const other = {...branch,anchor:{...branch.anchor,path:'other.py'}};
    const end = {...branch,anchor:{path:file,first:13,last:13,digest:c.digest('end()')}};
    const book = {...s.freshBook(), notes:[parent,branch,end,other]};
    const expected = [end,other,...fresh];
    const result = c.merge(book,fresh,settings);
    assert.deepEqual(result.book.notes,expected);
    assert.deepEqual(c.sourceIndex('# moved\n'+two.replacement+'\nend()').notesFor(result.book.notes,file)
        .map(n=>n.anchor.first).sort((a,b)=>a-b),[2,7,10]);
    assert.deepEqual(c.merge({...book,notes:[branch]},fresh,settings).book.notes,fresh);
    assert.deepEqual(c.merge(book,[],settings).book,book);
    assert.deepEqual(c.merge(book,[other],settings).book,book);
    assert.deepEqual(c.merge(book,fresh,{...settings,fillOnly:true}).book.notes,[...book.notes,...fresh]);
    const duplicates = {...replaced,original:original+'\n'+one.replacement};
    assert.deepEqual(c.merge(book,fresh,{...settings,replaced:duplicates}).book.notes,[...book.notes,...fresh]);
    const partial = {...replaced,first:12,last:12,digest:c.digest('    store.put(key, value)')};
    assert.deepEqual(c.merge(book,fresh,{...settings,replaced:partial}).book.notes,[...book.notes,...fresh]);
    assert.throws(()=>c.merge(book,fresh,{...settings,replaced:{...replaced,last:12}}),/stale/);
    for (const protectedNote of [{...branch,text:'维护者保留的原文。'}, {...branch,generated:undefined},
        {...branch,comment:{raw:'# imported',inline:false}}, {...branch,translation:{text:'保留译文。',logic:[]}}]) {
        const preserved = c.merge({...book,notes:[parent,protectedNote]},fresh,settings);
        assert.deepEqual(preserved.book.notes,[protectedNote,...fresh]);
    }
    assert.deepEqual(book.notes,[parent,branch,end,other]);
});

test('passive review follows only recorded calls and eligible paths, at most four targets',async t=>{
    const root=await temp(t), note=example()[0], file=note.anchor.path;
    await fs.mkdir(path.join(root,'.habitat'));
    const dest=path.join(root,'.habitat','atlas.json');
    const graph={nodes:[{id:'source',anchors:[note.anchor]}],edges:[]};
    for(const [i,name] of ['guess.py','related.py','secret.py','../other.py','a.py','b.py','c.py','d.py','e.py'].entries()){
        const to=String(i);
        graph.nodes.push({id:to,anchors:[{...note.anchor,path:name}]});
        graph.edges.push({from:'source',to,inferred:i===0,relation:i===1?'related':'call'});
    }
    await fs.writeFile(dest,JSON.stringify(graph));
    assert.deepEqual(await s.directCalls(root,file,[]),[]);
    assert.deepEqual((await s.directCalls(root,file,[note])).map(([a])=>a.path),['a.py','b.py','c.py','d.py']);
    graph.nodes[0].state=0;
    await fs.writeFile(dest,JSON.stringify(graph));
    assert.deepEqual(await s.directCalls(root,file,[note]),[]);
    graph.nodes[0].state=3;
    graph.nodes.find(n=>n.anchors[0].path==='b.py').state=0;
    await fs.writeFile(dest,JSON.stringify(graph));
    assert.deepEqual((await s.directCalls(root,file,[note])).map(([a])=>a.path),['a.py','c.py','d.py','e.py']);
    await fs.writeFile(dest,'{');
    assert.deepEqual(await s.directCalls(root,file,[note]),[]);
});

test('reads published JetBrains format, both readings and confirmed cross-file links',async()=>{
    const {book}=await s.load(luma);
    assert.equal(book.notes.length,12);
    const file='images/loader.py';
    const index=c.sourceIndex((await s.readSource(luma,file)).text);
    const [note]=index.notesFor(book.notes,file);
    const calls=await s.directCalls(luma,file,[note]);
    assert.deepEqual(calls.map(([a])=>a.path),['storage.py','images/network.py']);
    for(const [a,owners] of calls){
        assert.deepEqual([...owners],[note.anchor.digest]);
        const actual=(await s.readSource(luma,a.path)).text;
        assert.ok(c.sourceIndex('\n'+actual).locate(a));
        assert.equal(c.sourceIndex(actual+'\n'+actual).locate(a),null);
    }
    assert.deepEqual(c.view(note).evidence.slice(1),[12,14,17,18]);
    assert.notEqual(c.view(note,true).text,note.text);
    const links=await s.links(luma,note.anchor,index);
    assert.deepEqual(links.map(l=>l.anchor.path).sort(),['images/network.py','storage.py']);
    for(const link of links)assert.ok(c.sourceIndex((await s.readSource(luma,link.anchor.path)).text).locate(link.anchor));
    const located=index.notesFor(book.notes,file),branch=located.find(n=>n.anchor.first===12);
    const tests=(await s.links(luma,branch.anchor,index,located)).filter(l=>l.test);
    assert.deepEqual(tests.map(l=>l.anchor.first),[12,22,32,45,61,69]);
    const regression=(await s.readSource(luma,'test_loader.py')).text;
    for(const link of tests)assert.ok(c.sourceIndex(regression).locate(link.anchor));
    assert.equal(c.sourceIndex(regression.replace('fetch.assert_not_called()', 'pass # changed')).locate(tests[4].anchor),null);
    assert.equal(c.sourceIndex(regression+'\n'+regression).locate(tests[5].anchor),null);
    assert.equal((await s.links(luma,branch.anchor,index,[branch])).some(l=>l.test),false);
    const edited=c.sourceIndex((await s.readSource(luma,file)).text.replace('data = download(url)','data = download(key)'));
    const after=edited.notesFor(book.notes,file);
    assert.ok(after.some(n=>n.anchor.first===12)&&!after.some(n=>n.anchor.first===10));
    assert.equal((await s.links(luma,branch.anchor,edited,after)).some(l=>l.test),false);
    const english=JSON.parse(await fs.readFile(path.join(luma,'en/project.hab'),'utf8'));
    assert.ok(c.validBook(english));
    assert.equal(index.notesFor(english.notes,file).length,3);
});

test('eligible project paths, directory limits, CRLF normalization and bounded batches',async t=>{
    const root=await temp(t);
    for(const f of ['a.py','src/Main.java','中文/说明.tsx'])assert.ok(c.eligible(f),f);
    for(const f of ['../a.py','/a.py','NUL.py','A:bad.js','a\\b.py','.git/a.py','node_modules/a.ts','.env','api-key.js','user_credentials.py','build/x.kt','private_key.py','assets.png','code.min.js'])assert.ok(!c.eligible(f),f);
    assert.throws(()=>s.relative(root,path.dirname(root)),/unsafe/);
    await assert.rejects(s.checked(root,'../demo.py'),/unsafe/);
    const text=Array.from({length:650},(_,i)=>'def f'+i+'():\r\n    return '+i).join('\r\n');
    const chunks=c.divide('code.py',text,[]);
    assert.ok(chunks.length>=8);
    assert.equal(chunks.reduce((n,p)=>n+p.count,0),1300);
    assert.ok(chunks.every(p=>p.count<=180&&p.size<=10000));
    assert.ok(c.batch(chunks).every(b=>b.length<=5&&b.reduce((n,p)=>n+p.size,0)<=18000));
    assert.throws(()=>c.divide('code.py','x'.repeat(11000),[]),/long/);
    assert.equal(c.divide('loader.py',source,example()).length,0);
    await fs.mkdir(path.join(root,'build'));
    await fs.writeFile(path.join(root,'build','hidden.py'),source);
    await fs.symlink(path.join(root,'build'),path.join(root,'alias'),'junction');
    await assert.rejects(s.checked(root,'alias/hidden.py'),/unsafe/);
    assert.deepEqual((await s.plan(root,'',s.freshBook(),empty(),token())).paths,[]);
});

test('confirmed project batch skips dirty/changed files, keeps manual edits and does not touch source',async t=>{
    const root=await temp(t);
    const write=(name,text)=>fs.writeFile(path.join(root,name),text);
    for (const name of ['a','b','c','d','e','f','token','dirty']) await write(name+'.py',source);
    const dirty=new Set(['dirty.py']);
    const [m]=c.sourceIndex(source).notesFor(example().slice(1),'loader.py');
    m.anchor.path='a.py';m.text='人工说明原文。';
    const book={...s.freshBook(),notes:[m]};
    await s.save(root,null,book);
    const plan=await s.plan(root,'',book,dirty,token());
    assert.deepEqual(plan.paths,['a.py','b.py','c.py','d.py','e.py','f.py']);
    assert.equal(plan.skipped,1);
    assert.equal(plan.batches.length,2);
    assert.equal(JSON.stringify(plan).includes('force_refresh'),false);
    const summary=report();
    let calls=0,inflight=false;
    await s.fill(root,plan,await s.load(root),{...host(async sources=>{
        assert.ok(!inflight);
        inflight=true;
        assert.ok(sources.every(x=>plan.paths.includes(x.path)));
        if (++calls===1) {
            dirty.add('c.py');
            await write('b.py','user_edit=True');
        }
        inflight=false;
        return {notes:sources.flatMap((_,i)=>good().notes.map(n=>({...n,source:i+1})))};
    }),dirty:()=>dirty},token(),'zh',summary);
    assert.deepEqual(summary,{turns:2,saved:11,kept:1,changed:2,rejected:0,empty:0});
    await write('b.py',source);
    const result=await s.load(root);
    assert.equal(result.book.notes.length,12);
    assert.ok(result.book.notes.some(n=>n.text==='人工说明原文。'));
    assert.ok(result.book.notes.every(n=>!['b.py','c.py','dirty.py','token.py'].includes(n.anchor.path)));
    assert.equal((await fs.readFile(path.join(root,'a.py'),'utf8')),source);
    const again=await s.plan(root,'',result.book,dirty,token());
    assert.deepEqual(again.paths,['b.py']);
});

test('cancel before merge, simultaneous book edit, corrupt book and malformed response',async t=>{
    const root=await temp(t);
    await fs.writeFile(path.join(root,'x.py'),source);
    const baseline=await s.load(root);
    const plan=await s.plan(root,'x.py',baseline.book,empty(),token());
    const stop=token();
    await assert.rejects(s.fill(root,plan,baseline,host(async()=>{stop.isCancellationRequested=true;return good();}),stop,'zh',report()),/cancelled/);
    assert.equal((await s.load(root)).raw,null);
    await assert.rejects(s.fill(root,plan,baseline,host(async()=>({unexpected:[]})),token(),'zh',report()),/format/);
    assert.equal((await s.load(root)).raw,null);
    await assert.rejects(s.fill(root,plan,baseline,host(async()=>{
        await s.save(root,null,{...s.freshBook(),manual:true});return good();
    }),token(),'zh',report()),/stale/);
    assert.equal((await s.load(root)).book.manual,true);
    const side=path.join(root,'.habitat','project.hab');
    await fs.writeFile(side,'invalid');
    await assert.rejects(s.load(root),/book/);
    assert.equal(await fs.readFile(side,'utf8'),'invalid');
    assert.deepEqual(await fs.readdir(path.dirname(side)),['project.hab']);
});

const fixtureId='12345678-1234-1234-1234-123456789abc';
function synthetic(t,{saved,conflict=false,hold=false}={}){
    const traffic=[],savedIds=[];
    let waiting,turn,notify;
    const underway=new Promise(resolve=>notify=resolve);
    const launch=(exe,args,opts)=>{
        assert.equal(exe,'fixture-only');assert.equal(opts.shell,false);
        assert.ok(args.includes('shell_tool')&&args.includes('stdio://'));
        const child=Object.assign(new EventEmitter(),{stdin:new PassThrough(),stdout:new PassThrough(),exitCode:null});
        const send=msg=>child.stdout.write(JSON.stringify(msg)+'\n');
        child.kill=()=>child.stdin.end();
        child.stdin.once('finish',()=>{child.exitCode=0;child.stdout.end();child.emit('close');});
        child.stdin.on('data',buffer=>{
            const m=JSON.parse(String(buffer));traffic.push(m);
            const response=result=>send({id:m.id,result});
            if(m.method==='initialize')response({});
            if(m.method==='thread/name/set')response({});
            if(m.method==='thread/resume'||m.method==='thread/start'){
                if(conflict)send({id:m.id,error:{code:-1,message:'thread already has an active writer'}});
                else response({thread:{id:fixtureId}});
            }
            if(m.method==='turn/start'){
                turn='T'+m.id;
                response({turn:{id:turn}});
                const params={threadId:fixtureId,turnId:turn};
                send({id:99,method:'item/tool/call',params});
                send({method:'item/agentMessage/delta',params:{...params,itemId:'draft',delta:'commentary'}});
                if(hold){waiting=true;setImmediate(notify);return;}
                const out=m.params.outputSchema.properties.replacement?{replacement:source,...good()}:good();
                send({method:'item/completed',params:{...params,item:{type:'agentMessage',phase:'final_answer',text:JSON.stringify(out)}}});
                send({method:'turn/completed',params:{...params,turn:{id:turn,status:'completed'}}});
            }
            if(m.method==='turn/interrupt'){
                assert.ok(waiting);
                assert.equal(m.params.turnId,turn);
                response({});
                send({method:'turn/completed',params:{threadId:fixtureId,turn:{id:turn,status:'interrupted'}}});
            }
        });
        return child;
    };
    const client=new Client({readId:()=>saved,saveId:async id=>savedIds.push(id),roots:[],launch,find:async()=>'fixture-only'});
    t.after(()=>client.close());
    return {client,traffic,savedIds,underway};
}

test('one binding, two serial structured turns, tools declined and write metadata separate',async t=>{
    const {client,traffic,savedIds}=synthetic(t);
    const body={sources:files,lang:'zh'};
    assert.deepEqual(await client.ask(body,token()),good());
    const write=await client.ask({...body,instruction:'WRITE_INPUT_SENTINEL'},token());
    assert.equal(write.replacement,source);
    assert.deepEqual(write.notes,good().notes);
    assert.deepEqual(savedIds,[fixtureId]);
    assert.equal(traffic.filter(x=>x.method==='thread/start').length,1);
    assert.equal(traffic.filter(x=>x.id===99&&x.result?.success===false).length,2);
    const asks=traffic.filter(x=>x.method==='turn/start').map(x=>x.params);
    assert.equal(asks.length,2);
    assert.deepEqual(asks[0].outputSchema,fixture.schema);
    assert.deepEqual(asks[1].outputSchema.properties.notes,fixture.schema.properties.notes);
    for (const p of asks){
        const context=p.additionalContext['habitat-mode'].value;
        assert.ok(context.includes(fixture.style.zh));
        assert.ok(!context.includes('WRITE_INPUT_SENTINEL')&&!context.includes('loader.py'));
        assert.ok(p.input[0].text.includes('loader.py'));
    }
});

test('no retry on conflict or bad ID, one request in flight and cancellation reaches turn',async t=>{
    const busy=synthetic(t,{saved:fixtureId,conflict:true});
    const ask={sources:files,lang:'zh'};
    await assert.rejects(busy.client.ask(ask,token()),/occupied/);
    assert.deepEqual(busy.traffic.map(m=>m.method),['initialize','initialized','thread/resume']);
    assert.deepEqual(busy.savedIds,[]);
    const invalid=synthetic(t,{saved:'old'});
    await assert.rejects(invalid.client.ask(ask,token()),/resume/);
    assert.deepEqual(invalid.traffic,[]);
    const work=synthetic(t,{saved:fixtureId,hold:true}), stop=token();
    const pending=work.client.ask(ask,stop);
    await work.underway;
    await assert.rejects(work.client.ask(ask,token()),/busy/);
    stop.cancel();
    await assert.rejects(pending,/cancelled/);
    assert.equal(work.traffic.filter(m=>m.method==='turn/interrupt').length,1);
    assert.equal(work.traffic.filter(m=>m.method==='turn/start').length,1);
    assert.deepEqual(work.savedIds,[]);
    await assert.rejects(executable('./untrusted',[]),/cli/);
    await assert.rejects(executable(process.execPath,[path.dirname(process.execPath)]),/cli/);
});
