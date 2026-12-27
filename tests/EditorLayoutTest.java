package habitat;

import com.intellij.openapi.editor.*;
import com.intellij.openapi.editor.colors.EditorColorsScheme;
import com.intellij.openapi.editor.colors.EditorFontType;
import com.intellij.openapi.editor.colors.EditorColors;
import com.intellij.openapi.editor.markup.TextAttributes;
import com.intellij.ui.JBColor;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.List;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Exercise the actual inlay with fixed editor metrics. Surrounding Python text is a fixture,
 * not a screenshot of a running IDE. No display, installation, account or filesystem writes
 * are required unless a preview directory is supplied.
 */
public final class EditorLayoutTest {
    static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    static <T> T proxy(Class<T> type,Map<String,Object> answers){
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(),new Class[]{type},(obj,method,args)->{
            if(answers.containsKey(method.getName()))return answers.get(method.getName());
            throw new AssertionError(type.getSimpleName()+"."+method.getName());
        }));
    }
    static final String FILE="images/loader.py";
    final String source;
    final List<ProjectNotes.Frame> frames;
    EditorLayoutTest(Path root)throws Exception {
        var book=new ProjectNotes(root);book.load();
        source=Files.readString(root.resolve(FILE)).replace("\r\n","\n");
        var notes=ProjectNotes.locate(book.all(),FILE,source);
        var atlas=AtlasData.saved(root);
        var anchors=atlas.nodes.stream().flatMap(n->n.anchors.stream()).filter(a->a.path().equals(FILE)).toList();
        frames=ProjectNotes.readingOutline(FILE,source.split("\n",-1).length,List.of(),notes);
        var owners=new SourceIndex(source).owners(FILE,anchors,frames);
        NoteLayer.addLinks(frames,FILE,owners,atlas);
        check(notes.size()==3,"three Luma explanations");
    }
    private static final Pattern PY=Pattern.compile(
        "\"\"\".*?\"\"\"|\"[^\"]*\"|\\b(?:from|import|def|if|not|is|return|True|False|None|load_image)\\b|[^\"\\w]+|\\w+|.");
    // Keep the fixture readable in split panes. In the IDE soft wraps are provided by the editor.
    static int code(Graphics2D g,String line,int x,int y,Color fg,boolean dark,int right,int lineHeight){
        int continuation=x+2*g.getFontMetrics(Ink.codeFont(14)).charWidth(' ');
        var m=PY.matcher(line);
        var font=Ink.codeFont(14);
        while(m.find()){
            String s=m.group();Color c=fg;
            if(s.startsWith("\"\"\""))c=new Color(dark?0x5F826B:0x647B6C);
            else if(s.startsWith("\""))c=new Color(dark?0x6AAB73:0x067D17);
            else if(s.equals("load_image"))c=new Color(dark?0x56A8F5:0x00627A);
            else if(s.matches("from|import|def|if|not|is|return|True|False|None"))c=new Color(dark?0xCF8E6D:0x0033B3);
            g.setColor(c);g.setFont(font.canDisplayUpTo(s)<0?font:Ink.font(13,false));
            var fm=g.getFontMetrics();
            if(x>continuation&&x+fm.stringWidth(s)>right&&fm.stringWidth(s)<=right-continuation){
                x=continuation;y+=lineHeight;
            }
            for(int start=0;start<s.length();){
                int end=s.length();
                while(end>start&&x+fm.stringWidth(s.substring(start,end))>right)end=s.offsetByCodePoints(end,-1);
                check(end>start,"source glyphs fit in the simulated editor");
                String part=s.substring(start,end);
                g.drawString(part,x,y);
                x+=fm.stringWidth(part);
                if(end<s.length()){x=continuation;y+=lineHeight;}
                start=end;
            }
        }
        return y;
    }
    static TextAttributes tone(int rgb){
        var a=new TextAttributes();
        a.setForegroundColor(new Color(rgb));
        return a;
    }
    static EditorColorsScheme scheme(boolean dark,Color bg,Color fg,Font code){
        var comment=tone(dark?0x7A7E85:0x8C8C8C);
        var link=tone(dark?0x548AF7:0x006DCC);
        var number=new Color(dark?0x4B5059:0xAEB3C2);
        return (EditorColorsScheme)Proxy.newProxyInstance(EditorColorsScheme.class.getClassLoader(),
                new Class[]{EditorColorsScheme.class},(instance,method,args)->switch(method.getName()){
                    case "getDefaultBackground"->bg;
                    case "getDefaultForeground"->fg;
                    case "getFont"->code;
                    case "getAttributes"->args[0]==EditorColors.REFERENCE_HYPERLINK_COLOR?link:comment;
                    case "getColor"->number;
                    default->throw new AssertionError("scheme."+method.getName());
                });
    }
    static GuideText type(int size,boolean dark){
        var palette=scheme(dark,dark?new Color(0x191A1C):Color.WHITE,dark?new Color(0xBCBEC4):Color.BLACK,
            Ink.codeFont(14).deriveFont((float)size));
        return new GuideText(proxy(Editor.class,Map.of("getColorsScheme",palette,"getContentComponent",new JPanel(),
                "getLineHeight",Math.round(size*1.6f))));
    }
    static void grid(){
        check(NoteLayer.Label.indentation(" \t  code",0,8,4)==6,"tab after a space");
        check(NoteLayer.Label.indentation("\t\tfoo",0,5,8)==16,"two tab stops");
        check(NoteLayer.Label.indentation("    x",0,5,4)==4,"four spaces");
        check(NoteLayer.Label.indentation("bar",0,3,4)==0,"top level");
        for(boolean dark:new boolean[]{false,true}){
            var normal=type(14,dark);
            var large=type(21,dark);
            check(large.code.getSize2D()>normal.code.getSize2D()&&large.row>normal.row,"editor zoom follows content");
            var background=dark?new Color(0x191A1C):Color.WHITE;
            for(var c:List.of(normal.ink,normal.detail,normal.subtle,normal.symbol,normal.marker,normal.warning,normal.link)){
                check(GuideText.contrast(c,background)>=4.5,"legible text and targets "+c);
            }
            check(GuideText.contrast(normal.ink,background)<GuideText.contrast(dark?new Color(0xBCBEC4):Color.BLACK,background),
                    "summary should be quieter than the code");
        }
    }
    BufferedImage preview(int w,boolean dark,boolean hover,boolean expanded,int scale){
        JBColor.setDark(dark);
        Color bg=new Color(dark?0x191A1C:0xFFFFFF),fg=new Color(dark?0xBCBEC4:0x080808);
        var scheme=scheme(dark,bg,fg,Ink.codeFont(14));
        int gutter=56,lineHeight=23;
        var scroll=proxy(ScrollingModel.class,Map.of("getHorizontalScrollOffset",0,"getVisibleArea",new Rectangle(0,0,w-gutter,700)));
        var panel=new JPanel();
        var editor=proxy(Editor.class,Map.of("getColorsScheme",scheme,"getScrollingModel",scroll,"getContentComponent",panel,"getLineHeight",lineHeight));
        var raw=proxy(Inlay.class,Map.of("getEditor",editor));
        var image=new BufferedImage(w*scale,1900*scale,BufferedImage.TYPE_INT_RGB);
        var g=image.createGraphics();
        g.scale(scale,scale);
        g.setColor(bg);g.fillRect(0,0,w,image.getHeight());
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(dark?0x323438:0xEBECF0));g.drawLine(gutter-4,0,gutter-4,image.getHeight());
        int y=12,n=0;
        String[] lines=source.split("\n",-1);
        for(int k=1;k<=19;k++){
            for(var frame:frames)if(frame.source.first()==k&&!frame.notes.isEmpty()){
                var note=frame.notes.getFirst();
                var label=NoteLayer.Label.forFrame(frame,note,note,false);
                label.columns=NoteLayer.Label.indentation(lines[k-1],0,lines[k-1].length(),4);
                boolean main=k==10;
                check(main==label.outline,"one top-level outline, no repeated references");
                int width=label.calcWidthInPixels(raw);
                var mark=proxy(Inlay.class,Map.of("getEditor",editor,"getWidthInPixels",width));
                int closed=label.calcHeightInPixels(mark);
                check(!label.expanded,"compact on first open");
                if(!main&&scheme.getFont(EditorFontType.PLAIN).getSize()==14){
                    var typography=type(14,dark);
                    int room=width-label.left-typography.lead-Ink.s(2);
                    int full=typography.wrap(label.summary(),room,100,0,false).size()*lineHeight;
                    check(closed==full,"the full Luma comment stays readable in a split");
                }
                if(w>=640){
                    check(closed==lineHeight,"short note takes one code line, got "+closed);
                    check(label.left==(main?0:4*panel.getFontMetrics(scheme.getFont(EditorFontType.PLAIN)).charWidth(' ')-type(14,dark).lead),
                        "annotation follows code indentation");
                }
                check(label.containsTitle(label.left+2,closed/3),"missing title target");
                check(!label.containsTitle(width+5,closed/3),"outside title");
                label.highlight(null,-1,true);
                check(label.calcHeightInPixels(mark)==closed,"hover does not move source");
                label.expanded=main;label.hover=hover&&main;
                int h=label.calcHeightInPixels(mark);
                check(h>0&&h==label.calcHeightInPixels(mark),"stable height");
                if(main){
                    check(label.flow.size()==4&&label.links.size()==2&&label.tests.size()==6,"evidence and references");
                    check(h>closed,"collapsed vs. expanded");
                    // An expanded heading can exceed the compact three-row limit.
                    int first=closed;
                    while(first<h&&label.hit(mark,first)<0)first++;
                    check(first<h&&label.hit(mark,first)==0&&label.hit(mark,first-1)==-1,"first evidence follows the full title");
                    check(label.containsStep(0,label.left+Math.round(scheme.getFont(EditorFontType.PLAIN).getSize2D()*1.6f),first),
                        "clickable line reference");
                    check(!label.containsStep(0,width+10,first)&&!label.containsStep(0,label.left,first),"empty area is not a jump target");
                    if(w>=506)check(first==closed,"no extra rows before the first reference");
                    if(w>=640){
                        check(!label.details.isEmpty()&&!label.more.isEmpty(),"wide hover affordances");
                        check(!label.details.intersects(label.more)&&label.more.getMaxX()<=width,"distinct actions");
                    }
                    check(!label.more.contains(0,h-1),"menu beyond title");
                    var hit=new LinkedHashSet<NoteLayer.Label.Destination>();
                    for(int dy=0;dy<h;dy+=2)for(int dx=0;dx<width;dx+=4){
                        var entry=label.destination(dx,dy);
                        if(entry!=null)hit.add(entry);
                    }
                    check(hit.size()==3,"all navigation targets are clickable");
                    int testLinks=0;
                    for(var item:hit){
                        if(item.jump()==null)testLinks++;
                        check(item.bounds().x>=0&&item.bounds().getMaxX()<=width&&item.bounds().getMaxY()<=h,"visible link");
                        for(var other:hit)check(item==other||!item.bounds().intersects(other.bounds()),"no overlap");
                        check(label.hit(mark,item.bounds().y)==-1,"links do not overlap evidence");
                    }
                    check(testLinks==1,"one test shortcut");
                    label.expanded=false;
                    check(label.calcHeightInPixels(mark)==closed&&label.destination(30,h-13)==null,"fold resets hit areas");
                    label.expanded=true;label.calcHeightInPixels(mark);
                }
                if(main&&!expanded){label.expanded=false;h=label.calcHeightInPixels(mark);}
                label.paint(mark,(Graphics)g,new Rectangle(gutter,y,width,h),null);
                y+=h;n++;
            }
            g.setFont(Ink.codeFont(12));g.setColor(new Color(dark?0x646A73:0x8C93A1));
            g.drawString(""+k,gutter-22-g.getFontMetrics().stringWidth(""+k),y+16);
            if(lines[k-1].startsWith("        ")){
                g.setColor(new Color(dark?0x323438:0xEBECF0));
                int x=gutter+4*g.getFontMetrics(Ink.codeFont(14)).charWidth(' ');
                g.drawLine(x,y,x,y+lineHeight-1);
            }
            y=code(g,lines[k-1],gutter,y+16,fg,dark,w-8,lineHeight)-16+lineHeight;
        }
        check(n==3,"inlays");
        g.dispose();
        return image.getSubimage(0,0,w*scale,(y+12)*scale);
    }
    public static void main(String[] args)throws Exception {
        check(GraphicsEnvironment.isHeadless(),"must run without windows");
        UIManager.put("Label.font",new Font(Font.DIALOG,Font.PLAIN,12));
        grid();
        var fixture=new EditorLayoutTest(Path.of(args.length>1?args[1]:"example-luma"));
        var dir=args.length>0&&!args[0].isEmpty()?Files.createDirectories(Path.of(args[0])):null;
        for(int w:new int[]{264,364,506,656,840}){
            for(boolean dark:new boolean[]{true,false}){
                var first=fixture.preview(w,dark,false,false,1);
                var expanded=fixture.preview(w,dark,false,true,1);
                check(first.getHeight()<expanded.getHeight(),"details must take more space");
                if(dir!=null){
                    var name=(dark?"dark":"light")+"-"+w+".png";
                    ImageIO.write(first,"png",dir.resolve("reader-"+name).toFile());
                    ImageIO.write(expanded,"png",dir.resolve("expanded-"+name).toFile());
                }
            }
        }
        var hover=fixture.preview(840,true,true,true,1);
        if(dir!=null)ImageIO.write(hover,"png",dir.resolve("hover-dark-840.png").toFile());
        var retina=fixture.preview(656,true,false,false,2);
        if(dir!=null)ImageIO.write(retina,"png",dir.resolve("reader-dark-656@2x.png").toFile());
        UIManager.put("Label.font",new Font(Font.DIALOG,Font.PLAIN,16));
        fixture.preview(290,true,true,true,1);fixture.preview(520,false,true,false,1);
        System.out.println("Editor layout: 24 renders, indentation, contrast, font size, hit testing and folding OK");
    }
}
