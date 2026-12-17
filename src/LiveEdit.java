package habitat;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.event.DocumentEvent;
import com.intellij.openapi.editor.event.DocumentListener;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;

import java.util.UUID;

/**
 * One replacement in one editor document. All entry points run on the EDT.
 * Model output never supplies a path or a write offset. A user change inside
 * the live span ends our ownership permanently, even if it is later undone.
 */
public final class LiveEdit {
    private final Project project;
    private final Editor editor;
    private final Document document;
    private final VirtualFile file;
    private final String path;
    private final String group = "Habitat.Live." + UUID.randomUUID();
    private final Disposable binding = Disposer.newDisposable();
    private final Frame stream = new Frame();
    private final String original;
    private String owned;
    private int left;
    private int updates;
    private boolean writing, conflict, finished, disposed, restored;
    private String state = "等待代码";
    private final DocumentListener listener = new DocumentListener() {
        @Override public void documentChanged(DocumentEvent event) {
            if (writing || disposed || conflict || restored) return;
            int position = event.getOffset();
            int oldSize = event.getOldLength();
            int shift = shiftFor(left, owned.length(), position, oldSize, event.getNewLength());
            if (shift == Integer.MIN_VALUE) {
                lose("目标已变化，已保留当前内容与候选修改");
            } else {
                left += shift;
            }
        }
    };

    public LiveEdit(Project project, Editor editor, int start, int end) {
        this.project = project;
        this.editor = editor;
        this.document = editor.getDocument();
        if (start < 0 || end < start || end > document.getTextLength()) {
            throw new IllegalArgumentException("选区已过期");
        }
        this.file = FileDocumentManager.getInstance().getFile(document);
        this.path = file == null ? null : file.getPath();
        left = start;
        original = owned = slice(start, end);
        document.addDocumentListener(listener, binding);
        if (editor.isViewer() || !ready()) lose("文件不可写，已保留候选修改");
    }

    // Half-open spans. Insertions exactly before/after the span belong to
    // the user and remain outside every replacement (including restore).
    static int shiftFor(int start, int width, int at, int removed, int added) {
        if (width == 0 && start == at && removed == 0) return Integer.MIN_VALUE;
        if (at + removed <= start) return added - removed;
        if (at >= start + width) return 0;
        return Integer.MIN_VALUE;
    }

    public void feed(String delta) {
        if (finished || disposed || delta == null || delta.isEmpty()) return;
        int before = stream.length();
        stream.accept(delta);
        if (conflict) return;
        if (stream.invalid) {
            finish(false);
            return;
        }
        if (stream.length() == before) return;
        String next = stream.text();
        if (updates == 0 && next.isBlank()) return;
        if (editor.isDisposed()) {
            finish(false);
            return;
        }
        if (write(next, false)) {
            state = stream.ended ? "等待生成确认" : "正在写入";
        }
    }

    public void finish(boolean completed) {
        if (finished || disposed) return;
        finished = true;
        if (project.isDisposed()) { lose("工程已关闭，无法还原未完成的片段"); return; }
        if (conflict) return;
        if (completed && stream.complete() && !stream.text().isBlank() && stream.text().equals(owned)) {
            state = original.equals(owned) ? "内容未变" : "已写入，支持还原";
        } else if (restore()) {
            state = completed || stream.invalid ? "代码不完整，已保留原文" : "已中断，已保留原文";
        }
    }

    public boolean restore() {
        if (disposed || conflict) return false;
        if (restored) return true;
        finished = true;
        if (!original.equals(owned) && !write(original, true)) return false;
        restored = true;
        state = "已还原";
        return true;
    }

    private String slice(int a, int b) {
        return document.getImmutableCharSequence().subSequence(a, b).toString();
    }

    private boolean ready() {
        if (project.isDisposed() || file == null || !file.isValid() || !file.isWritable()
                || !file.isInLocalFileSystem() || !path.equals(file.getPath())
                || !document.isWritable() || document.isInBulkUpdate()) return false;
        FileDocumentManager manager = FileDocumentManager.getInstance();
        if (manager.getCachedDocument(file) != document || manager.getFile(document) != file) return false;
        return left >= 0 && offset() <= document.getTextLength()
                && document.getRangeGuard(left, offset()) == null
                && owned.equals(slice(left, offset()));
    }

