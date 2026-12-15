package habitat;

import com.google.gson.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Only the isolated, expressly enabled integration harness uses this wire. No automatic retries. */
final class StudioChannel extends Session.Channel {
    final Session.Wire wire;
    final Budget budget;
    static final Gson gson=new Gson();
    static final class Budget {
        final Path base;
        int turns;
        boolean started;
        String thread;
        Budget(Path base){this.base=base;}
        synchronized void permit(String method,String id,int phase)throws IOException{
            switch(method){
                case "thread/start"->{
                    if(started||phase!=0)throw new IOException("creation cap");
                    Files.createFile(base.resolve("thread.once"));
                    started=true;
                }
                case "turn/start"->{
                    if(!started||!Session.validId(id)||turns>=2||turns!=phase||thread!=null&&!thread.equals(id))
                        throw new IOException("turn cap or wrong binding");
                    Files.createFile(base.resolve("turn-"+(turns+1)+".once"));
                    thread=id;turns++;
                }
                case "thread/name/set","turn/interrupt"->{
                    if(thread==null||!thread.equals(id))throw new IOException("wrong thread");
                }
                case "initialize","initialized"->{}
                default->throw new IOException("No additional requests are authorized");
            }
        }
    }
    static StudioChannel open(Path base,String project)throws Exception{
        if(!Boolean.getBoolean("habitatLiveCodex")||Boolean.getBoolean("habitatOffline")||
            !base.getFileName().toString().equals("studio-110-live")||!Files.isRegularFile(base.resolve("authorized.once")))
            throw new IOException("no integration authorization");
        Files.createFile(base.resolve("wire.once"));
        return new StudioChannel(base,new Session.Wire(MapWindow.executable(),project));
    }
    private StudioChannel(Path base,Session.Wire wire){super(wire.dir);this.wire=wire;budget=new Budget(base);}
    @Override boolean alive(){return wire.alive();}
    @Override void destroy(){wire.destroy();}
    @Override synchronized void send(Object data)throws IOException{
        var obj=gson.toJsonTree(data).getAsJsonObject();
        if(obj.has("method")){
            var method=obj.get("method").getAsString();
            var params=obj.getAsJsonObject("params");
            budget.permit(method,params.has("threadId")?params.get("threadId").getAsString():"",Studio.phase);
            if(method.equals("turn/start")||method.equals("thread/start"))Studio.log("Authorized "+method+" / "+budget.turns);
        }
        wire.send(data);
    }
    static boolean permitted(JsonObject p,int phase){
        try{
            String name=p.get("tool").getAsString();
            if(name.equals("show_plan")||name.equals("ask_decision"))return true;
            var c=IdeTool.Call.parse(IdeTool.args(name,p.getAsJsonObject("arguments")));
            if(Set.of("map","files","read","search","check","verify").contains(c.action()))return true;
            if(!Set.of("note","edit","append").contains(c.action()))return false;
            return phase==0?Set.of("example-luma/app.py","example-luma/images/loader.py","example-luma/test_loader.py").contains(c.file()):
                Set.of("src/IdeTool.java","tests/PairTest.java").contains(c.file());
        }catch(Exception e){return false;}
    }
    @Override JsonObject receive()throws IOException{
        while(true){
            var message=wire.receive();
            if(message.has("id")&&message.has("method")&&"item/tool/call".equals(message.get("method").getAsString())&&
                    !permitted(message.getAsJsonObject("params"),Studio.phase)){
                wire.send(Map.of("id",message.get("id"),"result",Map.of("success",false,"errorMessage","Outside this isolated task. Only edit the relevant existing implementation and existing tests.")));
            }else return message;
        }
    }
}
