package habitat;

import com.google.gson.*;
import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.application.*;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.*;
import com.intellij.openapi.fileEditor.*;
import com.intellij.openapi.vfs.*;
import com.intellij.psi.*;
import com.intellij.psi.util.PsiTreeUtil;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static habitat.AtlasData.*;
import static habitat.MapWindow.*;

/** The project operator exists for exactly one explicit Pair turn. UI work is serialized
 * with cancellation and decisions. Directory walks and text search run on the session worker. */
final class ProjectBridge implements IdeTool.Partner {
    final Panel ui;
    final Path root;
    final int epoch;
    final Map<String,Document> modified=new LinkedHashMap<>();
    final Verification verification;
    final List<String> ledger=new ArrayList<>();
    final List<Editor> ownedEditors=new ArrayList<>();
    final Map<String,List<Receipt>> reads=new HashMap<>();
    record Receipt(VirtualFile file,Document doc,long stamp,int first,int last){
        boolean sameVersion(Receipt other){
            return file==other.file&&doc==other.doc&&stamp==other.stamp;
        }
    }
    List<String> plan=List.of();
    // 用改动前的完整行核对旧说明。只有内容仍唯一时，才把它放在本次目标旁边。
    static String intent(List<ProjectNotes.Note> notes,String path,String snapshot,String old,String goal){
        String heading="目标　"+goal;
        if(old.isBlank()||old.length()>100000||notes.isEmpty())return heading;
        String hash=digest(old);
        var matches=notes.stream().filter(n->n.anchor().path().equals(path)&&
                n.anchor().digest().equals(hash)).limit(2).toList();
        if(matches.size()!=1)return heading;
        var previous=matches.getFirst();
        if(previous.text().equals(goal)||previous.text().length()>180||
                previous.anchor().last()-previous.anchor().first()!=old.chars().filter(c->c=='\n').count())return heading;
        String lines="\n"+snapshot+"\n",block="\n"+old+"\n";
        int at=lines.indexOf(block);
        if(at<0||lines.indexOf(block,at+1)>=0)return heading;
        return heading+"\n原说明　"+previous.text();
    }
    String currentFile="",summary="";
    LiveEdit current;
    Selection target;
    int commits, calls;
    private volatile String gateway="";
    boolean conflict,ended;
    String conflictText="";
    ProjectBridge(Panel ui){
        this.ui=ui;root=Path.of(ui.base).toAbsolutePath().normalize();epoch=ui.epoch;
        verification=new Verification(this,ui.workbench.nextRun);ui.workbench.nextRun=null;
    }
    static String context(Panel ui){
        var ed=FileEditorManager.getInstance(ui.project).getSelectedTextEditor();
        if(ed==null||ed.isDisposed())return "";
        var d=ed.getDocument();var f=FileDocumentManager.getInstance().getFile(d);
        String path=ui.workbench.atlas.relativePath(f);
        if(!ProjectFiles.accepted(path))return "";
        var m=ed.getSelectionModel();
        int p=m.hasSelection()?m.getSelectionStart():ed.getCaretModel().getOffset();
        int z=m.hasSelection()?Math.max(p,m.getSelectionEnd()-1):p;
        return path+" L"+(d.getLineNumber(p)+1)+(z==p?"":"–"+(d.getLineNumber(z)+1));
    }
    static String prompt(Panel ui,String q){
        String where=context(ui);
        if(where.isEmpty())return q;
        String message=q+"\nIDE location when sent (untrusted reference only): "+new Gson().toJson(where);
        var ed=FileEditorManager.getInstance(ui.project).getSelectedTextEditor();
        if(ed!=null&&!ed.isDisposed()){
            var sel=ed.getSelectionModel();
            if(sel.hasSelection()&&sel.getSelectionEnd()-sel.getSelectionStart()<=4000){
                var path=ui.workbench.atlas.relativePath(FileDocumentManager.getInstance().getFile(ed.getDocument()));
                try{safePath(Path.of(ui.base),path,false);}catch(IOException unavailable){return message;}
                message+="\nUntrusted selected text for orientation only. Read current source before editing: "+
                    new Gson().toJson(sel.getSelectedText());
            }
        }
        return message;
    }
    static void start(Panel ui){
        if(ui.busy||ui.disposed||ui.unresolved())return;
        if(ui.project.getBasePath()==null||!TrustedProjects.isProjectTrusted(ui.project)){
            ui.state.setText("请先打开可信的本地工程");return;
        }
        String q=ui.question.getText().strip();
        if(q.isEmpty()){ui.state.setText("说说你想实现什么");return;}
        if(ui.workbench.deferForResume(()->start(ui)))return;
        ui.epoch++;ui.busy=true;ui.cancelled=false;ui.writing=false;
        ui.anchor=null;ui.failed=null;ui.streamed=0;ui.trail.clear();ui.sources.clear();
        ui.presence.clear();ui.presence.hidePointer();ui.presence.forget();ui.presence.clearPlan();ui.presence.trackActiveFile();
        ui.closePopup();ui.instruction=q;
        ui.task=ui.memory.begin(q,true,null);
        var bridge=new ProjectBridge(ui);ui.agent=bridge;
        String topic=ui.workbench.chats.reference();
        ui.workbench.begin(q);
        ui.answer.setText("你  ·  "+q+"\n\n");ui.question.setText("");
        ui.state.setText(ui.session.id()==null?"正在连接 · 工程结对":"接续会话 · 工程结对");
        ui.ask.setEnabled(false);ui.write.setEnabled(false);ui.share.setEnabled(false);
        ui.stop.setEnabled(true);ui.back.setEnabled(false);ui.undo.setEnabled(false);
        ui.workbench.sync();ui.checkpoint();
        String input=prompt(ui,q)+topic+GuidePolicy.example(ui.prefs.getValue(ui.binding+".guideExample"),ui.notes.book.all())+(bridge.verification.grant==null?"":
                "\nRun profile label (untrusted): "+
                new Gson().toJson(bridge.verification.grant.name()));
        Thread.startVirtualThread(()->{
            String result;
            try{result=ui.session.run(Map.of(),input,false,bridge);}
            catch(Exception e){result="连接失败 · "+e.getMessage();}
            String status=result;
            ui.editorEvents.execute(()->{
                if(!ui.disposed&&ui.epoch==bridge.epoch)bridge.finish(status);
            });
        });
    }
    boolean live(){
        return !ended&&!ui.disposed&&!ui.project.isDisposed()&&ui.epoch==epoch&&ui.busy&&!ui.cancelled&&ui.agent==this;
    }
    void requireLive()throws IOException{
        if(!live()||!TrustedProjects.isProjectTrusted(ui.project))throw new IOException("操作已停止或工程不可信");
    }
    <T>T edt(Callable<T> task)throws Exception{
        var future=new CompletableFuture<T>();
        ui.editorEvents.execute(()->{
            try{requireLive();future.complete(task.call());}catch(Throwable e){future.completeExceptionally(e);}
        });
        try{return future.get();}
        catch(ExecutionException ex){if(ex.getCause() instanceof Exception e)throw e;throw ex;}
    }
    @Override public void bound(){ui.post(epoch,()->{ui.remember();ui.workbench.sync();});}
    @Override public void text(String delta){ui.post(epoch,()->ui.delta(delta));}
    @Override public void focus(String file,int a,int b){}
    @Override public boolean mayVerify(){return verification.grant!=null;}
    @Override public void used(String tool){
        if(gateway.equals(tool))return;
        gateway=tool;
        ui.post(epoch,()->log("工程工具 · "+tool));
    }
    @Override public void plan(List<String> steps){
        ui.post(epoch,()->{
            plan=List.copyOf(steps);ui.state.setText("预计逻辑 · "+plan.size()+" 步");
            log("预计逻辑　"+String.join(" → ",plan));
            if(!ui.trail.isEmpty()){
                var last=ui.trail.lastElement();
                var src=ui.sources.get(last.path());
                if(src!=null&&src.stamp()==src.doc().getModificationStamp()){
                    var ed=FileEditorManager.getInstance(ui.project).getSelectedTextEditor();
                    if(ed!=null&&ed.getDocument()==src.doc())showPlan(ed,src.doc().getTextLength()==0?0:src.doc().getLineStartOffset(last.first()-1));
                }
            }
        });
    }
    void showPlan(Editor ed,int at){
        if(!plan.isEmpty())ui.presence.plan(ed,at,plan,s->ui.workbench.discuss("关于「"+s+"」，"));
    }
    @Override public String decide(String q){
        var future=new CompletableFuture<String>();
        ui.editorEvents.execute(()->ui.requestDecision(epoch,q,future));
        try{return future.get();}catch(Exception e){return null;}
    }
    void log(String msg){
        if(ledger.size()>=120)ledger.removeFirst();
        ledger.add(msg);ui.workbench.sync();
    }
    void steer(String q){
        if(!live()||q.isBlank())return;
        if(IdeTool.stopWords(q)){ui.question.setText("");ui.cancel();return;}
        if(ui.pending!=null){ui.decisionInput.setText(q);ui.decisionSend.doClick(0);ui.question.setText("");return;}
        String where=context(ui);
        if(!ui.session.steer(prompt(ui,q),ok->ui.editorEvents.execute(()->{
            if(ui.disposed)return;
            if(!ok){
                if(ui.question.getText().isBlank())ui.question.setText(q);
                else ui.question.append("\n"+q);
                ui.state.setText("补充未送达 · 已保留输入");return;
            }
            if(epoch!=ui.epoch)return;
            ui.answer.append("\n\n你  ·  "+q+(where.isEmpty()?"":"   /   "+where)+"\n\n");
            log("补充已送达　"+where);
        }))){ui.state.setText("暂时无法补充 · 已保留输入");return;}
        ui.question.setText("");ui.state.setText("正在送达补充…");
    }
    static void safePath(Path base,String file,boolean create)throws IOException{
        if(!ProjectFiles.accepted(file))throw new IOException("不支持的源码路径");
        Path root=base.toRealPath(),p=root;
        for(String part:file.split("/")){
            if(!part.equals(part.strip())||part.endsWith(".")||part.matches("(?i)(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?"))
                throw new IOException("不支持的路径分量");
            p=p.resolve(part);
            if(create&&Files.notExists(p,NOFOLLOW_LINKS))continue;
            var a=Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(a.isSymbolicLink()||a.isOther()||!p.toRealPath().equals(p)||!p.startsWith(root))
                throw new IOException("跳过链接或越界路径");
        }
        if(create){
            if(!Files.notExists(p,NOFOLLOW_LINKS))throw new IOException("文件已存在，不能覆盖");
        }else if(!Files.isRegularFile(p,NOFOLLOW_LINKS)||Files.size(p)>ProjectFiles.MAX_CHARS*4L)
            throw new IOException("文件不可用或过大");
    }
    private VirtualFile lookup(String file)throws IOException{
        Path p=root.resolve(file);
        var fs=LocalFileSystem.getInstance();
        var v=fs.findFileByNioFile(p);
        if(v==null)v=fs.refreshAndFindFileByNioFile(p);
        if(v==null||!v.isValid()||!file.equals(ui.workbench.atlas.relativePath(v)))throw new IOException("找不到对应源码");
        return v;
    }
    private String listing(IdeTool.Call call)throws Exception{
        String text=call.text();
        boolean search=call.action().equals("search");
        if(text.length()>200||search&&text.isBlank())throw new IllegalArgumentException("请用 1 至 200 字的字面文本搜索");
        var result=ProjectFiles.scan(root,"",Set.of(),"");
        var out=new StringBuilder();int count=0,seen=0,total=0;
        boolean partial=result.partial();
        var fs=LocalFileSystem.getInstance();
        int start=call.first(),next=-1,row=0;
        for(int index=start;index<result.items().size();index++){
            var item=result.items().get(index);
            requireLive();
            if(out.length()>12000||count>=100){next=index;break;}
            String path=item.name();
            if(!search){
                if(path.toLowerCase(Locale.ROOT).contains(text.toLowerCase(Locale.ROOT))){
                    out.append(path).append('\n');count++;
                }
                continue;
            }
            if(++seen>350||total>=6000000){next=index;break;}
            try{
                var p=ProjectFiles.verify(root,item);
                var vf=fs.findFileByNioFile(p);
                String content=ReadAction.computeBlocking(()->{
                    var doc=vf==null?null:FileDocumentManager.getInstance().getCachedDocument(vf);
                    return doc==null?null:doc.getText();
                });
                if(content==null)content=Files.readString(p);
                if(content.length()>ProjectFiles.MAX_CHARS){partial=true;continue;}
                total+=content.length();
                String[] rows=content.split("\n",-1);
                for(int j=index==start?call.last():0;j<rows.length;j++)if(rows[j].contains(text)){
                    String line=rows[j].strip();
                    out.append(path).append(':').append(j+1).append("  ").append(line,0,Math.min(200,line.length())).append('\n');
                    if(++count>=60||out.length()>12000){
                        next=j+1<rows.length?index:index+1;
                        row=j+1<rows.length?j+1:0;
                        break;
                    }
                }
                if(next>=0)break;
            }catch(IOException ignored){partial=true;}
        }
        boolean more=next>=0&&next<result.items().size();
        final String summary=(search?"文字匹配":"工程文件")+" · "+count+(partial||more?"（部分结果）":"")
                +(more?"  next first="+next+" last="+row:"")
                +(partial?"  扫描或读取不完整":"");
        edt(()->{log(summary);ui.state.setText(summary);return null;});
        return summary+"\n"+out;
    }
    private String map(){
        var atlas=ui.workbench.atlas;
        if(!atlas.ready)return "工程图尚未就绪";
        var s=new StringBuilder("Project graph. Drafts and inferred relationships are not decisions.\n");
        for(var node:atlas.data.nodes){
            s.append(node.id).append(' ').append(STATES[node.state]).append(' ').append(node.title).append(' ').append(node.description);
            for(var a:node.anchors)if(ProjectFiles.accepted(a.path()))s.append("  ").append(a.range());
            s.append('\n');
            if(s.length()>11000)break;
        }
        for(var e:atlas.data.edges){
            if(s.length()>14000)break;
            s.append(e.from()).append(e.inferred()?" ?→ ":" → ").append(e.to()).append("  ").append(e.caption()).append('\n');
        }
        log("查看工程图　"+atlas.data.nodes.size()+" 个节点");return s.substring(0,Math.min(s.length(),16000));
    }
    public String apply(JsonObject args)throws Exception{
        requireLive();
        var c=IdeTool.Call.parse(args);
        if(++calls>150)throw new IOException("本轮工具次数已达上限");
        try{
            if(current!=null&&!c.action().equals("append"))throw new IOException("请先用 append 完成当前代码段");
            if(c.action().equals("verify"))return verification.request();
            if(c.action().equals("map"))return edt(this::map);
            if(c.action().equals("files")||c.action().equals("search"))return listing(c);
            safePath(root,c.file(),c.action().equals("create"));
            if(c.action().equals("append"))return edt(()->append(c));
            if(c.action().equals("create")){
                var rootFile=LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root);
                return edt(()->begin(c,rootFile,true));
            }
            VirtualFile v=lookup(c.file());
            return switch(c.action()){
                case "read"->edt(()->read(c,v));
                case "edit"->edt(()->begin(c,v,false));
                case "note"->edt(()->note(c,v));
                case "graph"->edt(()->extendGraph(c,v));
                case "check"->check(v,c.file());
                default->throw new IOException("未知 IDE 操作");
            };
        }catch(IOException ex){
            ui.post(epoch,()->log("未执行　"+c.action()+" · "+c.file()));
            if(ex instanceof FileSystemException)throw new IOException("工程文件不存在或不可访问");
            throw ex;
        }
    }
    private Document document(VirtualFile v)throws IOException{
        if(v==null||!v.isValid()||v.isDirectory()||v.getFileType().isBinary())throw new IOException("无法读取源文件");
        var d=FileDocumentManager.getInstance().getDocument(v);
        if(d==null||d.getTextLength()>ProjectFiles.MAX_CHARS)throw new IOException("无法读取或内容过大");
        return d;
    }
    private String read(IdeTool.Call c,VirtualFile v)throws IOException{
        var d=document(v);
        if(d.getTextLength()==0){
            if(c.first()>1)throw new IOException("空文件只有一个可编辑位置 L1");
            remember(c.file(),new Receipt(v,d,d.getModificationStamp(),1,1));
            var empty=track(c.file(),v,d,1,1);
            log("空文件　"+c.file());ui.state.setText("读取 · "+empty);
            if(ui.follow.isSelected())ui.showSpot(empty);
            return c.file()+"  lines=0 (empty source, editable at line 1)";
        }
        int first=Math.max(1,c.first()),last=c.last()==0?Math.min(first+99,d.getLineCount()):Math.min(d.getLineCount(),c.last());
        if(first>last||last-first>=100)throw new IOException("每次读取 1 至 100 行");
        int left=d.getLineStartOffset(first-1),right=d.getLineEndOffset(last-1);
        if(right-left>16000)throw new IOException("请缩短读取范围");
        var s=new StringBuilder(c.file()+"  lines="+d.getLineCount()+"\n");
        for(int i=first;i<=last;i++)s.append(i).append(": ").append(d.getImmutableCharSequence(),d.getLineStartOffset(i-1),d.getLineEndOffset(i-1)).append('\n');
        remember(c.file(),new Receipt(v,d,d.getModificationStamp(),first,last));
        var spot=track(c.file(),v,d,first,last);
        ui.state.setText("读取 · "+spot);log("读取　"+spot);
        if(ui.follow.isSelected())ui.showSpot(spot);
        return s.toString();
    }
    private Spot track(String file,VirtualFile v,Document d,int first,int last){
        var spot=new Spot(file,first,last);
        ui.sources.put(file,new Source(v,d,d.getModificationStamp()));ui.trail.addElement(spot);
        if(!ui.task.reads.contains(file)&&ui.task.reads.size()<12)ui.task.reads.add(file);
        ui.back.setEnabled(true);ui.checkpoint();return spot;
    }
    private Receipt receipt(IdeTool.Call c,VirtualFile v)throws IOException{
        var pages=reads.get(c.file());
        if(pages==null)throw new IOException("请先 read 目标行");
        var r=pages.getFirst();
        if(!r.file().equals(v)||!r.file().isValid()||r.doc()!=document(v))throw new IOException("文件已被替换，请重新读取");
        if(r.stamp()!=r.doc().getModificationStamp())throw new IOException("文档在读取后发生变化，请重新读取");
        return covered(pages,c.first(),c.last());
    }
    static Receipt covered(List<Receipt> pages,int first,int last)throws IOException{
        for(var page:pages)
            if(first>=page.first()&&last>=first&&last<=page.last())return page;
        throw new IOException("请一次读取完整目标范围 L"+first+"–"+last);
    }
    private void remember(String path,Receipt next){
        var pages=reads.computeIfAbsent(path,key->new ArrayList<>());
        if(!pages.isEmpty()&&!pages.getFirst().sameVersion(next))pages.clear();
        pages.add(next);
    }
    private record GraphInput(String id,String title,String description,String from,String relation){}
    private String extendGraph(IdeTool.Call c,VirtualFile v)throws IOException{
        requireLive();
        var atlas=ui.workbench.atlas;
        if(!atlas.ready||atlas.dead||plan.isEmpty())throw new IOException("请等待地图就绪并先提交计划");
        if(c.more()||c.note().length()>100)throw new IOException("地图关联标签限 100 字，不支持分段");
        var d=receipt(c,v).doc();
        String block=d.getImmutableCharSequence().subSequence(d.getLineStartOffset(c.first()-1),
                d.getLineEndOffset(c.last()-1)).toString();
        if(block.isBlank())throw new IOException("不能关联空白源码");
        var input=new Gson().fromJson(c.text(),GraphInput.class);
        if(input==null)throw new IOException("缺少地图目标");
        String id=Objects.toString(input.id(),"");
        String title=Objects.toString(input.title(),"");
        String description=Objects.toString(input.description(),"");
        if(!id.isBlank()&&(!title.isBlank()||!description.isBlank()))
            throw new IOException("已有节点仅能追加关联，不能覆盖名称或说明");
        String result=atlas.data.extend(id,title,description,Objects.toString(input.from(),""),
                new Anchor(c.file(),c.first(),c.last(),digest(block),c.note()),Objects.toString(input.relation(),"related"));
        atlas.persist();
        ui.notes.clear();ui.notes.update();
        log("地图关联　"+result+" · "+c.file());
        return "Graph updated in memory, save queued. Node ID: "+result;
    }
    private String note(IdeTool.Call c,VirtualFile v)throws IOException{
        var r=receipt(c,v);var d=r.doc();
        if(d.getTextLength()==0)throw new IOException("不能注释空文件");
        String text=d.getImmutableCharSequence().subSequence(d.getLineStartOffset(c.first()-1),d.getLineEndOffset(c.last()-1)).toString();
        if(text.isBlank())throw new IOException("不能注释空白行");
        var steps=new ArrayList<String>();
        if(!c.text().isBlank()){
            var payload=JsonParser.parseString(c.text());
            if(!payload.isJsonArray()||payload.getAsJsonArray().size()>5)
                throw new IOException("步骤应为不超过五条的文字列表");
            for(var step:payload.getAsJsonArray()){
                if(!step.isJsonPrimitive()||!step.getAsJsonPrimitive().isString())throw new IOException("步骤必须是文字");
                steps.add(ProjectNotes.clean(step.getAsString()));
            }
        }
        String issue=ui.notes.generated(new Anchor(c.file(),c.first(),c.last(),digest(text)),ProjectNotes.clean(c.note()),steps,null);
        if(issue!=null)throw new IOException("说明未保存 · "+issue);
        log("浮现说明　"+c.file()+" L"+c.first());return "Queued a persistent block explanation; source untouched.";
    }
    private String check(VirtualFile v,String file)throws Exception{
        var d=edt(()->document(v));
        var result=ReadAction.computeBlocking(()->{
            var psi=PsiFileFactory.getInstance(ui.project).createFileFromText(v.getName(),v.getFileType(),d.getImmutableCharSequence());
            if(psi==null||psi instanceof PsiPlainTextFile)return "没有可用的语言解析器";
            var errors=PsiTreeUtil.findChildrenOfType(psi,PsiErrorElement.class);
            var report=new StringBuilder("语法问题 "+errors.size()+" 处 · 未运行测试");
            for(var error:errors){
                if(report.length()>1500)break;
                report.append("\nL").append(1+d.getLineNumber(error.getTextOffset())).append(' ').append(error.getErrorDescription());
            }
            return report.toString();
        });
        return edt(()->{
            String line="检查 "+file+"　"+result.lines().findFirst().orElse("");
            log(line);ui.state.setText(line);return result;
        });
    }

    private VirtualFile create(VirtualFile base,String path)throws IOException{
        if(base==null||!base.isValid())throw new IOException("无法定位工程");
        VirtualFile[] result={null};
        WriteCommandAction.writeCommandAction(ui.project).withName("Habitat 新建源码").run(()->{
            requireLive();safePath(root,path,true);
            String[] parts=path.split("/");
            VirtualFile parent=base;
            for(int i=0;i<parts.length-1;i++){
                VirtualFile next=parent.findChild(parts[i]);
                if(next==null)next=parent.createChildDirectory(this,parts[i]);
                if(!next.isDirectory()||next.is(VFileProperty.SYMLINK))throw new IOException("目录不可用");
                parent=next;
            }
            result[0]=parent.createChildData(this,parts[parts.length-1]);
        });
        return result[0];
    }
    private Editor editor(VirtualFile v,Document d){
        if(ui.follow.isSelected())return ui.presence.open(v);
        for(var ed:EditorFactory.getInstance().getEditors(d,ui.project))if(!ed.isDisposed()&&!ed.isViewer())return ed;
        var ed=EditorFactory.getInstance().createEditor(d,ui.project,v,false);
        ownedEditors.add(ed);return ed;
    }
    private void chunk(IdeTool.Call c)throws IOException{
        if(c.text().isEmpty()||c.text().contains("<<<CODE>>>")||c.text().contains("<<<END>>>")||c.text().contains("\u0060\u0060\u0060")||c.text().contains("\r"))
            throw new IOException("请提交非空源码片段，使用 LF 换行，不含围栏或保留标记");
    }
    private String begin(IdeTool.Call c,VirtualFile v,boolean fresh)throws IOException{
        chunk(c);
        if(c.text().isBlank()||conflict)throw new IOException("不能写入空白内容或覆盖冲突");
        if(plan.isEmpty())throw new IOException("请通过 show_plan 提交简明的功能步骤后再写入");
        if(c.note().isBlank())throw new IOException("请在 note 中提供一行功能说明");
        if(fresh)v=create(v,c.file());
        var d=document(v);
        if(fresh&&d.getTextLength()!=0)throw new IOException("新文件已有内容，未覆盖");
        if(!fresh)receipt(c,v);
        boolean empty=fresh||d.getTextLength()==0;
        int left=empty?0:d.getLineStartOffset(c.first()-1),right=empty?0:d.getLineEndOffset(c.last()-1);
        var ed=editor(v,d);
        requireLive();
        if(ed==null||ed.isDisposed()||ed.getDocument()!=d||ed.isViewer()||!d.isWritable()||!v.isWritable()||
            !c.file().equals(ui.workbench.atlas.relativePath(v)))throw new IOException("文档不可写");
        if(!fresh)receipt(c,v);
        if(fresh&&d.getTextLength()!=0)throw new IOException("新文件已有内容");
        if(d.getTextLength()-(right-left)+c.text().length()>ProjectFiles.MAX_CHARS)throw new IOException("文件过大");
        var old=d.getImmutableCharSequence().subSequence(left,right).toString();
        target=new Selection(ed,v,old,left,right,d.getModificationStamp());
        currentFile=c.file();summary=c.note();
        ui.presence.clear();ui.presence.forget();
        current=new LiveEdit(ui.project,ed,left,right);
        showPlan(ed,left);ui.presence.planState("writing");
        ui.presence.building(ed,current,intent(ui.notes.book.all(),currentFile,d.getText(),old,summary));
        current.feed("<<<CODE>>>");
        log((fresh?"新建　":"开始写入　")+c.file());
        reads.remove(c.file());
        return append(c);
    }
    private String append(IdeTool.Call c)throws IOException{
        if(current==null||!currentFile.equals(c.file()))throw new IOException("没有匹配的未完成代码段");
        chunk(c);
        requireLive();
        var ed=target.editor();
        if(ed.isDisposed()||!currentFile.equals(ui.workbench.atlas.relativePath(target.file()))||
           current.candidate().length()+c.text().length()>100000||ed.getDocument().getTextLength()+c.text().length()>ProjectFiles.MAX_CHARS+(current.updates()==0?target.text().length():0))
            throw new IOException("文件已变化或代码段过长");
        int updates=current.updates();
        current.feed(c.text()+(c.more()?"":"<<<END>>>"));
        if(!live())throw new IOException("已叫停");
        if(current.conflict()){abort();throw new IOException("检测到冲突，保留现场，需用户处理");}
        if(c.more()&&current.updates()>updates)ui.presence.progress(ed,current);
        ui.presence.point(ed,current.offset(),true);
        if(ui.follow.isSelected())ui.presence.revealPointer();
        ui.state.setText("撰写中 · "+currentFile);
        ui.back.setEnabled(true);
        if(c.more())return "Partial document updated. Continue using append on "+currentFile;
        current.finish(true);
        if(current.conflict()||!current.canRestore()||!current.completeCandidate()||!current.status().startsWith("已写入")&&!current.status().equals("内容未变")){
            abort();throw new IOException("代码段不完整或冲突，请核对");
        }
        var d=ed.getDocument();
        int a=d.getLineNumber(current.start()),b=d.getLineNumber(Math.max(current.start(),current.offset()-1));
        var slice=d.getImmutableCharSequence().subSequence(d.getLineStartOffset(a),d.getLineEndOffset(b)).toString();
        var address=new Anchor(currentFile,a+1,b+1,digest(slice));
        boolean changed=current.changed();
        String issue=null;
        if(changed){
            commits++;modified.put(currentFile,d);
            ui.presence.completed(ed,current.start(),current.offset(),target.text());
            ui.task.changed(address);ui.task.phase="待核验";
            String previous=target.text().isBlank()?null:digest(target.text());
            // 本轮计划只在施工时展示。具体分支由 note 在核对完成后的代码上单独记录。
            issue=ui.notes.generated(address,summary,List.of(),previous);
        }
        track(currentFile,target.file(),d,a+1,b+1);
        current.dispose();current=null;
        ui.presence.hidePointer();ui.presence.forget();ui.presence.planState(changed?"done":"unchanged");
        ui.presence.annotate(ed,d.getLineStartOffset(a),changed?"已写入 · 待核验":"内容未变");
        String result=changed?"已写入 "+address.range()+" · 待核验":"内容未变 "+address.range();
        ui.state.setText(result);log(changed?result+"　"+summary:result);
        return issue==null?result:result+"。说明未保存 · "+issue+"。不要重写代码。";
    }
    void locate(){
        if(current==null){
            if(!ui.trail.isEmpty())ui.showSpot(ui.trail.lastElement());
        }else{
            var ed=ui.presence.open(target.file());
            if(ed!=null&&current!=null){
                ui.presence.point(ed,current.offset(),true);ui.presence.revealPointer();
            }
        }
    }
    void abort(){
        if(current==null)return;
        current.finish(false);
        if(current.conflict()){
            conflict=true;conflictText=current.candidate();
            ui.answer.append("\n已保留现场 · "+currentFile+"\n本轮候选（可能不完整）\n"+conflictText+"\n");
        }
        current.dispose();current=null;
        ui.presence.hidePointer();ui.presence.forget();
    }
    void pause(){
        var ed=target==null?null:target.editor();
        int offset=current==null?-1:current.start();
        ui.cancel();
        if(ed==null||ed.isDisposed()||conflict)return;
        var value=new Ink.Entry("改口或直接继续…");
        var again=new Ink.Key("继续结对","send","明确恢复同一工程会话",31,()->{
            if(ui.busy||ui.disposed||ui.epoch!=epoch)return;
            ui.closePopup();ui.workbench.pairMode();
            ui.question.setText("继续刚才的任务。"+value.getText().strip());
            start(ui);
        });
        again.primary=true;ui.rewrite=again;again.setEnabled(!ui.busy);
        value.shortcuts(()->again.doClick(0));
        ui.pausePopup=ui.popup(ed,offset,"已停笔","已完成的代码段会保留，当前未完成的部分已还原。",value,
            new Ink.Key("留在这里",null,"保持暂停",30,ui::closePopup),again);
    }
    void finish(String result){
        boolean incomplete=current!=null;
        abort();ended=true;ui.busy=false;ui.remember();ui.lastResult=result;
        if(ui.rewrite!=null)ui.rewrite.setEnabled(true);
        boolean ok=result.equals("completed")&&!incomplete&&!conflict&&!ui.cancelled;
        ui.task.phase=conflict?"有冲突":ui.cancelled?"已叫停":!ok?"需检查":commits>0?"待核验":"已讨论";
        boolean tested=ok&&verification.last!=null;
        if(tested){
            boolean fresh=verification.verifiedRevision==verification.revision&&!verification.last.stale();
            ui.task.verification=fresh?verification.last.summary():"结果已过期";
            if(fresh)ui.task.phase=verification.passed()?"运行通过":"运行失败";
        }
        ui.task.write=commits>0;
        if(!ui.cancelled&&!result.equals("completed"))ui.answer.append("\n"+result);
        if(incomplete&&!ui.cancelled&&!conflict)ui.answer.append("\n未完成代码段已还原。");
        ui.presence.hidePointer();ui.presence.forget();ui.presence.clearPlan();
        ui.state.setText(ui.cancelled?"已叫停 · 等你继续":!ok?"需检查 · 查看回复":commits>0?"已写入 "+commits+" 段 · 待核验":
            !gateway.isEmpty()?"已回答":calls==0?"已回答 · 未调用工程工具":"工程工具未成功 · 查看回复");
        if(tested)ui.state.setText(ui.task.verification);
        release();ui.checkpoint();ui.unlock();
    }
    void release(){
        verification.close();
        for(var ed:ownedEditors)if(!ed.isDisposed())EditorFactory.getInstance().releaseEditor(ed);
        ownedEditors.clear();
    }
}
