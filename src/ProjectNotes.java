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
    static final int MAX_NOTES=500;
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
            if(logic==null||logic.size()>5)throw new IllegalArgumentException(Lang.t("说明最多包含 5 条补充内容"));
            logic=logic.stream().map(ProjectNotes::clean).toList();
            checkComment(comment);
            evidence=checked(evidence,logic,250001);
        }
    }
    record Note(Anchor anchor,String text,List<String> logic,Comment comment,String generated,Alternate translation,List<Integer> evidence,NoteTrail trail){
        Note(Anchor a,String t,List<String> l,Comment c,String g,Alternate other,List<Integer> refs){
            this(a,t,l,c,g,other,refs,null);
        }
        Note{
            int rows=anchor==null?0:anchor.last()-anchor.first()+1;
            evidence=checked(evidence,logic,rows);
            trail=NoteTrail.valid(trail,rows);
            if(translation!=null&&translation.evidence()!=null&&checked(translation.evidence(),translation.logic(),rows)==null)
                translation=new Alternate(translation.text(),translation.logic(),translation.comment());
        }
        Note(Anchor a,String t,List<String> l,Comment c,String g,Alternate other){this(a,t,l,c,g,other,null);}
        Note cited(List<Integer> refs){return new Note(anchor,text,logic,comment,generated,translation,refs,trail);}
        Note tracked(List<String> rows,int start){
            var next=NoteTrail.capture(anchor.path(),rows,anchor.first()-start,anchor.last()-start);
            return new Note(anchor,text,logic,comment,generated,translation,evidence,next);
        }
        Note confirmed(){
            return new Note(anchor,text,logic,comment,null,translation,evidence,trail);
        }
        int lineFor(int i){return evidence==null||i<0||i>=evidence.size()?-1:anchor.first()+evidence.get(i)-1;}
        Note(Anchor a,String t,List<String> l,Comment c,String g){this(a,t,l,c,g,null);}
        Note(Anchor a,String t,List<String> l,Comment c){this(a,t,l,c,null);}
        boolean automatic(){return translation==null&&comment==null&&GuidePolicy.signature(text,logic).equals(generated);}
        Note(Anchor anchor,String text,List<String> logic){this(anchor,text,logic,null);}
        Note at(Anchor a){
            boolean same=anchor.digest().equals(a.digest());
            var other=same||translation==null?translation:new Alternate(translation.text(),translation.logic(),translation.comment());
            return new Note(a,text,logic,comment,generated,other,same?evidence:null,same?trail:null);
        }
        Note withTranslation(Alternate other){return new Note(anchor,text,logic,comment,null,other,evidence,trail);}
        Note view(boolean code){
            if(!code||translation==null)return this;
            return new Note(anchor,translation.text,translation.logic,translation.comment,null,new Alternate(text,logic,comment,evidence),translation.evidence(),trail);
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
            if(note.evidence()!=null){
                var cited=new ArrayList<Jump>();
                for(int i=0;i<note.logic().size();i++){
                    int line=note.lineFor(i+1);
                    cited.add(new Jump(note.logic().get(i),"evidence",new Anchor(note.anchor().path(),line,line,""),-1));
                }
                return List.copyOf(cited);
            }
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
        Note reference(Note intro){
            if(!notes.isEmpty())return notes.getFirst();
            return parent==null?intro:null;
        }
        String caption(){
            if(notes.isEmpty())return source.title();
            var n=notes.getFirst();
            if(!n.anchor().label().isBlank())return n.anchor().label();
            return n.text();
        }
        // 维护者从实际行为进入代码，语法树只提供位置，不贡献可见文字。
        List<Jump> reading(Note owner,boolean hidePlan){
            return hidePlan?List.of():guide(owner);
        }
        // Keep navigation separate from the numbered evidence. An implementation is not a step.
        List<Jump> destinations(Note owner){
            return steps.stream().filter(j->j.target()!=null&&!owner.anchor().path().equals(j.target().path())&&
                    !testPath(j.target().path())&&!j.target().digest().isBlank()).distinct().limit(3).toList();
        }
        List<Anchor> tests=List.of();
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
    // 源码只展示选中的版本。用注释和代码的双重摘要找回另一版。
    record Embedded(String path,String commentHash,String codeHash,int rows,boolean inline,Alternate companion,Boolean literal){
        Embedded(String path,String commentHash,String codeHash,int rows,boolean inline){
            this(path,commentHash,codeHash,rows,inline,null,null);
        }
        Embedded {
            if(path==null||!ProjectFiles.accepted(path)||rows<1||rows>100001||
                    commentHash==null||!commentHash.matches("[0-9a-f]{64}")||
                    codeHash==null||!codeHash.matches("[0-9a-f]{64}"))throw new IllegalArgumentException(Lang.t("无效的说明位置"));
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
        if(source.isBlank())return null;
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
        return doc==null?null:new Note(at,doc,List.of());
    }
    static String clean(String s){
        if(s==null||s.isBlank()||s.length()>180||s.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException(Lang.t("说明应为 1 至 180 字的单行文字"));
        return s.strip();
    }
    private static void checkComment(Comment comment){
        if(comment!=null&&(comment.raw()==null||comment.raw().length()>8192||comment.raw().isBlank()||
                comment.raw().codePoints().anyMatch(c->Character.isISOControl(c)&&c!='\n'&&c!='\t')))
            throw new IllegalArgumentException(Lang.t("无效的注释内容"));
    }
    static Note validated(Note n){
        Anchor a=n.anchor();
        if(!ProjectFiles.accepted(a.path())||a.first()<1||a.last()<a.first()||a.last()>250001||
                !a.digest().matches("[0-9a-f]{64}")||n.logic().size()>5)
            throw new IllegalArgumentException(Lang.t("无效的注释锚点"));
        String label=a.label().isBlank()?"":clean(a.label());
        var comment=n.comment();
        checkComment(comment);
        return new Note(new Anchor(a.path(),a.first(),a.last(),a.digest(),label),body(n.text()),
                n.logic().stream().map(ProjectNotes::clean).toList(),comment,n.translation()==null?n.generated():null,n.translation(),n.evidence(),n.trail());
    }
    static String body(String body){
        if(body==null||body.isBlank()||body.length()>2400||body.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException(Lang.t("说明应为 1 至 2400 字的单行文字"));
        return body.strip();
    }
    private Path target()throws IOException{return sidecar("project.hab");}
    private Path sidecar(String name)throws IOException{
        Path dir=root.resolve(".habitat"), f=dir.resolve(name);
        for(Path x:List.of(dir,f)){
            if(Files.notExists(x,NOFOLLOW_LINKS))continue;
            var a=Files.readAttributes(x,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(a.isSymbolicLink()||a.isOther()||(x.equals(f)?!a.isRegularFile():!a.isDirectory())||
                !x.toRealPath().startsWith(root.toRealPath()))throw new IOException(Lang.t("不安全的 .hab 路径"));
        }
        return f;
    }
    private static String read(Path f)throws IOException{
        if(Files.notExists(f,NOFOLLOW_LINKS))return null;
        if(Files.size(f)>MAX_BYTES)throw new IOException(Lang.t("说明文件过大"));
        return Files.readString(f);
    }
    // Legacy hints are optional and are read only when the user opens review.
    Map<String,NoteTrail> recovery(){
        try{
            String data=read(sidecar("recovery.local.json"));
            if(data==null)return Map.of();
            var source=G.fromJson(data,Recovery.class);
            if(source==null||!"habitat.recovery".equals(source.format)||source.version!=1||
                    source.items==null||source.items.size()>MAX_NOTES)return Map.of();
            return source.items;
        }catch(IOException|RuntimeException|StackOverflowError ignored){return Map.of();}
    }
    private record Recovery(String format,int version,Map<String,NoteTrail> items){}
    synchronized void load()throws IOException{
        String raw=read(target());
        if(Objects.equals(original,raw))return;
        try{
            var book=raw==null?new Book(FORMAT,1,List.of(),null):G.fromJson(raw,Book.class);
            if(!FORMAT.equals(book.format())||book.version()!=1||book.notes().size()>MAX_NOTES)
                throw new IllegalArgumentException();
            if(book.embedded()!=null&&book.embedded().size()>2000)throw new IllegalArgumentException();
            var refs=book.embedded()==null?List.<Embedded>of():List.copyOf(book.embedded());
            current=book.notes().stream().map(ProjectNotes::validated).toList();
            embedded=refs;
            original=raw;
        }catch(RuntimeException invalid){throw new IOException(Lang.t("无法读取 project.hab，已保留原文件"));}
    }
    synchronized void requireUnchanged()throws IOException{
        if(!Objects.equals(original,read(target())))throw new IOException(Lang.EN?
            "The project notes changed. Review the scope again.":"工程说明已在外部修改，请重新核对范围。");
    }
    boolean protectedAt(Anchor a,String previous){
        for(var n:current)if(n.anchor().path().equals(a.path())&&!n.automatic()&&
                (n.anchor().digest().equals(a.digest())||n.anchor().digest().equals(previous)||
                 n.anchor().first()==a.first()&&n.anchor().last()==a.last()))return true;
        return false;
    }
    synchronized void generated(Note n,String previous)throws IOException{
        if(protectedAt(n.anchor(),previous))throw new IOException(Lang.t("保留已有人工说明"));
        mergeGenerated(List.of(n),previous,false);
    }
    // One compare-and-replace per packet. Backfill is additive. Edits may refresh machine-owned
    // entries, but may not strip richer evidence, a translated reading or an imported comment.
    record Merged(int saved,int kept,int noRoom){}
    synchronized Merged mergeGenerated(List<Note> notes,String previous,boolean fillOnly)throws IOException{
        return commit(preview(notes,previous,fillOnly,false));
    }
    synchronized Merged mergeEdit(List<Note> notes,String previous,Set<Note> replaced)throws IOException{
        return commit(preview(notes,previous,false,false,replaced));
    }
    private Merged commit(Preview preview)throws IOException{
        if(preview.result.saved()>0)persist(preview.next);
        return preview.result;
    }
    record Preview(List<Note> next,Merged result){}
    // A branch may still match byte for byte after a rewrite removes its surrounding
    // condition. Resolve ownership against the old file, never against the new lines.
    static Set<Note> replaced(List<Note> book,String path,int first,int last,String before){
        var candidates=book.stream().filter(n->n.automatic()&&n.anchor().path().equals(path)&&
            n.anchor().last()-n.anchor().first()<=last-first).toList();
        var resolved=before==null?null:new SourceIndex(before).resolveAll(candidates.stream().map(Note::anchor).toList());
        var result=new HashSet<Note>();
        for(var note:candidates){
            var a=resolved==null?note.anchor():resolved.get(note.anchor()).link();
            if(a!=null&&a.first()>=first&&a.last()<=last)result.add(note);
        }
        return Set.copyOf(result);
    }
    synchronized Preview preview(List<Note> notes,String previous,boolean fillOnly,boolean revision)throws IOException{
        // Digest-only callers can identify a complete saved block, but cannot infer
        // its former extent from the (possibly shorter) incoming block.
        if(!fillOnly&&previous!=null&&!notes.isEmpty()&&
                notes.stream().allMatch(n->n.anchor().path().equals(notes.getFirst().anchor().path()))){
            String path=notes.getFirst().anchor().path();
            for(var old:current){
                var a=old.anchor();
                if(!a.path().equals(path)||!a.digest().equals(previous))continue;
                if(notes.stream().anyMatch(n->n.anchor().digest().equals(previous)))break;
                if(revision&&notes.stream().anyMatch(n->n.anchor().first()==a.first()))
                    return preview(notes,previous,false,true,replaced(current,path,a.first(),a.last(),null));
                if(old.automatic())return preview(notes,previous,false,revision,Set.of(old));
                break;
            }
        }
        return preview(notes,previous,fillOnly,revision,Set.of());
    }
    synchronized Preview preview(List<Note> notes,String previous,boolean fillOnly,boolean revision,Set<Note> replaced)throws IOException{
        var next=new ArrayList<>(current);
        // Remove the old generation once, before capacity checks. A later sibling
        // must never remove an entry just added by this packet.
        if(!fillOnly&&!replaced.isEmpty()&&!notes.isEmpty()){
            String path=notes.getFirst().anchor().path();
            if(notes.stream().allMatch(n->n.anchor().path().equals(path)))
                next.removeIf(n->n.anchor().path().equals(path)&&replaced.contains(n)&&n.automatic());
        }
        int saved=0,noRoom=0;
        for(var entry:notes){
            var n=validated(entry);
            String issue=GuidePolicy.issue(n.text(),n.logic());
            if(issue!=null)throw new IOException(issue);
            Anchor a=n.anchor();
            String oldHash=fillOnly?null:previous;
            // An explicit revision may add a new digest alongside a preserved manual version.
            // A note with the same digest stays protected regardless of position.
            if(!revision&&protectedAt(a,oldHash))continue;
            Note same=matching(next,a);
            if(same!=null&&(fillOnly||!same.automatic()||n.logic().isEmpty()&&!same.logic().isEmpty()||
                    n.evidence()==null&&same.evidence()!=null))continue;
            var labelSource=same!=null?same:matching(replaced,a);
            if(labelSource!=null&&!labelSource.anchor().label().isBlank())
                a=new Anchor(a.path(),a.first(),a.last(),a.digest(),labelSource.anchor().label());
            Note value=new Note(a,n.text(),n.logic(),null,GuidePolicy.signature(n.text(),n.logic()),null,n.evidence(),n.trail());
            if(value.equals(same))continue;
            if(same!=null)next.remove(same);
            if(next.size()>=MAX_NOTES){
                if(fillOnly){noRoom++;continue;}
                throw new IOException(Lang.t("说明数量已达上限"));
            }
            next.add(value);saved++;
        }
        return new Preview(saved==0?current:List.copyOf(next),new Merged(saved,notes.size()-saved-noRoom,noRoom));
    }
    private static Note matching(Collection<Note> notes,Anchor a){
        for(var old:notes)if(old.anchor().path().equals(a.path())&&old.anchor().digest().equals(a.digest()))return old;
        return null;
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
        if(next.size()>=MAX_NOTES)throw new IOException(Lang.t("说明数量已达上限"));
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
        if(forget!=null&&!refs.remove(forget))throw new IOException(Lang.t("说明位置已改变"));
        if(remember!=null&&!refs.contains(remember))refs.add(remember);
        if(refs.size()>2000)throw new IOException(Lang.t("已记录的说明位置过多"));
        var next=new ArrayList<>(current);
        int at=next.size();
        for(var n:from){
            int index=next.indexOf(n);
            if(index<0)throw new IOException(Lang.t("说明已变化，请重新选择"));
            at=Math.min(at,index);
            next.remove(index);
        }
        for(var addition:to){
            Note n=validated(addition);
            if(next.stream().anyMatch(s->s.anchor().path().equals(n.anchor().path())&&
                    s.anchor().digest().equals(n.anchor().digest())))throw new IOException(Lang.t("此处已有说明，已保留原文"));
            next.add(at++,n);
        }
        if(next.size()>MAX_NOTES)throw new IOException(Lang.t("说明数量已达上限"));
        if(order!=null&&order.size()==next.size()&&new HashSet<>(next).equals(new HashSet<>(order)))
            next=new ArrayList<>(order);
        persist(next,refs);
    }
    private void persist(List<Note> next)throws IOException{
        persist(next,embedded);
    }
    private void persist(List<Note> next,List<Embedded> refs)throws IOException{
        String text=G.toJson(new Book(FORMAT,1,next,refs.isEmpty()?null:refs))+"\n";
        if(text.getBytes(StandardCharsets.UTF_8).length>MAX_BYTES)throw new IOException(Lang.t("说明内容过长"));
        Path dest=target();
        Files.createDirectories(dest.getParent());
        Path tmp=Files.createTempFile(target().getParent(),"note-",".tmp");
        try{
            Files.writeString(tmp,text);
            if(!Objects.equals(original,read(target())))throw new IOException(Lang.t("project.hab 已在外部修改，请重新打开工程后再保存"));
            if(original==null)Files.move(tmp,dest);
            else try{Files.move(tmp,dest,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
            catch(AtomicMoveNotSupportedException e){Files.move(tmp,dest,StandardCopyOption.REPLACE_EXISTING);}
            current=List.copyOf(next);embedded=List.copyOf(refs);original=text;
        }finally{Files.deleteIfExists(tmp);}
    }

    // Force a unique digest search even if the old line still matches a duplicate.
    // Presentation only. A child may still match after its enclosing condition
    // disappeared. Never copy the warning into the book, editor or exported comments.
    record Review(int missing,Set<String> changed,Map<String,String> checks,Map<String,Integer> conditions){
        static final Review EMPTY=new Review(0,Set.of(),Map.of(),Map.of());
        int count(){return missing+changed.size()+checks.size();}
        String prefix(Note note){
            String id=note.anchor().digest();
            if(changed.contains(id))return Lang.EN?"Review · ":"待复核 · ";
            if(checks.containsKey(id))return checks.get(id)+" ";
            return "";
        }
        Review withCalls(Map<Anchor,Set<String>> calls,java.util.function.Predicate<Anchor> stillMatches){
            if(calls.isEmpty())return this;
            var messages=new HashMap<>(checks);
            for(var entry:calls.entrySet()){
                Anchor a=entry.getKey();
                if(stillMatches.test(a))continue;
                String file=a.path().substring(a.path().lastIndexOf('/')+1);
                for(String id:entry.getValue())if(!changed.contains(id))
                    messages.putIfAbsent(id,(Lang.EN?"Review link · ":"核对关联 · ")+file+" ·");
            }
            return new Review(missing,changed,Map.copyOf(messages),conditions);
        }
    }
    // A related test belongs to the same recorded feature. A match is not a test result.
    static List<Anchor> relatedTests(AtlasData atlas,Anchor focus,Collection<Note> located){
        if(atlas==null||focus==null)return List.of();
        var sources=new HashSet<String>();
        for(var n:located){
            var a=n.anchor();
            if(focus.path().equals(a.path())&&a.first()<=focus.first()&&a.last()>=focus.last()&&!a.digest().isEmpty())
                sources.add(a.digest());
        }
        if(!sources.contains(focus.digest()))return List.of();
        var tests=new LinkedHashMap<String,Anchor>();
        for(var node:atlas.nodes){
            if(node.note||node.state==0||node.anchors.stream().noneMatch(
                    a->focus.path().equals(a.path())&&sources.contains(a.digest())))continue;
            for(var a:node.anchors){
                if(focus.path().equals(a.path())||!testPath(a.path())||!ProjectFiles.accepted(a.path())||
                        !a.digest().matches("[a-f0-9]{64}"))continue;
                tests.putIfAbsent(a.path()+"#"+a.digest(),a);
                if(tests.size()==8)return List.copyOf(tests.values());
            }
        }
        return List.copyOf(tests.values());
    }
    // Only an explicit call from a located note to a recorded primary source.
    // The graph is optional. Do not infer ownership from a name or traverse it.
    static Map<Anchor,Set<String>> directCalls(AtlasData atlas,String file,List<Note> located){
        if(atlas==null||located.isEmpty())return Map.of();
        var ids=new HashSet<String>();
        for(var n:located)if(n.anchor().path().equals(file))ids.add(n.anchor().digest());
        var local=new HashMap<String,Set<String>>();
        var targets=new HashMap<String,Anchor>();
        for(var node:atlas.nodes)if(!node.note&&node.state!=0&&!node.anchors.isEmpty()){
            targets.put(node.id,node.anchors.getFirst());
            for(var a:node.anchors)if(file.equals(a.path())&&ids.contains(a.digest()))
                local.computeIfAbsent(node.id,k->new HashSet<>()).add(a.digest());
        }
        var result=new LinkedHashMap<Anchor,Set<String>>();
        for(var edge:atlas.edges){
            if(edge.inferred()||!"call".equals(edge.relation())||!local.containsKey(edge.from()))continue;
            var a=targets.get(edge.to());
            if(a==null||a.digest().isEmpty()||file.equals(a.path())||!ProjectFiles.accepted(a.path()))continue;
            if(result.size()>=4&&!result.containsKey(a))continue;
            result.computeIfAbsent(a,k->new HashSet<>()).addAll(local.get(edge.from()));
        }
        return result;
    }
    private static boolean inside(Anchor child,Anchor outer){
        return child!=null&&outer!=null&&child.first()>outer.first()&&child.last()<=outer.last();
    }
    static Review review(List<Note> book,String path,List<Note> located,String content){
        var local=book.stream().filter(n->n.anchor().path().equals(path)).toList();
        if(local.isEmpty())return Review.EMPTY;
        var now=new HashMap<String,Anchor>();
        for(var n:located)now.put(n.anchor().digest(),n.anchor());
        var automatic=local.stream().filter(Note::automatic).map(Note::anchor).toList();
        var changed=new HashSet<String>();
        for(var child:automatic){
            var current=now.get(child.digest());
            if(current==null)continue;
            for(var outer:automatic){
                if(inside(child,outer)!=inside(current,now.get(outer.digest()))){
                    changed.add(child.digest());break;
                }
            }
        }
        var conditions=new HashMap<String,Integer>();
        var checks=new HashMap<String,String>();
        var rows=List.of(content.replace("\r\n","\n").replace('\r','\n').split("\n",-1));
        for(var note:located){
            var a=note.anchor();
            if(a.last()>rows.size()||changed.contains(a.digest()))continue;
            if(note.trail()!=null&&note.trail().guard()!=null&&
                    !note.trail().guard().equals(NoteTrail.control(path,rows,a.first()-1))){
                // Only the header can be acknowledged. A lost parent still requires review.
                conditions.put(a.digest(),NoteTrail.controlLine(path,rows,a.first()-1));
                changed.add(a.digest());continue;
            }
            if(!note.automatic()&&note.translation()==null)continue;
            var block=rows.subList(a.first()-1,a.last());
            for(int side=0;side<(note.translation()==null?1:2);side++){
                Note view=note.view(side==1);
                if(view.evidence()==null)continue;
                for(int i=0;i<view.evidence().size();i++){
                    String text=i==0?view.text():view.logic().get(i-1);
                    int at=view.evidence().get(i)-1;
                    String hint=GuideEvidence.conflict(text,path,block,at);
                    if(hint==null)hint=GuideEvidence.caution(text,path,block,at);
                    if(hint!=null){checks.put(a.digest(),"L"+view.lineFor(i)+" · "+GuideEvidence.message(hint));break;}
                }
                if(checks.containsKey(a.digest()))break;
            }
        }

        return new Review(local.size()-located.size(),Set.copyOf(changed),Map.copyOf(checks),Map.copyOf(conditions));
    }
    // Recompute local-only fingerprints against the verified file at commit time.
    // A model may have been given only the lines inside the enclosing branch.
    static List<Note> forSave(List<Note> incoming,String path,String source){
        var located=locate(incoming,path,source);
        if(located.isEmpty())return List.of();
        var rows=List.of(source.replace("\r\n","\n").replace('\r','\n').split("\n",-1));
        return located.stream().map(n->n.tracked(rows,1)).toList();
    }
    static List<Note> locate(List<Note> book,String path,String content){
        if(content.length()>ProjectFiles.MAX_CHARS)return List.of();
        var local=book.stream().filter(n->n.anchor().path().equals(path)).toList();
        var resolved=new SourceIndex(content).resolveAll(local.stream().map(Note::anchor).toList());
        List<Note> found=new ArrayList<>();
        for(Note n:local){
            var result=resolved.get(n.anchor());
            if(result.link()!=null)found.add(n.at(result.link()));
        }
        return List.copyOf(found);
    }
}
