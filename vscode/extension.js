'use strict';

const vs = require('vscode');
const path = require('node:path');
const c = require('./core');
const storage = require('./storage');
const { Client } = require('./codex');

const uiChinese = vs.env.language.toLowerCase().startsWith('zh');
const tr = (zh, en) => uiChinese ? zh : en;
const language = () => {
    const lang = vs.workspace.getConfiguration('habitat').get('language');
    return ['en', 'zh'].includes(lang) ? lang : uiChinese ? 'zh' : 'en';
};
const errors = {
    ...require('./evidence').messages,
    stale: ['文件或说明已变化，未覆盖现有内容。', 'The file or note book changed. Existing content was preserved.'],
    unsafe: ['仅支持可信工程中的本地源码文件。', 'Select an eligible source file in a trusted local workspace.'],
    book: ['无法读取 project.hab，已保留原文件。', 'Could not read project.hab. The original file was preserved.'],
    occupiedRange: ['选区重复或已有说明，请核对范围。', 'The selection repeats or has a note. Check the target range.'],
    capacity: ['工程说明已达到容量上限。', 'The project note book is full.'],
    busy: ['当前工程已有任务在运行。', 'Another task is running in this workspace.'],
    cli: ['未找到 Codex。请检查本机安装或 habitat.codexPath。', 'Check your local Codex installation or habitat.codexPath.'],
    login: ['请先登录本机 Codex。', 'Sign in to the local Codex CLI first.'],
    occupied: ['工程会话正被占用。已保留原绑定。', 'This thread has an active writer. The saved binding is unchanged.'],
    resume: ['无法恢复工程会话，未新建会话。', 'The saved thread could not be resumed. No new thread was started.'],
    format: ['说明未通过格式或依据检查。', 'The explanation failed format or evidence checks.'],
    threshold: ['请核对条件是否包含边界值。', 'Check whether the boundary is inclusive.'],
    direction: ['请核对说明与返回语句的处理方向。', 'Check the direction against the return statement.'],
    firstItem: ['下标 0 取首项，请核对说明。', 'Index 0 selects the first item.'],
    lastItem: ['下标 −1 取末项，请核对说明。', 'Index −1 selects the last item.'],
    leftSide: ['lstrip 仅处理开头，请核对说明。', 'lstrip acts on the leading edge.'],
    rightSide: ['rstrip 仅处理末尾，请核对说明。', 'rstrip acts on the trailing edge.'],
    ascending: ['按 sorted 的升序结果核对。', 'Check against the ascending order of sorted.'],
    descending: ['按 reverse=True 的降序结果核对。', 'Check the descending order with reverse=True.'],
    unit: ['先乘后减，请核对计价单位。', 'Subtraction follows multiplication. Check the billing unit.'],
    origin: ['请核对空值分支的返回来源。', 'Check the source of the value returned for empty input.'],
    bounds: ['请核对限幅的上下界与返回值。', 'Check the clamp bounds and returned values.'],
    thrown: ['请核对异常抛出后的执行路径。', 'Check the control flow after the exception.'],
    earlyExit: ['空字节串等非 None 值也会提前返回。', 'Empty values other than None also return early.'],
    caller: ['核对调用方如何解释布尔返回值。', 'Check how the caller interprets the Boolean result.'],
    lock: ['核对上下文管理器获取和释放锁的时机。', 'Check the context manager’s lock lifetime.'],
    callee: ['核对备用函数是否实际发起查询或请求。', 'Check the fallback implementation for external calls.'],
    fixed: ['请核对扣减额，条件表达式的两个结果均为常量。', 'The conditional deduction uses constants.'],
    type: ['请核对类型转换后的返回值类型。', 'Check the conversion result type.'],
    slice: ['此处按原顺序截取开头的元素。', 'This slice preserves a prefix in order.'],
    rethrow: ['此处的 raise 会重新抛出当前异常。', 'A bare raise rethrows the active exception.'],
    condition: ['请核对分支条件与比较符。', 'Check the branch condition and comparison.'],
    return: ['请核对返回值。', 'Check the return value.'],
    exception: ['请核对捕获的异常类型。', 'Check the exception type handled here.'],
    symbol: ['说明中的标识符与代码不符。', 'Check the identifiers in the cited code.'],
    style: ['请使用简洁的技术表述。', 'Use concise technical prose.'],
    selection: ['请选择完整的代码行。', 'Select complete lines of code.'],
    timeout: ['等待 Codex 响应超时。', 'Timed out waiting for Codex.'],
    connection: ['Codex 连接失败，未自动重试。', 'Codex connection failed. No automatic retry.'],
    failed: ['Codex 未完成本轮请求。', 'Codex did not complete this turn.'],
    cancelled: ['已停止。', 'Stopped.'],
    restored: ['说明保存失败，已恢复改写前的代码。', 'Saving explanations failed. The original code was restored.'],
    partial: ['说明未保存。为保留编辑器中的更改，未自动回退。请核对当前文件。', 'Explanations were not saved. Your edits were left in place. Check the current file.']
};
const issueError = issue => Object.assign(new Error(issue?.code || 'format'), { issue });
const explain = e => (e.issue ? e.issue.file + ' L' + e.issue.line + ' · ' : '') +
    tr(...(Object.hasOwn(errors, e.message) ? errors[e.message] : ['操作未完成。请检查文件权限和本地 Codex 配置。', 'Operation failed. Check file permissions and the local Codex configuration.']));
