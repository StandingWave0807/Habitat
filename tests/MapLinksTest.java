package habitat;

import java.nio.file.*;
import java.util.*;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.lang.reflect.Proxy;
import javax.imageio.ImageIO;
import com.intellij.openapi.project.Project;
import static habitat.AtlasData.*;
import static habitat.SourceIndex.Status.*;

public final class MapLinksTest {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static void test(){
        check(ProjectNotes.intro("config/secrets.py","class Key:")==null,"private path");
        check(ProjectNotes.intro("build/gen.java","class A {}")==null,"generated root");
        check(ProjectNotes.intro("new.py"," \n").text().equals("添加文件需求"),"empty code");
        var python=ProjectNotes.intro("photo.py","def load(url):\n    \"\"\"从相册取图片。\"\"\"\n    return url");
        check(python.text().contains("从相册取图片")&&python.anchor().digest().isEmpty(),"docstring only, never a pin");
        var javaIntro=ProjectNotes.intro("Entry.java","class Entry {\n/*\n class Wrong {}\n*/\n public static void main(String[] args) {\n }\n}");
        check(javaIntro.text().contains("影响")&&!javaIntro.text().contains("main()")&&!javaIntro.text().contains("Wrong"),"no synthetic roles from methods");
        var intro=ProjectNotes.intro("x.py","def open_album(): pass\ndef save_album(): pass");
        check(!intro.text().contains("album")&&intro.logic().isEmpty(),"no function list without a real description");
        check(!ProjectNotes.intro("x.py","print(3)").text().contains("非空"),"no line count as explanation");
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
        check(new SourceIndex("unrelated").resolve(new Anchor("x",1,Integer.MAX_VALUE,"")).link()==null,"malformed location");
        var n=new Node("计价",0,0,false);n.anchors.add(a);
        var other=new Node("历史价格",0,0,false);other.anchors.add(a);
        var guess=new Node("文件",0,0,false);guess.anchors.add(new Anchor("price.py",1,1,""));
        var nodes=java.util.List.of(guess,n,other);
        var v=Map.of(a,shifted.link());
        check(SourceIndex.matching(nodes,"price.py",2,3,v).equals(java.util.List.of(n,other)),"precise before file");
        check(SourceIndex.matching(nodes,"price.py",1,1,v).equals(java.util.List.of(guess)),"whole file fallback");
        check(SourceIndex.matching(nodes,"other.py",3,4,v).isEmpty(),"other file");
        check(SourceIndex.matching(java.util.List.of(n),"price.py",1,2,Map.of()).isEmpty(),"no stale association");
        var frames=ProjectNotes.outline("price.py",4,java.util.List.of(
                new ProjectNotes.Section(3,4,5,"计价","definition")),java.util.List.of());
        var fileLink=guess.anchors.getFirst();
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
        var base=new SourceIndex.Binding(guess.id,fileLink);
        var precise=new SourceIndex.Binding(n.id,a);
        var bindings=java.util.List.of(base,precise);
        var mapped=new SourceIndex("# moved\n"+body).verifiedBindings(bindings);
        check(n.id.equals(SourceIndex.uniqueOwner(mapped,2)),"moved call belongs to precise node");
        check(guess.id.equals(SourceIndex.uniqueOwner(mapped,1)),"file fallback outside block");
        var conflict=new SourceIndex(body).verifiedBindings(java.util.List.of(precise,new SourceIndex.Binding(other.id,a)));
        check(SourceIndex.uniqueOwner(conflict,1)==null,"two possible functions cannot infer a call");
        check(new SourceIndex(body+"\n"+body).verifiedBindings(bindings).isEmpty(),"duplicate blocks refuse fallback");
        check(new SourceIndex("changed").verifiedBindings(bindings).isEmpty(),"stale block prevents file fallback");
        var old=G.fromJson("{\"path\":\"a.py\",\"first\":1,\"last\":1,\"digest\":\"\"}",Anchor.class);
        check(old.label().isEmpty()&&old.caption().contains("a.py"),"0.7 compatibility");
    }
    static void layoutTree(Component c){
        if(c instanceof Container panel){panel.doLayout();for(Component child:panel.getComponents())layoutTree(child);}
    }
    static void render(AtlasData data,Path png){
        var project=(Project)Proxy.newProxyInstance(Project.class.getClassLoader(),new Class[]{Project.class},
             (obj,method,args)->method.getName().equals("isDisposed")?false:null);
        var drafts=new ArrayList<String>();
        var atlas=new Atlas(project,drafts::add);
        try{
            atlas.ticker.stop();atlas.ready=true;atlas.data=data;
            atlas.chosen=data.find("stop");atlas.status(atlas.summary());
            var view=atlas.new View(false);
            var component=view.host;
            component.setSize(1190,620);
            for(int i=0;i<3;i++)layoutTree(component);
            var img=new BufferedImage(1190,620,BufferedImage.TYPE_INT_RGB);
            var g=img.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            try{component.paint(g);}finally{g.dispose();}
            check(view.hit.keySet().equals(new java.util.HashSet<>(data.nodes)),"graph targets");
            for(var one:view.hit.values())for(var two:view.hit.values())if(one!=two)check(!one.intersects(two),"overlap");
            check(view.details.links.getComponentCount()==5,"all anchors");
            check(view.details.links.getWidth()>120,"detail columns");
            check(drafts.isEmpty(),"graph browsing has no side effects");
            component.setSize(512,520);view.layoutDetails();layoutTree(component);
            check(view.details.getParent()==view.lower&&view.details.getWidth()>450&&view.getHeight()>190,"compact");
            component.setSize(1190,620);view.layoutDetails();layoutTree(component);
            check(view.details.getParent()==component && view.details.getHeight()>440,"wide");
            view.details.ask.doClick(0);
            check(drafts.size()==1&&drafts.getFirst().contains("停止与还原")&&drafts.getFirst().contains("核对是否可以还原"),"ask draft");
            atlas.chosen=null;atlas.refresh();check(!view.details.isVisible(),"dismiss");
            if(png!=null)ImageIO.write(img,"png",png.toFile());
        }catch(Exception ex){throw new IllegalStateException(ex);}finally{atlas.dispose();}
    }
    public static void main(String[] args)throws Exception{
        check(Boolean.getBoolean("habitatOffline"),"offline required");
        test();
        if(args.length>0){
            var map=AtlasData.load(Path.of(args[0]));
            var known=new HashMap<Anchor,Anchor>();
            var notes=new ProjectNotes(Path.of(args[0]));notes.load();
            var routes=ProjectNotes.entrances(notes.all()).stream().map(Anchor::path).toList();
            check(notes.all().stream().filter(n->!n.anchor().label().isBlank()&&
                    n.anchor().path().equals("example-luma/images/loader.py")).count()==2,"missing Luma step labels");
            check(routes.equals(java.util.List.of("src/Workbench.java","src/ProjectBridge.java","src/NoteLayer.java")),"reading route");
            var byFile=notes.all().stream().collect(java.util.stream.Collectors.groupingBy(n->n.anchor().path()));
            for(var entry:byFile.entrySet()){
                var found=ProjectNotes.locate(entry.getValue(),entry.getKey(),Files.readString(Path.of(entry.getKey())));
                check(found.equals(entry.getValue()),"missing or stale explanation in "+entry.getKey());
            }
            try(var files=Files.list(Path.of("src"))){
                for(var f:files.filter(p->p.toString().endsWith(".java")&&!p.endsWith("Pair.java")).toList())
                    check(byFile.get("src/"+f.getFileName()).stream().anyMatch(n->n.anchor().first()==1),"missing introduction "+f);
            }
            check(notes.all().stream().anyMatch(n->n.anchor().path().equals("src/IdeTool.java")&&n.text().contains("叫停短语")),"lost live notes");
            System.out.println("Verified "+notes.all().size()+" reading notes on "+byFile.size()+" files.");
            check(map.nodes.size()==14&&map.edges.size()==13,"functional overview");
            for(Node n:map.nodes)for(Anchor a:n.anchors){
                String real=Files.readString(Path.of(a.path()));
                check(!a.label().isBlank()&&new SourceIndex(real).resolve(a).status()==EXACT,"link "+a.caption());
                known.put(a,a);
            }
            check(known.size()==80,"80 distinct anchors");
            for(Node n:map.nodes)for(Anchor a:n.anchors)
                check(SourceIndex.matching(map.nodes,a.path(),a.first(),a.first(),known).contains(n),"reverse "+a.caption());
            SwingUtilities.invokeAndWait(()->render(map,args.length>1?Path.of(args[1]):null));
        }
        System.out.println("Map links OK: exact and moved blocks, ambiguity, stale ranges, reverse lookup, legacy map.");
    }
}
