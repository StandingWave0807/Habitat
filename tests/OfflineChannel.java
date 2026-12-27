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
    final BlockingQueue<JsonObject> replies=new LinkedBlockingQueue<>();
    final List<String> prompts=new CopyOnWriteArrayList<>();
    final List<String> rules=new CopyOnWriteArrayList<>();
    final Gson gson=new Gson();
    final AtomicInteger starts=new AtomicInteger(),resumes=new AtomicInteger();
    volatile boolean closed;
    final List<JsonObject> turnParams=new CopyOnWriteArrayList<>();
    final List<String> catalogCalls=new CopyOnWriteArrayList<>();
    boolean olderCli,wrongProvider,reroute,repeatCursor;
    java.util.function.Consumer<String> structuredReply;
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
    OfflineChannel(){
        super(Path.of("offline"));
        if(!Boolean.getBoolean("habitatOffline")||Boolean.getBoolean("habitatLiveCodex"))throw new AssertionError("offline only");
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
    volatile boolean occupied;
    final java.util.List<String> responses=new CopyOnWriteArrayList<>();
    void toolRequest(String name,Object args){
        int i=++callId;
        add(of("id",i,"method","item/tool/call","params",of("threadId",ID,"turnId",turn,
            "callId","fixture-"+i,"tool",name,"arguments",args)));
    }
    synchronized void send(Object data)throws IOException{
        var m=gson.toJsonTree(data).getAsJsonObject();
        if(m.has("result")){
            var res=m.getAsJsonObject("result");
            if(res.get("success").getAsBoolean())throw new AssertionError("obsolete tool was executed");
            responses.add(res.getAsJsonArray("contentItems").get(0).getAsJsonObject().get("text").getAsString());
            return;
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
                if(p.has("dynamicTools")||!"read-only".equals(p.get("sandbox").getAsString()))
                    throw new AssertionError("unexpected tools or workspace permissions");
                if(op.endsWith("start"))starts.incrementAndGet();else resumes.incrementAndGet();
                if(occupied){
                    add(of("id",id,"error",of("message","thread "+ID+" already has an active writer")));
                    return;
                }
                var provider=wrongProvider?"other":p.has("modelProvider")?p.get("modelProvider").getAsString():"openai";
                reply(id,of("thread",of("id",ID,"name","本地测试"),"modelProvider",provider,"model","fixture","reasoningEffort","medium"));
            }
            case "turn/interrupt"->{
                reply(id,of());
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
                if(p.has("outputSchema")){
                    if(structuredReply==null)throw new IOException("unexpected documentation request");
                    var expected=policy.contains("MODE: WRITE.")?GuidePacket.rewriteSchema():GuidePacket.schema();
                    if(!expected.equals(p.get("outputSchema")))throw new IOException("incorrect response contract");
                    structuredReply.accept(message);return;
                }
                if(reroute)add(of("method","model/rerouted","params",of("threadId",ID,"turnId",turn,"toModel","fixture-fallback")));
                delta("offline answer");end("completed");
            }
            default->throw new IOException("unexpected operation "+op);
        }
    }
}
