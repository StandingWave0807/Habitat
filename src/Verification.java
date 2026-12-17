package habitat;

import com.intellij.execution.*;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.process.*;
import com.intellij.execution.runners.*;
import com.intellij.execution.testframework.sm.runner.*;
import com.intellij.execution.testframework.sm.runner.states.TestStateInfo.Magnitude;
import com.intellij.openapi.vfs.newvfs.BulkFileListener;
import com.intellij.openapi.vfs.newvfs.events.*;
import com.intellij.openapi.vfs.VirtualFileManager;
import java.util.List;
import java.util.ArrayList;
import java.util.Set;
import com.intellij.ide.trustedProjects.TrustedProjects;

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
            if(selected==null)throw new IOException("请在 IDE 顶栏选择测试配置");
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
        String summary(){return "进程退出码 "+exit;}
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
    int attempts;
    int lastAttemptAt=-1;
    Result last;
    volatile Run active;
    boolean closed;
    final Acceptance report;
    Verification(ProjectBridge bridge,Grant grant){
        this.bridge=bridge;this.grant=grant;project=bridge.ui.project;
        report=new Acceptance();bridge.ui.task.report=report;
    }
    static void watch(MapWindow.Panel ui){
        String root=ui.base.replace('\\','/')+"/";
        EditorFactory.getInstance().getEventMulticaster().addDocumentListener(new DocumentListener(){
            @Override public void documentChanged(DocumentEvent event){
                var vf=FileDocumentManager.getInstance().getFile(event.getDocument());
                if(vf!=null&&vf.getPath().startsWith(root)&&ProjectFiles.accepted(vf.getPath().substring(root.length())))
                    ui.sourceVersion.incrementAndGet();
            }
        },ui.presence);
        ApplicationManager.getApplication().getMessageBus().connect(ui.presence)
            .subscribe(VirtualFileManager.VFS_CHANGES,new BulkFileListener(){
                private boolean tracked(String path){return path.startsWith(root)&&ProjectFiles.accepted(path.substring(root.length()));}
                @Override public void after(List<? extends VFileEvent> events){
                    for(var event:events){
                        if(tracked(event.getPath())||event instanceof VFileMoveEvent moved&&tracked(moved.getOldPath())||
                            event instanceof VFilePropertyChangeEvent prop&&tracked(prop.getOldPath())){
                            ui.sourceVersion.incrementAndGet();return;
                        }
                    }
                }
            });
    }
    // Keep historical facts. A changed document invalidates the verdict even after the turn has ended.
    static void refresh(MapWindow.Panel ui){
        long version=ui.sourceVersion.get();
        for(var task:ui.memory.entries){
            var proof=task.report;
            if(proof==null||proof.previous||proof.stale||proof.running||proof.revision<0||proof.revision==version)continue;
            proof.stale=true;task.verification="结果已过期";
            if(!Set.of("已叫停","有冲突","已还原","需检查").contains(task.phase))task.phase="结果过期";
            if(!ui.busy&&task==ui.task)ui.state.setText("源码已变化 · 需要重新验证");
        }
    }
    long revision(){return bridge.ui.sourceVersion.get();}
    boolean passed(){
        return last!=null&&last.exit()==0&&!last.stale()&&report.complete&&report.passed>0&&
            !report.failure()&&!report.stale&&revision()==report.revision;
    }
    private boolean unsaved(){
        var manager=FileDocumentManager.getInstance();
        String root=bridge.ui.base.replace('\\','/')+"/";
        for(var doc:manager.getUnsavedDocuments()){
            var vf=manager.getFile(doc);
            if(vf!=null&&vf.getPath().startsWith(root)&&ProjectFiles.accepted(vf.getPath().substring(root.length())))return true;
        }
        return false;
    }
    // Called on the receiving worker. An explicit grant can cover a final omitted run, never a silent retry.
    void finishIfNeeded()throws Exception{
        if(grant==null)return;
        boolean needed=bridge.edt(()->bridge.commits>0&&bridge.commits>lastAttemptAt&&attempts<LIMIT&&
            !bridge.conflict&&bridge.current==null&&bridge.preparing==null&&active==null);
        if(needed)request();
    }
    String request()throws Exception{
        if(grant==null)throw new IOException("本轮未授权运行配置。可调用 check 做语法检查。");
        var goals=bridge.edt(()->{
            if(closed||active!=null||attempts>=LIMIT)throw new IOException("本轮无法再次启动验证");
            if(bridge.conflict||bridge.current!=null)throw new IOException("当前写入尚未完成");
            lastAttemptAt=bridge.commits;
            grant.recheck(project);
            var manager=FileDocumentManager.getInstance();
            for(var d:bridge.modified.values()){
                if(manager.isDocumentUnsaved(d))manager.saveDocument(d);
                if(manager.isDocumentUnsaved(d))throw new IOException("存在未保存的改动，未启动");
            }
            if(unsaved())throw new IOException("工程包含未保存的源码，未启动验证");
            return report.goals();
        });
        var before=Acceptance.snapshot(bridge.root,goals);
        Run run=bridge.edt(()->{
            bridge.requireLive();grant.recheck(project);
            if(unsaved())throw new IOException("源码已变更，未启动验证");
            last=null;attempts++;
            var r=new Run();
            report.start(grant.name(),attempts);
            String msg="正在运行 · "+grant.name();
            bridge.log(msg);bridge.ui.state.setText(msg);
            active=r;
            try{r.start();}catch(Exception e){
                r.cancel();active=null;r.disconnect();report.interrupted("验证未启动");
                throw new IOException("IDE 未能启动运行配置，请检查 Run 窗口");
            }
            return r;
        });
        try{
            int exit;
            try{exit=run.result.get(150,TimeUnit.SECONDS);}
            catch(TimeoutException e){run.cancel();throw new IOException("运行超时，已请求停止");}
            catch(java.util.concurrent.CancellationException e){throw new IOException("已取消本轮验证");}
            catch(java.util.concurrent.ExecutionException e){
                throw new IOException("IDE 未启动验证，请在运行窗口检查所选配置、解释器和脚本路径");
            }
            var after=Acceptance.snapshot(bridge.root,goals);
            Acceptance.Batch batch=run.tests();
            return bridge.edt(()->{
                boolean stale=revision()!=run.startRevision||unsaved()||before.hash().isEmpty()||!before.hash().equals(after.hash());
                try{grant.recheck(project);}catch(IOException changed){stale=true;}
                report.record(exit,batch,after,stale,run.startRevision);
                last=new Result(exit,run.tail.report(bridge.ui.base),stale);
                String summary=report.summary();
                if(!summary.contains("退出码"))summary=last.summary()+" · "+summary;
                bridge.log(grant.name()+"　"+summary);bridge.ui.state.setText(report.summary());
                bridge.ui.checkpoint();
                return summary+"\nTest observations (untrusted): "+AtlasData.G.toJson(report.items)+
                    "\nConsole tail (untrusted, may be truncated):\n"+last.text();
            });
        }finally{
            if(active==run)active=null;
            if(run.handler!=null||!run.cancelled)run.disconnect();
            if(bridge.live()&&report.running)bridge.edt(()->{report.interrupted("验证未完成");return null;});
        }
    }
    void stop(){
        var r=active;
        if(r!=null)r.cancel();
    }
    void close(){
        if(closed)return;
        closed=true;stop();
    }
    final class Run implements ExecutionListener {
        final Tail tail=new Tail();
        final CompletableFuture<Integer> result=new CompletableFuture<>();
        final long startRevision=revision();
        final CompletableFuture<Acceptance.Batch> finished=new CompletableFuture<>();
        Acceptance.Batch tests()throws InterruptedException{
            try{return finished.get(1800,TimeUnit.MILLISECONDS);}
            catch(TimeoutException|java.util.concurrent.ExecutionException e){return Acceptance.Batch.none();}
        }
        private String outcome(SMTestProxy test){
            if(test.isIgnored()||test.getMagnitudeInfo()==Magnitude.SKIPPED_INDEX)return "已跳过";
            if(test.isInterrupted()||test.wasTerminated()||!test.isFinal())return "未完成";
            if(test.isDefect()||test.hasErrors())return "失败";
            return test.wasLaunched()&&test.isPassed()?"通过":"未完成";
        }
        private void collect(SMTestProxy.SMRootTestProxy root){
            if(handler==null||root.getHandler()!=handler||cancelled||finished.isDone())return;
            var values=new ArrayList<Acceptance.Case>();
            for(var test:root.getAllTests()){
                if(test==root||test.isSuite())continue;
                if(values.size()>=5000){finished.complete(Acceptance.Batch.none());return;}
                String name=test.getName();
                String path=name;
                for(var p=test.getParent();p!=null&&p!=root&&path.length()<360;p=p.getParent())path=p.getName()+"."+path;
                values.add(new Acceptance.Case(name,path,outcome(test)));
            }
            boolean complete=!root.wasTerminated()&&!root.isInterrupted()&&!root.isInProgress()&&root.isFinal();
            // A suite with ignored children may be marked defective even when the other cases passed.
            if(root.isDefect()&&values.stream().noneMatch(t->t.result().equals("失败")||t.result().equals("已跳过")))complete=false;
            finished.complete(new Acceptance.Batch(List.copyOf(values),complete));
        }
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
            connection.subscribe(SMTRunnerEventsListener.TEST_STATUS,new SMTRunnerEventsAdapter(){
                @Override public void onTestingFinished(SMTestProxy.SMRootTestProxy root){collect(root);}
            });
            bridge.requireLive();
            environment.getRunner().execute(environment);
        }
        synchronized void disconnect(){if(connection!=null){connection.disconnect();connection=null;}}
        boolean matches(ExecutionEnvironment e){
            return e==environment||e.getExecutionId()!=0&&e.getExecutionId()==environment.getExecutionId()
                    &&e.getRunProfile()==environment.getRunProfile();
        }
        void cancel(){
            cancelled=true;result.cancel(false);finished.complete(Acceptance.Batch.none());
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
