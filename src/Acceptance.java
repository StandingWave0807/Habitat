package habitat;

import com.google.gson.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Pattern;
import static habitat.AtlasData.*;

/** The model proposes behavior and test identities only. Results come from the selected IDE run. */
final class Acceptance {
    static final int MAX=8;
    static final Set<String> RESULTS=Set.of("通过","失败","已跳过","未验证","同名用例","未完成");
    record Goal(String behavior,String test,String file){
        boolean valid(){
            return plain(behavior,180)&&!behavior.isBlank()&&plain(test,160)&&plain(file,512)
                &&(file.isEmpty()||!test.isBlank()&&ProjectFiles.accepted(file));
        }
    }
    record Case(String name,String qualified,String result){}
    record Item(Goal goal,String result,Anchor source){}
    record Batch(List<Case> tests,boolean complete){
        static Batch none(){return new Batch(List.of(),false);}
    }
    static boolean plain(String value,int limit){
        return value!=null&&value.length()<=limit&&value.codePoints().noneMatch(Character::isISOControl);
    }
    static List<Goal> goals(JsonObject args,List<String> steps){
        var goals=new ArrayList<Goal>();
        if(args.has("acceptance")){
            if(!args.get("acceptance").isJsonArray())throw new IllegalArgumentException();
            for(var value:args.getAsJsonArray("acceptance")){
                if(!value.isJsonObject())throw new IllegalArgumentException();
                var obj=value.getAsJsonObject();
                if(!Set.of("behavior","test","file").containsAll(obj.keySet()))throw new IllegalArgumentException();
                goals.add(new Goal(field(obj,"behavior"),field(obj,"test"),field(obj,"file")));
            }
        }else{
            for(String step:steps){
                var parts=step.split(" ⇢ ",2);
                goals.add(new Goal(parts[0].strip(),parts.length==1?"":parts[1].strip(),""));
            }
        }
        var seen=new HashSet<String>();
        var tests=new HashSet<String>();
        if(goals.isEmpty()||goals.size()>MAX)throw new IllegalArgumentException();
        for(var goal:goals)if(!goal.valid()||!seen.add(goal.behavior)||!goal.test.isEmpty()&&!tests.add(goal.test))
            throw new IllegalArgumentException();
        return List.copyOf(goals);
    }
    private static String field(JsonObject obj,String name){
        if(!obj.has(name))return "";
        if(!obj.get(name).isJsonPrimitive()||!obj.getAsJsonPrimitive(name).isString())throw new IllegalArgumentException();
        return obj.get(name).getAsString().strip();
    }

