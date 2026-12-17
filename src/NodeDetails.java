package habitat;

import javax.swing.*;
import java.awt.*;
import java.util.List;
import java.util.function.Consumer;
import static habitat.AtlasData.*;
import static habitat.Ink.*;

/** Source links live next to the graph. The IDE owns the only code editor. */
final class NodeDetails extends JPanel {
    private final Consumer<Anchor> open;
    private final Consumer<Node> discuss;
    private final JLabel title=label("",17,text,true);
    private final JLabel phase=label("",12,tint,false);
    private final JLabel count=label("",12,sub,true);
    private final JTextArea description=new JTextArea();
    final JPanel links=clear(new GridLayout(0,1,0,s(5)));
    final JScrollPane scroll;
    final Key ask;
    private Node shown;
    private String name,body;
    private int stage;
    private List<Anchor> items=List.of();

    NodeDetails(Consumer<Anchor> open,Consumer<Node> discuss,Runnable close){
        super(new BorderLayout());
        this.open=open;this.discuss=discuss;
        setBackground(field);
        setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0,s(1),0,0,line),pad(10,14,14,14)));
        var head=clear(new BorderLayout());
        head.add(phase);
        head.add(key("right","收起功能详情",close),BorderLayout.EAST);
        add(head,BorderLayout.NORTH);
        var info=clear(new BorderLayout());
        title.setBorder(pad(7,0,9,0));
        info.add(title,BorderLayout.NORTH);
        description.setEditable(false);description.setOpaque(false);
        description.setLineWrap(true);description.setWrapStyleWord(true);description.setBorder(null);
        description.setFont(font(14,false));description.setForeground(sub);
        info.add(description);
        count.setBorder(pad(22,0,9,0));
        info.add(count,BorderLayout.SOUTH);
        var doc=new JPanel(new BorderLayout()){
            @Override public Dimension getPreferredSize(){
                int w=Math.max(s(100),getParent()==null?s(220):getParent().getWidth());
                description.setSize(w,Short.MAX_VALUE);
                return new Dimension(w,super.getPreferredSize().height);
            }
        };
        doc.setOpaque(false);
        doc.add(info,BorderLayout.NORTH);
        var body=clear(new BorderLayout());
        body.add(links,BorderLayout.NORTH);
        doc.add(body);
        scroll=Ink.scroll(doc);scroll.getVerticalScrollBar().setUnitIncrement(s(18));
        add(scroll);
        var foot=row();foot.setBorder(pad(10,0,0,0));
        ask=new Key("讨论当前功能","ask","将功能和关联位置添加至草稿，不自动发送",31,()->{
            if(shown!=null)discuss.accept(shown);
        });
        ask.on(true);foot.add(ask);add(foot,BorderLayout.SOUTH);
        setVisible(false);
    }
    void showNode(Node node){
        if(node==null){shown=null;setVisible(false);return;}
        if(shown==node && name.equals(node.title) && body.equals(node.description) &&
           stage==node.state && items.equals(node.anchors))return;
        shown=node;name=node.title;body=node.description;stage=node.state;items=List.copyOf(node.anchors);
        phase.setText((node.note?"便签":"功能")+"   /   "+STATES[stage]);
        title.setText(name);title.setToolTipText("「"+name+"」");
        description.setText(body.isBlank()?"暂无说明。右键单击节点可记录职责和设计决策。":body);
        description.setCaretPosition(0);
        count.setText(items.isEmpty()?"尚未关联源码":"关联源码   "+items.size());
        links.removeAll();
        for(Anchor a:items)links.add(link(a));
        setVisible(true);revalidate();repaint();
        scroll.getViewport().setViewPosition(new Point());
    }
    private JButton link(Anchor a){
        var button=new JButton();
        button.setLayout(new BorderLayout(s(5),0));button.setContentAreaFilled(false);
        button.setOpaque(false);button.setRolloverEnabled(true);
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        var card=new Round(9,paper,line,new BorderLayout());
        button.setBorder(null);
        card.setBorder(pad(8,10,8,10));
        String file=a.path().substring(a.path().lastIndexOf('/')+1);
        var textBlock=clear(new BorderLayout(0,s(4)));
        textBlock.add(label(a.label().isBlank()?file:a.label(),13,text,true),BorderLayout.NORTH);
        String lines=a.digest().isEmpty()?"文件":("L"+a.first()+(a.last()==a.first()?"":"–"+a.last()));
        textBlock.add(label(file+"   ·   "+lines,12,sub,false));
        var icon=label("",12,tint,false);icon.setIcon(new Iconic("alias",tint,15));
        card.add(textBlock);card.add(icon,BorderLayout.EAST);button.add(card);
        button.setToolTipText("打开 "+a.caption());
        button.getAccessibleContext().setAccessibleName("打开 "+a.caption());
        button.addChangeListener(e->{
            boolean hot=button.getModel().isRollover()||button.getModel().isPressed();
            card.fill=hot?hi:paper;card.stroke=hot?tint:line;card.repaint();
        });
        button.addActionListener(e->open.accept(a));
        return button;
    }
}
