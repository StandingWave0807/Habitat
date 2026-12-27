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
import java.text.BreakIterator;
import java.util.Locale;
import static java.awt.RenderingHints.*;

/** Typography and native controls shared by editor actions. */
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
        amber=tone(0x95500C,0xF3BB77), brass=tone(0x86622D,0xDEBF90);
    static Color alpha(Color color,int opacity){
        return new Color(color.getRed(),color.getGreen(),color.getBlue(),opacity);
    }
    static Color editorTone(Color bg,int light,int dark){
        return new Color(bg.getRed()*299+bg.getGreen()*587+bg.getBlue()*114>135000?light:dark);
    }
    // Measure whole grapheme clusters. Summing char widths splits combining marks, flags and emoji.
    private static int endThatFits(FontMetrics fm,String value,int start,int width,BreakIterator chars){
        if(width<=0)return start;
        int lo=start,hi=value.length();
        while(lo<hi){
            int mid=lo+(hi-lo+1)/2;
            if(fm.stringWidth(value.substring(start,mid))<=width)lo=mid;
            else hi=mid-1;
        }
        int end=chars.isBoundary(lo)?lo:chars.preceding(lo);
        while(end>start&&fm.stringWidth(value.substring(start,end))>width)end=chars.preceding(end);
        return Math.max(start,end);
    }
    static String fit(FontMetrics fm,String value,int width){
        if(width<=0)return "";
        if(fm.stringWidth(value)<=width)return value;
        return shortened(fm,value,width);
    }
    private static String shortened(FontMetrics fm,String value,int width){
        int room=width-fm.stringWidth("…");
        if(room<0)return "";
        var chars=BreakIterator.getCharacterInstance(Locale.ROOT);chars.setText(value);
        int end=endThatFits(fm,value,0,room,chars);
        // Keep prose at word boundaries without dropping a long identifier or path.
        if(end>0&&end<value.length()&&Character.isLetterOrDigit(value.charAt(end))){
            int space=value.lastIndexOf(' ',end);
            if(space>0&&fm.stringWidth(value.substring(0,space))>=room*.68)end=space;
        }
        return value.substring(0,end).stripTrailing()+"…";
    }
    static String fitFile(FontMetrics fm,String file,int width){
        int slash=Math.max(file.lastIndexOf('/'),file.lastIndexOf('\\'));
        if(slash>=0&&fm.stringWidth(file)>width){
            String leaf=file.substring(slash+1);
            file=fm.stringWidth("…/"+leaf)<=width?"…/"+leaf:leaf;
        }
        int dot=file.lastIndexOf('.');
        if(dot<=file.lastIndexOf('/')+1||file.length()-dot>10||fm.stringWidth(file)<=width)return fit(fm,file,width);
        String suffix=file.substring(dot);
        int room=width-fm.stringWidth(suffix);
        return room>fm.stringWidth("…M")?fit(fm,file.substring(0,dot),room)+suffix:fit(fm,file,width);
    }
    // Keep the line number visible even when the file name runs out of room.
    static String fitLocation(FontMetrics fm,String label,int width){
        int split=label.lastIndexOf("  L");
        if(split<0||fm.stringWidth(label)<=width)return fit(fm,label,width);
        String line=label.substring(split);
        int room=width-fm.stringWidth(line);
        if(room<fm.stringWidth("…"))return fit(fm,line.stripLeading(),width);
        return fitFile(fm,label.substring(0,split).stripTrailing(),room)+line;
    }
    // System logical fonts may substitute a serif face for CJK. Prefer a UI face with
    // reliable Chinese metrics; fall back to Dialog on systems without a CJK UI font.
    private static final class Faces {
        static final Font CJK=select();
        static Font select(){
            for(String family:new String[]{"Microsoft YaHei UI","PingFang SC","Noto Sans CJK SC","Noto Sans SC"}){
                Font candidate=new Font(family,Font.PLAIN,13);
                if(!Font.DIALOG.equals(candidate.getFamily())&&candidate.canDisplay('源'))return candidate;
            }
            return new Font(Font.DIALOG,Font.PLAIN,13);
        }
    }
    static Font font(int pt,boolean bold){
        Font base=UIManager.getFont("Label.font");
        if(base==null)base=new Font(Font.DIALOG,Font.PLAIN,s(13));
        int size=Math.max(s(11),Math.round(base.getSize2D()*pt/12f));
        if(!base.canDisplay('源')||Font.DIALOG.equals(base.getFamily())||Font.SANS_SERIF.equals(base.getFamily()))
            base=Faces.CJK;
        return base.deriveFont(bold?Font.BOLD:Font.PLAIN,size);
    }
    static Font codeFont(int pt){
        int size=font(pt,false).getSize();
        var mono=new Font("JetBrains Mono",Font.PLAIN,size);
        return mono.getFamily().equals(Font.DIALOG)?new Font(Font.MONOSPACED,Font.PLAIN,size):mono;
    }
    static int baseline(FontMetrics fm,int y,int height){return y+(height+fm.getAscent()-fm.getDescent())/2;}
    static Graphics2D pen(Graphics g){
        var p=(Graphics2D)g.create();
        p.setRenderingHint(KEY_ANTIALIASING,VALUE_ANTIALIAS_ON);
        Object aa=p.getRenderingHint(KEY_TEXT_ANTIALIASING);
        if(aa==null||aa==VALUE_TEXT_ANTIALIAS_DEFAULT||aa==VALUE_TEXT_ANTIALIAS_OFF)
            p.setRenderingHint(KEY_TEXT_ANTIALIASING,VALUE_TEXT_ANTIALIAS_ON);
        p.setRenderingHint(KEY_STROKE_CONTROL,VALUE_STROKE_PURE);return p;
    }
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
                case "target" -> {g.drawOval(3,3,14,14);g.fillOval(8,8,4,4);for(int i=0;i<4;i++){poly(g,10,1,10,4);g.rotate(Math.PI/2,10,10);}}
                case "book" -> {poly(g,10,5,6,3.5,2,3.5,2,15,6,15,10,16.5,14,15,18,15,18,3.5,14,3.5,10,5,10,16);}
                case "send" -> {g.setStroke(new BasicStroke(2.2f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));poly(g,10,17,10,3);poly(g,4,9,10,3,16,9);}
            }
            g.dispose();
        }
    }

    static class Key extends JButton {
        String glyph; final int height; boolean on,primary,segment;
        Key(String label,String glyph,String tip,int height,Runnable run){
            super(label);
            this.glyph=glyph;this.height=height;setToolTipText(tip);
            getAccessibleContext().setAccessibleName(label.isEmpty()?tip:label);
            addPropertyChangeListener("text",e->getAccessibleContext().setAccessibleName(getText()));
            putClientProperty("html.disable",true);
            setBorder(null);setOpaque(false);setFocusPainted(false);setContentAreaFilled(false);
            setRolloverEnabled(true);setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setFont(font(12,false));addActionListener(e->run.run());
        }
        void on(boolean selected){if(on!=selected){on=selected;repaint();}}
        public Dimension getPreferredSize(){
            int w=s(height);
            if(!getText().isEmpty())w=getFontMetrics(primary||segment?getFont().deriveFont(Font.BOLD):getFont()).stringWidth(getText())+s(glyph==null?16:primary?42:33);
            return new Dimension(w,getText().isEmpty()?s(height):Math.max(s(height),getFontMetrics(getFont()).getHeight()+s(6)));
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
                boolean solid=primary&&getText().isEmpty();
                Color ink=solid?inverse:on||primary?tint:hot?text:sub;
                var face=new RoundRectangle2D.Float(.5f,.5f,w-1,h-1,2*r,2*r);
                if(solid){
                    g.setColor(tint);
                    g.fill(face);
                }else if(hot||pressed){
                    g.setColor(alpha(ink,pressed?30:15));g.fill(face);
                }
                if(segment&&on){
                    g.setColor(ink);
                    g.fillRect(s(7),h-s(2),Math.max(1,w-s(14)),s(2));
                }
                if(isFocusOwner()){
                    g.setColor(solid?inverse:tint);
                    g.setStroke(new BasicStroke(Math.max(1.3f,s(1))));
                    g.draw(new RoundRectangle2D.Float(2,2,w-4,h-4,2*r,2*r));
                }
                if(pressed)g.translate(0,s(1));
                boolean labeled=!getText().isEmpty();
                if(glyph!=null){
                    Iconic ic=new Iconic(glyph,ink,primary?17:15);
                    int x=labeled?s(primary?9:8):(w-ic.getIconWidth())/2;
                    ic.paintIcon(this,g,x,(h-ic.getIconHeight())/2);
                }
                if(labeled)paintLabel(g,ink,w,h);
            }finally{g.dispose();}
        }
        void paintLabel(Graphics2D g,Color ink,int w,int h){
            g.setColor(ink);g.setFont(primary||on&&segment?getFont().deriveFont(Font.BOLD):getFont());var fm=g.getFontMetrics();
            int start=glyph==null?0:s(primary?31:27);
            String value=fit(fm,getText(),w-start-s(4));
            g.drawString(value,glyph==null?(w-fm.stringWidth(value))/2:start,(h+fm.getAscent()-fm.getDescent())/2);
        }
    }
    static JPanel segments(Key... keys){
        var group=clear(null);
        group.setLayout(new BoxLayout(group,BoxLayout.X_AXIS));group.setBorder(pad(2,2,2,2));
        for(var key:keys){key.segment=true;group.add(key);}
        return group;
    }
    // Keep line numbers visible when an absolute-width title meets a long path.
    static JPanel heading(String icon,String name,String detail){
        var header=clear(new BorderLayout(s(10),0));
        var title=label(name,14,text,true);
        title.setIcon(new Iconic(icon,icon.equals("spark")?tone(0x6D50B4,0xC1AAFF):tint,17));title.setIconTextGap(s(7));
        header.add(title,BorderLayout.WEST);
        if(!detail.isBlank()){
            var location=new JLabel(){
                // A long path must not widen the popup beyond its editor.
                @Override public Dimension getPreferredSize(){return new Dimension(0,super.getPreferredSize().height);}
                @Override protected void paintComponent(Graphics raw){
                    var g=pen(raw);
                    try{
                        g.setFont(getFont());g.setColor(getForeground());
                        var fm=g.getFontMetrics();
                        int right=getWidth()-s(3);
                        String caption=fitLocation(fm,detail,right);
                        g.drawString(caption,right-fm.stringWidth(caption),baseline(fm,0,getHeight()));
                    }finally{g.dispose();}
                }
            };
            location.putClientProperty("html.disable",true);
            location.setFont(font(12,false));location.setForeground(sub);
            location.getAccessibleContext().setAccessibleName(detail);
            location.setText(detail);
            location.setToolTipText(detail);header.add(location);
        }
        return header;
    }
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
            bind(this,"meta ENTER",()->{if(!composing)send.run();});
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
    static final class Frame extends JPanel {
        final Entry entry;
        final JScrollPane sc;
        int minRows=2,maxRows=6;
        boolean focused;
        Frame(Entry ed,JComponent bottom){
            super(new BorderLayout(0,s(10)));setOpaque(false);
            entry=ed;
            setBorder(pad(12,3,0,3));
            sc=scroll(ed);add(sc);
            add(bottom,BorderLayout.SOUTH);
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
            int min=row*minRows;
            int h=Math.max(min,Math.min(row*maxRows,entry.getPreferredSize().height))+s(3);
            if(sc.getPreferredSize().height!=h)sc.setPreferredSize(new Dimension(s(100),h));
        }
        @Override protected void paintComponent(Graphics raw){
            var p=pen(raw);
            try{
                int inset=s(3);
                p.setColor(focused?alpha(tint,112):line);
                p.fillRect(inset,0,Math.max(1,getWidth()-2*inset),s(1));
            }finally{p.dispose();}
        }
    }
}
