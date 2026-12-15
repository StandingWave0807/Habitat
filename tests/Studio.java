package habitat;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.*;
import com.intellij.openapi.startup.ProjectActivity;
import com.intellij.openapi.wm.*;
import com.intellij.ui.content.ContentFactory;
import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.*;
import com.intellij.execution.process.*;
import com.intellij.execution.runners.*;
import com.intellij.openapi.options.SettingsEditor;
import com.intellij.icons.AllIcons;
import kotlin.Unit;
import kotlin.coroutines.Continuation;
import java.nio.file.*;
import java.util.*;
import java.io.IOException;
import javax.swing.*;
import java.util.function.BooleanSupplier;

/** Isolated IDE acceptance host only. Never registered in the distributed plugin. */
public final class Studio implements ProjectActivity,ToolWindowFactory,DumbAware {
    static final Path base=Path.of(System.getProperty("habitat.studio"));
    static final boolean live=Boolean.getBoolean("habitatLiveCodex");
    static OfflineChannel script;
    static final String[] goals={
        "给 Luma 图片加载加一个可选的强制刷新。平时命中缓存直接用，刷新成功才覆盖，下载失败向上报错并留下旧图。保持现有调用兼容，补上回归测试。用本轮授权的验证先看问题，改完复测。",
        "让 Habitat 更懂口语叫停。比如「先等等～」「等一下哈」「先别写了，我要改方案」「先停一下！」以及英文 pause、hold on 都要停。普通提问、变量名、「别停，继续」都不要误停。在已有测试里补上用例。用本轮授权的验证先看问题，改完复测。"
    };
    static volatile int phase;
    static final String[] names={"Luma · 刷新与缓存","Habitat · 口语叫停","Habitat · 停止运行"};
    long started;
    Project project;MapWindow.Panel ui;String thread;
    static boolean allowed(Project p){
        return !p.isDisposed()&&(base.resolve("sample").toString().replace('\\','/')).equals(p.getBasePath())
            &&System.getProperty("idea.config.path","").equals(base.resolve("config").toString().replace('\\','/'))
            &&live!=Boolean.getBoolean("habitatOffline")&&(!live||base.getFileName().toString().equals("studio-110-live")&&Files.exists(base.resolve("authorized.once")));
    }
    static synchronized void log(String msg){
        try{Files.writeString(base.resolve("result.txt"),msg+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);}
        catch(Exception e){throw new IllegalStateException(e);}
    }
    public void createToolWindowContent(Project p,ToolWindow w){
        if(!allowed(p))throw new IllegalStateException();
        var owner=new MapWindow.Panel(p,()->{
            if(!allowed(p))throw new IOException("wrong project");
            if(live)return StudioChannel.open(base,p.getBasePath());
            script=new OfflineChannel(true);return script;
        });
        var content=ContentFactory.getInstance().createContent(owner,"",false);
        content.setDisposer(owner::dispose);w.getContentManager().addContent(content);
    }
    public Object execute(Project p,Continuation<? super Unit> c){
        if(!allowed(p))return Unit.INSTANCE;
        started=System.nanoTime();project=p;
        log(live?"Live integration. Single project and capped transport.":"Offline integration. In-memory protocol.");
        later(2700,()->{
            var w=ToolWindowManager.getInstance(project).getToolWindow("Habitat");
            w.show(()->later(430,()->{
                ui=(MapWindow.Panel)w.getContentManager().getContent(0).getComponent();
                until(()->ui.workbench.atlas.ready,()->begin(0));
            }));
        });return Unit.INSTANCE;
    }
    void exit(){ApplicationManager.getApplication().invokeLater(()->ApplicationManager.getApplication().exit(true,true,false));}
    void check(boolean pass,String why){if(!pass)throw new AssertionError(why);}
    void later(int ms,Runnable body){
        var timer=new javax.swing.Timer(ms,e->ApplicationManager.getApplication().invokeLater(()->{
            try{
                check(System.nanoTime()-started<(live?1600L:175L)*1000_000_000L,"acceptance timeout");
                body.run();
            }catch(Throwable t){
                log("FAIL "+t.getClass().getSimpleName()+" / "+t.getMessage());
                for(var frame:t.getStackTrace())if(frame.getClassName().startsWith("habitat."))log(frame.toString());
                if(ui!=null&&ui.busy)ui.cancel();
                exit();
            }
        }));timer.setRepeats(false);timer.start();
    }
    void until(BooleanSupplier condition,Runnable then){
        later(210,()->{if(condition.getAsBoolean())then.run();else until(condition,then);});
    }
    int logged;
    void begin(int index){
        phase=index;logged=0;
        var manager=RunManager.getInstance(project);
        var type=ConfigurationTypeUtil.findConfigurationType(Type.class);
        var selected=manager.createConfiguration(names[index],type.getConfigurationFactories()[0]);
        manager.addConfiguration(selected);manager.setSelectedConfiguration(selected);
        ui.workbench.pairMode();
        check(ui.workbench.nextRun==null,"unexpected automatic run permission");
        try{ui.workbench.nextRun=Verification.Grant.selected(project);}catch(Exception e){throw new IllegalStateException(e);}
        ui.question.setText(goals[index]);ui.workbench.sync();
        log("Phase "+(index+1)+" / "+names[index]);
        ui.workbench.send.doClick(0);
        check(ui.busy&&ui.agentActive()&&ui.workbench.nextRun==null,"turn did not start");
        if(!live){
            until(()->!ui.busy||script!=null&&script.prompts.size()==index+1,this::replay);
        }else monitor();
    }
    void report(){
        var a=ui.agent;
        while(logged<a.ledger.size())log("  "+a.ledger.get(logged++));
    }
    void monitor(){
        report();
        if(ui.pending!=null){
            log("Decision required. No synthetic answer supplied.");
            check(false,"human decision needed");
        }
        if(ui.busy){later(430,this::monitor);return;}
        if(!"completed".equals(ui.lastResult)){
            String reason=ui.lastResult==null?"unknown":ui.lastResult.replaceAll("(?i)[a-f0-9-]{32,}","[id]");
            log(reason.substring(0,Math.min(reason.length(),340)));
        }
        check("completed".equals(ui.lastResult),"turn did not complete");
        if(thread==null)thread=ui.session.id();
        check(thread!=null&&thread.equals(ui.session.id()),"thread changed");
        if(live&&ui.agent.commits==0){
            String answer=ui.answer.getText().replaceAll("(?i)[a-f0-9-]{32,}","[id]");
            log(answer.substring(Math.max(0,answer.length()-440)));
        }
        log("Turn completed. "+ui.agent.commits+" changes, "+ui.agent.verification.attempts+" runs. "+ui.task.phase);
        if(ui.agent.commits==0||!ui.agent.verification.passed())log("REVIEW required for phase "+(phase+1));
        if(!live){
            check(ui.agent.verification.passed()&&ui.task.phase.equals("运行通过"),"profile result");
            check(script.starts.get()==1,"extra thread");
        }
        if(phase==0){
            log("Session retained. Next task in same IDE.");
            later(640,()->begin(1));
        }else{
            check(ui.memory.entries.size()==2,"history lost");
            log("Two turns attached to the same binding.");
            if(live)later(660,()->{log("END");exit();});else later(530,this::cancelCheck);
        }
    }
    void waitForTool(Runnable after){
        int id=script.callId;
        until(()->script.received>=id||!ui.busy,()->{
            report();
            check(ui.busy,"premature finish");
            String reply=script.responses.getLast();
            if(reply.startsWith("Error"))log(reply);
            check(!reply.startsWith("Error"),"tool was refused");
            after.run();
        });
    }
    void verify(){
        script.toolRequest("habitat_ide",Map.of("action","verify","file","","first",0,"last",0,"note","","text","","more",false));
    }
    void replay(){
        // Insert a controlled regression only in this disposable offline project. Restore the exact
        // original line through the same IDE edit action after the real configuration reports failure.
        check(!live&&ui.busy,"offline only");
        script.tool("map","",0,"",false);script.tool("files","",0,"",false);
        String file=phase==0?"example-luma/images/loader.py":"src/IdeTool.java";
        String match=phase==0?"if not force_refresh:":"String english = ";
        String regressed=phase==0?"    if True:":"        String english = \"stop\";";
        try{
            var lines=Files.readAllLines(base.resolve("sample").resolve(file));
            String original=lines.stream().filter(row->row.contains(match)).findFirst().orElseThrow();
            int line=lines.indexOf(original)+1;
            script.toolRequest("show_plan",Map.of("steps",phase==0?List.of("验证强制刷新","检查失败后的旧图"):List.of("识别停笔请求","避免截断普通提问")));
            patch(file,line,regressed);
            verify();waitForTool(()->{
                var r=script.responses.getLast();
                String expected=phase==0?"successful refresh must replace cached bytes":"missed:";
                if(!r.contains(expected))log(r);
                check(r.contains("运行失败")&&r.contains(expected),"no real failing diagnostic");
                log("Received controlled failure in IDE run output");
                patch(file,line,original);
                verify();waitForTool(()->{
                    var out=script.responses.getLast();
                    if(!out.contains("运行通过"))log(out);
                    check(out.contains("运行通过")&&out.contains("PASS"),"no real successful output");
                    script.end("completed");later(320,this::monitor);
                });
            });
        }catch(IOException e){throw new IllegalStateException(e);}
    }
    void cancelCheck(){
        check(!live,"offline only");
        phase=2;logged=0;
        ui.workbench.pairMode();
        ui.question.setText("此次不授权运行");ui.workbench.send.doClick(0);
        until(()->script.prompts.size()==3,()->{
            verify();int first=script.callId;
            until(()->script.received>=first,()->{
                check(script.responses.getLast().contains("未授权")&&ui.agent.verification.attempts==0,"grant leaked");
                script.end("completed");
                until(()->!ui.busy,this::stopRunning);
            });
        });
    }
    void stopRunning(){
        var manager=RunManager.getInstance(project);
        var original=manager.getSelectedConfiguration();
        var selected=manager.createConfiguration(names[2],ConfigurationTypeUtil.findConfigurationType(Type.class).getConfigurationFactories()[0]);
        manager.addConfiguration(selected);manager.setSelectedConfiguration(selected);
        try{ui.workbench.nextRun=Verification.Grant.selected(project);}catch(Exception e){throw new IllegalStateException(e);}
        ui.question.setText("叫停正在运行的检查");ui.workbench.send.doClick(0);
        until(()->script.prompts.size()==4,()->{
            manager.setSelectedConfiguration(original);
            verify();int sent=script.callId;
            until(()->script.received>=sent,()->{
                check(script.responses.getLast().contains("运行配置已更改")&&ui.agent.verification.attempts==0,"changed profile launched");
                manager.setSelectedConfiguration(selected);verify();
                until(()->ui.agent.verification.active!=null&&ui.agent.verification.active.handler!=null,()->{
                    ProcessHandler process=ui.agent.verification.active.handler;
                    check(!process.isProcessTerminated(),"process already gone");
                    ui.question.setText("先等等～");ui.workbench.send.doClick(0);
                    until(()->!ui.busy&&process.isProcessTerminated(),()->{
                        check(ui.cancelled&&ui.task.phase.equals("已叫停")&&ui.agent.verification.last==null,"cancel misreported");
                        log("Grant expired. Configuration substitution refused. Spoken stop terminated the running verification.");
                        log("END");exit();
                    });
                });
            });
        });
    }
    void patch(String file,int line,String code){
        script.tool("read",file,line,"",false);script.tool("edit",file,line,code,false);
    }
    public static final class Type extends ConfigurationTypeBase{
        public Type(){
            super("HabitatAcceptance","Habitat Acceptance","Temporary verification",AllIcons.Actions.Execute);
            addFactory(new ConfigurationFactory(this){
                @Override public String getId(){return "HabitatAcceptance";}
                @Override public RunConfiguration createTemplateConfiguration(Project p){return new Profile(p,this);}
            });
        }
    }
    public static final class Runner extends DefaultProgramRunner {
        public String getRunnerId(){return "HabitatAcceptanceRunner";}
        public boolean canRun(String id,RunProfile profile){return id.equals("Run")&&profile instanceof Profile;}
    }
    static final class Profile extends RunConfigurationBase<RunConfigurationOptions>{
        Profile(Project p,ConfigurationFactory f){super(p,f,"Habitat");}
        @Override public SettingsEditor<? extends RunConfiguration> getConfigurationEditor(){
            return new SettingsEditor<Profile>(){
                protected void resetEditorFrom(Profile c){}
                protected void applyEditorTo(Profile c){}
                protected JComponent createEditor(){return new JPanel();}
            };
        }
        @Override public RunProfileState getState(com.intellij.execution.Executor ex,ExecutionEnvironment environment){
            int selected=phase;
            return new CommandLineState(environment){
                protected ProcessHandler startProcess()throws com.intellij.execution.ExecutionException{
                    if(!allowed(getProject())||!getName().equals(names[selected]))throw new com.intellij.execution.ExecutionException("scope");
                    var command=new GeneralCommandLine(System.getProperty("studio.python"),"-I","-B","-X","utf8",
                        base.resolve("StudioVerify.py").toString(),selected==0?"cache":selected==1?"stop":"wait",System.getProperty("studio.ide"));
                    command.withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.NONE);
                    for(var n:List.of("SystemRoot","TEMP","TMP","ComSpec","WINDIR")){
                        if(System.getenv(n)!=null)command.withEnvironment(n,System.getenv(n));
                    }
                    command.withWorkDirectory(base.toFile()).withCharset(java.nio.charset.StandardCharsets.UTF_8);
                    return new OSProcessHandler(command);
                }
            };
        }
    }
}
