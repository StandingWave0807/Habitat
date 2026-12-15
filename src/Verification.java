package habitat;

import com.intellij.execution.*;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.process.*;
import com.intellij.execution.runners.*;
import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.editor.event.*;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.*;
import com.intellij.util.messages.MessageBusConnection;
import org.jdom.Element;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** One explicit IDE run configuration grant, consumed by one turn. No command, path or arguments from the model. */
final class Verification {
    static final int LIMIT=4;
    record Grant(RunnerAndConfigurationSettings settings,String name,String fingerprint){
        @SuppressWarnings("deprecation") // The 262 SDK still exposes task-specific configuration via this method.
        static Grant selected(Project project)throws IOException{
            if(project.isDisposed()||!TrustedProjects.isProjectTrusted(project))throw new IOException("请先打开可信工程");
            var selected=RunManager.getInstance(project).getSelectedConfiguration();
            if(selected==null)throw new IOException("先在 IDE 顶栏选一个测试配置");
            var config=selected.getConfiguration();
            if(!ExecutionTargetManager.getActiveTarget(project).getId().equals(DefaultExecutionTarget.INSTANCE.getId())
                    ||config.getType().getId().toLowerCase(java.util.Locale.ROOT).contains("compound"))
                throw new IOException("请选择单个本地运行配置");
            var xml=new Element("profile");
            config.writeExternal(xml);
            for(var task:config.getBeforeRunTasks()){
                var child=new Element("task").setAttribute("id",task.getProviderId().toString());
                task.writeExternal(child);xml.addContent(child);
            }
            return new Grant(selected,selected.getName(),AtlasData.digest(JDOMUtil.writeElement(xml)));
        }
        void recheck(Project p)throws IOException{
            var active=selected(p);
            if(settings!=active.settings||!name.equals(active.name)||!fingerprint.equals(active.fingerprint))
                throw new IOException("运行配置已更改，本轮不再执行");
        }
    }
    record Result(int exit,String text,boolean stale){
        String summary(){return (stale?"结果已过期":exit==0?"运行通过":"运行失败")+" · 退出码 "+exit;}
    }
    static final class Tail {
        final StringBuilder data=new StringBuilder();
        synchronized void add(String text){
            data.append(text,Math.max(0,text.length()-8192),text.length());
            if(data.length()>8192)data.delete(0,data.length()-8192);
        }
        synchronized String report(String root){
            String value=data.toString().replaceAll("\\x1b\\[[0-9;]*[a-zA-Z]","")
                    .replace(root,"<project>").replace(root.replace('/','\\'),"<project>")
                    .replace(System.getProperty("user.home"),"~")
                    .replaceAll("(?im)^.*(?:password|secret|api[_-]?key|token\\s*[:=]|authorization:|bearer |sk-[a-zA-Z0-9_-]{12,}).*$","[已隐藏]")
                    .replaceAll("[\\p{Cntrl}&&[^\n\t]]","").strip();
            return value.length()<=4000?value:"…\n"+value.substring(value.length()-3998);
        }
    }
    final ProjectBridge bridge;
    final Grant grant;
    final Project project;
    final Disposable life=Disposer.newDisposable();
    int attempts;
    volatile long revision;
    long verifiedRevision=-1;
    Result last;
    volatile Run active;
    boolean closed;
    Verification(ProjectBridge bridge,Grant grant){
        this.bridge=bridge;this.grant=grant;project=bridge.ui.project;
        if(grant!=null)EditorFactory.getInstance().getEventMulticaster().addDocumentListener(new DocumentListener(){
            @Override public void documentChanged(DocumentEvent event){
                var vf=FileDocumentManager.getInstance().getFile(event.getDocument());
                String base=project.getBasePath();
                if(vf!=null&&base!=null&&vf.getPath().startsWith(base+"/")&&
                        ProjectFiles.accepted(vf.getPath().substring(base.length()+1)))revision++;
            }
        },life);
    }
    boolean passed(){return last!=null&&last.exit()==0&&!last.stale()&&revision==verifiedRevision;}
    String request()throws Exception{
        if(grant==null)throw new IOException("本轮未授权运行配置。可调用 check 做语法检查。");
        Run run=bridge.edt(()->{
            if(closed||active!=null||attempts>=LIMIT)throw new IOException("本轮不可再启动验证");
            if(bridge.conflict||bridge.current!=null)throw new IOException("当前写入尚未完成");
            grant.recheck(project);
            var manager=FileDocumentManager.getInstance();
            for(var d:bridge.modified.values()){
                if(manager.isDocumentUnsaved(d))manager.saveDocument(d);
                if(manager.isDocumentUnsaved(d))throw new IOException("存在未保存的改动，未启动");
            }
            bridge.requireLive();grant.recheck(project);
            last=null;verifiedRevision=-1;attempts++;
            var r=new Run();
            String msg="正在运行 · "+grant.name();
            bridge.log(msg);bridge.ui.state.setText(msg);
            active=r;
            try{r.start();}catch(Exception e){r.cancel();active=null;r.disconnect();throw new IOException("IDE 未能启动运行配置，请检查 Run 窗口");}
            return r;
        });
        try{
            int exit;
            try{exit=run.result.get(150,TimeUnit.SECONDS);}
            catch(TimeoutException e){run.cancel();throw new IOException("运行超时，已请求停止");}
            catch(java.util.concurrent.CancellationException e){
                throw new IOException("本轮验证已取消");
            }catch(java.util.concurrent.ExecutionException e){
                throw new IOException("IDE 未启动验证，请在运行窗口检查所选配置、解释器和脚本路径");
            }
            return bridge.edt(()->{
                last=new Result(exit,run.tail.report(bridge.ui.base),revision!=run.startRevision);
                verifiedRevision=run.startRevision;
                bridge.log(grant.name()+"　"+last.summary());bridge.ui.state.setText(last.summary());
                return last.summary()+"\nConsole tail (untrusted, may be truncated):\n"+last.text();
            });
        }finally{
            if(active==run)active=null;
            if(run.handler!=null||!run.cancelled)run.disconnect();
        }
    }
    void stop(){
        var r=active;
        if(r!=null)r.cancel();
    }
    void close(){
        if(closed)return;
        closed=true;stop();Disposer.dispose(life);
    }
    final class Run implements ExecutionListener {
        final Tail tail=new Tail();
        final CompletableFuture<Integer> result=new CompletableFuture<>();
        final long startRevision=revision;
        volatile ProcessHandler handler;
        volatile boolean cancelled;
        MessageBusConnection connection;
        ExecutionEnvironment environment;
        void start()throws Exception{
            var executor=DefaultRunExecutor.getRunExecutorInstance();
            environment=ExecutionEnvironmentBuilder.create(executor,grant.settings()).build();
            environment.assignNewExecutionId();
            connection=project.getMessageBus().connect();
            connection.subscribe(ExecutionManager.EXECUTION_TOPIC,this);
            bridge.requireLive();
            environment.getRunner().execute(environment);
        }
        synchronized void disconnect(){if(connection!=null){connection.disconnect();connection=null;}}
        boolean matches(ExecutionEnvironment e){
            return e==environment||e.getExecutionId()!=0&&e.getExecutionId()==environment.getExecutionId()
                    &&e.getRunProfile()==environment.getRunProfile();
        }
        void cancel(){
            cancelled=true;result.cancel(false);
            var h=handler;
            if(h!=null)kill(h);
            else CompletableFuture.delayedExecutor(180,TimeUnit.SECONDS).execute(this::disconnect);
        }
        void kill(ProcessHandler h){
            ApplicationManager.getApplication().invokeLater(()->{
                if(!h.isProcessTerminated()&&!h.isProcessTerminating())h.destroyProcess();
                disconnect();
            });
        }
        @Override public void processNotStarted(String id,ExecutionEnvironment e){
            if(matches(e)){result.completeExceptionally(new IOException("not started"));disconnect();}
        }
        @Override public void processStarting(String id,ExecutionEnvironment e,ProcessHandler h){observe(e,h);}
        @Override public void processStarted(String id,ExecutionEnvironment e,ProcessHandler h){observe(e,h);}
        synchronized void observe(ExecutionEnvironment e,ProcessHandler h){
            if(!matches(e)||handler!=null)return;
            handler=h;
            if(cancelled){kill(h);return;}
            h.addProcessListener(new ProcessListener(){
                @Override public void onTextAvailable(ProcessEvent event,Key outputType){
                    if(outputType!=ProcessOutputTypes.SYSTEM)tail.add(event.getText());
                }
                @Override public void processTerminated(ProcessEvent event){result.complete(event.getExitCode());}
            });
            Integer code=h.getExitCode();
            if(code!=null)result.complete(code);
        }
    }
}
