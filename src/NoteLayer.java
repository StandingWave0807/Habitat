package habitat;

import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.editor.*;
import com.intellij.openapi.editor.event.*;
import com.intellij.openapi.editor.markup.TextAttributes;
import com.intellij.openapi.fileEditor.*;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;

import java.awt.*;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import javax.swing.*;

/** Durable block inlays, independent of temporary cursor / plan decoration lifetime. */
public final class NoteLayer implements Disposable {
    // Opening a file must not depend on opening Chat or starting a Codex session.
    public static final class Files implements FileEditorManagerListener {
        private void refresh(FileEditorManager manager){
            var p=manager.getProject();
            SwingUtilities.invokeLater(()->{
                if(!p.isDisposed()&&!p.isDefault()&&p.getBasePath()!=null)
                    p.getService(NoteLayer.class).editorChanged();
            });
        }
        @Override public void fileOpened(FileEditorManager m,VirtualFile f){refresh(m);}
        @Override public void fileClosed(FileEditorManager m,VirtualFile f){refresh(m);}
        @Override public void selectionChanged(FileEditorManagerEvent e){refresh(e.getManager());}
    }
    final Project project;
    final Path root;
    final List<MapWindow.Panel> panels=new ArrayList<>();
    final ProjectNotes book;
    final ExecutorService io=Executors.newSingleThreadExecutor(Thread.ofVirtual().factory());
    final List<Inlay<?>> marks=new ArrayList<>();
    private Inlay<?> hovered;
    private void hover(Inlay<?> next){
        if(hovered==next)return;
        if(hovered!=null&&hovered.isValid()){
            ((Label)hovered.getRenderer()).hover=false;hovered.repaint();
        }
        hovered=next;
        if(next!=null){((Label)next.getRenderer()).hover=true;next.repaint();}
    }
    final List<Inlay<?>> discussions=new ArrayList<>();
    record ThreadLink(AtlasData.Anchor at,String caption) implements EditorCustomElementRenderer{
        public int calcWidthInPixels(Inlay i){return Ink.s(270);}
        public int calcHeightInPixels(Inlay i){return Ink.s(24);}
        public void paint(Inlay i,Graphics g,Rectangle b,TextAttributes attrs){
            var p=Ink.pen(g);
            try{
                b=Ink.guideBounds(i,b);
                p.setFont(Ink.font(12,false));p.setColor(Ink.tint);
                p.drawString("›  "+caption,b.x+Ink.s(9),b.y+Ink.s(16));
            }finally{p.dispose();}
        }
    }
    final javax.swing.Timer timer=new javax.swing.Timer(280,e->update());
    private boolean resizing;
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
    boolean visible=true;
    private static final String STYLE="habitat.guides.showTranslation";
    boolean literal;
    Experience experience;
    boolean canSwitch(){
        return !dead&&!project.isDisposed()&&panels.stream().noneMatch(ui->ui.busy);
    }
    void choose(Experience value){
        if(!canSwitch()||experience==value)return;
        experience=value;
        com.intellij.ide.util.PropertiesComponent.getInstance(project).setValue(Experience.KEY,value.name());
        lens.close();
        for(var ui:panels){
            ui.session.experience=value;
            ui.workbench.adapt();
        }
        clear();update();
    }
    void experiences(JPopupMenu menu){
        var group=new ButtonGroup();
        for(var e:Experience.values()){
            var item=new JRadioButtonMenuItem(e.tag+"    "+e.title,experience==e);
            item.setEnabled(canSwitch());item.addActionListener(event->choose(e));
            group.add(item);menu.add(item);
        }
    }
    void style(boolean code){
        if(dead||project.isDisposed()||literal==code)return;
        literal=code;
        com.intellij.ide.util.PropertiesComponent.getInstance(project).setValue(STYLE,code,false);
        clear();update();
    }
    void styles(JPopupMenu menu){
        var choices=new ButtonGroup();
        for(boolean code:new boolean[]{false,true}){
            var item=new JRadioButtonMenuItem(code?"代码翻译":"Habitat 风格",literal==code);
            choices.add(item);menu.add(item);
            item.addActionListener(e->style(code));
        }
        menu.addSeparator();experiences(menu);
    }
    String problem;
    String path;
    private List<ProjectNotes.Section> callSites=List.of();
    public NoteLayer(Project project){
        this.project=project;
        experience=Experience.restore(com.intellij.ide.util.PropertiesComponent.getInstance(project).getValue(Experience.KEY));
        literal=com.intellij.ide.util.PropertiesComponent.getInstance(project).getBoolean(STYLE,false);
        root=project.getBasePath()==null?null:Path.of(project.getBasePath()).toAbsolutePath().normalize();
        book=new ProjectNotes(root);
        String state=com.intellij.ide.util.PropertiesComponent.getInstance(project).getValue(FOLDS,"");
        for(String entry:state.split(" "))if(entry.matches("[+-][a-f0-9]{64}")&&choices.size()<256)
            choices.put(entry.substring(1),entry.startsWith("+"));
        timer.setRepeats(false);
        if(root==null)return;
        io.execute(()->{
            try{book.load();loaded=true;}
            catch(Exception ex){error("无法读取 project.hab · 已保留原文件");}
            SwingUtilities.invokeLater(()->{
                if(dead||project.isDisposed())return;
                refreshLinks();update();
            });
        });
        var multi=EditorFactory.getInstance().getEventMulticaster();
        multi.addVisibleAreaListener(e->{
            if(!dead&&e.getEditor()==seen&&e.getOldRectangle()!=null&&e.getNewRectangle().x!=e.getOldRectangle().x)
                seen.getContentComponent().repaint(e.getNewRectangle());
            if(dead||resizing||e.getEditor()!=seen||e.getNewRectangle().width<=0||
                    e.getOldRectangle()!=null&&e.getNewRectangle().width==e.getOldRectangle().width)return;
            resizing=true;
            SwingUtilities.invokeLater(()->{
                resizing=false;
                if(dead||seen==null||seen.isDisposed())return;
                int width=Ink.explanationWidth(seen);
                for(var mark:List.copyOf(marks))if(mark.isValid()&&mark.getWidthInPixels()!=width&&
                        mark.getRenderer() instanceof Label)mark.update();
            });
        },this);
        multi.addDocumentListener(new DocumentListener(){
            @Override public void documentChanged(DocumentEvent e){
                var current=seen;
                if(current!=null&&current.getDocument()==e.getDocument()&&!dead)timer.restart();
                if(!dead)lens.changed(e.getDocument());
            }
        },this);
        multi.addEditorMouseMotionListener(new EditorMouseMotionListener(){
            @Override public void mouseMoved(EditorMouseEvent e){
                if(dead||seen!=e.getEditor())return;
                var mark=e.getInlay();
                hover(mark!=null&&mark.isValid()&&mark.getRenderer() instanceof Label?mark:null);
            }
        },this);
        multi.addEditorMouseListener(new EditorMouseListener(){
            @Override public void mouseExited(EditorMouseEvent e){if(seen==e.getEditor())hover(null);}
            @Override public void mousePressed(EditorMouseEvent e){
                if(dead||seen!=e.getEditor()||seen.getDocument().getModificationStamp()!=stamp)return;
                for(var i:discussions){
                    if(!i.isValid()||panels.isEmpty())continue;
                    var bounds=Ink.guideBounds(i,i.getBounds());
                    if(bounds==null||!bounds.contains(e.getMouseEvent().getPoint())||
                            e.getMouseEvent().getX()-bounds.x>=i.getWidthInPixels())continue;
                    e.consume();
                    panels.getFirst().workbench.chats.here(seen,((ThreadLink)i.getRenderer()).at(),"");
                    return;
                }
                for(var i:marks){
                    if(!i.isValid())continue;
                    var bounds=Ink.guideBounds(i,i.getBounds());
                    if(bounds==null||!bounds.contains(e.getMouseEvent().getPoint()))continue;
                    e.consume();
                    var label=(Label)i.getRenderer();
                    int row=label.hit(i,e.getMouseEvent().getY()-bounds.y);
                    int dx=e.getMouseEvent().getX()-bounds.x;
                    int width=Math.min(bounds.width,i.getWidthInPixels());
                    if(label.stored()&&row==-1&&SwingUtilities.isLeftMouseButton(e.getMouseEvent())&&
                            dx>=label.detailStart(width)&&dx<width-Ink.s(29)){
                        lens.open(seen,label.shown,label.note.anchor().first());return;
                    }
                    if(SwingUtilities.isRightMouseButton(e.getMouseEvent())||
                            row==-1&&dx>=width-Ink.s(29)&&label.stored()){
                        long generation=token;
                        var menu=new JPopupMenu();
                        var pt=e.getMouseEvent().getPoint();
                        if(label.stored())menu.add("查看说明与依据").addActionListener(event->{
                            if(token==generation&&seen!=null&&!seen.isDisposed()&&seen.getDocument().getModificationStamp()==stamp)
                                lens.open(seen,label.shown,label.note.anchor().first());
                        });
                        styles(menu);
                        if(label.stored()&&label.note.translation()==null){
                            var a=label.note.anchor();
                            menu.add("生成代码翻译…").addActionListener(event->{
                                var editor=e.getEditor();
                                MapWindow.AskHere.activate(project,ui->{
                                    if(token!=generation||seen!=editor||editor.isDisposed()||
                                            editor.getDocument().getModificationStamp()!=stamp)return;
                                    var doc=editor.getDocument();
                                    ui.guides.open(editor,doc.getLineStartOffset(a.first()-1),doc.getLineEndOffset(a.last()-1),false);
                                });
                            });
                        }
                        menu.addSeparator();
                        if(label.stored()){
                            menu.add("嵌入源码").addActionListener(event->{
                                if(token==generation)NoteConversion.run(NoteLayer.this,seen,NoteConversion.Op.EXPORT,label.note);
                            });
                            menu.add("编辑说明…").addActionListener(event->{
                                var ed=e.getEditor();
                                MapWindow.AskHere.activate(project,ui->{
                                    if(seen==ed&&!ed.isDisposed()&&ed.getDocument().getModificationStamp()==stamp)
                                        pin(ed,ui,label.note);
                                });
                            });
                            if(!panels.isEmpty()&&label.shown==label.note&&label.note.text().length()<=180){
                                var panel=panels.getFirst();
                                String key=panel.binding+".guideExample",hash=GuidePolicy.exampleKey(label.note);
                                boolean chosen=hash.equals(panel.prefs.getValue(key));
                                var sample=menu.add(chosen?"取消范例":"设为说明范例并随下次结对发送");
                                sample.addActionListener(event->{
                                    if(token!=generation||panel.disposed)return;
                                    if(chosen)panel.prefs.unsetValue(key);else panel.prefs.setValue(key,hash);
                                    panel.state.setText(chosen?"已取消范例":"已设为工程说明范例");
                                });
                            }
                            if(seen.getSelectionModel().hasSelection())
                                menu.add("扩展说明到选区").addActionListener(event->{
                                    if(token==generation)NoteConversion.run(NoteLayer.this,seen,NoteConversion.Op.EXTEND,label.note);
                                });
                            menu.addSeparator();
                        }
                        menu.add("分析变更影响").addActionListener(event->{
                            if(token==generation)discuss(e.getEditor(),label.note.anchor(),
                                    experience==Experience.PRO?experience.question():
                                        ProjectNotes.maintenanceQuestion(label.note.anchor().range()));
                        });
                        menu.add(experience==Experience.PRO?"定位异常路径":"排查异常").addActionListener(event->{
                            if(token==generation)discuss(e.getEditor(),label.note.anchor(),experience.debug());
                        });
                        menu.add("讨论此处代码").addActionListener(event->{
                            if(token==generation)discuss(e.getEditor(),label.note.anchor(),"");
                        });
                        if(label.frame==null){menu.show(seen.getContentComponent(),pt.x,pt.y);return;}
                        var source=label.frame.source;
                        var editor=e.getEditor();
                        long version=stamp;
                        var locate=menu.add("在工程图中定位 · L"+source.first());
                        locate.addActionListener(event->{
                            if(token!=generation||editor!=seen||editor.isDisposed())return;
                            MapWindow.AskHere.activate(project,p->p.workbench.atlas.locate(editor,source.first(),source.last(),version));
                        });
                        var offsets=callSites.stream().filter(site->site.first()>=source.first()&&site.last()<=source.last())
                                .map(ProjectNotes.Section::offset).distinct().toList();
                        var analyze=menu.add("分析此处跨文件调用 · "+offsets.size()+" 处");
                        analyze.setEnabled(!offsets.isEmpty()&&!panels.isEmpty()&&!panels.getFirst().busy);
                        analyze.addActionListener(event->{
                            if(token!=generation||panels.isEmpty()||editor!=seen||editor.isDisposed())return;
                            var ui=panels.getFirst();
                            if(!ui.busy)ui.workbench.atlas.inferCalls(editor,version,offsets,
                                    message->{if(!ui.disposed&&!ui.busy)ui.state.setText(message);});
                        });
                        menu.add("Shift+单击讨论 · Ctrl+单击查看定义或引用").setEnabled(false);
                        menu.show(seen.getContentComponent(),pt.x,pt.y);return;
                    }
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
                        if(label.expanded&&label.pages()>1&&dx>=label.pagerStart(width)){
                            int delta=Label.pageDirection(dx-label.pagerStart(width),Ink.s(20),Ink.s(68));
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
                            if(step.target()!=null)a=step.target();
                        }
                        String draft=label.preview&&row<0
                            ? (label.empty?"请在 "+a.path()+" 中实现":ProjectNotes.maintenanceQuestion(a.path()))
                            : "关于 "+a.range()+" 的「"+detail+"」，";
                        discuss(e.getEditor(),a,draft);
                    }
                    return;
                }
            }
        },this);
    }
    void discuss(Editor ed,AtlasData.Anchor at,String draft){
        long version=ed.getDocument().getModificationStamp();
        java.util.function.Consumer<MapWindow.Panel> open=p->{
            if(ed.isDisposed()||ed.getDocument().getModificationStamp()!=version)return;
            if(at.path().equals(path))p.workbench.chats.here(ed,at,draft);
            else p.workbench.discuss(draft);
        };
        if(!panels.isEmpty())open.accept(panels.getFirst());
        else MapWindow.AskHere.activate(project,open);
    }
    private void jump(Editor ed,ProjectNotes.Jump step,boolean symbol){
        if(ed!=seen||ed.isDisposed()||stamp!=ed.getDocument().getModificationStamp())return;
        var target=step.target();
        var ui=panels.isEmpty()?null:panels.getFirst();
        if(ui!=null)ui.follow.setSelected(false);
        if(!path.equals(target.path())){
            if(ui!=null)ui.workbench.atlas.readOnly(target);
            return;
        }
        var doc=ed.getDocument();
        if(target.first()<1||target.first()>doc.getLineCount())return;
        int at=step.offset()<0?doc.getLineStartOffset(target.first()-1):step.offset();
        if(at>doc.getTextLength()||doc.getLineNumber(at)+1!=target.first())return;
        if(ui!=null)ui.presence.bookmark();
        else com.intellij.openapi.command.CommandProcessor.getInstance().executeCommand(project,()->
                com.intellij.openapi.fileEditor.ex.IdeDocumentHistory.getInstance(project).includeCurrentCommandAsNavigation(),
                "阅读说明",null);
        if(!symbol){Presence.unfoldAt(ed,at);reveal(target.first());}
        ed.getSelectionModel().removeSelection();
        ed.getCaretModel().moveToOffset(at);
        if(ui!=null){
            ui.presence.navigateTo(ed,target.first());
            ui.workbench.sync();
        }else ed.getScrollingModel().scrollToCaret(ScrollType.MAKE_VISIBLE);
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
              else if(ui!=null&&!ui.disposed&&!ui.busy)ui.state.setText("无法唯一确定调用目标，已定位到调用处");
          }).submit(com.intellij.util.concurrency.AppExecutorUtil.getAppExecutorService());
    }
    private void invokeSymbol(Editor ed,String action){
        var manager=com.intellij.openapi.actionSystem.ActionManager.getInstance();
        var command=manager.getAction(action);
        if(command!=null)manager.tryToExecute(command,null,ed.getContentComponent(),"Habitat",true);
    }
    void attach(MapWindow.Panel ui){
        panels.add(ui);ui.readMode.setSelected(visible);ui.presence.mode(visible);
        if(problem!=null)ui.state.setText(problem);
        if(loaded)ui.workbench.readingLinks(book.all());
        if(!ui.workbench.chats.log.turns.isEmpty())clear();
        update();
    }
    void detach(MapWindow.Panel ui){panels.remove(ui);}
    void refreshLinks(){for(var ui:panels)ui.workbench.readingLinks(book.all());}
    void reading(boolean show){visible=show;clear();update();}
    // 施工中的位置只保留当前目标，不再叠加旧说明或空文件提示。
    void writingAt(Editor ed,int offset){
        if(seen!=ed||dead||ed.isDisposed())return;
        int line=ed.getDocument().getLineNumber(offset)+1;
        marks.removeIf(mark->{
            if(!mark.isValid())return true;
            if(!(mark.getRenderer() instanceof Label label)||!label.preview&&label.note.anchor().first()!=line)return false;
            mark.dispose();return true;
        });
    }
    void afterWrite(Editor ed){
        if(!dead&&visible&&ed!=null&&seen==ed){stamp=-1;timer.restart();}
    }
    void reloadLinks(){
        if(!dead&&visible){clear();update();}
    }
    void error(String text){SwingUtilities.invokeLater(()->{
        if(dead)return;
        if(!loaded)problem=text;
        for(var ui:panels)ui.state.setText(text);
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
    private void addLinks(List<ProjectNotes.Frame> frames,String file,Map<AtlasData.Anchor,Integer> owners){
        if(panels.isEmpty()||owners.isEmpty())return;
        var atlas=panels.getFirst().workbench.atlas;
        if(!atlas.ready)return;
        var byLine=new HashMap<Integer,ProjectNotes.Frame>();
        for(var frame:frames)byLine.put(frame.source.first(),frame);
        var seenLinks=new HashSet<String>();
        for(var n:atlas.data.nodes){
            if(n.note)continue;
            var lines=new LinkedHashSet<Integer>();
            for(var a:n.anchors)if(owners.containsKey(a))lines.add(owners.get(a));
            if(lines.isEmpty())continue;
            // 只跟随有真实定位的同一功能，或地图中确认过的出边。虚线不作为导航依据。
            var targets=new LinkedHashSet<AtlasData.Node>();
            targets.add(n);
            for(var edge:atlas.data.edges)if(!edge.inferred()&&edge.from().equals(n.id))
                for(var other:atlas.data.nodes)if(!other.note&&other.id.equals(edge.to()))targets.add(other);
            for(int line:lines)for(var other:targets)for(var a:other.anchors){
                if(a.path().equals(file)||a.digest().isBlank()||!ProjectFiles.accepted(a.path()))continue;
                if(!seenLinks.add(line+"#"+a.path()+"#"+a.digest()))continue;
                String title=a.label().isBlank()?other.title:a.label();
                if(title.equals(a.path())||title.equals(a.path().substring(a.path().lastIndexOf('/')+1)))continue;
                byLine.get(line).steps.add(new ProjectNotes.Jump(title+" · "+a.path(),"link",a,-1));
                if(seenLinks.size()>=48)return;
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
    void clear(){
        hovered=null;
        token++;
        for(var i:marks)if(i.isValid()&&!i.getEditor().isDisposed())i.dispose();
        for(var i:discussions)if(i.isValid()&&!i.getEditor().isDisposed())i.dispose();
        discussions.clear();
        frames=List.of();
        marks.clear();seen=null;
        callSites=List.of();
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
        long generation=token,version=stamp;
        var snapshot=d.getImmutableCharSequence();
        var topics=new LinkedHashMap<String,Conversations.Turn>();
        if(!panels.isEmpty())for(var t:panels.getFirst().workbench.chats.log.turns.reversed())
            if(t.at()!=null&&file.equals(t.at().path()))topics.putIfAbsent(t.at().digest(),t);
        var localAnchors=new LinkedHashSet<AtlasData.Anchor>();
        if(!panels.isEmpty()){
            var atlas=panels.getFirst().workbench.atlas;
            if(atlas.ready)for(var node:atlas.data.nodes){
                if(node.note)continue;
                for(var a:node.anchors)if(file.equals(a.path()))localAnchors.add(a);
            }
        }
        io.execute(()->{
            if(generation!=token||dead)return;
            String text=snapshot.toString();
            var notes=book.all();
            var list=ProjectNotes.locate(notes,file,text);
            var links=new ArrayList<ThreadLink>();
            if(!topics.isEmpty()){
                var index=new SourceIndex(text);
                for(var t:topics.values()){
                    var a=index.resolve(t.at(),true).link();
                    if(a!=null)links.add(new ThreadLink(a,"讨论   "+Conversations.Log.clip(t.question().replaceAll("\s+"," "),16)));
                }
            }
            var shared=ProjectNotes.sharedPlans(notes);
            var sections=new ArrayList<ProjectNotes.Section>();
            sections(vf,text,generation,sections);
            var frames=ProjectNotes.readingOutline(file,1+(int)text.chars().filter(c->c=='\n').count(),sections,list);
            Map<AtlasData.Anchor,Integer> owners=localAnchors.isEmpty()?Map.of():
                    new SourceIndex(text).owners(file,List.copyOf(localAnchors),frames);
            var preview=list.isEmpty()?ProjectNotes.intro(file,text):null;
            SwingUtilities.invokeLater(()->{
                if(generation!=token||dead||project.isDisposed())return;
                if(ed.isDisposed()||d.getModificationStamp()!=version||
                        ed!=FileEditorManager.getInstance(project).getSelectedTextEditor()){
                    clear();timer.restart();return;
                }
                callSites=sections.stream().filter(section->section.role().equals("link")).toList();
                addLinks(frames,file,owners);
                this.frames=frames;
                this.shared=shared;
                for(var link:links){
                    var mark=ed.getInlayModel().addBlockElement(d.getLineStartOffset(link.at().first()-1),false,true,1,link);
                    if(mark!=null)discussions.add(mark);
                }
                for(var frame:frames){
                    // 每一条说明都来自工程或作者，语法结构只用于导航。
                    if(frame.notes.isEmpty()&&(frame.parent!=null||experience==Experience.PRO))continue;
                    if(panels.stream().anyMatch(p->p.presence!=null&&p.presence.covers(ed,frame.source.first(),frame.notes.isEmpty())))continue;
                    // 短文件里整条规则已经在眼前，不在上面原样重复一次。
                    if(frame.parent==null&&frame.notes.isEmpty()&&frame.children.size()==1&&d.getLineCount()<=8&&
                            frame.steps.size()==1&&!ed.getFoldingModel().isOffsetCollapsed(
                                    d.getLineStartOffset(frame.children.getFirst().source.first()-1)))continue;
                    display(frame,frame.parent==null?preview:null);
                }
                if(arrival!=null&&arrival.editor()==ed)finishArrival();
            });
        });
    }
    private void display(ProjectNotes.Frame frame,ProjectNotes.Note hint){
        int line=frame.source.first();
        var note=frame.notes.isEmpty()?hint:frame.notes.getFirst();
        if(note==null)note=new ProjectNotes.Note(new AtlasData.Anchor(path,line,line,""),"实现概览",List.of());
        var shown=note.view(literal);
        boolean hide=shared.contains(shown.logic())&&note.anchor().label().isBlank()&&shown.comment()==null;
        var steps=frame.reading(shown,hide);
        if(frame.notes.isEmpty()&&hint==null&&steps.isEmpty())return;
        var label=new Label(note,!steps.isEmpty(),false);
        label.frame=frame;label.shown=shown;
        label.preview=frame.notes.isEmpty();
        label.empty=seen.getDocument().getTextLength()==0;
        label.flow=steps;
        label.expanded=label.outline&&(label.preview&&experience==Experience.LEARN||
            Boolean.TRUE.equals(choices.get(AtlasData.digest(label.key(path)))));
        add(seen,seen.getDocument().getLineStartOffset(line-1),30,label);
        // 本行若有多条历史批注，仍可单独编辑和嵌入，不再绘制第二个框架。
        for(int n=1;n<frame.notes.size();n++){
            var other=new Label(frame.notes.get(n),false,false);
            other.frame=frame;other.shown=other.note.view(literal);
            add(seen,seen.getDocument().getLineStartOffset(line-1),20,other);
        }
    }
    private void reveal(int line){
        for(var mark:marks){
            if(!mark.isValid()||!(mark.getRenderer() instanceof Label l)||l.frame==null||l.frame.source.first()!=line)continue;
            if(experience==Experience.LEARN&&l.outline&&!l.expanded&&!folded(l))l.expanded=true;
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
        var mark=ed.getInlayModel().addBlockElement(start,false,true,priority,label);
        if(mark!=null)marks.add(mark);
    }
    void save(AtlasData.Anchor a,String text,List<String> steps){store(a,text,steps,null,false);}
    String generated(AtlasData.Anchor a,String text,List<String> steps,String previous){
        String issue=GuidePolicy.issue(text,steps);
        if(issue!=null)return issue;
        if(dead||root==null||!loaded||!TrustedProjects.isProjectTrusted(project))return "工程说明尚未就绪";
        if(book.protectedAt(a,previous))return "保留已有人工说明";
        store(a,text.strip(),steps,previous,true);return null;
    }
    private void store(AtlasData.Anchor a,String text,List<String> steps,String replacedDigest,boolean generated){
        if(dead||root==null||!TrustedProjects.isProjectTrusted(project))return;
        var note=new ProjectNotes.Note(a,text,List.copyOf(steps));
        io.execute(()->{
            if(!loaded){error("说明未加载，已保留原 project.hab");return;}
            try{
                if(generated)book.generated(note,replacedDigest);else book.put(note,replacedDigest);
                SwingUtilities.invokeLater(()->{if(!dead){refreshLinks();clear();update();}});
            }catch(Exception e){error("说明未保存 · "+e.getMessage());}
        });
    }
    void pin(Editor ed,MapWindow.Panel ui){pin(ed,ui,null);}
    private void pin(Editor ed,MapWindow.Panel ui,ProjectNotes.Note exact){
        edit(ed,ui,exact,null,null);
    }
    void reply(MapWindow.Selection selection,MapWindow.Panel ui,String response){
        if(selection.valid())edit(selection.editor(),ui,null,selection,response);
    }
    private void edit(Editor ed,MapWindow.Panel ui,ProjectNotes.Note exact,MapWindow.Selection reply,String response){
        if(ed==null||ed.isDisposed()||!TrustedProjects.isProjectTrusted(ui.project)){error("请在可信工程的源码中添加说明");return;}
        var d=ed.getDocument();var sel=ed.getSelectionModel();
        String f=ui.workbench.atlas.relativePath(FileDocumentManager.getInstance().getFile(d));
        int from=sel.hasSelection()?sel.getSelectionStart():ed.getCaretModel().getOffset();
        int end=sel.hasSelection()?Math.max(from,sel.getSelectionEnd()-1):from;
        int a=d.getLineNumber(from),b=d.getLineNumber(end);
        if(reply!=null){a=d.getLineNumber(reply.start());b=d.getLineNumber(Math.max(reply.start(),reply.end()-1));}
        if(exact!=null){a=exact.anchor().first()-1;b=exact.anchor().last()-1;}
        int lo=d.getLineStartOffset(a),hi=d.getLineEndOffset(b);
        if(!ProjectFiles.accepted(f)||d.getTextLength()>ProjectFiles.MAX_CHARS||hi-lo>100000){error("请缩小选区并确认源码位于当前工程");return;}
        String source=d.getImmutableCharSequence().subSequence(lo,hi).toString();
        if(source.isBlank()){error("请选择非空的代码行");return;}
        long version=d.getModificationStamp();
        var anchor=new AtlasData.Anchor(f,a+1,b+1,AtlasData.digest(source));
        ProjectNotes.Note old=null;
        for(var i:marks)if(ed==seen&&i.isValid()&&i.getRenderer() instanceof Label l&&
                !l.preview&&!l.note.anchor().digest().isEmpty()&&l.note.anchor().first()==a+1)old=l.note;
        var prior=exact==null?old:exact;
        boolean code=literal&&prior!=null&&prior.translation()!=null;
        var displayed=prior==null?null:prior.view(code);
        var entry=new Ink.Entry("输入代码说明…");
        if(reply!=null){
            entry.setText(response.strip().replaceAll("\\s+"," "));
            entry.setCaretPosition(0);
        }else if(prior!=null)entry.setText(displayed.text());
        var ok=new Ink.Key(reply!=null&&prior!=null?"替换原说明":"保存到浮现层","book","保存到 .habitat/project.hab",31,()->{
            if(ed.isDisposed()||d.getModificationStamp()!=version){error("源码已变化，请重新定位");ui.closePopup();return;}
            String s=entry.getText().strip();
            try{ProjectNotes.body(s);}catch(IllegalArgumentException e){error(e.getMessage());return;}
            boolean keep=prior!=null&&(reply!=null||exact!=null||!sel.hasSelection()||prior.anchor().digest().equals(anchor.digest()));
            if(keep&&prior.translation()!=null&&!displayed.text().equals(s)){
                var at=prior.anchor();
                var file=FileDocumentManager.getInstance().getFile(d);
                var original=book.all().stream().filter(n->n.at(at).equals(prior)&&
                        n.anchor().path().equals(at.path())&&n.anchor().digest().equals(at.digest())).findFirst().orElse(null);
                if(original==null){error("说明已变化，请重新选择");return;}
                int left=d.getLineStartOffset(at.first()-1),right=d.getLineEndOffset(at.last()-1);
                var selection=new MapWindow.Selection(ed,file,d.getImmutableCharSequence().subSequence(left,right).toString(),left,right,version);
                var next=new ProjectNotes.Note(at,s,displayed.logic()).withTranslation(displayed.translation()).view(code);
                NoteConversion.keep(this,selection,at,next,original);
            }else if(!keep||!displayed.text().equals(s))save(keep?prior.anchor():anchor,s,keep?prior.logic():List.of());
            if(reply!=null)ui.presence.forget();
            if(!ui.readMode.isSelected())ui.readMode.doClick(0);
            ui.closePopup();
        });
        ok.primary=true;entry.shortcuts(()->ok.doClick(0));
        ui.closePopup();
        var secondary=prior!=null?new Ink.Key("取消",null,"取消",30,ui::closePopup):
                new Ink.Key("嵌入源码",null,"作为注释写入当前文件",30,()->{
                    if(ed.isDisposed()||d.getModificationStamp()!=version){error("源码已变化，请重新选择");ui.closePopup();return;}
                    try{
                        var note=new ProjectNotes.Note(anchor,ProjectNotes.body(entry.getText()),List.of());
                        ui.closePopup();
                        NoteConversion.run(this,ed,NoteConversion.Op.DRAFT,note);
                    }catch(IllegalArgumentException ex){error(ex.getMessage());}
                });
        ui.pausePopup=ui.popup(ed,lo,code?"代码翻译":"说明",prior!=null?prior.anchor().range():anchor.range(),entry,secondary,ok);
    }
    @Override public void dispose(){dead=true;lens.close();timer.stop();clear();panels.clear();io.shutdown();}

    static final class Label implements EditorCustomElementRenderer{
        final ProjectNotes.Note note;
        ProjectNotes.Note shown;
        final boolean outline;
        ProjectNotes.Frame frame;
        boolean stored(){return !preview&&!note.anchor().digest().isBlank();}
        List<ProjectNotes.Jump> flow;
        private record Line(int top,int height,int indent,List<String> rows,String link){}
        private final List<Line> lines=new ArrayList<>();
        String key(String file){return stored()?file+"#guide#"+note.anchor().digest():frame.key(file);}
        int page;
        int size(){return flow!=null?flow.size():frame==null?note.logic().size():frame.steps.size();}
        ProjectNotes.Jump step(int index){return (flow==null?frame.steps:flow).get(index);}
        int pages(){return Math.max(1,(size()+7)/8);}
        boolean hasPath(){return (expanded||preview||arrived)&&frame!=null&&frame.parent!=null;}
        boolean arrived;
        List<ProjectNotes.Frame> pathItems(int width){
            return frame.ancestors(Math.max(1,Math.min(4,(width-Ink.s(12))/Ink.s(132))));
        }
        int slot(int width,int count){return Math.max(1,(width-Ink.s(12))/count);}
        static int pageDirection(int x,int leftEnd,int rightStart){
            return x<0?0:x<leftEnd?-1:x>=rightStart?1:0;
        }
        int detailStart(int width){return width-Ink.s(stored()?73:0);}
        int pagerStart(int width){return detailStart(width)-Ink.s(90);}
        boolean expanded,preview,empty,hover;
        Label(ProjectNotes.Note note,boolean outline,boolean expanded){
            this.note=note;this.shown=note;this.outline=outline;this.expanded=expanded;
        }
        private Ink.Explanation explanation;
        int row(Inlay i){return Math.max(i.getEditor().getLineHeight()+Ink.s(3),Ink.s(22));}
        int hit(Inlay i,int y){
            if(hasPath()&&y<row(i))return -2;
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
        boolean compact(){return stored()&&!expanded;}
        private int measureFlow(Inlay i){
            if(compact()){
                lines.clear();explanation=null;
                return row(i)+(hasPath()?row(i):0);
            }
            var view=i.getEditor().getContentComponent();
            int width=calcWidthInPixels(i);
            int right=Ink.s((stored()?73:0)+(expanded&&pages()>1?90:0));
            int left=outline?Ink.s(18):0;
            explanation=new Ink.Explanation(view,Math.max(Ink.s(36),width-left-right),i.getEditor().getLineHeight(),
                    preview&&empty?"新文件":"",new String[]{shown.text()},Integer.MAX_VALUE);
            int top=explanation.height()+(hasPath()?row(i):0);
            lines.clear();
            if(expanded)for(int k=8*page;k<Math.min(8*page+8,size());k++){
                var jump=step(k);
                String text=jump.title();
                int indent=Ink.s(27)+(text.matches("^[├└│↳].*")?Ink.s(18):0)
                        +(text.startsWith("│")?Ink.s(18):0);
                String link=jump.target()==null?"":jump.target().path().equals(note.anchor().path())?"L"+jump.target().first()+" ↗":"跨文件 ↗";
                int reserve=link.isEmpty()?0:view.getFontMetrics(Ink.font(11,false)).stringWidth(link)+Ink.s(10);
                var rows=new ArrayList<String>();
                Ink.Explanation.wrap(view.getFontMetrics(explanation.body),Math.max(Ink.s(20),width-indent-reserve-Ink.s(10)),
                        new String[]{prose(text)},Integer.MAX_VALUE,rows);
                int height=row(i)*Math.max(1,rows.size());
                lines.add(new Line(top,height,indent,rows,link));
                top+=height;
            }
            return top+Ink.s(3);
        }
        public void paint(Inlay i,Graphics g,Rectangle b,TextAttributes attrs){
            if(explanation==null)measureFlow(i);
            b=Ink.guideBounds(i,b);
            var p=Ink.pen(g);
            try{
                int width=Math.min(b.width,i.getWidthInPixels());
                int y0=b.y;
                if(hasPath()){
                    var path=pathItems(width);
                    int slot=slot(width,path.size());
                    p.setFont(Ink.font(11,false));
                    int y=y0+(row(i)+p.getFontMetrics().getAscent()-p.getFontMetrics().getDescent())/2;
                    for(int k=0;k<path.size();k++){
                        int x=b.x+Ink.s(6)+slot*k;
                        p.setColor(Ink.semantic("","link"));
                        draw(p,path.get(k).caption(),x,y,slot-Ink.s(18));
                        p.setColor(Ink.muted);p.drawString("›",x+slot-Ink.s(14),y);
                    }
                    y0+=row(i);
                }
                int left=outline?Ink.s(18):0;
                Color accent=Ink.semantic(note.text(),preview?"detail":"logic");
                int cx=b.x+Ink.s(10),cy=y0+(compact()?row(i)/2:Ink.s(5)+explanation.step/2),w=Ink.s(4);
                if(compact()){
                    p.setFont(Ink.font(12,false));p.setColor(Ink.sub);
                    if(!outline){p.setColor(accent);p.fillOval(cx-Ink.s(2),cy-Ink.s(2),Ink.s(4),Ink.s(4));p.setColor(Ink.sub);}
                    int y=cy+(p.getFontMetrics().getAscent()-p.getFontMetrics().getDescent())/2;
                    draw(p,shown.text(),b.x+Ink.s(22),y,Math.max(0,detailStart(width)-Ink.s(27)));
                }else explanation.paint(g,new Rectangle(b.x+left,y0,explanation.width,explanation.height()),accent);
                p.setFont(Ink.font(12,false));
                p.setColor(Ink.sub);
                int baseline=cy+(p.getFontMetrics().getAscent()-p.getFontMetrics().getDescent())/2;
                if(stored()&&(expanded||hover)){
                    p.drawString("···",b.x+width-Ink.s(21),baseline);
                    p.setFont(Ink.font(11,false));p.setColor(Ink.tint);
                    p.drawString("详情",b.x+detailStart(width)+Ink.s(10),baseline);
                    p.setFont(Ink.font(12,false));p.setColor(Ink.sub);
                }
                if(!outline)return;
                if(expanded&&pages()>1){
                    int start=b.x+pagerStart(width);
                    p.drawString("‹",start+Ink.s(7),baseline);
                    draw(p,(page+1)+"/"+pages(),start+Ink.s(23),baseline,Ink.s(43));
                    p.drawString("›",start+Ink.s(73),baseline);
                }
                p.setColor(accent);
                p.setStroke(new BasicStroke(Ink.s(1)));
                if(expanded)p.drawPolyline(new int[]{cx-w,cx,cx+w},new int[]{cy-w/2,cy+w/2,cy-w/2},3);
                else p.drawPolyline(new int[]{cx-w/2,cx+w/2,cx-w/2},new int[]{cy-w,cy,cy+w},3);
                int prev=cy+w*2;
                for(int n=0;n<lines.size();n++){
                    var line=lines.get(n);
                    int x=b.x+line.indent(),node=cx+line.indent()-Ink.s(27);
                    cy=b.y+line.top()+row(i)/2;
                    p.setColor(Ink.muted);
                    int stem=Math.max(cx,node-Ink.s(18));
                    if(n>0&&stem>cx&&lines.get(n-1).indent()==line.indent()-Ink.s(18))prev+=w;
                    p.drawLine(stem,prev,stem,cy-(node==stem?w:0));
                    if(node!=stem)p.drawLine(stem,cy,node-w,cy);
                    prev=cy+(node==stem?w:0);
                    var jump=step(8*page+n);
                    p.setColor(Ink.semantic(jump.title(),jump.role()));
                    p.drawOval(node-w,cy-w,w*2,w*2);
                    p.setFont(explanation.body);
                    var fm=p.getFontMetrics();
                    int y=cy+(fm.getAscent()-fm.getDescent())/2;
                    p.setColor(line.link().isEmpty()?i.getEditor().getColorsScheme().getDefaultForeground():
                            Ink.semantic(jump.title(),jump.role()));
                    for(String text:line.rows()){
                        p.drawString(text,x,y);
                        y+=row(i);
                    }
                    if(!line.link().isEmpty()){
                        p.setFont(Ink.font(11,false));
                        fm=p.getFontMetrics();
                        p.drawString(line.link(),b.x+Math.min(b.width,i.getWidthInPixels())-fm.stringWidth(line.link())-Ink.s(6),
                                cy+(fm.getAscent()-fm.getDescent())/2);
                    }
                }
            }finally{p.dispose();}
        }
        void draw(Graphics g,String text,int x,int y,int width){
            var fm=g.getFontMetrics();
            if(fm.stringWidth(text)>width){
                int n=0;
                while(n<text.length()){
                    int next=text.offsetByCodePoints(n,1);
                    if(fm.stringWidth(text.substring(0,next)+"…")>width)break;
                    n=next;
                }
                text=text.substring(0,n)+"…";
            }
            g.drawString(text,x,y);
        }
    }
}
