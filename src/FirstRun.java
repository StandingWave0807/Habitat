package habitat;

import com.intellij.ide.trustedProjects.TrustedProjects;
import javax.swing.*;
import java.awt.BorderLayout;
import java.awt.Desktop;
import java.net.URI;
import static habitat.Ink.*;

/** One dismissible introduction per IDE profile. Account access is always initiated by a click. */
final class FirstRun extends JPanel {
    static final String SEEN="habitat.introduction.v1";
    final Workbench desk;
    final MapWindow.Panel ui;
    final JLabel title=label("",13,text,true);
    final JTextArea detail=Workbench.area();
    final Key action,secondary,close;
    private boolean requested,initial;
    boolean working,ready;
    private boolean install;
    private int generation;
    CodexLogin.Browser browser=uri->Desktop.getDesktop().browse(uri);
    FirstRun(Workbench desk){
        super(new BorderLayout(0,s(5)));
        this.desk=desk;ui=desk.ui;
        setOpaque(false);setBorder(pad(6,5,11,5));
        var head=clear(new BorderLayout());
        title.setIcon(new Iconic("spark",tint,15));title.setIconTextGap(s(6));
        head.add(title);
        close=key("close","关闭引导，可在更多菜单中重新打开",this::dismiss);
        head.add(close,BorderLayout.EAST);add(head,BorderLayout.NORTH);
        detail.setForeground(sub);detail.setFont(font(12,false));
        detail.setFocusable(false);
        add(detail);
        var actions=row();
        action=new Key("登录 Codex",null,"使用本机 Codex 账号，未登录时打开官方授权页",29,this::act);
        action.primary=true;actions.add(action);
        actions.add(Box.createHorizontalStrut(s(5)));
        secondary=new Key("稍后",null,"跳过登录，继续阅读工程",29,this::alternative);
        actions.add(secondary);actions.add(Box.createHorizontalGlue());
        add(actions,BorderLayout.SOUTH);
        initial=ui.session.id()==null&&ui.session.choice().inherit()&&!ui.prefs.getBoolean(SEEN,false);
        welcome();
    }
    private void welcome(){
        ready=install=false;
        showStep("在编辑器中提问","登录后可直接询问选中的代码。工程图和说明可离线阅读。","登录 Codex","稍后");
        action.setToolTipText("使用本机账号，未登录时打开官方授权页");
        secondary.setToolTipText("继续阅读工程，不再自动显示引导");
    }
    private void showStep(String heading,String note,String primary,String alternate){
        title.setText(heading);title.setToolTipText(heading);
        detail.setText(note);detail.getAccessibleContext().setAccessibleName(note);
        action.setText(primary);action.getAccessibleContext().setAccessibleName(primary);action.setToolTipText(primary);
        secondary.setText(alternate);secondary.getAccessibleContext().setAccessibleName(alternate);secondary.setToolTipText(alternate);
        action.setVisible(!primary.isEmpty());secondary.setVisible(!alternate.isEmpty());
        close.setVisible(install);
        revalidate();repaint();
    }
    @Override public java.awt.Dimension getPreferredSize(){
        int width=getWidth()>0?getWidth():Math.max(s(160),desk.getWidth()-s(20));
        int room=Math.max(s(115),width-s(10));
        if(detail.getWidth()!=room)detail.setSize(room,Short.MAX_VALUE);
        var d=super.getPreferredSize();
        return new java.awt.Dimension(width,d.height);
    }
    void sync(){
        if(initial&&(ui.session.id()!=null||ui.prefs.getBoolean(SEEN,false)))initial=false;
        if(ready&&ui.busy&&!working&&!desk.connecting)requested=false;
        boolean show=working||((requested||initial)&&!ui.busy&&!desk.picker.visible&&!desk.flow.visible&&
                !desk.library.showing()&&!desk.compose&&!desk.pairing&&!desk.chatFolded);
        if(isVisible()!=show)setVisible(show);
        action.setEnabled(working?!ui.cancelled:!ui.busy);
        secondary.setEnabled(!ui.busy);
    }
    void reopen(){
        if(ui.busy||ui.disposed)return;
        if(desk.chatFolded)desk.foldChat(false);
        requested=true;welcome();desk.sync();
    }
    void dismiss(){
        if(working)return;
        initial=requested=false;ui.prefs.setValue(SEEN,true);
        desk.sync();ui.question.requestFocusInWindow();
    }
    private void alternative(){
        if(install){
            com.intellij.ide.BrowserUtil.browse("https://developers.openai.com/codex/cli/");
        }else dismiss();
    }
    private void act(){
        if(working){ui.cancel();return;}
        if(ready){dismiss();desk.models.open();return;}
        start();
    }
    void start(){
        if(ui.disposed||ui.busy||working||desk.picker.working||desk.flow.scope.checking)return;
        if(!TrustedProjects.isProjectTrusted(ui.project)){ui.state.setText("请在可信工程中登录 Codex");return;}
        desk.models.close();
        requested=true;ready=install=false;
        working=ui.busy=desk.connecting=true;ui.cancelled=false;
        int ticket=++generation;
        showStep("正在连接","正在检查本机 Codex 登录状态。","取消","");
        desk.sync();
        var opener=browser;
        Thread.startVirtualThread(()->{
            var result=ui.session.login(uri->{
                if(ui.disposed||ui.cancelled)throw new IllegalStateException();
                opener.open(uri);
                ui.editorEvents.execute(()->{
                    if(valid(ticket)&&working&&!ui.cancelled)
                        showStep("等待授权","请在浏览器中完成登录，然后返回 IDE。","取消","");
                });
            },()->ui.cancelled||ui.disposed);
            ui.editorEvents.execute(()->{
                if(!valid(ticket))return;
                working=ui.busy=desk.connecting=false;
                boolean cancelled=ui.cancelled;ui.cancelled=false;
                finish(cancelled?CodexLogin.Result.CANCELLED:result);
                desk.sync();
            });
        });
    }
    private boolean valid(int ticket){return !ui.disposed&&!ui.project.isDisposed()&&generation==ticket;}
    private void finish(CodexLogin.Result result){
        switch(result){
            case CONNECTED,API_KEY,MANAGED->{
                ready=true;initial=false;ui.prefs.setValue(SEEN,true);
                String status=result==CodexLogin.Result.CONNECTED?"ChatGPT 已登录":
                    result==CodexLogin.Result.API_KEY?"已配置 API Key":"本机服务";
                showStep(status,"选中代码，右键选择「向 Codex 提问…」。","选择模型","完成");
            }
            case MISSING->{
                install=true;
                showStep("无法启动 Codex","请先安装 Codex CLI，重启 IDE 后重试。","重试","安装指南");
            }
            case UNSUPPORTED->{
                install=true;
                showStep("请更新 Codex","当前客户端不支持浏览器登录。","重试","安装指南");
            }
            case CANCELLED->showStep("已取消登录","草稿已保留。","重新登录","稍后");
            case TIMEOUT->showStep("登录超时","授权已过期，请重试。","重试","稍后");
            case BROWSER->showStep("浏览器未打开","请检查系统默认浏览器。","重试","稍后");
            case OTHER_WINDOW->showStep("已有登录请求","请先完成另一个工程中的登录。","重试","稍后");
            case FAILED->showStep("未确认登录","请检查网络或重新授权。","重试","稍后");
        }
    }
}
