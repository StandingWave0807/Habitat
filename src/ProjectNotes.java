package habitat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.regex.Pattern;
import static habitat.AtlasData.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** One project sidecar. No source snapshots, global preferences or conversation identifiers. */
final class ProjectNotes {
    // 仅保留被转换的注释本身，便于还原缩进、空行和块注释格式。
    record Comment(String raw,boolean inline){}
    // The default body stays in the old fields. A reader's preference never changes the book.
    // 依据行相对锚点从 1 开始计数。旧工程缺少这一项时，仍可核对整个范围。
    private static List<Integer> checked(List<Integer> refs,List<String> logic,int rows){
        if(refs==null||logic==null||refs.size()!=logic.size()+1||
                refs.stream().anyMatch(n->n==null||n<1||n>rows))return null;
        return List.copyOf(refs);
    }
    record Alternate(String text,List<String> logic,Comment comment,List<Integer> evidence){
        Alternate(String text,List<String> logic,Comment comment){this(text,logic,comment,null);}
        Alternate {
            text=body(text);
            if(logic==null||logic.size()>5)throw new IllegalArgumentException("说明最多包含 5 条补充内容");
            logic=logic.stream().map(ProjectNotes::clean).toList();
            checkComment(comment);
            evidence=checked(evidence,logic,250001);
        }
    }
    record Note(Anchor anchor,String text,List<String> logic,Comment comment,String generated,Alternate translation,List<Integer> evidence){
        Note{
            int rows=anchor==null?0:anchor.last()-anchor.first()+1;
            evidence=checked(evidence,logic,rows);
            if(translation!=null&&translation.evidence()!=null&&checked(translation.evidence(),translation.logic(),rows)==null)
                translation=new Alternate(translation.text(),translation.logic(),translation.comment());
        }
        Note(Anchor a,String t,List<String> l,Comment c,String g,Alternate other){this(a,t,l,c,g,other,null);}
        Note cited(List<Integer> refs){return new Note(anchor,text,logic,comment,generated,translation,refs);}
        int lineFor(int i){return evidence==null||i<0||i>=evidence.size()?-1:anchor.first()+evidence.get(i)-1;}
        Note(Anchor a,String t,List<String> l,Comment c,String g){this(a,t,l,c,g,null);}
        Note(Anchor a,String t,List<String> l,Comment c){this(a,t,l,c,null);}
        boolean automatic(){return translation==null&&comment==null&&GuidePolicy.signature(text,logic).equals(generated);}
        Note(Anchor anchor,String text,List<String> logic){this(anchor,text,logic,null);}
        Note at(Anchor a){
            boolean same=anchor.digest().equals(a.digest());
            var other=same||translation==null?translation:new Alternate(translation.text(),translation.logic(),translation.comment());
            return new Note(a,text,logic,comment,generated,other,same?evidence:null);
        }
        Note withTranslation(Alternate other){return new Note(anchor,text,logic,comment,null,other,evidence);}
        Note view(boolean code){
            if(!code||translation==null)return this;
            return new Note(anchor,translation.text,translation.logic,translation.comment,null,new Alternate(text,logic,comment,evidence),translation.evidence());
        }
        String prose(){return logic.isEmpty()?text:text+"\n"+String.join("\n",logic);}
    }
    // 结构随当前文档重新计算，只持久化自然语言说明。
    record Section(int first,int last,int offset,String title,String role){}
    record Jump(String title,String role,Anchor target,int offset){}
    static final class Frame {
        final Section source;
        final List<Jump> steps=new ArrayList<>();
        final List<Frame> children=new ArrayList<>();
        final List<Note> notes=new ArrayList<>();
        Frame parent;
        Frame(Section source){this.source=source;}
        String key(String path){return path+"#"+source.first()+"#"+source.title();}
        // 作者原有的步骤只在唯一匹配时才附带跳转目标。
        List<Jump> guide(Note note){
            // mergeSteps 把重名时的无链接项留在最前，不能选到后面的同名子项。
            return note.logic().stream().distinct().map(title->steps.stream()
                    .filter(step->step.title().equals(title)).findFirst()
                    .orElseGet(()->new Jump(title,"logic",null,-1))).toList();
        }
        List<Frame> ancestors(int limit){
            var path=new ArrayDeque<Frame>();
            for(var f=parent;f!=null&&path.size()<limit;f=f.parent)path.addFirst(f);
            return List.copyOf(path);
        }
        String caption(){
            if(notes.isEmpty())return source.title();
            var n=notes.getFirst();
            if(!n.anchor().label().isBlank())return n.anchor().label();
            return n.text();
        }
        // 维护者从实际行为进入代码，语法树只提供位置，不贡献可见文字。
        List<Jump> reading(Note owner,boolean hidePlan){
            var result=new ArrayList<Jump>();
            if(!hidePlan)result.addAll(guide(owner));
            if(parent==null&&notes.isEmpty()){
                for(var child:children){
                    if(child.notes.isEmpty())continue;
                    var n=child.notes.getFirst();
                    if(n.anchor().label().isBlank()&&n.logic().isEmpty()&&children.size()>3)continue;
                    var s=child.source;
                    result.add(new Jump(child.caption(),s.role(),n.anchor(),s.offset()));
                    if(result.size()==3)break;
                }
            }
            // 其他关联仍可从地图查看，避免把整片工程的关系塞进一条说明。
            // 测试也能从工程簿打开。先保留主流程的跨文件入口。
            steps.stream().filter(step->step.target()!=null&&!owner.anchor().path().equals(step.target().path()))
                .sorted(Comparator.comparing(step->AtlasData.testPath(step.target().path())))
                .limit(2).forEach(result::add);
            return List.copyOf(result);
        }
    }
    // 没有说明的类、方法和调用不占一级。已核对的行仍保留 IDE 符号位置和范围。
    static List<Frame> readingOutline(String path,int rows,List<Section> sections,List<Note> notes){
        var byLine=new HashMap<Integer,Section>();
        for(var s:sections)if(s.first()>0&&s.last()<=rows&&s.first()<=s.last())
            byLine.merge(s.first(),s,(a,b)->a.last()>=b.last()?a:b);
        var visible=new ArrayList<Section>();
        for(var n:notes){
            var a=n.anchor();
            if(!a.path().equals(path)||a.first()==1)continue;
            var s=byLine.get(a.first());
            int end=s!=null&&a.first()==a.last()?s.last():a.last();
            visible.add(new Section(a.first(),end,s==null?-1:s.offset(),
                    a.label().isBlank()?n.text():a.label(),s==null?"detail":s.role()));
        }
        return outline(path,rows,visible,notes);
    }
    // 老版本可能把同一份施工计划写在多个位置。仅影响默认显示，保留原始记录。
    static Set<List<String>> sharedPlans(List<Note> notes){
        var seen=new HashSet<List<String>>();
        var repeated=new HashSet<List<String>>();
        for(var n:notes){
            if(n.logic().size()<2||!n.anchor().label().isBlank())continue;
            if(!seen.add(n.logic()))repeated.add(n.logic());
        }
        return repeated;
    }
    static List<Frame> outline(String path,int rows,List<Section> sections,List<Note> notes){
        var positions=new TreeMap<Integer,Frame>();
        var root=new Frame(new Section(1,rows,0,path.substring(path.lastIndexOf('/')+1),"module"));
        positions.put(1,root);
        for(var s:sections){
            if(s.first()<1||s.last()<s.first()||s.last()>rows)continue;
            var old=positions.get(s.first());
            if(old==null||old!=root&&old.source.last()<s.last())positions.put(s.first(),new Frame(s));
        }
        for(var note:notes){
            var a=note.anchor();
            if(!path.equals(a.path())||a.first()<1||a.last()>rows||a.first()>a.last())continue;
            var frame=positions.computeIfAbsent(a.first(),line->new Frame(new Section(line,a.last(),-1,
                    a.label().isBlank()?note.text():a.label(),"detail")));
            frame.notes.add(note);
            for(String step:note.logic())if(frame.steps.stream().noneMatch(j->j.title().equals(step)))
                frame.steps.add(new Jump(step,"logic",null,-1));
        }
        var parents=new ArrayDeque<Frame>();
        for(var frame:positions.values()){
            var s=frame.source;
            while(!parents.isEmpty()&&parents.peek().source.last()<s.last())parents.pop();
            if(!parents.isEmpty()){
                frame.parent=parents.peek();
                frame.parent.children.add(frame);
                String title=frame.caption();
                if(!frame.notes.isEmpty()&&frame.parent.notes.stream().anyMatch(n->n.logic().contains(frame.notes.getFirst().text())))
                    title=frame.notes.getFirst().text();
                frame.parent.steps.add(new Jump(title,s.role(),new Anchor(path,s.first(),s.first(),""),s.offset()));
            }
            parents.push(frame);
        }
        for(var frame:positions.values())mergeSteps(frame.steps);
        return List.copyOf(positions.values());
    }

