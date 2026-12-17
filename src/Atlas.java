package habitat;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.editor.*;
import com.intellij.openapi.fileEditor.*;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.*;
import com.intellij.util.ui.JBUI;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.Consumer;
import javax.swing.*;

import static habitat.AtlasData.*;

/** One shared design model, independently pannable editor tabs and a compact overview. */
final class Atlas implements Disposable {
    final Project project;
    final Path root;
    final Consumer<String> discuss;
    Consumer<Node> feature,explore;
    Runnable bookChanged=()->{};
    String live(Node node){return node!=null&&node==workNode?workPhase:"";}
    boolean workOnMap(){return workNode!=null&&mini.hit.containsKey(workNode);}
    final Set<View> views=new HashSet<>();
    final View mini;
    final TaskMemory history;
    final Runnable loaded;
    final ExecutorService io=Executors.newSingleThreadExecutor(Thread.ofVirtual().factory());
    final javax.swing.Timer ticker;
    AtlasEditorProvider.Sheet sheet;
    boolean dead,ready;
    AtlasData data=new AtlasData();
    Node chosen;
    String message="正在加载工程图…", activePath,saveProblem="";
    void saved(String issue){saveProblem=issue;status(issue.isEmpty()?"已保存 · .habitat/atlas.json":issue);}
    // Live work is separate from durable node state and from the reader's own caret.
    private Node workNode;
    private String workPath="",workPhase="";
    void target(String path,com.intellij.openapi.editor.Document doc,int first,int last){
        workNode=null;workPath=path;
        if(!ready||first<1||last<first||last>doc.getLineCount())return;
        int size=Integer.MAX_VALUE,remaining=500000;
        boolean ambiguous=false;
        for(Node node:data.nodes)for(Anchor original:node.anchors){
            if(!original.path().equals(path))continue;
            var a=effective(original);
            if(a.digest().isEmpty()||a.first()>first||a.last()<last||a.last()>doc.getLineCount()||a.first()<1)continue;
            int start=doc.getLineStartOffset(a.first()-1),end=doc.getLineEndOffset(a.last()-1);
            if(end-start>size)continue;
            if((remaining-=end-start+1)<0){workNode=null;return;}
            if(!digest(doc.getImmutableCharSequence().subSequence(start,end).toString()).equals(a.digest()))continue;
            if(end-start<size){workNode=node;size=end-start;ambiguous=false;}
            else if(workNode!=node)ambiguous=true;
        }
        if(ambiguous)workNode=null;
        for(View v:views)v.repaint();
    }
    void activity(String phase){
        if(phase.equals(workPhase))return;
        workPhase=phase;
        if(phase.isEmpty()){workNode=null;workPath="";}
        for(View v:views)v.repaint();
    }
    int activeLine;
    long activeStamp=-1;
    final Map<Anchor,Boolean> currentAnchors=new HashMap<>();
    Editor lastEditor;
    private Runnable pendingLocate;
    private int navigation;
    Runnable beforeJump;
    java.util.function.BiConsumer<Editor,Anchor> afterJump;
    private final Map<Anchor,Anchor> relocated=new HashMap<>();