    private void lose(String text) {
        conflict = true;
        state = text;
    }

    private boolean write(String next, boolean reverting) {
        if (disposed || conflict) return false;
        if (owned.equals(next)) return true;
        String key = reverting ? group + ".restore" : group;
        try {
            WriteCommandAction.writeCommandAction(project)
                    .withName(reverting ? "还原 Habitat 写入" : "Habitat 结对写入")
                    .withGroupId(key)
                    .shouldRecordActionForActiveDocument(false)
                    .run(() -> {
                        if (conflict || disposed || !ready()) {
                            lose("文件或选区已变化，未覆盖当前内容");
                            return;
                        }
                        writing = true;
                        try {
                            // Append only the new suffix after the first replacement.
                            if (!reverting && updates > 0 && next.startsWith(owned)) {
                                document.insertString(offset(), next.substring(owned.length()));
                            } else {
                                document.replaceString(left, offset(), next);
                            }
                            owned = next;
                            if (!reverting) updates++;
                        } finally {
                            writing = false;
                        }
                        if (!ready()) lose("检测到其他编辑，停止写入");
                    });
        } catch (com.intellij.openapi.progress.ProcessCanceledException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            lose("写入失败，已保留候选修改。请检查文件状态");
        }
        if (!conflict && !owned.equals(next)) lose("写入未执行，已保留候选修改");
        return !conflict;
    }

    boolean completeCandidate(){return stream.complete()&&!candidate().isBlank();}
    boolean canRestore(){return !disposed&&!conflict&&!restored&&ready();}
    boolean changed(){return !original.equals(owned)&&!restored;}
    public boolean conflict() { return conflict; }
    public String candidate() { return stream.text(); }
    public int updates() { return updates; }
    public String status() { return state; }
    public int offset() { return left + owned.length(); }
    public int start() { return left; }

    public void dispose() {
        if (disposed) return;
        try {
            if (!finished && !project.isDisposed()) finish(false);
        } finally {
            disposed = true;
            Disposer.dispose(binding);
        }
    }

    /** A bounded, single-frame decoder. Undecided suffixes never enter the editor. */
    static final class Frame {
        private static final String BEGIN = "<<<CODE>>>";
        private static final String END = "<<<END>>>";
        private static final int LIMIT = 120000;
        private final StringBuilder result = new StringBuilder();
        private String carry = "";
        private boolean started, ended, invalid;

        String text() { return result.toString(); }
        int length() { return result.length(); }
        boolean invalid() { return invalid; }
        boolean complete() { return ended && !invalid; }

        void accept(String delta) {
            if (invalid || ended || delta.isEmpty()) return;
            String input = carry + delta;
            carry = "";
            if (!started) {
                int at = input.indexOf(BEGIN);
                if (at < 0) {
                    carry = input.substring(Math.max(0, input.length() - BEGIN.length() + 1));
                    return;
                }
                started = true;
                input = input.substring(at + BEGIN.length());
            }
            int close = input.indexOf(END);
            if (close >= 0) {
                input = input.substring(0, close);
                ended = true;
            }
            if (input.contains(BEGIN) || input.contains("```") || input.indexOf(0) >= 0) {
                invalid = true;
                return;
            }
            if (!ended) {
                int n = safePrefix(input);
                carry = input.substring(n);
                input = input.substring(0, n);
            }
            if (result.length() + input.length() > LIMIT) {
                invalid = true;
                return;
            }
            result.append(input.replace("\r\n", "\n").replace('\r', '\n'));
        }

        private static int safePrefix(String input) {
            int n = input.length();
            if (n == 0) return 0;
            char last = input.charAt(n - 1);
            if (last == '\r' || Character.isHighSurrogate(last)) return n - 1;
            for (String marker : new String[]{END, BEGIN, "```"}) {
                for (int k = Math.min(n, marker.length() - 1); k > 0; --k) {
                    if (input.regionMatches(n - k, marker, 0, k)) return n - k;
                }
            }
            return n;
        }
    }
}