const active = () => vs.window.activeTextEditor?.document;
const trusted = () => vs.workspace.isTrusted;
const clients = new Set(), running = new Set();
function location(uri) {
    if (!trusted() || uri?.scheme !== 'file') throw new Error('unsafe');
    const folder = vs.workspace.getWorkspaceFolder(uri);
    if (!folder || folder.uri.scheme !== 'file') throw new Error('unsafe');
    const root = folder.uri.fsPath;
    return { folder, root, file: storage.relative(root, uri.fsPath) };
}
function dirty(root) {
    const values = new Set();
    for (const doc of vs.workspace.textDocuments) {
        if (doc.isDirty && doc.uri.scheme === 'file') {
            try { values.add(storage.relative(root, doc.uri.fsPath)); } catch { /* another workspace */ }
        }
    }
    return values;
}
const ready = root => trusted() && vs.workspace.workspaceFolders?.some(f => f.uri.fsPath === root) &&
    !dirty(root).has('.habitat/project.hab');
async function exclusive(root, task) {
    if (running.has(root)) throw new Error('busy');
    if (!ready(root)) throw new Error('stale');
    running.add(root);
    try { return await task(); } finally { running.delete(root); }
}
function attach(ctx, root) {
    const key = 'habitat.binding.' + c.digest(root);
    const client = new Client({
        readId: () => ctx.workspaceState.get(key),
        saveId: id => ctx.workspaceState.update(key, id),
        config: vs.workspace.getConfiguration('habitat').inspect('codexPath')?.globalValue,
        roots: vs.workspace.workspaceFolders.map(f => f.uri.fsPath)
    });
    clients.add(client);
    return client;
}
async function withClient(ctx, root, task) {
    const client = attach(ctx, root);
    try { return await task(client); }
    finally { clients.delete(client); await client.close(); }
}
function withProgress(title, task) {
    return vs.window.withProgress({ location: vs.ProgressLocation.Notification, title: 'Habitat · ' + title, cancellable: true }, task);
}
function selection(editor, max = 24000) {
    const doc = editor.document, sel = editor.selection;
    const first = sel.start.line, last = !sel.end.character && sel.end.line > first ? sel.end.line - 1 : sel.end.line;
    const range = new vs.Range(first, 0, last, doc.lineAt(last).text.length);
    if ((sel.isEmpty && doc.getText()) || doc.getText(new vs.Range(range.start, sel.start)).trim() ||
        (sel.end.line === last && doc.getText(new vs.Range(sel.end, range.end)).trim())) throw new Error('selection');
    const text = c.normalize(doc.getText(range));
    if (text.length > max || doc.getText().length > 250000 || editor.selections.length !== 1) throw new Error('selection');
    return { doc, range, first: first + 1, last: last + 1, text, version: doc.version, sel };
}
function announce(report, error) {
    const { saved, kept, changed, rejected, turns, empty, firstIssue, noRoom = 0, unsent = 0 } = report;
    const detail = tr('新增 ' + saved + ' 条　保留 ' + kept + ' 条　未通过 ' + rejected + ' 条　已变化 ' + changed + ' 段　请求 ' + turns + ' 轮',
        'Saved ' + saved + ' · Kept ' + kept + ' · Rejected ' + rejected + ' · Stale ' + changed + ' · Turns ' + turns);
    const message = (error ? explain(error) + ' ' : '') + detail +
        (empty ? tr('　没有可用说明的批次 ' + empty, ' · Batches without usable notes ' + empty) : '') +
        (noRoom || unsent ? tr('　说明数量已达上限，未保存 ' + noRoom + ' 条，未发送 ' + unsent + ' 批。',
            ' · Note limit reached. Unsaved notes ' + noRoom + ' · Unsent batches ' + unsent) : '') +
        (firstIssue ? '　' + explain(issueError(firstIssue)) : '');
    if (error || rejected || changed || noRoom || unsent) void vs.window.showWarningMessage(message);
    else void vs.window.showInformationMessage(message);
}
async function fill(ctx, all, uri, refresh) {
    let target = uri || active()?.uri;
    if (all && (!target || !vs.workspace.getWorkspaceFolder(target))) {
        const folders = vs.workspace.workspaceFolders || [];
        target = (folders.length === 1 ? folders[0] : await vs.window.showWorkspaceFolderPick())?.uri;
        if (!target) return;
    }
    const { root, file } = location(target);
    await exclusive(root, async () => {
        const baseline = await storage.load(root);
        const plan = await withProgress(tr('检查说明范围', 'Review scope'), (_, token) =>
            storage.plan(root, all ? '' : file, baseline.book, dirty(root), token));
        const extra = (plan.skipped ? tr('　跳过 ' + plan.skipped + ' 个文件', ' · Skipped ' + plan.skipped + ' files') : '') +
            (plan.partial ? tr('　扫描范围受限', ' · Partial scan') : '');
        if (!plan.paths.length) {
            void vs.window.showInformationMessage(tr('没有可补写的已保存源码。', 'No eligible gaps in saved code.') + extra);
            return;
        }
        const accept = tr('发送并补写', 'Send and document');
        const summary = tr(plan.paths.length + ' 个文件，最多 ' + plan.batches.length + ' 轮请求',
            plan.paths.length + ' file(s), up to ' + plan.batches.length + ' turn(s)') + extra;
        const remaining = c.maxNotes - baseline.book.notes.length;
        const explain = tr('向当前工程的 Codex 会话发送相关源码。仅补写 project.hab，保留源码和已有说明。',
            'Send relevant code to this project’s Codex thread. Only project.hab changes. Existing notes are preserved.') +
            (plan.batches.length * c.limits.maxNotes > remaining ? tr('\n还可保存 ' + remaining + ' 条说明，达到上限后停止发送。',
                '\nRoom for ' + remaining + ' more notes. Requests stop at the limit.') : '');
        const choose = tr('查看文件', 'Review files');
        for (;;) {
            const decision = await vs.window.showInformationMessage(summary, {
                modal: true, detail: explain + '\n\n' + plan.paths.slice(0, 7).join('\n') + (plan.paths.length > 7 ? '\n…' : '')
            }, accept, choose);
            if (decision === accept) break;
            if (decision !== choose) return;
            await vs.window.showQuickPick(plan.paths, { title: summary, placeHolder: tr('只读文件清单', 'Read-only file list') });
        }
        const report = { turns: 0, saved: 0, kept: 0, changed: 0, rejected: 0, empty: 0 };
        const lang = language();
        try {
            await withProgress(tr('补写代码说明', 'Document existing code'), (progress, token) =>
                withClient(ctx, root, client => storage.fill(root, plan, baseline, {
                    dirty: () => dirty(root), ready: () => ready(root), refresh,
                    progress: (i, count) => progress.report({ message: (i + 1) + ' / ' + count, increment: i ? 100 / count : 0 }),
                    ask: sources => client.ask({ sources, lang }, token)
                }, token, lang, report)));
            announce(report);
        } catch (error) { announce(report, error); }
    });
}
// Never undo a different command or write through a user edit. Only the exact
// post-image of our single replacement is eligible for recovery.
async function restoreSelection(editor, doc, version, first, code, text, expected, original) {
    try {
        if (!ready(location(doc.uri).root) || doc.isClosed || doc.version !== version + 1 ||
            vs.window.activeTextEditor !== editor || c.normalize(doc.getText()) !== expected) return false;
        const last = first - 1 + code.split('\n').length - 1;
        const target = new vs.Range(first - 1, 0, last, doc.lineAt(last).text.length);
        if (c.normalize(doc.getText(target)) !== code) return false;
        return await editor.edit(edit => edit.replace(target, text)) && c.normalize(doc.getText()) === original;
    } catch { return false; }
}
async function rewrite(ctx, refresh) {
    const editor = vs.window.activeTextEditor;
    if (!editor) throw new Error('selection');
    const { doc, range, first, last, text, version, sel } = selection(editor);
    const { root, file } = location(doc.uri);
    const address = file + '   L' + first + (first !== last ? '–' + last : '');
    await exclusive(root, async () => {
        await storage.checked(root, file);
        const baseline = await storage.load(root);
        const original = c.normalize(doc.getText()), lang = language();
        const instruction = (await vs.window.showInputBox({
            title: 'Habitat · ' + address,
            prompt: tr('发送选区至 Codex，按要求替换并附上说明。', 'Send this selection to Codex, replace it and attach explanations.'),
            placeHolder: tr('描述预期行为', 'Describe the required behavior'),
            validateInput: value => value.trim().length > 4000 ? tr('请求过长', 'Request too long') : undefined
        }))?.trim();
        if (!instruction) return;
        const current = () => ready(root) && !doc.isClosed && doc.version === version && vs.window.activeTextEditor === editor &&
            editor.selection.isEqual(sel) && editor.selections.length === 1 && location(doc.uri).file === file;
        if (!current()) throw new Error('stale');
        await withProgress(tr('改写并生成说明', 'Write code and explanations'), (_, token) =>
            withClient(ctx, root, async client => {
                const body = await client.ask({ instruction, sources: [{ path: file, start: first, rows: text.split('\n') }], lang }, token);
                storage.check(token);
                if (typeof body?.replacement !== 'string' || !body.replacement.trim() || body.replacement.length > 100000 ||
                    /<<<(?:CODE|END|GUIDE)>>>|\x00|^\uFEFF|^\s*\x60{3}/.test(body.replacement)) throw new Error('format');
                const code = c.normalize(body.replacement).replace(/\n$/, '');
                const { notes, issues, firstIssue } = c.parse({ notes: body.notes }, [{ path: file, start: first, rows: code.split('\n') }], lang);
                if (!notes.length || issues.length || (c.nontrivial(code) && !notes.some(n => n.logic.length >= 2))) throw issueError(firstIssue);
                const lines = original.split('\n');
                lines.splice(first - 1, last - first + 1, ...code.split('\n'));
                const expected = lines.join('\n');
                if (expected.length > 250000) throw new Error('format');
                const verified = c.sourceIndex(expected).forSave(notes, file);
                if (verified.length !== notes.length) throw new Error('format');
                const merged = c.merge(baseline.book, verified, { revision: true,
                    replaced: code === text ? undefined : { path: file, digest: c.digest(text), first, last, original } });
                await storage.checked(root, file);
                storage.check(token);
                const valid = () => !token.isCancellationRequested && current();
                const apply = async commit => {
                    if (!valid()) throw new Error('stale');
                    if (code !== text && !await editor.edit(edit => edit.replace(range, code))) throw new Error('stale');
                    const edited = doc.version;
                    try {
                        if (doc.isClosed || c.normalize(doc.getText()) !== expected) throw new Error('stale');
                        if (commit) await commit(() => ready(root) && !doc.isClosed && doc.version === edited &&
                            !token.isCancellationRequested);
                    } catch (error) {
                        if (code === text) throw error;
                        const restored = await restoreSelection(editor, doc, version, first, code, text, expected, original);
                        throw new Error(restored ? 'restored' : 'partial');
                    }
                };
                if (merged.saved) await storage.withPrepared(root, baseline.raw, merged.book, valid, apply);
                else {
                    if ((await storage.load(root)).raw !== baseline.raw) throw new Error('stale');
                    await apply();
                }
                refresh();
                if (merged.kept) void vs.window.setStatusBarMessage(tr('已保留原有说明', 'Existing explanations preserved'), 4500);
            }));
    });
}
// Invoked by a participating VS Code agent after its own edit. It never invokes another model.
async function acceptAgentNotes(input, token, refresh) {
    const doc = active();
    if (!doc || !c.eligible(input?.file)) throw new Error('unsafe');
    const { root, file } = location(doc.uri);
    if (input.file !== file || typeof input.expected !== 'string' || !input.expected.trim() ||
        input.expected.length > 100000 || !Number.isInteger(input.first) || input.first < 1) throw new Error('range');
    const version = doc.version, text = c.normalize(doc.getText());
    if (text.length > 250000) throw new Error('unsafe');
    const index = c.sourceIndex(text);
    const expected = c.normalize(input.expected), rows = expected.split('\n');
    const last = input.first + rows.length - 1;
    if (last > index.rows.length || index.slice(input.first, last) !== expected) throw new Error('stale');
    return exclusive(root, async () => {
        await storage.checked(root, file);
        const baseline = await storage.load(root);
        const packet = c.parse({ notes: input.notes }, [{ path: file, start: input.first, rows }], language());
        const verified = index.forSave(packet.notes, file);
        if (packet.issues.length || !packet.notes.length || (c.nontrivial(expected) && !packet.notes.some(n => n.logic.length >= 2)) ||
            verified.length !== packet.notes.length)
            throw issueError(packet.firstIssue);
        const merged = c.merge(baseline.book, verified);

        storage.check(token);
        if (merged.saved) await storage.save(root, baseline.raw, merged.book, () => ready(root) && !token.isCancellationRequested &&
            active() === doc && doc.version === version && !doc.isClosed && location(doc.uri).file === file);
        refresh();
        return merged.saved;
    });
}

