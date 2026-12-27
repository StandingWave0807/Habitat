package habitat;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.function.*;
import java.util.regex.Pattern;
import java.util.concurrent.CancellationException;

import static habitat.AtlasData.digest;
import static habitat.GuidePacket.Source;
import static habitat.ProjectNotes.Note;

/** A reviewable plan contains paths, ranges and fingerprints only. No prompt is sent by scanning. */
final class GuidePass {
    private GuidePass(){}
    record File(ProjectFiles.Item item,String digest){}
    record Part(File file,int first,int count,int size){}
    record Plan(List<List<Part>> batches,List<String> paths,int skipped,boolean partial,int remaining){}
    private static String normalize(String s){
        if(s.startsWith("\uFEFF"))s=s.substring(1);
        return s.replace("\r\n","\n").replace('\r','\n');
    }
    private static String read(Path root,ProjectFiles.Item item)throws IOException{
        ProjectFiles.safePath(root,item.name());
        var path=ProjectFiles.verify(root,item);
        String text=normalize(Files.readString(path));
        ProjectFiles.verify(root,item);
        if(text.length()>ProjectFiles.MAX_CHARS||text.indexOf(0)>=0)throw new IOException("Not eligible");
        return text;
    }
    static String readLinked(Path root,String name)throws IOException{
        ProjectFiles.safePath(root,name);
        var a=Files.readAttributes(root.resolve(name),BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!a.isRegularFile()||a.size()>4L*ProjectFiles.MAX_CHARS)throw new IOException("Not eligible");
        return read(root,new ProjectFiles.Item(name,a.size(),a.lastModifiedTime(),a.fileKey()));
    }
    private static final Pattern PREAMBLE=Pattern.compile(
        "^(?:package\\s|import\\s|from\\s+\\S+\\s+import\\s|using\\s|@\\w|[})\\],;]+$|(?:export\\s+)?(?:class|interface|namespace)\\s+[^;{]+\\{?\\s*$)");
    private static final Pattern START=Pattern.compile(
        "^\\h{0,8}(?:(?:public|private|protected|final|static|export|async|override|internal|abstract|suspend)\\h+)*(?:(?:class|def|fun|fn|func|function|interface|struct|enum|record)\\h+|(?:void|[A-Za-z_][\\w.,<>?\\[\\]]*)\\h+\\w+\\h*\\()");
    private static boolean useful(String row){
        String s=row.strip();
        return GuidePolicy.codeLine(s)&&!PREAMBLE.matcher(s).find();
    }
    static List<Part> divide(File file,String text,List<Note> book){
        var rows=text.split("\n",-1);
        int maxLines=GuidePacket.limit("chunkLines"),maxSize=GuidePacket.limit("chunkChars");
        var covered=new BitSet(rows.length);
        for(var n:ProjectNotes.locate(book,file.item.name(),text))
            covered.set(n.anchor().first()-1,n.anchor().last());
        var parts=new ArrayList<Part>();
        for(int first=0;first<rows.length;){
            int end=first,chars=0,cut=-1;
            while(end<rows.length&&end-first<maxLines&&chars+rows[end].length()+1<=maxSize){
                if(end>first&&START.matcher(rows[end]).find())cut=end;
                chars+=rows[end++].length()+1;
            }
            if(first==end)throw new IllegalArgumentException("Very long line");
            if(end<rows.length&&cut>first)end=cut;
            boolean gap=false;int size=0;
            for(int i=first;i<end;i++){
                size+=rows[i].length()+1;
                if(!covered.get(i)&&useful(rows[i]))gap=true;
            }
            if(gap)parts.add(new Part(file,first+1,end-first,size));
            first=end;
        }
        return List.copyOf(parts);
    }
    static Plan plan(Path root,String scope,List<Note> book,Set<String> dirty,BooleanSupplier cancelled)throws IOException{
        if(book.size()>=ProjectNotes.MAX_NOTES)throw new IOException(Lang.t("说明数量已达上限"));
        if(scope==null||!scope.isEmpty()&&!AtlasData.relative(scope))throw new IOException(Lang.t("不支持的源码路径"));
        var indexed=new HashMap<String,List<Note>>();
        for(var n:book)indexed.computeIfAbsent(n.anchor().path(),ignored->new ArrayList<>()).add(n);
        ProjectFiles.Result scan;
        if(!scope.isEmpty()&&Files.isRegularFile(root.resolve(scope),LinkOption.NOFOLLOW_LINKS)){
            ProjectFiles.safePath(root,scope);
            var a=Files.readAttributes(root.resolve(scope),BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
            scan=new ProjectFiles.Result(List.of(ProjectFiles.describe(scope,a)),false);
        }else{
            Path sub=root;
            if(!scope.isEmpty())for(String part:scope.split("/")){
                sub=sub.resolve(part);
                var a=Files.readAttributes(sub,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
                if(!a.isDirectory()||a.isOther()||a.isSymbolicLink()||ProjectFiles.skip(part.toLowerCase(Locale.ROOT)))
                    throw new IOException(Lang.t("不支持的源码路径"));
            }
            var found=ProjectFiles.scan(sub);
            if(scope.isEmpty())scan=found;
            else scan=new ProjectFiles.Result(found.items().stream().map(i->new ProjectFiles.Item(scope+"/"+i.name(),
                    i.bytes(),i.modified(),i.key())).toList(),found.partial());
        }
        List<List<Part>> batches=new ArrayList<>();
        List<Part> group=new ArrayList<>();
        List<String> paths=new ArrayList<>();
        int skipped=0,size=0;
        for(var item:scan.items()){
            if(cancelled.getAsBoolean())throw new CancellationException();
            if(dirty.contains(item.name())||!ProjectFiles.accepted(item.name())){skipped++;continue;}
            try{
                String contents=read(root,item);
                var parts=divide(new File(item,digest(contents)),contents,indexed.getOrDefault(item.name(),List.of()));
                if(parts.isEmpty())continue;
                paths.add(item.name());
                for(Part part:parts){
                    if(group.size()>=GuidePacket.limit("batchSources")||size+part.size>GuidePacket.limit("batchChars")){
                        batches.add(List.copyOf(group));size=0;group.clear();
                    }
                    group.add(part);size+=part.size;
                }
            }catch(IOException|IllegalArgumentException invalid){skipped++;}
        }
        if(!group.isEmpty())batches.add(List.copyOf(group));
        return new Plan(List.copyOf(batches),List.copyOf(paths),skipped,scan.partial(),ProjectNotes.MAX_NOTES-book.size());
    }
    static Map<String,String> snapshot(Path root,List<Part> batch,Set<String> dirty){
        var result=new LinkedHashMap<String,String>();
        for(var part:batch){
            String path=part.file.item.name();
            if(dirty.contains(path)||result.containsKey(path))continue;
            try{
                String text=read(root,part.file.item);
                if(part.file.digest.equals(digest(text)))result.put(path,text);
            }catch(IOException stale){/* Missing, moved, changed or no longer eligible. */}
        }
        return result;
    }
    static List<Source> sources(List<Part> batch,Map<String,String> snapshot){
        var result=new ArrayList<Source>();
        for(var part:batch){
            String name=part.file.item.name(),text=snapshot.get(name);
            if(text==null)continue;
            var lines=Arrays.asList(text.split("\n",-1));
            result.add(new Source(name,part.first,lines.subList(part.first-1,part.first-1+part.count)));
        }
        return List.copyOf(result);
    }
    static final class Response implements Session.Structured {
        final StringBuilder message=new StringBuilder();
        private final boolean revision;
        private final Runnable remember;
        private final BooleanSupplier stop;
        Response(Runnable remember,BooleanSupplier stop){this(remember,stop,false);}
        Response(Runnable remember,BooleanSupplier stop,boolean revision){this.remember=remember;this.stop=stop;this.revision=revision;}
        @Override public boolean revision(){return revision;}
        @Override public boolean cancelled(){return stop.getAsBoolean();}
        @Override public void bound(){remember.run();}
        @Override public void newItem(){message.setLength(0);}
        @Override public void finalItem(String s){newItem();text(s);}
        @Override public void text(String s){
            if(message.length()+s.length()>(revision?160000:128000))throw new IllegalArgumentException(Lang.t("说明内容过长"));
            message.append(s);
        }
    }
    static final class Report {
        int turns,saved,kept,rejected,changed,empty,noRoom,unsent;
        String firstIssue;
        String summary(){
            String s=Lang.EN?"Saved "+saved+" · Kept "+kept+" · Rejected "+rejected+" · Stale "+changed+" · Turns "+turns:
                    "新增 "+saved+" 条　保留 "+kept+" 条　未通过 "+rejected+" 条　已变化 "+changed+" 段　请求 "+turns+" 轮";
            if(empty>0)s+=(Lang.EN?"\nNo supported claims in "+empty+" batches.":"\n"+empty+" 批未返回可用说明。");
            if(noRoom+unsent>0)s+=(Lang.EN?"\nNote limit reached. Unsaved notes "+noRoom+" · Unsent batches "+unsent:
                "\n说明数量已达上限，未保存 "+noRoom+" 条，未发送 "+unsent+" 批。");
            return firstIssue==null?s:s+"\n"+firstIssue;
        }
    }
    interface Host {
        Set<String> dirty();
        boolean stopped();
        void remember();
        void progress(int index,int total);
        void refresh();
        default void check(){if(stopped())throw new CancellationException();}
    }
    static String request(Session session,String input,Response answer)throws Exception{
        if(answer.cancelled())throw new CancellationException();
        Thread watcher=Thread.startVirtualThread(()->{
            try{
                while(!answer.cancelled())Thread.sleep(100);
                session.stop(answer);
            }catch(InterruptedException completed){/* The turn ended. */}
        });
        try{
            session.prepare(answer);
            if(answer.cancelled()){session.invalidateCheck();throw new CancellationException();}
            String result=session.run(input,answer);
            if(!"completed".equals(result)||answer.cancelled())throw new CancellationException();
            return answer.message.toString();
        }finally{watcher.interrupt();}
    }
    static void run(Path root,Plan plan,ProjectNotes book,Session session,Host host,Report report)throws Exception{
        for(int i=0;i<plan.batches.size();i++){
            host.check();
            book.requireUnchanged();
            if(host.dirty().contains(".habitat/project.hab"))throw new IOException(Lang.t("说明文件只读或有未保存的改动"));
            if(book.all().size()>=ProjectNotes.MAX_NOTES){report.unsent=plan.batches.size()-i;return;}
            host.progress(i,plan.batches.size());
            var batch=plan.batches.get(i);
            var before=snapshot(root,batch,host.dirty());
            host.dirty().forEach(before::remove);
            var approved=sources(batch,before);
            report.changed+=batch.size()-approved.size();
            if(approved.isEmpty())continue;
            var answer=new Response(host::remember,host::stopped);
            host.check();
            report.turns++;
            String result=request(session,GuidePacket.input(approved),answer);
            host.check();
            var response=GuidePacket.parse(result,approved);
            report.rejected+=response.issues().size();
            if(report.firstIssue==null)report.firstIssue=response.firstIssue();
            if(response.notes().isEmpty()){report.empty++;continue;}
            var latest=snapshot(root,batch,host.dirty());
            var valid=new ArrayList<Note>();
            report.changed+=(int)approved.stream().filter(src->!latest.containsKey(src.path())).count();
            for(var pair:latest.entrySet()){
                String path=pair.getKey();
                var proposed=response.notes().stream().filter(n->n.anchor().path().equals(path)).toList();
                if(proposed.isEmpty())continue;
                var located=ProjectNotes.forSave(proposed,path,pair.getValue());
                report.rejected+=proposed.size()-located.size();
                var present=ProjectNotes.locate(book.all(),path,pair.getValue());
                for(var n:located){
                    if(present.stream().anyMatch(p->GuidePacket.crosses(p.anchor(),n.anchor())))report.kept++;
                    else valid.add(n);
                }
            }
            host.check();
            if(valid.isEmpty())continue;
            var dirty=host.dirty();
            if(dirty.contains(".habitat/project.hab"))throw new IOException(Lang.t("说明文件只读或有未保存的改动"));
            if(!dirty.isEmpty()){
                var invalid=new HashSet<String>();
                valid.removeIf(n->{
                    if(!dirty.contains(n.anchor().path()))return false;
                    invalid.add(n.anchor().path());return true;
                });
                report.changed+=invalid.size();
            }
            host.check();
            var merged=book.mergeGenerated(valid,null,true);
            report.saved+=merged.saved();report.kept+=merged.kept();report.noRoom+=merged.noRoom();
            if(merged.saved()>0)host.refresh();
        }
    }
}
