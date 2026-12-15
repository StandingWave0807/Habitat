package habitat;

import com.intellij.ui.JBColor;
import com.intellij.util.ui.JBUI;

import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.event.*;
import javax.swing.text.DefaultEditorKit;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.util.function.*;
import static java.awt.RenderingHints.*;

/** Shared native controls for the tool window and the two in-editor questions. */
final class Ink {
    private Ink(){}
    static int s(int x){return JBUI.scale(x);}
    static Color tone(int light,int dark){return new JBColor(light,dark);}
    static final Color paper=tone(0xF9FAFC,0x1E2025), field=tone(0xFFFFFF,0x282B32),
        line=tone(0xDDE1EA,0x363942), edge=tone(0xCBD1DE,0x484D59),
        text=tone(0x202735,0xE3E6ED), sub=tone(0x606C80,0xABB2C1),
        muted=tone(0x69778C,0x969FB2), tint=tone(0x6745B8,0xC0A6FF),
        hi=tone(0xEAEDFF,0x343B58), blue=tone(0x245FA8,0x85BFFF),
        inverse=tone(0xffffff,0x1B2245), mint=tone(0x167E69,0x71D7B5),
        hover=tone(0xECEFF6,0x343741), coral=tone(0xB44635,0xFFA588),
        amber=tone(0x9E5C17,0xF1BA78);
    static Color semantic(String title,String role){
        if(role.equals("link")||role.equals("callSite"))return tone(0x006D80,0x79D8E8);
        if(role.equals("error")||title.matches(".*(失败|异常|冲突|错误).*"))return coral;
        if(title.startsWith("已写入"))return mint;
        if(title.startsWith("内容未变"))return muted;
        if(role.equals("branch")||title.matches(".*(判断|如果|否则|等待|条件).*"))return amber;
        if(role.equals("output")||title.matches(".*(成功|完成|输出|返回).*"))return mint;
        if(title.matches(".*(读取|接收|输入|获取).*"))return blue;
        return role.equals("detail")?sub:tint;
    }
    static final Font zh=new Font("Microsoft YaHei UI", Font.PLAIN,13);
    static Font font(int pt,boolean bold){
        var f=UIManager.getFont("Label.font");
        var base=zh.getFamily().equalsIgnoreCase("Dialog")?f:zh;
        return base.deriveFont(bold?Font.BOLD:Font.PLAIN,Math.max(11f,Math.max(s(13),f.getSize2D())*pt/13f));
    }
    static Graphics2D pen(Graphics g){
        var p=(Graphics2D)g.create();
        p.setRenderingHint(KEY_ANTIALIASING,VALUE_ANTIALIAS_ON);
        p.setRenderingHint(KEY_TEXT_ANTIALIASING,VALUE_TEXT_ANTIALIAS_ON);
        p.setRenderingHint(KEY_STROKE_CONTROL,VALUE_STROKE_PURE);return p;
    }
    // 两类编辑器说明共用排版结果，测量高度和绘制时使用相同的换行位置。
    // 说明和操作条跟着可见区域的左边缘，正文滚动不应裁掉说明或改变按钮命中。
    static Rectangle guideBounds(com.intellij.openapi.editor.Inlay<?> mark,Rectangle box){
        if(box==null)return null;
        int left=mark.getEditor().getScrollingModel().getHorizontalScrollOffset();
        if(box.x>=left)return box;
        return new Rectangle(left,box.y,box.width,box.height);
    }
    static int explanationWidth(com.intellij.openapi.editor.Editor editor){
        int view=editor.getScrollingModel().getVisibleArea().width;
        if(view<=0)view=editor.getComponent().getWidth()-s(60);
        return Math.max(s(64),(view>0?view:s(420))-s(10));
    }
    static final class Explanation {
        final Font body=font(13,false),tag=font(11,true);
        final java.util.List<String> rows=new java.util.ArrayList<>();
        final String title;
        final int inset,step,width;
        Explanation(Component view,int available,int lineHeight,String title,String[] paragraphs,int limit){
            this.title=title;
            var fm=view.getFontMetrics(body);
            inset=s(19)+(title.isEmpty()?0:view.getFontMetrics(tag).stringWidth(title)+s(20));
            step=Math.max(lineHeight,Math.max(s(21),fm.getHeight()+s(3)));
            int room=Math.max(s(20),available-inset-s(16));
            wrap(fm,room,paragraphs,limit,rows);
            width=available;
        }
        static int wrap(FontMetrics fm,int room,String[] paragraphs,int limit,java.util.List<String> rows){
            int longest=0;
            outer:for(String paragraph:paragraphs){
                String rest=paragraph.strip();
                while(!rest.isEmpty()){
                    if(rows.size()==limit){
                        String last=rows.remove(limit-1);
                        while(!last.isEmpty()&&fm.stringWidth(last+"…")>room)
                            last=last.substring(0,last.offsetByCodePoints(last.length(),-1));
                        rows.add(last+"…");longest=room;break outer;
                    }
                    int end=0,space=0,used=0;
                    while(end<rest.length()){
                        int cp=rest.codePointAt(end);
                        used+=fm.charWidth(cp);
                        if(used>room&&end>0)break;
                        end+=Character.charCount(cp);
                        if(Character.isWhitespace(cp))space=end;
                    }
                    if(end<rest.length()&&space>end*2/3&&Character.isLetterOrDigit(rest.charAt(end))
                            &&rest.charAt(end)<128)end=space;
                    String row=rest.substring(0,end).stripTrailing();
                    rows.add(row);
                    longest=Math.max(longest,fm.stringWidth(row));
                    rest=rest.substring(end).stripLeading();
                }
            }
            return longest;
        }
        int height(){return step*Math.max(1,rows.size())+s(10);}
        void paint(Graphics graphics,Rectangle bounds,Color accent){
            var g=pen(graphics);
            try{
                g.translate(bounds.x,bounds.y);
                int w=Math.min(bounds.width,width),h=Math.min(bounds.height,height());
                g.clipRect(0,0,w,h);
                g.setColor(new Color(accent.getRed(),accent.getGreen(),accent.getBlue(),17));
                g.fillRoundRect(s(3),s(2),w-s(6),h-s(4),s(10),s(10));
                g.setColor(accent);
                g.fillRoundRect(s(9),s(8),s(2),h-s(16),s(2),s(2));
                int mid=s(5)+step/2;
                if(!title.isEmpty()){
                    g.setFont(tag);
                    var fm=g.getFontMetrics();
                    g.drawString(title,s(19),mid+(fm.getAscent()-fm.getDescent())/2);
                }
                g.setFont(body);g.setColor(text);
                var fm=g.getFontMetrics();
                for(String row:rows){
                    g.drawString(row,inset,mid+(fm.getAscent()-fm.getDescent())/2);
                    mid+=step;
                }
            }finally{g.dispose();}
        }
    }
    static Border pad(int t,int l,int b,int r){return JBUI.Borders.empty(t,l,b,r);}
    static JPanel clear(LayoutManager layout){var row=new JPanel(layout);row.setOpaque(false);return row;}
    static JPanel row(){var c=clear(null);c.setLayout(new BoxLayout(c,BoxLayout.X_AXIS));return c;}
    static JLabel label(String text,int size,Color c,boolean bold){
        var l=new JLabel(text);
        l.putClientProperty("html.disable",true);l.setFont(font(size,bold));l.setForeground(c);return l;
    }
    static void poly(Graphics2D g,double... pts) {
        Path2D p=new Path2D.Double();p.moveTo(pts[0],pts[1]);
        for(int i=2;i<pts.length;i+=2)p.lineTo(pts[i],pts[i+1]);
        g.draw(p);
    }
    record Iconic(String name,Color color,int size) implements Icon {
        public int getIconWidth(){return s(size);}
        public int getIconHeight(){return s(size);}
        public void paintIcon(Component component,Graphics graphics,int x,int y){
            Graphics2D g=pen(graphics);g.translate(x,y);
            g.scale(getIconWidth()/20.,getIconHeight()/20.);
            g.setColor(color!=null?color:component.getForeground());
            g.setStroke(new BasicStroke(1.55f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
            switch(name) {
                case "spark" -> {
                    Path2D path=new Path2D.Double();
                    path.moveTo(8.5,2.8);path.curveTo(9.8,8.7,10.1,9,16,10.5);
                    path.curveTo(10,11.8,9.7,12.3,8.5,18.2);
                    path.curveTo(7.3,12.3,6.9,11.8,1,10.5);
                    path.curveTo(7,9.1,7.3,8.6,8.5,2.8);g.fill(path);
                    poly(g,16,1.5,16,6);poly(g,13.75,3.75,18.25,3.75);
                }
                case "search" -> {g.drawOval(2,2,11,11);poly(g,12,12,18,18);}
                case "history" -> {g.drawArc(3,3,14,14,146,304);poly(g,2,3,2,8,7,8);poly(g,10,6,10,10,13,12);}
                case "add" -> {poly(g,10,3,10,17);poly(g,3,10,17,10);}
                case "fold" -> poly(g,5,8,10,13,15,8);
                case "right" -> poly(g,8,5,13,10,8,15);
                case "alias" -> {poly(g,3,17,16,4);poly(g,7,4,16,4,16,13);}
                case "map" -> {poly(g,2,4,7.5,2.5,12.5,5,18,3.5,18,16,12.5,17.5,7.5,15,2,16.5,2,4);poly(g,7.5,2.5,7.5,15);poly(g,12.5,5,12.5,17.5);}
                case "expand" -> {poly(g,12,3,17,3,17,8);poly(g,17,3,11,9);poly(g,8,17,3,17,3,12);poly(g,3,17,9,11);}
                case "target" -> {g.drawOval(3,3,14,14);g.fillOval(8,8,4,4);for(int i=0;i<4;i++){poly(g,10,1,10,4);g.rotate(Math.PI/2,10,10);}}
                case "book" -> {poly(g,10,5,6,3.5,2,3.5,2,15,6,15,10,16.5,14,15,18,15,18,3.5,14,3.5,10,5,10,16);}
                case "code" -> {poly(g,6,5,1.5,10,6,15);poly(g,14,5,18.5,10,14,15);poly(g,12,3,8,17);}
                case "file" -> {poly(g,4,2,11,2,16,7,16,18,4,18,4,2);poly(g,11,2,11,7,16,7);poly(g,7,11,13,11);poly(g,7,14,11,14);}
                case "stack" -> {poly(g,1.5,6,10,2,18.5,6,10,10,1.5,6);poly(g,2,10,10,14,18,10);poly(g,2,14,10,18,18,14);}
                case "undo" -> {poly(g,7,3,2,8,7,13);g.draw(new CubicCurve2D.Double(2,8,13,7,17,8,17,16));}
                case "ask" -> {g.draw(new RoundRectangle2D.Double(2,3,16,12,5,5));poly(g,5,15,5,18,9,15);}
                case "edit" -> {poly(g,3,17,4,12,14,2,18,6,8,16,3,17);poly(g,12,4,16,8);}
                case "send" -> {g.setStroke(new BasicStroke(2.2f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));poly(g,10,17,10,3);poly(g,4,9,10,3,16,9);}
                case "stop" -> g.fill(new RoundRectangle2D.Double(4,4,12,12,3,3));
                case "pause" -> {g.fillRoundRect(5,4,3,12,2,2);g.fillRoundRect(12,4,3,12,2,2);}
                case "branch" -> {g.drawOval(2,2,5,5);g.drawOval(2,13,5,5);g.drawOval(13,2,5,5);poly(g,4.5,7,4.5,13);g.draw(new QuadCurve2D.Double(15.5,7,15.5,12,5,11));}
                case "play" -> poly(g,5,3,16,10,5,17,5,3);
                case "tick" -> poly(g,3,10,8,15,17,5);
                case "copy" -> {g.drawRoundRect(7,7,10,11,3,3);poly(g,4,13,2.5,13,2.5,2,13,2,13,4);}
                case "dot" -> g.fillOval(5,5,10,10);
                case "go" -> {poly(g,3,10,17,10);poly(g,11,4,17,10,11,16);}
            }
            g.dispose();
        }
    }

    static class Round extends JPanel {
        final int radius;
        Color fill,stroke;
        Round(int radius,Color fill,Color stroke,LayoutManager layout){
            super(layout);this.radius=radius;this.fill=fill;this.stroke=stroke;setOpaque(false);
        }
        @Override protected void paintComponent(Graphics raw){
            Graphics2D g=pen(raw);
            var shape=new RoundRectangle2D.Float(.6f,.6f,getWidth()-1.2f,getHeight()-1.2f,s(radius)*2,s(radius)*2);
            g.setColor(fill);g.fill(shape);
            if(stroke!=null){g.setColor(stroke);g.draw(shape);}
            g.dispose();
        }
    }
    // Independent vector buttons keep the same metrics under Darcula, Islands and light themes.
    static class Key extends JButton {
        String glyph; int height; boolean on,primary,danger;
        Key(String label,String glyph,String tip,int height,Runnable run){
            super(label);
            this.glyph=glyph;this.height=height;setToolTipText(tip);
            getAccessibleContext().setAccessibleName(tip);
            setBorder(null);setOpaque(false);setFocusPainted(false);setContentAreaFilled(false);
            setRolloverEnabled(true);setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setFont(font(12,false));addActionListener(e->run.run());
        }
        void on(boolean selected){if(on!=selected){on=selected;repaint();}}
        public Dimension getPreferredSize(){
            int w=s(height);
            if(!getText().isEmpty())w=getFontMetrics(getFont()).stringWidth(getText())+s(glyph==null?16:primary?45:35);
            return new Dimension(w,s(height));
        }
        public Dimension getMaximumSize(){return getPreferredSize();}
        public Dimension getMinimumSize(){return getPreferredSize();}
        @Override protected void paintComponent(Graphics raw){
            Graphics2D g=pen(raw);
            var m=getModel();int w=getWidth(),h=getHeight(),r=s(primary?11:7);
            boolean hot=m.isRollover()&&isEnabled();
            if(!isEnabled())g.setComposite(AlphaComposite.SrcOver.derive(.45f));
            Color ink=primary?inverse:danger?coral:on?tint:hot?text:sub;
            if(primary||on||hot){
                g.setColor(primary?(danger?coral:blue):on?hi:hover);
                g.fillRoundRect(0,0,w,h,2*r,2*r);
                if(m.isPressed()||hot&&primary){
                    g.setColor(new Color(255,255,255,m.isPressed()?56:30));g.fillRoundRect(0,0,w,h,2*r,2*r);
                }
            }
            if(isFocusOwner()){g.setColor(tint);g.drawRoundRect(1,1,w-2,h-2,2*r,2*r);}
            if(m.isPressed())g.translate(0,s(1));
            boolean labeled=!getText().isEmpty();
            if(glyph!=null){
                Iconic ic=new Iconic(glyph,ink,primary?18:15);
                ic.paintIcon(this,g,labeled?s(primary?10:8):(w-ic.getIconWidth())/2,(h-ic.getIconHeight())/2);
            }
            if(labeled){
                g.setColor(ink);g.setFont(getFont());var fm=g.getFontMetrics();
                g.drawString(getText(),glyph==null?(w-fm.stringWidth(getText()))/2:s(primary?33:27),(h+fm.getAscent()-fm.getDescent())/2);
            }
            g.dispose();
        }
    }
    static Key key(String icon,String tool,Runnable r){return new Key("",icon,tool,28,r);}
    static void bind(JComponent c,String stroke,Runnable action){
        c.getInputMap().put(KeyStroke.getKeyStroke(stroke),stroke);
        c.getActionMap().put(stroke,new AbstractAction(){public void actionPerformed(ActionEvent e){action.run();}});
    }
    static class Entry extends JTextArea {
        String prompt;
        boolean composing;
        Entry(String prompt){
            super();this.prompt=prompt;
            setOpaque(false);setBorder(pad(1,1,1,1));setFont(font(14,false));
            setForeground(text);setCaretColor(tint);setLineWrap(true);setWrapStyleWord(true);
            setTabSize(4);getAccessibleContext().setAccessibleName(prompt);
            setFocusTraversalKeysEnabled(true);
        }
        protected void processInputMethodEvent(InputMethodEvent e){
            if(e.getID()==InputMethodEvent.INPUT_METHOD_TEXT_CHANGED)
                composing=e.getText()!=null&&e.getText().getEndIndex()-e.getText().getBeginIndex()>e.getCommittedCharacterCount();
            super.processInputMethodEvent(e);
        }
        void shortcuts(Runnable send){
            bind(this,"ENTER",()->{if(!composing)send.run();});
            bind(this,"control ENTER",()->{if(!composing)send.run();});
            getInputMap().put(KeyStroke.getKeyStroke("shift ENTER"),DefaultEditorKit.insertBreakAction);
        }
        protected void paintComponent(Graphics raw){
            super.paintComponent(raw);
            if(getDocument().getLength()!=0||composing)return;
            var g=pen(raw);g.setColor(muted);g.setFont(getFont());
            var fm=g.getFontMetrics();String value=prompt;
            int width=getWidth()-s(5);
            if(fm.stringWidth(value)>width){
                int n=value.length();
                while(n>0&&fm.stringWidth(value.substring(0,n)+"…")>width)n--;
                value=value.substring(0,n)+"…";
            }
            g.drawString(value,s(2),getInsets().top+fm.getAscent());g.dispose();
        }
    }
    static JScrollPane scroll(JComponent child){
        var sc=new JScrollPane(child,JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        sc.setOpaque(false);sc.setBorder(BorderFactory.createEmptyBorder());sc.setViewportBorder(null);
        sc.getViewport().setOpaque(false);
        sc.setVerticalScrollBar(new JScrollBar(JScrollBar.VERTICAL){
            public Dimension getPreferredSize(){return new Dimension(s(8),s(32));}
            public void updateUI(){
                setUI(new javax.swing.plaf.basic.BasicScrollBarUI(){
                    private JButton blank(){
                        var b=new JButton();b.setPreferredSize(new Dimension());return b;
                    }
                    protected JButton createDecreaseButton(int d){return blank();}
                    protected JButton createIncreaseButton(int d){return blank();}
                    protected void paintTrack(Graphics g,JComponent c,Rectangle r){}
                    protected void paintThumb(Graphics raw,JComponent c,Rectangle r){
                        var g=pen(raw);
                        g.setColor(isThumbRollover()||isDragging?muted:edge);
                        g.fillRoundRect(r.x+s(2),r.y,Math.max(3,r.width-s(4)),r.height,s(5),s(5));g.dispose();
                    }
                });
                setOpaque(false);
            }
        });
        sc.getVerticalScrollBar().setUnitIncrement(s(18));
        return sc;
    }
    static final class Frame extends Round {
        final Entry entry;
        final JScrollPane sc;
        final JPanel foot;
        final JLabel context=label("",12,tint,false);
        int maxRows=6;
        boolean focused;
        Frame(Entry ed,JComponent bottom){
            super(15,field,edge,new BorderLayout(0,s(9)));entry=ed;
            setBorder(pad(12,12,10,10));
            context.setBorder(pad(0,2,0,2));
            context.setVisible(false);
            add(context,BorderLayout.NORTH);
            sc=scroll(ed);add(sc);
            foot=clear(new BorderLayout());
            foot.add(bottom);add(foot,BorderLayout.SOUTH);
            ed.addFocusListener(new FocusAdapter(){
                public void focusGained(FocusEvent e){focused=true;repaint();}
                public void focusLost(FocusEvent e){focused=false;repaint();}
            });
            ed.getDocument().addDocumentListener(new DocumentListener(){
                public void insertUpdate(DocumentEvent e){resizeText();}
                public void removeUpdate(DocumentEvent e){resizeText();}
                public void changedUpdate(DocumentEvent e){resizeText();}
            });
            ed.addComponentListener(new ComponentAdapter(){
                public void componentResized(ComponentEvent e){resizeText();}
            });
            resizeText();
        }
        void resizeText(){
            int row=entry.getFontMetrics(entry.getFont()).getHeight();
            int h=Math.max(row*2,Math.min(row*maxRows,entry.getPreferredSize().height))+s(3);
            if(sc.getPreferredSize().height!=h)sc.setPreferredSize(new Dimension(s(100),h));
        }
        @Override protected void paintComponent(Graphics raw){
            super.paintComponent(raw);
            if(focused){
                var p=pen(raw);
                p.setPaint(new GradientPaint(0,0,blue,getWidth(),getHeight(),tone(0x786BD9,0xAA92EA)));
                p.setStroke(new BasicStroke(s(1)+.4f));
                p.draw(new RoundRectangle2D.Double(1,1,getWidth()-2,getHeight()-2,s(30),s(30)));
                p.dispose();
            }
        }
    }
}