function activate(ctx) {
    const subscriptions = ctx.subscriptions;
    const changed = new vs.EventEmitter();
    const status = vs.window.createStatusBarItem('habitat.explanations', vs.StatusBarAlignment.Right, 25);
    status.name = tr('Habitat 说明', 'Habitat notes');
    status.command = 'habitat.toggle';
    let enabled = ctx.workspaceState.get('habitat.visible', true);
    let literal = ctx.workspaceState.get('habitat.walkthrough', false);
    let cache = new WeakMap();
    const state = () => {
        let visible = false;
        try { visible = c.eligible(location(active()?.uri).file); } catch { /* no local workspace */ }
        const doc = active(), entry = cache.get(doc);
        const review = enabled && doc && entry?.version === doc.version && entry.review;
        const count = review && review.missing + review.changed.size + review.checks.size;
        status.command = count ? 'habitat.review' : 'habitat.toggle';
        status.color = count ? new vs.ThemeColor('editorWarning.foreground') : undefined;
        status.text = count ? tr('Habitat · ' + count + ' 条待复核', 'Habitat · Review ' + count) :
            (enabled ? '$(book) ' : '$(eye-closed) ') + tr('Habitat 说明', 'Habitat notes');
        status.tooltip = count ? tr('未定位 ' + review.missing + ' 条，外层范围变化 ' + review.changed.size + ' 条，核对依据 ' + review.checks.size + ' 条。点击查看。',
            'Unresolved ' + review.missing + ' · Changed context ' + review.changed.size + ' · Review evidence ' + review.checks.size + '. Click to review.') :
            enabled ? tr('隐藏代码说明', 'Hide explanations') : tr('显示代码说明', 'Show explanations');
        if (visible) status.show(); else status.hide();
    };
    function refresh() {
        cache = new WeakMap();
        changed.fire(undefined);
        state();
    }
    function command(name, handler) {
        subscriptions.push(vs.commands.registerCommand('habitat.' + name, async (...params) => {
            try {
                if (!trusted()) throw new Error('unsafe');
                return await handler(...params);
            } catch (error) {
                if (error.message !== 'cancelled') void vs.window.showWarningMessage('Habitat · ' + explain(error));
            }
        }));
    }
    let watched = new Set(), observers = [], pending;
    function clearCalls() {
        clearTimeout(pending);
        for (const watcher of observers) watcher.dispose();
        observers = [];
        watched = new Set();
    }
    function changedCall(uri) {
        if (uri.scheme !== 'file' || ![...watched].some(file => path.relative(file, uri.fsPath) === '')) return;
        clearTimeout(pending);
        pending = setTimeout(refresh, 240);
    }
    function watchCalls(root, calls) {
        const files = new Set(calls.map(([a]) => path.join(root, a.path)));
        if (files.size === watched.size && [...files].every(f => watched.has(f))) return;
        clearCalls();
        watched = files;
        for (const full of files) {
            const file = path.relative(root, full).split(path.sep).join('/');
            // A path from an atlas is never a user-supplied glob.
            if (!/^[\p{L}\p{N}_./ -]+$/u.test(file)) continue;
            const watcher = vs.workspace.createFileSystemWatcher(new vs.RelativePattern(root, file));
            watcher.onDidChange(changedCall);
            watcher.onDidDelete(changedCall);
            watcher.onDidCreate(changedCall);
            observers.push(watcher);
        }
    }
    async function matchesCall(root, anchor) {
        try {
            const full = await storage.checked(root, anchor.path);
            const open = vs.workspace.textDocuments.find(d => d.isDirty && d.uri.scheme === 'file' &&
                path.relative(d.uri.fsPath, full) === '');
            const source = open ? open.getText() : (await storage.readSource(root, anchor.path)).text;
            return source.length <= 250000 && !!c.sourceIndex(source).locate(anchor);
        } catch { return false; }
    }
    async function read(doc) {
        const { root, file } = location(doc.uri);
        if (!c.eligible(file) || doc.lineCount > 250001 || doc.getText().length > 250000) return null;
        const cached = cache.get(doc);
        if (cached?.version === doc.version) return cached.data;
        const version = doc.version, entry = { version };
        const data = (async () => {
            await storage.checked(root, file);
            const { book, raw } = await storage.load(root);
            if (doc.isClosed || doc.version !== version || cache.get(doc) !== entry) return null;
            const inFile = book.notes.filter(n => n.anchor.path === file);
            if (!inFile.length) { if (doc === active()) state(); return null; }
            const index = c.sourceIndex(doc.getText());
            const located = index.notesFor(inFile, file);
            entry.review = c.review(inFile, located, index.rows);
            const calls = await storage.directCalls(root, file, located);
            if (doc.isClosed || doc.version !== version || cache.get(doc) !== entry) return null;
            if (doc === active()) watchCalls(root, calls);
            for (const [target, owners] of calls) {
                if (!await matchesCall(root, target)) {
                    for (const id of owners) if (!entry.review.changed.has(id) && !entry.review.checks.has(id))
                        entry.review.checks.set(id, { link: path.basename(target.path) });
                }
                if (doc.isClosed || doc.version !== version || cache.get(doc) !== entry) return null;
            }
            if (doc === active()) state();
            const notes = located.map(n => {
                const shown = c.view(n, literal);
                shown.automatic = c.automatic(n);
                if (shown.automatic || shown.evidence.length) shown.origin =
                    (shown.automatic ? tr('AI 生成 · ','AI · ') : '') + tr('源码定位 · 行为未经验证','Source references only · Behavior unverified');
                if (entry.review.changed.has(n.anchor.digest)) shown.text = tr('待复核 · ', 'Review · ') + shown.text;
                const hint = entry.review.checks.get(n.anchor.digest);
                if (hint?.link) shown.text = tr('核对关联 · ', 'Review link · ') + hint.link + ' · ' + shown.text;
                else if (hint) {
                    shown.detail = 'L' + hint.line + ' · ' + tr(...errors[hint.code]);
                    shown.text = tr('核对 L', 'Review L') + hint.line + ' · ' + shown.text;
                }
                shown.pending = !!hint || entry.review.changed.has(n.anchor.digest);
                return shown;
            }).sort((a, b) => a.anchor.first - b.anchor.first);
            return { root, file, version, notes, index, snapshot:raw };
        })();
        entry.data = data;
        cache.set(doc, entry);
        return data;
    }
    const selector = { scheme: 'file' };
    const find = (data, line) => data?.notes.filter(n => n.anchor.first <= line && line <= n.anchor.last)
        .sort((a, b) => (a.anchor.last - a.anchor.first) - (b.anchor.last - b.anchor.first))[0];
    subscriptions.push(status, changed, {dispose:clearCalls},
        vs.window.onDidChangeActiveTextEditor(() => { clearCalls(); refresh(); }),
        vs.workspace.onDidChangeTextDocument(e => changedCall(e.document.uri)),
        vs.workspace.onDidCloseTextDocument(d => changedCall(d.uri)),
        vs.workspace.onDidChangeWorkspaceFolders(() => { clearCalls(); refresh(); }));
    const watch = vs.workspace.createFileSystemWatcher('**/.habitat/{project.hab,atlas.json}');
    subscriptions.push(watch, watch.onDidChange(refresh), watch.onDidCreate(refresh), watch.onDidDelete(refresh));
    subscriptions.push(vs.languages.registerCodeLensProvider(selector, {
        onDidChangeCodeLenses: changed.event,
        async provideCodeLenses(doc, token) {
            if (!enabled || !trusted()) return [];
            try {
                const data = await read(doc);
                if (!data || token.isCancellationRequested || !enabled || !trusted() || data.version !== doc.version) return [];
                return data.notes.map(n => {
                    const point = doc.lineAt(n.anchor.first - 1).range.start;
                    return new vs.CodeLens(new vs.Range(point, point), {
                        title: (n.pending ? '$(warning) ' : n.automatic ? 'AI · ' : '') + n.text.replace(/\$\(/g, '$ ('), command: 'habitat.inspect',
                        tooltip: [...(n.detail ? [n.detail] : []), ...(n.origin ? [n.origin] : []), n.text, ...n.logic.map((s, i) => (n.evidence[i + 1] ? 'L' + n.evidence[i + 1] + '  ' : '') + s)].join('\n'),
                        arguments: [n.anchor.digest, doc.uri.toString(), doc.version]
                    });
                });
            } catch { return []; } // A passive open never starts a task or rewrites a damaged book.
        }
    }));
    subscriptions.push(vs.languages.registerHoverProvider(selector, {
        async provideHover(doc, position, token) {
            if (!enabled || !trusted()) return;
            try {
                const data = await read(doc);
                if (!data || token.isCancellationRequested || !enabled || !trusted() || doc.version !== data.version) return;
                const note = find(data, position.line + 1);
                if (!note || note.anchor.first !== position.line + 1) return;
                const md = new vs.MarkdownString();
                md.isTrusted = false;
                if (note.detail) { md.appendText(note.detail); md.appendMarkdown('\n\n'); }
                if (note.origin) { md.appendText(note.origin); md.appendMarkdown('\n\n'); }
                md.appendText(note.text);
                for (const [i, text] of note.logic.entries()) {
                    md.appendMarkdown('\n\n');
                    if (note.evidence[i + 1]) md.appendMarkdown('**L' + note.evidence[i + 1] + '**  ');
                    md.appendText(text);
                }
                return new vs.Hover(md, doc.lineAt(position.line).range);
            } catch { return; }
        }
    }));
    command('toggle', async () => {
        enabled = !enabled; refresh(); await ctx.workspaceState.update('habitat.visible', enabled);
    });
    command('style', async () => {
        literal = !literal; refresh(); await ctx.workspaceState.update('habitat.walkthrough', literal);
        vs.window.setStatusBarMessage(literal ? tr('代码翻译 · 缺少译文时保留原说明', 'Walkthrough · Original notes shown if unavailable') :
            tr('Habitat 风格', 'Habitat reference'), 3500);
    });
    command('review', async () => {
        const editor = vs.window.activeTextEditor, doc = editor?.document;
        if (!doc) return;
        const {root,file} = location(doc.uri);
        const version = doc.version, originalSelection = editor.selection;
        const originalViewport = editor.visibleRanges?.[0];
        const current = () => ready(root) && !doc.isClosed && doc.version === version &&
            vs.window.activeTextEditor === editor && active() === doc && location(doc.uri).root === root;
        if (!c.eligible(file) || doc.getText().length > 250000 || !current()) throw new Error('unsafe');
        const data = await read(doc);
        const baseline = await storage.load(root);
        const hints = await storage.recovery(root);
        if (!current() || !editor.selection.isEqual(originalSelection)) throw new Error('stale');
        const rows = c.reviewList(baseline.book,file,doc.getText(),hints,
            data?.snapshot === baseline.raw ? cache.get(doc)?.review : undefined);
        if (!rows.length) {
            await vs.window.showInformationMessage(tr('当前文件没有待核对的说明。','No pending notes in this file.'));
            return;
        }
        const labels = {
            LOCATED:tr('已定位','Located'),
            MULTIPLE:tr('多处匹配','Multiple matches'), LIMIT:tr('查找受限','Search limit'),
            CHANGED:tr('实现已变','Source changed'), CONTEXT:tr('条件已变','Context changed'),
            LINK:tr('核对关联','Review link'), CLAIM:tr('核对依据','Review evidence')
        };
        const rangeName = a => 'L' + a.first + (a.last > a.first ? '–' + a.last : '');
        const items = rows.map(row => ({
            label: row.note.text.replace(/\$\(/g, '$ ('),
            description: labels[row.reason] + '   ' + (row.current ? rangeName(row.current) :
                tr('原 ', 'Was ') + rangeName(row.note.anchor)) + (row.candidate ? tr('    候选 ', '    Suggested ') + rangeName(row.candidate) : ''),
            detail: row.check?.link || (row.check?.code ? tr(...errors[row.check.code]) :
                row.note.logic.map(s => s.replace(/\$\(/g, '$ (')).join('   ')),
            row
        }));
        const chosen = await vs.window.showQuickPick(items, {title: tr('核对说明','Review notes') + '  ·  ' + path.basename(file),
            placeHolder: tr('先查看位置，确认后才会关联。也可先选中目标代码。','Preview a candidate or select a target before review. Changes require confirmation.'),
            matchOnDescription:true, matchOnDetail:true});
        if (!chosen) return;
        if (!current() || !editor.selection.isEqual(originalSelection)) throw new Error('stale');
        const {note,reason,candidate,current:verified,condition} = chosen.row;
        const adopt = condition >= 0;
        const show = a => {
            const range = new vs.Range(a.first-1,0,a.last-1,doc.lineAt(a.last-1).text.length);
            editor.selection = new vs.Selection(range.start,range.end);
            editor.revealRange(range,vs.TextEditorRevealType.InCenterIfOutsideViewport);
        };
        if (editor.selections.length !== 1) throw new Error('selection');
        if (verified) { show(verified); if (!adopt) return; }
        const detail = [note.text,...note.logic,...(note.translation ? ['\n'+note.translation.text,...note.translation.logic] : [])].join('\n');
        if (originalSelection.isEmpty && candidate) show(candidate);
        if (editor.selection.isEmpty) {
            await vs.window.showInformationMessage(labels[reason] + ' · ' +
                tr('关联前请先选中目标代码。','Select the target lines before linking.'), {modal:true,detail});
            return;
        }
        const sel = selection(editor,100000);

        const next = (adopt ? c.acceptContext : c.relink)(baseline.book,note,file,doc.getText(),sel.first,sel.last);
        const accept = adopt ? tr('采用当前条件','Accept current context') : tr('关联到 ','Link to ') + rangeName(sel);
        const prompt = adopt ? tr('原说明仍适用于当前条件吗？','Does the note still apply here?') :
            tr('原文是否仍适用于选区？','Does the original still describe this selection?');
        const body = adopt ? (condition > 0 ? 'L' + condition + '   ' + doc.lineAt(condition - 1).text.trim() :
            tr('未识别到外层条件。','No enclosing condition detected.')) + '\n\n' + detail :
            detail + '\n\n' + tr('保留说明，清除旧依据行。源码保持不变。','Keep the wording and clear old line references. Source stays unchanged.');
        const answer = await vs.window.showInformationMessage(prompt,{modal:true,detail:body},accept);

        if (answer !== accept) {
            if (current() && (adopt || originalSelection.isEmpty) && editor.selection.isEqual(sel.sel)) {
                editor.selection = originalSelection;
                if (originalViewport) editor.revealRange(originalViewport,vs.TextEditorRevealType.AtTop);
            }
            return;
        }
        const unchanged = () => current() && editor.selections.length === 1 && editor.selection.isEqual(sel.sel);
        // Check synchronously as well. A queued selection notification from
        // preview can otherwise mask a changed selection during the file check.
        if (!unchanged()) throw new Error('stale');
        const written = await exclusive(root,async () => {
            await storage.checked(root,file);
            return storage.save(root,baseline.raw,next,unchanged);
        });
        refresh();
        const undo = adopt ? tr('撤销','Undo') : tr('撤销关联','Undo link');
        const action = await vs.window.showInformationMessage(adopt ? tr('已更新条件记录。','Context updated.') :
            tr('说明已关联到 ','Note linked to ') + rangeName(sel),undo);
        if (action !== undo) return;
        await exclusive(root,() => storage.save(root,written,baseline.book,() => ready(root)));
        refresh();
    });
    command('inspect', async (key, uri, version) => {
        const doc = active();
        if (!doc || (key && (doc.uri.toString() !== uri || doc.version !== version))) throw new Error('stale');
        const data = await read(doc);
        if (!data || doc !== active() || doc.version !== data.version) return;
        const note = key ? data.notes.find(n => n.anchor.digest === key) : find(data, vs.window.activeTextEditor.selection.active.line + 1);
        if (!note) return;
        const items = [note.text, ...note.logic].map((label, i) => ({
            label: label.replace(/\$\(/g, '$ ('), description: note.evidence[i] ? 'L' + note.evidence[i] :
                'L' + note.anchor.first + '–' + note.anchor.last, line: note.evidence[i] || note.anchor.first
        }));
        const external = await storage.links(data.root, note.anchor, data.index, data.notes);
        for (const test of [false, true]) {
            const group = external.filter(link => !!link.test === test);
            if (!group.length) continue;
            const title = test ? tr('相关测试', 'Related tests') : tr('相关实现', 'Implementation');
            items.push({ label: title + '  ' + group.length, kind: vs.QuickPickItemKind.Separator });
            for (const link of group) {
                const clean = value => value.replace(/[\u0000-\u001f\u007f]/g, ' ').replace(/\$\(/g, '$ (');
                items.push({
                    label: (test ? '$(beaker) ' : '$(go-to-file) ') + clean(link.title),
                    description: link.anchor.path === link.title ? '' : clean(link.anchor.path),
                    anchor: link.anchor
                });
            }
        }

        if (active() !== doc || doc.version !== data.version) return;
        const picked = await vs.window.showQuickPick(items, { title: 'Habitat · ' + data.file,
            placeHolder: note.detail || note.origin || tr('定位依据行', 'Go to the supporting statement'), matchOnDescription: true });
        if (!picked || picked.kind === vs.QuickPickItemKind.Separator) return;
        if (doc.isClosed || doc !== active() || doc.version !== data.version || !trusted()) throw new Error('stale');
        let dest = doc, line = picked.line;
        if (picked.anchor) {
            const full = await storage.checked(data.root, picked.anchor.path);
            dest = await vs.workspace.openTextDocument(vs.Uri.file(full));
            if (dest.getText().length > 250000) throw new Error('unsafe');
            const at = c.sourceIndex(dest.getText()).locate(picked.anchor);
            if (!at || doc.isClosed || active() !== doc || doc.version !== data.version || !trusted()) throw new Error('stale');
            line = at.first;
        }
        const text = dest.lineAt(line - 1);
        await vs.window.showTextDocument(dest, { selection: new vs.Range(text.range.start, text.range.end), preview: false });
    });
    command('documentScope', uri => fill(ctx, false, uri, refresh));
    command('documentProject', () => fill(ctx, true, undefined, refresh));
    command('rewrite', () => rewrite(ctx, refresh));
    if (vs.lm?.registerTool) subscriptions.push(vs.lm.registerTool('habitat_documentCode', {
        prepareInvocation() {
            return { invocationMessage: tr('核对说明依据', 'Checking code references'),
                confirmationMessages: { title: tr('保存代码说明', 'Save code explanations'),
                    message: tr('仅更新当前文件在 .habitat/project.hab 中的说明，保留人工修改。',
                        'Update notes for the active file in .habitat/project.hab. Preserve manual edits.') } };
        },
        async invoke(options, token) {
            try {
                const saved = await acceptAgentNotes(options.input, token, refresh);
                return new vs.LanguageModelToolResult([new vs.LanguageModelTextPart('Saved ' + saved + ' explanation(s). Source unchanged.')]);
            } catch (error) { throw new Error(explain(error)); }
        }
    }));
    state();
}
async function deactivate() {
    for (const client of clients) await client.close();
    clients.clear();
}
module.exports = { activate, deactivate };
