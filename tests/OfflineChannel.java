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
    final List<JsonObject> turnParams=new CopyOnWriteArrayList<>();
    final List<String> catalogCalls=new CopyOnWriteArrayList<>();
    boolean olderCli,wrongProvider,reroute,repeatCursor;
    static Map<String,Object> model(String id,String name,String effort,boolean hidden){
        return of("model",id,"id","opaque-"+id,"displayName",name,"hidden",hidden,"isDefault",id.equals("fixture"),
                "defaultReasoningEffort",effort,"supportedReasoningEfforts",List.of(of("reasoningEffort","medium"),of("reasoningEffort",effort)));
    }
    volatile boolean signedOut;
    volatile int logins,cancels;
    String url="https://auth.openai.com/oauth/authorize?state=not-recorded";
    void completion(String login,boolean success){
        if(success&&login.equals("offline-login"))signedOut=false;
        add(of("method","account/login/completed","params",of("loginId",login,"success",success)));
    }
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
            case "Price.java","price.py"->"满五件后按订单扣减固定金额，数量继续增加不会重复扣减。";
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
            case "account/read"->{
                if(p.size()!=1||p.get("refreshToken").getAsBoolean())throw new AssertionError("proactive login");
                catalogCalls.add(op);
                if(signedOut){
                    var reply=new JsonObject();reply.addProperty("id",id);
                    var value=new JsonObject();value.add("account",JsonNull.INSTANCE);
                    value.addProperty("requiresOpenaiAuth",true);reply.add("result",value);replies.add(reply);
                }else reply(id,of("account",of("type","chatgpt","email","PRIVATE_FIXTURE"),"requiresOpenaiAuth",true));
            }
            case "account/login/start"->{
                if(p.size()!=1||!"chatgpt".equals(p.get("type").getAsString()))throw new AssertionError("unexpected login parameters");
                logins++;reply(id,of("type","chatgpt","loginId","offline-login","authUrl",url));
            }
            case "account/login/cancel"->{
                if(!"offline-login".equals(p.get("loginId").getAsString()))throw new AssertionError("wrong login cancelled");
                cancels++;reply(id,of("status","canceled"));
            }
            case "modelProvider/list"->{
                catalogCalls.add(op);
                if(olderCli){add(of("id",id,"error",of("code",-32601,"message","unsupported")));return;}
                reply(id,of("defaultProviderId","openai","data",List.of(
                    of("id","openai","name","OpenAI"),of("id","local","name","本机服务","baseUrl","http://localhost:9999","settings",of("token","PRIVATE_FIXTURE")))));
            }
            case "model/list"->{
                catalogCalls.add(op);
                if(p.get("includeHidden").getAsBoolean()||p.has("threadId")||p.has("input"))throw new AssertionError("catalog scope");
                if(p.has("modelProvider")&&p.get("modelProvider").getAsString().equals("local")){reply(id,of("data",List.of()));return;}
                if(!p.has("cursor")||repeatCursor)reply(id,of("nextCursor","page2","data",List.of(
                        model("fixture","示例模型","low",false),model("private","不可用","high",true))));
                else reply(id,of("data",List.of(model("fixture-pro","示例模型 Pro","high",false))));
            }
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
                var provider=wrongProvider?"other":p.has("modelProvider")?p.get("modelProvider").getAsString():"openai";
                reply(id,of("thread",of("id",ID,"name","本地测试"),"modelProvider",provider,"model","fixture","reasoningEffort","medium"));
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
                turnParams.add(p.deepCopy());
                if(!p.get("threadId").getAsString().equals(ID))throw new IOException("wrong id");
                String message=p.getAsJsonArray("input").get(0).getAsJsonObject().get("text").getAsString();
                var context=p.getAsJsonObject("additionalContext").getAsJsonObject("habitat-mode");
                if(!context.get("kind").getAsString().equals("application"))throw new IOException("missing host scope");
                String policy=context.get("value").getAsString();
                rules.add(policy);
                prompts.add(message);turn="memory-"+prompts.size();reply(id,of("turn",of("id",turn)));
                if(reroute)add(of("method","model/rerouted","params",of("threadId",ID,"turnId",turn,"toModel","fixture-fallback")));
                if(policy.contains("Read-only Habitat guide draft")){
                    String ref=main.startsWith(" ")?"L3 ":"L2 ";
                    if(message.contains("只补写代码翻译")){
                        delta("[代码翻译]\n"+ref+"计算 count 乘以 7 的结果，若 count >= 5 则减去 2。");
                        end("completed");return;
                    }
                    delta("[Habitat]\n"+ref+"减免按订单生效，达到阈值后不会重复扣减。\n");
                    delta(ref+"数量低于阈值时，金额按单价与数量的乘积计算。\n"+ref+"数量达到 5 时扣减 2，继续增加数量不会增加扣减额。");
                    delta("\n[代码翻译]\n"+ref+"先用 count 乘以 7，得到原价。\n");
                    delta(ref+"当 count >= 5 时减去 2，否则减去 0。\n"+ref+"返回计算后的金额。");
                    end("completed");return;
                }
                if(policy.contains("MODE: WRITE.")){
                    plan();delta("<<<CODE>>>temporary_part");return;
                }
                if(policy.contains("MODE: PAIR.")){
                    delta("我会检查计价入口和边界，再核对修改后的语法。");return;
                }
                if(!policy.contains("MODE: FEATURE.")){
                    if(message.startsWith("现有测试"))delta("表达式只判断是否达到阈值，扣减额不随数量递增。测试应覆盖第二个阈值倍数，才能区分单次减免与按倍数累加。");
                    else if(message.startsWith("缓存测试"))delta("下载异常发生在写入之前。即使这组测试全部通过，也不能据此判断磁盘写入中断后能否保留原文件。");
                    else if(message.equals("继续"))delta("可以在写入部分数据后注入异常，再用普通请求读取同一地址。若读到残缺内容，就说明更新不具备原子性。");
                    else delta("按已选择范围讨论。");
                    end("completed");return;
                }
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