    List<Item> items=new ArrayList<>();
    String profile="",version="",syntax="",syntaxFile="",issue="";
    int attempts,passed,failed,skipped,unfinished;
    Integer exit;
    boolean stale,previous,complete;
    transient long revision=-1;
    transient boolean running;
    void expect(List<Goal> proposed){
        items=new ArrayList<>();
        for(var goal:proposed)items.add(new Item(goal,"未验证",null));
    }
    List<Goal> goals(){return items.stream().map(Item::goal).toList();}
    void start(String config,int number){
        profile=Conversations.Log.clip(config.replaceAll("\\p{Cntrl}"," "),100);
        attempts=number;running=true;
        syntax=syntaxFile="";stale=false;issue="";version="";exit=null;
        complete=false;passed=failed=skipped=unfinished=0;
        expect(goals());
    }
    void interrupted(String why){
        running=false;issue=why;exit=null;stale=true;
    }
    void record(int status,Batch batch,Snapshot snapshot,boolean changed,long stamp){
        running=false;exit=status;revision=stamp;stale=changed||snapshot.hash.isEmpty();version=snapshot.hash;
        complete=batch.complete;
        var byName=new HashMap<String,List<Case>>();
        for(var test:batch.tests){
            switch(test.result){
                case "通过"->passed++;
                case "失败"->failed++;
                case "已跳过"->skipped++;
                default->unfinished++;
            }
            byName.computeIfAbsent(test.name,k->new ArrayList<>()).add(test);
            if(!test.qualified.equals(test.name))byName.computeIfAbsent(test.qualified,k->new ArrayList<>()).add(test);
        }
        var bindings=new IdentityHashMap<Case,Integer>();
        for(var item:items){
            var matches=byName.get(item.goal.test);
            if(matches!=null&&matches.size()==1)bindings.merge(matches.getFirst(),1,Integer::sum);
        }
        items.replaceAll(item->{
            var g=item.goal;
            var matches=byName.get(g.test);
            String result="未验证";
            if(!g.test.isEmpty()&&matches!=null){
                if(matches.size()!=1||bindings.get(matches.getFirst())>1)result="同名用例";
                else if(complete)result=matches.getFirst().result;
            }
            return new Item(g,result,snapshot.sources.get(g));
        });
    }
    int verified(){return (int)items.stream().filter(i->i.result.equals("通过")).count();}
    boolean failure(){return exit!=null&&(exit!=0||failed>0);}
    boolean accepted(){
        return !running&&issue.isBlank()&&!previous&&!stale&&exit!=null&&exit==0&&complete&&failed==0&&unfinished==0&&skipped==0
            &&!items.isEmpty()&&verified()==items.size();
    }
    String phase(){
        if(previous)return "历史记录";
        if(running)return "运行中";
        if(!issue.isBlank())return "需检查";
        if(stale)return "结果过期";
        if(exit==null)return "待核验";
        if(failure())return "运行失败";
        if(accepted())return "验收通过";
        if(!complete||items.isEmpty()||verified()==0)return "待核验";
        return "部分验证";
    }
    String summary(){
        if(previous)return "历史结果 · 需重新验证";
        if(running)return "正在验证 · 第 "+attempts+" 次";
        if(!issue.isEmpty())return issue;
        if(stale)return "结果已过期";
        if(exit==null)return !syntax.isBlank()?syntax+" · 未运行测试":"尚未运行测试";
        if(failure())return "运行失败 · "+(failed>0?failed+" 项失败":"退出码 "+exit);
        if(!complete||passed+skipped+unfinished==0)return "退出码 0 · 缺少完整用例结果";
        return passed+" 项测试通过"+(skipped==0?"":" · "+skipped+" 项跳过")
            +(unfinished==0?"":" · "+unfinished+" 项未完成")
            +(skipped+unfinished==0&&verified()<items.size()?" · "+(items.size()-verified())+" 项目标未验证":"");
    }
    boolean valid(){
        return items!=null&&items.size()<=MAX&&items.stream().allMatch(i->i!=null&&i.goal!=null&&i.goal.valid()
            &&i.result!=null&&RESULTS.contains(i.result)&&(i.source==null||TaskMemory.validAnchor(i.source)&&
                i.source.path().equals(i.goal.file)))&&plain(profile,105)&&plain(version,64)&&plain(syntax,80)&&plain(syntaxFile,1024)
            &&plain(issue,120)&&attempts>=0&&attempts<=4&&passed>=0&&failed>=0&&skipped>=0&&unfinished>=0;
    }
    // A bounded fingerprint includes relative paths and exact source bytes. No source copy goes into history.
    record Snapshot(String hash,Map<Goal,Anchor> sources){
        static Snapshot unknown(){return new Snapshot("",Map.of());}
    }
    static Snapshot snapshot(Path base,List<Goal> goals){
        try{
            var root=base.toRealPath();
            var files=new TreeMap<String,Path>();
            Files.walkFileTree(root,new SimpleFileVisitor<>(){
                int seen;
                long size;
                @Override public FileVisitResult preVisitDirectory(Path dir,BasicFileAttributes a)throws IOException{
                    if(!dir.equals(root)&&ProjectFiles.skip(dir.getFileName().toString().toLowerCase(Locale.ROOT)))return FileVisitResult.SKIP_SUBTREE;
                    if(++seen>20000||!dir.toRealPath().startsWith(root))throw new IOException();
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFile(Path file,BasicFileAttributes a)throws IOException{
                    if(++seen>20000)throw new IOException();
                    String name=root.relativize(file).toString().replace('\\','/');
                    if(ProjectFiles.accepted(name)){
                        if(!a.isRegularFile()||a.isSymbolicLink()||a.size()>3_000_000||
                           (size+=a.size())>64_000_000||!file.toRealPath().startsWith(root))throw new IOException();
                        files.put(name,file);
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
            if(files.isEmpty())return Snapshot.unknown();
            var hash=MessageDigest.getInstance("SHA-256");
            var content=MessageDigest.getInstance("SHA-256");
            var links=new HashMap<Goal,Anchor>();
            for(var e:files.entrySet()){
                byte[] bytes;
                try(var input=Files.newInputStream(e.getValue(),LinkOption.NOFOLLOW_LINKS)){bytes=input.readNBytes(3_000_001);}
                if(bytes.length>3_000_000)return Snapshot.unknown();
                var name=e.getKey();
                hash.update(name.getBytes(java.nio.charset.StandardCharsets.UTF_8));hash.update((byte)0);
                hash.update(content.digest(bytes));
                for(var goal:goals)if(goal.file.equals(name)){
                    var link=find(name,new String(bytes,java.nio.charset.StandardCharsets.UTF_8),goal.test);
                    if(link!=null)links.put(goal,link);
                }
            }
            return new Snapshot(HexFormat.of().formatHex(hash.digest()),Map.copyOf(links));
        }catch(Exception ex){return Snapshot.unknown();}
    }
    static Anchor find(String file,String code,String id){
        String simple=id.substring(id.lastIndexOf('.')+1).replaceFirst("\\(\\)$","");
        if(!simple.matches("[\\p{L}_$][\\p{L}\\p{N}_$]*"))return null;
        var pattern=Pattern.compile("^\\s*(?:(?:public|protected|private|static|final|async|suspend|internal)\\s+)*(?:def|void|fun|function|class|func)\\s+"+Pattern.quote(simple)+"\\s*(?:\\(|\\{|:|$)");
        int number=0;Anchor link=null;
        for(String line:code.lines().toList()){
            number++;
            if(pattern.matcher(line).find()){
                if(link!=null||line.length()>4000)return null;
                link=new Anchor(file,number,number,digest(line),"");
            }
        }
        return link;
    }
}
