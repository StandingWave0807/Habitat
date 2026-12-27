package habitat;

import com.intellij.ide.BrowserUtil;
import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.options.ConfigurationException;
import com.intellij.openapi.options.SearchableConfigurable;
import com.intellij.openapi.project.Project;
import com.intellij.ui.TitledSeparator;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;

import javax.swing.*;
import java.awt.*;
import java.util.List;
import java.util.concurrent.Callable;

/** Changing the presentation is local. Login and catalog access always require an explicit click. */
public final class HabitatSettings implements SearchableConfigurable {
    private final Project project;
    private Form form;
    public HabitatSettings(Project project){this.project=project;}
    public String getId(){return "habitat.editor.settings";}
    public String getDisplayName(){return "Habitat";}
    public JComponent createComponent(){
        if(form==null)form=new Form(project.getService(NoteLayer.class));
        return form.panel;
    }
    public void reset(){if(form!=null)form.reset();}
    public boolean isModified(){return form!=null&&form.modified();}
    public void apply() throws ConfigurationException {if(form!=null)form.apply();}
    public void disposeUIResources(){if(form!=null){form.dispose();form=null;}}

    private static String tr(String zh,String en){return Lang.EN?en:zh;}
    private record Level(String value){public String toString(){return Models.level(value);}}
    private static final Models.Model AUTO=new Models.Model("",Lang.t("沿用会话"),List.of(),"",false);
    private static final Models.Provider DEFAULT=new Models.Provider("",Lang.t("Codex 默认连接"));

    private static final class Form {
        final NoteLayer layer;
        final Session session;
        final JPanel panel=new JPanel(new GridBagLayout());
        final JComboBox<String> language=new JComboBox<>(new String[]{"简体中文","English"});
        final JComboBox<String> style=new JComboBox<>(new String[]{tr("按功能说明","Behavior"),tr("代码翻译","Code translation")});
        final JComboBox<Models.Provider> provider=new JComboBox<>();
        final JComboBox<Object> model=new JComboBox<>();
        final JComboBox<Level> effort=new JComboBox<>();
        final JButton login=new JButton(tr("登录 Codex…","Sign in to Codex…"));
        final JButton load=new JButton(tr("读取模型","Load models"));
        final JButton release=new JButton(tr("释放连接","Release connection"));
        final JButton cancel=new JButton(tr("取消","Cancel"));
        final JLabel status=new JLabel(" ");
        final JLabel identity=new JLabel();
        int row;
        boolean updating,working;
        volatile boolean disposed,cancelled;
        Models.Catalog catalog;
        Models.Choice displayed=Models.INHERIT;

