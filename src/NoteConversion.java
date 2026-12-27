package habitat;

import com.intellij.codeInsight.hint.HintManager;
import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.command.undo.*;
import com.intellij.openapi.editor.*;
import com.intellij.openapi.fileEditor.*;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.vfs.*;
import com.intellij.psi.*;
import com.intellij.psi.util.PsiTreeUtil;
import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;
import static habitat.AtlasData.Anchor;
import static habitat.AtlasData.digest;
import static habitat.ProjectNotes.Note;
import static habitat.ProjectNotes.Embedded;

/** Explicit editor operations only. A folded comment is still source until the user moves it. */
public final class NoteConversion {
    enum Op {
        REVISE(Lang.EN?"Rewrite with explanations":"改写并生成说明"),
        IMPORT(Lang.t("转换为代码说明")), EXPORT(Lang.t("嵌入源码")), EXTEND(Lang.t("扩展说明到选区")), DRAFT(Lang.t("嵌入源码")), KEEP(Lang.t("保留说明")), RELINK(Lang.t("重新关联说明"));
        final String name;
        Op(String name){this.name=name;}
    }
    private abstract static class Action extends DumbAwareAction {
        private final Op op;
        Action(Op op){this.op=op;}
        @Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.EDT;}
        @Override public void update(AnActionEvent e){
            switch(op){
                case IMPORT -> Lang.action(e,"Convert comment to note","Move the comment into the .hab file");
                case EXPORT -> Lang.action(e,"Embed note in source","Write the note as a source comment");
                case EXTEND -> Lang.action(e,"Extend note to selection","Include the selection in the note’s range");
            }
            var ed=e.getData(CommonDataKeys.EDITOR);
            boolean active=e.getProject()!=null&&ed!=null&&!ed.isDisposed()&&!ed.isViewer()&&
                    offered(e.getProject().getServiceIfCreated(NoteLayer.class),ed,op);
            e.getPresentation().setEnabledAndVisible(active);
        }
        @Override public void actionPerformed(AnActionEvent e){
            var editor=e.getData(CommonDataKeys.EDITOR);
            var project=e.getProject();
            if(project!=null&&editor!=null)run(project.getService(NoteLayer.class),editor,op,null);
        }
    }
    public static final class Import extends Action {public Import(){super(Op.IMPORT);}}
    public static final class Export extends Action {public Export(){super(Op.EXPORT);}}
    public static final class Extend extends Action {public Extend(){super(Op.EXTEND);}}

    // 菜单只显示当前可用的方向。实际写入前仍要用 PSI 核对整段注释。
    static boolean offered(NoteLayer layer,Editor editor,Op op){
        var d=editor.getDocument();
        var file=FileDocumentManager.getInstance().getFile(d);
        if(file==null||!file.isInLocalFileSystem()||!d.isWritable()||d.getTextLength()>ProjectFiles.MAX_CHARS)return false;
        var sel=editor.getSelectionModel();
        int start=sel.hasSelection()?sel.getSelectionStart():editor.getCaretModel().getOffset();
        int first=d.getLineNumber(start)+1;
        int last=sel.hasSelection()?d.getLineNumber(Math.max(start,sel.getSelectionEnd()-1))+1:first;
        if(op!=Op.EXTEND){
            String marker;
            try{marker=prefix(file.getName());}catch(IllegalArgumentException e){return false;}
            if(op==Op.IMPORT){
                var project=editor.getProject();
                if(project!=null){
                    var psi=PsiDocumentManager.getInstance(project).getCachedPsiFile(d);
                    if(psi!=null&&PsiDocumentManager.getInstance(project).isCommitted(d)){
                        var at=psi.findElementAt(start);
                        if(at instanceof PsiComment||at!=null&&PsiTreeUtil.getParentOfType(at,PsiComment.class)!=null)return true;
                    }
                }
                String line=d.getImmutableCharSequence().subSequence(d.getLineStartOffset(first-1),d.getLineEndOffset(first-1)).toString();
                return line.contains(marker)||marker.equals("//")&&(line.contains("/*")||line.stripLeading().startsWith("*"));
            }
        }
        if(op==Op.EXTEND&&!sel.hasSelection()||layer==null)return false;
        if(!layer.visible)return !layer.book.all().isEmpty();
        if(layer.seen!=editor)return false;
        return layer.marks.stream().anyMatch(i->i.isValid()&&i.getRenderer() instanceof NoteLayer.Label l&&
                !l.note.anchor().digest().isBlank()&&l.note.anchor().first()<=last&&l.note.anchor().last()>=first);
    }

    record Token(int start,int end){}
    record Change(int at,String remove,String insert,List<Note> from,List<Note> to,Embedded forget,Embedded remember){
        String result(String text){return text.substring(0,at)+insert+text.substring(at+remove.length());}
    }
    record Rows(String text,int[] starts){
        Rows(String text){this(text,offsets(text));}
        private static int[] offsets(String text){
            int[] offsets=new int[(int)text.chars().filter(c->c=='\n').count()+1];
            for(int p=0,i=1;p<text.length();p++)if(text.charAt(p)=='\n')offsets[i++]=p+1;
            return offsets;
        }
        int line(int offset){int pos=Arrays.binarySearch(starts,offset);return pos<0?-pos-1:pos+1;}
        int start(int line){return starts[line-1];}
        int end(int line){return line==starts.length?text.length():starts[line]-1;}
        String row(int line){return text.substring(start(line),end(line));}
        Anchor bind(String file,int first,int last,String label){
            if(first<1||first>last||last>starts.length)throw bad(Lang.t("请同时选择注释和对应代码"));
            String code=text.substring(start(first),end(last));
            if(code.isBlank()||code.length()>100000)throw bad(Lang.t("请选择一段较短的非空代码"));
            var a=new Anchor(file,first,last,digest(code),label);
            if(new SourceIndex(text).resolve(a,true).link()==null)
                throw bad(Lang.t("代码存在多处匹配，请扩大选区"));
            return a;
        }
    }
    private static IllegalArgumentException bad(String why){return new IllegalArgumentException(why);}
    private static final Pattern SPECIAL=Pattern.compile(
            "(?i)^(?:!|@|region\\b|endregion\\b|pragma\\b|noqa\\b|type\\s*:|fmt\\s*:|isort\\s*:|"+
            "noinspection\\b|noinspection:|pylint\\b|mypy\\b|ruff\\b|eslint\\b|prettier\\b|go:|line\\s+\\S+:\\d|"+
            "NOCHECK|language\\s*=|.*(?:coding\\s*[:=]|SPDX-|copyright|formatter:|suppresswarnings|nosonar))");
    private static String prefix(String file){
        return switch(file.substring(file.lastIndexOf('.')+1).toLowerCase(Locale.ROOT)){
            case "py","pyi"->"#";
            case "java","kt","kts","scala","js","ts","mjs","cs","swift","go","rs","cpp","cc","hpp","c","h"->"//";
            default->throw bad(Lang.t("当前文件类型不支持注释转换"));
        };
    }
    private static List<Token> tokens(NoteLayer layer,VirtualFile vf,String text){
        return ReadAction.computeBlocking(()->{
            var psi=PsiFileFactory.getInstance(layer.project).createFileFromText(vf.getName(),vf.getFileType(),text);
            if(psi==null||psi instanceof PsiPlainTextFile)throw bad(Lang.t("IDE 无法识别此类文件中的注释"));
            var found=new ArrayList<Token>();
            for(var comment:PsiTreeUtil.findChildrenOfType(psi,PsiComment.class)){
                var r=comment.getTextRange();
                found.add(new Token(r.getStartOffset(),r.getEndOffset()));
            }
            found.sort(Comparator.comparingInt(Token::start));
            return found;
        });
    }

    // 一段只允许包含真正的注释和空白。字符串、代码片段和控制工具行为的指令不参与转换。
    static List<String> bodies(String text,List<Token> tokens,int start,int end,String prefix){
        int at=start;
        var lines=new ArrayList<String>();
        for(var t:tokens){
            if(t.end<=start||t.start>=end)continue;
            if(t.start<at||t.end>end||!text.substring(at,t.start).isBlank())throw bad(Lang.t("选区内含有代码，已保留原文"));
            String raw=text.substring(t.start,t.end);
            if(raw.startsWith(prefix))raw=raw.substring(prefix.length());
            else if(prefix.equals("//")&&raw.startsWith("/*")&&raw.endsWith("*/")&&raw.length()>=4)
                raw=raw.substring(2,raw.length()-2).replaceAll("(?m)^\\h*\\*+\\h?","");
            else throw bad(Lang.t("不支持此注释格式"));
            if(raw.matches("(?s).*\\\\u+[0-9a-fA-F]{4}.*")||raw.stripTrailing().endsWith("\\"))
                throw bad(Lang.t("此注释可能影响源码解析，已保留原文"));
            for(String part:raw.lines().toList()){
                String line=part.strip();
                if(SPECIAL.matcher(line).find())throw bad(Lang.t("文件声明、版权和工具指令保留在源码中"));
                if(!line.isEmpty())lines.add(line);
            }
            at=t.end;
        }
        if(!text.substring(at,end).isBlank()||lines.isEmpty())throw bad(Lang.t("当前位置无可转换的注释"));
        return lines;
    }
    private record Content(String title,String text,List<String> steps){}
    private static Content decode(List<String> rows){
        int start=0;
        String title="";
        String head=rows.getFirst();
        if(rows.size()>1&&head.startsWith("【")&&head.endsWith("】")&&head.length()>2){
            title=head.substring(1,head.length()-1);start++;
        }
        var steps=new ArrayList<String>();
        int count=rows.size()-start-1;
        if(count>=1&&count<=5){
            for(int i=0;i<count;i++){
                String row=rows.get(start+1+i);
                if(!row.startsWith("①②③④⑤".charAt(i)+" ")){steps.clear();break;}
                steps.add(row.substring(2).strip());
            }
        }
        String text=steps.isEmpty()?String.join(" ",rows.subList(start,rows.size())):rows.get(start);
        return new Content(title,text.replaceAll("\\h+"," "),List.copyOf(steps));
    }
    private static String encode(Note note,String indent,String prefix){
        var lines=new ArrayList<String>();
        if(!note.anchor().label().isBlank())lines.add("【"+note.anchor().label()+"】");
        lines.add(note.text());
        int i=0;
        for(String step:note.logic())lines.add("①②③④⑤".charAt(i++)+" "+step);
        var result=new StringBuilder();
        for(String line:lines)result.append(indent).append(prefix).append(' ').append(line).append('\n');
        return result.toString();
    }
    private static Note pick(List<Note> here,int first,int last,Op op,Note explicit){
        if(explicit!=null){
            if(here.contains(explicit))return explicit;
            throw bad(Lang.t("说明已变化，请重新选择"));
        }
        var candidates=here.stream().filter(n->n.anchor().first()<=last&&n.anchor().last()>=first).toList();
        if(candidates.isEmpty())throw bad(Lang.t("请选择对应代码，或右键单击说明"));
        if(candidates.size()==1)return candidates.getFirst();
        var exact=candidates.stream().filter(n->n.anchor().first()==first&&
                (op==Op.EXTEND||first==last||n.anchor().last()==last)).toList();
        if(exact.size()==1)return exact.getFirst();
        throw bad(Lang.t("此处有多条说明，请右键单击目标说明"));
    }
    private static Note original(List<Note> stored,Note located){
        return stored.stream().filter(n->n.anchor().path().equals(located.anchor().path())&&
                n.anchor().digest().equals(located.anchor().digest())).findFirst().orElseThrow();
    }

    static Change prepare(Op op,String file,String text,int first,int last,Note explicit,List<Note> stored,
                          java.util.function.Function<String,List<Token>> parse){
        return prepare(op,file,text,first,last,explicit,stored,List.of(),parse);
    }
    static Change prepare(Op op,String file,String text,int first,int last,Note explicit,List<Note> stored,
                          List<Embedded> refs,java.util.function.Function<String,List<Token>> parse){
        return prepare(op,file,text,first,last,explicit,stored,refs,parse,false);
    }
    static Change prepare(Op op,String file,String text,int first,int last,Note explicit,List<Note> stored,
                          List<Embedded> refs,java.util.function.Function<String,List<Token>> parse,boolean literal){
        if(!ProjectFiles.accepted(file)||text.length()>ProjectFiles.MAX_CHARS)throw bad(Lang.t("请选择工程内的源码"));
        if(op==Op.DRAFT){
            // 新写的说明可以直接嵌入，沿用导出的注释核验，避免先写入一条中间记录。
            var draft=ProjectNotes.validated(Objects.requireNonNull(explicit));
            if(!ProjectNotes.locate(List.of(draft),file,text).equals(List.of(draft)))
                throw bad(Lang.t("代码位置已改变或有重复，请重新选择"));
            if(ProjectNotes.locate(stored,file,text).stream().anyMatch(n->n.anchor().first()==draft.anchor().first()))
                throw bad(Lang.t("此处已有说明，请在原说明中选择「嵌入源码」"));
            var source=new ArrayList<>(stored);
            source.add(draft);
            var change=prepare(Op.EXPORT,file,text,first,last,draft,source,refs,parse,literal);
            return new Change(change.at,change.remove,change.insert,change.from.stream().filter(n->!n.equals(draft)).toList(),
                    change.to,change.forget,change.remember);
        }
        var rows=new Rows(text);
        var here=ProjectNotes.locate(stored,file,text);
        var from=new ArrayList<Note>();
        var to=new ArrayList<Note>();
        int at;
        Embedded forget=null,remember=null;
        String remove="",insert="";
        if(op==Op.IMPORT){
            String prefix=prefix(file);
            var tokens=parse.apply(text);
            var head=tokens.stream().filter(t->rows.line(t.start)<=first&&rows.line(t.end-1)>=first)
                    .findFirst().orElseThrow(()->bad(Lang.t("请将光标移至注释所在行")));
            int begin=rows.line(head.start),end=rows.line(head.end-1);
            String left=text.substring(rows.start(begin),head.start);
            boolean inline=!left.isBlank();
            if(!text.substring(head.end,rows.end(end)).isBlank()||inline&&begin!=end)
                throw bad(Lang.t("仅支持独立注释和行尾注释，代码间的注释保持不变"));
            if(inline){
                at=rows.start(begin)+left.stripTrailing().length();
                remove=text.substring(at,rows.end(end));
            }else{
                // 相邻的独立行注释合并为一段。选中代码时，末行就是说明的边界。
                if(first==last&&text.startsWith(prefix,head.start)){
                    for(int k=tokens.indexOf(head)-1;k>=0;k--){
                        var t=tokens.get(k);
                        if(rows.line(t.end-1)!=begin-1||!text.startsWith(prefix,t.start)
                                ||!text.substring(rows.start(begin-1),t.start).equals(left))break;
                        begin--;
                    }
                }
                for(int k=tokens.indexOf(head)+1;k<tokens.size();k++){
                    var t=tokens.get(k);
                    if(rows.line(t.start)!=end+1||!text.substring(rows.start(end+1),t.start).isBlank()
                            ||!text.substring(t.end,rows.end(rows.line(t.end-1))).isBlank())break;
                    if(first!=last&&end>=last)break;
                    end=rows.line(t.end-1);
                }
                while(end<rows.starts.length&&rows.row(end+1).isBlank())end++;
                if(end==rows.starts.length)throw bad(Lang.t("注释下方没有可关联的代码"));
                at=rows.start(begin);
                remove=text.substring(at,rows.start(end+1));
            }
            if(remove.length()>8192)throw bad(Lang.t("注释过长，请分段转换"));
            var content=decode(bodies(text,tokens,at,at+remove.length(),prefix));
            var after=new Rows(text.substring(0,at)+text.substring(at+remove.length()));
            int until=inline?Math.max(begin,last):begin+Math.max(0,last-end-1);
            String hash=digest(remove);
            for(var ref:refs){
                if(ref.inline()!=inline||!ref.path().equals(file)||!ref.commentHash().equals(hash))continue;
                int stop=begin+ref.rows()-1;
                if(stop>after.starts.length||after.end(stop)-after.start(begin)>100000||
                        !digest(after.text.substring(after.start(begin),after.end(stop))).equals(ref.codeHash()))continue;
                if(forget!=null)throw bad(Lang.t("说明对应多个范围，请先核对源码"));
                forget=ref;
                if(first==last||last<=end)until=stop;
            }
            var anchor=after.bind(file,begin,until,content.title);
            int targetLine=inline?begin:end+1;
            if(here.stream().anyMatch(n->n.anchor().first()==targetLine))
                throw bad(Lang.t("所选代码已有说明，已保留原注释"));
            var imported=new Note(anchor,content.text,content.steps,new ProjectNotes.Comment(remove,inline));
            if(forget!=null&&forget.companion()!=null){
                if(!anchor.digest().equals(forget.codeHash()))throw bad(Lang.t("选区与另一版说明的范围不同，请只选中注释"));
                imported=imported.withTranslation(forget.companion()).view(Boolean.TRUE.equals(forget.literal()));
            }
            to.add(ProjectNotes.validated(imported));
        }else{
            var picked=pick(here,first,last,op,explicit);
            var note=picked.view(op==Op.EXPORT&&literal);
            var a=note.anchor();
            from.add(original(stored,picked));
            if(op==Op.EXTEND){
                int lo=Math.min(first,a.first()),hi=Math.max(last,a.last());
                if(lo==a.first()&&hi==a.last())throw bad(Lang.t("选区已包含在说明范围内"));
                var next=rows.bind(file,lo,hi,a.label());
                if(here.stream().anyMatch(n->!n.equals(note)&&n.anchor().first()==lo))throw bad(Lang.t("起始行已有其他说明"));
                to.add(note.at(next));
                return new Change(rows.start(lo),"","",from,to,null,null);
            }
            String prefix=prefix(file);
            boolean inline=note.comment()!=null&&note.comment().inline();
            at=inline?rows.end(a.first()):rows.start(a.first());
            String line=rows.row(a.first());
            if(!inline&&a.first()==1&&line.startsWith("#!"))throw bad(Lang.t("无法在脚本启动声明前插入注释"));
            insert=note.comment()==null?encode(note,line.substring(0,line.length()-line.stripLeading().length()),prefix)
                    :note.comment().raw();
            if(inline?insert.contains("\n"):!insert.endsWith("\n"))throw bad(Lang.t("原注释格式已变化"));
            String after=text.substring(0,at)+insert+text.substring(at);
            if(after.length()>ProjectFiles.MAX_CHARS)throw bad(Lang.t("转换后文件过长"));
            // .hab 可能来自别人的工程。只允许 IDE 认定为注释的文字回到源码。
            var restored=decode(bodies(after,parse.apply(after),at,at+insert.length(),prefix));
            if(!restored.title.equals(a.label())||!restored.text.equals(note.text().replaceAll("\\h+"," "))||
                    !restored.steps.equals(note.logic()))throw bad(Lang.t("原注释与说明不一致，已保留说明"));
            if(a.last()>a.first()||note.translation()!=null){
                var ref=new Embedded(file,digest(insert),a.digest(),a.last()-a.first()+1,inline,
                        note.translation(),note.translation()==null?null:literal);
                if(refs.stream().anyMatch(r->r.path().equals(file)&&r.codeHash().equals(a.digest())&&
                        r.commentHash().equals(ref.commentHash())&&!r.equals(ref)))throw bad(Lang.t("已有同位置的说明备份，请先核对注释"));
                if(!refs.contains(ref))remember=ref;
            }
        }
        var next=new Rows(text.substring(0,at)+insert+text.substring(at+remove.length()));
        int delta=next.starts.length-rows.starts.length;
        for(var n:here){
            var original=original(stored,n);
            if(from.contains(original))continue;
            var a=n.anchor();
            int lo=rows.start(a.first()),hi=rows.end(a.last());
            if(at+remove.length()<=lo||at>hi)continue;
            if(at<lo||at+remove.length()>hi)throw bad(Lang.t("操作会截断另一条说明，请先调整范围"));
            from.add(original);
            to.add(n.at(next.bind(file,a.first(),a.last()+delta,a.label())));
        }
        return new Change(at,remove,insert,List.copyOf(from),List.copyOf(to),forget,remember);
    }

    static void available(NoteLayer layer,Editor editor,VirtualFile file){
        if(layer.dead||layer.root==null||!layer.loaded||layer.project.isDisposed()||
                !TrustedProjects.isProjectTrusted(layer.project))throw bad(Lang.t("请确认工程受信任且说明已加载"));
        if(editor.isDisposed()||file==null||!file.isValid()||!file.isInLocalFileSystem()||
                FileEditorManager.getInstance(layer.project).getSelectedTextEditor()!=editor||
                FileDocumentManager.getInstance().getFile(editor.getDocument())!=file||
                editor.isViewer()||!editor.getDocument().isWritable()||!file.isWritable()||
                editor.getCaretModel().getCaretCount()!=1)throw bad(Lang.t("请选择一个可编辑的本地源码位置"));
        if(layer.requestBusy())throw bad(Lang.t("请等待当前任务结束或手动停止"));
        checkSidecar(layer);
    }
    private static void checkSidecar(NoteLayer layer){
        var f=LocalFileSystem.getInstance().findFileByNioFile(layer.root.resolve(".habitat/project.hab"));
        if(f!=null){
            var manager=FileDocumentManager.getInstance();
            var doc=manager.getCachedDocument(f);
            if(!f.isWritable()||doc!=null&&manager.isDocumentUnsaved(doc))throw bad(Lang.t("说明文件只读或有未保存的改动"));
        }
    }
    static void run(NoteLayer layer,Editor ed,Op op,Note explicit){
        var d=ed.getDocument();
        var file=FileDocumentManager.getInstance().getFile(d);
        try{
            available(layer,ed,file);
            var local=file.toNioPath().toAbsolutePath().normalize();
            if(!local.startsWith(layer.root)||d.getTextLength()>ProjectFiles.MAX_CHARS)
                throw bad(Lang.t("请选择本工程内的源码"));
            String path=layer.root.relativize(local).toString().replace('\\','/');
            var selection=ed.getSelectionModel();
            var range=EditorContext.Range.read(ed);
            if(op==Op.EXTEND&&!selection.hasSelection())throw bad(Lang.t("请先选中要纳入说明的代码"));
            int start=selection.hasSelection()?selection.getSelectionStart():ed.getCaretModel().getOffset();
            int end=selection.hasSelection()?Math.max(start,selection.getSelectionEnd()-1):start;
            int first=d.getLineNumber(start)+1,last=d.getLineNumber(end)+1;
            if(op==Op.IMPORT&&explicit!=null){first=explicit.anchor().first();last=explicit.anchor().last();}
            int lo=first,hi=last;
            boolean literal=layer.literal;
            long stamp=d.getModificationStamp();
            var snapshot=d.getImmutableCharSequence();
            layer.io.execute(()->{
                if(layer.dead)return;
                try{
                    ProjectFiles.safePath(layer.root,path);
                    var notes=layer.book.all();
                    var change=prepare(op,path,snapshot.toString(),lo,hi,explicit,notes,layer.book.embedded(),text->tokens(layer,file,text),literal);
                    ApplicationManager.getApplication().invokeLater(()->{
                        try{
                            available(layer,ed,file);
                            if(!range.matches(ed)||d.getModificationStamp()!=stamp||
                                    !file.toNioPath().toAbsolutePath().normalize().equals(local)
                                    ||layer.book.all()!=notes)throw bad(Lang.t("代码或说明已改变，请重新选择"));
                            ProjectFiles.safePath(layer.root,path);
                            apply(layer,ed,change,op);
                        }catch(IOException|IllegalArgumentException ex){failure(layer,ed,ex);}
                    });
                }catch(IOException|IllegalArgumentException ex){
                    ApplicationManager.getApplication().invokeLater(()->failure(layer,ed,ex));
                }
            });
        }catch(IllegalArgumentException ex){failure(layer,ed,ex);}
    }
    // Resolve on the serial reader. Commit only if both the editor and the note book still match.
    static void keep(NoteLayer layer,EditorContext.Selection sel,Anchor a,Note draft,Note old){
        keep(layer,sel,a,draft,old,()->true);
    }
    static void keep(NoteLayer layer,EditorContext.Selection sel,Anchor a,Note draft,Note old,
                     java.util.function.BooleanSupplier stillSelected){
        var ed=sel.editor();var file=sel.file();
        try{
            available(layer,ed,file);
            if(!sel.valid()||!file.toNioPath().normalize().equals(layer.root.resolve(a.path())))throw bad(Lang.t("文件已变化"));
            var notes=layer.book.all();var snapshot=ed.getDocument().getImmutableCharSequence();
            layer.io.execute(()->{
                if(layer.dead)return;
                try{
                    Note result;
                    if(old!=null&&draft!=null){
                        if(!notes.contains(old)||!ProjectNotes.locate(List.of(old),a.path(),snapshot.toString())
                                .equals(List.of(old.at(a)))||!a.equals(draft.anchor()))throw bad(Lang.t("原说明或选区已变化"));
                        result=draft;
                    }else{
                        var moved=GuideDraft.destination(a.path(),snapshot.toString(),a,old,notes);
                        result=old==null?draft:moved;
                    }
                    if(result==null||!result.anchor().path().equals(a.path())||!result.anchor().digest().equals(a.digest()))
                        throw bad(Lang.t("请核对说明范围"));
                    var tracked=result.tracked(List.of(snapshot.toString().split("\n",-1)),1);
                    var change=new Change(sel.start(),"","",old==null?List.of():List.of(old),
                        List.of(draft==null?tracked.confirmed():tracked),null,null);
                    ApplicationManager.getApplication().invokeLater(()->{
                        try{
                            available(layer,ed,file);
                            if(!sel.valid()||!file.toNioPath().normalize().equals(layer.root.resolve(a.path()))||
                                layer.book.all()!=notes||!stillSelected.getAsBoolean())throw bad(Lang.t("代码或说明已改变，请重新选择"));
                            ProjectFiles.safePath(layer.root,a.path());
                            apply(layer,ed,change,draft!=null?Op.KEEP:Op.RELINK);
                        }catch(IOException|IllegalArgumentException ex){failure(layer,ed,ex);}
                    });
                }catch(IllegalArgumentException ex){ApplicationManager.getApplication().invokeLater(()->failure(layer,ed,ex));}
            });
        }catch(IllegalArgumentException ex){failure(layer,ed,ex);}
    }
    private static void failure(NoteLayer layer,Editor ed,Exception ex){
        if(layer.dead||ed.isDisposed())return;
        String reason=ex.getMessage()==null?Lang.t("转换未完成，请检查说明文件"):ex.getMessage();
        HintManager.getInstance().showErrorHint(ed,reason);
        layer.error(reason);
    }

    private static void refresh(NoteLayer layer){
        ApplicationManager.getApplication().invokeLater(()->{
            if(layer.dead||layer.project.isDisposed())return;
            layer.clear();layer.update();
        });
    }
    // A native undo/redo step swaps only the affected entries. Unrelated notes retain their order.
    static ProjectNotes.Merged revise(NoteLayer layer,Editor ed,int at,String before,GuidePacket.Revision revision,
                                      Set<Note> replaced)throws IOException{
        synchronized(layer.book){
            var current=layer.book.all();
            var preview=layer.book.preview(revision.notes(),null,false,true,replaced);
            var remove=current.stream().filter(n->!preview.next().contains(n)).toList();
            var add=preview.next().stream().filter(n->!current.contains(n)).toList();
            if(remove.isEmpty()&&add.isEmpty()){
                if(!before.equals(revision.replacement()))throw bad(Lang.EN?"An existing note is protected. No changes applied.":"现有说明受保护，未更改选区。");
                return preview.result();
            }
            apply(layer,ed,new Change(at,before,revision.replacement(),remove,add,null,null),Op.REVISE);
            return preview.result();
        }
    }
    private static void apply(NoteLayer layer,Editor ed,Change change,Op op)throws IOException{
        var doc=ed.getDocument();
        if(!change.insert.isEmpty()&&!FileDocumentManager.getInstance().getFile(doc).getCharset().newEncoder()
                .canEncode(change.insert))throw bad(Lang.t("当前文件编码不支持该注释"));
        if(doc.getRangeGuard(change.at,change.at+change.remove.length())!=null)throw bad(Lang.t("此处为只读区域"));
        WriteCommandAction.writeCommandAction(layer.project).withName(op.name).<IOException>run(()->{
            synchronized(layer.book){
                var before=layer.book.all();
                layer.book.exchange(change.from,change.to,null,change.forget,change.remember);
                try{
                    if(!change.remove.equals(change.insert))
                        doc.replaceString(change.at,change.at+change.remove.length(),change.insert);
                }catch(RuntimeException ex){
                    layer.book.exchange(change.to,change.from,before,change.remember,change.forget);
                    throw ex;
                }
                UndoManager.getInstance(layer.project).undoableActionPerformed(new BasicUndoableAction(doc){
                    private void swap(List<Note> from,List<Note> to,List<Note> order)throws UnexpectedUndoException{
                        try{checkSidecar(layer);layer.book.exchange(from,to,order,
                                order==null?change.forget:change.remember,order==null?change.remember:change.forget);refresh(layer);}
                        catch(IOException|IllegalArgumentException ex){throw new UnexpectedUndoException(ex.getMessage());}
                    }
                    @Override public void undo()throws UnexpectedUndoException{swap(change.to,change.from,before);}
                    @Override public void redo()throws UnexpectedUndoException{swap(change.from,change.to,null);}
                });
            }
        });
        if((op==Op.IMPORT||op==Op.EXTEND||op==Op.KEEP||op==Op.RELINK)&&!layer.visible){
            layer.reading(true);
        }
        refresh(layer);
    }
}
