package habitat;

import java.io.IOException;
import java.nio.file.*;
import static habitat.AtlasData.*;

public class AtlasTest {
    private static void expect(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static void incrementalGraph()throws IOException{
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
            String json=G.toJson(data);
            expect(!json.contains("sample text")&&!json.contains("def total")&&!json.contains(root.toString()),"metadata only");
            data.save(root,json);
            var other=AtlasData.load(root,draft);
            expect(!other.local,"shared design takes precedence");
            expect(other.find(intent.id).anchors.size()==2&&other.nodes.getLast().note,"reload graph");
            expect(!other.edges.getLast().inferred(),"user relation remains a design decision");
            other.find(intent.id).title="改动";
            other.save(root,G.toJson(other));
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
