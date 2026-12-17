package habitat;

import java.io.IOException;
import java.util.*;
import static habitat.IdentityTest.*;

public final class ModelsTest {
    public static void main(String[] args)throws Exception{
        var a=new OfflineChannel(true);var b=new OfflineChannel(true);
        var channels=new ArrayDeque<>(List.of(a,b));
        try(var session=new Session(channels::remove,null,"Test")){
            var list=session.catalog("");
            check(a.catalogCalls.size()==4&&session.id()==null&&a.starts.get()==0&&a.resumes.get()==0&&a.prompts.isEmpty(),"catalog started work");
            check(list.models().size()==2&&list.find("private")==null&&!list.toString().contains("PRIVATE_FIXTURE"),"leaked metadata");
            check(list.find("fixture-pro").efforts().equals(List.of("medium","high")),"lost effort");
            try{list.choose("fixture-pro","low");throw new AssertionError("invalid effort");}catch(IllegalArgumentException ok){}
            var choice=list.choose("fixture-pro","high");
            session.restorePreference(choice.save());
            check(choice.equals(session.choice()),"project preference");
            session.run(Map.of(),"one",false,EVENTS);
            var first=a.turnParams.getFirst();
            check(first.get("model").getAsString().equals("fixture-pro")&&first.get("effort").getAsString().equals("high")
                    &&!a.prompts.getFirst().contains("fixture-pro"),"model override must be a parameter");
            session.prefer(session.catalog("openai").choose("fixture","low"));
            a.reroute=true;
            session.run(Map.of(),"two",false,EVENTS);
            check(a.starts.get()==1&&a.resumes.get()==0&&a.prompts.size()==2&&a.turnParams.getLast().get("effort").getAsString().equals("low")
                    &&session.routedModel().equals("fixture-fallback"),"same thread switch or reroute lost");
            var local=session.catalog("local");
            session.prefer(local.choose("lab/test:7b",""));
            check(session.needsResume()&&!a.closed&&b.resumes.get()==0,"picker changed the binding");
            check(session.resumeOnly()&&a.closed&&b.resumes.get()==1&&b.starts.get()==0&&b.turnParams.isEmpty(),"resume unexpectedly sent a message");
            session.run(Map.of(),"three",false,EVENTS);
            check(!b.turnParams.getFirst().has("effort")&&session.routedModel().isBlank()&&
                    b.turnParams.getFirst().get("model").getAsString().equals("lab/test:7b"),"manual provider");
            session.prefer(Models.INHERIT);session.run(Map.of(),"four",false,EVENTS);
            check(!b.turnParams.getLast().has("model")&&!b.turnParams.getLast().has("effort"),"reset");
        }
        var old=new OfflineChannel(false);old.olderCli=true;
        try(var s=new Session(()->old,OfflineChannel.ID,"Legacy")){
            var available=s.catalog("");
            check(available.models().size()==2&&s.needsResume()&&old.resumes.get()==0,"older CLI catalog acquired writer");
            s.restorePreference("bad preference");
            try{s.run(Map.of(),"blocked",false,EVENTS);throw new AssertionError("silent fallback");}catch(IOException ok){}
            check(old.turnParams.isEmpty(),"unexpected turn");
        }
        var wrong=new OfflineChannel(true);wrong.wrongProvider=true;
        try(var s=new Session(()->wrong,OfflineChannel.ID,"Mismatch")){
            s.prefer(new Models.Choice("local","lab/model",""));
            try{s.run(Map.of(),"must not be sent",false,EVENTS);throw new AssertionError("provider mismatch");}catch(IOException ok){}
            check(wrong.turnParams.isEmpty()&&wrong.starts.get()==0&&OfflineChannel.ID.equals(s.id()),"provider mismatch changed target");
        }
        var repeated=new OfflineChannel(false);repeated.repeatCursor=true;
        try(var s=new Session(()->repeated,null,"Paging")){
            try{s.catalog("");throw new AssertionError("cursor loop");}catch(IOException ok){}
            check(repeated.starts.get()==0&&repeated.catalogCalls.size()==4,"unbounded paging");
        }
        System.out.println("Model catalog, preferences, same thread, reroute and provider checks PASS.");
    }
}
