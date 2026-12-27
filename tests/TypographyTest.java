package habitat;

import javax.swing.*;
import javax.swing.text.StyleConstants;
import java.awt.*;
import java.util.List;

final class TypographyTest {
    private static void check(boolean ok,String what){
        if(!ok)throw new AssertionError(what);
    }
    public static void main(String[] args)throws Exception{
        SwingUtilities.invokeAndWait(()->{
            var manual=new JLabel();
            for(int size:new int[]{12,16,20}){
                var fm=manual.getFontMetrics(new Font(Font.DIALOG,Font.PLAIN,size));
                var reading=EditorLayoutTest.type(size,true);
                String input="缓存命中后返回原数据。 Never replace an existing file until the download succeeds.";
                for(int width:new int[]{96,170,280}){
                    var measured=reading.wrap(input,width,20,0,false);
                    var rows=measured.stream().map(GuideText.Row::text).toList();
                    check(measured.stream().allMatch(r->r.width()<=width),"line too wide "+rows);
                    check(rows.stream().noneMatch(r->r.startsWith("。")),"orphan punctuation "+rows);
                    check(String.join("",rows).replace(" ","").equals(input.replace(" ","")),"lost text");
                    String label=Ink.fitLocation(fm,"very-long-name-Controller.java  L128",width);
                    check(label.endsWith("L128")&&fm.stringWidth(label)<=width,"line number "+label);
                }
                String prose="Download failed before saving.";
                String leaf=Ink.fitLocation(fm,"nested/really/long/path/loader.py   L12–15",fm.stringWidth("…/loader.py   L12–15")+1);
                check(leaf.endsWith("loader.py  L12–15"),"path lost filename "+leaf);
                String preview=Ink.fit(fm,prose,fm.stringWidth("Download failed bef…"));
                check(preview.equals("Download failed…"),"broken word "+preview);
                String cluster="a\u0301";String value=cluster.repeat(20);
                for(int width=0;width<100;width++){
                    var result=Ink.fit(fm,value,width);
                    check(fm.stringWidth(result)<=width&&!result.endsWith("a…"),"split accent "+result);
                }
                String symbol="👩‍💻";
                for(int width=1;width<120;width++){
                    String shown=Ink.fit(fm,symbol.repeat(18),width).replace("…","");
                    check(shown.replace(symbol,"").isEmpty(),"split emoji "+shown);
                }
                var rows=reading.wrap("The cache entry is empty. A refresh skips the lookup.",160,1,0,false);
                check(rows.size()==1&&rows.getFirst().text().endsWith("…")&&rows.getFirst().width()<=160,"missing ellipsis");
            }
            var head=Ink.heading("book","Guide","a-very-long-file-name.java  L119–135");
            head.setSize(220,30);head.doLayout();
            var location=(JLabel)head.getComponent(1);
            check(head.getPreferredSize().width<=head.getWidth(),"path forced popup wider");
            String position=location.getText();
            check(position.endsWith("L119–135")&&position.equals(location.getAccessibleContext().getAccessibleName()),"position lost");
            String raw="## Cache policy\n**A hit** returns `cached`.\n- 已保存的内容不变。\n```java\n# literal **stars**\n```\nDone.";
            var reply=new Reply(Ink.text);
            for(int k=1;k<=raw.length();k++)reply.render(raw.substring(0,k));
            String visible=reply.getText();
            check(reply.source().equals(raw)&&visible.equals("Cache policy\nA hit returns cached.\n•  已保存的内容不变。\n# literal **stars**\nDone."),visible.replace("\r","<CR>").replace("\n","<LF>"));
            check(StyleConstants.isBold(reply.getStyledDocument().getCharacterElement(visible.indexOf("A hit")).getAttributes()),"missing emphasis");
            reply.render("A **download error** propagates before `cache.put` runs.");
            check(reply.getText().equals("A download error propagates before cache.put runs."),"lost span spacing");
            reply.render("~~~python\n# import **only**\n    return 缓存\n~~~\nNext");
            check(reply.getText().equals("# import **only**\n    return 缓存\nNext"),"changed fenced source");
            reply.render("abc");reply.render("xyz");
            check(reply.getText().equals("xyz"),"same length replacement");
            reply.render("Title\n**source**\n# comment",5);
            check(reply.getText().endsWith("**source**\n# comment"),"conflict preview was formatted");
            reply.render("a".repeat(180));reply.setSize(160,32767);
            int narrow=reply.getPreferredSize().height;
            reply.setSize(400,32767);
            check(narrow>reply.getPreferredSize().height,"long identifiers overflow the column");
            var dialog=new Reply(Ink.text);
            dialog.render("**answer**");dialog.render("**answer**\n# next");
            check(dialog.getText().equals("answer\nnext"),"duplicate response");
            dialog.message("waiting");dialog.render("**answer**");
            check(dialog.getText().equals("answer"),"stale status");
            var style=EditorLayoutTest.type(14,true);
            int room=style.wrap("download(url)",300,1,0,false).getFirst().width()+2;
            var rowsForCode=style.wrap("调用 download(url) 读取数据。",room,20,0,false);
            check(rowsForCode.stream().anyMatch(r->r.text().contains("download(url)")),"split call "+rowsForCode);
            for(String word:List.of("a\u0301","👩‍💻")){
                var parts=style.wrap(word.repeat(8),26,40,0,false);
                check(parts.stream().allMatch(p->p.text().replace(word,"").isEmpty()),"split grapheme "+word);
            }
            System.out.println("Typography, mixed scripts, source fidelity and streaming replies passed.");
        });
    }
}