        Form(NoteLayer layer){
            this.layer=layer;session=layer.connection();
            section(tr("编辑器","Editor"));
            add(tr("说明风格","Reading style"),style);
            add(tr("界面语言","Language"),line(language,muted(tr("重启 IDE 后生效","Requires an IDE restart"))));
            section("Codex");
            add(tr("工程会话","Project thread"),line(identity,release));
            provider.setPrototypeDisplayValue(new Models.Provider("","Codex 000000000000"));
            add(tr("服务","Provider"),line(provider,load));
            add(tr("模型","Model"),model);
            add(tr("推理强度","Reasoning"),effort);
            add("",line(login,cancel));
            status.setForeground(UIUtil.getContextHelpForeground());
            add("",status);
            var c=cell(0,0);c.weighty=1;c.weightx=1;panel.add(Box.createGlue(),c);
            model.addActionListener(e->{if(!updating)levels("");});
            provider.addActionListener(e->{
                if(updating||!(provider.getSelectedItem() instanceof Models.Provider next))return;
                if(catalog==null||next.id().equals(catalog.selected().id()))return;
                var before=catalog.selected();
                updating=true;provider.setSelectedItem(before);updating=false;
                fetch(next.id());
            });
            load.addActionListener(e->fetch(""));
            login.addActionListener(e->work(tr("正在登录…","Signing in…"),()->{
                var result=session.login(uri->{
                    if(cancelled||disposed)throw new IllegalStateException();
                    BrowserUtil.browse(uri);
                },()->cancelled||disposed);
                return ()->status.setText(loginStatus(result));
            }));
            release.addActionListener(e->work(tr("正在释放…","Releasing…"),()->{
                session.releaseToDesktop();
                return ()->status.setText(tr("已释放连接，原会话保留。","Connection released. The thread is preserved."));
            }));
            cancel.addActionListener(e->stop());
            reset();
        }
        private GridBagConstraints cell(int column,int top){
            var c=new GridBagConstraints();c.gridx=column;c.gridy=row;
            c.anchor=GridBagConstraints.LINE_START;c.insets=JBUI.insets(top,0,3,10);
            return c;
        }
        private void section(String title){
            var c=cell(0,row==0?0:18);c.gridwidth=2;c.fill=GridBagConstraints.HORIZONTAL;c.weightx=1;
            panel.add(new TitledSeparator(title),c);row++;
        }
        private void add(String name,JComponent value){
            var label=new JLabel(name);label.setLabelFor(value instanceof JPanel p&&p.getComponentCount()>0?p.getComponent(0):value);
            panel.add(label,cell(0,5));panel.add(value,cell(1,5));row++;
        }
        private static JPanel line(Component... items){
            var p=new JPanel();p.setOpaque(false);p.setLayout(new BoxLayout(p,BoxLayout.LINE_AXIS));
            for(var item:items){if(p.getComponentCount()>0)p.add(Box.createHorizontalStrut(JBUI.scale(8)));p.add(item);}
            return p;
        }
        private static JLabel muted(String message){
            var l=new JLabel(message);l.setForeground(UIUtil.getContextHelpForeground());return l;
        }
        private void reset(){
            if(working)return;
            language.setSelectedIndex("en".equals(Lang.preference())?1:0);
            style.setSelectedIndex(layer.literal?1:0);
            Models.Choice choice=session.choice();
            show(null,choice);
            status.setText(session.invalidChoice()?tr("原设置无效。请重新选择模型。","Select a model to replace the invalid setting."):" ");
        }
        private void show(Models.Catalog data,Models.Choice old){
            updating=true;catalog=data;
            var selected=data!=null?data.selected():old.provider().isEmpty()?DEFAULT:new Models.Provider(old.provider(),old.provider());
            provider.removeAllItems();
            if(data!=null)data.providers().forEach(provider::addItem);else provider.addItem(selected);
            provider.setSelectedItem(selected);
            model.setEditable(false);model.removeAllItems();model.addItem(AUTO);
            if(data!=null)data.models().forEach(model::addItem);
            boolean keep=!old.inherit()&&(old.provider().equals(selected.id())||
                    old.provider().isEmpty()&&selected.id().equals("openai"));
            displayed=keep?old:Models.INHERIT;
            if(keep){
                var entry=data==null?null:data.find(old.model());
                if(entry==null){
                    entry=new Models.Model(old.model(),old.model(),old.effort().isEmpty()?List.of():List.of(old.effort()),"",false);
                    model.addItem(entry);
                }
                model.setSelectedItem(entry);
            }
            model.setEditable(data!=null&&selected.custom());
            model.setPrototypeDisplayValue("Model 000000000000000000");
            levels(keep?old.effort():"");updating=false;sync();
        }
        private void levels(String chosen){
            effort.removeAllItems();effort.addItem(new Level(""));
            if(model.getSelectedItem() instanceof Models.Model m){
                for(var value:m.efforts())if(!value.isBlank())effort.addItem(new Level(value));
                if(!chosen.isEmpty()){
                    if(!m.efforts().contains(chosen))effort.addItem(new Level(chosen));
                    effort.setSelectedItem(new Level(chosen));
                }
            }
            effort.setEnabled(!working&&effort.getItemCount()>1);
        }
        private Models.Choice choice(){
            var p=(Models.Provider)provider.getSelectedItem();
            Object item=model.isEditable()?model.getEditor().getItem():model.getSelectedItem();
            String id=item instanceof Models.Model m?m.id():String.valueOf(item).strip();
            if(item==AUTO||id.isBlank()||model.isEditable()&&id.equals(AUTO.name()))return Models.INHERIT;
            if(model.isEditable()&&model.getSelectedItem() instanceof Models.Model selected&&selected.name().equals(id))
                id=selected.id();
            var level=(Level)effort.getSelectedItem();
            String value=level==null?"":level.value();
            if(displayed.model().equals(id)&&displayed.effort().equals(value))return displayed;
            var requested=new Models.Choice(p.id(),id,value);
            if(requested.equals(session.choice()))return requested;
            if(catalog==null)throw new IllegalArgumentException();
            return catalog.choose(id,value);
        }
        private String language(){return language.getSelectedIndex()==1?"en":"zh";}
        boolean modified(){
            try{return !language().equals(Lang.preference())||layer.literal!=(style.getSelectedIndex()==1)
                    ||!choice().equals(session.choice())||session.invalidChoice();}
            catch(IllegalArgumentException ex){return true;}
        }
        void apply() throws ConfigurationException {
            try{
                var next=choice();
                if(session.invalidChoice()||!next.equals(session.choice())){
                    if(working||layer.filling||layer.requestBusy())throw new ConfigurationException(Lang.t("上一轮尚未结束"));
                    session.prefer(next);
                    PropertiesComponent.getInstance().setValue(layer.binding()+".model",next.save());
                }
            }catch(IllegalArgumentException ex){throw new ConfigurationException(Lang.t("请核对模型和推理强度"));}
            if(!language().equals(Lang.preference()))Lang.language(language());
            layer.style(style.getSelectedIndex()==1);
        }
        private void fetch(String wanted){
            Models.Choice previous;
            try{previous=choice();}catch(IllegalArgumentException bad){previous=session.choice();}
            final var saved=previous;
            work(tr("正在读取模型…","Loading models…"),()->{
                var result=session.catalog(wanted.isEmpty()?saved.provider():wanted);
                return ()->{show(result,saved);status.setText(result.account());};
            });
        }
        private void sync(){
            provider.setEnabled(!working&&provider.getItemCount()>1);
            model.setEnabled(!working&&(model.isEditable()||model.getItemCount()>1));
            effort.setEnabled(!working&&effort.getItemCount()>1);
            var id=session.id();
            identity.setText(Session.validId(id)?"…"+id.substring(Math.max(0,id.length()-8)):tr("尚未创建","None"));
            release.setVisible(session.ownsWriter());release.setEnabled(!working);
            load.setEnabled(!working);login.setEnabled(!working);cancel.setVisible(working);
        }
        private void work(String text,Callable<Runnable> task){
            if(working||disposed)return;
            if(!TrustedProjects.isProjectTrusted(layer.project)){
                status.setText(tr("请先信任此工程。","Trust this project first."));return;
            }
            if(layer.filling||layer.requestBusy()){
                status.setText(Lang.t("上一轮尚未结束"));return;
            }
            working=layer.configuring=true;cancelled=false;
            status.setText(text);sync();
            Thread.startVirtualThread(()->{
                Runnable update;
                try{update=cancelled||disposed?()->{}:task.call();}
                catch(Exception ex){update=()->status.setText(ex instanceof CodexLogin.MissingCli?
                    tr("未找到 Codex CLI。","Codex CLI not found."):tr("连接失败，请检查 Codex 配置。","Connection failed. Check the Codex settings."));}
                var finish=update;
                SwingUtilities.invokeLater(()->{
                    working=layer.configuring=false;
                    if(disposed||layer.dead||layer.project.isDisposed())return;
                    if(cancelled)status.setText(Lang.t("已取消"));else finish.run();
                    sync();
                });
            });
        }
        private void stop(){if(working&&!cancelled){cancelled=true;session.stop();}}
        void dispose(){disposed=true;stop();}
    }
    static String loginStatus(CodexLogin.Result state){
        return switch(state){
            case CONNECTED -> Lang.t("ChatGPT 已登录");
            case API_KEY -> Lang.t("已配置 API Key");
            case MANAGED -> Lang.t("本机服务已连接");
            case CANCELLED -> Lang.t("登录已取消");
            case MISSING -> tr("未找到 Codex CLI。","Codex CLI not found.");
            case BROWSER -> tr("无法打开浏览器。","Could not open the browser.");
            case TIMEOUT -> tr("登录超时。","Sign-in timed out.");
            case OTHER_WINDOW -> tr("其他窗口正在登录。","Sign-in is in progress in another window.");
            case UNSUPPORTED -> tr("请更新 Codex CLI。","Update the Codex CLI.");
            default -> tr("登录失败。","Sign-in failed.");
        };
    }
}
