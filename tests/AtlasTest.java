package habitat;

import java.io.IOException;
import java.nio.file.*;
import java.util.List;
import static habitat.AtlasData.*;

public class AtlasTest {
    private static void expect(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static void acceptance(Path root)throws IOException{
        var a=new Acceptance();
        var plan=new com.google.gson.JsonObject();
        var expected=Acceptance.goals(plan,List.of("重开后图片仍在 ⇢ test_reopen"));
        a.expect(expected);
        var file=root.resolve("test_cache.py");
        Files.writeString(file,"def test_reopen():\n    pass\n");
        var goal=new Acceptance.Goal("重开后图片仍在","test_reopen","test_cache.py");
        var before=Acceptance.snapshot(root,List.of(goal));
        expect(!before.hash().isBlank()&&before.sources().get(goal).first()==1,"locate test in version");
        Files.writeString(file,"def test_reopen():\n    fail\n");
        expect(!Acceptance.snapshot(root,List.of(goal)).hash().equals(before.hash()),"same length edit");
        Files.delete(file);
        expect(Acceptance.find("file.py","def f():\n\ndef f():","f")==null,"ambiguous definition");
        expect(a.phase().equals("待核验")&&!a.accepted(),"no grant");
        a.syntax="语法通过";expect(!a.accepted()&&a.summary().contains("未运行测试"),"syntax only");
        var ok=new Acceptance.Case("test_reopen","Cache.test_reopen","通过");
        var one=new Acceptance.Batch(List.of(ok),true);
        a.start("Local",1);
        a.record(0,Acceptance.Batch.none(),before,false,1);
        expect(!a.accepted()&&a.verified()==0&&a.summary().contains("缺少"),"exit code alone");
        a.start("Local",2);
        a.record(0,new Acceptance.Batch(List.of(ok),false),before,false,1);
        expect(!a.accepted()&&a.verified()==0,"unfinished suite");
        a.start("Local",3);
        a.record(0,new Acceptance.Batch(List.of(ok,new Acceptance.Case("test_reopen","Other.test_reopen","通过")),true),before,false,1);
        expect(!a.accepted()&&a.items.getFirst().result().equals("同名用例"),"ambiguous test");
        a.expect(List.of(goal,new Acceptance.Goal("窗口仍在","Cache.test_reopen","")));
        a.start("Local",4);a.record(0,one,before,false,1);
        expect(!a.accepted()&&a.verified()==0,"cannot reuse the same test");
        a.expect(List.of(goal));
        a.start("Local",1);a.record(0,new Acceptance.Batch(List.of(ok,new Acceptance.Case("other","other","失败")),true),before,false,1);
        expect(a.failure()&&!a.accepted(),"failure beats exit zero");
        a.start("Local",2);a.record(1,one,before,false,1);
        expect(!a.accepted()&&a.failure(),"nonzero exit");
        a.start("Local",3);a.record(0,one,before,true,1);
        expect(!a.accepted()&&a.phase().equals("结果过期"),"edit while running");
        a.start("Local",4);a.record(0,one,before,false,1);
        expect(a.accepted()&&a.phase().equals("验收通过")&&a.valid(),"one matched goal");
        a.interrupted("验证已停止");expect(!a.accepted(),"stopped after success");
        for(String invalid:List.of("[{\"behavior\":\"目标\",\"passed\":true}]","[]",
                "[{\"behavior\":\"目标\",\"test\":\"a\",\"file\":\"../test.py\"}]",
                "[{\"behavior\":\"目标\",\"test\":\"a\"},{\"behavior\":\"第二项\",\"test\":\"a\"}]")){
            plan.add("acceptance",com.google.gson.JsonParser.parseString(invalid));
            try{Acceptance.goals(plan,List.of());throw new AssertionError("unsafe criterion");}
            catch(IllegalArgumentException expectedError){}
        }
    }
    private static void impact(){
        var graph=new AtlasData();
        var app=new Node("相册",0,0,false);
        var loader=new Node("加载",1,0,false);
        var cache=new Node("缓存",2,0,false);
        var maybe=new Node("推测",3,0,false);
        graph.nodes.addAll(java.util.List.of(app,loader,cache,maybe));
        graph.edges.add(new Edge(loader.id,cache.id,false,"call"));
        graph.edges.add(new Edge(loader.id,app.id,false,"data"));
        graph.edges.add(new Edge(app.id,cache.id,false,"data"));
        graph.edges.add(new Edge(cache.id,maybe.id,true,"data"));
        var reached=graph.impact(cache);
        expect(reached.size()==2&&reached.getFirst().node()==loader&&reached.getLast().node()==app
            &&reached.getLast().distance()==2&&reached.getLast().via()==loader,"bounded impact with cycle, no guesses");
    }
    private static void incrementalGraph()throws IOException{
        impact();
        var graph=new AtlasData();
        var manual=new Node("入口",0,0,false);
        manual.description="保留说明";
        manual.state=3;
        graph.nodes.add(manual);
        manual.anchors.add(new Anchor("main.py",1,1,""));
        var entry=new Anchor("main.py",1,1,digest("import price"));
        graph.extend(manual.id,"","","",entry);
        expect(manual.anchors.size()==2,"file and line links coexist");
        var block=new Anchor("price.py",1,2,digest("def total(n):\n    return n"));
        String id=graph.extend("","计价","计算总价",manual.id,block);
        var initial=graph.edges.getFirst();
        graph.extend(id,"","",manual.id,block,"call");
        expect(!graph.confirm(initial,"data"),"stale confirmation rejected");
        graph.extend(id,"","",manual.id,block,"contains");
        expect(graph.edges.getFirst().relation().equals("call"),"specific inference preserved");
        var legacy=G.toJsonTree(new Edge("a","b",false)).getAsJsonObject();
        legacy.remove("relation");
        var restored=G.fromJson(legacy,Edge.class);
        expect("related".equals(restored.relation())&&!restored.inferred(),"legacy manual edge");
        for(String kind:java.util.List.of("call","data","contains","related")){
            var edge=new Edge("a","b",true,kind);
            expect(edge.equals(G.fromJson(G.toJson(edge),Edge.class)),"round trip "+kind);
        }
        String saved=G.toJson(graph);
        try{
            graph.extend("","未知模块","",manual.id,block,"unknown");
            throw new AssertionError("unknown relation accepted");
        }catch(IOException expected){expect(saved.equals(G.toJson(graph)),"invalid relation changed graph");}
        graph.extend(id,"","",manual.id,block);
        expect(graph.nodes.size()==2&&graph.find(id).anchors.size()==1,"no duplicate anchors");
        expect(graph.edges.size()==1&&graph.edges.getFirst().inferred(),"one inferred edge");
        expect("call".equals(G.fromJson(G.toJson(graph),AtlasData.class).edges.getFirst().relation()),
                "repeated untyped update preserves call relation");
        expect(manual.description.equals("保留说明")&&manual.state==3&&manual.x==0,"manual content preserved");
        var inferred=graph.edges.getFirst();
        expect(graph.confirm(inferred,"data"),"user correction accepted");
        expect(!graph.confirm(inferred,"contains"),"outdated menu ignored");
        graph.extend(id,"","",manual.id,block,"call");
        var confirmed=G.fromJson(G.toJson(graph),AtlasData.class).edges.getFirst();
        expect(!confirmed.inferred()&&confirmed.relation().equals("data"),"manual correction survives later updates");
        expect(confirmed.from().equals(manual.id)&&confirmed.to().equals(id),"edge direction unchanged");
        var call=new Edge(manual.id,id,true,"call");
        var reverse=new Edge(id,manual.id,true,"call");
        expect(graph.inferCalls(java.util.List.of(call,reverse,reverse,new Edge(id,id,true,"call")))==1,
                "only the missing direction is inferred");
        expect(graph.edges.getFirst().equals(confirmed)&&graph.edges.getLast().equals(reverse),"keep manual edge");
        expect(graph.inferCalls(java.util.List.of(reverse,call))==0,"repeat analysis is idempotent");
        graph.edges.set(1,new Edge(id,manual.id,true));
        expect(graph.inferCalls(java.util.List.of(reverse))==1&&graph.edges.size()==2,"upgrade generic inference");
        expect(graph.inferCalls(java.util.List.of(new Edge(id,"missing",true,"call")))==0,"skip missing endpoint");
        String before=G.toJson(graph);
        try{
            graph.extend(id,"","",manual.id,new Anchor("price.py",1,2,digest("changed")));
            throw new AssertionError("conflicting source accepted");
        }catch(IOException expected){expect(before.equals(G.toJson(graph)),"no partial changes");}
    }
    public static void main(String[] args)throws Exception{
        incrementalGraph();
        Path root=Files.createTempDirectory("habitat-atlas-case-");
        try{
            acceptance(root);
            Files.writeString(root.resolve("main.py"),"from price import total\nprint(total(3))\n");
            Files.writeString(root.resolve("price.py"),"def total(count):\n    return count * 7\n");
            Files.createDirectories(root.resolve("node_modules"));
            Files.writeString(root.resolve("node_modules/hidden.js"),"ignore");
            Files.writeString(root.resolve(".env"),"ignore");
            var data=AtlasData.load(root);
            expect(data.nodes.size()==2&&data.edges.size()==1,"infer two modules and a possible import");
            expect(data.edges.getFirst().inferred(),"inferred links must stay marked");
            expect(Files.notExists(root.resolve(".habitat")),"observing must not write");
            String draft=G.toJson(data);
            Files.writeString(root.resolve("added.py"),"pass");
            var restored=AtlasData.load(root,draft);
            expect(restored.local&&restored.nodes.size()==2,"recover the draft without rediscovery");
            var scanned=ProjectFiles.scan(root,"",java.util.Set.of(),"");
            var paths=scanned.items().stream().map(ProjectFiles.Item::name).toList();
            var preview=G.fromJson(draft,AtlasData.class);
            var original=preview.nodes.getFirst();
            original.x=7;original.y=9;original.title="人工命名";
            var lines=java.util.List.copyOf(preview.edges);
            expect(preview.addModules(paths,"")==1,"only the new source is added");
            var added=preview.nodes.getLast();
            expect(added.state==0&&added.anchors.getFirst().path().equals("added.py"),"file inference");
            expect(Math.abs(added.x-original.x)>=248||Math.abs(added.y-original.y)>=144,"avoid occupied position");
            expect(original.x==7&&original.y==9&&original.title.equals("人工命名")&&preview.edges.equals(lines),"preserve manual layout and edges");
            expect(preview.addModules(paths,"")==0,"repeat discovery adds nothing");
            var grouped=java.util.List.of("src/a.py","src/b.py","src/a.py","main.py");
            expect(preview.addModules(grouped,"订单计算")==1&&preview.nodes.getLast().anchors.size()==2,"group unlinked paths once");
            String prior=G.toJson(preview);
            try{
                preview.addModules(java.util.List.of("safe.py","credentials.py"),"");
                throw new AssertionError("private path accepted");
            }catch(IOException expected){expect(prior.equals(G.toJson(preview)),"no partial insertion");}
            var large=java.util.stream.IntStream.range(0,301).mapToObj(i->"file"+i+".py").toList();
            for(String group:java.util.List.of("","合并")){
                try{
                    preview.addModules(large,group);
                    throw new AssertionError("module limit ignored");
                }catch(IOException expected){expect(prior.equals(G.toJson(preview)),"capacity failure preserves graph");}
            }
            expect(Files.notExists(root.resolve(".habitat")),"preview never saves automatically");
            Files.delete(root.resolve("added.py"));
            var mem=new TaskMemory();
            var link=new Anchor("price.py",1,2,digest("selected example"));
            for(int i=0;i<25;i++)mem.begin("任务"+i,true,link).phase="已叫停";
            mem.begin("单价保留 7 元",true,link).phase="待核验";
            var copy=TaskMemory.restore(mem.save());
            expect(copy.entries.size()==24&&copy.forNode(restored.nodes.getLast()).phase.equals("待核验"),"local task status");
            expect(copy.last().title.equals("单价保留 7 元")&&!G.toJson(restored).contains("单价保留"),"task privacy");
            expect(TaskMemory.restore("invalid").last()==null,"damaged history");
            var main=data.nodes.getFirst();
            expect(main.title.equals("程序入口"),"label");
            var intent=new Node("数量优惠",23,62,false);
            intent.anchors.add(new Anchor("price.py",1,2,digest("sample text")));
            intent.anchors.add(main.anchors.getFirst());
            data.nodes.add(intent);
            data.nodes.add(new Node("待核验",300,50,true));
            expect(data.connect(main,intent,false),"connect");
            expect(!data.connect(main,intent,false)&&!data.connect(main,main,false),"reject duplicates");
            expect(!G.toJson(data).contains("decisions"),"legacy format before a decision");
            data.workflow(intent,"核对件数 → 整单优惠 → 显示总价");
            expect(intent.state==1,"editing a draft should keep it a draft");
            try{data.workflow(intent,"错".repeat(1601));throw new AssertionError("oversize workflow");}catch(IOException ok){}
            data.decide(intent,"  优惠只能减一次，否则会重复扣款  ");
            expect(intent.state==3&&main.state==0,"human confirmation stays on one node");
            data.decide(intent,"按整单计算，不拆分商品。");
            for(String invalid:java.util.List.of("", "按整单计算，不拆分商品。","测".repeat(801))){
                try{data.decide(intent,invalid);throw new AssertionError("invalid decision");}catch(IOException expected){}
            }
            expect(data.relations(intent).getFirst().label().equals("来自 · 已确认")&&
                   data.relations(main).getFirst().label().contains("推测"),"relation provenance");
            expect(testPath("a/tests/sub/Price.java")&&testPath("src/PriceTest.java")&&
                testPath("test_loader.py")&&testPath("x.service.spec.ts")&&!testPath("contest.py")&&!testPath("testing.ts"),"test grouping");
            String saved=copy.save();
            for(int i=0;i<60;i++)copy.begin("为什么？",false,link).phase="已讨论";
            expect(copy.save().equals(saved),"questions evicted development tasks");
            var tasks=new TaskMemory();
            var planned=tasks.plan("  离线读取  ");
            expect(planned!=null&&tasks.plan(" ")==null&&tasks.plan("多行\n忽略")==null,"local plans");
            var offline=TaskMemory.restore(tasks.save());
            expect(offline.last().phase.equals("待开始")&&offline.last().title.equals("离线读取"),"offline plan survived");
            tasks.pending=planned;
            expect(tasks.begin("离线读取",true,link)==planned&&tasks.entries.size()==1&&tasks.pending==null,"explicit draft reused once");
            var stopped=tasks.begin("再核对一下入口",true,null);
            stopped.write=false;stopped.phase="已叫停";
            expect(TaskMemory.restore(tasks.save()).last().development(),"stop before first edit must keep its goal");
            var otherPlan=tasks.plan("加入支付");tasks.pending=otherPlan;
            expect(tasks.begin("重新讨论",false,null)!=otherPlan&&otherPlan.phase.equals("待开始"),"changed goal kept plan");
            String json=G.toJson(data);
            expect(!json.contains("sample text")&&!json.contains("def total")&&!json.contains(root.toString()),"metadata only");
            data.save(root,json);
            var other=AtlasData.load(root,draft);
            expect(!other.local,"shared design takes precedence");
            expect(other.find(intent.id).anchors.size()==2&&other.nodes.getLast().note,"reload graph");
            expect(!other.edges.getLast().inferred(),"user relation remains a design decision");
            var confirmed=other.find(intent.id);
            other.inferCalls(java.util.List.of(new Edge(main.id,intent.id,true,"call")));
            expect(confirmed.workflow().equals("核对件数 → 整单优惠 → 显示总价"),"workflow survived reload");
            expect(confirmed.origin().equals("已确认设计")&&confirmed.decisions().equals(java.util.List.of(
                "优惠只能减一次，否则会重复扣款","按整单计算，不拆分商品。")),"long term decisions survived reload and inference");
            expect(!json.contains("离线读取")&&!json.contains("单价保留"),"local tasks not in project");
            other.find(intent.id).title="改动";
            other.save(root,G.toJson(other));
            expect(AtlasData.load(root).find(intent.id).decisions().equals(confirmed.decisions()),"retained through rename");
            try{data.save(root,json);throw new AssertionError("overwrote external edit");}catch(IOException ok){}
            for(String bad:new String[]{"/etc/passwd","../x","d:/other","a/../../b","a\\b","./a","dir//file","dir/.."})
                expect(!relative(bad),"unsafe path "+bad);
            expect(relative("price.py"),"project path");
            other.nodes.getFirst().anchors.add(new Anchor("../secret.py",1,1,""));
            try{other.validate();throw new AssertionError("accepted escaping anchor");}catch(IOException ok){}
            System.out.println("Atlas OK: discovery, inferred links, no writes on open, anchors, task retention, local fallback, shared override, persistence, external version and path guards.");
        }finally{
            for(String generated:new String[]{".habitat/atlas.json",".habitat","node_modules/hidden.js","node_modules",".env","main.py","price.py",""})
                Files.deleteIfExists(root.resolve(generated));
        }
    }
}
