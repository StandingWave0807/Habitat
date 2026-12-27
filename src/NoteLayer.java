package habitat;

import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.editor.*;
import com.intellij.openapi.editor.event.*;
import com.intellij.openapi.editor.colors.EditorColorsManager;
import com.intellij.openapi.editor.ex.EditorEx;
import com.intellij.openapi.editor.markup.TextAttributes;
import com.intellij.openapi.fileEditor.*;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.openapi.vfs.newvfs.BulkFileListener;
import com.intellij.openapi.vfs.newvfs.events.*;

import java.awt.*;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import javax.swing.*;

/** Owns note inlays, verified navigation and a lazily acquired project session. */
public final class NoteLayer implements Disposable {
    // Opening a file must not depend on starting a Codex session.
    public static final class Files implements FileEditorManagerListener {
        static void refresh(FileEditorManager manager){
            var p=manager.getProject();
            SwingUtilities.invokeLater(()->{
                if(p.isDisposed()||p.isDefault()||p.getBasePath()==null)return;
                var layer=p.getServiceIfCreated(NoteLayer.class);
                if(layer==null&&manager.getSelectedTextEditor()!=null)layer=p.getService(NoteLayer.class);
                if(layer!=null)layer.editorChanged();
            });
        }
        @Override public void fileOpened(FileEditorManager m,VirtualFile f){refresh(m);}
        @Override public void fileClosed(FileEditorManager m,VirtualFile f){refresh(m);}
        @Override public void selectionChanged(FileEditorManagerEvent e){refresh(e.getManager());}
    }
    final Project project;
    final Path root;
    EditorRequest active;
    boolean configuring;
    boolean requestBusy(){return active!=null||configuring;}
    com.intellij.openapi.ui.popup.JBPopup popup;
    void closePopup(){
        var old=popup;popup=null;
        if(old!=null&&!old.isDisposed())old.cancel();
    }
    final ProjectNotes book;
    private volatile AtlasData savedLinks;
    private volatile Set<String> linkedSources=Set.of();
    volatile boolean filling;
    Session projectSession;
    String binding(){
        String base=Objects.requireNonNullElse(project.getBasePath(),project.getLocationHash());
        return "habitat.project."+UUID.nameUUIDFromBytes(base.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    // Created on the EDT, owned by the project. No process is started on construction.
    Session connection(){
        if(projectSession!=null)return projectSession;
        var prefs=com.intellij.ide.util.PropertiesComponent.getInstance();
        String key=binding(),base=Objects.requireNonNullElse(project.getBasePath(),project.getLocationHash());
        String product=com.intellij.openapi.application.ApplicationNamesInfo.getInstance().getProductName();
        String label=System.getProperty("habitat.lab")==null?"Habitat · "+product:Lang.t("Habitat 测试 · ")+product;
        projectSession=new Session(()->new Session.Wire(EditorContext.executable(),base),prefs.getValue(key),label);
        projectSession.restorePreference(prefs.getValue(key+".model"));
        return projectSession;
    }
    final ExecutorService io=Executors.newSingleThreadExecutor(Thread.ofVirtual().factory());
    final List<Inlay<?>> marks=new ArrayList<>();
    private Inlay<?> hovered;
    private boolean pointing;
    private void point(boolean active){
        if(pointing==active)return;
        pointing=active;
        if(seen instanceof EditorEx editor&&!editor.isDisposed())
            editor.setCustomCursor(this,active?Cursor.getPredefinedCursor(Cursor.HAND_CURSOR):null);
    }
    private void hover(Inlay<?> next,Point point){
        if(hovered!=next&&hovered!=null&&hovered.isValid()){
            ((Label)hovered.getRenderer()).highlight(null,-1,false);hovered.repaint();
        }
        hovered=next;
        var box=next==null?null:Ink.guideBounds(next,next.getBounds());
        if(box==null){point(false);return;}
        var label=(Label)next.getRenderer();
        int x=point.x-box.x,y=point.y-box.y;
        int row=label.hit(next,y);
        var link=label.destination(x,y);
        boolean title=label.containsTitle(x,y),step=label.containsStep(row,x,y);
        boolean action=title||step||link!=null||row==-2;
        if(label.pager.contains(x,y))action=Label.pageDirection(x-label.pager.x,Ink.s(20),Ink.s(68))!=0;
        point(action&&seen.getDocument().getModificationStamp()==stamp);
        if(label.highlight(link,step?row:-1,title))next.repaint();
    }
    final javax.swing.Timer timer=new javax.swing.Timer(280,e->update());
    private boolean resizing,metricsChanged;
    private final java.beans.PropertyChangeListener editorScale=e->{
        if(EditorEx.PROP_FONT_SIZE_2D.equals(e.getPropertyName())||EditorEx.PROP_FONT_SIZE.equals(e.getPropertyName()))
            reflow(true);
    };
    // Relayout the visible editor only. Never re-read project data on a theme or font change.
    private void reflow(boolean metrics){
        if(dead)return;
        if(!SwingUtilities.isEventDispatchThread()){SwingUtilities.invokeLater(()->reflow(metrics));return;}
        metricsChanged|=metrics;
        if(resizing)return;
        resizing=true;
        SwingUtilities.invokeLater(()->{
            resizing=false;
            boolean force=metricsChanged;
            metricsChanged=false;
            if(dead||seen==null||seen.isDisposed())return;
            int width=Ink.explanationWidth(seen);
            for(var mark:List.copyOf(marks))if(mark.isValid()&&(force||mark.getWidthInPixels()!=width)&&
                    mark.getRenderer() instanceof Label)mark.update();
        });
    }
    final ReadingLens lens=new ReadingLens(this);
    private static final String FOLDS="habitat.guides.opened.v1";
    // Only a fingerprint and the reader's choice are local. Source, names and paths stay out of preferences.
    private final LinkedHashMap<String,Boolean> choices=new LinkedHashMap<>();
    private void remember(Label label){
        if(!label.stored())return;
        String id=AtlasData.digest(label.key(path));
        choices.remove(id);choices.put(id,label.expanded);
        while(choices.size()>256)choices.remove(choices.keySet().iterator().next());
        var lines=choices.entrySet().stream().map(v->(v.getValue()?"+":"-")+v.getKey()).toList();
        com.intellij.ide.util.PropertiesComponent.getInstance(project).setValue(FOLDS,String.join(" ",lines));
    }
    private boolean folded(Label label){
        return Boolean.FALSE.equals(choices.get(AtlasData.digest(label.key(path))));
    }
    private List<ProjectNotes.Frame> frames=List.of();
    private Set<List<String>> shared=Set.of();
    volatile Editor seen;
    long stamp=-1;
    volatile long token;
    volatile boolean loaded,dead;
    static final String SHOW="habitat.guides.visible";
    boolean visible=true;
    volatile ProjectNotes.Review review=ProjectNotes.Review.EMPTY;
    private static final String STYLE="habitat.guides.showTranslation";
    boolean literal;
    void style(boolean code){
        if(dead||project.isDisposed()||literal==code)return;
        literal=code;
        com.intellij.ide.util.PropertiesComponent.getInstance(project).setValue(STYLE,code,false);
        clear();update();
    }
    void styles(JPopupMenu menu){
        var choices=new ButtonGroup();
        for(boolean code:new boolean[]{false,true}){
            var item=new JRadioButtonMenuItem(code?Lang.t("代码翻译"):Lang.t("Habitat 风格"),literal==code);
            choices.add(item);menu.add(item);
            item.addActionListener(e->style(code));
        }
    }
    String problem;
    String path;
    public NoteLayer(Project project){
        this.project=project;
        visible=com.intellij.ide.util.PropertiesComponent.getInstance(project).getBoolean(SHOW,true);
        literal=com.intellij.ide.util.PropertiesComponent.getInstance(project).getBoolean(STYLE,false);
        root=project.getBasePath()==null?null:Path.of(project.getBasePath()).toAbsolutePath().normalize();
        book=new ProjectNotes(root);
        String state=com.intellij.ide.util.PropertiesComponent.getInstance(project).getValue(FOLDS,"");
        for(String entry:state.split(" "))if(entry.matches("[+-][a-f0-9]{64}")&&choices.size()<256)
            choices.put(entry.substring(1),entry.startsWith("+"));
        timer.setRepeats(false);
        if(root==null)return;
        watchSidecar();
        io.execute(()->{
            try{book.load();loaded=true;}
            catch(Exception ex){error(Lang.t("无法读取 project.hab · 已保留原文件"));}
            try{savedLinks=AtlasData.saved(root);}catch(Exception ignored){/* Independent, optional map. */}
            SwingUtilities.invokeLater(()->{
                if(dead||project.isDisposed())return;
                update();
            });
        });
        com.intellij.openapi.application.ApplicationManager.getApplication().getMessageBus().connect(this)
                .subscribe(EditorColorsManager.TOPIC,scheme->reflow(true));
        var multi=EditorFactory.getInstance().getEventMulticaster();
        multi.addVisibleAreaListener(e->{
            if(!dead&&e.getEditor()==seen&&e.getOldRectangle()!=null&&e.getNewRectangle().x!=e.getOldRectangle().x)
                seen.getContentComponent().repaint(e.getNewRectangle());
            if(!dead&&e.getEditor()==seen&&e.getNewRectangle().width>0&&
                    (e.getOldRectangle()==null||e.getNewRectangle().width!=e.getOldRectangle().width))reflow(false);
        },this);
        multi.addDocumentListener(new DocumentListener(){
            @Override public void documentChanged(DocumentEvent e){
                var current=seen;
                if(current!=null&&current.getDocument()==e.getDocument()&&!dead)timer.restart();
                else if(!dead&&!linkedSources.isEmpty()){
                    var file=FileDocumentManager.getInstance().getFile(e.getDocument());
                    if(file!=null&&linkedSources.contains(file.getPath()))linkedChange();
                }
                if(!dead)lens.changed(e.getDocument());
            }
        },this);
        multi.addEditorMouseMotionListener(new EditorMouseMotionListener(){
            @Override public void mouseMoved(EditorMouseEvent e){
                if(dead||seen!=e.getEditor())return;
                var mark=e.getInlay();
                hover(mark!=null&&mark.isValid()&&mark.getRenderer() instanceof Label?mark:null,e.getMouseEvent().getPoint());
            }
        },this);
        multi.addEditorMouseListener(new EditorMouseListener(){
            @Override public void mouseExited(EditorMouseEvent e){if(seen==e.getEditor())hover(null,null);}
            @Override public void mousePressed(EditorMouseEvent e){
                if(dead||seen!=e.getEditor()||seen.getDocument().getModificationStamp()!=stamp)return;
                for(var i:marks){
                    if(!i.isValid())continue;
                    var bounds=Ink.guideBounds(i,i.getBounds());
                    if(bounds==null||!bounds.contains(e.getMouseEvent().getPoint()))continue;
                    e.consume();
                    var label=(Label)i.getRenderer();
                    int dy=e.getMouseEvent().getY()-bounds.y;
                    int row=label.hit(i,dy);
                    int dx=e.getMouseEvent().getX()-bounds.x;
                    int width=Math.min(bounds.width,i.getWidthInPixels());
                    if(SwingUtilities.isLeftMouseButton(e.getMouseEvent())&&dy>=label.footerStart){
                        Label.Destination item=label.destination(dx,dy);
                        if(item==null||!TrustedProjects.isProjectTrusted(project))return;
                        if(item.jump()!=null)jump(seen,item.jump(),false);
                        else if(label.tests.size()==1)openTest(label.tests.getFirst());
                        else lens.openTests(seen,label.shown,label.note.anchor().first(),label.tests);
                        return;
                    }
                    if(label.stored()&&row==-1&&SwingUtilities.isLeftMouseButton(e.getMouseEvent())&&
                            label.details.contains(dx,dy)){
                        lens.open(seen,label.shown,label.note.anchor().first());return;
                    }
                    if(SwingUtilities.isRightMouseButton(e.getMouseEvent())||
                            row==-1&&label.more.contains(dx,dy)&&label.stored()){
                        long generation=token;
                        var menu=new JPopupMenu();
                        var pt=e.getMouseEvent().getPoint();
                        if(label.stored())menu.add(Lang.t("查看说明与依据")).addActionListener(event->{
                            if(token==generation&&seen!=null&&!seen.isDisposed()&&seen.getDocument().getModificationStamp()==stamp)
                                lens.open(seen,label.shown,label.note.anchor().first());
                        });
                        styles(menu);
                        if(label.stored()&&label.note.translation()==null){
                            var a=label.note.anchor();
                            menu.add(Lang.t("生成代码翻译…")).addActionListener(event->{
                                var editor=e.getEditor();
                                if(token!=generation||seen!=editor||editor.isDisposed()||
                                        editor.getDocument().getModificationStamp()!=stamp)return;
                                var doc=editor.getDocument();
                                new GuideDesk(NoteLayer.this).open(editor,doc.getLineStartOffset(a.first()-1),doc.getLineEndOffset(a.last()-1));
                            });
                        }
                        menu.addSeparator();
                        if(label.stored()){
                            menu.add(Lang.t("嵌入源码")).addActionListener(event->{
                                if(token==generation)NoteConversion.run(NoteLayer.this,seen,NoteConversion.Op.EXPORT,label.note);
                            });
                            menu.add(Lang.t("编辑说明…")).addActionListener(event->{
                                var ed=e.getEditor();
                                if(token==generation&&seen==ed&&!ed.isDisposed()&&ed.getDocument().getModificationStamp()==stamp)
                                    pin(ed,label.note);
                            });
                            if(seen.getSelectionModel().hasSelection())
                                menu.add(Lang.t("扩展说明到选区")).addActionListener(event->{
                                    if(token==generation)NoteConversion.run(NoteLayer.this,seen,NoteConversion.Op.EXTEND,label.note);
                                });
                            menu.addSeparator();
                        }
                        menu.add(Lang.EN?"Ask about this code…":"询问此处代码…").addActionListener(event->{
                            if(token==generation)discuss(e.getEditor(),label.note.anchor(),"");
                        });
                        if(label.stored()&&label.shown==label.note&&label.note.text().length()<=180){
                            var prefs=com.intellij.ide.util.PropertiesComponent.getInstance();
                            String key=binding()+".guideExample",hash=GuidePolicy.exampleKey(label.note);
                            boolean chosen=hash.equals(prefs.getValue(key));
                            var sample=menu.add(chosen?Lang.t("取消范例"):(Lang.EN?"Use as sample for new drafts":"设为后续草稿范例"));
                            sample.addActionListener(event->{
                                if(token!=generation||dead)return;
                                if(chosen)prefs.unsetValue(key);else prefs.setValue(key,hash);
                            });
                        }
                        menu.show(seen.getContentComponent(),pt.x,pt.y);return;
                    }
                    if((row==-1&&!label.containsTitle(dx,dy))||(row>=0&&!label.containsStep(row,dx,dy)))return;
                    if(row==-2){
                        var items=label.pathItems(width);
                        int cell=label.slot(width,items.size());
                        int local=dx-Ink.s(6);
                        if(local<0||local>=cell*items.size())return;
                        var source=items.get(local/cell).source;
                        jump(seen,new ProjectNotes.Jump(source.title(),source.role(),
                                new AtlasData.Anchor(path,source.first(),source.first(),""),source.offset()),false);
                        return;
                    }
                    if(label.outline&&row==-1&&!e.getMouseEvent().isShiftDown()){
                        if(label.pager.contains(dx,dy)){
                            int delta=Label.pageDirection(dx-label.pager.x,Ink.s(20),Ink.s(68));
                            if(delta!=0){
                                label.page=Math.floorMod(label.page+delta,label.pages());
                                i.update();
                            }
                            return;
                        }
                        label.expanded=!label.expanded;i.update();
                        remember(label);
                    }else{
                        var a=label.note.anchor();
                        String detail=label.shown.text();
                        if(label.outline&&row>=0){
                            int index=label.page*8+row;
                            if(!label.expanded||row>=8||index>=label.size())return;
                            var step=label.step(index);
                            if(step.target()!=null&&!e.getMouseEvent().isShiftDown()){
                                jump(e.getEditor(),step,e.getMouseEvent().isControlDown()||e.getMouseEvent().isMetaDown());
                                return;
                            }
                            detail=Label.prose(step.title());
                            if(step.target()!=null&&path.equals(step.target().path()))a=step.target();
                        }
                        String draft=row<0?"":Lang.t("关于 ")+a.range()+Lang.t(" 的「")+detail+Lang.t("」，");
                        discuss(e.getEditor(),a,draft);
                    }
                    return;
                }
            }
        },this);
    }
    void discuss(Editor ed,AtlasData.Anchor at,String draft){
        if(!ed.isDisposed()&&seen==ed&&ed.getDocument().getModificationStamp()==stamp)
            EditorQuestions.open(this,ed,at,draft);
    }
    private void jump(Editor ed,ProjectNotes.Jump step,boolean symbol){
        if(ed!=seen||ed.isDisposed()||stamp!=ed.getDocument().getModificationStamp())return;
        var target=step.target();
        if(!path.equals(target.path())){
            openLink(target);return;
        }
        var doc=ed.getDocument();
        if(target.first()<1||target.first()>doc.getLineCount())return;
        int at=step.offset()<0?doc.getLineStartOffset(target.first()-1):step.offset();
        if(at>doc.getTextLength()||doc.getLineNumber(at)+1!=target.first())return;
        if(!symbol){EditorContext.unfoldAt(ed,at);reveal(target.first());}
        EditorContext.navigate(ed,at,project);
        if(!symbol||step.offset()<0)return;
        String action=switch(step.role()){
            case "definition","variable"->"FindUsages";
            case "link"->"GotoDeclaration";
            default->null;
        };
        if(action==null)return;
        if(!action.equals("GotoDeclaration")){invokeSymbol(ed,action);return;}
        long generation=token,version=stamp;
        com.intellij.openapi.application.ReadAction.nonBlocking(()->{
            var manager=com.intellij.psi.PsiDocumentManager.getInstance(project);
            if(!manager.isCommitted(doc)||doc.getModificationStamp()!=version)return false;
            var file=manager.getPsiFile(doc);
            if(file==null||!file.isValid())return false;
            var ref=file.findReferenceAt(at);
            if(ref==null||ref.isSoft())return false;
            var resolved=ref.resolve();
            return resolved!=null&&resolved.isValid();
        }).inSmartMode(project).withDocumentsCommitted(project)
          .expireWhen(()->dead||generation!=token||ed.isDisposed()||doc.getModificationStamp()!=version)
          .finishOnUiThread(com.intellij.openapi.application.ModalityState.nonModal(),resolved->{
              if(dead||generation!=token||ed.isDisposed()||project.isDisposed()||seen!=ed||
                      version!=doc.getModificationStamp()||ed.getCaretModel().getOffset()!=at||
                      FileEditorManager.getInstance(project).getSelectedTextEditor()!=ed)return;
              if(resolved)invokeSymbol(ed,action);
              else GuideActions.notifyUser(project,Lang.t("无法唯一确定调用目标，已定位到调用处"),false);
          }).submit(com.intellij.util.concurrency.AppExecutorUtil.getAppExecutorService());
    }
    private void invokeSymbol(Editor ed,String action){
        var manager=com.intellij.openapi.actionSystem.ActionManager.getInstance();
        var command=manager.getAction(action);
        if(command!=null)manager.tryToExecute(command,null,ed.getContentComponent(),"Habitat",true);
    }
    // An external editor can update a shared book without changing the active source document.
    private void watchSidecar(){
        String dir=root.resolve(".habitat").toString().replace('\\','/');
        String notes=dir+"/project.hab",atlas=dir+"/atlas.json";
        com.intellij.openapi.application.ApplicationManager.getApplication().getMessageBus().connect(this)
            .subscribe(VirtualFileManager.VFS_CHANGES,new BulkFileListener(){
                private boolean tracked(String p){return p.equals(notes)||p.equals(atlas)||p.equals(dir);}
                @Override public void after(List<? extends VFileEvent> events){
                    if(dead)return;
                    if(!linkedSources.isEmpty())for(var e:events)if(linkedSources.contains(e.getPath())||
                            e instanceof VFileMoveEvent move&&linkedSources.contains(move.getOldPath())||
                            e instanceof VFilePropertyChangeEvent prop&&linkedSources.contains(prop.getOldPath())){
                        linkedChange();break;
                    }
                    for(var e:events)if(tracked(e.getPath())||e instanceof VFileMoveEvent move&&tracked(move.getOldPath())||
                            e instanceof VFilePropertyChangeEvent prop&&tracked(prop.getOldPath())){
                        io.execute(NoteLayer.this::refreshSidecar);
                        return;
                    }
                }
            });
    }
    private void linkedChange(){
        SwingUtilities.invokeLater(()->{
            if(dead||seen==null||project.isDisposed())return;
            stamp=-1;timer.restart();
        });
    }
    private boolean linkMatches(AtlasData.Anchor a){
        try{
            ProjectFiles.safePath(root,a.path());
            var vf=com.intellij.openapi.vfs.LocalFileSystem.getInstance().findFileByNioFile(root.resolve(a.path()));
            var doc=vf==null?null:FileDocumentManager.getInstance().getCachedDocument(vf);
            if(doc!=null&&doc.getTextLength()>ProjectFiles.MAX_CHARS)return false;
            String text=doc!=null&&FileDocumentManager.getInstance().isDocumentUnsaved(doc)
                ?doc.getImmutableCharSequence().toString():GuidePass.readLinked(root,a.path());
            return new SourceIndex(text).resolve(a,true).link()!=null;
        }catch(java.io.IOException ignored){return false;}
    }
    private void refreshSidecar(){
        if(dead||project.isDisposed()||!TrustedProjects.isProjectTrusted(project))return;
        var before=book.all();boolean failed=!loaded;
        try{
            book.load();loaded=true;
        }catch(Exception ex){
            loaded=false;error(Lang.t("无法读取 project.hab · 已保留原文件"));return;
        }
        boolean linksChanged=false;
        try{
            var fresh=AtlasData.saved(root);
            linksChanged=!Objects.equals(fresh==null?null:fresh.original,savedLinks==null?null:savedLinks.original);
            savedLinks=fresh;
        }catch(Exception invalid){linksChanged=savedLinks!=null;savedLinks=null;}
        if(failed||before!=book.all()||linksChanged){
            SwingUtilities.invokeLater(()->{
                if(dead||project.isDisposed())return;
                if(loaded)problem=null;
                clear();update();
            });
        }
    }
    void reading(boolean show){
        visible=show;
        com.intellij.ide.util.PropertiesComponent.getInstance(project).setValue(SHOW,show,true);
        var status=com.intellij.openapi.wm.WindowManager.getInstance().getStatusBar(project);
        if(status!=null)status.updateWidget(GuideActions.Indicator.ID);
        clear();update();
    }
    void error(String text){SwingUtilities.invokeLater(()->{
        if(dead||project.isDisposed())return;
        if(!loaded)problem=text;
        GuideActions.notifyUser(project,text,true);
    });}
    // 解析器给出实际范围；没有语法支持时仅使用已核实的说明。
    private static void collectSections(com.intellij.psi.PsiFile file,String text,List<ProjectNotes.Section> out){
        int[] starts=new int[1+(int)text.chars().filter(c->c=='\n').count()];
        for(int i=0,n=1;i<text.length();i++)if(text.charAt(i)=='\n')starts[n++]=i+1;
        com.intellij.psi.util.PsiTreeUtil.processElements(file,element->{
            if(out.size()>=1600)return false;
            if(element==file||element.getNode()==null||element instanceof com.intellij.psi.PsiComment)return true;
            String kind=element.getNode().getElementType().toString().toUpperCase(Locale.ROOT);
            int start=element.getTextRange().getStartOffset(),end=element.getTextRange().getEndOffset();
            if(start<0||end<=start||end>text.length())return true;
            String role;
            if(element instanceof com.intellij.psi.PsiNameIdentifierOwner named&&named.getNameIdentifier()!=null){
                String name=named.getName();
                if(name==null||name.isBlank())return true;
                if(kind.contains("CLASS")||kind.contains("INTERFACE")||kind.contains("OBJECT_DECLARATION")){
                    role="definition";
                }else if(kind.contains("METHOD")||kind.contains("FUNCTION")||kind.equals("FUN")){
                    role="definition";
                }else if(kind.contains("VARIABLE")||kind.contains("PROPERTY")||kind.contains("FIELD")||kind.contains("TARGET_EXPRESSION")){
                    role="variable";
                }else return true;
                start=named.getNameIdentifier().getTextRange().getStartOffset();
            }else{
                if(kind.endsWith("IF_STATEMENT")||kind.equals("IF")||kind.endsWith("SWITCH_STATEMENT")){
                    role="branch";
                }else if(kind.matches(".*(FOR|FOREACH|WHILE)_STATEMENT")){
                    role="branch";
                }else if(kind.endsWith("RETURN_STATEMENT")||kind.endsWith("RETURN_EXPRESSION")){
                    role="output";
                }else if(kind.endsWith("THROW_STATEMENT")||kind.endsWith("RAISE_STATEMENT")){
                    role="error";
                }else if(kind.endsWith("CALL_EXPRESSION")||kind.endsWith("METHOD_CALL")){
                    role="link";
                }else return true;
                if(role.equals("link")){
                    String part=text.substring(start,Math.min(end,start+88)).split("\\n",2)[0].strip();
                    var name=java.util.regex.Pattern.compile(
                            "^(?:[\\p{L}_$][\\p{L}\\d_$]*\\s*\\??\\.\\s*)*([\\p{L}_$][\\p{L}\\d_$]*)\\s*\\(").matcher(part);
                    if(name.find())start+=name.start(1);
                    else role="callSite";
                }
            }
            if(start<0||start>=end)return true;
            int a=Arrays.binarySearch(starts,start),b=Arrays.binarySearch(starts,end-1);
            out.add(new ProjectNotes.Section(a<0?-a-1:a+1,b<0?-b-1:b+1,start,"",role));
            return true;
        });
    }
    List<AtlasData.Anchor> relatedTests(ProjectNotes.Note note){
        if(!TrustedProjects.isProjectTrusted(project))return List.of();
        return ProjectNotes.relatedTests(savedLinks,note.anchor(),
                frames.stream().flatMap(f->f.notes.stream()).toList());
    }
    void openTest(AtlasData.Anchor target){
        if(!dead&&TrustedProjects.isProjectTrusted(project))openLink(target);
    }
    private void openLink(AtlasData.Anchor target){
        if(!TrustedProjects.isProjectTrusted(project))return;
        long generation=token;
        io.execute(()->{
            try{
                ProjectFiles.safePath(root,target.path());
                var file=com.intellij.openapi.vfs.LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root.resolve(target.path()));
                if(file==null||file.getFileType().isBinary())throw new java.io.IOException();
                var doc=com.intellij.openapi.application.ReadAction.compute(()->FileDocumentManager.getInstance().getDocument(file));
                if(doc==null||doc.getTextLength()>ProjectFiles.MAX_CHARS)throw new java.io.IOException();
                long version=doc.getModificationStamp();
                var a=new SourceIndex(doc.getImmutableCharSequence().toString()).resolve(target,true).link();
                SwingUtilities.invokeLater(()->{
                    if(dead||project.isDisposed()||generation!=token)return;
                    if(!TrustedProjects.isProjectTrusted(project))return;
                    if(a==null||!file.isValid()||!root.resolve(target.path()).equals(file.toNioPath())||doc.getModificationStamp()!=version){
                        GuideActions.notifyUser(project,Lang.t("关联内容已变化，请重新关联"),true);return;
                    }
                    if(!TrustedProjects.isProjectTrusted(project))return;
                    com.intellij.openapi.command.CommandProcessor.getInstance().executeCommand(project,()->{
                        com.intellij.openapi.fileEditor.ex.IdeDocumentHistory.getInstance(project).includeCurrentCommandAsNavigation();
                        new OpenFileDescriptor(project,file,a.first()-1,0).navigate(true);
                    },Lang.t("阅读说明"),null);
                    var destination=FileEditorManager.getInstance(project).getSelectedTextEditor();
                    if(destination!=null&&destination.getDocument()==doc)arrived(destination,a.first());
                });
            }catch(Exception unavailable){
                SwingUtilities.invokeLater(()->{if(!dead&&generation==token)
                    GuideActions.notifyUser(project,Lang.t("关联文件不可用，请重新关联"),true);});
            }
        });
    }
    // Called on the project I/O queue, before publishing the frames to Swing.
    static void addLinks(List<ProjectNotes.Frame> frames,String file,Map<AtlasData.Anchor,Integer> owners,AtlasData atlas){
        if(atlas==null||owners.isEmpty())return;
        var byLine=new HashMap<Integer,ProjectNotes.Frame>();
        var nodes=new HashMap<String,AtlasData.Node>();
        for(var n:atlas.nodes)if(!n.note&&n.state!=0)nodes.put(n.id,n);
        for(var f:frames)if(!f.notes.isEmpty())byLine.put(f.source.first(),f);
        var next=new HashMap<String,List<AtlasData.Node>>();
        for(var e:atlas.edges)if(!e.inferred()&&nodes.containsKey(e.to()))
            next.computeIfAbsent(e.from(),k->new ArrayList<>()).add(nodes.get(e.to()));
        var seenLinks=new HashSet<String>();
        for(var n:atlas.nodes){
            if(!nodes.containsKey(n.id))continue;
            var lines=new LinkedHashSet<Integer>();
            for(var a:n.anchors)if(owners.containsKey(a)&&byLine.containsKey(owners.get(a)))lines.add(owners.get(a));
            if(lines.isEmpty())continue;
            var targets=new LinkedHashSet<AtlasData.Node>();
            targets.add(n);targets.addAll(next.getOrDefault(n.id,List.of()));
            for(int line:lines){
                var f=byLine.get(line);
                var focus=f.notes.getFirst();
                if(f.tests.isEmpty()&&n.anchors.stream().anyMatch(a->a.path().equals(file)&&a.digest().equals(focus.anchor().digest())))
                    f.tests=ProjectNotes.relatedTests(atlas,focus.anchor(),List.of(focus));
                for(var other:targets)for(var a:other.anchors){
                    if(a.path().equals(file)||!a.digest().matches("[a-f0-9]{64}")||!ProjectFiles.accepted(a.path())||
                            AtlasData.testPath(a.path())||!seenLinks.add(line+"#"+a.path()))continue;
                    String title=a.label().isBlank()?other.title:a.label();
                    String filename=a.path().substring(a.path().lastIndexOf('/')+1);
                    if(title.isBlank()||title.equals(a.path())||title.equals(filename))title=filename;
                    f.steps.add(new ProjectNotes.Jump(title,"link",a,-1));
                }
            }
        }
    }
    private void sections(VirtualFile file,String text,long generation,List<ProjectNotes.Section> result){
        if(text.isBlank()||dead||generation!=token)return;
        try{
            com.intellij.openapi.application.ReadAction.runBlocking(()->{
                if(dead||project.isDisposed()||token!=generation)return;
                var psi=com.intellij.psi.PsiFileFactory.getInstance(project)
                        .createFileFromText(file.getName(),file.getFileType(),text);
                if(psi!=null&&!(psi instanceof com.intellij.psi.PsiPlainTextFile))collectSections(psi,text,result);
            });
        }catch(com.intellij.openapi.project.IndexNotReadyException unavailable){result.clear();}
    }
    ProjectNotes.Review assess(List<ProjectNotes.Note> book,String path,List<ProjectNotes.Note> located,String text){
        return ProjectNotes.review(book,path,located,text)
            .withCalls(ProjectNotes.directCalls(savedLinks,path,located),this::linkMatches);
    }
    private void updateReview(ProjectNotes.Review value){
        if(review.equals(value))return;
        review=value;
        if(dead||project.isDisposed())return;
        var status=com.intellij.openapi.wm.WindowManager.getInstance().getStatusBar(project);
        if(status!=null)status.updateWidget(GuideActions.Indicator.ID);
    }
    void clear(){
        linkedSources=Set.of();
        updateReview(ProjectNotes.Review.EMPTY);
        point(false);
        hovered=null;
        token++;
        for(var i:marks)if(i.isValid()&&!i.getEditor().isDisposed())i.dispose();
        frames=List.of();
        if(seen instanceof EditorEx ex)ex.removePropertyChangeListener(editorScale);
        marks.clear();seen=null;
    }
    void editorChanged(){
        if(dead||project.isDisposed())return;
        lens.selected(FileEditorManager.getInstance(project).getSelectedTextEditor());
        update();
        // 切回已有标签页时焦点可能稍后才跟上。等 IDE 完成切换再核对一次。
        timer.restart();
    }
    void update(){
        if(dead||project.isDisposed()||root==null)return;
        var ed=FileEditorManager.getInstance(project).getSelectedTextEditor();
        if((!loaded&&problem==null)||ed==null||ed.isDisposed()||!visible){
            if(seen!=null)clear();return;
        }
        var d=ed.getDocument();
        var vf=FileDocumentManager.getInstance().getFile(d);
        Path local=vf!=null&&vf.isValid()&&vf.isInLocalFileSystem()?vf.toNioPath().normalize():null;
        String file=local!=null&&local.startsWith(root)?root.relativize(local).toString().replace('\\','/'):null;
        if(seen==ed&&stamp==d.getModificationStamp()&&Objects.equals(file,path))return;
        clear();if(!ProjectFiles.accepted(file)||d.getTextLength()>ProjectFiles.MAX_CHARS)return;
        seen=ed;stamp=d.getModificationStamp();path=file;
        if(ed instanceof EditorEx ex)ex.addPropertyChangeListener(editorScale);
        long generation=token,version=stamp;
        var snapshot=d.getImmutableCharSequence();
        var linksSource=TrustedProjects.isProjectTrusted(project)?savedLinks:null;
        io.execute(()->{
            if(generation!=token||dead)return;
            var localAnchors=new LinkedHashSet<AtlasData.Anchor>();
            if(linksSource!=null)for(var node:linksSource.nodes){
                if(node.note||node.state==0)continue;
                for(var a:node.anchors)if(file.equals(a.path()))localAnchors.add(a);
            }
            String text=snapshot.toString();
            var notes=book.all();
            var list=ProjectNotes.locate(notes,file,text);
            var calls=linksSource!=null?ProjectNotes.directCalls(linksSource,file,list):
                Map.<AtlasData.Anchor,Set<String>>of();
            if(generation!=token||dead)return;
            linkedSources=calls.keySet().stream().map(a->root.resolve(a.path()).toString().replace('\\','/'))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
            var checked=ProjectNotes.review(notes,file,list,text).withCalls(calls,this::linkMatches);
            var shared=ProjectNotes.sharedPlans(notes);
            var sections=new ArrayList<ProjectNotes.Section>();
            sections(vf,text,generation,sections);
            var frames=ProjectNotes.readingOutline(file,1+(int)text.chars().filter(c->c=='\n').count(),sections,list);
            Map<AtlasData.Anchor,Integer> owners=localAnchors.isEmpty()?Map.of():
                    new SourceIndex(text).owners(file,List.copyOf(localAnchors),frames);
            addLinks(frames,file,owners,linksSource);
            var preview=list.isEmpty()?ProjectNotes.intro(file,text):null;
            SwingUtilities.invokeLater(()->{
                if(generation!=token||dead||project.isDisposed())return;
                if(ed.isDisposed()||d.getModificationStamp()!=version||
                        ed!=FileEditorManager.getInstance(project).getSelectedTextEditor()){
                    clear();timer.restart();return;
                }
                updateReview(checked);
                this.frames=frames;
                this.shared=shared;
                for(var frame:frames){
                    // 每一条说明都来自工程或作者，语法结构只用于导航。
                    var note=frame.reference(preview);
                    if(note==null)continue;
                    display(frame,note);
                }
                if(arrival!=null&&arrival.editor()==ed)finishArrival();
            });
        });
    }
    private void display(ProjectNotes.Frame frame,ProjectNotes.Note note){
        int line=frame.source.first();
        var shown=note.view(literal);
        boolean hide=shared.contains(shown.logic())&&note.anchor().label().isBlank()&&shown.comment()==null;
        var label=Label.forFrame(frame,note,shown,hide);
        label.prefix=review.prefix(note);
        // Keep the summary in place. A reader's explicit expansion survives a reopen.
        label.expanded=label.outline&&Boolean.TRUE.equals(choices.get(AtlasData.digest(label.key(path))));
        add(seen,seen.getDocument().getLineStartOffset(line-1),30,label);
        // 本行若有多条历史批注，仍可单独编辑和嵌入，不再绘制第二个框架。
        for(int n=1;n<frame.notes.size();n++){
            var other=new Label(frame.notes.get(n),false,false);
            other.prefix=review.prefix(other.note);
            other.frame=frame;other.shown=other.note.view(literal);
            add(seen,seen.getDocument().getLineStartOffset(line-1),20,other);
        }
    }
    private void reveal(int line){
        for(var mark:marks){
            if(!mark.isValid()||!(mark.getRenderer() instanceof Label l)||l.frame==null||l.frame.source.first()!=line)continue;
            if(l.outline&&!l.expanded&&!folded(l))l.expanded=true;
            if(!l.outline)l.arrived=true;
            mark.update();
            return;
        }

    }
    private record Arrival(Editor editor,long version,int line){}
    private Arrival arrival;
    void arrived(Editor editor,int line){
        if(dead||!visible||editor.isDisposed())return;
        arrival=new Arrival(editor,editor.getDocument().getModificationStamp(),line);
        update();
        if(seen==editor&&!frames.isEmpty())finishArrival();
    }
    private void finishArrival(){
        var dest=arrival;arrival=null;
        if(dest.editor()!=seen||dest.version()!=stamp||seen.getCaretModel().getLogicalPosition().line!=dest.line()-1)return;
        reveal(dest.line());
        seen.getScrollingModel().scrollToCaret(ScrollType.CENTER);
    }
    private void add(Editor ed,int start,int priority,Label label){
        var doc=ed.getDocument();
        int end=doc.getLineEndOffset(doc.getLineNumber(start));
        label.columns=Label.indentation(doc.getImmutableCharSequence(),start,end,
                Math.max(1,ed.getSettings().getTabSize(project)));
        var mark=ed.getInlayModel().addBlockElement(start,false,true,priority,label);
        if(mark!=null)marks.add(mark);
    }
    void bookChanged(){SwingUtilities.invokeLater(()->{if(!dead){clear();update();}});}

    // Manual notes use the same range checks and undo transaction as a reviewed draft.
    void pin(Editor ed,ProjectNotes.Note exact){
        if(!GuideActions.idle(this)||!EditorContext.available(this,ed))return;
        var d=ed.getDocument();var file=FileDocumentManager.getInstance().getFile(d);
        String path=EditorContext.relative(this,file);
        if(path==null||d.getTextLength()>ProjectFiles.MAX_CHARS){error(Lang.t("不支持的源码路径"));return;}
        var range=EditorContext.Range.read(ed);
        int first=d.getLineNumber(range.start()),last=d.getLineNumber(Math.max(range.start(),range.end()-1));
        if(exact!=null){first=exact.anchor().first()-1;last=exact.anchor().last()-1;}
        if(first<0||last<first||last>=d.getLineCount())return;
        int lo=d.getLineStartOffset(first),hi=d.getLineEndOffset(last);
        if(hi-lo>100000){error(Lang.t("请缩小选区并确认源码位于当前工程"));return;}
        String raw=d.getImmutableCharSequence().subSequence(lo,hi).toString();
        if(raw.isBlank()){error(Lang.t("请选择非空的代码行"));return;}
        var at=new AtlasData.Anchor(path,first+1,last+1,AtlasData.digest(raw));
        var prior=book.all().stream().filter(n->n.anchor().path().equals(path)&&n.anchor().digest().equals(at.digest()))
                .filter(n->exact==null||n.at(exact.anchor()).equals(exact)).findFirst().orElse(null);
        if(exact!=null&&prior==null){error(Lang.t("说明已变化，请重新选择"));return;}
        var anchor=prior==null?at:new AtlasData.Anchor(path,first+1,last+1,at.digest(),prior.anchor().label());
        var target=new EditorContext.Selection(ed,file,raw,lo,hi,d.getModificationStamp());
        boolean code=literal&&prior!=null&&prior.translation()!=null;
        var entry=new Ink.Entry(Lang.t("输入代码说明…"));
        if(prior!=null)entry.setText(prior.view(code).prose());
        entry.setCaretPosition(0);
        var ok=new Ink.Key(Lang.t("保存说明"),"book",Lang.t("保存到 .habitat/project.hab"),31,()->{
            if(!target.current(this,path)||!range.matches(ed)){error(Lang.t("源码已变化，请重新选择。"));closePopup();return;}
            var value=entry.getText().strip();
            if(prior!=null&&prior.view(code).prose().equals(value)){closePopup();return;}
            try{
                var next=GuideDraft.edited(anchor,value);
                if(prior!=null&&prior.translation()!=null)
                    next=next.withTranslation(prior.view(code).translation()).view(code);
                NoteConversion.keep(this,target,anchor,next,prior,()->range.matches(ed));
                closePopup();
            }catch(IllegalArgumentException ex){error(ex.getMessage());}
        });
        ok.primary=true;entry.shortcuts(()->ok.doClick(0));
        var secondary=prior!=null?new Ink.Key(Lang.t("取消"),null,Lang.t("取消"),30,this::closePopup):
                new Ink.Key(Lang.t("嵌入源码"),null,Lang.t("作为注释写入当前文件"),30,()->{
                    if(!target.current(this,path)||!range.matches(ed)){error(Lang.t("源码已变化，请重新选择"));closePopup();return;}
                    try{
                        var note=GuideDraft.edited(anchor,entry.getText());
                        closePopup();
                        NoteConversion.run(this,ed,NoteConversion.Op.DRAFT,note);
                    }catch(IllegalArgumentException ex){error(ex.getMessage());}
                });
        closePopup();
        var shell=new JPanel(new BorderLayout(0,Ink.s(9)));
        shell.setBorder(Ink.pad(13,14,9,14));shell.setBackground(Ink.paper);
        shell.add(Ink.heading("book",code?Lang.t("代码翻译"):Lang.t("说明"),anchor.range()),BorderLayout.NORTH);
        var actions=Ink.row();
        actions.add(secondary);actions.add(Box.createHorizontalGlue());actions.add(ok);
        var form=new Ink.Frame(entry,actions);
        shell.add(form);
        shell.setPreferredSize(new Dimension(EditorContext.width(ed,446),
                Math.max(Ink.s(190),Math.min(Ink.s(300),shell.getPreferredSize().height+Ink.s(16)))));
        popup=EditorContext.show(ed,lo,shell,entry,()->{});
    }
    @Override public void dispose(){
        dead=true;if(projectSession!=null)projectSession.close();
        closePopup();lens.close();timer.stop();clear();io.shutdown();
    }

    static final class Label implements EditorCustomElementRenderer{
        final ProjectNotes.Note note;
        ProjectNotes.Note shown;
        final boolean outline,generated;
        ProjectNotes.Frame frame;
        boolean stored(){return !preview&&!note.anchor().digest().isBlank();}
        List<ProjectNotes.Jump> flow;
        List<ProjectNotes.Jump> links=List.of();
        List<AtlasData.Anchor> tests=List.of();
        record Destination(Rectangle bounds,String caption,ProjectNotes.Jump jump){}
        private final List<Destination> destinations=new ArrayList<>();
        private int footerStart=Integer.MAX_VALUE;
        Destination destination(int x,int y){
            for(var item:destinations)if(item.bounds.contains(x,y))return item;
            return null;
        }
        static Label forFrame(ProjectNotes.Frame frame,ProjectNotes.Note note,ProjectNotes.Note shown,boolean hide){
            var steps=frame.reading(shown,hide);
            var links=frame.destinations(shown);
            var label=new Label(note,!steps.isEmpty()||!links.isEmpty()||!frame.tests.isEmpty(),false);
            label.frame=frame;label.shown=shown;label.preview=frame.notes.isEmpty();
            label.flow=steps;label.links=links;label.tests=frame.tests;
            return label;
        }
        private record Line(int top,int height,int indent,List<GuideText.Row> rows,String link){}
        private final List<Line> lines=new ArrayList<>();
        String key(String file){return stored()?file+"#guide#"+note.anchor().digest():frame.key(file);}
        int page;
        int size(){return flow!=null?flow.size():frame==null?note.logic().size():frame.steps.size();}
        ProjectNotes.Jump step(int index){return (flow==null?frame.steps:flow).get(index);}
        int pages(){return Math.max(1,(size()+7)/8);}
        boolean hasPath(){return (expanded&&shown.evidence()==null||preview||arrived)&&frame!=null&&frame.parent!=null;}
        boolean arrived;
        List<ProjectNotes.Frame> pathItems(int width){
            return frame.ancestors(Math.max(1,Math.min(4,(width-Ink.s(12))/Ink.s(132))));
        }
        int slot(int width,int count){return Math.max(1,(width-Ink.s(12))/count);}
        static int pageDirection(int x,int leftEnd,int rightStart){
            return x<0?0:x<leftEnd?-1:x>=rightStart?1:0;
        }
        final Rectangle details=new Rectangle(),more=new Rectangle(),pager=new Rectangle();
        boolean expanded,preview,hover;
        private int hotRow=-1;
        private Destination hotLink;
        boolean highlight(Destination link,int row,boolean over){
            if(hotLink==link&&hotRow==row&&hover==over)return false;
            hotLink=link;hotRow=row;hover=over;return true;
        }
        String prefix="";
        String cue(){
            if(prefix.isBlank()&&generated)return "AI · ";
            if(!prefix.startsWith("L")||!prefix.contains(" · "))return prefix;
            return (Lang.EN?"Review ":"核对 ")+prefix.substring(0,prefix.indexOf(" · "))+" · ";
        }
        String summary(){return cue()+shown.text();}
        Label(ProjectNotes.Note note,boolean outline,boolean expanded){
            this.note=note;this.shown=note;this.outline=outline;this.expanded=expanded;generated=note.automatic();
        }
        private GuideText style;
        private List<GuideText.Row> heading=List.of();
        int columns;
        int left;
        private int titleTop;
        boolean containsTitle(int x,int y){
            if(style==null||y<titleTop||x<left)return false;
            if(more.contains(x,y)||details.contains(x,y)||pager.contains(x,y))return true;
            int line=(y-titleTop)/style.row;
            return line<heading.size()&&x<=left+style.lead+heading.get(line).width()+Ink.s(5);
        }
        boolean containsStep(int index,int x,int y){
            if(index<0||index>=lines.size()||x<left+style.lead)return false;
            var line=lines.get(index);
            if(y<line.top()||y>=line.top()+line.height())return false;
            int row=(y-line.top())/style.row;
            if(row>=line.rows().size()||row>0&&x<line.indent())return false;
            return x<=line.indent()+line.rows().get(row).width()+Ink.s(5);
        }
        static int indentation(CharSequence text,int start,int end,int tabs){
            tabs=Math.max(1,tabs);
            int col=0;
            for(int k=start;k<end;k++){
                char c=text.charAt(k);
                if(c==' ')col++;
                else if(c=='\t')col+=tabs-col%tabs;
                else break;
            }
            return col;
        }
        int hit(Inlay i,int y){
            if(y>=0&&y<titleTop&&hasPath())return -2;
            for(int n=0;n<lines.size();n++){
                var line=lines.get(n);
                if(y>=line.top()&&y<line.top()+line.height())return n;
            }
            return -1;
        }
        public int calcWidthInPixels(Inlay i){
            return Ink.explanationWidth(i.getEditor());
        }
        public int calcHeightInPixels(Inlay i){
            return measureFlow(i);
        }
        static String prose(String step){return step.replaceFirst("^[├└│↳─ ]+","");}
        private int footer(Inlay i,int width,int top){
            if(!expanded||links.isEmpty()&&tests.isEmpty()||width<Ink.s(120))return top;
            footerStart=top;
            int start=left+style.lead,right=width-Ink.s(6),height=style.row;
            var fm=i.getEditor().getContentComponent().getFontMetrics(style.small);
            int x=start,y=top+Ink.s(1);
            for(int n=0;n<links.size()+(tests.isEmpty()?0:1);n++){
                var jump=n<links.size()?links.get(n):null;
                String name;
                if(jump!=null){
                    var path=jump.target().path();
                    var leaf=path.substring(path.lastIndexOf('/')+1);
                    name=jump.title().equals(leaf)?leaf:jump.title()+" · "+leaf;
                    if(fm.stringWidth(name)>right-start-Ink.s(17))name=leaf;
                }else name=(Lang.EN?(tests.size()==1?"1 test":tests.size()+" tests"):"相关测试 "+tests.size());
                int arrow=Ink.s(14);
                String caption=Ink.fit(fm,name,Math.max(0,right-start-arrow));
                int length=fm.stringWidth(caption)+arrow;
                if(x>start&&x+length>right){x=start;y+=height;}
                destinations.add(new Destination(new Rectangle(x,y,length,height),caption,jump));
                x+=length+Ink.s(16);
            }
            return y+height;
        }
        private int measureFlow(Inlay i){
            footerStart=Integer.MAX_VALUE;destinations.clear();hotLink=null;hotRow=-1;
            lines.clear();
            var ed=i.getEditor();
            var view=ed.getContentComponent();
            style=new GuideText(ed);
            int width=calcWidthInPixels(i);
            int step=style.row;
            details.setBounds(0,0,0,0);more.setBounds(0,0,0,0);pager.setBounds(0,0,0,0);
            int pageWidth=expanded&&pages()>1?Ink.s(90):0;
            int endX=width-pageWidth;
            // Place the marker within the indentation. A slim split still needs room for a full name.
            left=Math.min(Math.max(0,columns*style.cell-style.lead),
                    Math.max(0,endX-style.lead-Math.round(style.body.getSize2D()*10)));
            int room=Math.max(Ink.s(18),endX-left-style.lead-Ink.s(2));
            titleTop=hasPath()?step:0;
            // Keep short notes readable in a thin split, especially when they have no disclosure.
            int limit=!outline&&room<style.body.getSize2D()*20?5:3;
            heading=style.wrap(summary(),room,expanded?Integer.MAX_VALUE:limit,cue().length(),!prefix.isBlank());
            // A hover reveals actions only in the blank area after the title. Its size never
            // changes line breaking. The context menu also works when no horizontal room is left.
            int x=left+style.lead+(heading.isEmpty()?0:heading.getFirst().width())+Ink.s(5);
            if(pageWidth>0)pager.setBounds(endX,titleTop,pageWidth,step);
            int moreWidth=Ink.s(22);
            if(stored()&&x+moreWidth<=endX){
                int detailWidth=view.getFontMetrics(style.small).stringWidth(Lang.t("详情"))+Ink.s(14);
                if(x+detailWidth+moreWidth<=endX){
                    details.setBounds(x,titleTop,detailWidth,step);
                    x+=detailWidth;
                }
                more.setBounds(x,titleTop,moreWidth,step);
            }
            int top=titleTop+step*Math.max(1,heading.size());
            if(!expanded)return top;
            int end=Math.min(8*page+8,size());
            int numberWidth=0;
            var fm=view.getFontMetrics(style.numbers);
            for(int k=8*page;k<end;k++){
                String text=reference(step(k));
                if(!text.isEmpty())numberWidth=Math.max(numberWidth,fm.stringWidth(text)+Ink.s(11));
            }
            for(int k=8*page;k<end;k++){
                var jump=step(k);
                String text=jump.title();
                int indent=left+style.lead+numberWidth+(text.matches("^[├└│↳].*")?style.lead:0)
                        +(text.startsWith("│")?style.lead:0);
                indent=Math.min(indent,Math.max(0,width-Ink.s(38)));
                var rows=style.wrap(prose(text),Math.max(Ink.s(24),width-indent-Ink.s(7)),Integer.MAX_VALUE,0,false);
                int height=step*Math.max(1,rows.size());
                lines.add(new Line(top,height,indent,rows,reference(jump)));
                top+=height;
            }
            return footer(i,width,top)+Ink.s(3);
        }
        private String reference(ProjectNotes.Jump jump){
            return jump.target()==null?"":jump.target().path().equals(note.anchor().path())?"L"+jump.target().first():"↗";
        }
        public void paint(Inlay i,Graphics g,Rectangle box,TextAttributes attrs){
            if(style==null)measureFlow(i);
            var b=Ink.guideBounds(i,box);
            var p=Ink.pen(g);
            try{
                int width=Math.min(b.width,i.getWidthInPixels());
                p.clipRect(b.x,b.y,width,b.height);
                p.translate(b.x,b.y);
                int step=style.row;
                if(hasPath()){
                    var path=pathItems(width);
                    int slot=slot(width,path.size());
                    p.setFont(style.small);
                    int y=Ink.baseline(p.getFontMetrics(),0,step);
                    for(int k=0;k<path.size();k++){
                        int x=Ink.s(6)+slot*k;
                        p.setColor(style.link);
                        draw(p,path.get(k).caption(),x,y,slot-Ink.s(18));
                        p.setColor(style.subtle);p.drawString("›",x+slot-Ink.s(14),y);
                    }
                }
                int x=left+style.lead;
                int cx=left+style.lead/3,cy=titleTop+step/2;
                Color accent=prefix.isBlank()?(hover?style.link:style.symbol):style.warning;
                p.setStroke(new BasicStroke(Math.max(1f,style.lead/13f),BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
                p.setColor(accent);
                int radius=Math.max(3,style.lead/5);
                if(outline){
                    int dx=expanded?radius:radius*2/3,dy=expanded?radius*2/3:radius;
                    if(expanded)p.drawPolyline(new int[]{cx-dx,cx,cx+dx},new int[]{cy-dy,cy+dy,cy-dy},3);
                    else p.drawPolyline(new int[]{cx-dx,cx+dx,cx-dx},new int[]{cy-dy,cy,cy+dy},3);
                }else{
                    p.setColor(prefix.isBlank()&&!hover?style.marker:accent);
                    style.noteIcon(p,cx,cy);
                }
                int middle=cy;
                for(var title:heading){
                    title.draw(p,x,middle,preview?style.subtle:style.ink);
                    middle+=step;
                }
                p.setFont(style.small);
                int baseline=Ink.baseline(p.getFontMetrics(),titleTop,step);
                if(hover&&!more.isEmpty()){
                    p.setColor(style.subtle);
                    int dot=Ink.s(2);
                    for(int n=-1;n<=1;n++)p.fillOval(more.x+more.width/2+n*Ink.s(5)-dot/2,cy-dot/2,dot,dot);
                    if(!details.isEmpty()){
                        p.setColor(style.link);p.drawString(Lang.t("详情"),details.x+Ink.s(7),baseline);
                    }
                }
                if(!outline||!expanded)return;
                if(pages()>1){
                    int start=pager.x;
                    p.setColor(style.subtle);
                    p.drawString("‹",start+Ink.s(7),baseline);
                    draw(p,(page+1)+"/"+pages(),start+Ink.s(23),baseline,Ink.s(43));
                    p.drawString("›",start+Ink.s(73),baseline);
                }
                p.setColor(style.rule);
                p.setStroke(new BasicStroke(Math.max(1,Ink.s(1))));
                p.drawLine(cx,titleTop+step,cx,b.height-Ink.s(7));
                for(int n=0;n<lines.size();n++){
                    var line=lines.get(n);
                    boolean hot=hotRow==n&&step(8*page+n).target()!=null;
                    if(!line.link().isEmpty()){
                        p.setFont(style.numbers);
                        p.setColor(hot?style.link:style.subtle);
                        p.drawString(line.link(),x,Ink.baseline(p.getFontMetrics(),line.top(),step));
                    }
                    int y=line.top()+step/2;
                    for(var text:line.rows()){
                        text.draw(p,line.indent(),y,hot?style.link:style.detail);
                        y+=step;
                    }
                }
                p.setFont(style.small);
                for(var item:destinations){
                    var r=item.bounds();
                    int y=Ink.baseline(p.getFontMetrics(),r.y,r.height);
                    p.setColor(item==hotLink?style.link:style.symbol);
                    p.drawString(item.caption(),r.x,y);
                    if(item==hotLink)p.drawLine(r.x,y+Ink.s(3),r.x+p.getFontMetrics().stringWidth(item.caption()),y+Ink.s(3));
                    int sz=Math.max(Ink.s(5),p.getFont().getSize()/2);
                    int ax=r.x+r.width-sz-Ink.s(3),ay=r.y+(step-sz)/2;
                    p.setStroke(new BasicStroke(Math.max(1f,style.lead/16f),BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
                    p.drawLine(ax,ay+sz,ax+sz,ay);
                    p.drawPolyline(new int[]{ax,ax+sz,ax+sz},new int[]{ay,ay,ay+sz},3);
                }
            }finally{p.dispose();}
        }
        void draw(Graphics g,String text,int x,int y,int width){
            g.drawString(Ink.fit(g.getFontMetrics(),text,width),x,y);
        }
    }
}
