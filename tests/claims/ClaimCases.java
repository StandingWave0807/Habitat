package habitat;

import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import static habitat.GuidePacket.*;

// Runs against the built plugin in a disposable directory. No IDE or model.
final class ClaimCases {
    public static void main(String[] args)throws Exception{
        var cases=JsonParser.parseString(Files.readString(Path.of(args[0]))).getAsJsonArray();
        var gson=new Gson();
        for(var row:cases){
            var item=row.getAsJsonObject();
            String path=item.get("path").getAsString(),text=item.get("code").getAsString();
            var source=new Source(path,1,text);
            var states=new StringJoiner("\t").add(path);
            for(var sentence:item.getAsJsonArray("claims")){
                var note=Map.of("source",1,"first",1,"last",source.rows().size(),"line",item.get("line").getAsInt(),
                        "text",sentence.getAsString(),"steps",item.get("steps"));
                var reply=parse(gson.toJson(Map.of("notes",List.of(note))),List.of(source));
                if(reply.notes().isEmpty()){states.add("blocked");continue;}
                var folder=Files.createTempDirectory(Path.of(args[1]),"jb-");
                var book=new ProjectNotes(folder);
                if(book.mergeGenerated(reply.notes(),null,true).saved()!=1)throw new AssertionError(path);
                var reopened=new ProjectNotes(folder);
                reopened.load();
                var found=ProjectNotes.locate(reopened.all(),path,text);
                if(found.size()!=1||!found.getFirst().text().equals(sentence.getAsString()))
                    throw new AssertionError("Lost note after reload: "+path);
                var review=ProjectNotes.review(reopened.all(),path,found,text);
                states.add(review.count()>0?"advised":"accepted");
            }
            System.out.println(states);
        }
    }
}
