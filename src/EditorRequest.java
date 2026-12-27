package habitat;

import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.application.ApplicationManager;
import java.util.concurrent.CancellationException;
import java.util.function.*;
import javax.swing.*;

/** One explicit read-only request from an editor popup. All UI callbacks run on the EDT. */
final class EditorRequest implements Session.Events {
    private final NoteLayer layer;
    private final Session session;
    private final Runnable remember;
    private final boolean draft;
    private final BooleanSupplier current;
    private final Consumer<String> progress;
    private final BiConsumer<String,String> finish;
    private final StringBuilder answer=new StringBuilder();
    private final Timer timer;
    private volatile boolean stopped;
    private boolean dirty;

    EditorRequest(NoteLayer layer,boolean draft,BooleanSupplier current,Consumer<String> progress,BiConsumer<String,String> finish){
        this.layer=layer;this.draft=draft;this.current=current;this.progress=progress;this.finish=finish;
        session=layer.connection();remember=GuideActions.binding(layer,session);
        timer=new Timer(85,e->{
            if(cancelled()||!current.getAsBoolean()){stop();return;}
            String update=poll();
            if(update!=null)progress.accept(update);
        });
    }
    @Override public void bound(){remember.run();}
    @Override public boolean guideDraft(){return draft;}
    @Override public boolean cancelled(){return stopped||layer.dead||layer.project.isDisposed();}
    @Override public synchronized void newItem(){answer.setLength(0);dirty=true;}
    @Override public synchronized void finalItem(String value){newItem();text(value);}
    @Override public synchronized void text(String delta){
        if(answer.length()+delta.length()>32000)throw new IllegalArgumentException(Lang.t("说明内容过长"));
        answer.append(delta);dirty=true;
    }
    private synchronized String poll(){if(!dirty)return null;dirty=false;return answer.toString();}
    void stop(){
        timer.stop();stopped=true;
        session.stop(this);
    }
    void start(String path,String prompt){
        if(layer.requestBusy()||layer.filling||cancelled()||!current.getAsBoolean()){
            finish.accept("",Lang.t("代码或说明已改变，请重新选择"));return;
        }
        layer.active=this;timer.start();
        Thread.startVirtualThread(()->{
            String error=null;
            try{
                ProjectFiles.safePath(layer.root,path);
                session.prepare(this);
                // A selection may change while the local CLI is starting up.
                if(cancelled())throw new CancellationException();
                ApplicationManager.getApplication().invokeAndWait(()->{
                    if(cancelled()||!current.getAsBoolean()||!TrustedProjects.isProjectTrusted(layer.project))stopped=true;
                });
                if(cancelled())throw new CancellationException();
                ProjectFiles.safePath(layer.root,path);
                if(!"completed".equals(session.run(prompt,this))||cancelled())throw new CancellationException();
                if(answer.toString().isBlank())throw new IllegalArgumentException(Lang.EN?"No answer received.":"未收到答复。");
            }catch(CancellationException ex){stopped=true;session.invalidateCheck();}
            catch(Exception ex){session.invalidateCheck();error=GuideActions.message(ex);}
            String problem=error;
            SwingUtilities.invokeLater(()->{
                timer.stop();
                if(layer.active!=this)return;
                layer.active=null;
                if(layer.dead||layer.project.isDisposed())return;
                String issue=!current.getAsBoolean()?Lang.t("代码或说明已改变，请重新选择"):
                        stopped?Lang.t("已停止"):problem;
                finish.accept(issue==null?answer.toString():"",issue);
            });
        });
    }
}
