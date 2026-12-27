package habitat;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Read-only v1 link index. Existing layouts and decision records are never rewritten. */
final class AtlasData {
    static final Gson G = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    static final int MAX_BYTES = 2_000_000;
    static final Set<String> SKIP = Set.of("node_modules","vendor","venv","env","__pycache__","dist","build","out","target","generated","coverage","site-packages","bin","obj","third_party","pods");
    int version=1;
    List<Node> nodes = new ArrayList<>();
    List<Edge> edges = new ArrayList<>();
    transient String original;

    record Anchor(String path,int first,int last,String digest,String label) {
        Anchor(String path,int first,int last,String digest){this(path,first,last,digest,"");}
        Anchor { if(label==null)label=""; }
        String range(){return path+"   L"+first+(last==first?"":"–"+last);}
        String caption(){return label.isBlank()?range():label+"   ·   "+range();}
    }
    record Edge(String from,String to,boolean inferred,String relation) {
        Edge(String from,String to,boolean inferred){this(from,to,inferred,"related");}
        Edge {
            if(relation==null)relation="related";
            if(!Set.of("related","call","data","contains").contains(relation))
                throw new IllegalArgumentException(Lang.t("不支持的关系类型"));
        }
    }
    static final class Node {
        String id = UUID.randomUUID().toString();
        String title,description="";
        int x,y,state=1;
        boolean note;
        List<Anchor> anchors = new ArrayList<>();
        // Absent on a v1 map until a person explicitly records a design decision.
        private String workflow;
        String workflow(){return workflow==null?"":workflow;}
        private List<String> decisions;
        List<String> decisions(){return decisions==null?List.of():Collections.unmodifiableList(decisions);}
        Node(String title, int x, int y, boolean note){this.title=title;this.x=x;this.y=y;this.note=note;}
    }
    static boolean testPath(String path){
        String basename=path.substring(path.lastIndexOf('/')+1);
        return path.matches("(?i)(?:.*/)?(?:tests?|__tests__|specs?|androidtest)/.*")
            ||basename.matches("(?i)(?:test_.*|.*[._-](?:test|spec))\\.[^.]+")
            ||basename.matches("(?:Test[A-Z].*|.*(?:Tests?|Spec|IT))\\.[^.]+");
    }
    static String digest(String text){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));}
        catch(Exception ex){throw new IllegalStateException(ex);}
    }
    static boolean relative(String path){
        if(path==null||path.isBlank()||path.contains("\\")||path.contains(":")||path.length()>1024)return false;
        for(String p:path.split("/",-1))if(p.isBlank()||p.equals(".")||p.equals(".."))return false;
        try{return !Path.of(path).isAbsolute();}catch(InvalidPathException ex){return false;}
    }
    void validate()throws IOException{
        if(version!=1||nodes==null||edges==null||nodes.size()>300||edges.size()>600)throw new IOException(Lang.t("关联索引格式或大小不受支持"));
        Set<String> seen=new HashSet<>();
        for(Node n:nodes){
            if(n==null||n.anchors==null||n.id==null||n.id.isBlank()||n.id.length()>240||!seen.add(n.id)||n.title==null||n.title.length()>240||n.description==null||n.description.length()>3000||
               Math.abs((long)n.x)>500000||Math.abs((long)n.y)>500000||n.state<0||n.state>=8||n.anchors.size()>100)
                throw new IOException(Lang.t("无效节点"));
            if(n.workflow().length()>1600)throw new IOException(Lang.t("无效的功能流程"));
            if(n.decisions().size()>40||n.decisions().stream().anyMatch(d->d==null||d.isBlank()||d.length()>800))
                throw new IOException(Lang.t("无效的设计决定"));
            for(Anchor a:n.anchors)if(a==null||!relative(a.path)||a.first<1||a.last<a.first||a.digest==null||a.label.length()>100)
                throw new IOException(Lang.t("无效位置"));
        }
        for(Edge e:edges)if(e==null||!seen.contains(e.from)||!seen.contains(e.to))throw new IOException(Lang.t("缺失连接端点"));
    }
    static Path storage(Path root)throws IOException{
        Path folder=root.resolve(".habitat"),file=folder.resolve("atlas.json");
        for(Path path:List.of(folder,file)){
            if(Files.isSymbolicLink(path)||(Files.exists(path)&&!path.toRealPath().startsWith(root.toRealPath())))
                throw new IOException(Lang.t("关联索引路径越界"));
        }
        return file;
    }
    private static String stored(Path file)throws IOException{
        if(Files.notExists(file))return null;
        if(Files.size(file)>MAX_BYTES)throw new IOException(Lang.t("关联索引文件过大"));
        return Files.readString(file);
    }
    static AtlasData saved(Path root)throws IOException{
        String text=stored(storage(root));
        if(text!=null){
            try{
                AtlasData d=G.fromJson(text,AtlasData.class);
                if(d==null)throw new IOException(Lang.t("无效位置"));
                d.validate();d.original=text;return d;
            }catch(RuntimeException ex){throw new IOException(Lang.t("无效位置"),ex);}
        }
        return null;
    }
}
