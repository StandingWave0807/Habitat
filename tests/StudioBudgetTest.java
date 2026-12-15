package habitat;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.*;

public final class StudioBudgetTest {
    static void deny(StudioChannel.Budget budget,String op,String id,int phase)throws IOException{
        try{budget.permit(op,id,phase);throw new AssertionError("allowed "+op);}
        catch(IOException expected){}
    }
    public static void main(String[] args)throws Exception{
        if(!Boolean.getBoolean("habitatOffline"))throw new AssertionError();
        Path dir=Files.createTempDirectory("habitat-count-");
        try{
            String id=OfflineChannel.ID;
            var b=new StudioChannel.Budget(dir);
            deny(b,"turn/start",id,0);
            b.permit("thread/start","",0);
            deny(b,"thread/start","",0);
            deny(new StudioChannel.Budget(dir),"thread/start","",0);
            b.permit("turn/start",id,0);
            deny(b,"turn/start",id,0);
            deny(b,"turn/start","00000000-0000-4000-8000-000000000101",1);
            deny(b,"turn/steer",id,0);
            b.permit("turn/start",id,1);
            deny(b,"turn/start",id,2);
            deny(b,"thread/resume",id,1);
            var tool=JsonParser.parseString("""
               {"tool":"habitat_ide","arguments":{"action":"edit","file":"src/IdeTool.java"}}
               """).getAsJsonObject();
            if(StudioChannel.permitted(tool,0)||!StudioChannel.permitted(tool,1))throw new AssertionError("wrong task");
            System.out.println("Acceptance budget OK: one thread, no duplicate prompts across restarts or phase changes.");
        }finally{
            for(String n:new String[]{"turn-1.once","turn-2.once","thread.once"})Files.deleteIfExists(dir.resolve(n));
            Files.deleteIfExists(dir);
        }
    }
}
