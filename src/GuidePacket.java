package habitat;

import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;
import static habitat.AtlasData.*;
import static habitat.ProjectNotes.Note;

/** One authoring contract for completed edits and a read-only pass over existing code. */
final class GuidePacket {
    private GuidePacket(){}
    private static final JsonObject CONTRACT=contract();
    private static JsonObject contract(){
        try(var in=GuidePacket.class.getResourceAsStream("/META-INF/habitat-writing.json")){
            if(in==null)throw new IOException("Missing Habitat writing contract");
            return JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8)).getAsJsonObject();
        }catch(IOException e){throw new ExceptionInInitializerError(e);}
    }
    static int limit(String key){return CONTRACT.getAsJsonObject("limits").get(key).getAsInt();}
    private static String locale(){return Lang.EN?"en":"zh";}
    static String style(){return CONTRACT.getAsJsonObject("style").get(locale()).getAsString();}
    static boolean informal(String text){
        String lower=text.toLowerCase(Locale.ROOT);
        for(var term:CONTRACT.getAsJsonObject("informal").getAsJsonArray(locale()))
            if(lower.contains(term.getAsString()))return true;
        return false;
    }
    static JsonObject schema(){return CONTRACT.getAsJsonObject("schema").deepCopy();}
    static JsonObject rewriteSchema(){
        var result=schema();
        var str=new JsonObject();str.addProperty("type","string");
        result.getAsJsonObject("properties").add("replacement",str);
        result.getAsJsonArray("required").add("replacement");
        return result;
    }
    static String standard(){
        var out=new StringBuilder(style()).append('\n');
        for(var v:CONTRACT.getAsJsonArray("instructions"))out.append(v.getAsString()).append('\n');
        out.append("Format and technical style example only. Input 1, one array entry per line:\n")
            .append(CONTRACT.get("exampleSource")).append("\nExample output:\n")
            .append(CONTRACT.getAsJsonObject("examples").get(locale())).append('\n');
        return out.toString();
    }
    record Source(String path,int start,List<String> rows){
        Source(String path,int start,String code){this(path,start,List.of(code.split("\n",-1)));}
        Source {
            rows=List.copyOf(rows);
            if(!ProjectFiles.accepted(path)||start<1||rows.isEmpty()||(long)start+rows.size()-1>250001)
                throw error("Invalid source range","源码范围无效");
        }
        int size(){return rows.stream().mapToInt(s->s.length()+1).sum();}
    }
    static String input(List<Source> sources){
        return input(Lang.EN?"Document the supplied code.":"为以下源码补写维护说明。",sources);
    }
    static String input(String request,List<Source> sources){
        var files=new JsonArray();
        for(var src:sources){
            var file=new JsonObject();
            file.addProperty("source",files.size()+1);
            file.addProperty("path",src.path());
            var rows=new JsonArray();
            for(var row:src.rows())rows.add((rows.size()+1)+" "+row);
            file.add("lines",rows);files.add(file);
        }
        return request+"\n"+files;
    }
    record Result(List<Note> notes,List<String> issues){
        Result{notes=List.copyOf(notes);issues=List.copyOf(issues);}
        String firstIssue(){return issues.isEmpty()?null:issues.getFirst();}
    }
    private static IllegalArgumentException error(String en,String zh){return new IllegalArgumentException(Lang.EN?en:zh);}
    private static IllegalArgumentException format(){return error("Invalid explanation format","说明格式无效");}
    private static JsonObject object(JsonElement value,String... names){
        if(value==null||!value.isJsonObject())throw format();
        var obj=value.getAsJsonObject();
        if(!obj.keySet().equals(Set.of(names)))throw format();
        return obj;
    }
    private static int index(JsonObject obj,String field,int lo,int hi){
        var value=obj.get(field);
        if(!value.isJsonPrimitive()||!value.getAsJsonPrimitive().isNumber()||
                !value.getAsString().matches("[1-9][0-9]{0,5}"))throw format();
        int n=value.getAsInt();
        if(n<lo||n>hi)throw error("Citation outside the supplied block","依据行超出源码范围");
        return n;
    }
    static boolean structured(String note){return note.stripLeading().startsWith("{");}
    static String title(String packet){
        if(!structured(packet))return packet;
        try{
            var obj=object(JsonParser.parseString(packet),"notes");
            return ProjectNotes.clean(obj.getAsJsonArray("notes").get(0).getAsJsonObject().get("text").getAsString());
        }catch(RuntimeException invalid){throw format();}
    }
    private static final Pattern SYMBOL=Pattern.compile("(?<![\\w$])[a-zA-Z_$][\\w$]*(?:\\.[a-zA-Z_$][\\w$]*)*");
    private static final Pattern MARKUP=Pattern.compile("^(?:L\\s*\\d+\\b|#{1,6}\\s|[-*•]\\s|[①-⑨]|\\d+[、)]\\s*)|[★☆]|<<<");
    private static String sentence(JsonObject item,Source src,int first,int last,List<Integer> evidence){
        var value=item.get("text");
        if(!value.isJsonPrimitive()||!value.getAsJsonPrimitive().isString())throw format();
        String text=ProjectNotes.clean(value.getAsString());
        int line=index(item,"line",first,last);
        var scope=src.rows.subList(first-1,last);
        String issue=GuidePolicy.scopedIssue(text,src.path,scope,line-first,
                GuidePolicy.returnCondition(src.path,scope,line-first,text));
        if(issue!=null)throw new IllegalArgumentException(src.path+" L"+(src.start+line-1)+" · "+issue);
        if(MARKUP.matcher(text).find()||text.indexOf(96)>=0||
                text.codePoints().anyMatch(c->Character.getType(c)==Character.FORMAT||c==0x2028||c==0x2029))
            throw error("Use plain reference prose","请使用单行技术说明，省略标记和编号");
        var names=SYMBOL.matcher(text);
        while(names.find()){
            String name=names.group();
            if(!name.contains("_")&&!name.contains(".")&&!(names.end()<text.length()&&text.charAt(names.end())=='('))continue;
            if(name.length()==1||name.matches("(?i)e\\.g|i\\.e"))continue;
            var token=Pattern.compile("(?<![\\w$])"+Pattern.quote(name)+"(?![\\w$])");
            if(src.rows.subList(first-1,last).stream().noneMatch(r->token.matcher(r).find()))
                throw error("Identifier absent from the cited block","依据范围内未找到该标识符");
        }
        evidence.add(line-first+1);
        return text;
    }
    static boolean nontrivial(String block){
        return block.lines().filter(GuidePolicy::codeLine).limit(5).count()>=5&&BRANCH.matcher(block).find();
    }
    // Nested notes alone cannot stand in for an explanation of a substantial edit.
    static String editIssue(Result result,String block){
        if(result.firstIssue()!=null)return result.firstIssue();
        if(result.notes.isEmpty())return Lang.EN?"No supported statements":"未提供可核对的说明";
        if(nontrivial(block)&&result.notes.stream().noneMatch(n->n.logic().size()>=2))
            return Lang.EN?"Missing branch outcomes for the edit":"改写范围缺少关键分支的条件和结果";
        return null;
    }
    record Revision(String replacement,List<Note> notes){}
    static Revision revision(String json,String path,int first,String prefix,String suffix){
        if(json.length()>160000)throw format();
        JsonObject object;
        try{object=object(JsonParser.parseString(json),"replacement","notes");}
        catch(RuntimeException invalid){throw format();}
        var value=object.remove("replacement");
        if(!value.isJsonPrimitive()||!value.getAsJsonPrimitive().isString())throw format();
        String code=value.getAsString().replace("\r\n","\n").replace('\r','\n').replaceFirst("\n\\z","");
        if(code.isBlank()||code.length()>100000||code.indexOf(0)>=0||code.startsWith("\uFEFF")||
            code.contains("<<<CODE>>>")||code.contains("<<<END>>>")||code.contains("<<<GUIDE>>>")||
            code.stripLeading().startsWith("\u0060\u0060\u0060")||prefix.length()+code.length()+suffix.length()>ProjectFiles.MAX_CHARS)
            throw format();
        var result=parse(object.toString(),List.of(new Source(path,first,code)));
        String issue=editIssue(result,code);
        if(issue!=null)throw new IllegalArgumentException(issue);
        var verified=ProjectNotes.forSave(result.notes,path,prefix+code+suffix);
        if(verified.size()!=result.notes.size())throw error("Ambiguous source range","说明范围无法唯一定位");
        return new Revision(code,verified);
    }
    private static final Pattern BRANCH=Pattern.compile("(?m)^\\h*(?:if|elif|when|switch|case|for|while|try|except|catch|match)\\b");
    private static Note read(JsonElement entry,List<Source> sources){
        var n=object(entry,"source","first","last","line","text","steps");
        var src=sources.get(index(n,"source",1,sources.size())-1);
        int first=index(n,"first",1,src.rows.size()),last=index(n,"last",first,src.rows.size());
        if(!GuidePolicy.codeLine(src.rows.get(first-1))||src.rows.get(last-1).isBlank())
            throw error("Anchor the note to the implementation","请将说明关联到实际实现");
        var refs=new ArrayList<Integer>();
        String title=sentence(n,src,first,last,refs);
        var steps=new ArrayList<String>();
        if(!n.get("steps").isJsonArray()||n.getAsJsonArray("steps").size()>limit("maxSteps"))throw format();
        for(var step:n.getAsJsonArray("steps"))steps.add(sentence(object(step,"line","text"),src,first,last,refs));
        String code=String.join("\n",src.rows.subList(first-1,last));
        if(nontrivial(code)&&(steps.size()<2||new HashSet<>(refs.subList(1,refs.size())).size()<2))
            throw error("Cite distinct branch outcomes","复杂分支需分别说明至少两种结果");
        String issue=GuidePolicy.issue(title,steps);
        if(issue!=null)throw new IllegalArgumentException(issue);
        var at=new Anchor(src.path,src.start+first-1,src.start+last-1,digest(code));
        return new Note(at,title,List.copyOf(steps)).cited(refs).tracked(src.rows,src.start);
    }
    static boolean crosses(Anchor a,Anchor b){
        if(!a.path().equals(b.path()))return false;
        if(a.digest().equals(b.digest())||a.first()==b.first())return true;
        return a.first()<b.first()?b.first()<=a.last()&&a.last()<b.last():a.first()<=b.last()&&b.last()<a.last();
    }
    static Result parse(String json,List<Source> sources){
        JsonArray items;
        try{
            if(json.length()>128000)throw format();
            items=object(JsonParser.parseString(json),"notes").getAsJsonArray("notes");
            if(items.size()>limit("maxNotes"))throw format();
        }catch(RuntimeException malformed){throw format();}
        var notes=new ArrayList<Note>();var issues=new ArrayList<String>();
        for(var item:items){
            try{
                var n=read(item,sources);
                if(notes.stream().anyMatch(old->crosses(old.anchor(),n.anchor())||
                        old.anchor().path().equals(n.anchor().path())&&old.text().equals(n.text())))
                    throw error("Duplicate or overlapping explanation","说明重复或范围交叉");
                notes.add(n);
            }catch(IllegalArgumentException invalid){issues.add(invalid.getMessage());}
        }
        return new Result(notes,issues);
    }
}