    // 手写步骤排在源码子项之前。只复用当前层级已有的唯一入口。
    private static void mergeSteps(List<Jump> steps){
        if(steps.isEmpty()||steps.getFirst().target()!=null)return;
        var slots=new HashMap<String,Integer>();
        var counts=new HashMap<String,Integer>();
        for(int i=0;i<steps.size();i++){
            Jump step=steps.get(i);
            String name=plain(step.title());
            if(step.target()==null)slots.merge(name,i,(a,b)->-1);
            else counts.merge(name,1,Integer::sum);
        }
        int kept=0;
        for(int i=0;i<steps.size();i++){
            Jump step=steps.get(i);
            String name=plain(step.title());
            Integer slot=slots.get(name);
            if(step.target()!=null&&slot!=null&&slot>=0&&counts.get(name)==1)
                steps.set(slot,new Jump(steps.get(slot).title(),step.role(),step.target(),step.offset()));
            else steps.set(kept++,step);
        }
        steps.subList(kept,steps.size()).clear();
    }
    private static String plain(String s){return s.replaceFirst("^[├└│↳─ ]+","");}
    // 子步骤的标题只在所属说明中导航，不占用工程的三个阅读入口。
    static List<Anchor> entrances(List<Note> notes){
        return notes.stream().map(Note::anchor).filter(a->!a.label().isBlank()&&notes.stream().noneMatch(n->
                n.anchor().path().equals(a.path())&&n.anchor().first()<a.first()&&(n.anchor().first()==1||n.anchor().last()>=a.last())&&
                n.logic().stream().anyMatch(step->plain(step).equals(a.label())))).toList();
    }
    // 源码只展示选中的版本。用注释和代码的双重摘要找回另一版。
    record Embedded(String path,String commentHash,String codeHash,int rows,boolean inline,Alternate companion,Boolean literal){
        Embedded(String path,String commentHash,String codeHash,int rows,boolean inline){
            this(path,commentHash,codeHash,rows,inline,null,null);
        }
        Embedded {
            if(path==null||!ProjectFiles.accepted(path)||rows<1||rows>100001||
                    commentHash==null||!commentHash.matches("[0-9a-f]{64}")||
                    codeHash==null||!codeHash.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("无效的说明位置");
        }
    }
    record Book(String format,int version,List<Note> notes,List<Embedded> embedded){}
    private static final String FORMAT="habitat.notes";
    private final Path root;
    private String original;
    private volatile List<Note> current=List.of();
    private volatile List<Embedded> embedded=List.of();
    List<Embedded> embedded(){return embedded;}
    ProjectNotes(Path root){this.root=root;}
    List<Note> all(){return current;}
    // Local reading hints only. Never store an inferred summary as a project decision.
    private static final Pattern DECLARATION=Pattern.compile(
        "^(?:(?:export|default|public|protected|private|final|abstract|static|async|open|sealed|data|internal)\\s+)*"+
        "(class|record|interface|enum|object|def|fun|function|struct|func|fn)\\s+([\\p{L}_$][\\p{L}\\d_$]{0,60})\\b");
    static Note intro(String path,String source){
        if(!ProjectFiles.accepted(path)||source.length()>ProjectFiles.MAX_CHARS)return null;
        var at=new Anchor(path,1,1,"");
        if(source.isBlank())return new Note(at,"添加文件需求",List.of());
        int declarations=0;
        String doc=null,block=null;
        int lines=0;
        for(var raw:source.split("\n",401)){
            if(++lines>400)break;
            String row=raw.strip();
            if(row.isEmpty()||row.length()>600)continue;
            if(block!=null){
                int end=row.indexOf(block);
                if(end>=0)block=null;
                continue;
            }
            if(row.startsWith("/*")||row.startsWith("\"\"\"")||row.startsWith("'''")){
                boolean comment=row.startsWith("/*");
                String stop=comment?"*/":row.substring(0,3);
                String rest=row.substring(comment?2:3);
                int end=rest.indexOf(stop);
                if(end<0)block=stop;
                String body=(end<0?rest:rest.substring(0,end)).replaceFirst("^\\*","").strip();
                if(doc==null&&declarations<=1&&(!comment||row.startsWith("/**"))&&
                    body.length()>=3&&!body.startsWith("@")&&!body.contains("Copyright"))doc=body;
                continue;
            }
            if(row.startsWith("#")||row.startsWith("//"))continue;
            if(DECLARATION.matcher(row).find()&&++declarations>1)break;
        }
        return new Note(at,doc==null?"分析变更影响":doc,List.of());
    }
    static String maintenanceQuestion(String location){
        return "请结合 "+location+" 的实现，指出依赖这段行为的调用方和受影响的边界条件。给出一个能识别行为变化的回归用例。无法核实的依赖请注明。只解释，不修改代码。";
    }
    static String clean(String s){
        if(s==null||s.isBlank()||s.length()>180||s.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("说明应为 1 至 180 字的单行文字");
        return s.strip();
    }
    private static void checkComment(Comment comment){
        if(comment!=null&&(comment.raw()==null||comment.raw().length()>8192||comment.raw().isBlank()||
                comment.raw().codePoints().anyMatch(c->Character.isISOControl(c)&&c!='\n'&&c!='\t')))
            throw new IllegalArgumentException("无效的注释内容");
    }
    static Note validated(Note n){
        Anchor a=n.anchor();
        if(!ProjectFiles.accepted(a.path())||a.first()<1||a.last()<a.first()||a.last()>250001||
                !a.digest().matches("[0-9a-f]{64}")||n.logic().size()>5)
            throw new IllegalArgumentException("无效的注释锚点");
        String label=a.label().isBlank()?"":clean(a.label());
        var comment=n.comment();
        checkComment(comment);
        return new Note(new Anchor(a.path(),a.first(),a.last(),a.digest(),label),body(n.text()),
                n.logic().stream().map(ProjectNotes::clean).toList(),comment,n.translation()==null?n.generated():null,n.translation(),n.evidence());
    }
    static String body(String body){
        if(body==null||body.isBlank()||body.length()>2400||body.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("说明应为 1 至 2400 字的单行文字");
        return body.strip();
    }
    private Path target()throws IOException{
        Path dir=root.resolve(".habitat"), f=dir.resolve("project.hab");
        for(Path x:List.of(dir,f)){
            if(Files.notExists(x,NOFOLLOW_LINKS))continue;
            var a=Files.readAttributes(x,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(a.isSymbolicLink()||a.isOther()||(x.equals(f)?!a.isRegularFile():!a.isDirectory())||
                !x.toRealPath().startsWith(root.toRealPath()))throw new IOException("不安全的 .hab 路径");
        }
        return f;
    }
    private static String read(Path f)throws IOException{
        if(Files.notExists(f,NOFOLLOW_LINKS))return null;
        if(Files.size(f)>MAX_BYTES)throw new IOException("说明文件过大");
        return Files.readString(f);
    }
    synchronized void load()throws IOException{
        String raw=read(target());
        try{
            var book=raw==null?new Book(FORMAT,1,List.of(),null):G.fromJson(raw,Book.class);
            if(!FORMAT.equals(book.format())||book.version()!=1||book.notes().size()>500)
                throw new IllegalArgumentException();
            if(book.embedded()!=null&&book.embedded().size()>2000)throw new IllegalArgumentException();
            var refs=book.embedded()==null?List.<Embedded>of():List.copyOf(book.embedded());
            current=book.notes().stream().map(ProjectNotes::validated).toList();
            embedded=refs;
            original=raw;
        }catch(RuntimeException invalid){throw new IOException("无法读取 project.hab，已保留原文件");}
    }
    boolean protectedAt(Anchor a,String previous){
        for(var n:current)if(n.anchor().path().equals(a.path())&&!n.automatic()&&
                (n.anchor().digest().equals(a.digest())||n.anchor().digest().equals(previous)))return true;
        return false;
    }
    synchronized void generated(Note n,String previous)throws IOException{
        String issue=GuidePolicy.issue(n.text(),n.logic());
        if(issue!=null)throw new IOException(issue);
        if(protectedAt(n.anchor(),previous))throw new IOException("保留已有人工说明");
        if(n.logic().isEmpty()&&current.stream().anyMatch(old->old.anchor().equals(n.anchor())&&!old.logic().isEmpty()))return;
        put(new Note(n.anchor(),n.text(),n.logic(),null,GuidePolicy.signature(n.text(),n.logic())),previous);
    }
    void put(Note input)throws IOException{put(input,null);}
    synchronized void put(Note input,String replacedDigest)throws IOException{
        Note value=validated(input);Anchor a=value.anchor();
        List<Note> next=new ArrayList<>(current);
        for(Note old:current)if(old.translation()!=null&&old.anchor().path().equals(a.path())&&
                old.anchor().digest().equals(a.digest())&&value.translation()==null)
            value=value.withTranslation(old.translation());
        for(Note old:current)if(old.anchor().path().equals(a.path())&&old.anchor().digest().equals(a.digest())
                &&!old.anchor().label().isBlank()&&a.label().isBlank())
            value=value.at(new Anchor(a.path(),a.first(),a.last(),a.digest(),old.anchor().label()));
        next.removeIf(n->n.anchor().path().equals(a.path())&&
                (n.anchor().digest().equals(replacedDigest)||n.anchor().digest().equals(a.digest())));
        if(next.size()>=500)throw new IOException("说明数量已达上限");
        next.add(value);
        persist(next);
    }
    // 转换、撤销和重做仅交换涉及的条目，不能覆盖期间新增或被改写的其他说明。
    synchronized void exchange(List<Note> from,List<Note> to)throws IOException{
        exchange(from,to,null);
    }
    synchronized void exchange(List<Note> from,List<Note> to,List<Note> order)throws IOException{
        exchange(from,to,order,null,null);
    }
    synchronized void exchange(List<Note> from,List<Note> to,List<Note> order,Embedded forget,Embedded remember)throws IOException{
        var refs=new ArrayList<>(embedded);
        if(forget!=null&&!refs.remove(forget))throw new IOException("说明位置已改变");
        if(remember!=null&&!refs.contains(remember))refs.add(remember);
        if(refs.size()>2000)throw new IOException("已记录的说明位置过多");
        var next=new ArrayList<>(current);
        int at=next.size();
        for(var n:from){
            int index=next.indexOf(n);
            if(index<0)throw new IOException("说明已变化，请重新选择");
            at=Math.min(at,index);
            next.remove(index);
        }
        for(var addition:to){
            Note n=validated(addition);
            if(next.stream().anyMatch(s->s.anchor().path().equals(n.anchor().path())&&
                    s.anchor().digest().equals(n.anchor().digest())))throw new IOException("此处已有说明，已保留原文");
            next.add(at++,n);
        }
        if(next.size()>500)throw new IOException("说明数量已达上限");
        if(order!=null&&order.size()==next.size()&&new HashSet<>(next).equals(new HashSet<>(order)))
            next=new ArrayList<>(order);
        persist(next,refs);
    }
    private void persist(List<Note> next)throws IOException{
        persist(next,embedded);
    }
    private void persist(List<Note> next,List<Embedded> refs)throws IOException{
        String text=G.toJson(new Book(FORMAT,1,next,refs.isEmpty()?null:refs))+"\n";
        if(text.getBytes(StandardCharsets.UTF_8).length>MAX_BYTES)throw new IOException("说明内容过长");
        Path dest=target();
        Files.createDirectories(dest.getParent());
        Path tmp=Files.createTempFile(target().getParent(),"note-",".tmp");
        try{
            Files.writeString(tmp,text);
            if(!Objects.equals(original,read(target())))throw new IOException("project.hab 已在外部修改，请重新打开工程后再保存");
            if(original==null)Files.move(tmp,dest);
            else try{Files.move(tmp,dest,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
            catch(AtomicMoveNotSupportedException e){Files.move(tmp,dest,StandardCopyOption.REPLACE_EXISTING);}
            current=List.copyOf(next);embedded=List.copyOf(refs);original=text;
        }finally{Files.deleteIfExists(tmp);}
    }

    // Force a unique digest search even if the old line still matches a duplicate.
    static List<Note> locate(List<Note> book,String path,String content){
        if(content.length()>ProjectFiles.MAX_CHARS)return List.of();
        SourceIndex index=new SourceIndex(content);
        List<Note> found=new ArrayList<>();
        for(Note n:book){
            var a=n.anchor();
            if(!a.path().equals(path))continue;
            var result=index.resolve(a,true);
            if(result.link()!=null)found.add(n.at(result.link()));
        }
        return List.copyOf(found);
    }
}