    Atlas(Project p,Consumer<String> discuss){this(p,discuss,new TaskMemory(),null,()->{});}
    Atlas(Project p,Consumer<String> discuss,TaskMemory history,String fallback,Runnable loaded){
        this.history=history;this.loaded=loaded;
        this.project=p;this.discuss=discuss;
        root=p.getBasePath()==null?null:Path.of(p.getBasePath()).toAbsolutePath().normalize();
        mini=new View(true);
        ticker=new javax.swing.Timer(360,e->sync());
        ticker.start();
        if(root==null){status("请打开本地工程");return;}
        io.execute(()->{
            try{
                AtlasData d=AtlasData.load(root,fallback);
                com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater(()->{
                    if(dead)return;
                    data=d;ready=true;bookChanged.run();
                    for(View v:views)v.fit=true;
                    status(d.local?"已恢复本机工程图 · 虚线关系待确认":d.original==null?"本地推测 · 未保存"+(d.truncated?" · 部分源码":""):summary());
                    sync();loaded.run();
                    var waiting=pendingLocate;pendingLocate=null;
                    if(waiting!=null)waiting.run();
                });
            }catch(Exception ex){com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater(()->status("无法载入工程图 · 请检查 .habitat/atlas.json"));}
        });
    }
    JComponent mini(){return mini;}
    String summary(){
        int links=data.nodes.stream().mapToInt(n->n.anchors.size()).sum();
        return "工程图    /    "+data.nodes.size()+" 个节点    ·    "+links+" 处源码关联";
    }
    private boolean scanning;
    private void scanModules(Component parent){
        if(dead||!ready||root==null||scanning)return;
        scanning=true;
        status("正在查找未关联的源码…");
        io.execute(()->{
            try{
                var result=ProjectFiles.scan(root,"",Set.of(),"");
                SwingUtilities.invokeLater(()->{
                    scanning=false;
                    if(dead||project.isDisposed()||!parent.isShowing())return;
                    previewModules(parent,result);
                });
            }catch(java.io.IOException|RuntimeException ex){
                SwingUtilities.invokeLater(()->{
                    scanning=false;
                    if(!dead)status("扫描失败，请检查工程目录");
                });
            }
        });
    }
    private void previewModules(Component parent,ProjectFiles.Result result){
        var linked=data.linkedSources();
        var items=result.items().stream().filter(item->!linked.contains(item.name())).toList();
        String limit=result.partial()?" · 仅扫描部分文件":"";
        if(items.isEmpty()){status("未发现可补充的源码"+limit);return;}
        var choices=new JList<>(items.stream().map(item->"  "+AtlasData.moduleTitle(item.name())+"    ·    "+item.name())
                .toArray(String[]::new));
        choices.setVisibleRowCount(Math.min(14,items.size()));
        var group=new JTextField();
        var panel=new JPanel(new BorderLayout(0,8));
        panel.add(new JLabel("未关联 "+items.size()+" 个文件"+limit+"   ·   Ctrl / Shift 多选"),BorderLayout.NORTH);
        var scroll=new JScrollPane(choices);
        scroll.setPreferredSize(new Dimension(JBUI.scale(560),JBUI.scale(285)));
        panel.add(scroll);
        var footer=new JPanel(new GridLayout(0,1));
        footer.add(new JLabel("留空时按文件生成模块，输入名称可合并所选文件"));
        footer.add(group);
        var hint=new JLabel("请选择文件");
        footer.add(hint);
        choices.addListSelectionListener(e->hint.setText("已选 "+choices.getSelectedIndices().length+" 个文件 · 仅补充推测节点，保留现有布局"));
        panel.add(footer,BorderLayout.SOUTH);
        int answer=JOptionPane.showConfirmDialog(parent,panel,"补充工程模块",JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE);
        if(dead||project.isDisposed()||scanning)return;
        if(answer!=JOptionPane.OK_OPTION||choices.isSelectionEmpty()){status("未添加模块");return;}
        var selected=Arrays.stream(choices.getSelectedIndices()).mapToObj(items::get).toList();
        verifyModules(selected,group.getText());
    }
    private void verifyModules(List<ProjectFiles.Item> selected,String group){
        scanning=true;
        status("正在复核选中文件…");
        io.execute(()->{
            var paths=new ArrayList<String>();
            for(var item:selected){
                try{ProjectFiles.verify(root,item);paths.add(item.name());}
                catch(java.io.IOException|RuntimeException ex){
                    SwingUtilities.invokeLater(()->{
                        scanning=false;
                        if(!dead)status("文件已变化或无权访问。未添加模块，请重新扫描");
                    });
                    return;
                }
            }
            SwingUtilities.invokeLater(()->{
                scanning=false;
                if(dead||project.isDisposed())return;
                try{
                    int added=data.addModules(paths,group);
                    if(added==0){status("所选文件已有功能关联");return;}
                    for(View view:views)view.fit=true;
                    persist();
                    status("已补充 "+added+" 个推测节点 · 保存中…");
                }catch(java.io.IOException ex){status(ex.getMessage());}
            });
        });
    }
    void expand(){
        if(dead||project.isDisposed())return;
        if(sheet==null)sheet=new AtlasEditorProvider.Sheet(this);
        FileEditorManager.getInstance(project).openFile(sheet,true);
    }
    public void dispose(){
        dead=true;pendingLocate=null;ticker.stop();io.shutdown();lastEditor=null;
        if(sheet!=null&&!project.isDisposed())FileEditorManager.getInstance(project).closeFile(sheet);
        views.clear();
    }
    void refresh(){
        for(View v:views){
            if(v.details!=null)v.details.showNode(chosen);
            v.repaint();
        }
    }
    void status(String s){message=s;for(View v:views){v.status.setText(s);v.repaint();}}
    void persist(){
        if(!ready||dead)return;
        refresh();
        bookChanged.run();
        String text=G.toJson(data);
        status("保存中…");
        io.execute(()->{
            try{data.save(root,text);com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater(()->saved(""));}
            catch(Exception ex){com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater(()->saved("未保存 · "+ex.getMessage()));}
        });
    }
    String relativePath(VirtualFile f){
        if(root==null||f==null||!f.isInLocalFileSystem())return null;
        Path p=Path.of(f.getPath()).normalize();
        if(!p.startsWith(root))return null;
        return root.relativize(p).toString().replace('\\','/');
    }
    private Map<String,List<SourceIndex.Binding>> callBindings(){
        var result=new HashMap<String,List<SourceIndex.Binding>>();
        for(var node:data.nodes)if(!node.note)for(var original:node.anchors){
            var a=effective(original);
            result.computeIfAbsent(a.path(),k->new ArrayList<>()).add(new SourceIndex.Binding(node.id,a));
        }
        return result;
    }
    private record ScannedFile(String path,long stamp){}
    private record Scan(Set<Edge> calls,Map<Document,ScannedFile> stamps){}
    private boolean stillCurrent(Document doc,ScannedFile saved){
        var vf=FileDocumentManager.getInstance().getFile(doc);
        return vf!=null&&vf.isValid()&&saved.path().equals(relativePath(vf))&&
                vf.getPath().equals(vf.getCanonicalPath())&&doc.getModificationStamp()==saved.stamp();
    }
    private Scan scanCalls(Document doc,String path,List<Integer> offsets,Map<String,List<SourceIndex.Binding>> bindings){
        var calls=new LinkedHashSet<Edge>();
        var stamps=new HashMap<Document,ScannedFile>();
        stamps.put(doc,new ScannedFile(path,doc.getModificationStamp()));
        var manager=com.intellij.psi.PsiDocumentManager.getInstance(project);
        var file=manager.getPsiFile(doc);
        if(file==null||!manager.isCommitted(doc)||!file.isValid())return new Scan(calls,stamps);
        var sources=new SourceIndex(doc.getText()).verifiedBindings(bindings.get(path));
        var targets=new HashMap<String,List<SourceIndex.Binding>>();
        for(int offset:offsets){
            com.intellij.openapi.progress.ProgressManager.checkCanceled();
            if(offset<0||offset>=doc.getTextLength())continue;
            var from=SourceIndex.uniqueOwner(sources,doc.getLineNumber(offset)+1);
            if(from==null)continue;
            var ref=file.findReferenceAt(offset);
            if(ref==null||ref.isSoft())continue;
            var resolved=ref.resolve();
            if(resolved==null||!resolved.isValid())continue;
            var declaration=resolved.getNavigationElement();
            if(!(declaration instanceof com.intellij.psi.PsiNameIdentifierOwner named)||!named.isValid())continue;
            var identifier=named.getNameIdentifier();
            var dest=named.getContainingFile();
            if(identifier==null||dest==null||!dest.isPhysical())continue;
            var vf=dest.getVirtualFile();
            var other=relativePath(vf);
            if(other==null||path.equals(other)||!bindings.containsKey(other)||!ProjectFiles.accepted(other)||
                    !vf.getPath().equals(vf.getCanonicalPath())||vf.getLength()>4L*ProjectFiles.MAX_CHARS)continue;
            var target=manager.getDocument(dest);
            if(target==null||!manager.isCommitted(target)||target.getTextLength()>ProjectFiles.MAX_CHARS)continue;
            int at=identifier.getTextOffset();
            if(at<0||at>=target.getTextLength())continue;
            stamps.put(target,new ScannedFile(other,target.getModificationStamp()));
            var verified=targets.computeIfAbsent(other,k->new SourceIndex(target.getText()).verifiedBindings(bindings.get(k)));
            var to=SourceIndex.uniqueOwner(verified,target.getLineNumber(at)+1);
            if(to!=null&&!to.equals(from))calls.add(new Edge(from,to,true,"call"));
        }
        return new Scan(calls,stamps);
    }
    private int scanTicket;
    void inferCalls(Editor ed,long version,List<Integer> offsets,Consumer<String> report){
        if(dead||!ready||ed.isDisposed()||project.isDisposed()||root==null)return;
        var doc=ed.getDocument();
        var vf=FileDocumentManager.getInstance().getFile(doc);
        String path=relativePath(vf);
        var bindings=callBindings();
        if(doc.getModificationStamp()!=version||path==null||!ProjectFiles.accepted(path)||
                !vf.getPath().equals(vf.getCanonicalPath())||!bindings.containsKey(path)){
            report.accept("请先核对当前源码与工程图节点的关联");return;
        }
        var original=List.copyOf(data.edges);
        int ticket=++scanTicket;
        report.accept("正在核对 "+offsets.size()+" 个调用点…");
        com.intellij.openapi.application.ReadAction.nonBlocking(()->doc.getModificationStamp()==version?scanCalls(doc,path,offsets,bindings):new Scan(Set.of(),Map.of()))
            .inSmartMode(project).withDocumentsCommitted(project).expireWith(this)
            .finishOnUiThread(com.intellij.openapi.application.ModalityState.nonModal(),scan->{
                if(dead||ticket!=scanTicket||project.isDisposed())return;
                if(ed.isDisposed()||doc.getModificationStamp()!=version||!path.equals(relativePath(vf))||
                   !bindings.equals(callBindings())||!original.equals(data.edges)||
                   scan.stamps().entrySet().stream().anyMatch(entry->!stillCurrent(entry.getKey(),entry.getValue()))){
                    report.accept("源码或工程图已变化，请重新分析");return;
                }
                try{
                    int count=data.inferCalls(scan.calls());
                    if(count>0)persist();
                    report.accept("核对 "+offsets.size()+" 个调用点 · 更新 "+count+" 条推测调用关系");
                }catch(java.io.IOException ex){report.accept(ex.getMessage());}
            }).submit(com.intellij.util.concurrency.AppExecutorUtil.getAppExecutorService());
    }
    void sync(){
        if(!ready||dead||project.isDisposed())return;
        var ed=FileEditorManager.getInstance(project).getSelectedTextEditor();
        if(ed==null||ed.isDisposed())return;
        String path=relativePath(FileDocumentManager.getInstance().getFile(ed.getDocument()));
        int line=ed.getCaretModel().getLogicalPosition().line+1;
        lastEditor=ed;
        long stamp=ed.getDocument().getModificationStamp();
        if(Objects.equals(path,activePath)&&line==activeLine&&activeStamp==stamp)return;
        if(!Objects.equals(path,activePath)||stamp!=activeStamp){currentAnchors.clear();relocated.clear();}
        activeStamp=stamp;
        activePath=path;activeLine=line;refresh();
    }
    Anchor effective(Anchor original){
        if(original.digest().isEmpty())return original;
        for(var task:history.entries){
            if(task.nodeId.isEmpty()||!task.write)continue;
            for(var part:task.parts)if(original.equals(part.original))return part.position;
        }
        return original;
    }
    boolean matches(Node n){
        for(Anchor original:n.anchors){
            var a=effective(original);
            if(!a.path().equals(activePath))continue;
            if(a.digest().isEmpty())return true;
            Anchor actual=relocated.getOrDefault(a,a);
            if(actual.first()>activeLine||activeLine>actual.last()||lastEditor==null||lastEditor.isDisposed())continue;
            if(actual!=a)return true;
            if(currentAnchors.computeIfAbsent(a,k->{
                var doc=lastEditor.getDocument();
                if(k.last()>doc.getLineCount())return false;
                int s=doc.getLineStartOffset(k.first()-1),end=doc.getLineEndOffset(k.last()-1);
                return end-s<=100000 && digest(doc.getImmutableCharSequence().subSequence(s,end).toString()).equals(k.digest());
            }))return true;
        }
        return false;
    }
    void bind(Node n){
        if(lastEditor==null||lastEditor.isDisposed()){status("请先在源码中选中要关联的内容");return;}
        var doc=lastEditor.getDocument();var sel=lastEditor.getSelectionModel();
        String file=relativePath(FileDocumentManager.getInstance().getFile(doc));
        if(file==null||!relative(file)){status("只能关联当前工程内的源码");return;}
        int s=doc.getLineNumber(sel.getSelectionStart()),e=doc.getLineNumber(Math.max(sel.getSelectionStart(),sel.getSelectionEnd()-1));
        String text=doc.getImmutableCharSequence().subSequence(doc.getLineStartOffset(s),doc.getLineEndOffset(e)).toString();
        if(n.anchors.size()>=100||text.length()>100000){status("关联范围过大");return;}
        String label=n.anchors.stream().filter(k->k.path().equals(file)&&k.first()==s+1&&k.last()==e+1)
            .map(Anchor::label).findFirst().orElse("");
        var anchor=new Anchor(file,s+1,e+1,digest(text),label);
        n.anchors.removeIf(k->k.path().equals(file)&&(k.digest().isEmpty()||k.first()==s+1&&k.last()==e+1));
        n.anchors.addFirst(anchor);persist();
    }
    void locate(Editor ed,int first,int last,long stamp){
        if(dead||root==null||ed.isDisposed()||project.isDisposed())return;
        if(!ready){pendingLocate=()->locate(ed,first,last,stamp);return;}
        var doc=ed.getDocument();
        var file=FileDocumentManager.getInstance().getFile(doc);
        String path=relativePath(file);
        if(!relative(path)||doc.getModificationStamp()!=stamp||doc.getTextLength()>3_000_000){
            expand();status("请在工程内重新选择未变更的源码");return;
        }
        int ticket=++navigation;
        var selection=doc.getImmutableCharSequence();
        List<Anchor> candidates=data.nodes.stream().flatMap(n->n.anchors.stream())
            .filter(a->a.path().equals(path)&&!a.digest().isEmpty()).distinct().toList();
        Map<Anchor,Anchor> current=new HashMap<>();
        for(var a:candidates)current.put(a,effective(a));
        status("正在核对源码位置…");
        io.execute(()->{
            var verified=new HashMap<Anchor,Anchor>();
            var index=new SourceIndex(selection.toString());
            boolean limited=false;
            for(Anchor a:candidates){
                var result=index.resolve(current.get(a),true);
                if(result.link()!=null)verified.put(a,result.link());
                if(result.status()==SourceIndex.Status.LIMIT)limited=true;
            }
            boolean incomplete=limited;
            com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater(()->{
                if(dead||ticket!=navigation||project.isDisposed()||ed.isDisposed())return;
                if(doc.getModificationStamp()!=stamp||!file.isValid()||!path.equals(relativePath(file))){
                    status("源码已变化，请重新定位");return;
                }
                var results=SourceIndex.matching(data.nodes,path,first,last,verified);
                sync();
                if(doc.getModificationStamp()==activeStamp&&path.equals(activePath))relocated.putAll(verified);
                Node selected=results.isEmpty()?null:results.getFirst();
                if(results.size()>1){
                    String[] options=new String[results.size()];
                    for(int i=0;i<options.length;i++)options[i]=(i+1)+"   "+results.get(i).title;
                    Object choice=JOptionPane.showInputDialog(mini,"所选代码关联多个功能","在工程图中定位",
                        JOptionPane.PLAIN_MESSAGE,null,options,options[0]);
                    if(choice==null)return;
                    selected=results.get(Arrays.asList(options).indexOf(choice));
                }
                if(dead||ticket!=navigation||project.isDisposed())return;
                if(ed.isDisposed()||doc.getModificationStamp()!=stamp||!file.isValid()||!path.equals(relativePath(file))){
                    status("源码已变化，请重新定位");return;
                }
                chosen=selected;
                expand();
                if(chosen!=null&&explore!=null)explore.accept(chosen);
                for(View v:views)if(!v.small)v.fit=true;
                status((chosen==null?"此处没有已确认的功能关联":chosen.title+"   ·   "+path+"   L"+first)
                    +(incomplete?"   ·   部分位置超出核对上限":""));
                refresh();
            });
        });
    }
    // Preview is advisory. A click always takes a fresh snapshot through open().
    private record Snapshot(VirtualFile file,Document document,long stamp,CharSequence text,long fileStamp,boolean unsaved){}
    // IDEs may reclaim an unopened document. Discarding a clean cache doesn't change the file.
    static boolean currentSource(VirtualFile file,Path path,long fileStamp,Document observed,long stamp,boolean unsaved){
        if(!file.isValid()||file.getModificationStamp()!=fileStamp||!file.toNioPath().equals(path))return false;
        var manager=FileDocumentManager.getInstance();
        var cached=manager.getCachedDocument(file);
        if(observed!=null&&cached==observed)return observed.getModificationStamp()==stamp;
        return !unsaved&&(cached==null||!manager.isDocumentUnsaved(cached));
    }
    record Proof(String label,boolean matched,java.util.function.BooleanSupplier fresh){
        Proof(String issue){this(issue,false,()->false);}
    }
    void check(Anchor link,java.util.function.BooleanSupplier current,Consumer<Proof> display){
        if(dead||root==null||!ProjectFiles.accepted(link.path()))return;
        io.execute(()->{
            if(!current.getAsBoolean())return;
            try{
                Path path=root.resolve(link.path()).toRealPath();
                Path realRoot=root.toRealPath();
                if(!path.startsWith(realRoot)||!ProjectFiles.accepted(realRoot.relativize(path).toString().replace('\\','/'))||
                   !Files.isRegularFile(path)||Files.size(path)>3_000_000)throw new java.io.IOException();
                Snapshot snap=com.intellij.openapi.application.ReadAction.compute(()->{
                    var file=LocalFileSystem.getInstance().findFileByNioFile(path);
                    if(file==null||file.getFileType().isBinary())return null;
                    var doc=FileDocumentManager.getInstance().getDocument(file);
                    if(doc==null||doc.getTextLength()>3_000_000)return null;
                    return new Snapshot(file,doc,doc.getModificationStamp(),doc.getImmutableCharSequence(),
                        file.getModificationStamp(),FileDocumentManager.getInstance().isDocumentUnsaved(doc));
                });
                if(snap==null)throw new java.io.IOException();
                if(!current.getAsBoolean())return;
                var result=new SourceIndex(snap.text.toString()).resolve(link,!link.digest().isEmpty());
                SwingUtilities.invokeLater(()->{
                    if(dead||!current.getAsBoolean())return;
                    if(!currentSource(snap.file,path,snap.fileStamp,snap.document,snap.stamp,snap.unsaved)){
                        display.accept(new Proof("源码已变化 · 点击复核"));return;
                    }
                    String name=link.path().substring(link.path().lastIndexOf('/')+1);
                    String caption=switch(result.status()){
                        case EXACT->link.digest().isEmpty()?"文件入口":"源码匹配";
                        case MOVED->"已移位";
                        case CHANGED->"内容已变化";
                        case MULTIPLE->"多处匹配";
                        case LIMIT->"超出核对上限";
                    };
                    var reference=new java.lang.ref.WeakReference<>(snap.document);
                    var file=snap.file;long version=snap.stamp,disk=snap.fileStamp;boolean unsaved=snap.unsaved;
                    display.accept(new Proof(caption+"   ·   "+name+(result.link()!=null?"  L"+result.link().first():""),
                        result.link()!=null,()->currentSource(file,path,disk,reference.get(),version,unsaved)));
                });
            }catch(com.intellij.openapi.progress.ProcessCanceledException cancel){throw cancel;}
            catch(Exception ex){SwingUtilities.invokeLater(()->{
                if(!dead&&current.getAsBoolean())display.accept(new Proof("文件不可用 · "+link.path()));
            });}
        });
    }
    void revisit(Anchor original){go(effective(original),true);}
    void readOnly(Anchor link){go(link,false);}
    private void go(Anchor link,boolean select){
        if(dead||root==null)return;
        int ticket=++navigation;
        io.execute(()->{
            try{
                Path target=root.resolve(link.path()).toRealPath();
                if(!target.startsWith(root.toRealPath())||!Files.isRegularFile(target)||Files.size(target)>3_000_000)throw new IllegalArgumentException();
                com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater(()->open(target,link,ticket,select));
            }catch(Exception ex){com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater(()->{
                if(!dead&&ticket==navigation)status("关联文件不可用，请重新关联");
            });}
        });
    }
    void navigate(Node n){
        chosen=n;refresh();
        if(n.anchors.isEmpty()){status("尚未关联源码 · 右键可关联");return;}
        var a=n.anchors.getFirst();
        if(n.anchors.size()>1){
            var choices=n.anchors.stream().map(Anchor::caption).toArray(String[]::new);
            Object value=JOptionPane.showInputDialog(mini,"选择实现位置","源码关联",JOptionPane.PLAIN_MESSAGE,null,choices,choices[0]);
            if(value==null)return;
            a=n.anchors.get(Arrays.asList(choices).indexOf(value));
        }
        revisit(a);
    }
    void open(Path path,Anchor original,int ticket,boolean select){
        if(dead||project.isDisposed()||ticket!=navigation)return;
        VirtualFile file=LocalFileSystem.getInstance().findFileByNioFile(path);
        if(file==null||file.getFileType().isBinary()){status("关联文件不可用");return;}
        Document doc=FileDocumentManager.getInstance().getDocument(file);
        if(doc==null||doc.getTextLength()>3_000_000){status("关联文件不可读或过大");return;}
        var snapshot=doc.getImmutableCharSequence();
        long stamp=doc.getModificationStamp();
        io.execute(()->{
            var result=new SourceIndex(snapshot.toString()).resolve(original,!original.digest().isEmpty());
            com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater(()->{
                if(dead||project.isDisposed()||ticket!=navigation)return;
                if(!file.isValid()||!file.toNioPath().equals(path)||doc.getModificationStamp()!=stamp||
                   FileDocumentManager.getInstance().getDocument(file)!=doc){
                    status("源码已变化，请重新定位");return;
                }
                Anchor a=result.link();
                if(a==null){
                    status(switch(result.status()){
                        case MULTIPLE->"源码存在多处匹配，请重新关联";
                        case LIMIT->"位置超出核对上限，请重新关联";
                        default->"关联内容已变化，请重新关联";
                    });
                    return;
                }
                int start=doc.getLineStartOffset(a.first()-1),end=doc.getLineEndOffset(a.last()-1);
                if(beforeJump!=null)beforeJump.run();
                var ed=FileEditorManager.getInstance(project).openTextEditor(new OpenFileDescriptor(project,file,start),true);
                if(ed==null||ed.isDisposed()||ed.getDocument()!=doc||doc.getModificationStamp()!=stamp)return;
                ed.getCaretModel().moveToOffset(start);
                if(select&&!a.digest().isEmpty())ed.getSelectionModel().setSelection(start,end);
                if(!select)ed.getSelectionModel().removeSelection();
                if(afterJump!=null)afterJump.accept(ed,a);
                sync();
                if(result.status()==SourceIndex.Status.MOVED){
                    if(a.path().equals(activePath)&&activeStamp==stamp)relocated.put(original,a);
                    status("已定位移动后的代码   ·   "+a.range()+"   ·   工程图未修改");
                }else status("已定位   ·   "+a.range());
                refresh();
            });
        });
    }

