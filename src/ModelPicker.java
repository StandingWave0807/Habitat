package habitat;

import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import javax.swing.*;
import java.awt.*;
import java.util.Objects;
import static habitat.Ink.*;

/** One native, project-local picker. Only opening or refreshing it requests catalog metadata. */
final class ModelPicker {
    final Workbench desk;
    final MapWindow.Panel ui;
    final Key button=new Key("模型","model","选择模型与推理强度",25,this::open);
    final JPanel panel=clear(new BorderLayout(0,s(10)));
    final JLabel account=label("",12,sub,false);
    final JComboBox<Models.Provider> provider=new JComboBox<>();
    final JComboBox<Models.Model> model=new JComboBox<>();
    final JComboBox<Level> effort=new JComboBox<>();
    final JTextArea info=Workbench.area();
    final JCheckBox consent=new JCheckBox();
    final Key login=new Key("登录 Codex",null,"在浏览器中登录 Codex",26,this::login);
    private void login(){close();desk.firstRun.start();}
    final Key refresh=new Key("刷新",null,"重新读取 Codex 的可用模型",26,()->fetch(selectedProvider()));
    final Key apply=new Key("应用","tick","从下次发送起应用到本工程",31,this::save);
    final Key inherit=new Key("沿用会话",null,"不再指定模型和强度，保留会话上一次设置",29,()->commit(Models.INHERIT));
    Models.Catalog catalog;
    JBPopup popup;
    boolean updating,loading;
    record Level(String value){
        @Override public String toString(){return Models.level(value);}
    }
    ModelPicker(Workbench desk){
        this.desk=desk;ui=desk.ui;
        button.quiet=true;
        var header=heading("spark","模型设置","");
        header.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0,0,s(1),0,line),pad(0,0,7,0)));
        var right=row();right.add(account);right.add(Box.createHorizontalStrut(s(6)));right.add(refresh);
        login.on(true);login.setVisible(false);
        right.add(login);
        header.add(right,BorderLayout.EAST);
        var fields=clear(new GridBagLayout());
        int n=0;
        for(var field:new JComboBox<?>[]{provider,model,effort}){
            var caption=label(new String[]{"服务","模型","推理强度"}[n],12,sub,false);
            caption.setLabelFor(field);
            field.setOpaque(false);field.setFont(font(13,false));field.setMaximumRowCount(10);
            field.setPreferredSize(new Dimension(s(244),s(31)));
            var c=new GridBagConstraints();c.gridy=n++;c.gridx=0;c.anchor=GridBagConstraints.WEST;
            c.insets=new Insets(s(4),0,s(4),s(14));fields.add(caption,c);
            c.gridx=1;c.fill=GridBagConstraints.HORIZONTAL;c.weightx=1;c.insets.right=0;
            fields.add(field,c);
        }
        var foot=clear(new BorderLayout(0,s(4)));
        info.setForeground(sub);info.setFont(font(12,false));info.setRows(2);
        info.setPreferredSize(new Dimension(s(336),s(40)));
        consent.setOpaque(false);consent.setFont(font(12,false));consent.setForeground(text);
        consent.setText("允许此服务接收工程会话历史与后续内容");
        var actions=row();
        actions.add(inherit);actions.add(Box.createHorizontalGlue());
        actions.add(new Key("取消",null,"放弃更改",29,this::close));
        actions.add(Box.createHorizontalStrut(s(6)));actions.add(apply);apply.primary=true;
        foot.add(info,BorderLayout.NORTH);foot.add(consent);foot.add(actions,BorderLayout.SOUTH);
        panel.setOpaque(true);panel.setBackground(paper);panel.setBorder(pad(12,15,12,15));
        panel.add(header,BorderLayout.NORTH);panel.add(fields);panel.add(foot,BorderLayout.SOUTH);
        panel.setPreferredSize(new Dimension(s(372),s(295)));
        provider.addActionListener(e->{if(!updating&&!loading)fetch(selectedProvider());});
        model.addActionListener(e->{if(!updating&&!loading)levels();});
        consent.addActionListener(e->enabled());
        inherit.setToolTipText("沿用当前 Codex 会话设置，已生效的选择保持不变");
    }
    String key(){return ui.binding+".model";}
    int labelWidth(){return button.getFontMetrics(button.getFont()).stringWidth(button.getText())+s(35);}
    void sync(){
        var session=ui.session;var choice=session.choice();
        boolean routed=!session.routedModel().isEmpty();
        String caption=session.invalidChoice()?"重选模型":routed?"改用 "+session.routedModel():
                choice.inherit()?"模型":choice.model()+(choice.effort().isEmpty()?"":" · "+Models.level(choice.effort()));
        caption=fit(button.getFontMetrics(button.getFont()),caption,Math.max(s(64),desk.getWidth()/2-s(50)));
        if(!button.getText().equals(caption))button.setText(caption);
        String help=(session.invalidChoice()?"重选模型":"模型设置")+" · "+session.modelInfo();
        button.setToolTipText(help);button.getAccessibleContext().setAccessibleName(help);
        button.on(routed||!choice.inherit()||session.invalidChoice());
        button.setEnabled(!ui.busy&&!desk.picker.working&&!desk.flow.scope.checking);
    }
    void close(){if(popup!=null&&!popup.isDisposed())popup.cancel();popup=null;}
    private String selectedProvider(){
        var selected=(Models.Provider)provider.getSelectedItem();
        return selected==null?"":selected.id();
    }
    void open(){
        if(ui.busy||loading||ui.disposed)return;
        if(!TrustedProjects.isProjectTrusted(ui.project)){ui.state.setText("请在可信工程中选择模型");return;}
        close();catalog=null;consent.setSelected(false);consent.setVisible(false);
        popup=JBPopupFactory.getInstance().createComponentPopupBuilder(panel,model)
                .setRequestFocus(true).setMovable(true).setCancelOnClickOutside(true).setBorderColor(line).createPopup();
        popup.showUnderneathOf(button);
        fetch(ui.session.provider());
    }
    private void fetch(String preferred){
        if(loading||ui.busy||popup==null||popup.isDisposed()||ui.disposed||!TrustedProjects.isProjectTrusted(ui.project))return;
        loading=ui.busy=desk.connecting=true;ui.cancelled=false;
        consent.setSelected(false);consent.setVisible(false);account.setText("");login.setVisible(false);
        catalog=null;info.setText("正在读取 Codex 的可用模型…");enabled();
        ui.state.setText("正在读取模型列表");desk.sync();
        var active=popup;
        Thread.startVirtualThread(()->{
            Models.Catalog loaded=null;
            try{loaded=ui.session.catalog(preferred);}catch(Exception ignored){}
            var result=loaded;
            ui.editorEvents.execute(()->{
                if(ui.disposed||ui.project.isDisposed())return;
                loading=ui.busy=desk.connecting=false;
                boolean cancelled=ui.cancelled;ui.cancelled=false;
                ui.state.setText(cancelled?"已取消":result==null?"模型列表不可用":"已读取模型列表");
                desk.sync();
                if(popup!=active||active.isDisposed())return;
                if(cancelled||result==null){
                    info.setText(cancelled?"已取消，原设置保持不变。":"读取失败，请检查 Codex 登录状态和服务配置后刷新。");
                    login.setVisible(!cancelled);panel.revalidate();enabled();return;
                }
                display(result);
            });
        });
    }
    private void display(Models.Catalog data){
        catalog=data;updating=true;
        try{
            var current=ui.session.choice();
            boolean signedOut=!data.selected().custom()&&Models.Account.SIGNED_OUT.label.equals(data.account());
            login.setVisible(signedOut);
            account.setText(signedOut?"":data.selected().custom()?"自定义服务":data.account());
            provider.removeAllItems();
            data.providers().forEach(provider::addItem);
            provider.setSelectedItem(data.selected());
            model.setEditable(false);model.removeAllItems();
            data.models().forEach(model::addItem);
            String wanted=current.inherit()?ui.session.reportedModel():current.model();
            boolean same=ui.session.provider().isBlank()||ui.session.provider().equals(data.selected().id());
            var match=same?data.find(wanted):null;
            var suggested=data.models().stream().filter(Models.Model::recommended).findFirst().orElse(null);
            model.setSelectedItem(match!=null?match:!same||current.inherit()?suggested:null);
            if(data.selected().custom()){
                model.setEditable(true);
                if(same&&match==null&&!current.inherit())model.setSelectedItem(wanted);
            }
            boolean change=!data.selected().id().equals(ui.session.provider());
            consent.setVisible(change&&(ui.session.id()!=null||data.selected().custom()));
        }finally{updating=false;}
        levels();
    }
    private void levels(){
        if(catalog==null)return;
        var selected=model.getSelectedItem();
        var entry=selected instanceof Models.Model m?m:null;
        effort.removeAllItems();
        if(entry!=null)entry.efforts().forEach(e->effort.addItem(new Level(e)));
        String selectedLevel=entry==null?"":entry.suggested();
        if(entry!=null){
            var choice=ui.session.choice();
            String old=choice.inherit()?ui.session.reportedEffort():choice.effort();
            if(entry.id().equals(choice.inherit()?ui.session.reportedModel():choice.model())&&
                    entry.efforts().contains(old))selectedLevel=old;
        }
        if(selectedLevel.isBlank())effort.insertItemAt(new Level(""),0);
        effort.setSelectedItem(new Level(selectedLevel));
        if(login.isVisible()){
            info.setText("登录后可使用本机 Codex 提问和改写代码。");
            enabled();panel.revalidate();panel.repaint();return;
        }
        String hint=entry!=null?entry.id():catalog.selected().custom()?"可输入服务支持的模型 ID":"请选择可用模型";
        info.setText(hint+"\n"+(consent.isVisible()?"切换服务可能共享会话历史。确认后于下次发送时生效。":"仅用于本工程，下次发送时生效。"));
        enabled();panel.revalidate();panel.repaint();
    }
    private void enabled(){
        refresh.setEnabled(!loading);inherit.setEnabled(!loading);
        provider.setEnabled(!loading&&provider.getItemCount()>1);
        model.setEnabled(!loading&&catalog!=null);
        effort.setEnabled(!loading&&catalog!=null&&effort.getItemCount()>1);
        apply.setEnabled(!loading&&!login.isVisible()&&catalog!=null&&(!consent.isVisible()||consent.isSelected())&&
                (model.isEditable()||model.getSelectedItem()!=null));
    }
    private void save(){
        if(catalog==null||ui.busy||loading||login.isVisible()||consent.isVisible()&&!consent.isSelected())return;
        Object selected=model.isEditable()?model.getEditor().getItem():model.getSelectedItem();
        String name=selected instanceof Models.Model m?m.id():Objects.toString(selected,"").strip();
        if(model.getSelectedItem() instanceof Models.Model m&&m.name().equals(name))name=m.id();
        var level=(Level)effort.getSelectedItem();
        try{commit(catalog.choose(name,level==null||catalog.find(name)==null?"":level.value()));}
        catch(IllegalArgumentException failed){info.setText(failed.getMessage());}
    }
    private void commit(Models.Choice next){
        if(ui.disposed||ui.busy||!TrustedProjects.isProjectTrusted(ui.project))return;
        try{ui.session.prefer(next);}catch(IllegalStateException busy){info.setText(busy.getMessage());return;}
        if(next.inherit())ui.prefs.unsetValue(key());else ui.prefs.setValue(key(),next.save());
        close();ui.state.setText(next.inherit()?"沿用会话当前设置":"已选择模型 · 下次发送生效");desk.sync();
    }
}
