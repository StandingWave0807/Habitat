package habitat;

import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.progress.*;
import com.intellij.openapi.project.*;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.wm.StatusBar;
import com.intellij.openapi.wm.StatusBarWidget;
import com.intellij.openapi.wm.StatusBarWidgetFactory;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;

import java.awt.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CancellationException;
import javax.swing.*;

/** Native entry points. Scanning and reading existing notes never start a model. */
public final class GuideActions {
    private static String tr(String zh,String en){return Lang.EN?en:zh;}
    private static String title(){return tr("补写代码说明","Document existing code");}
    public static final class Indicator implements StatusBarWidgetFactory {
        static final String ID="Habitat.Guides";
        @Override public String getId(){return ID;}
        @Override public String getDisplayName(){return tr("Habitat 说明","Habitat notes");}
        @Override public StatusBarWidget createWidget(Project project){return new Status(project);}
        private record Status(Project project) implements StatusBarWidget,StatusBarWidget.TextPresentation {
            @Override public String ID(){return Indicator.ID;}
            @Override public void install(StatusBar statusBar){
                // Hot installation can happen after the editor's last fileOpened event.
                if(project.isDisposed()||project.isDefault()||project.getServiceIfCreated(NoteLayer.class)!=null)return;
                var editors=project.getServiceIfCreated(FileEditorManager.class);
                if(editors!=null)NoteLayer.Files.refresh(editors);
            }
            @Override public WidgetPresentation getPresentation(){return this;}
            @Override public float getAlignment(){return 0.5f;}
            private boolean enabled(){
                var layer=project.getServiceIfCreated(NoteLayer.class);
                return layer==null?PropertiesComponent.getInstance(project).getBoolean(NoteLayer.SHOW,true):layer.visible;
            }
            private ProjectNotes.Review review(){
                var layer=project.getServiceIfCreated(NoteLayer.class);
                return layer==null||!layer.visible?ProjectNotes.Review.EMPTY:layer.review;
            }
            @Override public String getText(){
                int count=review().count();
                return count>0?tr("Habitat · "+count+" 条待复核","Habitat · Review "+count):
                    tr("Habitat 说明","Habitat notes")+(enabled()?"  ●":"  ○");
            }
            @Override public String getTooltipText(){
                var r=review();
                if(r.count()>0)return tr("未定位 "+r.missing()+" 条，外层范围变化 "+r.changed().size()+" 条，核对依据 "+r.checks().size()+" 条。点击查看。",
                    "Unresolved "+r.missing()+" · Changed context "+r.changed().size()+" · Review evidence "+r.checks().size()+". Click to review.");
                return enabled()?tr("隐藏代码说明","Hide code explanations"):tr("显示代码说明","Show code explanations");
            }
            @Override public com.intellij.util.Consumer<java.awt.event.MouseEvent> getClickConsumer(){
                return e->{
                    if(project.isDisposed())return;
                    if(review().count()>0)ReviewNotes.open(project);
                    else project.getService(NoteLayer.class).reading(!enabled());
                };
            }
        }
    }
    public static final class Toggle extends ToggleAction implements DumbAware {
        @Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.EDT;}
        @Override public boolean isSelected(AnActionEvent e){
            Lang.action(e,"Show code explanations","Toggle Habitat inlays in the editor");
            var p=e.getProject();
            return p!=null&&!p.isDisposed()&&p.getService(NoteLayer.class).visible;
        }
        @Override public void setSelected(AnActionEvent e,boolean state){
            var p=e.getProject();
            if(p!=null&&!p.isDisposed())p.getService(NoteLayer.class).reading(state);
        }
    }
    public static final class Scope extends Fill {public Scope(){super(false);}}
    public static final class All extends Fill {public All(){super(true);}}
    abstract static class Fill extends DumbAwareAction {
        private final boolean all;
        Fill(boolean all){this.all=all;}
        @Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.BGT;}
        @Override public void update(AnActionEvent e){
            var p=e.getProject();var file=e.getData(CommonDataKeys.VIRTUAL_FILE);
            boolean dir=file!=null&&file.isDirectory();
            Lang.action(e,all?"Document project…":dir?"Document folder…":"Document file…",
                    "Review scope and add missing explanations to .habitat/project.hab");
            e.getPresentation().setEnabledAndVisible(p!=null&&p.getBasePath()!=null&&
                    (all||file!=null&&file.isInLocalFileSystem()&&(dir||ProjectFiles.accepted(file.getName()))));
        }
        @Override public void actionPerformed(AnActionEvent e){
            var p=e.getProject();if(p==null||p.isDisposed()||p.getBasePath()==null)return;
            if(!TrustedProjects.isProjectTrusted(p)){notifyUser(p,Lang.t("请先打开可信的本地工程"),true);return;}
            var layer=p.getService(NoteLayer.class);
            String scope="";
            if(!all){
                var file=e.getData(CommonDataKeys.VIRTUAL_FILE);
                if(file==null||!file.isInLocalFileSystem())return;
                Path path=file.toNioPath().toAbsolutePath().normalize();
                if(!path.startsWith(layer.root)){notifyUser(p,Lang.t("不支持的源码路径"),true);return;}
                scope=layer.root.relativize(path).toString().replace('\\','/');
            }
            if(!idle(layer))return;
            scan(layer,scope);
        }
    }
    static boolean idle(NoteLayer layer){
        if(layer.dead||layer.project.isDisposed())return false;
        if(layer.filling||layer.requestBusy()){
            notifyUser(layer.project,Lang.t("上一轮尚未结束"),true);return false;
        }
        if(layer.problem!=null){notifyUser(layer.project,layer.problem,true);return false;}
        if(!TrustedProjects.isProjectTrusted(layer.project)){
            notifyUser(layer.project,Lang.t("请先打开可信的本地工程"),true);return false;
        }
        return true;
    }
    static Session connection(NoteLayer layer){
        return layer.connection();
    }
    static Runnable binding(NoteLayer layer,Session session){
        String key=layer.binding();
        var prefs=PropertiesComponent.getInstance();
        return ()->{if(session.id()!=null)prefs.setValue(key,session.id());};
    }
    static Set<String> dirty(NoteLayer layer){
        return ReadAction.compute(()->{
            var manager=FileDocumentManager.getInstance();
            var dirty=new HashSet<String>();
            for(var d:manager.getUnsavedDocuments()){
                var v=manager.getFile(d);
                if(v==null||!v.isInLocalFileSystem())continue;
                Path path=v.toNioPath().toAbsolutePath().normalize();
                if(path.startsWith(layer.root))dirty.add(layer.root.relativize(path).toString().replace('\\','/'));
            }
            return dirty;
        });
    }
    private static void scan(NoteLayer layer,String scope){
        var p=layer.project;
        new Task.Backgroundable(p,tr("检查说明范围","Review explanation scope"),true){
            GuidePass.Plan plan;
            String issue;
            @Override public void run(ProgressIndicator indicator){
                try{
                    layer.io.submit(()->{}).get();
                    if(!layer.loaded){issue=Lang.t("工程说明尚未就绪");return;}
                    plan=GuidePass.plan(layer.root,scope,layer.book.all(),dirty(layer),()->indicator.isCanceled()||layer.dead);
                }catch(CancellationException stopped){indicator.cancel();}
                catch(Exception ex){issue=message(ex);}
            }
            @Override public void onSuccess(){
                if(p.isDisposed()||layer.dead)return;
                if(issue!=null){notifyUser(p,issue,true);return;}
                if(plan==null)return;
                if(plan.paths().isEmpty()){
                    notifyUser(p,tr("没有可补写的已保存源码。","No eligible gaps in saved source.")+extra(plan),plan.partial()||plan.skipped()>0);return;
                }
                if(idle(layer)&&new Review(p,plan).showAndGet()&&idle(layer))start(layer,plan);
            }
        }.queue();
    }
    private static String extra(GuidePass.Plan plan){
        return (plan.skipped()>0?tr("　跳过 "+plan.skipped()+" 个文件"," · Skipped "+plan.skipped()+" files"):"")+
                (plan.partial()?tr("　扫描范围受限"," · Partial scan"):"");
    }
    private static final class Review extends DialogWrapper {
        private final GuidePass.Plan plan;
        Review(Project p,GuidePass.Plan plan){
            super(p,true);this.plan=plan;setTitle(title());init();
            setOKButtonText(tr("发送并补写","Send and document"));
        }
        @Override protected JComponent createCenterPanel(){
            var panel=new JPanel(new BorderLayout(0,JBUI.scale(10)));
            int files=plan.paths().size(),turns=plan.batches().size();
            panel.add(new JLabel(tr(files+" 个文件　最多 "+turns+" 轮请求",files+" file(s) · Up to "+turns+" turn(s)")+extra(plan)),BorderLayout.NORTH);
            var list=new JBList<String>(plan.paths().toArray(String[]::new));
            list.setCellRenderer((l,v,i,on,focus)->{var label=new JLabel();label.putClientProperty("html.disable",true);
                label.setText(v);label.setBorder(JBUI.Borders.empty(3,6));return label;});
            var scroll=new JBScrollPane(list);
            scroll.setPreferredSize(JBUI.size(455,Math.min(225,files*27+16)));
            panel.add(scroll,BorderLayout.CENTER);
            var text=new JTextArea(tr("将以上文件的相关源码发送至工程的 Codex 会话，逐批处理。\n仅补写 .habitat/project.hab，保留源码和已有说明。",
                    "Send relevant code to the project’s Codex thread, one batch at a time.\nOnly .habitat/project.hab changes. Existing notes and source stay intact."));
            if((long)turns*GuidePacket.limit("maxNotes")>plan.remaining())
                text.append(tr("\n还可保存 "+plan.remaining()+" 条说明，达到上限后停止发送。",
                    "\nRoom for "+plan.remaining()+" more notes. Requests stop at the limit."));
            text.setEditable(false);text.setOpaque(false);text.setFont(UIManager.getFont("Label.font"));
            panel.add(text,BorderLayout.SOUTH);return panel;
        }
    }
    static void start(NoteLayer layer,GuidePass.Plan plan){
        var p=layer.project;
        Session session=connection(layer);
        var save=binding(layer,session);
        layer.filling=true;
        new Task.Backgroundable(p,title(),true){
            final GuidePass.Report report=new GuidePass.Report();
            String failure;
            @Override public void run(ProgressIndicator indicator){
                indicator.setIndeterminate(false);
                try{
                    GuidePass.run(layer.root,plan,layer.book,session,new GuidePass.Host(){
                        public Set<String> dirty(){return GuideActions.dirty(layer);}
                        public boolean stopped(){return layer.dead||p.isDisposed()||indicator.isCanceled()||!TrustedProjects.isProjectTrusted(p);}
                        public void remember(){save.run();}
                        public void progress(int index,int total){
                            indicator.setText(title()+"   "+(index+1)+" / "+total);
                            indicator.setFraction((double)index/total);
                        }
                        public void refresh(){layer.bookChanged();}
                    },report);
                }catch(CancellationException cancelled){indicator.cancel();}
                catch(Exception ex){failure=message(ex);}
            }
            @Override public void onSuccess(){
                notifyUser(p,(failure==null?"":failure+"\n")+report.summary(),
                    failure!=null||report.changed+report.rejected+report.noRoom+report.unsent>0);
            }
            @Override public void onCancel(){notifyUser(p,tr("已停止","Stopped")+"\n"+report.summary(),false);}
            @Override public void onFinished(){layer.filling=false;}
        }.queue();
    }
    static String message(Throwable ex){
        if(ex instanceof CodexLogin.MissingCli)return tr("未找到 Codex CLI，请检查「设置 → 工具 → Habitat」。","Codex CLI not found. Check Settings → Tools → Habitat.");
        if(ex instanceof Session.WriterBusy)return tr("原会话正被占用。释放后可再次发送。","The original thread is in use. Release it before sending again.");
        String m=ex.getMessage();
        return (m==null||m.isBlank()?tr("无法完成补写","Unable to complete documentation"):m.substring(0,Math.min(240,m.length())));
    }
    static void notifyUser(Project p,String text,boolean warning){
        if(p.isDisposed())return;
        String safe=com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(text).replace("\n","<br>");
        NotificationGroupManager.getInstance().getNotificationGroup("Habitat.Guides")
            .createNotification("Habitat",safe,warning?NotificationType.WARNING:NotificationType.INFORMATION).notify(p);
    }
}
