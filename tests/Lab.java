package habitat;
import java.nio.file.*;
import java.util.*;
import javax.swing.*;
import com.intellij.openapi.project.*;
import com.intellij.openapi.application.*;
import com.intellij.openapi.wm.*;
import com.intellij.openapi.editor.*;
import com.intellij.openapi.fileEditor.*;
import com.intellij.openapi.vfs.*;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.startup.ProjectActivity;
import kotlin.Unit;
import kotlin.coroutines.Continuation;

/** Test-only extension, included only by Lab.ps1 in a disposable IDE installation. */
public final class Lab implements ProjectActivity, DumbAware {
    Path root;
    boolean javaCase;
    String aName="main.py",bName="price.py";
    Project project;
    Editor main,price;
    MapWindow.Panel ui;
    String original,id;
    long started;
    int clarificationCount;
    void log(String line){
        try{Files.writeString(root.resolve("events.txt"),System.currentTimeMillis()-started+"ms "+line+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);}
        catch(Exception e){throw new RuntimeException(e);}
    }
    public Object execute(Project p,Continuation<? super Unit> c){
        if(!Boolean.getBoolean("habitatLiveCodex"))return Unit.INSTANCE;
        String path=System.getProperty("habitat.lab");
        if(path==null||!path.concat("/sample").equals(p.getBasePath()))return Unit.INSTANCE;
        javaCase="java".equals(System.getProperty("habitat.sample"));
        if(javaCase){aName="Main.java";bName="Price.java";}
        root=Path.of(path);project=p;started=System.currentTimeMillis();log("project loaded");
        later(2500,()->{
            Capture.theme(javaCase);
            ToolWindow tw=ToolWindowManager.getInstance(p).getToolWindow("Habitat");
            check(tw!=null,"tool window missing");
            tw.show(()->later(600,()->{
                ui=(MapWindow.Panel)tw.getContentManager().getContent(0).getComponent();
                price=open(bName);main=open(aName);
                original=price.getDocument().getText();
                if(javaCase){
                    check(original.strip().equals("class Price {\n    static int total(int count) {\n        return count * 7;\n    }\n}"),"java fixture");
                    check(main.getDocument().getText().strip().equals("class Main {\n    public static void main(String[] args) {\n        System.out.println(Price.total(3));\n    }\n}"),"java main fixture");
                }else{
                check(original.strip().equals("def total(count):\n    return count * 7"),"fixture changed");
                check(main.getDocument().getText().strip().equals("from price import total\nprint(total(3))"),"fixture changed");
                }
                ui.share.setSelected(true);
                ui.question.setText("为什么买三件是这个价格？数字结果是多少？请说明计算规则。");
                check(com.intellij.openapi.actionSystem.ActionManager.getInstance().getAction("Habitat.AskHere") instanceof MapWindow.AskHere,"missing editor action");
                // Let the first-run Project View activation finish before exercising an editor action.
                later(3400,()->{
                IdeFocusManager.getInstance(project).requestFocus(main.getContentComponent(),true);
                later(1100,()->{
                var win=SwingUtilities.getWindowAncestor(ui);
                log("editor ready="+main.getContentComponent().isFocusOwner()+" visible="+ui.question.isShowing()+" active="+win.isActive());
                select(main,javaCase?2:1);
                String selected=main.getSelectionModel().getSelectedText();
                check(selected!=null&&selected.contains("total(3)"),"fixture selection before action");
                MapWindow.AskHere.show(project);
                waitForFocus(40,()->{
                log("input focus="+ui.question.isFocusOwner()+" theme="+com.intellij.ui.JBColor.isBright()+" visible="+ui.question.isShowing()+" active="+win.isActive()+" tool="+tw.isActive()+" indexing="+DumbService.isDumb(project));
                check(ui.question.isShowing(),"composer hidden during indexing");
                if(win.isActive())check(ui.question.isFocusOwner()&&ui.workbench.box.focused,"input not focused in active frame");
                else log("background IDE, OS focus check skipped");
                check(!ui.busy&&selected.equals(main.getSelectionModel().getSelectedText()),"entry selection changed or sent prematurely");
                Capture.take(ui,root,"start");
                ui.workbench.send.doClick(0);
                check(ui.busy,"ask did not start "+ui.state.getText());
                log("asked from "+aName+" selection");
                waitFor(this::answered);});});});
            }));
        });
        return Unit.INSTANCE;
    }
    void check(boolean b,String error){if(!b)throw new AssertionError(error);}
    void later(int delay,Runnable r){
        javax.swing.Timer t=new javax.swing.Timer(delay,e->ApplicationManager.getApplication().invokeLater(()->{
            try{r.run();}
            catch(Throwable ex){
                log("FAIL "+ex+" "+Arrays.toString(ex.getStackTrace()).substring(0,Math.min(500,Arrays.toString(ex.getStackTrace()).length())));
                exit();
            }
        }));
        t.setRepeats(false);t.start();
    }
    void waitForFocus(int tries,Runnable next){
        later(200,()->{
            if(tries>0&&!ui.question.isFocusOwner())waitForFocus(tries-1,next);
            else next.run();
        });
    }
    void waitFor(Runnable next){
        later(160,()->{check(ui.pending==null,"unplanned decision: "+ui.decisionQuestion);if(ui.busy)waitFor(next);else next.run();});
    }
    Editor open(String name){
        var vf=LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root.resolve("sample").resolve(name));
        return ((TextEditor)FileEditorManager.getInstance(project).openFile(vf,false)[0]).getEditor();
    }
    void select(Editor ed,int line){
        var d=ed.getDocument();
        ed.getSelectionModel().setSelection(d.getLineStartOffset(line),ed==main?d.getLineEndOffset(line):d.getTextLength());
    }
    void answered(){
        log("answer "+ui.state.getText()+" "+ui.trail+" chunks="+ui.streamed+" follow="+ui.follow.isSelected()+" highlight="+ui.presence.marked()+" inlay="+(ui.presence.note!=null));
        check(ui.answer.getText().contains("21") && ui.trail.size()>=2,ui.answer.getText());
        check(ui.presence.marked()&&ui.presence.note!=null,"missing editor decorations");
        check(ui.trail.toString().contains(bName)&&ui.trail.toString().contains(aName),"not cross file");
        Capture.take(ui,root,"answer");
        id=ui.session.id();
        check(id!=null&&id.equals(ui.prefs.getValue(ui.binding)),"persistence");
        ui.follow.setSelected(false);
        open(aName);
        select(main,javaCase?2:1);
        ui.question.setText("请先调用 ask_decision 问我是否继续核对单价，等我回答后再读相关源码，告诉我单价。");
        ui.ask.doClick(0);
        check(ui.anchor!=null&&ui.anchor.editor()==main&&ui.anchor.valid(),"decision fixture has no source location");
        open(bName);select(price,javaCase?2:1);
        waitQuestion();
    }
    void waitQuestion(){
        later(120,()->{
            if(ui.pending==null){check(ui.busy,"question not asked "+ui.state.getText());waitQuestion();return;}
            check(ui.decisionPopup!=null && ui.decisionPopup.isVisible(),"missing native decision popup");
            check(ui.presence.canGoBack(),"return missing");
            check(FileEditorManager.getInstance(project).getSelectedTextEditor()==main,"question should return to anchor");
            log("native question visible with return bookmark");
            Capture.take(ui,root,"decision");
            ui.decisionInput.setText("继续核对，保留单价。");ui.decisionSend.doClick(0);
            waitFor(this::detached);
        });
    }
    void detached(){
        log("free read "+ui.trail+" follow="+ui.follow.isSelected());
        check(FileEditorManager.getInstance(project).getSelectedTextEditor()==main,"follow stole editor");
        check(ui.presence.goBack(),"failed to return to original location");
        check(FileEditorManager.getInstance(project).getSelectedTextEditor()==price&&price.getSelectionModel().hasSelection(),"file/selection not restored");
        log("restored pre-question file and selection");
        ui.back.doClick(0);
        check(ui.follow.isSelected() && ui.presence.marked(),"return to Codex");
        open(bName);select(price,0);
        ui.question.setText(javaCase?"修改这个 Java 类里的逻辑，五件起打九折，返回类型仍是 int。每一步都写详细注释。":"把整个函数改成五件起打九折。写清每一步并加入详细注释。");
        ui.workbench.mode(true);ui.workbench.send.doClick(0);
        check(ui.busy,"write did not start "+ui.state.getText());
        waitFirst();
    }
    void waitFirst(){
        later(10,()->{
            if(ui.pending!=null){
                // Fixture-only business rule: count * 7, integer total, discard any fractional part.
                check(clarificationCount++==0,"additional decision needed");
                log("extra fixture decision: "+ui.decisionQuestion);
                Capture.paint(ui.popupSurface,root.resolve("extra.png"));
                ui.decisionInput.setText("单价仍为 7，满 5 件整单九折，有小数时向下取整。按此规则继续。");
                ui.decisionSend.doClick(0);
            }
            // A document update may precede inlay layout while the IDE is opening a file.
            if(ui.busy&&(ui.edit.updates()==0||!ui.state.getText().endsWith("撰写中")||ui.presence.pointer==null||
                ui.presence.pointer.getOffset()!=ui.edit.offset())){waitFirst();return;}
            log("stop at updates="+ui.edit.updates()+" pointer="+(ui.presence.pointer!=null)+" busy="+ui.busy);
            check(ui.busy&&ui.edit.updates()>0,"no live update "+ui.state.getText());
            check(!original.equals(price.getDocument().getText())&&ui.presence.pointer!=null,"streaming not visible");
            check(ui.presence.diagram!=null && ui.presence.diagram.isValid(),"no plan inlay");
            log("live plan and inline cursor verified");
            Capture.paint(price.getComponent(),root.resolve("writing.png"));
            var box=ui.presence.pointer.getBounds();
            check(box!=null,"no pointer bounds");
            var view=price.getScrollingModel().getVisibleArea();
            check(view.intersects(box),"cursor not in view "+box+" "+view);
            var visible=box.intersection(view);
            log("cursor visible="+visible.width+"/"+box.width);
            var component=price.getContentComponent();
            for(int type:new int[]{java.awt.event.MouseEvent.MOUSE_PRESSED,java.awt.event.MouseEvent.MOUSE_RELEASED}){
                component.dispatchEvent(new java.awt.event.MouseEvent(component,type,System.currentTimeMillis(),0,
                        visible.x+visible.width/2,visible.y+visible.height/2,1,false,java.awt.event.MouseEvent.BUTTON1));
            }
            log("dispatched mouse press and release at native inline bounds");
            check(ui.pausePopup!=null,"inline stop state="+ui.state.getText()+" cancelled="+ui.cancelled+" pointer="+box+" view="+view);
            waitFor(this::resume);
        });
    }
    void resume(){
        check(original.equals(price.getDocument().getText()),"cancel recovery");
        log("cancel restored; changing requirement");
        check(ui.pausePopup.isVisible(),"stop popup is not visible");
        Capture.take(ui,root,"pause");
        ui.revision.setText(javaCase?"改变主意，满五件整单减两元，不要九折。重写被选中的整个 Java 类 Price，保留 static int total(int count) 和单价，使用 if，不要注释。":"改变主意，不打折了。请把整个 Python 函数改为买满五件整单减两元。保留 total(count) 和单价，用 if 语句，不要注释。");
        ui.rewrite.doClick(0);check(ui.busy,"resubmit");waitFor(this::verify);
    }
    void verify(){
        String code=price.getDocument().getText();
        log("write "+ui.state.getText()+" chunks="+ui.streamed+" updates="+ui.edit.updates());
        check(ui.edit.updates()>1&&code.contains("5")&&code.contains("2")&&!code.contains("<<<")&&ui.undo.isEnabled(),"write failed "+ui.answer.getText());
        check(id.equals(ui.session.id()),"thread changed");
        try{Files.writeString(root.resolve("candidate.txt"),code);}catch(Exception e){throw new RuntimeException(e);}
        check(ui.memory.last().phase.equals("待核验")&&ui.memory.last().target!=null,"task state after write");
        ui.undo.doClick(0);check(original.equals(price.getDocument().getText()),"restore");
        check(ui.memory.last().phase.equals("已还原")&&ui.prefs.getValue(ui.binding+".map")!=null,"missing local diary or graph");
        log("project thread retained; one-step restore OK; pending review -> reverted");
        if(javaCase){endMap();return;}
        var d=price.getDocument();
        var a=new LiveEdit(project,price,d.getLineStartOffset(1),d.getLineEndOffset(1));
        a.feed("<<<CODE>>>    return 11");
        WriteCommandAction.runWriteCommandAction(project,()->d.insertString(0,"# user\n"));
        a.feed("1<<<END>>>");a.finish(true);
        check(a.restore()&&d.getText().equals("# user\n"+original),"unrelated concurrent edit lost");
        a.dispose();log("outside edit retained");
        var b=new LiveEdit(project,price,d.getLineStartOffset(2),d.getLineEndOffset(2));
        b.feed("<<<CODE>>>    return 30");
        WriteCommandAction.runWriteCommandAction(project,()->d.replaceString(b.offset()-2,b.offset(),"60"));
        b.feed("0<<<END>>>");b.finish(true);
        check(b.conflict()&&!b.restore()&&d.getText().contains("return 60")&&b.candidate().endsWith("300"),"conflict");
        b.dispose();log("inside edit retained and candidate retained");
        WriteCommandAction.runWriteCommandAction(project,()->d.setText(original));
        endMap();
    }
    void endMap(){
        Capture.atlas(ui,root);
        later(900,()->{
            var a=ui.workbench.atlas;
            check(FileEditorManager.getInstance(project).getSelectedTextEditor()==main,"map navigation "+a.message);
            a.sync();
            var node=a.data.nodes.getFirst();
            check(a.matches(node),"reverse mapping");
            select(main,javaCase?2:1);
            if(!javaCase){
                check(Files.notExists(root.resolve("sample/.habitat/atlas.json")),"viewing created a shared file");
                log("map tab, source jump, reverse mapping and local draft OK");
                log("PASS");exit();return;
            }
            a.bind(node);
            check(!node.anchors.getFirst().digest().isEmpty(),"manual binding");
            later(650,()->{
                check(a.message.startsWith("已保存"),"map save "+a.message);
                log("map tab, source jump, reverse mapping and saved selection OK");
                log("PASS");exit();
            });
        });
    }
    void exit(){
        laterExit();
    }
    void laterExit(){
        ApplicationManager.getApplication().invokeLater(()->ApplicationManager.getApplication().exit(true,true,false));
    }
}




