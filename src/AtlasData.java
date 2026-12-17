package habitat;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.*;
import static java.nio.file.FileVisitResult.*;

/** Project-relative metadata only. No editor content or machine-specific paths in the JSON. */
final class AtlasData {
    static final Gson G = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    static final String[] STATES = {"推测", "草稿", "讨论中", "已确定", "实现中", "待核验", "已完成", "搁置"};
    static final int MAX_BYTES = 2_000_000;
    static final Set<String> SKIP = Set.of("node_modules","vendor","venv","env","__pycache__","dist","build","out","target","generated","coverage","site-packages","bin","obj","third_party","pods");
    static final Set<String> EXT = Set.of("py","java","kt","go","rs","c","h","hpp","cpp","cs","swift","php","ts","tsx","jsx","js","vue","rb");
    int version=1;
    List<Node> nodes = new ArrayList<>();
    List<Edge> edges = new ArrayList<>();
    transient String original;
    transient boolean truncated,local;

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
                throw new IllegalArgumentException("不支持的关系类型");
        }
        String caption(){return switch(relation){
            case "call"->"调用";case "data"->"数据流";case "contains"->"归属";default->"关联";
        };}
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
        String origin(){
            if(note)return "便签";
            if(state==0)return "源码推测";
            if(state==3)return "已确认设计";
            return decisions().isEmpty()?STATES[state]:"已记录决策 · "+STATES[state];
        }
        Node(String title, int x, int y, boolean note){this.title=title;this.x=x;this.y=y;this.note=note;}
    }
    Node find(String id){for(Node n:nodes)if(n.id.equals(id))return n;return null;}
    void workflow(Node node,String text)throws IOException{
        String value=text.strip();
        if(!nodes.contains(node)||node.note||value.length()>1600)throw new IOException("请将流程控制在 1600 字以内");
        String old=node.workflow;
        node.workflow=value.isEmpty()?null:value;
        try{
            validate();
            if(G.toJson(this).getBytes(StandardCharsets.UTF_8).length>MAX_BYTES)throw new IOException("工程图文件过大");
        }catch(IOException|RuntimeException failure){
            node.workflow=old;throw failure;
        }
    }
    void decide(Node node,String reason)throws IOException{
        String entry=reason.strip();
        if(!nodes.contains(node)||node.note||entry.isEmpty()||entry.length()>800||node.decisions().size()>=40)
            throw new IOException("每项功能最多 40 条决策，每条 1 至 800 字");
        if(!node.decisions().isEmpty()&&entry.equals(node.decisions().getLast()))throw new IOException("该决策已记录");
        var old=node.decisions;
        int state=node.state;
        node.decisions=new ArrayList<>(node.decisions());
        node.decisions.add(entry);
        if(state<=2)node.state=3;
        try{
            validate();
            if(G.toJson(this).getBytes(StandardCharsets.UTF_8).length>MAX_BYTES)throw new IOException("工程图文件过大");
        }catch(IOException|RuntimeException failure){
            node.state=state;node.decisions=old;throw failure;
        }
    }

    record Relation(Node peer,Edge edge,boolean outgoing){
        String label(){
            String type=switch(edge.relation()){
                case "data"->outgoing?"数据流向":"数据来自";
                case "call"->outgoing?"调用":"调用方";
                case "contains"->outgoing?"包含":"属于";
                default->outgoing?"关联至":"来自";
            };
            return type+(edge.inferred()?" · 推测":" · 已确认");
        }
    }
    List<Relation> relations(Node center){
        var result=new ArrayList<Relation>();
        for(var e:edges){
            boolean out=e.from.equals(center.id);
            if(!out&&!e.to.equals(center.id))continue;
            Node other=find(out?e.to:e.from);
            if(other!=null&&other!=center)result.add(new Relation(other,e,out));
        }
        return result;
    }
    // Callers depend on a callee. Data consumers depend on a producer. Neither edge proves an actual regression.
    record Impact(Node node,Node via,int distance){}
    List<Impact> impact(Node source){
        var nodesById=new HashMap<String,Node>();
        for(var n:nodes)if(!n.note)nodesById.put(n.id,n);
        var next=new HashMap<String,List<String>>();
        for(var edge:edges){
            if(edge.inferred)continue;
            if(edge.relation.equals("call"))next.computeIfAbsent(edge.to,k->new ArrayList<>()).add(edge.from);
            if(edge.relation.equals("data"))next.computeIfAbsent(edge.from,k->new ArrayList<>()).add(edge.to);
        }
        var result=new ArrayList<Impact>();
        var seen=new HashSet<Node>();seen.add(source);
        var queue=new ArrayDeque<Impact>();queue.add(new Impact(source,null,0));
        while(!queue.isEmpty()){
            var here=queue.remove();
            for(String id:next.getOrDefault(here.node.id,List.of())){
                var target=nodesById.get(id);
                if(target==null||!seen.add(target))continue;
                var item=new Impact(target,here.node,here.distance+1);
                result.add(item);queue.add(item);
            }
        }
        return result;
    }
    static boolean testPath(String path){
        String basename=path.substring(path.lastIndexOf('/')+1);
        return path.matches("(?i)(?:.*/)?(?:tests?|__tests__|specs?|androidtest)/.*")
            ||basename.matches("(?i)(?:test_.*|.*[._-](?:test|spec))\\.[^.]+")
            ||basename.matches("(?:Test[A-Z].*|.*(?:Tests?|Spec|IT))\\.[^.]+");
    }
    boolean connect(Node from,Node to,boolean inferred){
        if(from==to||edges.size()>=600)return false;
        for(Edge e:edges)if(e.from.equals(from.id)&&e.to.equals(to.id))return false;
        edges.add(new Edge(from.id,to.id,inferred));return true;
    }
    String extend(String id,String title,String description,String from,Anchor source)throws IOException{
        return extend(id,title,description,from,source,"related");
    }
    String extend(String id,String title,String description,String from,Anchor source,String relation)throws IOException{
        validate();
        if(!Set.of("related","call","data","contains").contains(relation))throw new IOException("无效关系类型");
        Node target=id.isBlank()?null:find(id);
        Node parent=from.isBlank()?null:find(from);
        if(!from.isBlank()&&parent==null)throw new IOException("起点不存在，请刷新工程图");
        boolean fresh=id.isBlank();
        if(fresh){
            title=title.strip();
            if(title.isEmpty()||title.length()>240||description.length()>3000||nodes.size()>=300)
                throw new IOException("请检查功能名称、说明长度和节点上限");
            for(Node n:nodes)if(n.title.strip().equals(title))
                throw new IOException("已有同名节点，请指定目标 ID "+n.id);
            target=new Node(title,0,0,false);
            target.state=0;
            target.description=description;
            for(int slot=0;slot<5000;slot++){
                int x=slot%4*248,y=slot/4*144;
                if(nodes.stream().noneMatch(n->Math.abs(n.x-x)<248&&Math.abs(n.y-y)<144)){
                    target.x=x;target.y=y;break;
                }
            }
        }
        if(target==null||target.note||target==parent||parent!=null&&parent.note)
            throw new IOException("请选择有效且不同的功能节点");
        boolean add=true,link=parent!=null;
        for(Anchor a:target.anchors)
            if(!a.digest.isEmpty()&&a.path.equals(source.path)&&a.first==source.first&&a.last==source.last){
                if(!a.digest.equals(source.digest))throw new IOException("原有关联内容已变化，请先核对工程图");
                add=false;
            }
        int upgrade=-1;
        for(int i=0;i<edges.size();i++){
            Edge edge=edges.get(i);
            if(!edge.from.equals(from)||!edge.to.equals(target.id))continue;
            link=false;
            if(edge.inferred&&edge.relation.equals("related")&&!relation.equals("related"))upgrade=i;
            break;
        }
        if(add&&target.anchors.size()>=100||link&&edges.size()>=600)
            throw new IOException("源码关联或连线数量已达上限");
        if(!add&&!link&&upgrade<0)return target.id;
        Edge previous=upgrade<0?null:edges.get(upgrade);
        if(previous!=null)edges.set(upgrade,new Edge(from,target.id,true,relation));
        if(fresh)nodes.add(target);
        if(add)target.anchors.add(source);
        if(link)edges.add(new Edge(parent.id,target.id,true,relation));
        try{
            validate();
            if(G.toJson(this).getBytes(StandardCharsets.UTF_8).length>MAX_BYTES)
                throw new IOException("工程图文件过大");
        }catch(IOException|RuntimeException ex){
            if(previous!=null)edges.set(upgrade,previous);
            if(link)edges.remove(edges.size()-1);
            if(add)target.anchors.remove(target.anchors.size()-1);
            if(fresh)nodes.remove(target);
            throw ex;
        }
        return target.id;
    }
    // 只补充有证据的推测边，不移动节点，不覆盖已确认的关系。
    int inferCalls(Collection<Edge> calls)throws IOException{
        var snapshot=new ArrayList<>(edges);
        int changed=0;
        try{
            for(var call:calls){
                if(!call.inferred()||!"call".equals(call.relation()))continue;
                Node from=find(call.from()),to=find(call.to());
                if(from==null||to==null||from==to||from.note||to.note)continue;
                int i=0;
                while(i<edges.size()&&!(edges.get(i).from().equals(from.id)&&edges.get(i).to().equals(to.id)))i++;
                if(i==edges.size()){
                    if(edges.size()>=600)throw new IOException("工程图连线已达上限");
                    edges.add(call);
                }else{
                    var old=edges.get(i);
                    if(!old.inferred()||!old.relation().equals("related"))continue;
                    edges.set(i,call);
                }
                changed++;
            }
            if(changed>0){
                validate();
                if(G.toJson(this).getBytes(StandardCharsets.UTF_8).length>MAX_BYTES)
                    throw new IOException("工程图文件过大");
            }
            return changed;
        }catch(IOException|RuntimeException ex){
            edges.clear();edges.addAll(snapshot);throw ex;
        }
    }
    boolean confirm(Edge expected,String relation){
        int index=edges.indexOf(expected);
        if(index<0||edges.get(index)!=expected)return false;
        var confirmed=new Edge(expected.from,expected.to,false,relation);
        if(confirmed.equals(expected))return false;
        edges.set(index,confirmed);
        return true;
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
        if(version!=1||nodes.size()>300||edges.size()>600)throw new IOException("不支持的工程图格式或大小");
        Set<String> seen=new HashSet<>();
        for(Node n:nodes){
            if(n.id==null||n.id.isBlank()||n.id.length()>240||!seen.add(n.id)||n.title==null||n.title.length()>240||n.description==null||n.description.length()>3000||
               Math.abs((long)n.x)>500000||Math.abs((long)n.y)>500000||n.state<0||n.state>=STATES.length||n.anchors.size()>100)
                throw new IOException("无效节点");
            if(n.workflow().length()>1600)throw new IOException("无效的功能流程");
            if(n.decisions().size()>40||n.decisions().stream().anyMatch(d->d==null||d.isBlank()||d.length()>800))
                throw new IOException("无效的设计决定");
            for(Anchor a:n.anchors)if(!relative(a.path)||a.first<1||a.last<a.first||a.digest==null||a.label.length()>100)
                throw new IOException("无效位置");
        }
        for(Edge e:edges)if(!seen.contains(e.from)||!seen.contains(e.to))throw new IOException("缺失连接端点");
    }
    static Path storage(Path root)throws IOException{
        Path folder=root.resolve(".habitat"),file=folder.resolve("atlas.json");
        for(Path path:List.of(folder,file)){
            if(Files.isSymbolicLink(path)||(Files.exists(path)&&!path.toRealPath().startsWith(root.toRealPath())))
                throw new IOException("工程图路径越界");
        }
        return file;
    }
    private static String stored(Path file)throws IOException{
        if(Files.notExists(file))return null;
        if(Files.size(file)>MAX_BYTES)throw new IOException("工程图文件过大");
        return Files.readString(file);
    }
    static AtlasData load(Path root)throws IOException{return load(root,null);}
    static AtlasData load(Path root,String fallback)throws IOException{
        String text=stored(storage(root));
        if(text!=null){
            AtlasData d=G.fromJson(text,AtlasData.class);
            d.validate();d.original=text;return d;
        }
        if(fallback!=null&&fallback.length()<=200000)try{
            AtlasData d=G.fromJson(fallback,AtlasData.class);
            d.validate();
            if(!d.nodes.isEmpty()){d.local=true;return d;}
        }catch(IOException|RuntimeException ignore){/* only discard a damaged local draft */}
        return discover(root);
    }
    // Submitted in order by Atlas on a single worker. Refuse to replace external edits.
    synchronized void save(Path root,String text)throws IOException{
        Path file=storage(root);
        if(text.getBytes(StandardCharsets.UTF_8).length>MAX_BYTES)throw new IOException("工程图文件过大");
        if(!Objects.equals(stored(file),original))throw new IOException("磁盘版本已变化，请合并后重新打开工程");
        Files.createDirectories(file.getParent());
        Path tmp=Files.createTempFile(file.getParent(),"atlas-", ".tmp");
        try{
            Files.writeString(tmp,text);
            try{Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
            catch(AtomicMoveNotSupportedException ex){Files.move(tmp,file,StandardCopyOption.REPLACE_EXISTING);}
            original=text;
        }finally{Files.deleteIfExists(tmp);}
    }

    static String stem(Path f){String name=f.getFileName().toString();return name.substring(0,name.lastIndexOf('.'));}
    static String concept(String stem){
        return switch(stem.toLowerCase(Locale.ROOT)){
            case "main","app","index" -> "程序入口";
            case "price","pricing" -> "价格计算";
            case "auth","authentication" -> "身份验证";
            case "cache" -> "数据缓存";
            case "config","settings" -> "配置";
            default -> stem.replace('_',' ').replace('-',' ').replaceAll("([a-z])([A-Z])","$1 $2");
        };
    }
    Set<String> linkedSources(){
        var paths=new HashSet<String>();
        for(Node n:nodes)if(!n.note)for(Anchor a:n.anchors)paths.add(a.path());
        return paths;
    }
    static String moduleTitle(String path){
        String title=concept(stem(Path.of(path))).strip();
        if(title.isEmpty())title="未命名模块";
        return title.codePointCount(0,title.length())>110?title.substring(0,title.offsetByCodePoints(0,110))+"…":title;
    }
    // 只追加新节点。预览打开期间，用户可能已经给其他节点绑定了同一个文件。
    int addModules(List<String> selected,String group)throws IOException{
        var linked=linkedSources();
        var paths=new ArrayList<String>();
        for(String path:selected){
            if(!ProjectFiles.accepted(path))throw new IOException("包含不可关联的工程文件");
            if(linked.add(path))paths.add(path);
        }
        if(paths.isEmpty())return 0;
        group=group.strip();
        if(group.length()>240||group.chars().anyMatch(Character::isISOControl))throw new IOException("模块名称过长或含控制字符");
        if(!group.isEmpty()&&paths.size()>100)throw new IOException("单个模块最多关联 100 个文件");
        int count=group.isEmpty()?paths.size():1;
        int originalSize=nodes.size();
        if(originalSize+count>300)throw new IOException("工程图最多容纳 300 个节点，请减少选择或合并模块");
        int cell=0;
        try{
            for(int i=0;i<count;i++){
                String path=paths.get(i);
                var node=new Node(group.isEmpty()?moduleTitle(path):group,0,0,false);
                node.state=0;
                if(group.isEmpty()){
                    String id=UUID.nameUUIDFromBytes(path.getBytes(StandardCharsets.UTF_8)).toString();
                    if(find(id)==null)node.id=id;
                    node.anchors.add(new Anchor(path,1,1,""));
                }else for(String member:paths)node.anchors.add(new Anchor(member,1,1,""));
                do{
                    node.x=cell%8*256;node.y=cell/8*152;cell++;
                }while(nodes.stream().anyMatch(n->Math.abs((long)n.x-node.x)<248&&Math.abs((long)n.y-node.y)<144));
                nodes.add(node);
            }
            validate();
            if(G.toJson(this).getBytes(StandardCharsets.UTF_8).length>MAX_BYTES)throw new IOException("工程图文件过大");
            return count;
        }catch(IOException|RuntimeException ex){
            nodes.subList(originalSize,nodes.size()).clear();
            throw ex;
        }
    }
    private static AtlasData discover(Path root)throws IOException{
        var d=new AtlasData();
        List<Path> files=new ArrayList<>();
        Files.walkFileTree(root,EnumSet.noneOf(FileVisitOption.class),14,new SimpleFileVisitor<Path>(){
            int count;
            public FileVisitResult preVisitDirectory(Path dir,BasicFileAttributes a)throws IOException{
                if(++count>6000){d.truncated=true;return TERMINATE;}
                String name=dir.getFileName()==null?"":dir.getFileName().toString().toLowerCase(Locale.ROOT);
                if(!dir.equals(root)&&(ProjectFiles.skip(name)||a.isOther()||a.isSymbolicLink()))return SKIP_SUBTREE;
                return CONTINUE;
            }
            public FileVisitResult visitFileFailed(Path p,IOException e){d.truncated=true;return CONTINUE;}
            public FileVisitResult visitFile(Path f,BasicFileAttributes a){
                if(++count>6000||files.size()>=400){d.truncated=true;return TERMINATE;}
                String name=f.getFileName().toString();
                if(a.isRegularFile()&&!a.isOther()&&!a.isSymbolicLink()&&a.size()<=140000&&
                        ProjectFiles.accepted(root.relativize(f).toString().replace('\\','/'))&&
                        EXT.contains(name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT)))files.add(f);
                return CONTINUE;
            }
        });
        files.sort(Comparator.<Path>comparingInt(f->concept(stem(f)).equals("程序入口")?0:1).thenComparing(Path::toString));
        Map<String,Node> unique=new HashMap<>();
        Map<Node,String> texts=new LinkedHashMap<>();
        Set<String> duplicates=new HashSet<>();
        if(files.size()>48)d.truncated=true;
        for(Path f:files.stream().limit(48).toList()){
            if(!f.toRealPath().startsWith(root.toRealPath()))continue;
            String text;
            try{text=Files.readString(f);}catch(IOException ex){d.truncated=true;continue;}
            String path=root.relativize(f).toString().replace('\\','/');
            String stem=stem(f);
            if(unique.containsKey(stem))duplicates.add(stem);
            int i=d.nodes.size(),cols=Math.min(4,Math.max(2,(int)Math.ceil(Math.sqrt(files.size()))));
            var n=new Node(concept(stem),i%cols*244,i/cols*145,false);
            n.id=UUID.nameUUIDFromBytes(path.getBytes(StandardCharsets.UTF_8)).toString();
            n.anchors.add(new Anchor(path,1,1,""));n.state=0;
            d.nodes.add(n);unique.put(stem,n);texts.put(n,text);
        }
        // A syntactic hint only, never assert that a static token is an executed call.
        Pattern mention=Pattern.compile("(?:\\bfrom\\s+|\\bimport\\s+|\\bnew\\s+|\\b)([A-Za-z_][A-Za-z0-9_]*)\\b(?=\\.|\\s+import\\b|\\s*;|\\s*\\()"); 
        for(var entry:texts.entrySet()){
            var m=mention.matcher(entry.getValue());
            while(m.find()&&d.edges.size()<96){
                Node to=unique.get(m.group(1));
                if(to!=null&&!duplicates.contains(m.group(1)))d.connect(entry.getKey(),to,true);
            }
        }
        return d;
    }
}
