package habitat;

import java.nio.file.*;
import java.util.*;
import static habitat.AtlasData.*;

public final class ReadingTest {
    static void expect(boolean ok,String name){if(!ok)throw new AssertionError(name);}
    public static void main(String[] args)throws Exception{
        String price="五件起整单减两元。买十件仍然只减两元。";
        for(String s:List.of(price,"下载失败时，原图仍然可用。","没有填写地址，订单会留在草稿里。","时间为空时沿用上一次的值。","单击刷新会重新下载图片。"))
            expect(GuidePolicy.issue(s,List.of())==null,s);
        for(String s:List.of("调用 load()","save(title) → commit()","这段代码用于处理缓存。","我将完善这个函数。","确保系统稳定。","重复".repeat(50)))
            expect(GuidePolicy.issue(s,List.of())!=null,s);
        expect(GuidePolicy.issue(price,List.of("├─ 每件七元","└─ 每件七元。"))!=null,"duplicate");
        expect(GuidePolicy.issue(price,List.of("调用 calculate()"))!=null,"syntax");
        var steps=List.of("四件付 28 元","五件付 33 元");
        String code="x = 5\n\nreturn x";
        var result=GuideDraft.parse("L9 "+price+"\nL7 四件付 28 元\nL9 五件付 33 元",code,7);
        expect(result.references().equals("L9  ·  L7")&&result.branches().equals(steps),"evidence");
        for(String raw:List.of("L6 "+price,"L10 "+price,"L8 "+price,price,"L9 调用 calculate()","依据不足，请选择计算部分。")){
            try{GuideDraft.parse(raw,code,7);throw new AssertionError("bad evidence accepted");}catch(IllegalArgumentException expected){}
        }
        String pair="[Habitat]\nL7 本地有图时直接返回。\n[代码翻译]\nL7 调用 cache.get(url)，将结果赋给 cached。";
        String snippet="cached = cache.get(url)\n\nreturn cached";
        var variants=GuideDraft.readings(pair,snippet,7,false);
        expect(variants.translation().prose().contains("cache.get")&&variants.habitat().references().equals("L7"),"parallel readings");
        expect(GuideDraft.readings(pair.substring(pair.indexOf("[代码翻译]")),snippet,7,true).translation().equals(variants.translation()),"supplement");
        for(String bad:List.of(pair.replace("cache.get","cache.delete"),pair.replace("L7 调用","L8 调用"),
                pair.replace("L7 调用","L10 调用"),pair.replace("[代码翻译]",""),pair.replace("本地有图时直接返回。","调用 load()"))){
            try{GuideDraft.readings(bad,snippet,7,false);throw new AssertionError("bad alternate accepted");}
            catch(IllegalArgumentException expected){}
        }
        var addr=new Anchor("price.py",1,1,digest("x = 5"));
        for(String stale:List.of("x = 5\nx = 5","x = 6")){
            try{GuideDraft.destination("price.py",stale,addr,null,List.of());throw new AssertionError("ambiguous target");}
            catch(IllegalArgumentException expected){}
        }
        var linked=new ProjectNotes.Note(addr,price,steps);
        try{GuideDraft.destination("price.py",code,addr,null,List.of(linked));throw new AssertionError("existing note lost");}
        catch(IllegalArgumentException expected){}
        Path root=Files.createTempDirectory("habitat-reading-");
        try{
            var a=new Anchor("price.py",1,1,digest("total"));
            var auto=new ProjectNotes.Note(a,price,steps);
            var book=new ProjectNotes(root);book.load();book.generated(auto,null);book.load();
            var n=book.all().getFirst();
            expect(n.automatic(),"lost generated signature");
            String approved=GuidePolicy.exampleKey(n);
            expect(GuidePolicy.example(null,book.all()).isBlank()&&GuidePolicy.example(approved,book.all()).contains(price),"sample opt-in");
            book.generated(new ProjectNotes.Note(a,price,List.of()),null);
            expect(book.all().getFirst().logic().equals(steps),"erased branch details");
            Path file=root.resolve(".habitat/project.hab");
            String manual="十件只享受一次优惠。";
            Files.writeString(file,Files.readString(file).replace(price,manual));book.load();
            expect(GuidePolicy.example(approved,book.all()).isEmpty(),"stale sample");
            try{book.generated(auto,null);throw new AssertionError("overwrote human");}catch(java.io.IOException expected){}
            expect(book.all().getFirst().text().equals(manual),"manual lost");
            book.put(new ProjectNotes.Note(a,"我的原注释",List.of()));
            expect(book.protectedAt(a,null),"legacy lost");
            var legacy=book.all().getFirst();
            expect(legacy.view(true)==legacy,"legacy fallback");
            var bilingual=GuideDraft.combine(a,legacy,legacy.prose(),"查看 total 的值。");
            book.exchange(List.of(legacy),List.of(bilingual));book.load();
            var dual=book.all().getFirst();
            expect(dual.equals(bilingual)&&dual.view(true).text().contains("total")&&dual.view(true).view(true).equals(dual),"dual persistence");
            book.put(new ProjectNotes.Note(a,manual,List.of()));
            expect(book.all().getFirst().translation().equals(dual.translation()),"sibling lost on manual edit");
            book.exchange(book.all(),List.of(legacy));
            var changed=new Anchor("price.py",1,1,digest("total + 1"));
            try{book.generated(auto.at(changed),a.digest());throw new AssertionError("removed former manual note");}
            catch(java.io.IOException expected){}
            expect(ProjectNotes.locate(book.all(),"price.py","total + 1").isEmpty()&&
                ProjectNotes.locate(book.all(),"price.py","total").getFirst().text().equals("我的原注释"),"stale note or erased author");
            var log=new Conversations.Log();
            for(int i=0;i<68;i++)log.add(new Conversations.Turn("t"+i,"问题"+i,"回答",a));
            var copy=Conversations.Log.load(log.save());
            expect(copy.turns.size()==60&&copy.forCode(a).equals("t67")&&copy.topic("t7").isEmpty(),"topic retention");
            expect(copy.forCode(new Anchor("other.py",1,1,a.digest())).isEmpty(),"wrong project file");
            expect(Conversations.Log.load("{").turns.isEmpty(),"malformed history");
        }finally{
            Files.deleteIfExists(root.resolve(".habitat/project.hab"));Files.deleteIfExists(root.resolve(".habitat"));Files.deleteIfExists(root);
        }
        System.out.println("Reading policy, human edits, sample opt-in and conversation retention PASS.");
    }
}
