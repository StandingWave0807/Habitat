package habitat;
import java.nio.file.*;
import com.intellij.openapi.project.*;
import com.intellij.openapi.application.*;
import com.intellij.openapi.wm.*;
import com.intellij.openapi.startup.ProjectActivity;
import com.intellij.openapi.fileEditor.FileEditorManager;
import javax.swing.Timer;
import kotlin.Unit;
import kotlin.coroutines.Continuation;

/** Loaded only by the isolated second launch. No source snapshots are sent. */
public final class Reopen implements ProjectActivity, DumbAware {
    Path dir;
    MapWindow.Panel panel;
    String old;
    void log(String s){
        try{Files.writeString(dir.resolve("reopen.txt"),s+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);}
        catch(Exception ex){throw new RuntimeException(ex);}
    }
    void later(int delay,Runnable r){
        Timer timer=new Timer(delay,ev->ApplicationManager.getApplication().invokeLater(()->{
            try{r.run();}catch(Throwable ex){log("FAIL "+ex.getClass()+" "+ex.getMessage());exit();}
        }));
        timer.setRepeats(false);timer.start();
    }
    void exit(){ApplicationManager.getApplication().invokeLater(()->ApplicationManager.getApplication().exit(true,true,false));}
    public Object execute(Project p,Continuation<? super Unit> c){
        if(!Boolean.getBoolean("habitatLiveCodex"))return Unit.INSTANCE;
        String path=System.getProperty("habitat.lab");
        if(path==null||!path.concat("/sample").equals(p.getBasePath()))return Unit.INSTANCE;
        dir=Path.of(path);
        log("project reopened");
        later(2500,()->{
            var tw=ToolWindowManager.getInstance(p).getToolWindow("Habitat");
            tw.show(()->later(1250,()->{
                panel=(MapWindow.Panel)tw.getContentManager().getContent(0).getComponent();
                old=panel.session.id();
                if(old==null||old.isBlank())throw new AssertionError();
                var memory=panel.memory;
                var task=memory.last();
                var map=panel.workbench.atlas;
                boolean local=!Files.exists(dir.resolve("sample/.habitat/atlas.json"));
                if(!map.ready||map.data.local!=local||memory.entries.size()<4||task==null||task.target==null||
                   !"已还原".equals(task.phase)||!task.title.contains("减两元")||
                   map.data.nodes.stream().noneMatch(n->memory.forNode(n)==task)||
                   memory.entries.stream().noneMatch(t->"已叫停".equals(t.phase)))throw new AssertionError("task restore");
                if(!local&&map.data.nodes.getFirst().anchors.getFirst().digest().isBlank())throw new AssertionError("lost manual edit");
                log("restored "+(local?"local draft":"shared map")+" and "+memory.entries.size()+" tasks incl. stopped and restored, with source link");
                Capture.take(panel,dir,"resume");
                panel.workbench.recall(task);
                later(1200,()->{
                var ed=FileEditorManager.getInstance(p).getSelectedTextEditor();
                if(ed==null||!ed.getSelectionModel().hasSelection()||panel.busy||
                   !ed.getSelectionModel().getSelectedText().contains("return count * 7")||
                   !panel.question.getText().contains(task.title))throw new AssertionError("task navigation "+map.message);
                log("last task restored selection and draft; no auto-send");
                ed.getSelectionModel().removeSelection();
                panel.share.setSelected(false);
                panel.question.setText("上次我改口后最终约定的优惠是什么？请只凭之前的对话，用阿拉伯数字写出满几件减多少元，和六件的最终总价。");
                panel.ask.doClick(0);
                if(!panel.busy||panel.anchor!=null)throw new AssertionError();
                log("saved binding found; asking without files or selection");
                check();
                });
            }));
        });
        return Unit.INSTANCE;
    }
    void check(){
        if(panel.busy){later(150,this::check);return;}
        var a=panel.answer.getText().split("\n\n",2)[1];
        var same=old.equals(panel.session.id());
        log("sameId="+same+" status="+panel.lastResult+" recall="+a.strip());
        log(same&&a.contains("5")&&a.contains("2")&&a.contains("40")?"PASS":"FAIL");
        exit();
    }
}
