package habitat;

import com.google.gson.*;
import com.google.gson.annotations.JsonAdapter;
import java.util.*;
import java.util.regex.Pattern;
import static habitat.AtlasData.*;

/**
 * Optional v1 metadata. A pin is a line offset plus a digest, never source.
 * Pins only suggest a selection in the review UI. They are never used by the
 * locator, writer, replacement logic or automatic navigation.
 */
@JsonAdapter(NoteTrail.Reader.class)
record NoteTrail(String guard,List<Pin> pins) {
    /** Optional metadata must not make an otherwise readable v1 book fail. */
    static final class Reader implements JsonDeserializer<NoteTrail> {
        @Override public NoteTrail deserialize(JsonElement value,java.lang.reflect.Type type,JsonDeserializationContext context){
            try{
                var object=value.getAsJsonObject();
                var guard=object.get("guard");
                var data=object.getAsJsonArray("pins");
                if(data==null||data.size()>MAX)return null;
                var pins=new ArrayList<Pin>();
                for(var item:data){
                    var pin=item.getAsJsonObject();
                    var offset=pin.getAsJsonPrimitive("offset");
                    if(offset==null||!offset.isNumber()||!offset.getAsString().matches("-?[0-9]{1,6}"))return null;
                    pins.add(new Pin(offset.getAsInt(),string(pin.get("hash"))));
                }
                return valid(new NoteTrail(guard==null||guard.isJsonNull()?null:string(guard),pins),250001);
            }catch(RuntimeException ignored){return null;}
        }
        private static String string(JsonElement value){
            if(value==null||!value.isJsonPrimitive()||!value.getAsJsonPrimitive().isString())
                throw new IllegalArgumentException("Expected text");
            return value.getAsString();
        }
    }
    record Pin(int offset,String hash){}
    record Range(int first,int last){}
    static final int MAX=8;
    private static final Pattern HASH=Pattern.compile("[a-f0-9]{64}");
    private static final Pattern CONTROL=Pattern.compile("^(?:}\\s*)?(?:if|elif|else|except|catch|finally|for|while|try|with|switch|match|case|synchronized)\\b");
    static NoteTrail valid(NoteTrail trail,int length){
        if(trail==null||trail.pins==null||trail.pins.size()>MAX||
                trail.guard!=null&&!HASH.matcher(trail.guard).matches())return null;
        int prev=-3;
        for(var pin:trail.pins){
            if(pin==null||pin.offset<=prev||pin.offset>length+1||pin.hash==null||!HASH.matcher(pin.hash).matches())return null;
            prev=pin.offset;
        }
        return new NoteTrail(trail.guard,List.copyOf(trail.pins));
    }
    private static boolean useful(String s){
        return s.length()>=5&&s.length()<=512&&s.chars().anyMatch(Character::isLetterOrDigit)
            &&!s.startsWith("//")&&!s.startsWith("#")&&!s.startsWith("/*")&&!s.startsWith("*");
    }
    private static String lineHash(String path,String line){return digest(path+"\n"+line);}
    // The nearest indented control line is a reason to review, not a proof of scope.
    static String control(String path,List<String> rows,int start){
        int line=controlLine(path,rows,start);
        return line<0?null:lineHash(path,line==0?"":rows.get(line-1).strip());
    }
    // Positive means a one-based header, zero means no visible header, -1 is unsupported.
    static int controlLine(String path,List<String> rows,int start){
        if(start<0||start>=rows.size()||!path.endsWith(".py")&&!path.endsWith(".java"))return -1;
        String current=rows.get(start);
        int depth=current.length()-current.stripLeading().length();
        for(int i=start-1;i>=Math.max(0,start-48)&&depth>0;i--){
            String raw=rows.get(i),row=raw.strip();
            if(row.isBlank()||row.startsWith("#")||row.startsWith("//"))continue;
            int indent=raw.length()-raw.stripLeading().length();
            if(indent>=depth)continue;
            if(row.length()>512||!CONTROL.matcher(row).find())break;
            return i+1;
        }
        // An indented block with no visible guard may later acquire one.
        return depth>0?0:-1;
    }

    static NoteTrail capture(String path,List<String> rows,int first,int last){
        if(first<0||last<first||last>=rows.size())return null;
        String guard=control(path,rows,first);
        var offsets=new ArrayList<Integer>();
        for(int i=Math.max(0,first-2);i<=Math.min(rows.size()-1,last+2);i++)
            if(useful(rows.get(i).strip()))offsets.add(i);
        int count=Math.min(MAX,offsets.size());
        if(count<2&&guard==null)return null;
        var pins=new ArrayList<Pin>();
        for(int i=0;i<count;i++){
            int at=offsets.get((int)((long)i*(offsets.size()-1)/Math.max(1,count-1)));
            pins.add(new Pin(at-first,lineHash(path,rows.get(at).strip())));
        }
        return new NoteTrail(guard,List.copyOf(pins));
    }
    static final class Candidates {
        private final List<String> rows;
        private final Map<String,Integer> lines=new HashMap<>();
        Candidates(String file,List<String> rows){
            this.rows=rows;
            // Discard the entire table if a unique line could have a duplicate outside it.
            if(rows.size()>50_000)return;
            for(int i=0;i<rows.size();i++){
                String text=rows.get(i).strip();
                if(useful(text))lines.merge(lineHash(file,text),i+1,(a,b)->0);
            }
        }
        Range suggest(NoteTrail trail,Anchor a){
            int span=a.last()-a.first();
            if(valid(trail,span+1)==null)return null;
            int count=0,inner=0,start=0,end=0,previous=0,head=0,tail=0;
            for(var pin:trail.pins){
                int row=lines.getOrDefault(pin.hash,0);
                if(row==0)continue;
                if(row<=previous)return null;
                if(pin.offset>=0&&pin.offset<=span)inner++;
                if(count++==0){start=row-pin.offset;head=pin.offset;}
                previous=row;end=row+(span-pin.offset);tail=pin.offset;
            }
            // Neighbours flanking a removed multi-line body cannot vouch for it.
            int edge=Math.min(4,span/3);
            if(count<2||count*2<trail.pins.size()||span>=3&&inner<2||span==0&&start!=end||
                    head>edge||tail<span-edge||start<1||end<start||end>rows.size()
                    ||Math.abs(end-start-span)>Math.max(5,span/2)
                    ||rows.get(start-1).codePoints().noneMatch(Character::isLetterOrDigit)
                    ||rows.get(end-1).isBlank())return null;
            return new Range(start,end);
        }
    }
}
