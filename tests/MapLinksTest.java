package habitat;

import java.nio.file.*;
import java.util.*;
import static habitat.AtlasData.*;
import static habitat.SourceIndex.Status.*;

public final class MapLinksTest {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static void test(){
        check(ProjectNotes.intro("config/secrets.py","class Key:")==null,"private path");
        check(ProjectNotes.intro("build/gen.java","class A {}")==null,"generated root");
        check(ProjectNotes.intro("new.py"," \n")==null,"empty editor must stay empty");
        var python=ProjectNotes.intro("photo.py","def load(url):\n    \"\"\"从相册取图片。\"\"\"\n    return url");
        check(python.text().contains("从相册取图片")&&python.anchor().digest().isEmpty(),"docstring only, never a pin");
        var javaIntro=ProjectNotes.intro("Entry.java","class Entry {\n/*\n class Wrong {}\n*/\n public static void main(String[] args) {\n }\n}");
        check(javaIntro==null,"no synthetic roles from methods");
        var intro=ProjectNotes.intro("x.py","def open_album(): pass\ndef save_album(): pass");
        check(intro==null,"no function list without a real description");
        check(ProjectNotes.intro("x.py","print(3)")==null,"no placeholder as explanation");
        String body="def price(n):\n    return n * 7";
        var a=new Anchor("price.py",1,2,digest(body),"单价");
        var exact=new SourceIndex(body+"\n").resolve(a);
        check(exact.status()==EXACT && exact.link().equals(a),"exact");
        var shifted=new SourceIndex("# 📖\r\n\r\n"+body).resolve(a);
        check(shifted.status()==MOVED && shifted.link().first()==3 && shifted.link().last()==4&&
            shifted.link().label().equals("单价"),"move down / CRLF");
        check(new SourceIndex(body).resolve(shifted.link()).link().equals(a),"move up beyond original EOF");
        check(new SourceIndex("#\n"+body+"\n"+body).resolve(a).status()==MULTIPLE,"ambiguous");
        check(new SourceIndex(body.replace("7","8")).resolve(a).link()==null,"changed text");
        check(new SourceIndex("\n\n").resolve(new Anchor("price.py",4,4,digest(""))).link()==null,"empty relocation");
        check(new SourceIndex("a\n".repeat(80020)).resolve(a).status()==LIMIT,"bounded search");
        String longFile="same\n".repeat(3000)+"step(value)\nfinish()\n"+"same\n".repeat(3000);
        var anchors=new ArrayList<Anchor>();
        for(int i=0;i<24;i++)anchors.add(new Anchor("work.py",1,1,digest("old_"+i)));
        var moved=new Anchor("work.py",1,1,digest("step(value)"));
        var last=new Anchor("work.py",1,1,digest("finish()"));
        var repeated=new Anchor("work.py",3002,3002,digest("same"));
        Collections.addAll(anchors,moved,repeated,last);
        for(var order:java.util.List.of(anchors,anchors.reversed())){
            var matches=new SourceIndex(longFile).resolveAll(order);
            check(matches.get(moved).link().first()==3001&&matches.get(last).link().first()==3002&&
                matches.get(repeated).status()==MULTIPLE,"shared relocation work and duplicate rejection");
        }
        check(new SourceIndex("unrelated").resolve(new Anchor("x",1,Integer.MAX_VALUE,"")).link()==null,"malformed location");
        var fileLink=new Anchor("price.py",1,1,"");
        var frames=ProjectNotes.outline("price.py",4,java.util.List.of(
                new ProjectNotes.Section(3,4,5,"计价","definition")),java.util.List.of());
        var local=java.util.List.of(a,fileLink);
        var owners=new SourceIndex("# 📖\n\n"+body).owners("price.py",local,frames);
        check(owners.equals(Map.of(a,3,fileLink,1)),"moved code routes to definition, file to module");
        var shortFrames=ProjectNotes.outline("price.py",4,java.util.List.of(
                new ProjectNotes.Section(3,3,5,"短片段","detail")),java.util.List.of());
        check(new SourceIndex("# 📖\n\n"+body).owners("price.py",local,shortFrames).get(a)==1,
                "partial overlap never claims full block");
        check(!new SourceIndex(body+"\n"+body).owners("price.py",local,frames).containsKey(a),
                "duplicate at original location is ambiguous");
        check(!new SourceIndex("changed").owners("price.py",local,frames).containsKey(a),"ignore stale source");
        check(new SourceIndex(body).owners("other.py",local,frames).isEmpty(),"ignore foreign anchors");
        var old=G.fromJson("{\"path\":\"a.py\",\"first\":1,\"last\":1,\"digest\":\"\"}",Anchor.class);
        check(old.label().isEmpty()&&old.caption().contains("a.py"),"0.7 compatibility");
    }
    public static void main(String[] args)throws Exception{
        check(Boolean.getBoolean("habitatOffline"),"offline required");
        test();
        linkedReview();
        if(args.length>0){
            var map=AtlasData.saved(Path.of(args[0]));
            check(map!=null&&!map.edges.isEmpty(),"missing link index");
            var notes=new ProjectNotes(Path.of(args[0]));notes.load();
            var byFile=notes.all().stream().collect(java.util.stream.Collectors.groupingBy(n->n.anchor().path()));
            for(var entry:byFile.entrySet()){
                var found=ProjectNotes.locate(entry.getValue(),entry.getKey(),Files.readString(Path.of(entry.getKey())));
                check(found.equals(entry.getValue()),"missing or stale explanation in "+entry.getKey());
            }
            try(var files=Files.list(Path.of("src"))){
                for(var f:files.filter(p->p.toString().endsWith(".java")).toList())
                    check(byFile.get("src/"+f.getFileName()).stream().anyMatch(n->n.anchor().first()==1),"missing introduction "+f);
            }
            int count=0;
            for(Node n:map.nodes)for(Anchor a:n.anchors){
                String real=Files.readString(Path.of(a.path()));
                check(!a.label().isBlank()&&new SourceIndex(real).resolve(a,true).status()==EXACT,"link "+a.caption());
                count++;
            }
            System.out.println("Distribution: "+notes.all().size()+" notes, "+byFile.size()+" files, "+count+" exact links.");
        }
        System.out.println("Source links: exact and moved blocks, ambiguity, stale ranges and legacy records OK.");
    }

