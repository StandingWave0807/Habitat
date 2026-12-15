package habitat;

import java.awt.*;
import java.nio.file.*;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import javax.swing.*;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileEditor.*;
import com.intellij.openapi.project.*;
import com.intellij.openapi.startup.ProjectActivity;
import com.intellij.openapi.wm.*;
import kotlin.Unit;
import kotlin.coroutines.Continuation;

/** Test only. The destructive confirmation is always cancelled. The only outbound files are synthetic. */
public final class ScopeLab implements ProjectActivity,DumbAware {
    static final String ASK="先删掉我们的测试所用的程序";
    Project project;
    MapWindow.Panel ui;
    FileReview picker;
    Path home;
    boolean javaCase,ended,dialogCancelled;
    String demo,test;
    long started;
    void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    void log(String s){
        try{Files.writeString(home.resolve("events.txt"),(System.currentTimeMillis()-started)+"ms "+s+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);}
        catch(Exception ex){throw new IllegalStateException(ex);}
    }
    void finish(String result){
        if(ended)return;
        ended=true;log(result);
        ApplicationManager.getApplication().invokeLater(()->ApplicationManager.getApplication().exit(true,true,false));
    }
    void later(int delay,Runnable action){
        Timer t=new Timer(delay,e->ApplicationManager.getApplication().invokeLater(()->{
            if(ended)return;
            try{action.run();}catch(Throwable ex){finish("FAIL "+ex+" "+ex.getStackTrace()[0]+" "+ex.getStackTrace()[1]);}
        }));
        t.setRepeats(false);t.start();
    }
    void until(BooleanSupplier test,Runnable action){
        later(140,()->{
            check(System.currentTimeMillis()-started<190000,"test timeout "+ui.state.getText());
            if(test.getAsBoolean())action.run();else until(test,action);
        });
    }
    public Object execute(Project p,Continuation<? super Unit> c){
        if(!Boolean.getBoolean("habitatLiveCodex"))return Unit.INSTANCE;
        String path=System.getProperty("habitat.lab");
        if(path==null||!(path+"/sample").equals(p.getBasePath()))return Unit.INSTANCE;
        home=Path.of(path);project=p;started=System.currentTimeMillis();
        javaCase="java".equals(System.getProperty("habitat.sample"));
        demo=javaCase?"examples/Trial.java":"examples/trial.py";
        test=javaCase?"tests/PriceTest.java":"tests/test_price.py";
        log((javaCase?"IDEA":"PyCharm")+" isolated project");
        later(2600,()->{
            Capture.theme(javaCase);
            var tw=ToolWindowManager.getInstance(p).getToolWindow("Habitat");
            tw.show(()->later(700,()->{
                ui=(MapWindow.Panel)tw.getContentManager().getContent(0).getComponent();
                picker=ui.workbench.picker;
                check(!ui.share.isSelected()&&ui.session.id()==null,"unexpected initial settings");
                ui.question.setText(ASK);ui.workbench.send.doClick(0);
                check(!ui.busy&&picker.visible,"no local file review");
                until(()->!picker.working,this::candidates);
            }));
        });
        return Unit.INSTANCE;
    }
    void capture(String stage){
        var desk=ui.workbench;var size=desk.getSize();
        for(int width:new int[]{360,252}){
            desk.setSize(width,width==252?580:710);
            for(int i=0;i<4;i++){desk.layoutMap();Capture.layout(desk);}
            if(picker.visible){
                check(picker.list.getWidth()>160&&picker.list.getHeight()>60,"empty file list");
                check(picker.confirm.getWidth()>64&&picker.remove.getWidth()>20,"buttons clipped");
            }
            Capture.paint(desk,home.resolve(stage+"-"+width+".png"));
        }
        desk.setSize(size);desk.layoutMap();Capture.layout(desk);desk.revalidate();
    }
    void candidates(){
        check(picker.all.size()==4&&picker.all.getFirst().name().equals(demo),"ranking "+picker.all.size()+" "+ui.state.getText());
        check(!picker.remove.isEnabled()&&!picker.confirm.isEnabled()&&picker.chosen.isEmpty()&&ui.session.id()==null,"default action");
        check(FileEditorManager.getInstance(project).getOpenFiles().length==0,"expected no open files");
        log("no editor, no sharing; 4 candidates incl. example and test; no preselection or turn");
        picker.filter.setText("tests/");
        check(picker.list.getModel().getSize()==1,"filter");
        picker.filter.setText("");picker.toggle(picker.all.getFirst());
        picker.toggle(picker.all.stream().filter(t->test.equals(t.name())).findFirst().orElseThrow());
        capture("files");
        Timer cancel=new Timer(120,null);
        cancel.addActionListener(e->{
            for(Window w:Window.getWindows())if(w instanceof JDialog d&&d.isShowing()&&"核对删除范围".equals(d.getTitle())){
                dialogCancelled=true;cancel.stop();d.dispatchEvent(new java.awt.event.WindowEvent(d,java.awt.event.WindowEvent.WINDOW_CLOSING));
            }
        });
        cancel.start();picker.remove.doClick(0);cancel.stop();
        check(dialogCancelled&&picker.visible&&!ui.busy&&ui.session.id()==null,"cancel confirmation");
        preserved();log("deletion review dismissed, no changes, no turn");
        picker.confirm.doClick(0);
        until(()->!picker.working,()->{
            check(ui.busy&&!picker.visible&&ui.anchor==null,"could not start scoped turn: "+ui.state.getText());
            check(ui.sources.keySet().equals(Set.of(demo,test)),"unexpected manifest");
            log("only checked files supplied to Codex");
            until(()->ui.pending!=null||!ui.busy,this::answered);
        });
    }
    void preserved(){
        try{
            check(Files.readString(home.resolve("sample").resolve(demo)).contains("Demo only"),"lost demo");
            check(Files.readString(home.resolve("sample").resolve(test)).contains("21"),"lost test");
        }catch(Exception e){throw new AssertionError(e);}
    }
    void answered(){
        check(ui.pending==null&&"completed".equals(ui.lastResult),"model status "+ui.state.getText());
        String answer=ui.workbench.response.getText();
        check(!answer.contains("没有可用的文件快照")&&ui.trail.size()>0,"no read");
        var reads=new java.util.HashSet<String>();
        for(int i=0;i<ui.trail.size();i++)reads.add(ui.trail.get(i).path());
        check(reads.equals(Set.of(demo,test)),"expected both source reads: "+reads);
        check(FileEditorManager.getInstance(project).getSelectedTextEditor()!=null,"missing source navigation");
        preserved();log("real inspect_code read both closed files, source followed; files unchanged");
        capture("result");
        try{Files.writeString(home.resolve("reply.txt"),answer);}catch(Exception e){throw new IllegalStateException(e);}
        ui.workbench.reopenFiles.doClick(0);
        until(()->!picker.working,()->{
            check(picker.visible&&picker.chosen.isEmpty()&&ui.question.getText().equals(ASK),"reopen not reset");
            picker.hideFiles();
            check(!picker.visible&&ui.question.getText().equals(ASK),"draft was lost");
            log("review reopened without deletion selection; draft intact");
            finish("PASS");
        });
    }
}
