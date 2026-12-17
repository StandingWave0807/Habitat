package habitat;

import java.nio.file.*;
import java.io.IOException;
import java.util.*;
import com.google.gson.JsonParser;
import static habitat.AtlasData.*;

public final class PairTest {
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
        var export=NoteConversion.prepare(NoteConversion.Op.EXPORT,file,code,1,1,null,List.of(note),PairTest::hashComments);
        var draft=NoteConversion.prepare(NoteConversion.Op.DRAFT,file,code,2,2,note,List.of(),PairTest::hashComments);
        check(draft.from().isEmpty()&&draft.to().isEmpty()&&draft.result(code).equals(export.result(code)),
                "new explanation can go straight into source with no intermediate note");
        refuse(()->NoteConversion.prepare(NoteConversion.Op.DRAFT,file,code,2,2,note,List.of(note),PairTest::hashComments));
        var dual=GuideDraft.combine(note.anchor(),note,note.prose(),"返回 cache[url] 的值。");
        for(boolean literal:List.of(true,false)){
            var embedded=NoteConversion.prepare(NoteConversion.Op.EXPORT,file,code,1,1,dual,List.of(dual),
                    List.of(),PairTest::hashComments,literal);
            String only=embedded.result(code);
            check(only.contains("返回 cache[url]")==literal&&only.contains("优先使用")!=literal,"only selected version goes to source");
            var back=NoteConversion.prepare(NoteConversion.Op.IMPORT,file,only,1,1,null,List.of(),
                    List.of(embedded.remember()),PairTest::hashComments);
            var restored=back.to().getFirst();
            check(restored.prose().equals(dual.prose())&&restored.view(true).prose().equals(dual.view(true).prose())
                    &&back.result(only).equals(code)&&restored.anchor().equals(note.anchor()),"two styles lost after import");
            var stale=NoteConversion.prepare(NoteConversion.Op.IMPORT,file,only.replace("return cache[url]","return None"),1,1,null,
                    List.of(),List.of(embedded.remember()),PairTest::hashComments);
            check(stale.to().getFirst().translation()==null&&stale.forget()==null,"stale alternate attached");
        }
        String rendered=export.result(code);
        check(rendered.startsWith("# 【图片从哪来？】\n# 优先使用本地图片。")&&rendered.endsWith(code)&&
                export.from().equals(List.of(note))&&export.to().isEmpty(),"guide to normal source comments");
        var restore=NoteConversion.prepare(NoteConversion.Op.IMPORT,file,rendered,1,7,null,List.of(),PairTest::hashComments);
        var pinned=restore.to().getFirst();
        var reimport=NoteConversion.prepare(NoteConversion.Op.IMPORT,file,"\n"+rendered,3,3,null,List.of(),
                List.of(export.remember()),PairTest::hashComments);
        var relinked=reimport.to().getFirst();
        check(relinked.anchor().first()==2&&relinked.anchor().last()==3&&relinked.logic().equals(note.logic())&&
                reimport.forget().equals(export.remember()),"moved embedded note remembers its entire range and steps");
        var edited=NoteConversion.prepare(NoteConversion.Op.IMPORT,file,rendered.replace("return cache[url]","return None"),
                1,1,null,List.of(),List.of(export.remember()),PairTest::hashComments);
        check(edited.to().getFirst().anchor().last()==1,"stale fingerprint silently expanded scope");
        check(restore.result(rendered).equals(code)&&pinned.anchor().equals(note.anchor())&&
                pinned.text().equals(note.text())&&pinned.logic().equals(note.logic()),"recovered label, steps and range");
        String inline="    return 4   # 四张图";
        var incoming=NoteConversion.prepare(NoteConversion.Op.IMPORT,file,inline,1,1,null,List.of(),PairTest::hashComments);
        String shorter=incoming.result(inline);
        check(shorter.equals("    return 4"),"inline import touched code");
        var outgoing=NoteConversion.prepare(NoteConversion.Op.EXPORT,file,shorter,1,1,null,incoming.to(),PairTest::hashComments);
        check(outgoing.result(shorter).equals(inline),"inline whitespace");
        var outer=new ProjectNotes.Note(new Anchor(file,1,3,digest("def f():\n    # 提示\n    return 1")),"外层",List.of());
        var inner=NoteConversion.prepare(NoteConversion.Op.IMPORT,file,"def f():\n    # 提示\n    return 1",2,2,
                null,List.of(outer),PairTest::hashComments);
        check(inner.from().equals(List.of(outer))&&ProjectNotes.locate(inner.to(),file,"def f():\n    return 1").size()==2,
                "outer note keeps its code when inner comments move");
        var extend=NoteConversion.prepare(NoteConversion.Op.EXTEND,file,code+"\n# end",1,3,note,List.of(note),PairTest::hashComments);
        check(extend.to().getFirst().anchor().last()==3&&extend.to().getFirst().logic().equals(note.logic()),"extend without losing steps");
        for(String protectedText:List.of("#!/bin/python\npass","# coding: utf-8\npass","# noqa\nx=1",
                "# alone","# duplicated\npass\npass"))
            refuse(()->NoteConversion.prepare(NoteConversion.Op.IMPORT,file,protectedText,1,1,null,List.of(),PairTest::hashComments));
        refuse(()->NoteConversion.prepare(NoteConversion.Op.IMPORT,file,"a = '# fake'",1,1,null,List.of(),x->List.of()));
        var unsafe=new ProjectNotes.Note(note.anchor(),"提示",List.of(),new ProjectNotes.Comment("# 提示\nx=3\n",false));
        refuse(()->NoteConversion.prepare(NoteConversion.Op.EXPORT,file,code,1,1,null,List.of(unsafe),PairTest::hashComments));
        refuse(()->NoteConversion.prepare(NoteConversion.Op.IMPORT,file,"# 已有\n"+code,1,1,null,List.of(note),PairTest::hashComments));
        System.out.println("Comment conversion, structured notes, protected lines and nested anchors OK");
    }
    static void verify(Path root)throws Exception{
        conversions();
        outlineTest();
        var previous=new ProjectNotes.Note(new Anchor("price.py",7,7,digest("return total")),"原价结算。",List.of());
        var notes=List.of(previous);
        var goal="买够五件，整单只减一次。";
        var intent=ProjectBridge.intent(notes,"price.py","n = 1\nreturn total","return total",goal);
        check(intent.equals("目标　"+goal+"\n原说明　原价结算。"),"compare verified prior behavior to current intent");
        for(String source:List.of("return totals","return total\nreturn total","other"))
            check(ProjectBridge.intent(notes,"price.py",source,"return total",goal).equals("目标　"+goal),"do not guess old behavior");
        check(!ProjectBridge.intent(notes,"main.py","return total","return total",goal).contains("原价"),"wrong file");
        check(!ProjectBridge.intent(notes,"price.py","return total","return total","原价结算。").contains("原说明"),"no duplicate text");
        var early=new ProjectBridge.Receipt(null,null,1,1,8);
        var later=new ProjectBridge.Receipt(null,null,1,12,18);
        var pages=List.of(early,later);
        check(early.sameVersion(later),"same document revision");
        check(!early.sameVersion(new ProjectBridge.Receipt(null,null,2,1,8)),"invalidate stale reads");
        check(ProjectBridge.covered(pages,2,7)==early,"reuse earlier read");
        check(ProjectBridge.covered(pages,12,18)==later,"reuse latest read");
        refuse(()->ProjectBridge.covered(pages,8,12));
        refuse(()->ProjectBridge.covered(pages,9,10));
        refuse(()->ProjectBridge.covered(pages,5,4));
        Files.writeString(root.resolve("Entry.java"),"class Entry {}\n");
        Files.writeString(root.resolve("app.py"),"print('hi')\n");
        for(String path:List.of("../app.py","secrets.py","passwords.java","/Entry.java","C:/Test.java",
            "app.py:notes","src\\file.py",".idea/demo.py","COM1.py","dry./app.py","bin/file.java")){
            refuse(()->ProjectBridge.safePath(root,path,true));
        }
        ProjectBridge.safePath(root,"Entry.java",false);
        ProjectBridge.safePath(root,"src/New.java",true);
        refuse(()->ProjectBridge.safePath(root,"Entry.java",true));
        String raw="def f():\n    return 399";
        var n=new ProjectNotes.Note(new Anchor("app.py",1,2,digest(raw)),"返回价格",List.of("取数量","计算价格"));
        var book=new ProjectNotes(root);book.load();book.put(n);
        var file=root.resolve(".habitat/project.hab");
        check(!Files.readString(file).contains("399")&&!Files.readString(file).contains("def f"),"body leak");
        var loaded=new ProjectNotes(root);loaded.load();
        check(loaded.all().equals(List.of(n)),"roundtrip");
        check(ProjectNotes.locate(loaded.all(),"app.py","\n"+raw).getFirst().anchor().first()==2,"moved");
        check(ProjectNotes.locate(loaded.all(),"app.py",raw+"\n"+raw).isEmpty(),"duplicate");
        check(ProjectNotes.locate(loaded.all(),"app.py",raw+"9").isEmpty(),"modified");
        check(ProjectNotes.locate(loaded.all(),"other.py",raw).isEmpty(),"different file");
        var incoming=new ProjectNotes.Note(new Anchor("app.py",1,1,digest("# intro")),"文件说明",List.of());
        loaded.put(incoming);
        check(ProjectNotes.locate(loaded.all(),"app.py","# intro\n"+raw).size()==2,"lost moved explanation at reused line");
        loaded.put(new ProjectNotes.Note(new Anchor("app.py",1,1,digest("# new")),"改后",List.of()),incoming.anchor().digest());
        check(loaded.all().size()==2&&loaded.all().contains(n),"replacing the wrong explanation");
        refuse(()->loaded.exchange(List.of(),List.of(n)));
        Files.writeString(file,"external");
        refuse(()->loaded.exchange(List.of(n),List.of()));
        refuse(()->book.put(n));refuse(loaded::load);check(Files.readString(file).equals("external"),"lost sidecar");
        var history=new TaskMemory();var node=new Node("入口",0,0,false);
        node.anchors.add(n.anchor());
        var old=history.begin("早先的处理",true,null);old.nodeId=node.id;old.phase="已还原";
        var recent=history.begin("新的结对",true,null);recent.phase="待核验";recent.changed(n.anchor());
        recent.changed(new Anchor("Entry.java",1,1,digest("class Entry {}")));
        var diary=TaskMemory.restore(history.save());
        check(diary.forNode(node)==diary.last()&&diary.stage(node,diary.last()).equals("待核验"),"stale graph after project write");
        check(TaskMemory.restore(history.save().replaceFirst("\"changes\"","\"olderField\"")).entries.size()==2,"old diary");
        var tail=new Verification.Tail();tail.add("Authorization: do-not-emit\nOK: 3 tests");
        check(!tail.report("root").contains("do-not-emit")&&tail.report("root").contains("3 tests"),"tail filter");
        tail.add("x".repeat(9000));check(tail.report("root").length()<=4000,"output limit");
        refuse(()->IdeTool.Call.parse(JsonParser.parseString("{\"action\":\"verify\",\"text\":\"arbitrary\"}").getAsJsonObject()));
        var a=JsonParser.parseString("""
            {"file":"@habitat:{\\"action\\":\\"files\\"}","start":1,"end":1}
            """).getAsJsonObject();
        check(IdeTool.Call.parse(IdeTool.args("inspect_code",a)).action().equals("files"),"legacy bridge");
        for(String text:List.of("等等","先别改","等会儿","暂停一下","等等，能复用这里吗？","停一下！","先停","stop",
                "先等等～","等一下哈","先别写了，我要改方案","先停一下！",
                "pause","PAUSE","hold on"," Hold On! "))
            check(IdeTool.stopWords(text),"stop "+text);
        for(String text:List.of("为什么停止？","等到缓存更新需要多久？","别停，继续",
                "pause 是什么意思？","hold on 怎么翻译？","pauseCount","hold_on","stopFlag",
                "pause()","pause.value","先停一下会怎样？"))
            check(!IdeTool.stopWords(text),"false stop "+text);
        for(String s:List.of("这里为什么这么写？","这里好像有问题","这里能改成异步吗？","怎么修改这里？","别改这里","explain this line"))
            check(Intent.read(s)==Intent.HERE,"local question "+s);
        for(String s:List.of("把这里改成异步","修改这段代码","rewrite this block"))
            check(Intent.read(s)==Intent.CHANGE,"selection "+s);
        for(String s:List.of("继续刚刚的","继续，完成入口和验证。","继续刚才的任务","继续吧","resume"))
            check(Intent.read(s)==Intent.CONTINUE,"resume "+s);
        check(Intent.read("我们加一个登录系统吧")==Intent.DESIGN,"design");
        check(Intent.read("请优化一下")==Intent.CLARIFY,"ambiguous");
        check(Intent.read("修改整个工程")==Intent.PROJECT,"request");
        check(Intent.read("删除测试文件")==Intent.FILES,"delete review");
        for(String s:List.of("为什么要删除测试文件？","不要删除测试文件","How do I remove a test file?")){
            check(Intent.read(s)==Intent.ASK,"discussion mistaken for deletion: "+s);
            check(Intent.read(s,true)==Intent.FILES,"write-capable route skipped file review: "+s);
        }
        check(Intent.read("继续吗？")!=Intent.CONTINUE&&Intent.read("继续解释")!=Intent.CONTINUE,"false resume");
        check(Intent.read("等等等等")==Intent.STOP,"stop");
        System.out.println("Local draft routing and permission hints PASS.");
        var request=JsonParser.parseString(IdeTool.INDEX_CALL).getAsJsonObject();
        check(IdeTool.Call.parse(IdeTool.args("inspect_code",request)).action().equals("files"),"index");
        request.addProperty("file","@habitat:search:repo:src/Hello.java");
        check(IdeTool.Call.parse(IdeTool.args("inspect_code",request)).text().equals("repo:src/Hello.java"),"literal query");
        for(String path:List.of("@habitat:check:../Example.java","@habitat:delete","@habitat:{bad","@habitat:check:.env")){
            request.addProperty("file",path);
            refuse(()->IdeTool.Call.parse(IdeTool.args("inspect_code",request)));
        }
        request.addProperty("file","@habitat:files");request.addProperty("end",2);
        refuse(()->IdeTool.args("inspect_code",request));
    }
    public static void main(String[] args)throws Exception{
        if(!Boolean.getBoolean("habitatOffline"))throw new AssertionError("offline only");
        Path root=Files.createTempDirectory("habitat-test-");
        try{verify(root);}
        finally{try(var items=Files.walk(root)){for(var p:items.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("Pair tools, boundaries, stale/ambiguous notes and sidecar roundtrip OK");
    }
}
