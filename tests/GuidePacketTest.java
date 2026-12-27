package habitat;

import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import static habitat.AtlasData.*;
import static habitat.GuidePacket.*;
import static habitat.ProjectNotes.Note;

public final class GuidePacketTest {
    static final JsonObject DATA=readContract();
    static JsonObject readContract(){
        try{return JsonParser.parseString(Files.readString(Path.of("src/META-INF/habitat-writing.json"))).getAsJsonObject();}
        catch(Exception bad){throw new AssertionError(bad);}
    }
    static String source(){
        var lines=new ArrayList<String>();DATA.getAsJsonArray("exampleSource").forEach(s->lines.add(s.getAsString()));
        return String.join("\n",lines);
    }
    static String example(){return DATA.getAsJsonObject("examples").get(Lang.EN?"en":"zh").toString();}
    static void check(boolean b,Object why){if(!b)throw new AssertionError(why);}
    static void reject(String json){
        try{
            var r=parse(json,List.of(new Source("loader.py",10,source())));
            check(!r.issues().isEmpty(),"accepted "+json);
        }catch(IllegalArgumentException ok){}
    }
    private static void checkEvidence(JsonObject item,String code,String text,String expected){
        var src=new Source(item.get("path").getAsString(),11,code);
        int line=item.get("line").getAsInt();
        var steps=new JsonArray();
        if(item.has("steps"))for(var value:item.getAsJsonArray("steps")){
            var fields=value.getAsJsonArray();
            steps.add(G.toJsonTree(Map.of("line",fields.get(0),"text",fields.get(Lang.EN?2:1))));
        }
        var packet=Map.of("notes",List.of(Map.of("source",1,"first",1,"last",src.rows().size(),
            "line",line,"text",text,"steps",steps)));
        var result=parse(G.toJson(packet),List.of(src));
        if(expected==null)check(result.notes().size()==1&&result.issues().isEmpty(),text+" "+result.issues());
        else {
            String detail=src.path()+" L"+(10+line)+" · "+GuideEvidence.message(expected);
            check(result.notes().isEmpty()&&result.issues().equals(List.of(detail)),text+" "+result);
        }
    }
    static void contract(){
        try{
            for(var entry:JsonParser.parseString(Files.readString(Path.of("tests/guide-review.json"))).getAsJsonArray()){
                var item=entry.getAsJsonObject();
                var choices=item.getAsJsonArray(Lang.EN?"en":"zh");
                String code=item.get("code").getAsString(),path=item.get("path").getAsString();
                int at=item.get("line").getAsInt();
                for(int i=0;i<choices.size();i++){
                    String text=choices.get(i).getAsString();
                    checkEvidence(item,code,text,null);
                    String hint=i<choices.size()-1?"L"+at+" · "+GuideEvidence.message(item.get("check").getAsString()):"";
                    var result=new GuideDraft.Result(text,List.of(),List.of(at));
                    check(result.review(path,code,1).equals(hint),"review hint "+text);
                    var a=new Anchor(path,1,code.lines().toList().size(),digest(code));
                    var generated=new Note(a,text,List.of(),null,GuidePolicy.signature(text,List.of())).cited(List.of(at));
                    var local=List.of(generated);
                    var r=ProjectNotes.review(local,path,local,code);
                    check(r.checks().getOrDefault(a.digest(),"").equals(hint),"inlay hint "+text);
                    var manual=List.of(new Note(a,text,List.of()).cited(List.of(at)));
                    check(ProjectNotes.review(manual,path,manual,code).count()==0,"manual wording flagged");
                }
            }
            var contrasts=JsonParser.parseString(Files.readString(Path.of("tests/guide-evidence.json"))).getAsJsonArray();
            for(var entry:contrasts){
                var item=entry.getAsJsonObject();
                var pair=item.getAsJsonArray(Lang.EN?"en":"zh");
                String code=item.get("code").getAsString(),claim=pair.get(1).getAsString();
                checkEvidence(item,code,pair.get(0).getAsString(),null);
                checkEvidence(item,code,claim,item.get("issue").getAsString());
                if(item.has("counter"))checkEvidence(item,item.get("counter").getAsString(),claim,null);
            }
            var cases=JsonParser.parseString(Files.readString(Path.of("tests/guide-claims.json"))).getAsJsonArray();
            for(var entry:cases){
                var item=entry.getAsJsonObject();
                String code=item.get("code").getAsString();
                var source=List.of(new Source(item.has("path")?item.get("path").getAsString():"claim.py",1,code));
                var pair=item.getAsJsonArray(Lang.EN?"en":"zh");
                for(int i=0;i<2;i++){
                    String text=pair.get(i).getAsString();
                    var test=Map.of("notes",List.of(Map.of("source",1,"first",1,"last",source.getFirst().rows().size(),
                        "line",item.get("line").getAsInt(),"text",text,"steps",List.of())));
                    var checked=parse(G.toJson(test),source);
                    check(checked.notes().size()==1-i&&checked.issues().size()==i,text+" "+checked);
                }
            }
        }catch(java.io.IOException failure){throw new AssertionError(failure);}
        var input=List.of(new Source("loader.py",10,source()));
        var result=parse(example(),input);
        check(result.notes().size()==3&&result.issues().isEmpty(),result);
        var main=result.notes().getFirst();
        check(main.anchor().first()==10&&main.anchor().last()==17&&main.lineFor(0)==11&&main.lineFor(3)==16,main);
        var frame=new ProjectNotes.Frame(new ProjectNotes.Section(10,17,0,"load_image","definition"));
        check(frame.guide(main).getFirst().target().first()==13,"step jumps to its cited line");
        check(main.at(new Anchor("loader.py",15,22,main.anchor().digest())).lineFor(1)==18,"evidence moves with code");
        check(GuidePacket.standard().contains(example()),"writing standard without example");
        check(GuideDraft.RULES.contains(style()),"draft lost reference style");
        var obj=JsonParser.parseString(example()).getAsJsonObject();
        var head=obj.getAsJsonArray("notes").get(0).getAsJsonObject();
        String previous=head.get("text").getAsString();
        for(String bad:Lang.EN?List.of("Now you can grab the result!","Here we check it.","The call to invented_method() returns a value."):
               List.of("这里拿到缓存就直接返回啦。","这一步我们把数据放进去。","读取完就行了。","先来看看缓存。","错误时调用 invented_method()。","① 读取缓存并返回数据。")){
            head.addProperty("text",bad);reject(obj.toString());
        }
        head.addProperty("text",previous);
        head.addProperty("line",9);reject(obj.toString());head.addProperty("line",2);
        head.addProperty("source",7);reject(obj.toString());head.addProperty("source",1);
        head.addProperty("file","../outside.py");reject(obj.toString());head.remove("file");
        head.add("steps",new JsonArray());reject(obj.toString());
        reject("plain string");reject("{\"notes\":null}");reject("{\"notes\":[null]}");
        check(GuidePolicy.evidenceIssue(Lang.EN?"If cached is None, return cached.":"cached 为 None 时返回缓存。","if cached is not None:")!=null,"inverted None");
        check(GuidePolicy.evidenceIssue(Lang.EN?"If cached is None, download the image.":"cached 为 None 时，转入下载流程。","if cached is not None:")==null,"valid fallback");
        check(!GuidePolicy.codeLine("\"\"\"Read value\"\"\""),"docstring citation");
        var guarded=JsonParser.parseString(example()).getAsJsonObject();
        var firstStep=guarded.getAsJsonArray("notes").get(0).getAsJsonObject().getAsJsonArray("steps").get(0).getAsJsonObject();
        firstStep.addProperty("line",5);
        firstStep.addProperty("text",Lang.EN?"When cached is None, return cached.":"cached 为 None 时，返回缓存。");
        reject(guarded.toString());
        var edit=JsonParser.parseString(example()).getAsJsonObject();
        edit.addProperty("replacement",source());
        var revision=GuidePacket.revision(edit.toString(),"loader.py",2,"# header\n","\n");
        check(revision.notes().size()==3&&revision.notes().getFirst().lineFor(1)==5,"revision coordinates");
        edit.getAsJsonArray("notes").remove(0);
        try{GuidePacket.revision(edit.toString(),"loader.py",1,"","");throw new AssertionError("missing main explanation");}
        catch(IllegalArgumentException expected){}
        check(GuidePolicy.languageIssue(Lang.EN?"The operation basically works.":"失败后，您可以运行备用路径。")!=null,"formal prose");
        if(!Lang.EN)check(GuidePolicy.evidenceIssue("force_refresh 为真时读取缓存。","if not force_refresh:")!=null,"inverted flag");
        var partial=JsonParser.parseString(example()).getAsJsonObject();
        partial.getAsJsonArray("notes").get(2).getAsJsonObject().addProperty("line",1);
        var filtered=parse(partial.toString(),input);
        check(filtered.notes().size()==2&&filtered.issues().size()==1,"valid siblings lost");
        String message=example();
        for(int i=0;i<=message.length();i++){
            var stream=new GuidePass.Response(()->{},()->false);
            stream.text("intermediate commentary");stream.newItem();
            stream.text(message.substring(0,i));stream.text(message.substring(i));
            check(stream.message.toString().equals(message),"split response "+i);
            stream.finalItem(message);
            check(stream.message.toString().equals(message),"duplicate response "+i);
        }
        var broken=new GuidePass.Response(()->{},()->false);
        try{broken.text("x".repeat(128001));throw new AssertionError("unbounded reply");}
        catch(IllegalArgumentException ok){}
    }
    static void revisionScope(Path root)throws Exception{
        String path="refresh.py";
        var pair=JsonParser.parseString(Files.readString(Path.of("tests/guide-revisions.json"))).getAsJsonObject().getAsJsonArray("responses");
        var v1=revision(pair.get(0).toString(),path,1,"","\n");
        var v2=revision(pair.get(1).toString(),path,2,"# moved\n","\nend()");
        var book=new ProjectNotes(root);book.load();
        book.mergeGenerated(v1.notes(),null,true);
        var parent=book.all().getFirst();var branch=book.all().getLast();
        String old="# moved\n"+v1.replacement()+"\nend()";
        check(ProjectNotes.review(book.all(),path,ProjectNotes.locate(book.all(),path,old),old).count()==0,
            "moving the whole method changed context");
        var detached=ProjectNotes.locate(book.all(),path,v2.replacement());
        var review=ProjectNotes.review(book.all(),path,detached,v2.replacement());
        check(detached.size()==1&&review.missing()==1&&review.conditions().isEmpty()&&review.changed().equals(Set.of(branch.anchor().digest())),
            "old context still treated as current "+review);
        check(detached.getFirst().text().equals(branch.text()),"review prefix entered the saved note");
        var adjacent=new Note(new Anchor(path,13,13,digest("end()")),"保存后关闭当前会话。",List.of());
        var other=branch.at(new Anchor("other.py",11,12,branch.anchor().digest()));
        book.mergeGenerated(List.of(adjacent,other),null,true);
        var before=book.all();
        var scope=ProjectNotes.replaced(before,path,2,13,old);
        check(scope.equals(Set.of(parent,branch)),"pre-edit relocalization "+scope);
        check(parent.anchor().digest().equals(AtlasData.digest(v1.replacement())),"pre-edit source changed");
        check(ProjectNotes.replaced(before,path,12,12,old).isEmpty(),"partial branch removed");
        check(ProjectNotes.replaced(before,path,12,13,old).equals(Set.of(branch)),"selection leaked to parent");
        check(ProjectNotes.replaced(before,path,2,13,old+"\n"+v1.replacement()).isEmpty(),"ambiguous range");
        check(ProjectNotes.replaced(List.of(branch),path,2,13,old).equals(Set.of(branch)),"orphan without parent");
        var merged=book.preview(v2.notes(),null,false,true,scope);
        check(merged.result().saved()==2&&merged.next().size()==4,"nested merge failed");
        check(merged.next().containsAll(before.subList(2,4)),"touched adjacent line or other file");
        check(merged.next().stream().noneMatch(scope::contains),"stale parent or child");
        var fill=book.preview(v2.notes(),null,true,false,scope);
        check(fill.next().containsAll(before)&&book.all().equals(before),"backfill or preview changed existing book");
        check(book.preview(List.of(),null,false,true,scope).next().equals(before),"empty revision deleted notes");
        check(book.preview(List.of(other),null,false,true,scope).next().containsAll(before),"edit leaked to a different file");
        var manual=new Note(branch.anchor(),"维护者保留的原文。",branch.logic(),null,branch.generated());
        check(ProjectNotes.review(List.of(parent,manual),path,List.of(manual),old).changed().isEmpty(),
            "manual note classified as generated");
        var imported=new Note(branch.anchor(),branch.text(),branch.logic(),new ProjectNotes.Comment("# imported",false),branch.generated());
        var translated=branch.withTranslation(new ProjectNotes.Alternate("保留译文。",List.of(),null));
        for(var protectedNote:List.of(manual,imported,translated,new Note(branch.anchor(),branch.text(),branch.logic()))){
            check(ProjectNotes.replaced(List.of(protectedNote),path,2,13,old).isEmpty(),"protected note marked for removal");
            book.exchange(List.of(branch),List.of(protectedNote));
            var next=book.preview(v2.notes(),null,false,true,scope).next();
            check(next.contains(protectedNote)&&!next.contains(parent),"manual change during generation");
            book.exchange(List.of(protectedNote),List.of(branch));
        }
        var live=book.mergeEdit(v2.notes(),parent.anchor().digest(),scope);
        check(live.saved()==2&&book.all().equals(merged.next()),"live edit and selection diverged");
        var reopened=new ProjectNotes(root);reopened.load();
        check(reopened.all().equals(merged.next()),"old nested note persisted on reopen");
        var visible=ProjectNotes.locate(reopened.all(),path,"# moved\n"+v2.replacement()+"\nend()");
        check(visible.stream().map(n->n.anchor().first()).sorted().toList().equals(List.of(2,7,10)),"wrong anchors "+visible);
        check(visible.stream().allMatch(n->n.lineFor(0)!=8),"stale citation");
    }
    static class Host implements GuidePass.Host{
        boolean stop;int binds,refreshes,progress;
        Set<String> unsaved=Set.of();
        public Set<String> dirty(){return unsaved;}
        public void remember(){binds++;}
        public void refresh(){refreshes++;}
        public boolean stopped(){return stop;}
        public void progress(int index,int total){progress++;}
    }
    static void batch(Path root)throws Exception{
        Files.createDirectories(root.resolve("build"));
        Files.writeString(root.resolve("build/omit.py"),"print('build')");
        Files.writeString(root.resolve("token.py"),"print('sensitive')");
        Files.writeString(root.resolve("dirty.py"),"print('dirty')");
        var dir=Files.createDirectories(root.resolve("src"));
        for(int i=0;i<6;i++)Files.writeString(dir.resolve("loader"+i+".py"),source().replace("\n","\r\n"));
        var book=new ProjectNotes(root);book.load();
        var host=new Host();host.unsaved=Set.of("dirty.py");
        var plan=GuidePass.plan(root,"",book.all(),host.dirty(),host::stopped);
        check(plan.paths().size()==6&&plan.batches().size()==2&&plan.skipped()==1,plan);
        check(Files.notExists(root.resolve(".habitat")),"local review wrote a file");
        var manual=new Note(new Anchor("src/loader0.py",4,5,digest("        if cached is not None:\n            return cached")),"手写说明保留原文哦。",List.of());
        book.put(manual);
        var channel=new OfflineChannel();
        var session=new Session(()->channel,OfflineChannel.ID,"Habitat");
        var report=new GuidePass.Report();
        channel.structuredReply=msg->{
            check(!msg.contains("sensitive")&&!msg.contains("'build'")&&!msg.contains("'dirty'"),"private file sent");
            check(!channel.rules.getLast().contains("loader0.py"),"source in rules");
            check(channel.rules.getLast().contains("Read-only documentation pass"),"mode");
            var request=JsonParser.parseString(msg.substring(msg.indexOf('\n')+1)).getAsJsonArray();
            var entries=new JsonArray();
            for(int i=0;i<request.size();i++){
                for(var n:JsonParser.parseString(example()).getAsJsonObject().getAsJsonArray("notes")){
                    n.getAsJsonObject().addProperty("source",i+1);entries.add(n);
                }
            }
            var body=new JsonObject();body.add("notes",entries);
            if(channel.prompts.size()==1){
                host.unsaved=Set.of("dirty.py","src/loader2.py");
                try{Files.writeString(dir.resolve("loader1.py"),"user_edited = True");}
                catch(Exception e){throw new AssertionError(e);}
                channel.toolRequest("habitat_ide",Map.of("action","files"));
            }
            channel.delta("commentary");
            channel.add(Map.of("method","item/completed","params",Map.of("threadId",OfflineChannel.ID,"turnId",channel.turn,
                    "item",Map.of("type","agentMessage","phase","final_answer","text",body.toString()))));
            channel.end("completed");
        };
        try{
            GuidePass.run(root,plan,book,session,host,report);
            check(report.saved==11&&report.kept==1&&report.changed==2&&report.turns==2,report.summary());
            check(host.binds==1&&host.refreshes==2&&host.progress==2,"thread or write count");
            check(channel.starts.get()==0&&channel.resumes.get()==1&&channel.prompts.size()==2,"reconnect/retry");
            check(channel.responses.stream().anyMatch(r->r.contains("Tools are disabled.")),"tools accepted");
            book.load();check(book.all().size()==12&&book.all().contains(manual),"manual preservation");
            check(book.all().stream().filter(Note::automatic).allMatch(n->n.evidence()!=null),"lost machine evidence");
            check(Files.readString(dir.resolve("loader1.py")).equals("user_edited = True"),"source changed");
            var one=GuidePass.plan(root,"src/loader0.py",book.all(),Set.of(),host::stopped);
            check(one.paths().isEmpty(),"complete file resent");
            var folder=GuidePass.plan(root,"src",book.all(),host.dirty(),host::stopped);
            check(folder.paths().equals(List.of("src/loader1.py")),folder);
            host.stop=true;
            try{GuidePass.run(root,plan,book,session,host,report);throw new AssertionError("cancel ignored");}
            catch(CancellationException ok){}
            host.stop=false;
            channel.structuredReply=msg->{channel.delta("not-json");channel.end("completed");};
            try{GuidePass.run(root,folder,book,session,host,report);throw new AssertionError("invalid model response");}
            catch(IllegalArgumentException expected){}
            check(channel.prompts.size()==3&&book.all().size()==12,"fault retried or sidecar changed");
        }finally{session.close();}
        var first=book.all().stream().filter(Note::automatic).findFirst().orElseThrow();
        Path file=root.resolve(".habitat/project.hab");
        String external=Files.readString(file)+"\n";Files.writeString(file,external);
        try{book.generated(new Note(first.anchor(),"缓存读取通过后跳过下载。",first.logic()).cited(first.evidence()),null);
            throw new AssertionError("external update overwritten");}
        catch(java.io.IOException conflict){check(Files.readString(file).equals(external),"lost external edit");}
    }
    static void capacity(Path root)throws Exception{
        for(int i=0;i<6;i++)Files.writeString(root.resolve("code"+i+".py"),source());
        var book=new ProjectNotes(root);book.load();
        var old=new ArrayList<Note>();
        for(int i=1;i<ProjectNotes.MAX_NOTES;i++)
            old.add(new Note(new Anchor("old.py",i,i,digest("old"+i)),"原说明 "+i,List.of()));
        book.exchange(List.of(),old);
        var host=new Host();
        var plan=GuidePass.plan(root,"",book.all(),Set.of(),host::stopped);
        check(plan.batches().size()==2&&plan.remaining()==1,plan);
        var channel=new OfflineChannel();
        var session=new Session(()->channel,OfflineChannel.ID,"Habitat");
        var report=new GuidePass.Report();
        channel.structuredReply=msg->{channel.delta(example());channel.end("completed");};
        try{
            GuidePass.run(root,plan,book,session,host,report);
            check(report.saved==1&&report.noRoom==2&&report.kept==0&&report.unsent==1&&
                channel.prompts.size()==1&&report.summary().contains("未保存 2 条"),report.summary());
            var restored=new ProjectNotes(root);restored.load();
            check(restored.all().size()==ProjectNotes.MAX_NOTES&&restored.all().containsAll(old),"full book lost old notes");
        }finally{session.close();}
    }
    private static void lifecycle(Path root)throws Exception{
        String file="guard.py",body="    return cached",code="if ready:\n"+body;
        var one=new Anchor(file,2,2,digest(body));
        var selected=new Note(one,"命中缓存时返回已存的记录。",List.of()).cited(List.of(1));
        var book=new ProjectNotes(root);
        book.mergeGenerated(ProjectNotes.forSave(List.of(selected),file,code),null,true);
        var saved=Files.readString(root.resolve(".habitat/project.hab"));
        check(!saved.contains("ready")&&!saved.contains("cached"),"stored source fragments");
        var reopened=new ProjectNotes(root);reopened.load();
        var records=reopened.all();
        for(String source:List.of(code,"\n\n"+code,"if expired:\n"+body,"def lookup():\n"+body,code)){
            var linked=ProjectNotes.locate(records,file,source);
            var status=ProjectNotes.review(records,file,linked,source);
            check(linked.size()==1&&status.missing()==0&&status.count()==(source.endsWith(code)?0:1),"guard "+source);
        }
        String current="\nif active:\n"+body;
        var now=ProjectNotes.locate(records,file,current);
        var flags=ProjectNotes.review(records,file,now,current);
        var pending=ReviewNotes.entries(records,file,current,Map.of(),flags);
        check(pending.size()==1&&pending.getFirst().condition()==2,"review the live guard");
        var adopted=ProjectNotes.forSave(records,file,current);
        check(ProjectNotes.review(adopted,file,adopted,current).count()==0&&adopted.getFirst().automatic()&&
            adopted.getFirst().lineFor(0)==3&&adopted.getFirst().text().equals(selected.text()),"adoption lost evidence");
        check(ProjectNotes.review(adopted,file,ProjectNotes.locate(adopted,file,code),code).count()==1,"guard forgotten");
        var unguarded=ProjectNotes.forSave(List.of(selected),file,"def lookup():\n"+body);
        check(ProjectNotes.review(unguarded,file,unguarded,code).count()==1,"guard added");
        check(Files.readString(root.resolve(".habitat/project.hab")).equals(saved),"review changed book");
        check(reopened.mergeGenerated(unguarded,null,true).saved()==0,"backfill overwrote existing context");
        check(reopened.mergeGenerated(unguarded,null,false).saved()==1,"same-wording update did not refresh context");
        check(reopened.mergeGenerated(unguarded,null,false).saved()==0,"repeat changed context");
        var damaged=JsonParser.parseString(saved).getAsJsonObject();
        damaged.getAsJsonArray("notes").get(0).getAsJsonObject().addProperty("trail","invalid");
        Files.writeString(root.resolve(".habitat/project.hab"),damaged.toString());
        Files.writeString(root.resolve(".habitat/recovery.local.json"),"{ damaged");
        var tolerant=new ProjectNotes(root);tolerant.load();
        check(tolerant.all().getFirst().text().equals(selected.text())&&tolerant.all().getFirst().trail()==null&&
                tolerant.recovery().isEmpty(),"invalid hints hid a valid note");

        String rows="def value(name):\n    existing = read(name)\n    return existing";
        var a=new Anchor(file,1,3,digest(rows),"fetch");
        var note=new Note(a,"从存储读取指定记录。",List.of(),new ProjectNotes.Comment("# raw",false),null,
            new ProjectNotes.Alternate("调用 read(name) 并返回读取结果。",List.of(),null,List.of(2)),List.of(1))
                .tracked(List.of(rows.split("\n")),1);
        String edited=rows.replace("read(name)","read(name.strip())");
        var notes=List.of(note);
        var list=ReviewNotes.entries(notes,file,edited,Map.of(),ProjectNotes.Review.EMPTY);
        check(list.size()==1&&list.getFirst().candidate().equals(new NoteTrail.Range(1,3))&&
            ProjectNotes.locate(notes,file,edited).isEmpty(),"preview published");
        var relocated=GuideDraft.destination(file,edited,new Anchor(file,1,3,digest(edited)),note,notes).confirmed();
        check(!relocated.automatic()&&relocated.anchor().label().equals("fetch")&&relocated.comment().equals(note.comment())&&
            relocated.translation().text().equals(note.translation().text())&&relocated.translation().evidence()==null&&
            relocated.evidence()==null,"relink lost wording or kept old references");
        var duplicates=rows+"\n"+rows;
        list=ReviewNotes.entries(notes,file,duplicates,Map.of(),ProjectNotes.Review.EMPTY);
        check(list.size()==1&&list.getFirst().status()==SourceIndex.Status.MULTIPLE&&list.getFirst().candidate()==null,"ambiguous");
        for(var copy:List.of(rows,duplicates,edited+"\n"+edited)){
            try{
                GuideDraft.destination(file,copy,copy.startsWith(rows)?a:new Anchor(file,1,3,digest(edited)),note,notes);
                throw new AssertionError("allowed restored or duplicate target");
            }catch(IllegalArgumentException expected){}
        }
        var old=new Note(a,note.text(),List.of());
        var key=digest(file+"\n"+a.digest());
        var bad=new NoteTrail(null,List.of(new NoteTrail.Pin(0,"bad")));
        check(ReviewNotes.entries(List.of(old),file,edited,Map.of(key,bad),ProjectNotes.Review.EMPTY)
                .getFirst().candidate()==null,"malformed trail");
        check(ReviewNotes.entries(List.of(old),file,edited,Map.of(key,note.trail()),ProjectNotes.Review.EMPTY)
                .getFirst().candidate()!=null,"legacy hint");
        String sort="return sorted(values)",claim="按降序排列输入值。";
        var anchor=new Anchor(file,1,1,digest(sort));
        var stale=new Note(anchor,claim,List.of(),null,GuidePolicy.signature(claim,List.of())).cited(List.of(1));
        for(var n:List.of(stale,stale.confirmed(),old.at(anchor).withTranslation(
                new ProjectNotes.Alternate(claim,List.of(),null,List.of(1))))){
            var review=ProjectNotes.review(List.of(n),file,List.of(n),sort);
            check(review.checks().size()==(n.automatic()||n.translation()!=null?1:0),"old machine claims "+n);
        }
    }
    public static void main(String[] args)throws Exception{
        contract();
        var root=Files.createTempDirectory("habitat-guides-");
        try{
            lifecycle(Files.createDirectory(root.resolve("lifecycle")));
            revisionScope(Files.createDirectory(root.resolve("revisions")));
            batch(root);
            capacity(Files.createDirectory(root.resolve("capacity")));
        }finally{
            try(var walk=Files.walk(root)){
                for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);
            }
        }
        System.out.println("Writing packets, all stream boundaries, serial project fill, stale/dirty checks, manual preservation and zero retries PASS.");
    }
}
