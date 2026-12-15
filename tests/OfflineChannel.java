package habitat;

import com.google.gson.*;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static java.util.Map.of;

/** Synthetic protocol messages. This transport has no socket, executable or credentials. */
final class OfflineChannel extends Session.Channel {
    static final String ID="00000000-0000-4000-8000-000000000100";
    static final String PLAN="<<<PLAN>>>[{\"id\":2,\"logic\":[\"检查件数\",\"整单只减一次\"]},{\"id\":1,\"logic\":[\"传入购买数量\",\"显示结算金额\"]}]<<<ENDPLAN>>>";
    static final String ONE="<<<PLAN>>>[{\"id\":1,\"logic\":[\"传入购买数量\",\"显示结算金额\"]}]<<<ENDPLAN>>>";
    final BlockingQueue<JsonObject> replies=new LinkedBlockingQueue<>();
    final List<String> prompts=new CopyOnWriteArrayList<>();
    final List<String> rules=new CopyOnWriteArrayList<>();
    final Gson gson=new Gson();
    final AtomicInteger starts=new AtomicInteger(),resumes=new AtomicInteger();
    volatile boolean closed;
    volatile String turn="";
    final String main,price;
    OfflineChannel(boolean javaCase){
        super(Path.of("offline"));
        if(!Boolean.getBoolean("habitatOffline")||Boolean.getBoolean("habitatLiveCodex"))throw new AssertionError("offline only");
        main=javaCase?"        System.out.println(Price.total(5));":"print(total(5))";
        price=javaCase?"        return count * 7 - (count >= 5 ? 2 : 0);":"    return count * 7 - (2 if count >= 5 else 0)";
    }
    void add(Object data){replies.add(gson.toJsonTree(data).getAsJsonObject());}
    boolean alive(){return !closed;}
    void destroy(){closed=true;add(of("closed",true));}
    JsonObject receive()throws IOException{
        try{
            var message=replies.poll(45,TimeUnit.SECONDS);
            if(message==null||closed)throw new IOException("fixture stopped");
            return message;
        }catch(InterruptedException ex){throw new IOException(ex);}
    }
    void delta(String data){add(of("method","item/agentMessage/delta","params",of("threadId",ID,"turnId",turn,"itemId","sample","delta",data)));}
    void end(String status){add(of("method","turn/completed","params",of("threadId",ID,"turn",of("id",turn,"status",status))));}
    void reply(int id,Object result){add(of("id",id,"result",result));}
    int callId=500;
    volatile int received;
    volatile String steering="";
    volatile boolean registered,lateRejected;
    volatile boolean legacyOnly,occupied;
    final java.util.List<String> responses=new CopyOnWriteArrayList<>();
    void toolRequest(String name,Object args){
        if(legacyOnly&&!Set.of("inspect_code","show_plan","ask_decision").contains(name))
            throw new AssertionError("tool was not registered in the old session");
        int i=++callId;
        add(of("id",i,"method","item/tool/call","params",of("threadId",ID,"turnId",turn,
            "callId","fixture-"+i,"tool",name,"arguments",args)));
    }
    void inspect(String file,int first,int last){
        toolRequest("inspect_code",of("file",file,"start",first,"end",last));
    }
    void resource(String item){inspect("@habitat:"+item,1,1);}
    void operation(Object args){resource(gson.toJson(args));}
    void tool(String op,String file,int line,String text,boolean more){
        String intent=switch(file){
            case "example-luma/images/loader.py"->text.contains("if True:")?
                    "模拟故障，点刷新也只读本地副本。":"点刷新会跳过旧副本，下载成功后才覆盖旧图。";
            case "src/IdeTool.java"->text.contains("= \"stop\";")?
                    "模拟故障，普通提问也会被当成叫停。":"只有明确的叫停请求才中断写入。";
            case "Main.java","main.py"->"显示买五件时的实际结算金额。";
            case "Price.java","price.py"->"满五件整单减 2 元，买十件也只减一次。";
            default->"检查五件时的优惠边界。";
        };
        toolRequest("habitat_ide",of("action",op,"file",file,"first",line,"last",line,"text",text,"more",more,
            "note",intent));
    }
    void plan(){toolRequest("show_plan",of("steps",List.of("计算商品原价","├─ 不满五件，保持原价","└─ 达到五件，整单减两元")));}
    synchronized void send(Object data)throws IOException{
        var m=gson.toJsonTree(data).getAsJsonObject();
        if(m.has("result")){
            var res=m.getAsJsonObject("result");
            boolean ok=res.get("success").getAsBoolean();
            if(m.get("id").getAsInt()==-505){lateRejected=!ok;return;}
            responses.add(ok?res.getAsJsonArray("contentItems").get(0).getAsJsonObject().get("text").getAsString():"Error "+res.get("errorMessage").getAsString());
            received=m.get("id").getAsInt();return;
        }
        String op=m.get("method").getAsString();
        if(op.equals("initialized"))return;
        var p=m.getAsJsonObject("params");int id=m.get("id").getAsInt();
        switch(op){
            case "initialize","thread/name/set"->reply(id,of());
            case "thread/start","thread/resume"->{
                if(legacyOnly&&(!op.equals("thread/resume")||p.has("dynamicTools")||
                        !ID.equals(p.get("threadId").getAsString())||
                        p.get("developerInstructions").getAsString().contains(IdeTool.INDEX_CALL)))
                    throw new IOException("incorrect resume");
                if(op.endsWith("start"))registered=p.getAsJsonArray("dynamicTools").toString().contains("habitat_ide");
                if(op.endsWith("start"))starts.incrementAndGet();else resumes.incrementAndGet();
                if(occupied){
                    add(of("id",id,"error",of("message","thread "+ID+" already has an active writer")));
                    return;
                }
                reply(id,of("thread",of("id",ID,"name","本地测试"),"model","fixture","reasoningEffort","medium"));
            }
            case "turn/steer"->{
                if(!p.get("expectedTurnId").getAsString().equals(turn))throw new IOException("stale turn");
                steering=p.getAsJsonArray("input").get(0).getAsJsonObject().get("text").getAsString();
                reply(id,of("turnId",turn));
            }
            case "turn/interrupt"->{
                reply(id,of());
                if(prompts.size()==4)add(of("id",-505,"method","item/tool/call","params",of("threadId",ID,"turnId",turn,
                    "callId","late","tool","habitat_ide","arguments",of("action","append","file",main.startsWith(" ")? "Main.java":"main.py","text","LATE"))));
                end("interrupted");
            }
            case "turn/start"->{
                if(!p.get("threadId").getAsString().equals(ID))throw new IOException("wrong id");
                String message=p.getAsJsonArray("input").get(0).getAsJsonObject().get("text").getAsString();
                var context=p.getAsJsonObject("additionalContext").getAsJsonObject("habitat-mode");
                if(!context.get("kind").getAsString().equals("application"))throw new IOException("missing host scope");
                String policy=context.get("value").getAsString();
                rules.add(policy);
                prompts.add(message);turn="memory-"+prompts.size();reply(id,of("turn",of("id",turn)));
                if(policy.contains("Read-only Habitat guide draft")){
                    String ref=main.startsWith(" ")?"L3 ":"L2 ";
                    delta(ref+"满五件，整单只减两元。买十件也只减一次。\n");
                    delta(ref+"四件照原价收 28 元。\n"+ref+"五件减两元，实付 33 元。");
                    end("completed");return;
                }
                if(policy.contains("MODE: PAIR.")){
                    delta("我会检查计价入口和边界，再核对修改后的语法。");return;
                }
                if(!policy.contains("MODE: FEATURE.")){delta(message.startsWith("买十件")?"只减一次。十件原价 70 元，整单减 2 元，实付 68 元。":"按已选择范围讨论。");end("completed");return;}
                switch(prompts.size()){
                    case 1->{
                        delta(PLAN);delta("<<<CODE:2>>>"+price.substring(0,12));
                        delta(price.substring(12)+"<<<END>>>");delta("<<<CODE:1>>>"+main.substring(0,10));
                    }
                    case 2->{delta(ONE);delta("<<<CODE:1>>>"+main+"<<<END>>><<<DONE>>>");end("completed");}
                    case 3->{delta(ONE+"<<<CODE:1>>>"+main.substring(0,10));}
                    default->throw new IOException("unexpected extra request");
                }
            }
            default->throw new IOException("unexpected operation "+op);
        }
    }
}
