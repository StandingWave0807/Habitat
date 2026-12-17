package habitat;

import com.google.gson.Gson;
import java.nio.file.*;
import java.util.*;
import static habitat.AtlasData.*;

/** Offline regression corpus. Acceptance validates the guardrails, not the truth of arbitrary prose. */
public final class GuideQualityTest {
    record Case(String id,String name,String source,String reply,List<String> facts,String bad){}
    static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    static void reject(String answer,String code){
        try{GuideDraft.readings(answer,code,1,false);throw new AssertionError("accepted "+answer);}
        catch(IllegalArgumentException expected){}
    }
    public static void main(String[] args)throws Exception{
        check(Experience.restore(null)==Experience.LEARN&&Experience.restore("other")==Experience.LEARN,"default experience");
        for(String sentence:List.of("你好呀，欢迎学习缓存。","让我们看看这段神奇的代码。","此处能为应用保驾护航。",
                "旧值保留。\n└─ 咱们来看看这是怎么做到的。")){
            check(GuidePolicy.languageIssue(sentence)!=null,"boilerplate "+sentence);
        }
        for(String sentence:List.of("下载失败时保留缓存，异常交给调用方处理。","总价按订单减免，数量达到五件时仅扣减两元。","空结果与读取失败需要分别处理。")){
            check(GuidePolicy.languageIssue(sentence)==null&&GuidePolicy.issue(sentence,List.of())==null,sentence);
        }
        check(Experience.boundary(Lesson.read("price.py","return count * 7 - (2 if count >= 5 else 0)")).contains("条件成立，计算结果为 33。若将 >= 改为 >，结果将变为 35"),"inclusive");
        check(Experience.boundary(Lesson.read("Price.java","return count * 7 - (count > 5 ? 2 : 0);")).contains("条件不成立，计算结果为 35。若将 > 改为 >=，结果将变为 33"),"exclusive");
        check(!GuidePolicy.authoring(Experience.PRO).equals(GuidePolicy.authoring(Experience.LEARN)),"distinct authoring");
        check(Experience.boundary(Lesson.read("price.py","return 0 if n == 4 else 0")).contains("结果仍为 0"),"identical alternatives");
        var large=Lesson.read("big.py","return n * 99999 + (1 if n <= 99999 else 5)");
        check(large!=null&&large.change().result()==9999800006L,"integer boundary");
        for(String op:List.of(">",">=","<","<=","==","!=")){
            var py=Lesson.read("check.py","return 9 if n "+op+" 4 else 3");
            var javaCase=Lesson.read("Check.java","return n "+op+" 4 ? 9 : 3;");
            check(py.change().equals(javaCase.change())&&py.change().result()==(py.trials().get(1).yes()?3:9),"switch "+op);
        }
        for(var mode:Experience.values()){
            String prompt=GuidePolicy.authoring(mode);
            check(prompt.contains("Distinguish an empty value")&&!prompt.contains("五件")&&!prompt.contains("两元"),"shared standard "+mode);
        }
        for(String prose:List.of("还能剩几块钱？","缓存命中后会怎样？直接返回。","想象一下，这里读取缓存。","所有测试均通过。")){
            check(GuidePolicy.issue(prose,List.of())!=null,"auto summary "+prose);
            check(GuidePolicy.blockIssue("从缓存读取数据。",List.of("└─ "+prose),"return data")!=null,"branch "+prose);
            reject("[Habitat]\nL1 "+prose+"\n[代码翻译]\nL1 返回 data。","return data");
            reject("[Habitat]\nL1 返回读取结果。\n[代码翻译]\nL1 "+prose+"\nL1 返回 data。","return data");
        }
        check(GuidePolicy.issue("本次调用跳过写入，异常向上传播。",List.of())==null,"bounded claim");
        check(GuidePolicy.issue("解析器将「？」识别为全角问号。",List.of())==null,"quoted punctuation");
        check(GuidePolicy.evidenceIssue("捕获所有异常并重试。","except TimeoutError as err:")!=null,"widened handler");
        check(GuidePolicy.evidenceIssue("只捕获 TimeoutError。","except TimeoutError:")==null,"typed handler");
        check(GuidePolicy.evidenceIssue("读取失败时返回空列表。","return None")!=null,"absence vs empty");
        check(GuidePolicy.blockIssue("没有结果时返回 None。",List.of(),"return []")!=null,"empty vs absence");
        check(GuidePolicy.evidenceIssue("未匹配时返回空列表。","return []")==null,"empty result");
        check(GuidePolicy.evidenceIssue("当前分支不返回空列表。","return None")==null,"negative claim");
        var manual=GuideDraft.edited(new Anchor("cache.py",1,1,digest("return data")),"调用方会重试吗？");
        check(manual.text().equals("调用方会重试吗？"),"human question was filtered");
        System.out.println("Shared note checks, human text and six comparison boundaries in Java and Python passed.");
        var samples=new Gson().fromJson(Files.readString(Path.of("tests/guide-cases.json")),Case[].class);
        var seen=new HashSet<String>();
        for(var item:samples){
            check(!item.facts.isEmpty()&&seen.add(item.id),item.id);
            var pair=GuideDraft.readings(item.reply,item.source,1,false);
            check(!pair.habitat().references().isEmpty(),item.id);
            String main=item.reply.substring(0,item.reply.indexOf("[代码翻译]"));
            reject(main+"[代码翻译]\n"+item.bad,item.source);
            reject(item.reply.replaceFirst("L[0-9]+ ","L999 "),item.source);
            reject(item.reply.replace("[Habitat]\n","[Habitat]\nL1 本轮我将修改代码。\n"),item.source);
            reject(item.reply.replace("[Habitat]\n","[Habitat]\nL1 已通过全部测试。\n"),item.source);
        }
        check(seen.size()==8,"missing corpus entries");
        reject("[Habitat]\nL1 失效后重新下载。\n[代码翻译]\nL2 返回 blob。","# refresh\nreturn blob");
        reject("[Habitat]\nL2 失效后重新下载。\n[代码翻译]\nL1 返回 blob。","return blob\n}");
        check(GuidePolicy.blockIssue("若 count > 5 则减两元。",List.of(),samples[0].source)!=null,"wrong threshold");
        check(GuidePolicy.blockIssue("若 count >= 5 则减两元。",List.of(),samples[0].source)==null,"right threshold");
        check(GuidePolicy.blockIssue("所有测试均通过。",List.of(),samples[0].source)!=null,"unsupported results");
        check(GuidePolicy.evidenceIssue("count 为 5 时，返回 35。",samples[0].source)!=null,"bad computed result");
        check(GuidePolicy.evidenceIssue("count 为 5 时，返回 33。",samples[0].source)==null,"correct computed result");
        var price=Lesson.read("x.py",samples[0].source);
        var java=Lesson.read("X.java","return count * 7 - (count >= 5 ? 2 : 0);");
        check(price!=null&&java!=null&&price.trials().equals(java.trials())&&price.trials().stream()
                .map(Lesson.Trial::result).toList().equals(List.of(28L,33L,40L)),"branch arithmetic");
        for(String op:List.of(">=",">","<=","<","==","!=")){
            var c=Lesson.read("x.py","return 7 if n "+op+" 3 else 11");
            check(c!=null&&c.trials().size()==3,"missing "+op);
            for(var t:c.trials()){
                int v=t.input();
                boolean expected=switch(op){case ">="->v>=3;case ">"->v>3;case "<="->v<=3;case "<"->v<3;case "=="->v==3;default->v!=3;};
                check(t.yes()==expected&&t.result()==(expected?7:11),op);
            }
        }
        for(String unsupported:List.of("return int(n) if n >= 5 else run()","return x * 7 - (2 if count >= 5 else 0)",
                "return 2 if n > 5 else 0 if a else 1","return 1 if x >= 7 else 0 # ...","print('2 if n >= 5 else 0')")){
            var l=Lesson.read("x.py",unsupported);
            check(l==null||l.trials().isEmpty(),"unsafe evaluation");
        }
        check(Lesson.read("X.java","return count * 99999 - (count >= 99999 ? 2 : 0);")==null,"overflow");
        check(Lesson.read("x.js","return 5;")==null&&Lesson.read("x.py","# return 1")==null,"scope");
        var cache=samples[1];
        var draft=GuideDraft.readings(cache.reply,cache.source,1,false);
        var a=new Anchor("image.py",1,2,digest(cache.source));
        var n=GuideDraft.cite(GuideDraft.combine(a,null,draft.habitat().prose(),draft.translation().prose()),draft);
        check(n.lineFor(0)==2&&n.lineFor(1)==1&&n.view(true).lineFor(0)==1,"evidence per sentence");
        var folder=Files.createTempDirectory("habitat-guide-citation-");
        try{
            var b=new ProjectNotes(folder);b.load();b.put(n);
            var reopened=new ProjectNotes(folder);reopened.load();
            check(reopened.all().equals(List.of(n)),"reopen evidence");
            var shifted=ProjectNotes.locate(reopened.all(),"image.py","# header\n"+cache.source).getFirst();
            check(shifted.lineFor(0)==3&&shifted.view(true).lineFor(0)==2,"shift");
            var edited=GuideDraft.combine(a,n,"保留已下载的原图。",n.view(true).prose());
            check(edited.evidence()==null&&edited.view(true).lineFor(0)==1,"manual edit left a stale line");
            var different=n.at(new Anchor("image.py",2,3,digest("different")));
            check(different.lineFor(1)==-1&&different.view(true).lineFor(0)==-1,"rebind");
            check(n.cited(List.of(9,8)).evidence()==null,"bad refs");
        }finally{
            Files.deleteIfExists(folder.resolve(".habitat/project.hab"));Files.deleteIfExists(folder.resolve(".habitat"));Files.deleteIfExists(folder);
        }
        System.out.println("Guide corpus: 8 reference drafts accepted, 32 mutations rejected. Local lessons, guarded calculations and citation persistence PASS.");
    }
}