    static Color color(int light,int dark){
        Color bg=UIManager.getColor("Panel.background");
        return new Color(bg!=null&&bg.getRed()<136?dark:light);
    }
    static Color ink(){return Ink.text;}
    static Color muted(){return Ink.muted;}
    static Color accent(Node n){
        if(n.note||n.state==2||n.state==5)return color(0xb06d16,0xeabb76);
        if(n.state==6||n.state==3)return color(0x18846e,0x74cbb1);
        if(n.state==7)return muted();
        return Ink.blue;
    }
    static String ellipsis(Graphics2D g,String text,int width){
        if(g.getFontMetrics().stringWidth(text)<=width)return text;
        int i=text.length();
        while(i>0&&g.getFontMetrics().stringWidth(text.substring(0,i)+"…")>width)i--;
        return text.substring(0,i)+"…";
    }

    final class View extends JComponent {
        final boolean small;
        final NodeDetails details;
        final JPanel lower=new JPanel(new BorderLayout());
        boolean compact;
        final JPanel host=new JPanel(new BorderLayout());
        final JLabel status=new JLabel(message);
        final Map<Node,Rectangle2D.Double> hit=new LinkedHashMap<>();
        Point start;
        Node moving,linkFrom,hovered;
        boolean moved,fit=true;
        double scale=1,tx,ty;
        View(boolean small){
            this.small=small;views.add(this);
            setFocusable(true);setToolTipText("工程图");
            status.putClientProperty("html.disable",true);
            details=small?null:new NodeDetails(Atlas.this::revisit,this::chat,()->{chosen=null;refresh();});
            if(!small){
                details.setPreferredSize(new Dimension(Ink.s(262),Ink.s(160)));
                details.showNode(chosen);
                host.add(details,BorderLayout.EAST);
                host.addComponentListener(new ComponentAdapter(){
                    public void componentResized(ComponentEvent e){layoutDetails();}
                });
                var bar=new JPanel(new FlowLayout(FlowLayout.LEFT,Ink.s(5),Ink.s(7)));
                bar.setBackground(Ink.field);host.setBackground(Ink.field);
                status.setFont(Ink.font(12,false));status.setForeground(Ink.sub);
                bar.add(button("功能","add",()->edit(null,false)));
                bar.add(button("便签","file",()->edit(null,true)));
                bar.add(button("连线","branch",()->{if(chosen!=null)connectFrom(chosen);else status("请选择起点");}));
                bar.add(button("关联选区","code",()->{if(chosen!=null)bind(chosen);else status("请选择节点");}));
                bar.add(button("讨论","ask",()->{if(chosen!=null)chat(chosen);else status("请选择节点");}));
                bar.add(button("适配","expand",()->{fit=true;repaint();}));
                host.add(bar,BorderLayout.NORTH);host.add(this);
                status.setBorder(JBUI.Borders.empty(5,10));lower.setOpaque(false);
                lower.add(status,BorderLayout.SOUTH);host.add(lower,BorderLayout.SOUTH);
            }
            var mouse=new MouseAdapter(){
                public void mousePressed(MouseEvent e){
                    requestFocusInWindow();
                    if(!ready)return;
                    Node n=at(e);
                    if(SwingUtilities.isRightMouseButton(e)){menu(e,n);return;}
                    if(!SwingUtilities.isLeftMouseButton(e))return;
                    moved=false;start=e.getPoint();moving=n;
                    if(linkFrom!=null){
                        if(n!=null&&data.connect(linkFrom,n,false))persist();
                        linkFrom=null;start=null;repaint();return;
                    }
                    chosen=n;refresh();
                    if(small){
                        start=null;
                        if(n==null)expand();
                        else if(explore!=null&&!e.isShiftDown())explore.accept(n);
                        else navigate(n);
                    }
                }
                public void mouseReleased(MouseEvent e){
                    if(start==null)return;
                    if(moving!=null&&moved)persist();
                    else if(!moved&&e.getClickCount()==2){if(moving!=null)navigate(moving);else edit(null,false);}
                    start=null;moving=null;
                }
                public void mouseDragged(MouseEvent e){
                    if(start==null||small||(!moved&&start.distance(e.getPoint())<4))return;
                    fit=false;moved=true;
                    int dx=e.getX()-start.x,dy=e.getY()-start.y;
                    if(moving==null){tx+=dx;ty+=dy;}
                    else{
                        moving.x=Math.clamp(Math.round(moving.x+dx/scale),-500000,500000);
                        moving.y=Math.clamp(Math.round(moving.y+dy/scale),-500000,500000);
                    }
                    start=e.getPoint();refresh();
                }
                public void mouseMoved(MouseEvent e){
                    Node next=at(e);
                    setCursor(Cursor.getPredefinedCursor(small&&ready||next!=null?Cursor.HAND_CURSOR:Cursor.DEFAULT_CURSOR));
                    if(small&&hovered!=next){hovered=next;repaint();}
                }
                public void mouseExited(MouseEvent e){
                    if(hovered!=null){hovered=null;repaint();}
                }
                public void mouseWheelMoved(MouseWheelEvent e){
                    if(small)return;
                    fit=false;
                    double next=Math.clamp(scale*Math.pow(1.14,-e.getPreciseWheelRotation()),0.09,3.5);
                    tx=e.getX()-(e.getX()-tx)*next/scale;ty=e.getY()-(e.getY()-ty)*next/scale;
                    scale=next;repaint();
                }
            };
            addMouseListener(mouse);addMouseMotionListener(mouse);if(!small)addMouseWheelListener(mouse);
            addKeyListener(new KeyAdapter(){
                public void keyPressed(KeyEvent e){
                    if(!ready)return;
                    switch(e.getKeyCode()){
                        case KeyEvent.VK_ENTER -> {
                            if(chosen==null)expand();
                            else if(small&&explore!=null&&!e.isShiftDown())explore.accept(chosen);
                            else navigate(chosen);
                        }
                        case KeyEvent.VK_ESCAPE -> {linkFrom=null;chosen=null;refresh();}
                        case KeyEvent.VK_F2 -> {if(chosen!=null)edit(chosen,chosen.note);}
                        case KeyEvent.VK_INSERT -> edit(null,false);
                        case KeyEvent.VK_RIGHT,KeyEvent.VK_DOWN,KeyEvent.VK_LEFT,KeyEvent.VK_UP -> {
                            var ns=new ArrayList<>(hit.keySet());
                            if(!ns.isEmpty()){int dir=e.getKeyCode()==KeyEvent.VK_LEFT||e.getKeyCode()==KeyEvent.VK_UP?-1:1;chosen=ns.get(Math.floorMod(ns.indexOf(chosen)+dir,ns.size()));refresh();}
                        }
                    }
                }
            });
        }
        void layoutDetails(){
            boolean next=host.getWidth()<Ink.s(740);
            if(small||next==compact)return;
            compact=next;
            if(compact)lower.add(details,BorderLayout.CENTER);
            else host.add(details,BorderLayout.EAST);
            host.revalidate();host.repaint();
        }
        JButton button(String label,String glyph,Runnable run){
            var b=new Ink.Key(label,glyph,label,28,()->{if(ready)run.run();});
            b.on(glyph.equals("add"));return b;
        }
        Node at(MouseEvent e){Node n=null;for(var entry:hit.entrySet())if(entry.getValue().contains(e.getPoint()))n=entry.getKey();return n;}
        public String getToolTipText(MouseEvent e){
            Node n=at(e);
            if(n==null)return small?"打开工程图 · "+message:"拖动平移 · 滚轮缩放 · 双击空白处新建 · 右键菜单";
            var task=history.forNode(n);
            return (task==null?"":history.stage(n,task)+" · "+task.title+"  /  ")+"「"+n.title+"」 · "+STATES[n.state]+" · "+(n.anchors.isEmpty()?"未关联":n.anchors.getFirst().path())+" · 右键菜单";
        }
        void edit(Node n,boolean note){
            if(!ready||n==null&&data.nodes.size()>=300)return;
            var name=new JTextField(n==null?"":n.title,24);
            var state=new JComboBox<>(STATES);state.setSelectedIndex(n==null?1:n.state);
            var description=new Ink.Entry("输入模块职责或设计决策…");description.setRows(4);description.setColumns(24);
            description.setText(n==null?"":n.description);
            var noteBox=new Ink.Round(10,Ink.field,Ink.edge,new BorderLayout());
            noteBox.setBorder(Ink.pad(9,10,9,10));noteBox.add(Ink.scroll(description));
            if(JOptionPane.showConfirmDialog(this,new Object[]{"名称",name,"说明与决策",noteBox,"阶段",state},note?"便签":"功能节点",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
            String title=name.getText().strip(),desc=description.getText().strip();
            if(title.isBlank()||title.length()>240||desc.length()>3000){status("请输入有效名称和说明");return;}
            if(n==null){
                int i=data.nodes.size();
                n=new Node(title,i%3*244,i/3*145,note);
                while(occupied(n))n.y+=108;
                data.nodes.add(n);fit=true;
            }
            n.title=title;n.description=desc;n.state=state.getSelectedIndex();chosen=n;persist();
        }
        boolean occupied(Node n){for(Node other:data.nodes)if(Math.abs(other.x-n.x)<190&&Math.abs(other.y-n.y)<84)return true;return false;}
        void chat(Node n){
            if(feature!=null){feature.accept(n);return;}
            var draft=new StringBuilder("请分析「"+n.title+"」（"+STATES[n.state]+"）。"+n.description);
            for(Anchor a:n.anchors.stream().limit(6).toList())draft.append("\n关联位置 ").append(a.caption());
            discuss.accept(draft.toString());
        }
        void connectFrom(Node n){linkFrom=n;status("选择终点 · Esc 取消");}
        void menu(MouseEvent event,Node n){
            JPopupMenu m=new JPopupMenu();
            if(n!=null){
                chosen=n;refresh();
                var task=history.forNode(n);
                if(task!=null&&task.target!=null&&n.anchors.stream().anyMatch(a->a.path().equals(task.target.path())))
                    m.add("定位上次任务").addActionListener(e->revisit(task.target));
                if(explore!=null)m.add("功能流程与实现").addActionListener(e->explore.accept(n));
                m.add("讨论当前节点").addActionListener(e->chat(n));
                m.add("编辑名称、说明与状态").addActionListener(e->edit(n,n.note));
                m.add("关联最近的源码选区").addActionListener(e->bind(n));
                if(!n.anchors.isEmpty()){
                    m.add("定位源码").addActionListener(e->navigate(n));
                    JMenu unlink=new JMenu("移除关联");
                    for(Anchor a:List.copyOf(n.anchors))unlink.add("移除 "+a.path()+" L"+a.first()).addActionListener(e->{n.anchors.remove(a);persist();});
                    m.add(unlink);
                }
                if(!small){
                    m.add("从此处连线").addActionListener(e->connectFrom(n));
                    for(Edge edge:List.copyOf(data.edges))if(edge.from().equals(n.id)){
                        var target=data.find(edge.to());
                        if(target==null)continue;
                        var relation=new JMenu((edge.inferred()?"推测 · ":"已确认 · ")+edge.caption()+" → "+target.title);
                        for(String type:List.of("call","data","contains","related")){
                            var option=new Edge(edge.from(),edge.to(),false,type);
                            var item=relation.add((edge.inferred()?"确认为":"改为")+option.caption());
                            item.setEnabled(!option.equals(edge));
                            item.addActionListener(e->{
                                if(data.confirm(edge,type))persist();
                                else status("关系已变化，请重新打开菜单");
                            });
                        }
                        relation.addSeparator();
                        relation.add("断开连线").addActionListener(e->{
                            if(data.edges.removeIf(current->current==edge))persist();
                        });
                        m.add(relation);
                    }
                }
                m.addSeparator();
                m.add("删除工程图节点…").addActionListener(e->{
                    if(JOptionPane.showConfirmDialog(this,"将删除该节点、设计决策和相关连线，保留源码。","删除节点",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION){
                        data.nodes.remove(n);data.edges.removeIf(a->a.from().equals(n.id)||a.to().equals(n.id));chosen=null;linkFrom=null;persist();
                    }
                });
            }else{
                m.add("添加功能").addActionListener(e->edit(null,false));
                m.add("添加便签").addActionListener(e->edit(null,true));
                if(small)m.add("展开工程图").addActionListener(e->expand());
                var scan=m.add("扫描并补充工程模块…");
                scan.setEnabled(ready&&!scanning&&root!=null);
                scan.addActionListener(e->scanModules(this));
            }
            m.show(this,event.getX(),event.getY());
        }
        protected void paintComponent(Graphics graphics){
            Graphics2D g=(Graphics2D)graphics.create();
            try{
                int w=getWidth(),h=getHeight();hit.clear();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g.setColor(Ink.paper);g.fillRect(0,0,w,h);
                if(!small){
                    g.setColor(Ink.alpha(Ink.muted,43));
                    for(int x=10;x<w;x+=20)for(int y=10;y<h;y+=20)g.fill(new Ellipse2D.Float(x,y,1.5f,1.5f));
                }
                g.setFont(Ink.font(12,false));
                if(data.nodes.isEmpty()){
                    if(small&&ready){
                        String title="打开工程图";
                        g.setColor(Ink.tint);g.drawString(title,(w-g.getFontMetrics().stringWidth(title))/2,h/2+5);return;
                    }
                    g.setColor(muted());String msg=ready?"双击空白处添加功能节点":message;
                    g.drawString(msg,Math.max(8,(w-g.getFontMetrics().stringWidth(msg))/2),h/2+5);return;
                }
                if(small)layoutMini(w,h);else layoutPage(w,h);
                for(Edge edge:data.edges){
                    Node a=data.find(edge.from()),b=data.find(edge.to());
                    if(a==null||b==null)continue;
                    var r=hit.get(a);var t=hit.get(b);
                    if(r==null||t==null)continue;
                    boolean active=small&&(a==hovered||b==hovered||a==workNode||b==workNode);
                    g.setColor(small?(active?Ink.tint:Ink.alpha(Ink.muted,155)):switch(edge.relation()){
                        case "call"->Ink.semantic("","link");
                        case "data"->Ink.blue;
                        case "contains"->Ink.tint;
                        default->color(0x8598b1,0x727f98);
                    });
                    float weight=small?(active?1.4f:1f):1.6f;
                    g.setStroke(edge.inferred()?new BasicStroke(small?weight:1.35f,1,1,1,new float[]{4,4},0):new BasicStroke(weight));
                    boolean side=Math.abs(t.getCenterX()-r.getCenterX())>r.width*.9;
                    int sign=side?(r.x<t.x?1:-1):(r.y<t.y?1:-1);
                    double x=r.getCenterX()+(side?sign*r.width/2:0),y=r.getCenterY()+(side?0:sign*r.height/2);
                    double u=t.getCenterX()-(side?sign*t.width/2:0),v=t.getCenterY()-(side?0:sign*t.height/2);
                    g.draw(new CubicCurve2D.Double(x,y,side?(x+u)/2:x,side?y:(y+v)/2,side?(x+u)/2:u,side?v:(y+v)/2,u,v));
                    g.setStroke(new BasicStroke(small?weight:1.4f));for(int k:new int[]{-1,1})g.draw(new Line2D.Double(u,v,u+(side?-sign*5:k*3),v+(side?k*3:-sign*5)));
                    if(!small&&!edge.relation().equals("related")&&Math.hypot(u-x,v-y)>52){
                        String caption=edge.caption();
                        g.drawString(caption,(int)((x+u-g.getFontMetrics().stringWidth(caption))/2),(int)((y+v)/2)-4);
                    }
                }
                for(var entry:hit.entrySet())card(g,entry.getKey(),entry.getValue());
                if(small&&data.nodes.size()>hit.size()){
                    g.setColor(muted());g.setFont(g.getFont().deriveFont(11f));
                    g.drawString("+"+(data.nodes.size()-hit.size())+"  ›",12,h-9);
                }
            }finally{g.dispose();}
        }
        void layoutMini(int w,int h){
            List<Node> ns=new ArrayList<>(data.nodes);
            Node center=ns.stream().filter(Atlas.this::matches).findFirst().orElse(ns.getFirst());
            boolean tall=h>=300&&w>=190;
            int limit=tall?Math.clamp((h-36)/88,3,6):h>=184?3:h>=129?2:1;
            if(ns.size()>limit+1){
                ns.remove(center);ns.addFirst(center);
                for(Edge edge:data.edges)if(edge.from().equals(center.id)||edge.to().equals(center.id)){
                    Node other=data.find(edge.from().equals(center.id)?edge.to():edge.from());
                    if(other!=null&&other!=center){ns.remove(other);ns.add(1,other);}
                }
            }
            int count=Math.min(ns.size()-1,limit);
            double width=count==0?Math.min(164,w-25):Math.max(70,Math.min(155,(w-56)/2.0)),height=Math.min(49,(h-16)/(double)Math.max(1,count)-7);
            double pad=count==0?(w-width)/2:Math.max(10,(w-2*width)*.26);
            if(tall){
                if(count<2){
                    double cw=Math.min(252,w-34),ch=70,step=ch+Math.min(72,h*.14);
                    for(int i=0;i<=count;i++)hit.put(ns.get(i),new Rectangle2D.Double(
                        (w-cw)/2,(h-ch-count*step)/2+step*i,cw,ch));
                    return;
                }
                width=Math.min(192,(w-46)/2.0);pad=(w-2*width-30)/2;
                height=Math.min(78,(h-34.)/count-12);
            }
            // Keep a two-way fork visible. A stack would draw the long edge through the other leaf.
            if(count==3&&ns.size()==4&&data.edges.size()==3){
                for(Node hub:ns){
                    var leaves=data.edges.stream().filter(e->e.from().equals(hub.id)).map(e->data.find(e.to())).toList();
                    var roots=data.edges.stream().filter(e->e.to().equals(hub.id)).map(e->data.find(e.from())).toList();
                    if(leaves.size()!=2||roots.size()!=1||!ns.containsAll(leaves)||!ns.containsAll(roots)||
                       java.util.stream.Stream.of(roots.getFirst(),hub,leaves.get(0),leaves.get(1)).distinct().count()!=4)continue;
                    if(tall){
                        double ch=60,gap=Math.min(46,(h-3*ch-26)/2),first=(h-ch*3-gap*2)/2;
                        double cw=Math.min(222,w-40),leaf=Math.min(192,(w-36)/2.);
                        hit.put(roots.getFirst(),new Rectangle2D.Double((w-cw)/2,first,cw,ch));
                        hit.put(hub,new Rectangle2D.Double((w-cw)/2,first+ch+gap,cw,ch));
                        for(int i=0;i<2;i++)hit.put(leaves.get(i),new Rectangle2D.Double(
                            i==0?w/2.-leaf-6:w/2.+6,first+2*(ch+gap),leaf,ch));
                        return;
                    }
                    double block=Math.min(49,(h-52)/3.0),top=(h-3*block-36)/2;
                    hit.put(roots.getFirst(),new Rectangle2D.Double((w-width)/2,top,width,block));
                    hit.put(hub,new Rectangle2D.Double((w-width)/2,top+block+16,width,block));
                    double gap=Math.min(28,w-2*width-16),start=(w-gap)/2-width;
                    for(int i=0;i<2;i++)hit.put(leaves.get(i),new Rectangle2D.Double(start+i*(width+gap),top+2*block+36,width,block));
                    return;
                }
            }
            hit.put(ns.getFirst(),new Rectangle2D.Double(pad,(h-height)/2,width,height));
            for(int i=0;i<count;i++)hit.put(ns.get(i+1),new Rectangle2D.Double(w-pad-width,(h-(height+9)*count+9)/2+i*(height+9),width,height));
        }
        void layoutPage(int width,int height){
            if(fit){
                Rectangle bounds=null;
                for(Node n:data.nodes){
                    Rectangle rect=new Rectangle(n.x,n.y,192,84);
                    bounds=bounds==null?rect:bounds.union(rect);
                }
                scale=Math.clamp(Math.min((width-64.0)/bounds.width,(height-64.0)/bounds.height),.09,1.3);
                tx=width/2.0-scale*bounds.getCenterX();ty=height/2.0-scale*bounds.getCenterY();
            }
            for(Node n:data.nodes)hit.put(n,new Rectangle2D.Double(n.x*scale+tx,n.y*scale+ty,192*scale,84*scale));
        }
        // Keep the whole node clickable even when only its title and file are visible.
        private void miniCard(Graphics2D g,Node n,int x,int y,int w,int h,boolean current,boolean work){
            boolean focus=current||n==chosen||n==hovered;
            String file=work?workPath:n.anchors.isEmpty()?"":n.anchors.getFirst().path();
            file=file.substring(file.lastIndexOf('/')+1);
            var task=history.forNode(n);
            String status=n.note?"便签":STATES[n.state];
            if(task!=null)status=(n.state==0&&!n.note?"":status+" · ")+history.stage(n,task);
            if(work)status="Codex · "+workPhase;
            else if(!n.note&&n.state==3&&task==null&&!file.isEmpty())status="";
            String detail=status.isEmpty()?file:file.isEmpty()?status:status+" · "+file;
            var accent=work&&workPhase.equals("冲突")?Ink.coral:work&&workPhase.equals("待答复")?Ink.amber:Ink.tint;
            g.setColor(n==hovered?Ink.hover:Ink.paper);
            g.fillRoundRect(x,y,w,h,12,12);
            int room=w-8,mid=x+w/2;
            var titleFont=Ink.font(h>=60?14:12,true);
            var detailFont=Ink.font(h>=60?12:11,false);
            int spacing=Math.min(h/2,g.getFontMetrics(titleFont).getHeight()+1);
            boolean twoLines=h>=g.getFontMetrics(titleFont).getHeight()+g.getFontMetrics(detailFont).getHeight();
            int line=y+h/2-(twoLines?spacing/2:0);
            g.setFont(titleFont);var fm=g.getFontMetrics();
            String name=Ink.fit(fm,work&&!twoLines?status:n.title,room);
            g.setColor(focus?accent:Ink.text);
            g.drawString(name,mid-fm.stringWidth(name)/2,line+(fm.getAscent()-fm.getDescent())/2);
            if(twoLines){
                g.setFont(detailFont);fm=g.getFontMetrics();
                String text=Ink.fit(fm,detail,room);
                g.setColor(work?accent:Ink.muted);
                g.drawString(text,mid-fm.stringWidth(text)/2,line+spacing+(fm.getAscent()-fm.getDescent())/2);
            }
        }
        void card(Graphics2D g,Node n,Rectangle2D.Double r){
            if(!r.intersects(0,0,getWidth(),getHeight()))return;
            boolean work=n==workNode&&!workPhase.isEmpty();
            boolean current=work||matches(n),selected=n==chosen||n==linkFrom;
            var accent=current?Ink.tint:selected?Ink.brass:accent(n);
            int x=(int)r.x,y=(int)r.y,w=(int)r.width,h=(int)r.height;
            if(small){miniCard(g,n,x,y,w,h,current,work);return;}
            int radius=Math.min(h/2,18);
            g.setColor(Ink.alpha(Color.BLACK,15));g.fillRoundRect(x,y+2,w,h,radius,radius);
            g.setColor(Ink.field);g.fillRoundRect(x,y,w,h,radius,radius);
            if(current||selected){g.setColor(new Color(accent.getRed(),accent.getGreen(),accent.getBlue(),22));g.fillRoundRect(x,y,w,h,radius,radius);}
            g.setColor(current||selected?accent:Ink.edge);
            g.setStroke(n.state==1?new BasicStroke(1.25f,1,1,1,new float[]{4,3},0):new BasicStroke(current||selected?1.6f:1f));
            g.drawRoundRect(x,y,w,h,radius,radius);
            if(scale<.37){g.setColor(accent);g.fillOval(x+w/2-3,y+h/2-3,6,6);return;}
            int inset=Math.max(6,(int)(14*scale));
            int first=y+(int)(h*.32)+1;
            g.setColor(accent);g.setStroke(new BasicStroke(1.4f));
            if(n.note)g.drawRect(x+inset,first-8,8,8);
            else{g.drawOval(x+inset,first-8,8,8);if(current||selected)g.fillOval(x+inset+2,first-6,5,5);}
            g.setFont(g.getFont().deriveFont(Font.BOLD,(float)(15*scale)));
            g.setColor(ink());g.drawString(ellipsis(g,n.title,w-2*inset-14),x+inset+14,first);
            g.setFont(g.getFont().deriveFont(Font.PLAIN,(float)(12*scale)));
            g.setColor(muted());String location=n.anchors.isEmpty()?"":n.anchors.getFirst().path();
            String tag=n.note?"便签":STATES[n.state];
            var task=history.forNode(n);
            String stage=history.stage(n,task);
            if(task!=null){
                if(n.state==0&&!n.note)tag=stage;
                else tag+=" · "+stage;
            }
            if(work){
                tag="Codex · "+workPhase;location=workPath;
                g.setColor(workPhase.equals("冲突")?Ink.coral:workPhase.equals("待答复")?Ink.amber:Ink.tint);
            }
            g.drawString(ellipsis(g,n.description.isBlank()?(task==null?location:task.title):n.description.lines().findFirst().orElse(""),w-2*inset),x+inset,y+(int)(h*.61));
            g.setColor(accent);g.drawString(ellipsis(g,tag+(n.anchors.isEmpty()?"":"   ·   "+n.anchors.size()+" 处实现"+(task!=null&&n.state==0?" · 结构推测":"")),w-2*inset),x+inset,y+(int)(h*.87));
        }
    }
}
