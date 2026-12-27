package habitat;

import javax.swing.*;
import javax.swing.text.*;
import java.awt.*;
import java.util.regex.Pattern;
import static habitat.Ink.*;

/** Native, selectable text. Never interprets HTML or loads links, images or remote fonts. */
final class Reply extends JTextPane {
    private static final Pattern TITLE=Pattern.compile("^#{1,6}\\s+(.+)$");
    private static final Pattern ITEM=Pattern.compile("^(\\s*)([-+*]|[0-9]+[.)])\\s+(.+)$");
    private static final Pattern SPAN=Pattern.compile("`([^`\\n]+)`|\\*\\*([^*\\n]+)\\*\\*");
    private static final Pattern FENCE=Pattern.compile("^ {0,3}(`{3,}|~{3,})([^`]*)$");
    private String source="",fence="";
    private int start,offset,prefix,literal=-1;
    private static final Object INLINE=new Object();
    private final SimpleAttributeSet inline=new SimpleAttributeSet();
    private final SimpleAttributeSet normal=new SimpleAttributeSet(),strong=new SimpleAttributeSet(),
            heading=new SimpleAttributeSet(),code=new SimpleAttributeSet();

    Reply(Color color){
        setEditorKit(new StyledEditorKit(){
            private final ViewFactory views=super.getViewFactory();
            @Override public ViewFactory getViewFactory(){
                return element->{
                    if(AbstractDocument.ContentElementName.equals(element.getName()))
                        return new LabelView(element){
                            @Override public int getBreakWeight(int axis,float pos,float len){
                                // Keep a short inline identifier together if it fits on a fresh line.
                                if(axis==View.X_AXIS&&getAttributes().isDefined(INLINE)
                                    &&getPreferredSpan(axis)>len&&getPreferredSpan(axis)<Reply.this.getWidth()-getInsets().left-getInsets().right)
                                    return BadBreakWeight;
                                return super.getBreakWeight(axis,pos,len);
                            }
                            @Override public float getMinimumSpan(int axis){
                                return axis==View.X_AXIS?0:super.getMinimumSpan(axis);
                            }
                        };
                    return views.create(element);
                };
            }
        });
        getDocument().putProperty(DefaultEditorKit.EndOfLineStringProperty,"\n");
        setEditable(false);setOpaque(false);setBorder(null);setMargin(new Insets(0,0,0,0));
        setFont(font(14,false));setForeground(color);
        ((DefaultCaret)getCaret()).setUpdatePolicy(DefaultCaret.NEVER_UPDATE);
        face(normal,getFont(),color);
        face(strong,font(14,true),color);
        face(heading,font(15,true),text);
        face(code,codeFont(14),blue);
        inline.addAttributes(code);inline.addAttribute(INLINE,true);
    }
    private static void face(MutableAttributeSet attrs,Font font,Color color){
        StyleConstants.setFontFamily(attrs,font.getFamily());
        StyleConstants.setFontSize(attrs,font.getSize());
        StyleConstants.setBold(attrs,font.isBold());
        StyleConstants.setForeground(attrs,color);
    }
    @Override protected void paintComponent(Graphics raw){
        var g=pen(raw);
        try{
            // LabelView lays out adjacent runs with the component's metrics.
            var frc=getFontMetrics(getFont()).getFontRenderContext();
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,frc.getFractionalMetricsHint());
            super.paintComponent(g);
        }finally{g.dispose();}
    }
    @Override public boolean getScrollableTracksViewportWidth(){return true;}
    String source(){return source;}
    private void addText(String value,AttributeSet style)throws BadLocationException{
        var d=getStyledDocument();d.insertString(d.getLength(),value,style);
    }
    private void prose(String line,AttributeSet base)throws BadLocationException{
        var match=SPAN.matcher(line);int at=0;
        while(match.find()){
            addText(line.substring(at,match.start()),base);
            if(match.group(1)!=null)addText(match.group(1),inline);
            else addText(match.group(2),strong);
            at=match.end();
        }
        addText(line.substring(at),base);
    }
    private String line(String value,String open,boolean newline)throws BadLocationException{
        var d=getStyledDocument();int from=d.getLength();
        var marker=FENCE.matcher(value);
        if(marker.matches()){
            if(open.isEmpty())return marker.group(1);
            if(marker.group(1).startsWith(open)&&marker.group(2).isBlank())return "";
        }
        var title=TITLE.matcher(value);var item=ITEM.matcher(value);
        if(!open.isEmpty()||value.startsWith("    ")&&!item.matches())addText(value,code);
        else if(title.matches())prose(title.group(1),heading);
        else if(item.matches()){
            String bullet=item.group(2);
            addText(item.group(1)+(bullet.length()==1?"•":bullet)+"  ",strong);
            prose(item.group(3),normal);
        }else prose(value,normal);
        if(newline)addText("\n",normal);
        // Paragraph spacing stays on the paragraph, not on the text being copied.
        var paragraph=new SimpleAttributeSet();
        StyleConstants.setLineSpacing(paragraph,open.isEmpty()?.16f:.09f);
        if(open.isEmpty()&&title.matches())StyleConstants.setSpaceAbove(paragraph,s(4));
        if(open.isEmpty()&&item.matches()){
            String markerText=item.group(1)+(item.group(2).length()==1?"•":item.group(2))+"  ";
            int indent=getFontMetrics(font(14,true)).stringWidth(markerText);
            StyleConstants.setLeftIndent(paragraph,indent);StyleConstants.setFirstLineIndent(paragraph,-indent);
        }
        d.setParagraphAttributes(from,d.getLength()-from,paragraph,true);
        return open;
    }
    void render(String value){render(value,-1);}
    void render(String value,int literalFrom){
        if(value.equals(source)&&literal==literalFrom)return;
        try{
            var d=getStyledDocument();
            // Revisit only the incomplete line. A replacement or conflict preview invalidates the prefix.
            if(literal>=0||literalFrom>=0||!value.startsWith(source)){start=0;offset=prefix;fence="";}
            d.remove(offset,d.getLength()-offset);
            int limit=literalFrom<0?value.length():Math.min(literalFrom,value.length());
            while(start<limit){
                int end=value.indexOf('\n',start);
                if(end<0||end>=limit){line(value.substring(start,limit),fence,false);break;}
                fence=line(value.substring(start,end),fence,true);
                start=end+1;offset=d.getLength();
            }
            if(limit<value.length())addText(value.substring(limit),code);
            source=value;literal=literalFrom;
            revalidate();
        }catch(BadLocationException ex){throw new IllegalStateException(ex);}
    }
    void message(String value){
        source=fence="";start=offset=prefix=0;literal=-1;
        setText(value);
    }
}
