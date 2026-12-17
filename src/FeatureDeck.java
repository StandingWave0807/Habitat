package habitat;

import java.awt.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;
import static habitat.Ink.*;
import static habitat.AtlasData.*;

/** Native sidebar surface shared by scope review, running tasks, and local history. */
final class FeatureDeck extends JPanel {
    final JLabel caption=label("",15,text,true),hint=label("",12,sub,false);
    final JPanel content=new Column();
    final JPanel foot=new JPanel(new FlowLayout(FlowLayout.LEFT,s(2),s(2)));
    final JScrollPane scroll=Ink.scroll(content);
    final Key close;
    final Set<Anchor> checked=new LinkedHashSet<>();
    final List<JCheckBox> checks=new ArrayList<>();
    final List<Anchor> anchors=new ArrayList<>();
    final Runnable refresh;
    final Consumer<Anchor> reveal;
    Node node;
    boolean review;

    static class Column extends JPanel implements Scrollable {
        Column(){super(null);setOpaque(false);}
        public Dimension getPreferredScrollableViewportSize(){return new Dimension(s(208),s(182));}
        public boolean getScrollableTracksViewportWidth(){return true;}
        public boolean getScrollableTracksViewportHeight(){return false;}
        public int getScrollableUnitIncrement(Rectangle r,int o,int d){return s(24);}
        public int getScrollableBlockIncrement(Rectangle r,int o,int d){return Math.max(s(30),r.height-s(20));}
        int arrange(int width,boolean place){
            int y=0;
            for(Component component:getComponents()){
                int height;
                if(component instanceof JTextArea area){
                    area.setSize(width,Short.MAX_VALUE);
                    height=area.getPreferredSize().height+s(2);
                }else height=component.getPreferredSize().height;
                if(place)component.setBounds(0,y,width,height);
                y+=height;
            }
            return y;
        }
        @Override public void doLayout(){arrange(getWidth(),true);}
        @Override public Dimension getPreferredSize(){
            int width=Math.max(s(100),getParent()==null?s(210):getParent().getWidth());
            return new Dimension(width,arrange(width,false));
        }
    }
    FeatureDeck(Runnable refresh,Consumer<Anchor> reveal,Runnable hide){
        super(new BorderLayout(0,s(5)));this.refresh=refresh;this.reveal=reveal;
        setOpaque(false);setBorder(pad(0,13,0,10));
        close=key("right","返回对话，不发送",hide);
        var header=clear(new BorderLayout());
        header.add(caption);header.add(close,BorderLayout.EAST);
        header.add(hint,BorderLayout.SOUTH);add(header,BorderLayout.NORTH);
        add(scroll);scroll.getVerticalScrollBar().setUnitIncrement(s(20));
        foot.setOpaque(false);add(foot,BorderLayout.SOUTH);
    }
    void reset(String name){
        caption.setText(name);caption.setToolTipText("功能 · "+name);
        checked.clear();anchors.clear();checks.clear();content.removeAll();foot.removeAll();
        scroll.getViewport().setViewPosition(new Point());
    }
    void line(String value,Color color){
        if(value==null||value.isBlank())return;
        var t=new JTextArea(value);t.setFont(font(12,false));t.setForeground(color);
        t.setLineWrap(true);t.setWrapStyleWord(true);t.setEditable(false);t.setOpaque(false);
        t.setBorder(pad(5,2,6,6));t.setAlignmentX(0);
        content.add(t);
    }
    Key action(String title,String glyph,Runnable run){
        var k=new Key(title,glyph,title,28,run);foot.add(k);return k;
    }
    void range(Anchor a,String status,Color color,boolean allowCheck,List<String> logic){
        boolean live=status.equals("撰写中");
        var card=new Round(10,live?hi:field,live?tint:line,new BorderLayout(s(4),0));
        card.setBorder(pad(6,7,6,6));card.setAlignmentX(0);

        if(allowCheck){
            var c=new JCheckBox();c.setOpaque(false);c.setSelected(checked.contains(a));checks.add(c);anchors.add(a);
            c.setToolTipText("仅共享所选范围 · "+a.caption());
            c.getAccessibleContext().setAccessibleName("选取 "+a.caption());
            c.addActionListener(e->{
                if(c.isSelected()&&checked.size()>=FeatureTask.MAX){
                    c.setSelected(false);hint.setText("单次最多选择 "+FeatureTask.MAX+" 段");return;
                }
                if(c.isSelected())checked.add(a);else checked.remove(a);
                counts();refresh.run();
            });
            card.add(c,BorderLayout.WEST);
        }
        var details=clear(new BorderLayout(0,s(2)));
        String file=a.path().substring(a.path().lastIndexOf('/')+1);
        var heading=label(a.label().isBlank()?file:a.label(),13,text,true);
        heading.setToolTipText("关联 · "+a.caption());
        details.add(heading,BorderLayout.NORTH);
        var tag=label((status.isBlank()?"":TaskMemory.phaseLabel(status)+"   ·   ")+file+(a.digest().isEmpty()?"":"    L"+a.first()+(a.first()==a.last()?"":"–"+a.last())),11,color,false);
        tag.setToolTipText("位置 · "+a.range());details.add(tag);
        card.add(details);
        card.add(key("alias","查看 "+a.caption(),()->reveal.accept(a)),BorderLayout.EAST);
        if(!logic.isEmpty()){
            var list=clear(new GridLayout(0,1,0,s(3)));list.setBorder(pad(8,2,3,1));
            for(int i=0;i<logic.size();i++){
                var l=label((i+1)+"    "+logic.get(i),12,live?text:sub,false);
                l.setToolTipText("步骤 "+(i+1)+" · "+logic.get(i));list.add(l);
            }
            card.add(list,BorderLayout.SOUTH);
        }
        content.add(card);content.add(Box.createVerticalStrut(s(7)));
    }
    void counts(){
        hint.setText(checked.isEmpty()?"仅讨论设计   ·   不附带源码":"已选 "+checked.size()+" 段   ·   仅发送勾选范围");
        hint.setToolTipText("忽略其他选区和已打开的源码，发送时核对当前文档");
    }
    void choose(Node n,Map<Anchor,Anchor> available,Collection<Anchor> initial){
        node=n;review=true;reset(n.title);close.setVisible(true);
        line(n.description,sub);
        for(var a:available.values()){
            boolean ok=FeatureTask.eligible(a);
            if(ok&&initial.contains(a)&&checked.size()<FeatureTask.MAX)checked.add(a);
            range(a,ok?"":"仅定位",ok?sub:amber,ok,List.of());
        }
        if(anchors.isEmpty())line("请在编辑器中选择代码，然后在工程图中关联选区。",muted);
        else line("仅发送所选代码段，包含未保存的修改。",muted);
        counts();revalidate();repaint();
    }
    void progress(TaskMemory.Task task,boolean running){
        int previous=scroll.getVerticalScrollBar().getValue();
        boolean keepPosition=!review&&task.feature.equals(caption.getText());
        review=false;reset(task.feature);close.setVisible(!running);
        int finished=0;
        for(var p:task.parts)if(List.of("待核验","已核验","未改动","已还原").contains(p.phase))finished++;
        hint.setText((running?"进行中":TaskMemory.phaseLabel(task.phase))+"   /   "+finished+" 处已处理，共 "+task.parts.size()+" 处");
        line(task.title,sub);
        for(String decision:task.decisions)line("决策  ·"+decision,tint);
        int active=-1;
        for(var p:task.ordered()){
            Color color=switch(p.phase){
                case "已核验","未改动" -> mint;
                case "待核验" -> amber;
                case "撰写中" -> tint;
                case "需检查","有冲突" -> coral;
                case "已叫停" -> amber;
                default -> sub;
            };
            if("撰写中".equals(p.phase))active=content.getComponentCount();
            range(p.position,p.phase,color,false,p.logic);
        }
        revalidate();repaint();
        int focus=active;
        SwingUtilities.invokeLater(()->{
            if(review)return;
            if(focus>=0&&focus<content.getComponentCount())content.scrollRectToVisible(content.getComponent(focus).getBounds());
            else if(keepPosition)scroll.getVerticalScrollBar().setValue(previous);
        });
    }
}