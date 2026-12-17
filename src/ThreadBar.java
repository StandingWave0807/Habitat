package habitat;

import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.net.URI;
import java.util.Objects;
import java.util.function.Consumer;
import static habitat.Ink.*;

/** Sidebar identity is local. Only an explicit click opens a verified existing thread. */
final class ThreadBar extends JPanel {
    @FunctionalInterface interface Opener { void open(URI target) throws Exception; }
    final JLabel caption=label("",12,sub,false);
    final Key actions=key("fold","会话操作",this::showActions);
    final JPopupMenu menu=new JPopupMenu();
    final JMenuItem open=menu.add("在 Codex 中打开");
    final JMenuItem copy=menu.add("复制完整会话 ID");
    private final Opener opener;
    private final Consumer<String> clipboard;
    private String id, title;
    private final Timer reset=new Timer(2200,e->display());

    ThreadBar(Opener open){
        this(open,
             value->Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(value),null));
    }

    ThreadBar(Opener opener,Consumer<String> clipboard){
        super(new BorderLayout(s(4),0));
        this.opener=opener;
        this.clipboard=clipboard;
        setOpaque(false);
        setBorder(pad(0,16,0,0));
        reset.setRepeats(false);
        open.addActionListener(e->openThread());
        copy.addActionListener(e->copyId());
        add(caption);
        add(actions,BorderLayout.EAST);
        display();
    }

    private void showActions(){
        if(!Session.validId(id))return;
        menu.show(actions,actions.getWidth()-menu.getPreferredSize().width,actions.getHeight());
    }

    void sync(String current,String name){
        if(Objects.equals(current,id)&&Objects.equals(title,name))return;
        menu.setVisible(false);
        id=current;
        open.setEnabled(Session.validId(id));
        title=name;
        reset.stop();
        display();
    }

    private void display(){
        boolean linked=Session.validId(id);
        actions.setVisible(linked);
        copy.setEnabled(linked);
        actions.glyph="fold";actions.repaint();
        caption.setForeground(sub);
        if(!linked){
            caption.setText(id==null?"首次发送后创建会话":"会话 ID 无效 · 已保留绑定");
            caption.setToolTipText(null);
            return;
        }
        String suffix=id.substring(id.length()-8);
        String name=title==null?"":title.strip().replaceAll("\\p{Cntrl}+"," ");
        String tail=" · "+suffix;
        if(name.endsWith(tail))name=name.substring(0,name.length()-tail.length());
        caption.setText(name.isBlank()?"工程会话":name);
        caption.setToolTipText("Codex · "+(name.isBlank()?"":name+" · ")+id);
        open.setText("在 Codex 中打开 · "+suffix);
        open.setToolTipText("在 Codex 桌面端打开 · "+id);
        open.getAccessibleContext().setAccessibleName("在 Codex 中打开会话 "+suffix);
    }

    private void openThread(){
        if(!Session.validId(id))return;
        try{opener.open(URI.create("codex://threads/"+id));}
        catch(Exception failed){notice("打开失败 · 可复制会话 ID",true);}
    }

    private void copyId(){
        if(!Session.validId(id))return;
        try{
            clipboard.accept(id);actions.glyph="tick";actions.repaint();
            notice("已复制会话 ID",false);
        }catch(RuntimeException failed){notice("剪贴板不可用",true);}
    }

    private void notice(String message,boolean error){
        caption.setText(message);caption.setForeground(error?coral:mint);
        reset.restart();
    }
}
