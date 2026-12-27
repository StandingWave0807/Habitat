package habitat;

import com.intellij.openapi.editor.DefaultLanguageHighlighterColors;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.colors.EditorColors;
import com.intellij.openapi.editor.colors.EditorFontType;
import com.intellij.openapi.editor.markup.TextAttributes;
import java.awt.*;
import java.awt.font.*;
import java.awt.geom.Path2D;
import java.text.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** The reading layer follows the editor font, baseline grid and color scheme. */
final class GuideText {
    private static final Pattern REFERENCE=Pattern.compile(
        "(?<![A-Za-z0-9_$])(?:[A-Za-z_$][A-Za-z0-9_$]*(?:\\.[A-Za-z_$][A-Za-z0-9_$]*)*(?:\\([^()\\n]{0,42}\\)|_[A-Za-z0-9_$]+)|"+
        "[A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)+|None|True|False|null|true|false|b(?:\"\"|''))(?![\\w$])");
    private static final Shape NOTE=noteShape();
    private static Shape noteShape(){
        var path=new Path2D.Float();
        path.moveTo(-4.5f,-2.5f);
        path.quadTo(-4.5f,-3.5f,-3.5f,-3.5f);
        path.lineTo(3.5f,-3.5f);
        path.quadTo(4.5f,-3.5f,4.5f,-2.5f);
        path.lineTo(4.5f,1.5f);
        path.quadTo(4.5f,2.5f,3.5f,2.5f);
        path.lineTo(-.5f,2.5f);path.lineTo(-3f,4.5f);
        path.lineTo(-3f,2.5f);path.lineTo(-3.5f,2.5f);
        path.quadTo(-4.5f,2.5f,-4.5f,1.5f);
        path.closePath();
        return path;
    }
    void noteIcon(Graphics2D source,int x,int y){
        var p=(Graphics2D)source.create();
        try{
            p.translate(x,y);
            p.scale(lead/16f,lead/16f);
            p.setStroke(new BasicStroke(1f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
            p.draw(NOTE);
        }finally{p.dispose();}
    }
    final Font body,code,small,numbers;
    final Color ink,detail,subtle,symbol,link,warning,rule,marker;
    final int row,cell,lead;
    final FontRenderContext context;
    GuideText(Editor editor){
        var scheme=editor.getColorsScheme();
        var source=scheme.getFont(EditorFontType.PLAIN);
        float em=Math.max(Ink.s(11),source.getSize2D()*.94f);
        body=Ink.font(13,false).deriveFont(em);
        code=source.deriveFont(Font.PLAIN,em);
        float caption=Math.max(Ink.s(10),em*.88f);
        small=body.deriveFont(caption);
        numbers=code.deriveFont(caption);
        var view=editor.getContentComponent();
        var fm=view.getFontMetrics(body);
        context=new FontRenderContext(fm.getFontRenderContext().getTransform(),true,true);
        row=Math.max(editor.getLineHeight(),Math.max(fm.getHeight(),view.getFontMetrics(code).getHeight())+Ink.s(1));
        cell=Math.max(1,view.getFontMetrics(source).charWidth(' '));
        lead=Math.max(Ink.s(14),Math.round(em*1.25f));

        var bg=scheme.getDefaultBackground();
        var fg=scheme.getDefaultForeground();
        var comment=foreground(scheme.getAttributes(DefaultLanguageHighlighterColors.LINE_COMMENT),fg);
        var jump=foreground(scheme.getAttributes(EditorColors.REFERENCE_HYPERLINK_COLOR),
                Ink.editorTone(bg,0x285D94,0x8DB9E2));
        var gutter=scheme.getColor(EditorColors.LINE_NUMBERS_COLOR);
        if(gutter==null)gutter=mix(bg,fg,.56);
        ink=readable(mix(bg,mix(fg,comment,.13),.91),bg,fg);
        detail=readable(mix(bg,mix(fg,comment,.20),.83),bg,fg);
        subtle=readable(mix(gutter,fg,.16),bg,fg);
        symbol=readable(mix(ink,jump,.46),bg,fg);
        link=readable(mix(ink,jump,.73),bg,fg);
        warning=readable(Ink.editorTone(bg,0x8A510B,0xEDBC81),bg,fg);
        rule=mix(bg,ink,.24);
        marker=readable(mix(symbol,Ink.editorTone(bg,0x217A72,0x76B7A4),.72),bg,fg);
    }
    private static Color foreground(TextAttributes attrs,Color fallback){
        return attrs==null||attrs.getForegroundColor()==null?fallback:attrs.getForegroundColor();
    }
    static Color mix(Color a,Color b,double amount){
        return new Color((int)Math.round(a.getRed()+(b.getRed()-a.getRed())*amount),
                (int)Math.round(a.getGreen()+(b.getGreen()-a.getGreen())*amount),
                (int)Math.round(a.getBlue()+(b.getBlue()-a.getBlue())*amount));
    }
    private static double channel(int byteValue){
        double v=byteValue/255.0;
        return v<=.04045?v/12.92:Math.pow((v+.055)/1.055,2.4);
    }
    private static double luminance(Color c){
        return .2126*channel(c.getRed())+.7152*channel(c.getGreen())+.0722*channel(c.getBlue());
    }
    static double contrast(Color a,Color b){
        double x=luminance(a)+.05,y=luminance(b)+.05;
        return Math.max(x,y)/Math.min(x,y);
    }
    private static Color readable(Color text,Color bg,Color fg){
        if(contrast(text,bg)>=4.5)return text;
        if(contrast(fg,bg)<4.5)fg=contrast(Color.BLACK,bg)>contrast(Color.WHITE,bg)?Color.BLACK:Color.WHITE;
        for(int n=1;n<10;n++){
            var next=mix(text,fg,n*.1);
            if(contrast(next,bg)>=4.5)return next;
        }
        return fg;
    }
    record Row(String text,TextLayout layout){
        int width(){return (int)Math.ceil(layout.getAdvance());}
        void draw(Graphics2D p,int x,int middle,Color color){
            p.setColor(color);
            layout.draw(p,x,Math.round(middle+(layout.getAscent()-layout.getDescent())/2f));
        }
    }
    private AttributedString styled(String text,int cue,boolean review){
        var s=new AttributedString(text);
        s.addAttribute(TextAttribute.FONT,body);
        if(cue>0)s.addAttribute(TextAttribute.FOREGROUND,review?warning:subtle,0,Math.min(cue,text.length()));
        var tokens=REFERENCE.matcher(text);
        while(tokens.find()){
            if(code.canDisplayUpTo(tokens.group())<0)s.addAttribute(TextAttribute.FONT,code,tokens.start(),tokens.end());
            s.addAttribute(TextAttribute.FOREGROUND,symbol,tokens.start(),tokens.end());
        }
        return s;
    }
    List<Row> wrap(String value,int width,int limit,int cue,boolean review){
        String text=value.strip();
        if(text.isEmpty()||width<1||limit<1)return List.of();
        var content=styled(text,cue,review);
        if(text.length()<=width*2/body.getSize()){
            var single=new TextLayout(content.getIterator(),context);
            if(single.getAdvance()<=width)return List.of(new Row(text,single));
        }
        var measured=new TextMeasurer(content.getIterator(),context);
        var rows=new ArrayList<Row>();
        var characters=BreakIterator.getCharacterInstance(Locale.ROOT);
        var breaks=BreakIterator.getLineInstance(Locale.ROOT);
        characters.setText(text);breaks.setText(text);
        var tokens=REFERENCE.matcher(text);
        boolean more=tokens.find();
        for(int start=0;start<text.length();){
            int end=measured.getLineBreakIndex(start,width);
            if(!characters.isBoundary(end))end=characters.preceding(end);
            if(end<=start)end=characters.following(start);
            if(end<text.length()&&!Character.isWhitespace(text.charAt(end))&&!breaks.isBoundary(end)){
                int prev=breaks.preceding(end);
                if(prev>start&&characters.isBoundary(prev))end=prev;
            }
            while(more&&tokens.end()<=end)more=tokens.find();
            // A normal break iterator can place a break before an opening parenthesis.
            // Keep the whole call if its code font fits, including at the start of a new row.
            if(more&&tokens.start()>=start&&tokens.start()<end&&characters.isBoundary(tokens.start())&&
                    characters.isBoundary(tokens.end())&&measured.getAdvanceBetween(tokens.start(),tokens.end())<=width){
                end=measured.getAdvanceBetween(start,tokens.end())<=width?tokens.end():tokens.start();
            }
            if(end<text.length()&&text.length()-end<=3&&end-start>=6&&
                    Character.UnicodeScript.of(text.codePointBefore(end))==Character.UnicodeScript.HAN){
                int split=breaks.preceding(end);
                while(split>start&&text.length()-split<5&&end-split<=4){
                    int prev=breaks.preceding(split);
                    if(prev<=start||end-prev>4)break;
                    split=prev;
                }
                if(split>start&&characters.isBoundary(split)&&measured.getAdvanceBetween(split,text.length())<=width)
                    end=split;
            }
            // Balance a short following line at a sentence boundary instead of isolating
            // the last one or two words. Identifiers remain in the same text run.
            if(end<text.length()&&measured.getLineBreakIndex(end,width*.38f)==text.length()){
                for(int split=end;split>start;split--){
                    char mark=text.charAt(split-1);
                    if("。！？；".indexOf(mark)<0&&!(mark=='.'&&Character.isWhitespace(text.charAt(split))))continue;
                    if(measured.getAdvanceBetween(start,split)>=width*.28f&&
                            measured.getAdvanceBetween(split,text.length())<=width)end=split;
                    break;
                }
            }
            int tail=end;
            while(tail>start&&Character.isWhitespace(text.charAt(tail-1)))tail--;
            int next=end;
            while(next<text.length()&&Character.isWhitespace(text.charAt(next)))next++;
            if(tail>start){
                if(rows.size()==limit-1&&next<text.length()){
                    String last;
                    TextLayout line;
                    do{
                        last=text.substring(start,tail).stripTrailing()+"…";
                        line=new TextLayout(styled(last,Math.max(0,cue-start),review).getIterator(),context);
                        if(line.getAdvance()<=width||tail<=start)break;
                        tail=characters.preceding(tail);
                    }while(tail>=start);
                    rows.add(new Row(last,line));
                    break;
                }
                rows.add(new Row(text.substring(start,tail),measured.getLayout(start,tail)));
            }
            start=next;
        }
        return rows;
    }
}
