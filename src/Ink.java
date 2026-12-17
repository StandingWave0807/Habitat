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
    // Neutral planes, jade selection and a single warm accent. Resolve JBColor only while painting.
    static final Color paper=tone(0xF8F8F5,0x1D2024), field=tone(0xFFFFFF,0x282C31),
        line=tone(0xE1E3DE,0x363B40), edge=tone(0xCCD1CA,0x484F54),
        text=tone(0x212C2D,0xEBECE8), sub=tone(0x546261,0xB9C2C4),
        muted=tone(0x626F6E,0xA0ABAE), tint=tone(0x176457,0x96D9C5),
        hi=tone(0xE1EFEA,0x29443F), blue=tone(0x305F96,0x99C6F4),
        inverse=tone(0xFFFFFF,0x1B2424), mint=tone(0x127155,0x79CEAD),
        hover=tone(0xECEEEA,0x363B40), coral=tone(0xA64131,0xFFAA96),
        amber=tone(0x95500C,0xF3BB77), brass=tone(0x86622D,0xDEBF90),
        track=tone(0xF0F2EF,0x202429), bubble=tone(0xEBEFEB,0x2C3337);
    static Color alpha(Color color,int opacity){
        return new Color(color.getRed(),color.getGreen(),color.getBlue(),opacity);
    }
    static String fit(FontMetrics metrics,String value,int width){
        if(metrics.stringWidth(value)<=width)return value;
        int room=width-metrics.stringWidth("…");
        if(room<0)return "";
        int end=0;
        while(end<value.length()){
            int cp=value.codePointAt(end);
            room-=metrics.charWidth(cp);
            if(room<0)break;
            end+=Character.charCount(cp);
        }
        return value.substring(0,end).stripTrailing()+"…";
    }
    // Keep the line number visible even when the file name runs out of room.
    static String fitLocation(FontMetrics fm,String label,int width){
        int split=label.lastIndexOf("  L");
        if(split<0||fm.stringWidth(label)<=width)return fit(fm,label,width);
        String line=label.substring(split);
        int room=width-fm.stringWidth(line);
        if(room<fm.stringWidth("…"))return fit(fm,line.stripLeading(),width);
        return fit(fm,label.substring(0,split),room)+line;
    }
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
                g.setPaint(new GradientPaint(0,0,alpha(accent,23),Math.max(1,w),0,alpha(accent,9)));
                g.fillRoundRect(s(3),s(2),w-s(6),h-s(4),s(12),s(12));
                g.setColor(accent);
                g.fillRoundRect(s(9),s(9),s(2),h-s(18),s(2),s(2));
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
                case "more" -> {for(int dx:new int[]{3,9,15})g.fillOval(dx,9,3,3);}
                case "attach" -> {
                    var clip=new Path2D.Double();
                    clip.moveTo(7,10);clip.lineTo(12.5,4.5);
                    clip.curveTo(16,1,21,6,17.5,9.5);clip.lineTo(10,17);
                    clip.curveTo(5,22, -2,15,3,10);clip.lineTo(11,2);
                    g.draw(clip);
                    var inside=new Path2D.Double();
                    inside.moveTo(7,10);inside.lineTo(6,11);
                    inside.curveTo(4,13,7,16,9,14);inside.lineTo(15,8);
                    g.draw(inside);
                }
                case "fold" -> poly(g,5,8,10,13,15,8);
                case "right" -> poly(g,8,5,13,10,8,15);
                case "alias" -> {poly(g,3,17,16,4);poly(g,7,4,16,4,16,13);}
                case "map" -> {poly(g,2,4,7.5,2.5,12.5,5,18,3.5,18,16,12.5,17.5,7.5,15,2,16.5,2,4);poly(g,7.5,2.5,7.5,15);poly(g,12.5,5,12.5,17.5);}
                case "expand" -> {poly(g,12,3,17,3,17,8);poly(g,17,3,11,9);poly(g,8,17,3,17,3,12);poly(g,3,17,9,11);}
                case "target" -> {g.drawOval(3,3,14,14);g.fillOval(8,8,4,4);for(int i=0;i<4;i++){poly(g,10,1,10,4);g.rotate(Math.PI/2,10,10);}}
                case "book" -> {poly(g,10,5,6,3.5,2,3.5,2,15,6,15,10,16.5,14,15,18,15,18,3.5,14,3.5,10,5,10,16);}
                case "code" -> {poly(g,6,5,1.5,10,6,15);poly(g,14,5,18.5,10,14,15);poly(g,12,3,8,17);}
                case "file" -> {poly(g,4,2,11,2,16,7,16,18,4,18,4,2);poly(g,11,2,11,7,16,7);poly(g,7,11,13,11);poly(g,7,14,11,14);}
                case "model" -> {
                    poly(g,10,1.5,17.5,5.75,17.5,14.25,10,18.5,2.5,14.25,2.5,5.75,10,1.5);
                    poly(g,2.5,5.75,10,10,17.5,5.75);poly(g,10,10,10,18.5);
                }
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
                case "close" -> {poly(g,4,4,16,16);poly(g,16,4,4,16);}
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
        String glyph; int height; boolean on,primary,danger,segment,heading,quiet,iconOnly,dropdown;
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
            if(!iconOnly&&!getText().isEmpty())w=getFontMetrics(getFont()).stringWidth(getText())+s(glyph==null?16:primary?45:35);
            return new Dimension(w,s(height));
        }
        public Dimension getMaximumSize(){return getPreferredSize();}
        public Dimension getMinimumSize(){return getPreferredSize();}
        @Override protected void paintComponent(Graphics raw){
            Graphics2D g=pen(raw);
            try{
                var m=getModel();
                int w=getWidth(),h=getHeight(),r=s(primary?(getText().isEmpty()?16:10):segment?8:7);
                boolean hot=m.isRollover()&&isEnabled(),pressed=m.isPressed()&&m.isArmed();
                if(!isEnabled())g.setComposite(AlphaComposite.SrcOver.derive(.46f));
                Color ink=primary?inverse:danger?coral:on?tint:hot||heading?text:sub;
                var face=new RoundRectangle2D.Float(.5f,.5f,w-1,h-1,2*r,2*r);
                if(dropdown&&!quiet&&!on&&!hot){
                    g.setColor(alpha(muted,20));g.fill(face);
                }
                if(primary){
                    g.setColor(danger?coral:tint);
                    g.fill(face);
                }else if(on&&!quiet||hot||danger){
                    g.setColor(danger?alpha(coral,28):on&&!quiet?(segment?field:hi):hover);
                    g.fill(face);
                    if(on&&segment){g.setColor(alpha(tint,65));g.draw(face);}
                }
                if(pressed||hot&&(primary||on&&!quiet||danger)){
                    g.setColor(alpha(ink,pressed?36:16));g.fill(face);
                }
                if(isFocusOwner()){
                    g.setColor(primary?inverse:tint);
                    g.setStroke(new BasicStroke(Math.max(1.3f,s(1))));
                    g.draw(new RoundRectangle2D.Float(2,2,w-4,h-4,2*r,2*r));
                }
                if(pressed)g.translate(0,s(1));
                boolean labeled=!iconOnly&&!getText().isEmpty();
                if(glyph!=null){
                    Iconic ic=new Iconic(glyph,heading?muted:ink,primary?17:15);
                    int x=labeled?(dropdown?w-s(20):s(primary?10:8)):(w-ic.getIconWidth())/2;
                    ic.paintIcon(this,g,x,(h-ic.getIconHeight())/2);
                }
                if(labeled)paintLabel(g,ink,w,h);
            }finally{g.dispose();}
        }
        void paintLabel(Graphics2D g,Color ink,int w,int h){
            g.setColor(ink);g.setFont(getFont());var fm=g.getFontMetrics();
            int start=glyph==null?0:s(dropdown?9:primary?33:27);
            String value=fit(fm,getText(),w-start-s(dropdown&&glyph!=null?21:4));
            g.drawString(value,glyph==null?(w-fm.stringWidth(value))/2:start,(h+fm.getAscent()-fm.getDescent())/2);
        }
    }
    static JPanel segments(Key... keys){
        var group=new Round(10,track,null,null);
        group.setLayout(new BoxLayout(group,BoxLayout.X_AXIS));group.setBorder(pad(2,2,2,2));
        for(var key:keys){key.segment=true;group.add(key);}
        return group;
    }
    static JPanel heading(String icon,String name,String detail){
        var header=clear(new BorderLayout(s(10),0));
        var title=label(name,14,text,true);
        title.setIcon(new Iconic(icon,brass,17));title.setIconTextGap(s(7));
        header.add(title,BorderLayout.WEST);
        if(!detail.isBlank()){
            var location=new JLabel(){
                @Override public void setBounds(int x,int y,int w,int h){
                    super.setBounds(x,y,w,h);
                    String caption=fitLocation(getFontMetrics(getFont()),detail,w);
                    if(!caption.equals(getText()))setText(caption);
                }
            };
            location.putClientProperty("html.disable",true);
            location.setFont(font(12,false));location.setForeground(sub);
            location.getAccessibleContext().setAccessibleName(detail);
            location.setHorizontalAlignment(SwingConstants.RIGHT);
            location.setToolTipText(detail);header.add(location);
        }
        return header;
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
            value=fit(fm,value,width);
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
        final boolean composer;
        final JLabel context=new JLabel(){
            @Override protected void paintComponent(Graphics raw){
                // The complete path stays in the label and tooltip. Preserve the line at narrow widths.
                var g=pen(raw);
                g.setFont(getFont());g.setColor(getForeground());
                var fm=g.getFontMetrics();int x=getInsets().left,h=getHeight();
                if(getIcon()!=null){
                    getIcon().paintIcon(this,g,x,(h-getIcon().getIconHeight())/2);
                    x+=getIcon().getIconWidth()+getIconTextGap();
                }
                g.drawString(fitLocation(fm,getText(),getWidth()-x-getInsets().right),x,
                        (h+fm.getAscent()-fm.getDescent())/2);
                g.dispose();
            }
        };
        int maxRows=6;
        boolean focused;
        Frame(Entry ed,JComponent bottom){this(ed,bottom,false);}
        Frame(Entry ed,JComponent bottom,boolean composer){
            super(composer?11:16,field,null,new BorderLayout(0,s(composer?5:10)));
            entry=ed;this.composer=composer;
            setBorder(composer?pad(10,10,8,9):pad(13,12,11,11));
            context.putClientProperty("html.disable",true);
            context.setFont(font(12,false));context.setForeground(muted);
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
            int min=composer?row:row*2;
            int h=Math.max(min,Math.min(row*maxRows,entry.getPreferredSize().height))+s(3);
            if(sc.getPreferredSize().height!=h)sc.setPreferredSize(new Dimension(s(100),h));
        }
        @Override protected void paintComponent(Graphics raw){
            var p=pen(raw);
            try{
                int w=getWidth(),h=getHeight(),d=s(radius*2);
                float inset=s(2);
                var shape=new RoundRectangle2D.Float(inset,inset,w-2*inset,h-2*inset,d,d);
                if(!composer){
                    p.setStroke(new BasicStroke(2*inset));
                    p.setColor(focused?alpha(tint,28):alpha(text,9));p.draw(shape);
                }
                p.setColor(field);p.fill(shape);
                p.setStroke(new BasicStroke(focused?1.25f:1f));
                p.setColor(focused?alpha(tint,195):edge);p.draw(shape);
            }finally{p.dispose();}
        }
    }
}