    private static void linkedReview()throws Exception{
        Path root=Path.of("example-luma");
        var book=new ProjectNotes(root);book.load();
        String path="images/loader.py",code=Files.readString(root.resolve(path));
        var atlas=AtlasData.saved(root);
        var located=ProjectNotes.locate(book.all(),path,code);
        var calls=ProjectNotes.directCalls(atlas,path,located);
        check(calls.size()==2,"one edge per declared direct call");
        var changed=new HashSet<String>();
        for(var a:calls.keySet()){
            String target=GuidePass.readLinked(root,a.path());
            check(new SourceIndex("\n"+target).resolve(a,true).link()!=null,"line movement invalidated a dependency");
            check(new SourceIndex(target+"\n"+target).resolve(a,true).status()==MULTIPLE,"ambiguous callee");
            String variant=target.replace("return path.read_bytes() if","return (path.read_bytes() or None) if");
            if(new SourceIndex(variant).resolve(a,true).link()==null)changed.add(a.path());
        }
        check(changed.equals(Set.of("storage.py")),"unexpected stale target");
        var review=ProjectNotes.review(book.all(),path,located,code).withCalls(calls,a->!changed.contains(a.path()));
        check(review.count()==1&&review.checks().values().iterator().next().contains("storage.py"),"wrong dependency warning");
        check(ProjectNotes.directCalls(atlas,path,java.util.List.of()).isEmpty(),"unlocated call origin");
        var source=located.stream().map(ProjectNotes.Note::anchor).filter(a->a.first()==10).findFirst().orElseThrow();
        var tests=ProjectNotes.relatedTests(atlas,source,located);
        check(tests.size()==6,"expected the six Luma tests");
        for(var test:tests){
            var target=GuidePass.readLinked(root,test.path());
            check(new SourceIndex(target).resolve(test,true).status()==EXACT,"expected exact test");
            check(new SourceIndex("# moved\n"+target).resolve(test,true).status()==MOVED,"moved test");
            check(new SourceIndex(target+"\n"+target).resolve(test,true).link()==null,"duplicate test");
        }
        check(ProjectNotes.relatedTests(atlas,source,List.of()).isEmpty(),"missing source must not advertise tests");
        check(ProjectNotes.relatedTests(null,source,located).isEmpty(),"no links without an index");
        var node=atlas.nodes.stream().filter(n->n.id.equals("load")).findFirst().orElseThrow();
        node.state=0;
        check(ProjectNotes.relatedTests(atlas,source,located).isEmpty()&&ProjectNotes.directCalls(atlas,path,located).isEmpty(),"guessed links");
        node.state=3;
        for(String bad:List.of("null","{","{\"nodes\":[null]}","{\"edges\":[null]}",
                "{\"nodes\":[{\"title\":\"bad\",\"id\":\"a\",\"anchors\":[{\"path\":\"../a.py\",\"first\":1,\"last\":1,\"digest\":\"x\"}]}]}")){
            var scratch=Files.createTempDirectory("habitat-links-");
            Path file=scratch.resolve(".habitat/atlas.json");
            try{
                Files.createDirectories(file.getParent());
                Files.writeString(file,bad);
                try{AtlasData.saved(scratch);throw new AssertionError("invalid index accepted");}catch(java.io.IOException expected){}
                check(Files.readString(file).equals(bad),"read-only index changed");
            }finally{
                Files.deleteIfExists(file);Files.deleteIfExists(file.getParent());Files.deleteIfExists(scratch);
            }
        }
        atlas.edges.clear();
        atlas.edges.add(new Edge("load","local",true,"call"));
        atlas.edges.add(new Edge("load","request",false,"related"));
        check(ProjectNotes.directCalls(atlas,path,located).isEmpty(),"inferred or unrelated edge");
        atlas.edges.add(new Edge("load","local",false,"call"));
        var local=atlas.nodes.stream().filter(n->n.id.equals("local")).findFirst().orElseThrow();
        local.anchors=java.util.List.of(new Anchor("secret.py",1,2,digest("s"),""));
        check(ProjectNotes.directCalls(atlas,path,located).isEmpty(),"sensitive dependency");
        System.out.println("Direct calls: local scope, move, ambiguity, stale storage, private and inferred targets PASS.");
    }
}
