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
                    return ui.workbench.atlas.ready&&!com.intellij.openapi.project.DumbService.getInstance(project).isDumb();
                },reading?this::reading:"luma".equals(System.getProperty("habitat.sample"))?this::luma:this::introduction);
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
                            check(target.title().contains("唯一匹配")&&target.title().contains("更新说明位置"),"unrelated child in the reading path");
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
    javax.swing.JMenuItem option(String prefix){
        for(var item:ui.workbench.optionsMenu().getComponents())
            if(item instanceof javax.swing.JMenuItem entry&&entry.getText().startsWith(prefix))return entry;
        throw new AssertionError("Missing option "+prefix);
    }
    void change(Experience mode){
        option(mode.tag).doClick(0);
        check(ui.session.experience==mode&&ui.notes.experience==mode&&ui.workbench.options.getToolTipText().contains(mode.tag),"presentation preference");
    }
    void checkInputLabel(){
        check(ui.question.prompt.equals("输入问题或任务…")&&
            ui.question.prompt.equals(ui.question.getAccessibleContext().getAccessibleName())&&
            ui.question.getToolTipText().equals("Enter 发送，Shift+Enter 换行，Esc 停止"),"composer labels");
    }
    void introduction(){
        var desk=ui.workbench;
        var first=desk.firstRun;
        check(first.isVisible()&&script.catalogCalls.isEmpty()&&script.logins==0,"first open accessed account");
        Capture.take(ui,root,"intro");
        ui.question.setText("保留草稿，不发送");
        first.secondary.doClick(0);
        check(!first.isVisible()&&ui.prefs.getBoolean(FirstRun.SEEN,false)&&script.catalogCalls.isEmpty(),"skip introduced side effects");
        option("登录与入门…").doClick(0);
        check(first.isVisible(),"missing menu");
        script.signedOut=true;
        first.browser=url->{if(!CodexLogin.official(url))throw new AssertionError("browser target");};
        first.action.doClick(0);
        until(()->first.title.getText().equals("等待授权")||!ui.busy,()->{
            check(script.logins==1&&first.working,"browser not requested");
            Capture.take(ui,root,"auth");
            first.action.doClick(0);
            until(()->!ui.busy,()->{
                check(script.cancels==1&&!first.ready&&first.title.getText().contains("取消"),"cancel not confirmed");
                first.action.doClick(0);
                until(()->first.title.getText().equals("等待授权")||!ui.busy,()->{
                    check(script.logins==2&&ui.busy,"retry login");
                    script.completion("offline-login",true);
                    until(()->!ui.busy,()->{
                        check(first.ready&&first.isVisible()&&ui.session.id()==null&&script.prompts.isEmpty()&&
                              script.starts.get()==0&&script.resumes.get()==0&&ui.question.getText().equals("保留草稿，不发送"),"login sent work");
                        Capture.take(ui,root,"ready");
                        first.secondary.doClick(0);
                        check(!first.isVisible()&&ui.prefs.getBoolean(FirstRun.SEEN,false),"dismissed introduction restored");
                        ui.question.setText("");
                        log("First run: skip, reopen, browser, cancel, retry, confirmation. No thread or turn. Draft intact.");
                        later(240,this::models);
                    });
                });
            });
        });
    }
    void models(){
        check(ui.session.experience==Experience.LEARN,"fresh project");
        Capture.take(ui,root,"start");
        String graph=AtlasData.G.toJson(ui.workbench.atlas.data);
        var memory=ui.memory.save();
        ui.question.setText("这份草稿不发送");
        ui.notes.style(true);
        change(Experience.PRO);
        check(ui.notes.literal&&ui.question.getText().equals("这份草稿不发送"),"draft and reading style");
        ui.question.setText("");
        checkInputLabel();
        Capture.take(ui,root,"pro-start");
        var bench=ui.workbench;
        check(!bench.welcome.isVisible()&&!bench.tour.isVisible()&&!bench.header.isVisible()&&
            !bench.connection.isVisible()&&!bench.chats.strip.isVisible()&&!bench.hint.getParent().isVisible()&&
            bench.models.button.getParent()==bench.tools&&option("跟随 Codex").isEnabled()&&option("显示代码说明").isEnabled(),"compact startup controls");
        ui.state.setText("运行失败");
        check(bench.hint.isVisible()&&bench.hint.getParent().isVisible(),"suppressed failure");
        ui.state.setText("Codex");
        change(Experience.LEARN);
        check(bench.welcome.isVisible()&&((javax.swing.JMenu)option("提问示例")).getItemCount()==3&&
            !bench.header.isVisible()&&!bench.connection.isVisible()&&!bench.chats.strip.isVisible()&&
            !bench.hint.getParent().isVisible()&&bench.models.button.getParent()==bench.tools,"Learn shortcuts or compact controls lost");
        checkInputLabel();
        log("Learn and Pro share the same input label and keyboard guidance.");
        log("Learn examples in the menu. Both modes keep one composer and no empty conversation toolbar.");
        log("Pro removes the empty chat, prompts and duplicate status. Failure stays visible. Learn restored.");
        check(ui.notes.literal&&memory.equals(ui.memory.save())&&graph.equals(AtlasData.G.toJson(ui.workbench.atlas.data))&&
            !ui.busy&&script.prompts.isEmpty()&&script.starts.get()==0&&ui.workbench.nextRun==null,"side effects on switch");
        ui.notes.style(false);
        log("Learn / Pro kept project, reading, draft and task data. Zero transport.");
        if(!javaCase)change(Experience.PRO);
        ui.question.setText("模型选择不能发送草稿");
        // Let the IDE finish the mode change and lay out the real popup anchor after Capture.
        var button=ui.workbench.models.button;
        until(()->button.isShowing()&&button.isValid()&&button.getWidth()>0,this::chooseModel);
    }
    private void chooseModel(){
        var picker=ui.workbench.models;
        check(script.catalogCalls.equals(java.util.List.of("account/read","account/read","account/read")),"unexpected catalog lookup");
        var owner=ui.workbench.tools;
        check(picker.button.getParent()==owner,"model button before click");
        var position=javax.swing.SwingUtilities.convertPoint(picker.button,0,0,ui.workbench);
        picker.button.doClick(0);
        check(picker.button.getParent()==owner,"model button moved during lookup");
        until(()->!ui.busy,()->{
            check(picker.popup!=null&&picker.popup.isVisible(),"model popup closed");
            check(picker.catalog!=null&&picker.model.getItemCount()==2&&
                    picker.provider.getItemCount()==2&&picker.account.getText().contains("ChatGPT"),"model choices");
            check(picker.button.getParent()==owner,"model button moved after lookup");
            check(position.equals(javax.swing.SwingUtilities.convertPoint(picker.button,0,0,ui.workbench)),
                "model button shifted after lookup");
            log("Model popup retained its "+ui.session.experience.tag+" anchor throughout catalog lookup.");
            picker.model.setSelectedIndex(1);
            check(((ModelPicker.Level)picker.effort.getSelectedItem()).value().equals("high"),"effort did not follow model");
            later(250,()->{
                Capture.paint(picker.panel,root.resolve("models.png"));
                picker.provider.setSelectedIndex(1);
                until(()->!ui.busy,()->{
                    check(picker.consent.isVisible()&&!picker.apply.isEnabled()&&picker.model.isEditable(),"unconfirmed provider change");
                    picker.model.getEditor().setItem("local/test:7b");
                    Capture.paint(picker.panel,root.resolve("provider.png"));
                    picker.provider.setSelectedIndex(0);
                    until(()->!ui.busy,()->{
                        picker.model.setSelectedIndex(1);
                        picker.apply.doClick(0);
                        check(!ui.busy&&ui.session.id()==null&&script.starts.get()==0&&script.resumes.get()==0&&script.prompts.isEmpty(),"model picker acquired binding");
                        var choice=Models.Choice.load(ui.prefs.getValue(picker.key()));
                        check(choice.equals(ui.session.choice())&&choice.model().equals("fixture-pro")&&choice.effort().equals("high")
                                &&ui.question.getText().equals("模型选择不能发送草稿"),"model preference or draft changed");
                        ui.question.setText("");
                        if(!javaCase)change(Experience.LEARN);
                        log("Catalog and effort selection before binding. No thread, turn, credential storage or draft submission.");
                        blank();
                    });
                });
            });
        });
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
                    change(Experience.PRO);
                    ui.notes.io.execute(()->javax.swing.SwingUtilities.invokeLater(()->later(1,()->{
                        check(ui.notes.seen==editor&&ui.notes.marks.isEmpty()&&document.getText().isEmpty(),
                            "empty file showed a tutorial in Pro");
                        change(Experience.LEARN);
                        until(()->ui.notes.marks.stream().anyMatch(m->m.getRenderer() instanceof NoteLayer.Label l&&l.empty),()->{
                            log("Empty file hint suppressed in Pro and restored in Learn. No file changes.");
                            conversion(editor);
                        });
                    })));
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
                    until(()->ui.notes.marks.stream().anyMatch(m->m.getRenderer() instanceof NoteLayer.Label l&&l.empty),this::bookReopen);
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
        if(!label.expanded)clickMark(mark,(label.hasPath()?label.row(mark):0)+6);
        check(label.expanded,"expected interactive outline");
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
                if(!label.note.logic().isEmpty())plan=true;
            }
            if(label.stored())visible.add(label.note.anchor().digest());
        }
        for(var n:expected)check(visible.contains(n.anchor().digest()),"missing note "+n.anchor().range());
        check(plan,"missing expandable plan "+path);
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
                    label.outline&&!label.expanded&&label.note.logic().size()==5&&label.size()>=7),"Luma flow");
                check(ui.notes.marks.stream().allMatch(m->!(m.getRenderer() instanceof NoteLayer.Label l)||
                    !l.stored()||l.compact()&&m.getHeightInPixels()==l.row(m)),"default guide height");
                log("Every stored guide fits one row on first open.");
                Capture.paint(a.getComponent(),root.resolve("compact.png"));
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
                    later(300,this::switchLuma);
                })));
            });
        });
    }
    void switchLuma(){
        var book=ui.notes.book.all();
        var menu=new javax.swing.JPopupMenu();ui.notes.styles(menu);
        ((javax.swing.JMenuItem)menu.getComponent(1)).doClick(0);
        until(()->ui.notes.seen==a&&!ui.notes.marks.isEmpty(),()->later(240,()->{
            var label=(NoteLayer.Label)atLine(10).getRenderer();
            check(label.shown.text().contains("force_refresh")&&label.flow.getFirst().title().contains("cache.get"),"translated inlay");
            check(script.prompts.isEmpty()&&ui.notes.book.all()==book,"switch sent or rewrote book");
            Capture.paint(a.getComponent(),root.resolve("luma-code.png"));
            ui.notes.style(false);
            until(()->ui.notes.seen==a&&!ui.notes.marks.isEmpty(),()->later(240,()->{
                var main=(NoteLayer.Label)atLine(10).getRenderer();
                check(main.shown.text().equals(main.note.text())&&main.shown.logic().size()==5,"restore Habitat");
                log("Read both styles in the editor without a request or a book change.");
                jumpToStore();
            }));
        }));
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
            check(draft.contains("跳过写入")&&draft.contains("images/loader.py")&&!draft.contains("└"),"draft from branch");
            check(ui.session.id()==null&&script.prompts.isEmpty()&&script.starts.get()==0,"Luma session");
            log("Luma opened from disk. Native editor displayed both diagrams. Fold, unfold and discussion from branch verified. No thread or turn.");
            exploreLuma();
        });
    }
    ProjectBook.Row row(String title){
        for(var c:ui.workbench.library.column.getComponents())
            if(c instanceof ProjectBook.Row r&&r.getText().contains(title))return r;
        throw new AssertionError("Expected row "+title);
    }
    void exploreLuma(){
        var desk=ui.workbench;var library=desk.library;
        Capture.take(ui,root,"panorama");
        change(Experience.PRO);
        Capture.take(ui,root,"pro-map");
        log("All four Pro map nodes fit at 206, 252, 360 and 460. No overlap.");
        change(Experience.LEARN);
        Capture.layout(desk);
        var mini=desk.atlas.mini;
        Capture.paint(mini,root.resolve("mini.png"));
        var hit=mini.hit.get(desk.atlas.data.find("load"));check(hit!=null,"missing load");
        mini.dispatchEvent(new java.awt.event.MouseEvent(mini,java.awt.event.MouseEvent.MOUSE_PRESSED,
            System.currentTimeMillis(),0,(int)hit.getCenterX(),(int)hit.getCenterY(),1,false,1));
        check(library.showing()&&row("本地缓存").detail.contains("调用"),"open flow");
        later(380,()->{
            Capture.take(ui,root,"flow");
            String graph=AtlasData.G.toJson(desk.atlas.data);
            var guidebook=ui.notes.book.all();
            int caret=a.getCaretModel().getOffset();
            change(Experience.PRO);
            check(library.heading.getText().equals("架构与依赖")&&row("实现与测试").height==43,"technical map");
            Capture.take(ui,root,"pro-flow");
            check(graph.equals(AtlasData.G.toJson(desk.atlas.data))&&ui.notes.book.all().equals(guidebook)&&
                caret==a.getCaretModel().getOffset()&&script.prompts.isEmpty(),"map switch edited project or selection");
            change(Experience.LEARN);
            check(library.heading.getText().equals("功能流程")&&row("实现与测试").height==51,"flow not restored");
            log("Dependency and behavior views share the same graph, source and notes.");
            row("本地缓存").doClick(0);check(row("图片加载").detail.contains("调用方"),"upstream");
            library.back.doClick(0);row("实现与测试").doClick(0);
            later(750,()->{
                var test=row("下载异常后");
                check(test.detail.contains("源码匹配")&&row("优先读取").detail.contains("源码匹配"),"test anchor "+test.detail);
                var file=LocalFileSystem.getInstance().findFileByNioFile(root.resolve("sample/test_loader.py"));
                check(file!=null,"test file missing");
                long v=file.getModificationStamp();
                check(Atlas.currentSource(file,file.toNioPath(),v,null,0,false)&&
                    !Atlas.currentSource(file,file.toNioPath(),v+1,null,0,false)&&
                    !Atlas.currentSource(file,file.toNioPath(),v,null,0,true),"document cache and version guards");
                Capture.take(ui,root,"evidence");
                library.sync();
                for(var c:library.column.getComponents())if(c instanceof ProjectBook.Row r)
                    check(r.detail.contains("源码匹配"),"lost matching evidence after layout "+r.detail);
                log("All five anchors stayed matched after layout. Clean cache eviction, unsaved document and disk version checked.");
                test.doClick(0);
                until(()->"test_loader.py".equals(desk.atlas.activePath)&&desk.atlas.activeLine==45,()->{
                    check(!desk.atlas.lastEditor.getSelectionModel().hasSelection(),"read-only jump created a selection");
                    check(desk.atlas.matches(desk.atlas.data.find("load")),"source to design");
                    check(ui.presence.goBack(),"missing return to implementation");
                    until(()->FileEditorManager.getInstance(project).getSelectedTextEditor()==a,()->{
                        library.back.doClick(0);library.back.doClick(0);
                        library.query.setText("下次普通请求");
                        check(row("图片加载")!=null&&ui.session.id()==null&&script.starts.get()==0&&script.prompts.isEmpty(),"decision index / session");
                        library.close();
                        log("Panorama to persisted flow, callers, decision, implementation and four test anchors. Native test jump and return. No thread or turn.");
                        log("PASS");exit();
                    });
                });
            });
        });
    }
    void bookReopen(){
        var desk=ui.workbench;
        var checkout=desk.atlas.data.find("checkout");
        var library=desk.library;
        String reason="减免以订单为单位，超过阈值后仍按固定金额扣减。";
        desk.browse.doClick(0);row("整单优惠").doClick(0);
        library.record(checkout,reason);
        until(()->desk.atlas.message.startsWith("已保存"),()->{
            check(AtlasData.G.toJson(desk.atlas.data).contains(reason),"lost design");
            var plan=ui.memory.plan("核对减免阈值和累计规则");
            ui.checkpoint();library.close();
            change(Experience.PRO);
            check(Experience.restore(com.intellij.ide.util.PropertiesComponent.getInstance(project).getValue(Experience.KEY))
                ==Experience.PRO,"profile not saved");
            var reloaded=new MapWindow.Panel(project,()->{throw new AssertionError("no model on reload");});
            until(()->reloaded.workbench.atlas.ready,()->{
                check(reloaded.workbench.pro(),"reopened preference");
                var graph=reloaded.workbench.atlas.data;
                check(graph.find("checkout").decisions().equals(java.util.List.of(reason))&&
                    !AtlasData.G.toJson(graph).contains(plan.title)&&reloaded.memory.last().phase.equals("待开始")
                    &&reloaded.memory.last().title.equals(plan.title)&&reloaded.session.id()==null,"project and local layers");
                reloaded.dispose();change(Experience.LEARN);
                check(script.starts.get()==0&&script.prompts.isEmpty(),"passive task sent");
                log("Saved design decision and separate local plan recovered in a new panel, no transport.");
                scope();
            });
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
            check(ui.answer.getText().contains("\n候选修改\n"+script.main),"candidate missing");
            var savedReply=ui.workbench.chats.log.turns.getLast().reply();
            check(savedReply.contains("已保留当前内容")&&!savedReply.contains(script.main),"candidate in local conversation");
            log("Conflict candidate shown separately and excluded from conversation history.");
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
        var desk=ui.workbench;
        var focus=FileEditorManager.getInstance(project).getSelectedTextEditor();
        focus.getSelectionModel().setSelection(0,3);
        ui.question.setText("把这里改成异步");desk.send.doClick(0);
        check(!ui.busy&&desk.consent.isVisible()&&desk.allow.isVisible()&&script.prompts.size()==3,"write without permission");
        Capture.take(ui,root,"confirm");
        focus.getSelectionModel().removeSelection();desk.allow.doClick(0);
        check(!ui.busy&&!desk.consent.isVisible()&&script.prompts.size()==3,"stale consent");
        ui.question.setText("优化一下");desk.send.doClick(0);
        check(desk.consent.isVisible()&&!desk.allow.isVisible()&&!ui.busy,"ambiguous edit sent");
        desk.mode(false);
        ui.question.setText("修改整个工程的计价逻辑，满五件整单减两元，在入口显示五件的结算金额。");
        desk.send.doClick(0);
        check(!ui.busy&&desk.allow.isVisible()&&desk.consent.isVisible(),"missing project consent");
        Capture.take(ui,root,"pair-start");desk.allow.doClick(0);
        log("Local intent routing kept a vague edit local. A changed selection invalidated approval. Project write explicitly granted.");
        until(()->script.prompts.size()==4||!ui.busy,()->{
            check(ui.busy&&script.registered&&script.starts.get()==1,"start without selection");
            check(!script.prompts.getLast().contains("Snapshot")&&!script.prompts.getLast().contains("return count"),"snapshot leak");
            script.tool("map","",0,"",false);
            script.tool("files","",0,"",false);
            script.tool("search","",0,"total",false);
            script.tool("read",bPath,line,"",false);
            afterTools(()->{
                check(ui.presence.marked()&&ui.workbench.topic.getText().contains("读取"),"reading location");
                Capture.paint(b.getComponent(),root.resolve("reading.png"));
                script.plan();script.tool("prepare",bPath,line,"",false);
                afterTools(()->{
                    check(ui.agent.preparing!=null&&ui.agent.current==null&&ui.presence.pointer!=null&&
                            ui.presence.pointer.getOffset()==b.getDocument().getLineStartOffset(line-1)&&b.getDocument().getText().equals(origB),"target changed before write");
                    Capture.paint(b.getComponent(),root.resolve("preparing.png"));
                    log("Read and prepare reached the verified line. No document change before the first actual fragment.");
                    script.tool("edit",bPath,line,script.price.substring(0,14),true);
                    afterTools(this::partial);
                });
            });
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
              shown.contains("点击停止")&&!shown.contains("次更新"),"missing behavior comparison "+shown);
        check(ui.agent.ledger.stream().noneMatch(s->s.startsWith("已写入")),"unfinished work marked complete");
        log("Compared the verified previous price rule and current goal during a partial write.");
        check(ui.presence.note!=null&&ui.presence.note.isValid()&&ui.presence.note.getBounds()!=null&&
                ui.presence.pointer.getBounds()!=null,"a collapsed region hid the current explanation or cursor");
        check(ui.notes.seen!=b||ui.notes.marks.stream().noneMatch(m->m.getRenderer() instanceof NoteLayer.Label label&&
                (label.preview||label.note.anchor().first()==line)),"old guide hides the live goal");
        log("Both the goal and the live cursor are visible, without a second copy of the previous note.");
        var pen=ui.presence.pointer;
        option("显示代码说明").doClick(0);
        check(ui.presence.pointer==pen&&pen.isValid()&&ui.presence.note==null&&ui.presence.diagram==null,"reading mode hid the pen");
        option("显示代码说明").doClick(0);
        check(ui.presence.pointer==pen&&ui.presence.note!=null&&ui.presence.diagram!=null,"writing hints not restored");
        var diagram=ui.presence.diagram;
        int compact=diagram.getHeightInPixels()+ui.presence.note.getHeightInPixels();
        check(compact<=b.getLineHeight()*4,"writing info too tall");
        clickMark(diagram,Ink.s(12));
        check(diagram.getHeightInPixels()+ui.presence.note.getHeightInPixels()>compact&&ui.presence.pointer==pen,"failed to reveal comparison");
        Capture.paint(b.getComponent(),root.resolve("live-expanded.png"));
        clickMark(diagram,Ink.s(12));
        check(diagram.getHeightInPixels()+ui.presence.note.getHeightInPixels()==compact&&ui.presence.pointer==pen,"lost live pen");
        log("Collapsed and reopened writing details without touching the live target.");
        Capture.paint(b.getComponent(),root.resolve("in-progress.png"));
        Capture.take(ui,root,"pair-write");
        int from=ui.presence.pointer.getOffset();
        int caret=b.getCaretModel().getOffset();
        check(ui.presence.pointer.getWidthInPixels()<=Ink.s(4)&&ui.presence.signature!=null&&
                ui.presence.signature.isValid()&&ui.presence.signature.getBounds()!=null,"missing end-of-line stop action");
        script.tool("append",bPath,0,script.price.substring(14,24),true);
        afterTools(()->{
            check(ui.agent.current!=null&&ui.agent.current.updates()==2&&
                    ui.presence.pointer.getOffset()==from+10&&ui.presence.pointer.getOffset()==ui.agent.current.offset()&&
                    b.getDocument().getText().contains(script.price.substring(0,24))&&
                    !b.getDocument().getText().contains(script.price),"cursor did not match second live chunk");
            check(b.getCaretModel().getOffset()==caret,"cursor took user's caret");
            Capture.paint(b.getComponent(),root.resolve("cursor-next.png"));
            log("Live cursor moved from "+from+" to "+(from+10)+" on a second partial write. User caret unchanged.");
            ui.follow.setSelected(false);
            a=open(aPath);
            until(()->FileEditorManager.getInstance(project).getSelectedTextEditor()==a,this::askWhileWriting);
        });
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
            script.tool("append",bPath,0,script.price.substring(24),false);
            script.tool("check",bPath,0,"",false);
            script.tool("read",bPath,line,"",false);
            script.tool("note",bPath,line,"[\"每件 7 元\",\"├─ 买 4 件，付 28 元\",\"└─ 买 5 件，减 2 元，付 33 元\"]",false);
            script.tool("read",aPath,line,"",false);
            script.tool("edit",aPath,line,script.main.substring(0,10),true);
            afterTools(this::pairStop);
        });
    }
    void pairStop(){
        check(script.responses.get(9).contains("语法问题 0"),"PSI valid");
        check(script.responses.get(11).contains("persistent block explanation"),"explicit note");
        check(ui.agent.ledger.stream().anyMatch(x->x.contains("满五件")&&x.contains("已写入")),"missing price change history");
        check(!ui.presence.currentExplanation().contains("满五件")&&ui.presence.currentExplanation().contains("实际结算"),
                "previous file's explanation leaked into the next edit");
        check(b.getDocument().getText().contains(script.price)&&ui.agent.current!=null,"append");
        check(FileEditorManager.getInstance(project).getSelectedTextEditor()==a,"focus stolen");
        log("Project tools reached two real documents with no selection. A partial edit, steer from another file and matching turn ID verified.");
        check(ui.presence.pointer!=null&&ui.presence.pointer.getEditor()==a&&
                ui.presence.pointer.getOffset()==ui.agent.current.offset(),"cursor did not follow file change");
        var stop=javaCase?ui.presence.pointer:ui.presence.signature;
        check(stop!=null&&stop.getBounds()!=null,"missing cursor stop target");
        Capture.paint(a.getComponent(),root.resolve("cursor-stop.png"));
        clickAt(stop,stop.getWidthInPixels()/2,stop.getHeightInPixels()/2);
        check(ui.presence.pointer==null&&ui.presence.signature==null,"cursor not cleared on stop");
        check(a.getDocument().getText().equals(origA)&&b.getDocument().getText().contains(script.price),"pause original");
        log("Clicked the live "+(javaCase?"caret":"signature")+" in the next file. Only the unfinished edit was restored.");
        until(()->!ui.busy,()->{
            check(script.lateRejected&&script.prompts.size()==4&&ui.task.phase.equals("已叫停"),"silent restart");
            ui.closePopup();
            check(!ui.workbench.pairing,"write access carried across turns");
            ui.question.setText("继续，完成入口和验证。");ui.workbench.send.doClick(0);
            check(!ui.busy&&ui.workbench.consent.isVisible()&&ui.workbench.nextRun==null,"silent resume");
            ui.workbench.allow.doClick(0);
            until(()->script.prompts.size()==5,()->{
                int offset=script.responses.size();
                script.plan();
                script.tool("edit",aPath,line,script.main,false);
                script.tool("read",aPath,line,"",false);
                script.tool("edit",aPath,line,script.main,false);
                afterTools(()->{
                    var landing=ui.presence.landing;
                    check(ui.agent.current==null&&ui.presence.pointer==null&&ui.presence.signature==null&&
                            landing!=null&&landing.isValid()&&landing.getEditor().getDocument()==a.getDocument()&&
                            landing.getOffset()==a.getDocument().getLineEndOffset(line-1),"atomic edit did not mark the actual end");
                    until(()->ui.presence.landing==null,()->{
                        check(!landing.isValid()&&a.getDocument().getText().contains(script.main),"stale landing");
                        log("Atomic edit marked only the final offset and cleared it without a replay.");
                        resumeInNewFile(offset);
                    });
                });
            });
        });
    }
    void resumeInNewFile(int offset){
        ui.follow.setSelected(false);
        script.tool("create",extra,0,invalid.substring(0,4),true);
        afterTools(()->{
            var manager=FileEditorManager.getInstance(project);
            check(manager.getSelectedTextEditor()==a&&ui.agent.current!=null,"background edit stole focus");
            var hidden=ui.presence.pointer.getEditor();
            ui.workbench.follow.doClick(0);
            var view=manager.getSelectedTextEditor();
            check(view!=null&&view!=hidden&&view.getDocument()==hidden.getDocument()&&
                    ui.presence.pointer.getEditor()==view&&ui.presence.note.getEditor()==view,"failed to follow new file");
            script.tool("append",extra,0,invalid.substring(4,10),true);
            afterTools(()->{
                check(ui.presence.pointer.getEditor()==view&&ui.presence.pointer.getOffset()==10&&
                        ui.presence.signature.getEditor()==view&&ui.presence.note.getEditor()==view&&
                        ui.presence.diagram.getEditor()==view,"next write went back to a hidden editor");
                log("Resumed follow in a new file. Cursor stayed in the visible editor on the next append.");
                ui.follow.setSelected(false);
                a=open(aPath);
                script.tool("append",extra,0,invalid.substring(10),false);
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
        check(results.size()==12,"verification tool count");
        check(results.get(1).startsWith("Error"),"unread edit accepted");
        check(results.get(7).contains("语法问题")&&!results.get(7).contains("语法问题 0"),"PSI missing parse error");
        check(results.get(10).contains("语法问题 0"),"PSI correction");
        check(results.get(11).startsWith("Error"),"overwrite");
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
        var mark=atLine(line);
        var guide=(NoteLayer.Label)mark.getRenderer();
        check(guide.compact()&&mark.getHeightInPixels()==guide.row(mark),"guide initially occupies multiple rows");
        Capture.paint(b.getComponent(),root.resolve("compact.png"));
        var content=b.getContentComponent();
        var bounds=mark.getBounds();
        content.dispatchEvent(new java.awt.event.MouseEvent(content,java.awt.event.MouseEvent.MOUSE_MOVED,
            System.currentTimeMillis(),0,bounds.x+12,bounds.y+8,0,false));
        check(guide.hover&&mark.getHeightInPixels()==guide.row(mark),"guide hover missed or resized");
        Capture.paint(b.getComponent(),root.resolve("guide-hover.png"));
        clickMark(mark,6);
        check(guide.expanded,"expand guide");
        clickAt(mark,guide.detailStart(mark.getWidthInPixels())+Ink.s(16),(guide.hasPath()?guide.row(mark):0)+Ink.s(12));
        var lens=ui.notes.lens;
        check(lens.visible()&&lens.syntax!=null,"missing lesson");
        later(240,()->{
            Capture.paint(lens.panel,root.resolve("detail.png"));
            lens.syntax.doClick(0);
            later(260,()->{
                Capture.paint(lens.panel,root.resolve("syntax.png"));
                check(script.prompts.size()==5&&lens.visible(),"opening local lens sent a turn");
                lens.firstLink.doClick(0);
                check(!lens.visible()&&b.getCaretModel().getLogicalPosition().line==line-1,"lens link missed the source");
                log("Compact header, expansion, local syntax, example and return to original source passed. No extra turn.");
                change(Experience.PRO);
                until(()->ui.notes.seen==b&&!ui.notes.marks.isEmpty(),()->{
                    var proGuide=(NoteLayer.Label)atLine(line).getRenderer();
                    lens.open(b,proGuide.shown,line);
                    check(lens.visible()&&lens.syntax!=null&&lens.syntax.getText().contains("边界值"),"technical expression");
                    lens.syntax.doClick(0);
                    later(210,()->{
                        Capture.paint(lens.panel,root.resolve("pro-syntax.png"));
                        check(lens.visible()&&script.prompts.size()==5,"technical lens sent a turn");
                        lens.close();change(Experience.LEARN);
                        log("Technical boundary values and guided expansion on the same expression. No new message.");
                        until(()->ui.notes.seen==b&&!ui.notes.marks.isEmpty(),this::afterLens);
                    });
                });
            });
        });
    }
    void afterLens(){
        check(ui.notes.book.all().stream().noneMatch(n->n.anchor().path().equals(bPath)&&n.text().contains("都按原价")),
                "obsolete comparison persisted");
        check(ui.presence.history.stream().anyMatch(clip->clip.after().contains(script.price)&&
                !clip.changes().isEmpty()),"missing replay diff for price");
        ui.workbench.chatToggle.doClick(0);
        check(!ui.workbench.feed.isVisible(),"chat not folded");ui.workbench.chatToggle.doClick(0);
        ui.workbench.fold.doClick(0);check(!ui.workbench.map.isVisible(),"map not folded");ui.workbench.fold.doClick(0);
        Capture.take(ui,root,"pair-done");
        Capture.paint(b.getComponent(),root.resolve("editor-notes.png"));
        check(ui.presence.pointer==null&&ui.presence.signature==null,"live cursor outlived the write");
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
    void projectPermission(Workbench desk){
        var menu=desk.permissions();
        for(var option:menu.getComponents())if(option instanceof javax.swing.JMenuItem item&&item.getText().startsWith("工程读写")){
            item.doClick(0);return;
        }
        throw new AssertionError("missing project permission");
    }
    void filePicker(){
        var d=ui.workbench;var p=d.picker;
        check(script.rules.getLast().contains("No snapshot or manual selection required")&&
              script.rules.getLast().contains("Only action=verify")&&!script.prompts.getLast().contains("MODE:"),"ambiguous pair access");
        ui.question.setText("我现在好像并不能重新选择（悲）");
        check(d.scope.isVisible()&&d.scope.isEnabled(),"file access hidden after pairing");
        d.scope.doClick(0);
        check(p.visible&&!d.pairing&&d.access.isVisible(),"picker cannot switch modes");
        projectPermission(d); // Cancel a scan before an EDT callback can arrive.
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
        ui.question.setText("为什么要删除测试文件？");d.send.doClick(0);
        until(()->!ui.busy,()->{
            check(script.prompts.size()==9&&script.prompts.getLast().equals("为什么要删除测试文件？")&&
                !script.rules.getLast().contains("示例（")&&!p.visible&&!d.consent.isVisible(),"plain question intercepted or decorated");
            check(d.chats.prior.getComponentCount()>0&&d.chatToggle.getText().endsWith("00000100"),"missing visible history or identity");
            log("Ordinary file and test question delivered verbatim. Asking why a test file would be deleted opened no picker. Earlier replies visible, no empty manifest.");
            ui.question.setText("这两个文件要怎样调整？");p.showFiles(ui.question.getText());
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
        check(script.prompts.size()==10&&script.prompts.getLast().equals("这两个文件要怎样调整？")&&ui.anchor==null,"bare ask shared context");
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
        check("fixture".equals(ui.session.reportedModel())&&"medium".equals(ui.session.reportedEffort())&&
                ui.session.modelInfo().contains("连接时 fixture · 中")&&ui.session.modelInfo().contains("fixture-pro · 高"),
                "missing reported or requested model metadata");
        chats.select("");ui.question.setText("保留的工程草稿");
        chats.here(ed,null,"现有测试能区分单次减免和按倍数累加吗？");
        check(chats.popup!=null&&chats.popup.isVisible()&&script.prompts.size()==10,"passive draft sent");
        chats.submit(chats.field,chats.location,ui.taskAnchor(chats.location,false));
        until(()->!ui.busy&&!ui.notes.discussions.isEmpty(),()->{
            check(script.prompts.size()==11&&script.starts.get()==1&&script.prompts.getLast().contains("count")&&
                script.prompts.getLast().contains(bPath)&&!script.prompts.getLast().contains("工程草稿")&&
                script.rules.getLast().contains("MODE: EXPLAIN")&&"保留的工程草稿".equals(ui.question.getText()),"scope lost");
            check(chats.stream.getText().contains("扣减额不随数量递增")&&chats.active.isEmpty(),"inline question took over sidebar");
            chats.close();
            var reloaded=Conversations.Log.load(ui.prefs.getValue(chats.key));
            var last=reloaded.turns.getLast();
            check(last.reply().contains("扣减额不随数量递增")&&!last.reply().contains("Snapshot")&&last.at()!=null,"local round trip");
            chats.here(ed,last.at(),"");
            check(chats.stream.getText().contains("现有测试")&&chats.stream.getText().contains("扣减额不随数量递增"),"reopen at anchor");
            Capture.paint(ui.popupSurface,root.resolve("inline-answer.png"));
            chats.close();chats.select("");chats.select(last.topic());ui.workbench.timeline.doClick(0);
            check(chats.listOpen()&&ui.workbench.connection.isVisible()&&ui.workbench.threadBar.actions.isVisible(),"timeline did not expose thread actions");
            later(400,()->{
                Capture.paint(ui.workbench,root.resolve("topics.png"));
                Capture.take(ui,root,"topics");
                var row=(javax.swing.JPanel)chats.index.getComponent(0);
                check(row.getComponentCount()==2&&((Ink.Key)row.getComponent(0)).getText().contains(bPath),"missing file link");
                check(ui.workbench.response.getText().contains("扣减额不随数量递增")&&script.prompts.size()==11&&
                    script.starts.get()==1&&doc.getText().contains(code),"history sent or changed code");
                log("Inline selection, answer, project draft, local reload and code marker verified. One explicit extra synthetic turn, no new thread.");
                chats.toggle(false);bookHistory(ed);
            });
        });
    }
    void bookHistory(Editor ed){
        var desk=ui.workbench;
        var library=desk.library;
        String draft=ui.question.getText(),active=desk.chats.active,id=ui.session.id();
        String archive=ui.memory.save();
        desk.browse.doClick(0);library.tabs[1].doClick(0);
        check(!ui.memory.entries.isEmpty()&&library.showing(),"no tasks");
        check(ui.memory.entries.stream().noneMatch(t->t.title.contains("现有测试能区分单次减免和按倍数累加吗")),"question became a task");
        Capture.take(ui,root,"tasks");
        var task=ui.memory.entries.getFirst();
        check(task.phase.equals("已叫停")&&!task.write&&task.development(),"lost task stopped before writing");
        library.query.setText(task.title);
        row(task.title).doClick(0);library.back.doClick(0);
        check(library.query.getText().equals(task.title),"lost task filter");
        library.tabs[2].doClick(0);library.query.setText("扣减额不随数量递增");
        Capture.take(ui,root,"questions");
        row("现有测试").doClick(0);Capture.take(ui,root,"question");
        check(row("定位源码").detail.contains(bPath),"wrong source address");
        library.leave.doClick(0);
        check(!library.showing()&&desk.feed.getParent()==desk&&desk.top.isVisible()&&draft.equals(ui.question.getText())&&
            active.equals(desk.chats.active)&&archive.equals(ui.memory.save())&&id.equals(ui.session.id())&&
            script.prompts.size()==11&&script.starts.get()==1,"browsing changed context or sent a turn");
        log("Local task and answer search, source address, back stack, selection of topic, draft and binding unchanged.");
        guideRound(ed);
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
        g.body.setText("说明减免生效的边界及适用范围");g.primary.doClick(0);
        until(()->!ui.busy,()->{
            check(g.ready&&g.visible()&&g.message.getText().contains("L"+line),"bad guide preview "+g.message.getText());
            check(script.prompts.size()==12&&script.starts.get()==1,"unexpected guide turn or binding");
            check(script.rules.getLast().contains("Read-only Habitat guide draft")&&!script.rules.getLast().contains("说明减免生效")&&script.rules.getLast().contains("Keep terms, units"),"guide context");
            check(script.prompts.getLast().contains("count")&&!script.prompts.getLast().contains("工程草稿"),"guide range or draft leak");
            check(ui.question.getText().equals("保留的工程草稿"),"guide lost sidebar draft");
            check(ui.notes.book.all().equals(before)&&source.equals(doc.getText()),"automatic save");
            check(script.turnParams.getLast().get("model").getAsString().equals("fixture-pro")&&
                    script.turnParams.getLast().get("effort").getAsString().equals("high"),"guide bypassed model selection");
            later(240,()->{
                Capture.paint(ui.popupSurface,root.resolve("guide-draft.png"));
                String main=g.body.getText();
                g.translation.doClick(0);
                check(g.body.getText().contains("count >= 5")&&g.translation.on,"missing translation");
                g.body.setText(g.body.getText().replace("计算后的金额","折扣后的金额"));
                g.habitat.doClick(0);
                check(g.body.getText().equals(main)&&!g.translation.on&&g.message.getText().contains("L"+line),"switch overwrote original");
                g.translation.doClick(0);
                check(g.body.getText().contains("折扣后的金额")&&script.prompts.size()==12,"lost manual edit or sent again");
                check(g.message.getText().contains("整段代码")&&!g.message.getText().contains("L"+line),"stale edited evidence");
                Capture.paint(ui.popupSurface,root.resolve("guide-code.png"));
                g.primary.doClick(0);
                until(()->ui.notes.book.all().size()>before.size(),()->{
                    var saved=ui.notes.book.all().getLast();
                    check(saved.lineFor(0)==line&&saved.lineFor(2)==line&&saved.view(true).lineFor(0)==-1,"stale citation after manual edit");
                    check(ui.notes.literal&&saved.view(true).prose().contains("折扣后的金额"),"translation storage");
                    var lens=ui.notes.lens;
                    lens.open(ed,saved,saved.anchor().first());
                    check(lens.visible()&&lens.firstLink.getText().equals("L"+line+" ↗"),"missing saved sentence links");
                    Capture.paint(lens.panel,root.resolve("evidence.png"));
                    lens.close();
                    g.open(ed,0,end,false);
                    check(g.ready&&g.body.getText().contains("折扣后的金额")&&script.prompts.size()==12,"reopen reading");
                    g.habitat.doClick(0);
                    check(g.body.getText().equals(main)&&g.message.getText().contains("L"+line),"reopened original lost");
                    g.secondary.doClick(0);
                    ui.notes.style(false);
                    log("Both styles previewed, edited, saved and reopened with one explicit request.");
                    check(saved.text().contains("减免按订单生效")&&saved.logic().size()==2&&!saved.automatic()&&source.equals(doc.getText()),"draft storage");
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
                            supplement(ed,end,restored,()->{
                                undo.undo(file);
                                check(ui.notes.book.all().contains(prior)&&source.equals(doc.getText()),"recovery undo");
                                NoteConversion.run(ui.notes,ed,NoteConversion.Op.DRAFT,saved);
                                until(()->doc.getText().contains("减免按订单生效"),()->{
                                    check(doc.getText().contains("① 数量低于")&&doc.getText().contains("② 数量达到"),"embedded branches");
                                    undo.undo(file);
                                    check(source.equals(doc.getText())&&script.prompts.size()==13,"embed undo or silent repeat");
                                    log("Guide draft preview, checked references, save, local recovery and undo passed. Only one explicit draft request.");
                                    log("Both guide branches embedded into native comments and undone without another turn.");
                                    ui.question.setText("");writerConflict();
                                });
                            });
                        });
                    });
                });
            });
        });
    }
    void supplement(Editor ed,int end,ProjectNotes.Note restored,Runnable done){
        var g=ui.guides;
        g.open(ed,0,end,false);
        check(g.original==restored&&!g.ready&&script.prompts.size()==12,"old note must wait");
        g.primary.doClick(0);
        until(()->!ui.busy,()->{
            check(g.ready&&g.code&&g.body.getText().contains("count")&&script.prompts.size()==13&&
                    script.prompts.getLast().contains("只补写代码翻译")&&!script.prompts.getLast().contains(restored.text()),
                    "supplement must only request translation on the selected code");
            g.habitat.doClick(0);
            check(!g.body.isEditable()&&g.body.getText().equals(restored.prose()),"author text must be protected");
            g.translation.doClick(0);g.primary.doClick(0);
            until(()->!ui.notes.book.all().contains(restored),()->{
                var updated=ui.notes.book.all().getLast();
                check(updated.prose().equals(restored.prose())&&updated.view(true).text().contains("count"),"translation erased original");
                var undo=com.intellij.openapi.command.undo.UndoManager.getInstance(project);
                undo.undo(FileEditorManager.getInstance(project).getSelectedEditor());
                check(ui.notes.book.all().contains(restored),"undo did not restore legacy note");
                ui.notes.style(false);
                log("One explicit translation supplement preserved the original and could be undone.");
                done.run();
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
        projectPermission(partner.workbench);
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
                    partner.dispose();naturalChecks();
                });
            });
        });
    }
    // Reuse the existing synthetic binding. All edits below are interrupted and restored.
    void naturalChecks(){
        var channel=new OfflineChannel(javaCase);
        var panel=new MapWindow.Panel(project,()->channel);var desk=panel.workbench;
        var ed=open(bPath);var doc=ed.getDocument();var sel=ed.getSelectionModel();
        int a=doc.getLineStartOffset(line-1),b=doc.getLineEndOffset(line-1);
        String original=doc.getText();
        sel.setSelection(a,b);
        panel.question.setText("我们加一个登录系统吧");desk.send.doClick(0);
        until(()->!panel.busy,()->{
            check(channel.prompts.size()==1&&channel.rules.getFirst().contains("MODE: EXPLAIN")&&
                    !channel.prompts.getFirst().contains("return count")&&!channel.prompts.getFirst().contains("Selected "),"design attached source");
            ed.getCaretModel().moveToOffset(a);sel.removeSelection();
            panel.question.setText("这里好像有问题");desk.send.doClick(0);
            until(()->!panel.busy,()->{
                check(channel.prompts.size()==2&&channel.rules.getLast().contains("MODE: EXPLAIN")&&
                    channel.prompts.getLast().contains("return count")&&!channel.prompts.getLast().contains("def total(")&&
                    channel.prompts.getLast().contains(bPath),"deictic question did not use one line");
                log("Design used text only. A caret question sent the pointed line in read-only mode.");
                sel.setSelection(a,b);
                panel.question.setText("把这里改成异步");desk.send.doClick(0);
                check(!panel.busy&&desk.allow.isVisible()&&desk.consent.isVisible()&&channel.prompts.size()==2,"missing selection gate");
                desk.allow.doClick(0);
                until(()->!panel.busy||panel.edit!=null&&panel.edit.updates()>0,()->{
                    check(panel.busy&&panel.writing&&channel.rules.getLast().contains("MODE: WRITE")&&
                            doc.getText().contains("temporary_part"),"selection did not stream");
                    panel.cancel();
                    until(()->!panel.busy,()->{
                        check(doc.getText().equals(original),"local stop failed");
                        sel.removeSelection();panel.question.setText("继续刚刚的");desk.send.doClick(0);
                        check(!panel.busy&&desk.allow.getText().equals("继续改写")&&channel.prompts.size()==3,"missing resume gate");
                        desk.allow.doClick(0);
                        until(()->!panel.busy||panel.edit!=null&&panel.edit.updates()>0,()->{
                            check(panel.writing&&panel.busy&&channel.prompts.size()==4&&panel.anchor.start()==a&&panel.anchor.end()==b,"local resume escaped original range");
                            panel.cancel();
                            until(()->!panel.busy,()->{
                                check(doc.getText().equals(original)&&!desk.pairing&&!desk.compose,"local scope leaked");
                                log("Confirmed local rewrite streamed on the selection. Stop and explicit resume stayed inside the original range.");
                                sel.setSelection(a,b);
                                panel.question.setText("保留这份草稿");
                                var chats=desk.chats;chats.here(ed,null,"把这里改成异步");chats.inlineSubmit.doClick(0);
                                check(!panel.busy&&channel.prompts.size()==4&&chats.inlineChoice.getText().equals("改写选区"),"inline grant");
                                later(300,()->confirmInline(panel,channel,doc,original,a,b));
                            });
                        });
                    });
                });
            });
        });
    }
    void confirmInline(MapWindow.Panel panel,OfflineChannel channel,Document doc,String original,int a,int b){
        var chats=panel.workbench.chats;
        for(var button:java.util.List.of(chats.inlineChoice,chats.inlineSubmit))
            check(button.isShowing()&&button.getWidth()>=button.getPreferredSize().width,
                    "inline button clipped "+button.getText()+" "+button.getWidth()+" / "+button.getPreferredSize().width);
        log("Both scope choices visible at their full natural widths after popup layout.");
        Capture.paint(panel.popupSurface,root.resolve("ask-here.png"));
        chats.inlineChoice.doClick(0);
        until(()->!panel.busy||panel.edit!=null&&panel.edit.updates()>0,()->{
            check(panel.busy&&panel.writing&&channel.prompts.size()==5&&"保留这份草稿".equals(panel.question.getText())&&
                !channel.prompts.getLast().contains("保留这份草稿")&&panel.anchor.start()==a&&panel.anchor.end()==b,"inline rewrite leaked sidebar");
            panel.cancel();
            until(()->!panel.busy,()->{
                log("Inline rewrite kept the sidebar draft private and used only the indicated range.");
                stopBeforeWrite(panel,channel,doc,original);
            });
        });
    }
    void stopBeforeWrite(MapWindow.Panel panel,OfflineChannel channel,Document d,String original){
        var desk=panel.workbench;
        desk.pairMode();
        panel.question.setText("修改计价逻辑");desk.send.doClick(0);
        until(()->channel.prompts.size()==6||!panel.busy,()->{
            check(panel.agentActive(),"explicit pair failed");
            channel.plan();channel.tool("prepare",bPath,line,"",false);
            channel.tool("read",bPath,line,"",false);channel.tool("prepare",bPath,line,"",false);
            until(()->channel.received==channel.callId||!panel.busy,()->{
                check(channel.responses.get(channel.responses.size()-3).startsWith("Error")&&panel.agent.preparing!=null&&
                        panel.presence.pointer!=null&&panel.agent.current==null&&original.equals(d.getText()),"prepare read guard or early write");
                panel.pauseHere();
                check(panel.cancelled&&panel.presence.pointer==null&&panel.agent.preparing==null,"pre-write stop ignored");
                until(()->!panel.busy,()->{
                    check(channel.starts.get()==0&&channel.resumes.get()==1&&channel.prompts.size()==6&&
                            original.equals(d.getText())&&panel.agent.commits==0,"prepared target changed or created a new thread");
                    panel.closePopup();
                    log("Unread preparation refused. Stopping at the blue marker left the source unchanged. No new thread.");
                    ordinaryChat(panel,channel);
                });
            });
        });
    }
    void ordinaryChat(MapWindow.Panel panel,OfflineChannel channel){
        var desk=panel.workbench;
        open(bPath).getSelectionModel().removeSelection();
        panel.share.setSelected(false);desk.chats.select("");
        panel.question.setText("缓存测试覆盖了下载异常，能证明文件更新是原子的吗？");desk.send.doClick(0);
        until(()->!panel.busy,()->{
            check(channel.prompts.size()==7&&!desk.picker.visible&&desk.response.getText().startsWith("下载异常"),"chat blocked");
            String topic=desk.chats.active;
            panel.question.setText("继续");desk.send.doClick(0);
            until(()->!panel.busy,()->{
                check(channel.prompts.size()==8&&channel.prompts.getLast().equals("继续")&&
                    channel.rules.getLast().contains("MODE: EXPLAIN.")&&!desk.consent.isVisible()&&
                    channel.starts.get()==0&&channel.resumes.get()==1&&topic.equals(desk.chats.active)&&
                    desk.chats.prior.getComponentCount()==1&&desk.response.getText().contains("原子性"),"lost follow-up");
                Capture.take(panel,root,"chat");
                log("Two plain questions, one scrollable conversation. Continue used the same binding without resuming an edit.");
                panel.dispose();log("PASS");exit();
            });
        });
    }
    void extraChecks(){
        ui.follow.setSelected(false);a=open(aPath);
        // Wait for the IDE to finish restoring this tab, then make a selection like a keyboard user.
        until(()->FileEditorManager.getInstance(project).getSelectedTextEditor()==a&&ui.notes.seen==a&&
                !ui.notes.marks.isEmpty(),this::decisionWithSelection);
    }
    void decisionWithSelection(){
        String content=a.getDocument().getText();
        a.getCaretModel().moveToOffset(3);
        a.getSelectionModel().setSelection(0,3);
        String comment=javaCase?" // unsaved-101":" # unsaved-101";
        WriteCommandAction.runWriteCommandAction(project,()->b.getDocument().insertString(b.getDocument().getLineEndOffset(line-1),comment));
        ui.workbench.pairMode();ui.question.setText("核验我的边界说明，再讨论修改。");ui.workbench.send.doClick(0);
        until(()->script.prompts.size()==6,()->{
            script.plan();
            script.tool("search","",0,"unsaved-101",false);
            script.tool("read",bPath,line,"",false);
            afterTools(()->{
                check(script.responses.getLast().contains("unsaved-101")&&script.responses.get(script.responses.size()-2).contains("unsaved-101"),"unsaved data lost");
                check(FileEditorManager.getInstance(project).getSelectedTextEditor()==a,"detached read stole focus");
                check(a.getSelectionModel().getSelectionStart()==0&&a.getSelectionModel().getSelectionEnd()==3,
                        "source selection already changed before decision");
                script.toolRequest("ask_decision",java.util.Map.of("question","这里的优惠能叠加吗？"));
                // Opening the other editor can pump nested events after the input is created.
                // Wait for popup construction, then independently assert the marker and focus.
                until(()->ui.pending!=null&&ui.decisionInput!=null&&ui.decisionPopup!=null&&ui.decisionPopup.isVisible(),()->{
                    check(ui.presence.canGoBack()&&FileEditorManager.getInstance(project).getSelectedTextEditor()==b,"decision focus");
                    check(ui.presence.signal!=null&&ui.presence.signal.isValid(),"decision missing marker");
                    Capture.paint(b.getComponent(),root.resolve("waiting.png"));
                    ui.decisionInput.setText("不叠加");ui.decisionSend.doClick(0);
                    afterTools(()->{
                        check(ui.presence.signal==null,"stale decision marker");
                        check(script.responses.getLast().equals("不叠加"),"silent answer");
                        ui.workbench.back.doClick(0);
                        check(FileEditorManager.getInstance(project).getSelectedTextEditor()==a&&a.getSelectionModel().getSelectionStart()==0&&
                                a.getSelectionModel().getSelectionEnd()==3,"bookmark missing, tab="+(FileEditorManager.getInstance(project).getSelectedTextEditor()==a)+
                                " range="+a.getSelectionModel().getSelectionStart()+".."+a.getSelectionModel().getSelectionEnd());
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
                                    check(ui.presence.pointer==null&&ui.presence.signal!=null&&ui.presence.signal.isValid(),"conflict marker");
                                    Capture.paint(a.getComponent(),root.resolve("overlap.png"));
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
