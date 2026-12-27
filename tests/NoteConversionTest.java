package habitat;

import java.nio.file.*;
import java.io.IOException;
import java.util.*;
import com.google.gson.JsonParser;
import static habitat.AtlasData.*;

public final class NoteConversionTest {
    interface Task {void go() throws Exception;}
    static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    static void refuse(Task task)throws Exception{
        try{task.go();throw new AssertionError("Expected refusal");}
        catch(IOException|IllegalArgumentException expected){}
    }
    static void outlineTest(){
        String path="src/Main.java";
        var manual=new ProjectNotes.Note(new Anchor(path,3,9,""),"计算总价",List.of("读取价格","读取价格"));
        var frames=ProjectNotes.outline(path,15,List.of(
                new ProjectNotes.Section(5,7,55,"检查数量","branch"),
                new ProjectNotes.Section(3,3,31,"参数","variable"),
                new ProjectNotes.Section(1,15,0,"Main","class"),
                new ProjectNotes.Section(3,9,30,"total","function"),
                new ProjectNotes.Section(11,14,100,"print","function"),
                new ProjectNotes.Section(12,16,110,"越界","detail")),
                List.of(manual,new ProjectNotes.Note(new Anchor("Other.java",6,6,""),"其他文件",List.of())));
        check(frames.size()==4,"one frame per start line, valid local ranges only");
        var root=frames.getFirst();
        var total=frames.get(1);
        check(root.source.role().equals("module")&&root.parent==null,"module owns first line");
        check(root.steps.size()==2&&root.steps.get(1).target().first()==11,"only direct children");
        check(total.parent==root&&frames.get(2).parent==total&&frames.get(3).parent==root,"return path");
        var block=frames.get(2);
        check(root.ancestors(4).isEmpty(),"module has no path row");
        check(block.ancestors(1).equals(List.of(total)),"narrow path keeps nearest parent");
        check(block.ancestors(4).equals(List.of(root,total)),"outer to inner, no self link");
        check(NoteLayer.Label.pageDirection(19,20,68)==-1,"previous page");
        check(NoteLayer.Label.pageDirection(20,20,68)==0&&NoteLayer.Label.pageDirection(67,20,68)==0,
                "page number is inert");
        check(NoteLayer.Label.pageDirection(68,20,68)==1,"next page");
        check(total.notes.contains(manual)&&root.steps.getFirst().title().equals(manual.text()),"manual title");
        check(total.steps.size()==2&&total.steps.getFirst().target()==null,"no guessed jump for repeated prose");
        var jump=total.steps.getLast();
        check(jump.target().path().equals(path)&&jump.target().first()==5&&jump.offset()==55,"exact block target");
        var shortened=ProjectNotes.outline(path,2,List.of(total.source),List.of(manual));
        check(shortened.size()==1&&shortened.getFirst().steps.isEmpty(),"removed ranges leave no jump");
        var first=new ProjectNotes.Section(4,4,40,"准备","logic");
        var price=new ProjectNotes.Section(6,7,60,"读取价格","link");
        var nested=new ProjectNotes.Section(7,7,70,"读取价格","variable");
        var linked=ProjectNotes.outline(path,15,List.of(total.source,first,price,nested),List.of(manual));
        var actions=linked.get(1).steps;
        check(actions.size()==2&&actions.getFirst().target().first()==6,"unique child keeps prose order");
        check(actions.getFirst().offset()==60&&actions.getFirst().role().equals("link"),"preserve symbol action");
        check(actions.getLast().target().first()==4,"unmatched source remains visible");
        var guide=linked.get(1).guide(manual);
        var navigation=linked.get(1).reading(manual,false);
        check(navigation.size()==1&&navigation.getFirst().target().first()==6,
                "only the authored behavior, no extra calls or definitions");
        var parent=new ProjectNotes.Note(new Anchor(path,1,1,""),"买够五件才打折",List.of("读取价格","满五件只减一次"));
        var child=new ProjectNotes.Note(new Anchor(path,6,7,"","读取价格"),"价格不变，优惠只影响整单。",List.of());
        var explain=ProjectNotes.readingOutline(path,15,List.of(total.source,price,nested),List.of(parent,child));
        check(explain.size()==2&&explain.getLast().parent==explain.getFirst(),"skip all undocumented levels");
        var actionsForReader=explain.getFirst().reading(parent,false);
        check(actionsForReader.size()==2&&actionsForReader.getFirst().offset()==60&&actionsForReader.getLast().target()==null,
                "evidence-based prose with a verified jump through enclosing code");
        check(explain.getLast().caption().equals("读取价格")&&explain.getLast().reading(child,false).isEmpty(),
                "do not expand source tokens after clicking a step");
        check(ProjectNotes.readingOutline(path,15,List.of(total.source,price,nested),List.of()).size()==1,"no fabricated overview");
        check(guide.size()==1&&guide.getFirst().offset()==60,"only authored steps, retaining navigation");
        check(root.guide(new ProjectNotes.Note(manual.anchor(),"",List.of())).isEmpty(),"no synthetic logic");
        check(ProjectNotes.sharedPlans(List.of(manual)).isEmpty(),"single guide should remain visible");
        var other=new ProjectNotes.Note(new Anchor(path,10,11,""),"另一段",manual.logic());
        check(ProjectNotes.sharedPlans(List.of(manual,other)).contains(manual.logic()),"legacy duplicate plans");
        var moved=new ProjectNotes.Section(8,8,80,"读取价格","link");
        var ambiguous=ProjectNotes.outline(path,15,List.of(total.source,price,moved),List.of(manual)).get(1).steps;
        check(ambiguous.size()==3&&ambiguous.getFirst().target()==null,"duplicate titles keep discussion");
        check(ProjectNotes.outline(path,15,List.of(total.source,price,moved),List.of(manual))
                .get(1).guide(manual).getFirst().target()==null,"ambiguous reader step never jumps");
        check(ambiguous.get(1).target().first()==6&&ambiguous.get(2).target().first()==8,"distinct line choices");
        var updated=ProjectNotes.outline(path,15,List.of(total.source,moved),List.of(manual)).get(1).steps;
        check(updated.size()==1&&updated.getFirst().offset()==80,"rebuild resolves moved child");
        var deep=ProjectNotes.outline(path,15,List.of(total.source,block.source,nested),List.of(manual));
        check(deep.get(1).steps.getFirst().target()==null,"no jump across levels");
    }
    private static List<NoteConversion.Token> hashComments(String text){
        var tokens=new ArrayList<NoteConversion.Token>();
        var match=java.util.regex.Pattern.compile("#[^\\n]*").matcher(text);
        while(match.find())tokens.add(new NoteConversion.Token(match.start(),match.end()));
        return tokens;
    }
    static void conversions()throws Exception{
        String file="album.py",code="def get(url):\n    return cache[url]";
        var note=new ProjectNotes.Note(new Anchor(file,1,2,digest(code),"图片从哪来？"),
                "优先使用本地图片。",List.of("查找缓存","├─ 有 → 直接用","└─ 没有 → 下载"));
        var export=NoteConversion.prepare(NoteConversion.Op.EXPORT,file,code,1,1,null,List.of(note),NoteConversionTest::hashComments);
        var draft=NoteConversion.prepare(NoteConversion.Op.DRAFT,file,code,2,2,note,List.of(),NoteConversionTest::hashComments);
        check(draft.from().isEmpty()&&draft.to().isEmpty()&&draft.result(code).equals(export.result(code)),
                "new explanation can go straight into source with no intermediate note");
        refuse(()->NoteConversion.prepare(NoteConversion.Op.DRAFT,file,code,2,2,note,List.of(note),NoteConversionTest::hashComments));
        var dual=GuideDraft.combine(note.anchor(),note,note.prose(),"返回 cache[url] 的值。");
        for(boolean literal:List.of(true,false)){
            var embedded=NoteConversion.prepare(NoteConversion.Op.EXPORT,file,code,1,1,dual,List.of(dual),
                    List.of(),NoteConversionTest::hashComments,literal);
            String only=embedded.result(code);
            check(only.contains("返回 cache[url]")==literal&&only.contains("优先使用")!=literal,"only selected version goes to source");
            var back=NoteConversion.prepare(NoteConversion.Op.IMPORT,file,only,1,1,null,List.of(),
                    List.of(embedded.remember()),NoteConversionTest::hashComments);
            var restored=back.to().getFirst();
            check(restored.prose().equals(dual.prose())&&restored.view(true).prose().equals(dual.view(true).prose())
                    &&back.result(only).equals(code)&&restored.anchor().equals(note.anchor()),"two styles lost after import");
            var stale=NoteConversion.prepare(NoteConversion.Op.IMPORT,file,only.replace("return cache[url]","return None"),1,1,null,
                    List.of(),List.of(embedded.remember()),NoteConversionTest::hashComments);
            check(stale.to().getFirst().translation()==null&&stale.forget()==null,"stale alternate attached");
        }
        String rendered=export.result(code);
        check(rendered.startsWith("# 【图片从哪来？】\n# 优先使用本地图片。")&&rendered.endsWith(code)&&
                export.from().equals(List.of(note))&&export.to().isEmpty(),"guide to normal source comments");
        var restore=NoteConversion.prepare(NoteConversion.Op.IMPORT,file,rendered,1,7,null,List.of(),NoteConversionTest::hashComments);
        var pinned=restore.to().getFirst();
        var reimport=NoteConversion.prepare(NoteConversion.Op.IMPORT,file,"\n"+rendered,3,3,null,List.of(),
                List.of(export.remember()),NoteConversionTest::hashComments);
        var relinked=reimport.to().getFirst();
        check(relinked.anchor().first()==2&&relinked.anchor().last()==3&&relinked.logic().equals(note.logic())&&
                reimport.forget().equals(export.remember()),"moved embedded note remembers its entire range and steps");
        var edited=NoteConversion.prepare(NoteConversion.Op.IMPORT,file,rendered.replace("return cache[url]","return None"),
                1,1,null,List.of(),List.of(export.remember()),NoteConversionTest::hashComments);
        check(edited.to().getFirst().anchor().last()==1,"stale fingerprint silently expanded scope");
        check(restore.result(rendered).equals(code)&&pinned.anchor().equals(note.anchor())&&
                pinned.text().equals(note.text())&&pinned.logic().equals(note.logic()),"recovered label, steps and range");
        String inline="    return 4   # 四张图";
        var incoming=NoteConversion.prepare(NoteConversion.Op.IMPORT,file,inline,1,1,null,List.of(),NoteConversionTest::hashComments);
        String shorter=incoming.result(inline);
        check(shorter.equals("    return 4"),"inline import touched code");
        var outgoing=NoteConversion.prepare(NoteConversion.Op.EXPORT,file,shorter,1,1,null,incoming.to(),NoteConversionTest::hashComments);
        check(outgoing.result(shorter).equals(inline),"inline whitespace");
        var outer=new ProjectNotes.Note(new Anchor(file,1,3,digest("def f():\n    # 提示\n    return 1")),"外层",List.of());
        var inner=NoteConversion.prepare(NoteConversion.Op.IMPORT,file,"def f():\n    # 提示\n    return 1",2,2,
                null,List.of(outer),NoteConversionTest::hashComments);
        check(inner.from().equals(List.of(outer))&&ProjectNotes.locate(inner.to(),file,"def f():\n    return 1").size()==2,
                "outer note keeps its code when inner comments move");
        var extend=NoteConversion.prepare(NoteConversion.Op.EXTEND,file,code+"\n# end",1,3,note,List.of(note),NoteConversionTest::hashComments);
        check(extend.to().getFirst().anchor().last()==3&&extend.to().getFirst().logic().equals(note.logic()),"extend without losing steps");
        for(String protectedText:List.of("#!/bin/python\npass","# coding: utf-8\npass","# noqa\nx=1",
                "# alone","# duplicated\npass\npass"))
            refuse(()->NoteConversion.prepare(NoteConversion.Op.IMPORT,file,protectedText,1,1,null,List.of(),NoteConversionTest::hashComments));
        refuse(()->NoteConversion.prepare(NoteConversion.Op.IMPORT,file,"a = '# fake'",1,1,null,List.of(),x->List.of()));
        var unsafe=new ProjectNotes.Note(note.anchor(),"提示",List.of(),new ProjectNotes.Comment("# 提示\nx=3\n",false));
        refuse(()->NoteConversion.prepare(NoteConversion.Op.EXPORT,file,code,1,1,null,List.of(unsafe),NoteConversionTest::hashComments));
        refuse(()->NoteConversion.prepare(NoteConversion.Op.IMPORT,file,"# 已有\n"+code,1,1,null,List.of(note),NoteConversionTest::hashComments));
        System.out.println("Comment conversion, structured notes, protected lines and nested anchors OK");
    }
    public static void main(String[] args)throws Exception{
        outlineTest();conversions();
        System.out.println("Navigation, authored steps and note conversion passed.");
    }
}
