package habitat;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.*;
import com.intellij.openapi.fileEditor.*;
import com.intellij.openapi.project.*;
import com.intellij.openapi.startup.ProjectActivity;
import com.intellij.openapi.vfs.*;
import com.intellij.openapi.wm.*;
import com.intellij.ui.content.ContentFactory;
import kotlin.Unit;
import kotlin.coroutines.Continuation;
import java.nio.file.*;
import java.util.function.BooleanSupplier;
import static habitat.AtlasData.*;

/** Installed in the disposable test plugin only. Never starts a process or communicates with Codex. */
public final class OfflineProject implements ProjectActivity,ToolWindowFactory,DumbAware {
    static OfflineChannel script;
    Project project;Path root;MapWindow.Panel ui;FeatureFlow flow;Node node;
    boolean javaCase;Editor a,b;String aPath,bPath,origA,origB;
    int line;long start;
    static boolean allowed(Project p){
        String base=System.getProperty("habitat.offlineFixture");
        return base!=null&&Boolean.getBoolean("habitatOffline")&&!Boolean.getBoolean("habitatLiveCodex")&&
            (base+"/sample").equals(p.getBasePath())&&System.getProperty("idea.config.path","").equals(base+"/config");
    }
    public void createToolWindowContent(Project p,ToolWindow w){
        if(!allowed(p))throw new IllegalStateException("isolated tests only");
        script=new OfflineChannel("java".equals(System.getProperty("habitat.sample")));
        var owner=new MapWindow.Panel(p,()->script);
        var c=ContentFactory.getInstance().createContent(owner,"",false);
        c.setDisposer(owner::dispose);w.getContentManager().addContent(c);
    }
    public Object execute(Project p,Continuation<? super Unit> c){
        if(!allowed(p))return Unit.INSTANCE;
        project=p;root=Path.of(System.getProperty("habitat.offlineFixture"));start=System.nanoTime();
        boolean reading="reading".equals(System.getProperty("habitat.sample"));
        javaCase=reading||"java".equals(System.getProperty("habitat.sample"));
        line=javaCase?3:2;aPath=javaCase?"Main.java":"main.py";bPath=javaCase?"Price.java":"price.py";
        log("Isolated test project opened. In-memory transport only.");
        later(2200,()->{
            Capture.theme(javaCase);var win=ToolWindowManager.getInstance(p).getToolWindow("Habitat");
            Runnable show=()->win.show(()->later(450,()->{
                ui=(MapWindow.Panel)win.getContentManager().getContent(0).getComponent();
                flow=ui.workbench.flow;
                log("Tool window mounted");
                until(()->{
                    check(!ui.workbench.atlas.message.contains("无法载入"),"invalid fixture map");
                    return ui.workbench.atlas.ready;
                },reading?this::reading:"luma".equals(System.getProperty("habitat.sample"))?this::luma:this::blank);
            }));
            if(!reading){show.run();return;}
            a=open("src/Workbench.java");
            until(()->{
                var layer=project.getServiceIfCreated(NoteLayer.class);
                return layer!=null&&layer.seen==a&&!layer.marks.isEmpty();
            },()->{
                check(script==null,"tool window opened by reading");
                log("Workbench source explained before the tool window opened.");
                a.getScrollingModel().scrollVertically(0);
                later(450,()->{
                    Capture.paint(a.getComponent(),root.resolve("reading-editor.png"));
                    var editor=open("src/ProjectNotes.java");
                    var layer=project.getService(NoteLayer.class);
                    until(()->layer.seen==editor&&!layer.marks.isEmpty(),()->{
                        editor.getScrollingModel().scrollVertically(0);
                        later(450,()->{
                            Capture.paint(editor.getComponent(),root.resolve("notes-editor.png"));
                            var top=layer.marks.stream().filter(m->m.getRenderer() instanceof NoteLayer.Label l&&
                                    l.outline&&l.frame.parent==null).findFirst().orElseThrow();
                            var rootLabel=(NoteLayer.Label)top.getRenderer();
                            check(rootLabel.note.logic().size()==3&&rootLabel.size()==3,"only authored behavior on the module");
                            check(rootLabel.flow.stream().map(ProjectNotes.Jump::title).toList().equals(rootLabel.note.logic()),
                                    "overview became a list of symbols");
                            var target=rootLabel.flow.stream().filter(j->j.target()!=null&&j.target().path().equals("src/ProjectNotes.java"))
                                    .findFirst().orElseThrow();
                            check(target.title().contains("只找到一处"),"unrelated child in the reading path");
                            clickStep(top,target);
                            until(()->editor.getCaretModel().getLogicalPosition().line==target.target().first()-1&&
                                    layer.marks.stream().anyMatch(m->m.getRenderer() instanceof NoteLayer.Label l&&
                                        l.frame.source.first()==target.target().first()&&l.hasPath()),()->{
                                log("Opened one child directly from the module before opening Habitat.");
                                show.run();
                            });
                        });
                    });
                });
            });
        });return Unit.INSTANCE;
    }
    void reading(){
        check(ui.workbench.tour.isVisible()&&ui.workbench.tour.getComponentCount()==5,"missing reading links");
        Capture.take(ui,root,"reading");
        jump(1,"src/Workbench.java","void send()",()->jump(2,"src/ProjectBridge.java","private String begin(",
            ()->jump(3,"src/NoteLayer.java","void update()",()->{
                check(ui.question.getText().isBlank()&&script.starts.get()==0&&script.prompts.isEmpty(),"automatic sharing");
                log("Three reading links reached matching source and inlays. No selection, thread or turn.");
                log("PASS");exit();
            })));
    }
    void jump(int index,String file,String line,Runnable next){
        ((Ink.Key)ui.workbench.tour.getComponent(index)).doClick(0);
        until(()->{
            var e=ui.notes.seen;
            if(e==null||!file.equals(ui.notes.path)||e.isDisposed())return false;
            int offset=e.getCaretModel().getOffset();
            if(!e.getDocument().getText().substring(offset).stripLeading().startsWith(line))return false;
            check(!e.getSelectionModel().hasSelection(),"reading selected code");
            return ui.notes.marks.stream().anyMatch(m->m.getRenderer() instanceof NoteLayer.Label l&&
                l.outline&&!l.note.anchor().label().isBlank());
        },next);
    }
    void blank(){
        String path=javaCase?"Blank.java":"blank.py";
        var editor=open(path);
        var document=editor.getDocument();
        until(()->ui.notes.seen==editor&&!ui.notes.marks.isEmpty(),()->{
            check(ui.notes.book.all().isEmpty()&&ui.notes.marks.getFirst().getRenderer() instanceof NoteLayer.Label l&&l.empty,"empty file hint");
            String local=javaCase?"class Album {}":"def album():\n    pass";
            WriteCommandAction.runWriteCommandAction(project,()->document.insertString(0,local));
            until(()->ui.notes.marks.stream().anyMatch(m->m.getRenderer() instanceof NoteLayer.Label l&&l.preview&&
                !l.empty&&l.note.text().contains("影响")&&l.size()==0&&!l.note.text().contains("album")),()->{
                check(document.getText().equals(local)&&!Files.exists(root.resolve("sample/.habitat/project.hab")),"preview changed files");
                ui.readMode.doClick(0);check(ui.notes.marks.isEmpty(),"preview visibility");ui.readMode.doClick(0);
                WriteCommandAction.runWriteCommandAction(project,()->document.setText(""));
                until(()->ui.notes.marks.stream().anyMatch(m->m.getRenderer() instanceof NoteLayer.Label l&&l.empty),()->{
                    check(script.starts.get()==0&&script.prompts.isEmpty(),"preview sent a request");
                    log("Empty and unsaved source hints updated without sidecar writes or thread creation.");
                    conversion(editor);
                });
            });
        });
    }
    void conversion(Editor ed){
        var actions=com.intellij.openapi.actionSystem.ActionManager.getInstance();
        for(String action:java.util.List.of("ImportNote","ExportNote","ExtendNote"))
            check(actions.getAction("Habitat."+action)!=null,"missing action "+action);
        String code=javaCase?"class Album {\n    int count = 3;\n}\n":"def album():\n    return 3\n";
        String original=(javaCase?"/* 相册只保存原图。\n * 缩略图需要时再生成。 */\n":"# 相册只保存原图。\n# 缩略图需要时再生成。\n")+code;
        var d=ed.getDocument();
        WriteCommandAction.runWriteCommandAction(project,()->d.setText(original));
        ed.getSelectionModel().removeSelection();ed.getCaretModel().moveToOffset(0);
        var manager=com.intellij.openapi.command.undo.UndoManager.getInstance(project);
        var file=FileEditorManager.getInstance(project).getSelectedEditor();
        check(file instanceof TextEditor t&&t.getEditor()==ed,"conversion editor");
        log("Beginning source comment conversion.");
        check(NoteConversion.offered(ui.notes,ed,NoteConversion.Op.IMPORT),"missing inline to layer command");
        NoteConversion.run(ui.notes,ed,NoteConversion.Op.IMPORT,null);
        until(()->!ui.notes.book.all().isEmpty()&&ui.notes.marks.stream().anyMatch(m->
                m.getRenderer() instanceof NoteLayer.Label l&&l.note.comment()!=null),()->{
            check(d.getText().equals(code)&&ui.notes.book.all().size()==1,"moved comment");
            var pinned=ui.notes.book.all().getFirst();
            check(NoteConversion.offered(ui.notes,ed,NoteConversion.Op.EXPORT),"missing embed command");
            Capture.paint(ed.getComponent(),root.resolve("floating.png"));
            check(pinned.text().contains("缩略图")&&pinned.anchor().last()==1,"body and range");
            check(manager.isUndoAvailable(file),"no undo");
            manager.undo(file);
            check(d.getText().equals(original)&&ui.notes.book.all().isEmpty(),"single undo must restore both");
            manager.redo(file);
            check(d.getText().equals(code)&&ui.notes.book.all().getFirst().equals(pinned),"redo must restore both");
            log("Comment moved. Native undo and redo restored both source and notes.");
            ed.getSelectionModel().setSelection(0,d.getLineEndOffset(1));
            NoteConversion.run(ui.notes,ed,NoteConversion.Op.EXTEND,pinned);
            until(()->ui.notes.book.all().getFirst().anchor().last()==2,()->{
                check(d.getText().equals(code),"extending range edited source");
                ed.getSelectionModel().removeSelection();
                var disk=new ProjectNotes(root.resolve("sample"));
                try{disk.load();}catch(Exception ex){throw new RuntimeException(ex);}
                var note=disk.all().getFirst();
                check(note.comment()!=null&&note.anchor().last()==2,"missing conversion after reload");
                NoteConversion.run(ui.notes,ed,NoteConversion.Op.EXPORT,note);
                until(()->ui.notes.book.all().isEmpty(),()->{
                    check(d.getText().equals(original),"comment format did not round trip");
                    check(script.starts.get()==0&&script.prompts.isEmpty(),"conversion started a thread");
                    log("Selected range extended without touching code. Original comment restored exactly after reload.");
                    var saved=new ProjectNotes(root.resolve("sample"));
                    try{saved.load();}catch(Exception ex){throw new RuntimeException(ex);}
                    check(saved.all().isEmpty()&&saved.embedded().size()==1,"duplicate note on disk");
                    ed.getCaretModel().moveToOffset(0);
                    ed.getSelectionModel().removeSelection();
                    NoteConversion.run(ui.notes,ed,NoteConversion.Op.IMPORT,null);
                    until(()->!ui.notes.book.all().isEmpty(),()->{
                        check(ui.notes.book.all().getFirst().anchor().last()==2&&ui.notes.book.embedded().isEmpty(),"range not restored");
                        manager.undo(file);
                        check(d.getText().equals(original)&&ui.notes.book.embedded().size()==1,"undo lost embedded source");
                        log("Reimported with no selection. Both lines recovered. Undo restored the embedded comment.");
                        draftNote(ed,code);
                    });
                });
            });
        });
    }
    static Ink.Key action(java.awt.Container container,String name){
        for(var child:container.getComponents()){
            if(child instanceof Ink.Key key&&name.equals(key.getText()))return key;
            if(child instanceof java.awt.Container nested){
                var match=action(nested,name);if(match!=null)return match;
            }
        }
        return null;
    }
    void draftNote(Editor ed,String code){
        var d=ed.getDocument();
        WriteCommandAction.runWriteCommandAction(project,()->d.setText(code));
        ed.getCaretModel().moveToOffset(0);
        var f=FileDocumentManager.getInstance().getFile(d);
        until(()->ui.notes.seen==ed&&ui.notes.stamp==d.getModificationStamp()&&!ui.notes.marks.isEmpty(),()->{
            var selected=new MapWindow.Selection(ed,f,code,0,code.length(),d.getModificationStamp());
            ui.notes.reply(selected,ui,"缩略图可以随时重建。");
            later(350,()->{
                var button=action(ui.popupSurface,"嵌入源码");
                check(button!=null&&action(ui.popupSurface,"保存到浮现层")!=null,"missing destination in editor popup");
                Capture.paint(ui.popupSurface,root.resolve("destinations.png"));
                button.doClick(0);
                until(()->d.getText().startsWith((javaCase?"// ":"# ")+"缩略图可以随时重建。\n"),()->{
                    check(ui.notes.book.all().isEmpty()&&d.getText().endsWith(code),"reply copied twice");
                    log("Edited a local reply and embedded it directly from the same popup. No session.");
                    WriteCommandAction.runWriteCommandAction(project,()->d.setText(""));
                    until(()->ui.notes.marks.stream().anyMatch(m->m.getRenderer() instanceof NoteLayer.Label l&&l.empty),this::scope);
                });
            });
        });
    }
    void log(String msg){
        try{Files.writeString(root.resolve("result.txt"),msg+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);}
        catch(Exception ex){throw new IllegalStateException(ex);}
    }
    void exit(){ApplicationManager.getApplication().invokeLater(()->ApplicationManager.getApplication().exit(true,true,false));}
    void check(boolean b,String msg){if(!b)throw new AssertionError(msg);}
    void later(int ms,Runnable command){
        var timer=new javax.swing.Timer(ms,e->ApplicationManager.getApplication().invokeLater(()->{
            try{
                if(System.nanoTime()-start>=210_000_000_000L){
                    var selected=FileEditorManager.getInstance(project).getSelectedTextEditor();
                    var file=selected==null?null:FileDocumentManager.getInstance().getFile(selected.getDocument());
                    log("Timeout. File "+(file==null?"none":file.getName())+
                            (ui==null?"":" / notes "+ui.notes.path+" / marks "+ui.notes.marks.size()+" / visible "+ui.notes.visible));
                    throw new AssertionError("fixture timeout");
                }
                command.run();
            }
            catch(Throwable ex){
                if(script!=null)log("Tool results "+script.responses);log("FAIL "+ex+(ui==null?"":" / "+ui.state.getText()+" / "+ui.busy+" / "+ui.failed));
                for(var item:ex.getStackTrace())if(item.getClassName().startsWith("habitat."))log(item.toString());
                exit();
            }
        }));timer.setRepeats(false);timer.start();
    }
    void until(BooleanSupplier condition,Runnable next){
        later(140,()->{if(condition.getAsBoolean())next.run();else until(condition,next);});
    }
    void clickMark(Inlay<?> mark,int y){clickAt(mark,12,y);}
    void clickStep(Inlay<?> mark,ProjectNotes.Jump jump){
        var label=(NoteLayer.Label)mark.getRenderer();
        int index=label.flow.indexOf(jump);
        check(index>=0,"missing step");
        if(index/8!=label.page){
            int header=(label.hasPath()?label.row(mark):0)+10;
            clickAt(mark,label.pagerStart(mark.getWidthInPixels())+Ink.s(74),header);
            check(index/8==label.page,"failed to reach page "+index);
        }
        for(int y=1;y<mark.getHeightInPixels();y++)if(label.hit(mark,y)==index%8){
            clickMark(mark,y+label.row(mark)/2);return;
        }
        throw new AssertionError("no visible step "+index);
    }
    void clickAt(Inlay<?> mark,int x,int y){
        var c=mark.getEditor().getContentComponent();
        var bounds=mark.getBounds();
        check(bounds!=null&&y>=0&&y<bounds.height,"inlay hit outside bounds");
        for(int id:new int[]{java.awt.event.MouseEvent.MOUSE_PRESSED,java.awt.event.MouseEvent.MOUSE_RELEASED})
            c.dispatchEvent(new java.awt.event.MouseEvent(c,id,System.currentTimeMillis(),0,
                    bounds.x+x,bounds.y+y,1,false,java.awt.event.MouseEvent.BUTTON1));
    }
    void checkFrames(String path,int count){
        var expected=ui.notes.book.all().stream().filter(n->n.anchor().path().equals(path)).toList();
        check(expected.size()==count,"stored notes "+path);
        var lines=new java.util.HashSet<Integer>();
        var visible=new java.util.HashSet<String>();
        boolean plan=false;
        for(var mark:ui.notes.marks){
            if(!(mark.getRenderer() instanceof NoteLayer.Label label))continue;
            check(mark.isValid(),"invalid inlay "+path);
            if(mark.getEditor().getScrollingModel().getVisibleArea().width>0){
                check(mark.getWidthInPixels()==Ink.explanationWidth(mark.getEditor()),"guide does not fit the editor");
            }
            if(label.outline){
                check(label.frame!=null&&lines.add(label.frame.source.first()),"duplicate outline "+path);
                check(label.flow!=null&&label.size()>=label.note.logic().size(),"lost authored steps");
                for(var step:label.flow)if(step.target()!=null&&step.target().path().equals(path))
                    check(label.frame.children.stream().anyMatch(c->c.source.first()==step.target().first()),"skipped a level");
                if(!label.note.logic().isEmpty()&&label.expanded)plan=true;
            }
            if(label.stored())visible.add(label.note.anchor().digest());
        }
        for(var n:expected)check(visible.contains(n.anchor().digest()),"missing note "+n.anchor().range());
        check(plan,"missing expanded plan "+path);
    }
    Editor open(String path){
        var f=LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root.resolve("sample").resolve(path));
        return ((TextEditor)FileEditorManager.getInstance(project).openFile(f,false)[0]).getEditor();
    }
    void luma(){
        check(ui.workbench.atlas.data.nodes.size()==4,"Luma map");
        b=open("storage.py");
        until(()->ui.notes.loaded&&ui.notes.seen==b&&!ui.notes.marks.isEmpty(),()->{
            check(ui.notes.book.all().size()==12,"Luma notes");
            checkFrames("storage.py",4);
            a=open("images/loader.py");
            until(()->ui.notes.seen==a&&!ui.notes.marks.isEmpty(),()->{
                checkFrames("images/loader.py",3);
                check(ui.notes.marks.stream().anyMatch(i->i.getRenderer() instanceof NoteLayer.Label label&&
                    label.outline&&label.expanded&&label.note.logic().size()==5&&label.size()>=7),"Luma flow");
                check(b.getDocument().getText().contains("DiskStore")&&!a.getDocument().getText().contains("副本"),"Luma source");
                a.getScrollingModel().scrollVertically(0);
                Capture.take(ui,root,"luma");
                int before=Ink.explanationWidth(a);
                var toolWindow=ToolWindowManager.getInstance(project).getToolWindow("Habitat");
                toolWindow.hide(()->until(()->Ink.explanationWidth(a)>before&&
                        ui.notes.marks.stream().anyMatch(m->m.getRenderer() instanceof NoteLayer.Label l&&
                                l.flow!=null&&l.note.logic().size()==5&&m.getWidthInPixels()==Ink.explanationWidth(a)),()->later(300,()->{
                    checkFrames("images/loader.py",3);
                    log("Editor widened from "+before+" to "+Ink.explanationWidth(a)+". All guide widths matched.");
                    Capture.paint(a.getComponent(),root.resolve("luma-editor.png"));
                    var module=atLine(1);
                    var origin=(NoteLayer.Label)module.getRenderer();
                    var fn=origin.flow.stream().filter(j->j.target()!=null&&j.target().first()==10).findFirst().orElseThrow();
                    a.getSelectionModel().setSelection(0,4);
                    clickStep(module,fn);
                    check(a.getCaretModel().getLogicalPosition().line==9,"module to function");
                    var diagram=atLine(10);
                    var label=(NoteLayer.Label)diagram.getRenderer();
                    check(label.size()==7&&label.step(0).target().first()==12&&label.step(2).target().first()==17,
                            "author's branches must lead to code without extra copies");
                    clickMark(diagram,label.row(diagram)+6);
                    check(!label.expanded,"fold with header");
                    clickMark(diagram,6);
                    check(label.expanded&&label.hasPath(),"unfold with breadcrumb");
                    var block=label.flow.stream().filter(j->j.target()!=null&&j.target().first()==12).findFirst().orElseThrow();
                    clickStep(diagram,block);
                    check(a.getCaretModel().getLogicalPosition().line==11,"function to code block");
                    var inner=atLine(12);
                    check(((NoteLayer.Label)inner.getRenderer()).hasPath(),"no branch breadcrumb");
                    check(ui.presence.goBack()&&a.getCaretModel().getLogicalPosition().line==9,"return to function");
                    check(ui.presence.goBack()&&a.getSelectionModel().getSelectionStart()==0&&
                            a.getSelectionModel().getSelectionEnd()==4,"restore selection");
                    log("Module to function to code block and two returns preserved the starting selection.");
                    // Give the editor a paint cycle after restoring the selection, then target the live inlay.
                    later(300,this::jumpToStore);
                })));
            });
        });
    }
    void jumpToStore(){
        var diagram=atLine(10);
        var label=(NoteLayer.Label)diagram.getRenderer();
        var link=label.flow.stream().filter(j->j.target()!=null&&j.target().path().equals("storage.py")).findFirst().orElseThrow();
        check(link.target().first()==5&&label.expanded,"wrong link or folded diagram");
        clickStep(diagram,link);
        until(()->"storage.py".equals(ui.notes.path)&&ui.notes.seen==FileEditorManager.getInstance(project).getSelectedTextEditor()
                &&!ui.notes.marks.isEmpty()&&ui.notes.seen.getCaretModel().getLogicalPosition().line==4,()->{
            log("Reached the cache rule in storage.py.");
            check(ui.presence.goBack(),"missing return across files");
            until(()->ui.notes.seen==a&&!ui.notes.marks.isEmpty(),this::discussBranch);
        });
    }
    Inlay<?> atLine(int first){
        return ui.notes.marks.stream().filter(m->((NoteLayer.Label)m.getRenderer()).frame.source.first()==first)
                .findFirst().orElseThrow();
    }
    void discussBranch(){
        log("Confirmed Graph edge opened storage.py at its verified class and returned to loader.py.");
        var diagram=atLine(10);
        var label=(NoteLayer.Label)diagram.getRenderer();
        clickStep(diagram,label.step(4));
        var chats=ui.workbench.chats;
        until(()->chats.popup!=null&&chats.popup.isVisible(),()->{
            String draft=chats.field.getText();
            check(ui.question.getText().isBlank(),"inline draft went to sidebar");
            Capture.paint(ui.popupSurface,root.resolve("luma-question.png"));
            chats.close();
            check(draft.contains("旧图还在")&&draft.contains("images/loader.py")&&!draft.contains("└"),"draft from branch");
            check(ui.session.id()==null&&script.prompts.isEmpty()&&script.starts.get()==0,"Luma session");
            log("Luma opened from disk. Native editor displayed both diagrams. Fold, unfold and discussion from branch verified. No thread or turn.");
            log("PASS");exit();
        });
    }
    void scope(){
        b=open(bPath);a=open(aPath);
        origA=a.getDocument().getText();origB=b.getDocument().getText();
        check(ui.session.id()==null&&script.prompts.isEmpty(),"unexpected session");
        node=ui.workbench.atlas.data.find("checkout");check(node!=null,"missing map");
        a.getSelectionModel().setSelection(0,a.getDocument().getLineEndOffset(0));
        ui.share.setSelected(true);
        flow.choose(node);check(flow.deck.checked.isEmpty(),"automatic sharing");
        flow.deck.checks.forEach(c->c.doClick(0));
        ui.question.setText("满五件整单减两元，在入口展示五件的结算金额。");
        ui.workbench.mode(true);Capture.take(ui,root,"scope");
        check(script.prompts.isEmpty(),"eager dispatch");
        ui.workbench.send.doClick(0);
        until(()->ui.busy&&ui.edit!=null&&ui.edit.updates()>0&&ui.anchor.editor()==a||!ui.busy&&!flow.scope.checking,this::pause);
    }
    void pause(){
        check(ui.busy,"never began");
        check(script.starts.get()==1&&script.prompts.size()==1,"request count");
        String p=script.prompts.getFirst();
        check(!p.contains("from price import")&&!p.contains("class Main")&&!p.contains("class Price")&&!p.contains("def total("),"oversharing");
        check(b.getDocument().getText().contains(script.price)&&!a.getDocument().getText().equals(origA),"not live");
        log("Only selected lines sent. One synthetic turn. First file complete, second document visibly partial.");
        Capture.take(ui,root,"writing-task");
        ui.pauseHere();
        check(a.getDocument().getText().equals(origA),"partial restoration failed");
        until(()->!ui.busy,this::resume);
    }
    void resume(){
        ui.closePopup();
        var interrupted=ui.task;
        check(interrupted.phase.equals("已叫停")&&interrupted.parts.get(1).phase.equals("待核验"),"pause status");
        var recovered=TaskMemory.restore(ui.memory.save()).last();
        check(recovered!=null&&recovered.parts.size()==2&&recovered.phase.equals("已叫停"),"reload");
        var reopened=new MapWindow.Panel(project,()->{throw new AssertionError("no startup IO");});
        try{
            check(reopened.session.id().equals(OfflineChannel.ID),"binding not restored");
            var task=reopened.memory.last();
            check(task.phase.equals("已叫停")&&task.parts.getFirst().phase.equals("已叫停")&&
                task.parts.getLast().phase.equals("待核验"),"stored phases");
            check(!reopened.busy&&!reopened.workbench.flow.active(),"automatic task restarted");
        }finally{reopened.dispose();}
        check(script.prompts.size()==1,"implicit resume");
        Capture.take(ui,root,"paused-task");
        flow.choose(node,interrupted);
        check(flow.deck.checked.size()==1&&flow.deck.checked.iterator().next().path().equals(aPath),"scope after pause");
        ui.question.setText("保留价格规则，只完成入口显示。");
        log("Explicit interruption restored only the unfinished block. Task restored from local metadata.");
        ui.workbench.send.doClick(0);
        until(()->!ui.busy&&!flow.scope.checking,this::rollback);
    }
    void rollback(){
        check(script.prompts.size()==2&&script.starts.get()==1&&script.resumes.get()==0,"thread identity");
        check(!script.prompts.getLast().contains(script.price),"already completed text leaked");
        check(a.getDocument().getText().contains(script.main)&&b.getDocument().getText().contains(script.price),"expected changes missing");
        try{
            Files.createDirectories(root.resolve("result"));
            Files.writeString(root.resolve("result").resolve(aPath),a.getDocument().getText());
            Files.writeString(root.resolve("result").resolve(bPath),b.getDocument().getText());
        }catch(Exception e){throw new IllegalStateException(e);}
        flow.undo();
        check(a.getDocument().getText().equals(origA)&&b.getDocument().getText().equals(origB),"rollback");
        log("Resumed remaining entry only. Both files complete. Reverse-order rollback restored both originals.");
        flow.choose(node);flow.deck.checks.getFirst().doClick(0);ui.workbench.mode(true);
        ui.question.setText("修改演示数量。");ui.workbench.send.doClick(0);
        until(()->ui.busy&&ui.edit!=null&&ui.edit.updates()>0||!ui.busy&&!flow.scope.checking,this::conflict);
    }
    void conflict(){
        check(ui.busy&&script.prompts.size()==3,"missing conflict case");
        int at=ui.edit.start()+3;
        WriteCommandAction.runWriteCommandAction(project,()->a.getDocument().insertString(at,"HUMAN"));
        script.delta(script.main.substring(10)+"<<<END>>><<<DONE>>>");script.end("completed");
        until(()->!ui.busy,()->{
            check(a.getDocument().getText().contains("HUMAN")&&ui.task.phase.equals("有冲突"),"manual edit lost");
            check(ui.answer.getText().contains(script.main),"candidate missing");
            Capture.take(ui,root,"conflict-task");
            check(script.prompts.size()==3&&script.starts.get()==1,"extra request");
            log("Overlapping edit retained; complete candidate available. No extra request.");
            int start=a.getDocument().getLineStartOffset(line-1),end=a.getDocument().getLineEndOffset(line-1);
            String human=a.getDocument().getText();
            a.getSelectionModel().setSelection(start,end);
            flow.resolveConflict();
            check(ui.adoptConflict.isEnabled(),"candidate unavailable");
            ui.adoptConflict.doClick(0);
            check(a.getDocument().getText().contains(script.main),"adoption");
            flow.undo();check(a.getDocument().getText().equals(human),"restore manual version");
            log("Explicit candidate adoption restored the manual version on rollback. Panel reopen retained task and did not invoke the transport.");
            pair();
        });
    }
    String extra,valid,invalid;
    void afterTools(Runnable next){
        int end=script.callId;
        until(()->!ui.busy||script.received>=end,()->{
            check(ui.busy,"tool transport stopped "+ui.answer.getText());
            log("Received through "+end+" / "+script.responses.getLast());
            next.run();
        });
    }
    void pair(){
        ui.closePopup();flow.hide();ui.share.setSelected(false);ui.follow.setSelected(true);
        extra=javaCase?"audit/Boundary.java":"audit/boundary.py";
        valid=javaCase?"class Boundary { static int five() { return 33; } }":"def five(): return 33";
        invalid=javaCase?"class Boundary { static int five( { return 33; } }":"def five(: return 33";
        WriteCommandAction.runWriteCommandAction(project,()->a.getDocument().setText(origA));
        a.getSelectionModel().removeSelection();b.getSelectionModel().removeSelection();
        check(origA.equals(a.getDocument().getText())&&origB.equals(b.getDocument().getText()),"unexpected fixture reset");
        String before=origB.lines().toList().get(line-1);
        try{
            ui.notes.book.generated(new ProjectNotes.Note(new Anchor(bPath,line,line,digest(before)),
                    "每件 7 元，买多少件都按原价结算。",java.util.List.of()),null);
        }catch(java.io.IOException e){throw new AssertionError(e);}
        // Commit the previous rollback before starting a separate scenario. Otherwise IDE
        // autosave can advance the receipt between scripted read and edit.
        FileDocumentManager.getInstance().saveDocument(a.getDocument());
        FileDocumentManager.getInstance().saveDocument(b.getDocument());
        ui.workbench.pair.doClick(0);
        ui.question.setText("满五件整单减两元，在入口显示五件的结算金额。");
        Capture.take(ui,root,"pair-start");ui.workbench.send.doClick(0);
        until(()->script.prompts.size()==4||!ui.busy,()->{
            check(ui.busy&&script.registered&&script.starts.get()==1,"start without selection");
            check(!script.prompts.getLast().contains("Snapshot")&&!script.prompts.getLast().contains("return count"),"snapshot leak");
            script.tool("map","",0,"",false);
            script.tool("files","",0,"",false);
            script.tool("search","",0,"total",false);
            script.tool("read",bPath,line,"",false);
            script.plan();
            script.tool("edit",bPath,line,script.price.substring(0,14),true);
            afterTools(this::partial);
        });
    }
    void partial(){
        check(script.responses.get(0).contains("整单优惠"),"map");
        check(script.responses.get(1).contains(aPath)&&script.responses.get(2).contains(bPath),"listing/search");
        check(script.responses.get(3).contains("return count"),"IDE read");
        check(ui.agent.current!=null&&ui.agent.current.updates()==1&&b.getDocument().getText().contains(script.price.substring(0,14)),"missing first tool fragment");
        check(ui.presence.pointer!=null&&ui.presence.pointer.isValid()&&
                ui.presence.pointer.getOffset()==ui.agent.current.offset(),"stream cursor offset");
        var attaching=(Inlay<?>)java.lang.reflect.Proxy.newProxyInstance(Inlay.class.getClassLoader(),
                new Class<?>[]{Inlay.class},(proxy,method,args)->{
                    if(method.getName().equals("getEditor"))return b;
                    throw new AssertionError("cursor measurement needs unattached "+method.getName());
                });
        var cursor=(EditorCustomElementRenderer)ui.presence.pointer.getRenderer();
        check(cursor.calcWidthInPixels(attaching)>0,"cursor width during attach");
        log("Cursor measurement requires no offset during attachment. Live position matches the partial edit.");
        String shown=ui.presence.currentExplanation();
        check(shown.contains("目标　满五件")&&shown.contains("原说明　每件 7 元")&&
              shown.contains("点此叫停")&&!shown.contains("次更新"),"missing behavior comparison "+shown);
        check(ui.agent.ledger.stream().noneMatch(s->s.startsWith("已写入")),"unfinished work marked complete");
        log("Compared the verified previous price rule and current goal during a partial write.");
        check(ui.presence.note!=null&&ui.presence.note.isValid()&&ui.presence.note.getBounds()!=null&&
                ui.presence.pointer.getBounds()!=null,"a collapsed region hid the current explanation or cursor");
        check(ui.notes.seen!=b||ui.notes.marks.stream().noneMatch(m->m.getRenderer() instanceof NoteLayer.Label label&&
                (label.preview||label.note.anchor().first()==line)),"old guide hides the live goal");
        log("Both the goal and the live cursor are visible, without a second copy of the previous note.");
        Capture.paint(b.getComponent(),root.resolve("in-progress.png"));
        Capture.take(ui,root,"pair-write");
        ui.follow.setSelected(false);
        a=open(aPath);
        until(()->FileEditorManager.getInstance(project).getSelectedTextEditor()==a,this::askWhileWriting);
    }
    void askWhileWriting(){
        a.getSelectionModel().removeSelection();
        a.getCaretModel().moveToOffset(a.getDocument().getLineStartOffset(line-1));
        var here=ui.workbench.chats;
        here.here(a,null,"这里调用的是同一个计价函数吗？");
        here.submit(here.field,here.location,ui.taskAnchor(here.location,false));
        until(()->!script.steering.isEmpty(),()->{
            check(script.steering.contains(aPath+" L"+line)&&script.prompts.size()==4&&!ui.cancelled,"steer location "+script.steering+" (cancelled="+ui.cancelled+")");
            here.close();
            script.tool("append",bPath,0,script.price.substring(14),false);
            script.tool("check",bPath,0,"",false);
            script.tool("read",bPath,line,"",false);
            script.tool("note",bPath,line,"[\"每件 7 元\",\"├─ 买 4 件，付 28 元\",\"└─ 买 5 件，减 2 元，付 33 元\"]",false);
            script.tool("read",aPath,line,"",false);
            script.tool("edit",aPath,line,script.main.substring(0,10),true);
            afterTools(this::pairStop);
        });
    }
    void pairStop(){
        check(script.responses.get(7).contains("语法问题 0"),"PSI valid");
        check(script.responses.get(9).contains("persistent block explanation"),"explicit note");
        check(ui.agent.ledger.stream().anyMatch(x->x.contains("满五件")&&x.contains("已写入")),"missing price change history");
        check(!ui.presence.currentExplanation().contains("满五件")&&ui.presence.currentExplanation().contains("实际结算"),
                "previous file's explanation leaked into the next edit");
        check(b.getDocument().getText().contains(script.price)&&ui.agent.current!=null,"append");
        check(FileEditorManager.getInstance(project).getSelectedTextEditor()==a,"focus stolen");
        log("Project tools reached two real documents with no selection. A partial edit, steer from another file and matching turn ID verified.");
        ui.pauseHere();
        check(a.getDocument().getText().equals(origA)&&b.getDocument().getText().contains(script.price),"pause original");
        until(()->!ui.busy,()->{
            check(script.lateRejected&&script.prompts.size()==4&&ui.task.phase.equals("已叫停"),"silent restart");
            ui.closePopup();
            ui.question.setText("继续，完成入口和验证。");ui.workbench.send.doClick(0);
            until(()->script.prompts.size()==5,()->{
                int offset=script.responses.size();
                script.plan();
                script.tool("edit",aPath,line,script.main,false);
                script.tool("read",aPath,line,"",false);
                script.tool("edit",aPath,line,script.main,false);
                script.tool("create",extra,0,invalid,false);
                script.tool("check",extra,0,"",false);
                script.tool("read",extra,1,"",false);
                script.tool("edit",extra,1,valid,false);
                script.tool("check",extra,0,"",false);
                script.tool("create",extra,0,invalid,false);
                afterTools(()->verifyPair(offset));
            });
        });
    }
    void verifyPair(int offset){
        var results=script.responses.subList(offset,script.responses.size());
        check(results.size()==10,"verification tool count");
        check(results.get(1).startsWith("Error"),"unread edit accepted");
        check(results.get(5).contains("语法问题")&&!results.get(5).contains("语法问题 0"),"PSI missing parse error");
        check(results.get(8).contains("语法问题 0"),"PSI correction");
        check(results.get(9).startsWith("Error"),"overwrite");
        check(a.getDocument().getText().contains(script.main),"entry change");
        log("Unread edit rejected. New nested source created. Real PSI diagnosed deliberately broken syntax then accepted the correction. Overwrite rejected.");
        script.delta("计价入口已接好，语法检查通过。");script.end("completed");
        until(()->!ui.busy&&ui.notes.book.all().size()>=3,()->{
            check(script.starts.get()==1&&script.prompts.size()==5,"extra session");
            check(ui.task.phase.equals("待核验"),"syntax is not behavior");
            var menu=ui.workbench.historyItems();
            check(menu.getComponent(0) instanceof javax.swing.JMenu group&&group.getItemCount()>=5,"history has no navigation");
            var restored=TaskMemory.restore(ui.memory.save());
            check(restored.forNode(node)==restored.last()&&restored.last().changes.size()==3&&
                    restored.stage(node,restored.last()).equals("待核验"),"stale status after cross-file changes");
            log("Restored map status follows the latest multi-file write even when the last file is outside that node.");
            b=open(bPath);
            try{
                Files.createDirectories(root.resolve("pair-result"));
                Files.writeString(root.resolve("pair-result").resolve(aPath),a.getDocument().getText());
                Files.writeString(root.resolve("pair-result").resolve(bPath),b.getDocument().getText());
                // Reading the extra file for verification must not take selection away from the price editor.
                var vf=LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root.resolve("sample").resolve(extra));
                var extraDoc=FileDocumentManager.getInstance().getDocument(vf);
                Files.writeString(root.resolve("pair-result").resolve(Path.of(extra).getFileName()),extraDoc.getText());
            }catch(Exception ex){throw new RuntimeException(ex);}
            until(()->ui.notes.seen==b&&!ui.notes.marks.isEmpty(),this::notes);
        });
    }
    void notes(){
        check(!b.getDocument().getText().contains("整单"),"explanation leaked into source");
        checkFrames(bPath,1);
        check(ui.notes.book.all().stream().noneMatch(n->n.anchor().path().equals(bPath)&&n.text().contains("都按原价")),
                "obsolete comparison persisted");
        check(ui.presence.history.stream().anyMatch(clip->clip.after().contains(script.price)&&
                !clip.changes().isEmpty()),"missing replay diff for price");
        ui.workbench.chatToggle.doClick(0);
        check(!ui.workbench.feed.isVisible(),"chat not folded");ui.workbench.chatToggle.doClick(0);
        ui.workbench.fold.doClick(0);check(!ui.workbench.map.isVisible(),"map not folded");ui.workbench.fold.doClick(0);
        Capture.take(ui,root,"pair-done");
        Capture.paint(b.getComponent(),root.resolve("editor-notes.png"));
        ui.readMode.doClick(0);check(ui.notes.marks.isEmpty(),"hide notes");
        ui.readMode.doClick(0);
        until(()->!ui.notes.marks.isEmpty(),()->{
            var reopen=new MapWindow.Panel(project,()->{throw new AssertionError("unwanted request");});
            until(()->reopen.notes.loaded&&!reopen.notes.marks.isEmpty(),()->{
                var saved=reopen.notes.book.all();
                check(saved.size()==3&&saved.stream().anyMatch(n->n.anchor().path().equals(bPath)&&
                        n.logic().size()==3&&n.logic().getLast().contains("33 元")),"reopen logic");
                check(saved.stream().filter(n->!n.anchor().path().equals(bPath)).allMatch(n->n.logic().isEmpty()),
                        "work plan leaked into permanent notes");
                check(script.starts.get()==1&&script.prompts.size()==5,"new model request");
                reopen.dispose();
                log("Native inlays survived a reading-mode toggle and panel reconstruction. No model request on reload.");
                extraChecks();
            });
        });
    }
    void spokenStop(){
        FileDocumentManager.getInstance().saveDocument(a.getDocument());
        String before=a.getDocument().getText();
        ui.workbench.pairMode();
        ui.question.setText("再核对一下入口。");ui.workbench.send.doClick(0);
        until(()->script.prompts.size()==7,()->{
            script.tool("read",javaCase?"Blank.java":"blank.py",1,"",false);
            script.tool("read",aPath,line,"",false);
            script.plan();script.tool("edit",aPath,line,script.main.substring(0,10),true);
            afterTools(()->{
                check(script.responses.stream().anyMatch(s->s.contains("lines=0 (empty source")),"empty source should not be refused");
                log("Empty source returned an explicit empty result. Multi-file history links are visible.");
                check(ui.agent.current!=null&&!before.equals(a.getDocument().getText()),"no partial for stop");
                ui.question.setText("等等，先别改");ui.workbench.send.doClick(0);
                check(ui.cancelled&&before.equals(a.getDocument().getText())&&ui.question.getText().isEmpty(),"spoken stop");
                until(()->!ui.busy,()->{
                    check(script.prompts.size()==7&&script.starts.get()==1&&ui.task.phase.equals("已叫停"),"resumed after stop");
                    log("Explicit stop in the composer restored the partial block synchronously. One synthetic thread, seven scripted turns.");
                    filePicker();
                });
            });
        });
    }
    void filePicker(){
        var d=ui.workbench;var p=d.picker;
        check(script.rules.getLast().contains("No snapshot or manual selection required")&&
              script.rules.getLast().contains("Only action=verify")&&!script.prompts.getLast().contains("MODE:"),"ambiguous pair access");
        ui.question.setText("我现在好像并不能重新选择（悲）");
        check(d.scope.isVisible()&&d.scope.isEnabled(),"file access hidden after pairing");
        d.scope.doClick(0);
        check(p.visible&&!d.pairing&&d.pair.isVisible(),"picker cannot switch modes");
        d.pair.doClick(0); // Cancel a scan before an EDT callback can arrive.
        check(!p.visible&&d.pairing&&!ui.question.getText().isEmpty(),"lost draft on switch");
        d.scope.doClick(0);
        until(()->!p.working,()->{
            check(p.visible&&p.chosen.isEmpty()&&p.all.size()>=2,"initial picker");
            pick(aPath);p.filter.setText(bPath);pick(bPath);
            check(p.chosen.size()==2,"filter lost first file");
            d.scope.doClick(0);
            check(!p.visible&&p.attached.isEmpty()&&d.scope.getText().equals("重选"),"back attached files");
            ui.question.setText("这两处怎样配合？");
            d.scope.doClick(0);
            until(()->!p.working,this::attachFiles);
        });
    }
    void pick(String name){
        var p=ui.workbench.picker;
        p.toggle(p.all.stream().filter(i->i.name().equals(name)).findFirst().orElseThrow());
    }
    void attachFiles(){
        var d=ui.workbench;var p=d.picker;
        check(p.chosen.size()==2&&p.filter.getText().isEmpty(),"changed question lost choices");
        Capture.take(ui,root,"picker");
        p.confirm.doClick(0);
        check(!p.visible&&p.attached.size()==2&&script.prompts.size()==7&&ui.question.getText().equals("这两处怎样配合？"),"attachment sent early");
        Capture.take(ui,root,"draft");
        check(d.detach.isVisible(),"cannot detach");d.detach.doClick(0);
        check(p.attached.isEmpty()&&d.scope.getText().equals("重选")&&ui.question.getText().equals("这两处怎样配合？"),"detach lost draft");
        d.scope.doClick(0);
        until(()->!p.working,()->{
            pick(bPath);check(p.chosen.size()==1,"deselect");p.confirm.doClick(0);
            check(p.attached.size()==1&&d.box.context.getText().contains(aPath),"attachment preview");
            d.send.doClick(0);
            until(()->!p.working&&!ui.busy,this::followUp);
        });
    }
    void followUp(){
        var d=ui.workbench;var p=d.picker;
        String sent=script.prompts.getLast();
        check(script.prompts.size()==8&&sent.contains(aPath)&&!sent.contains(bPath)&&script.rules.getLast().contains("MODE: EXPLAIN")&&
              script.rules.getLast().contains("「重选」")&&!script.rules.getLast().contains("MODE: PAIR.")&&p.attached.isEmpty(),"incorrect single-use manifest");
        var ed=open(bPath);ed.getSelectionModel().removeSelection();
        ui.share.setSelected(false);
        ui.question.setText("再简单一点呢？");d.send.doClick(0);
        until(()->!ui.busy,()->{
            check(script.prompts.size()==9&&script.prompts.getLast().endsWith("Snapshot line counts: {}"),"reused sources");
            ui.question.setText("这两个文件要怎样调整？");d.send.doClick(0);
            until(()->!p.working,()->{
                check(p.visible&&p.chosen.isEmpty()&&p.reuse.isVisible(),"suggestion auto-shared or unavailable");
                p.reuse.doClick(0);
                until(()->!p.working,()->{
                    check(p.chosen.size()==1&&p.chosen.iterator().next().name().equals(aPath),"follow-up wiped reselect");
                    p.filter.setText(bPath);p.clearFiles.doClick(0);
                    check(p.chosen.isEmpty()&&d.send.isEnabled(),"hidden file or empty send disabled");
                    ed.getSelectionModel().setSelection(0,5);ui.share.setSelected(true);
                    d.send.doClick(0);
                    until(()->!ui.busy,this::guardDelete);
                });
            });
        });
    }
    void guardDelete(){
        var d=ui.workbench;var p=d.picker;
        check(script.prompts.size()==10&&script.prompts.getLast().endsWith("Snapshot line counts: {}")&&ui.anchor==null,"bare ask shared context");
        ui.share.setSelected(false);
        ui.question.setText("讲讲这个流程");d.scope.doClick(0);
        until(()->!p.working,()->{
            check(p.chosen.isEmpty(),"clear did not stick");pick(aPath);p.confirm.doClick(0);
            ui.question.setText("删除测试文件");d.send.doClick(0);
            until(()->!p.working,()->{
                check(p.visible&&p.chosen.isEmpty()&&p.remove.isVisible()&&!p.remove.isEnabled()&&!d.send.isEnabled(),"deletion inherited attachment");
                check(script.starts.get()==1&&script.prompts.size()==10,"extra session or turn");
                log("Reselected after a follow-up. Back, filters, attach and mode changes kept the draft local. Only the final file was shared once.");
                log("Empty selection sent no editor text or open files. Delete started unchecked. One synthetic thread, ten scripted turns before resume.");
                p.hideFiles();ui.question.setText("");
                inlineDiscussion();
            });
        });
    }
    void inlineDiscussion(){
        var ed=open(bPath);var doc=ed.getDocument();var chats=ui.workbench.chats;
        var sel=ed.getSelectionModel();sel.setSelection(doc.getLineStartOffset(line-1),doc.getLineEndOffset(line-1));
        String code=sel.getSelectedText();
        check(ProjectBridge.prompt(ui,"看这里").contains("count"),"pair omitted current selection");
        check(ui.session.modelInfo().contains("fixture")&&ui.session.modelInfo().contains("medium"),"missing model metadata");
        chats.select("");ui.question.setText("保留的工程草稿");
        chats.here(ed,null,"买十件会减几次？");
        check(chats.popup!=null&&chats.popup.isVisible()&&script.prompts.size()==10,"passive draft sent");
        chats.submit(chats.field,chats.location,ui.taskAnchor(chats.location,false));
        until(()->!ui.busy&&!ui.notes.discussions.isEmpty(),()->{
            check(script.prompts.size()==11&&script.starts.get()==1&&script.prompts.getLast().contains("count")&&
                script.prompts.getLast().contains(bPath)&&!script.prompts.getLast().contains("工程草稿")&&
                script.rules.getLast().contains("MODE: EXPLAIN")&&"保留的工程草稿".equals(ui.question.getText()),"scope lost");
            check(chats.stream.getText().contains("只减一次")&&chats.active.isEmpty(),"inline question took over sidebar");
            chats.close();
            var reloaded=Conversations.Log.load(ui.prefs.getValue(chats.key));
            var last=reloaded.turns.getLast();
            check(last.reply().contains("只减一次")&&!last.reply().contains("Snapshot")&&last.at()!=null,"local round trip");
            chats.here(ed,last.at(),"");
            check(chats.stream.getText().contains("买十件")&&chats.stream.getText().contains("只减一次"),"reopen at anchor");
            Capture.paint(ui.popupSurface,root.resolve("inline-answer.png"));
            chats.close();chats.select("");chats.select(last.topic());chats.toggle(true);
            later(400,()->{
                Capture.paint(ui.workbench,root.resolve("topics.png"));
                var row=(javax.swing.JPanel)chats.index.getComponent(0);
                check(row.getComponentCount()==2&&((Ink.Key)row.getComponent(0)).getText().contains(bPath),"missing file link");
                check(ui.workbench.response.getText().contains("只减一次")&&script.prompts.size()==11&&
                    script.starts.get()==1&&doc.getText().contains(code),"history sent or changed code");
                log("Inline selection, answer, project draft, local reload and code marker verified. One explicit extra synthetic turn, no new thread.");
                chats.toggle(false);guideRound(ed);
            });
        });
    }
    void guideRound(Editor ed){
        var g=ui.guides;var doc=ed.getDocument();
        var before=ui.notes.book.all();String source=doc.getText();
        check(com.intellij.openapi.actionSystem.ActionManager.getInstance().getAction("Habitat.DraftGuide")!=null&&
            com.intellij.openapi.actionSystem.ActionManager.getInstance().getAction("Habitat.RecoverGuide")!=null,"guide actions absent");
        int end=doc.getLineEndOffset(line-1);
        ed.getSelectionModel().setSelection(0,end);
        g.open(ed,0,end,false);
        check(g.visible()&&script.prompts.size()==11,"opened draft sent data");
        g.body.setText("解释十件的折扣");g.primary.doClick(0);
        until(()->!ui.busy,()->{
            check(g.ready&&g.visible()&&g.message.getText().contains("L"+line),"bad guide preview "+g.message.getText());
            check(script.prompts.size()==12&&script.starts.get()==1&&script.rules.getLast().contains("Read-only Habitat guide draft")&&
                script.prompts.getLast().contains("count")&&!script.rules.getLast().contains("解释十件")&&
                !script.prompts.getLast().contains("工程草稿")&&ui.question.getText().equals("保留的工程草稿"),"guide scope");
            check(ui.notes.book.all().equals(before)&&source.equals(doc.getText()),"automatic save");
            later(240,()->{
                Capture.paint(ui.popupSurface,root.resolve("guide-draft.png"));
                g.primary.doClick(0);
                until(()->ui.notes.book.all().size()>before.size(),()->{
                    var saved=ui.notes.book.all().getLast();
                    check(saved.text().contains("十件")&&saved.logic().size()==2&&!saved.automatic()&&source.equals(doc.getText()),"draft storage");
                    var undo=com.intellij.openapi.command.undo.UndoManager.getInstance(project);
                    var file=FileEditorManager.getInstance(project).getSelectedEditor();
                    check(undo.isUndoAvailable(file),"no note undo");undo.undo(file);
                    check(ui.notes.book.all().equals(before),"draft undo");
                    var prior=new ProjectNotes.Note(new Anchor(bPath,7,7,digest("old pricing fragment")),
                        "满五件只享受一次整单优惠。",java.util.List.of("四件按原价结算","五件起整单减两元"));
                    try{ui.notes.book.put(prior);}catch(java.io.IOException e){throw new AssertionError(e);}
                    g.open(ed,0,end,true);
                    until(()->g.primary.isEnabled(),()->{
                        check(g.missing.contains(prior),"old note unavailable");g.candidates.setSelectedIndex(g.missing.indexOf(prior));
                        Capture.paint(ui.popupSurface,root.resolve("guide-recover.png"));g.primary.doClick(0);
                        until(()->!ui.notes.book.all().contains(prior),()->{
                            var restored=ui.notes.book.all().getLast();
                            check(restored.text().equals(prior.text())&&restored.logic().equals(prior.logic())&&
                                restored.anchor().first()==1&&script.prompts.size()==12,"recovery lost original");
                            undo.undo(file);
                            check(ui.notes.book.all().contains(prior)&&source.equals(doc.getText()),"recovery undo");
                            NoteConversion.run(ui.notes,ed,NoteConversion.Op.DRAFT,saved);
                            until(()->doc.getText().contains("十件也只减一次"),()->{
                                check(doc.getText().contains("① 四件")&&doc.getText().contains("② 五件"),"embedded branches");
                                undo.undo(file);
                                check(source.equals(doc.getText())&&script.prompts.size()==12,"embed undo or silent repeat");
                                log("Guide draft preview, checked references, save, local recovery and undo passed. Only one explicit draft request.");
                                log("Both guide branches embedded into native comments and undone without another turn.");
                                ui.question.setText("");writerConflict();
                            });
                        });
                    });
                });
            });
        });
    }
    void writerConflict(){
        var first=new OfflineChannel(javaCase);first.occupied=true;
        var second=new OfflineChannel(javaCase);second.occupied=true;
        var free=new OfflineChannel(javaCase);
        var attempts=new java.util.ArrayDeque<>(java.util.List.of(first,second,free));
        var panel=new MapWindow.Panel(project,attempts::remove);
        var desk=panel.workbench;
        desk.pairMode();
        String draft="  保留我这条消息\n包括换行。  ";
        var before=panel.memory.save();
        panel.question.setText(draft);desk.send.doClick(0);
        check(panel.busy&&desk.connecting&&!desk.threadBar.open.isEnabled(),"desktop can steal a pending request");
        until(()->!panel.busy,()->{
            check(first.closed&&first.prompts.isEmpty()&&first.starts.get()==0&&first.resumes.get()==1,"writer conflict issued a turn");
            check(desk.recovery.isVisible()&&desk.pairing&&panel.question.getText().equals(draft)&&
                panel.state.getText().contains("未发送")&&before.equals(panel.memory.save()),"lost pair draft or created phantom task");
            desk.reconnect.doClick(0);
            until(()->!panel.busy,()->{
                check(second.closed&&second.resumes.get()==1&&second.prompts.isEmpty()&&desk.recovery.isVisible(),"busy retry");
                desk.reconnect.doClick(0);
                until(()->!panel.busy,()->{
                    check(free.prompts.isEmpty()&&free.starts.get()==0&&free.resumes.get()==1&&
                        OfflineChannel.ID.equals(panel.session.id())&&!desk.recovery.isVisible()&&
                        panel.question.getText().equals(draft)&&before.equals(panel.memory.save()),"reconnect sent draft");
                    desk.send.doClick(0);
                    until(()->!free.prompts.isEmpty()||!panel.busy,()->{
                        check(free.prompts.size()==1&&free.prompts.getFirst().startsWith(draft.strip())&&
                            free.resumes.get()==1&&free.starts.get()==0&&free.rules.getFirst().contains("MODE: PAIR."),"explicit send");
                        free.end("completed");
                        until(()->!panel.busy,()->{
                            panel.dispose();
                            log("Writer occupied twice. Draft and task history unchanged. Manual reconnect sent nothing. One explicit send on the original ID.");
                            changedDraft();
                        });
                    });
                });
            });
        });
    }
    void changedDraft(){
        var channel=new OfflineChannel(javaCase);
        var panel=new MapWindow.Panel(project,()->channel);
        panel.question.setText("请解释当前代码。");panel.workbench.send.doClick(0);
        panel.question.setText("改主意了。");
        until(()->!panel.busy,()->{
            check(channel.resumes.get()==1&&channel.prompts.isEmpty()&&panel.question.getText().equals("改主意了。")&&
                panel.state.getText().contains("未发送"),"sent after draft changed during resume");
            panel.dispose();
            log("Changed draft during resume. No delayed send.");
            legacyPair();
        });
    }
    void legacyPair(){
        var old=new OfflineChannel(javaCase);old.legacyOnly=true;
        var partner=new MapWindow.Panel(project,()->old);
        check(OfflineChannel.ID.equals(partner.session.id())&&old.prompts.isEmpty(),"binding lost on reopen");
        String blank=javaCase?"Blank.java":"blank.py";
        String replacement=javaCase?"class Blank { int price() { return 33; } }":"def price(): return 33";
        var document=open(blank).getDocument();
        check(document.getText().isEmpty(),"wrong scratch source");
        partner.workbench.pair.doClick(0);
        partner.question.setText("从入口追踪计价逻辑，在空文件里加一个示例并检查语法。");
        partner.workbench.send.doClick(0);
        until(()->!old.prompts.isEmpty()||!partner.busy,()->{
            check(partner.busy&&old.starts.get()==0&&old.resumes.get()==1,"legacy session was replaced");
            String prompt=old.rules.getFirst();
            check(!old.prompts.getFirst().contains("MODE:")&&!old.prompts.getFirst().contains("@habitat:")&&
                !prompt.contains("本轮")&&!prompt.contains("从入口追踪")&&!prompt.contains(blank)&&
                !prompt.contains("No listed files means"),"mixed host policy with user input");
            check(!prompt.contains("habitat_ide")&&prompt.contains("MODE: PAIR.")&&prompt.contains(IdeTool.INDEX_CALL),
                "old thread told to use unavailable tool");
            // The first arguments come directly from what this specific turn told the model.
            String index=prompt.lines().filter(s->s.startsWith("{\"file\":")).findFirst().orElseThrow();
            old.toolRequest("inspect_code",com.google.gson.JsonParser.parseString(index));
            old.resource("map");
            old.resource("search:total");
            old.inspect(aPath,line,line);
            old.inspect(bPath,line,line);
            old.plan();
            var edit=java.util.Map.of("action","edit","file",blank,"first",1,"last",1,"text",replacement,"note","保留五件商品的示例价格");
            old.operation(edit); // No receipt for this file yet.
            old.inspect(blank,1,1);
            old.operation(edit);
            old.resource("check:"+blank);
            old.operation(java.util.Map.of("action","verify"));
            until(()->old.received==old.callId||!partner.busy,()->{
                var r=old.responses;
                check(r.size()==11&&r.get(0).contains(aPath)&&r.get(0).contains(bPath)&&r.get(1).contains("整单优惠"),"legacy files or graph");
                check(r.get(2).contains(aPath)&&r.get(2).contains(bPath)&&r.get(3).contains(aPath)&&r.get(4).contains(bPath),"legacy dependency search");
                check(r.get(6).startsWith("Error")&&r.get(7).contains("lines=0")&&!r.get(8).startsWith("Error")&&document.getText().equals(replacement),"legacy receipt/write");
                check(r.get(9).contains("语法问题 0")&&r.get(10).contains("未授权"),"syntax or run scope");
                old.end("completed");
                until(()->!partner.busy,()->{
                    check(old.starts.get()==0&&old.resumes.get()==1&&old.prompts.size()==1&&OfflineChannel.ID.equals(partner.session.id()),"resume retried");
                    check(partner.agent.ledger.contains("工程工具 · inspect_code")&&partner.agent.commits==1,"missing gateway evidence");
                    log("Resumed the same synthetic ID once with only inspect_code, show_plan and ask_decision. Zero new threads, one additional scripted turn.");
                    log("Legacy gateway listed files, read the map, searched and followed two sources. Unread edit refused, then one checked edit reached the IDE. Ungranted verify refused.");
                    log("PAIR arrived as application context. Ordinary questions restored their own restricted scope. No transport instructions in the user question.");
                    partner.dispose();log("PASS");exit();
                });
            });
        });
    }
    void extraChecks(){
        ui.follow.setSelected(false);a=open(aPath);
        String content=a.getDocument().getText();
        a.getSelectionModel().setSelection(0,3);
        String comment=javaCase?" // unsaved-101":" # unsaved-101";
        WriteCommandAction.runWriteCommandAction(project,()->b.getDocument().insertString(b.getDocument().getLineEndOffset(line-1),comment));
        ui.question.setText("核验我的边界说明，再讨论修改。");ui.workbench.send.doClick(0);
        until(()->script.prompts.size()==6,()->{
            script.plan();
            script.tool("search","",0,"unsaved-101",false);
            script.tool("read",bPath,line,"",false);
            afterTools(()->{
                check(script.responses.getLast().contains("unsaved-101")&&script.responses.get(script.responses.size()-2).contains("unsaved-101"),"unsaved data lost");
                check(FileEditorManager.getInstance(project).getSelectedTextEditor()==a,"detached read stole focus");
                script.toolRequest("ask_decision",java.util.Map.of("question","这里的优惠能叠加吗？"));
                until(()->ui.pending!=null&&ui.decisionInput!=null,()->{
                    check(ui.presence.canGoBack()&&FileEditorManager.getInstance(project).getSelectedTextEditor()==b,"decision focus");
                    ui.decisionInput.setText("不叠加");ui.decisionSend.doClick(0);
                    afterTools(()->{
                        check(script.responses.getLast().equals("不叠加"),"silent answer");
                        ui.workbench.back.doClick(0);
                        check(FileEditorManager.getInstance(project).getSelectedTextEditor()==a&&a.getSelectionModel().getSelectionEnd()==3,"bookmark missing");
                        log("Unsaved text read and searched. Decision opened on the source, answer returned via tool, bookmark restored original editor selection.");
                        WriteCommandAction.runWriteCommandAction(project,()->b.getDocument().insertString(b.getDocument().getLineEndOffset(line-1),"!"));
                        script.tool("edit",bPath,line,script.price,false);
                        afterTools(()->{
                            check(script.responses.getLast().startsWith("Error")&&b.getDocument().getText().contains("unsaved-101!"),"stale edit");
                            script.tool("read",aPath,line,"",false);
                            script.tool("edit",aPath,line,script.main.substring(0,10),true);
                            afterTools(()->{
                                int i=ui.agent.current.start()+3;
                                WriteCommandAction.runWriteCommandAction(project,()->a.getDocument().insertString(i,"PERSON"));
                                script.tool("append",aPath,0,script.main.substring(10),false);
                                afterTools(()->{
                                    check(a.getDocument().getText().contains("PERSON")&&ui.agent.conflict&&ui.agent.conflictText.equals(script.main),"lost candidate");
                                    script.end("completed");
                                    until(()->!ui.busy,()->{
                                        check(ui.task.phase.equals("有冲突")&&script.starts.get()==1&&script.prompts.size()==6,"conflict state");
                                        WriteCommandAction.runWriteCommandAction(project,()->{
                                            a.getDocument().setText(content);
                                            b.getDocument().setText(origB.replace(javaCase?"        return count * 7;":"    return count * 7",script.price));
                                        });
                                        log("Late append after cancellation refused. Stale receipt rejected. Concurrent manual edit and model candidate both retained.");
                                        spokenStop();
                                    });
                                });
                            });
                        });
                    });
                });
            });
        });
    }
}
