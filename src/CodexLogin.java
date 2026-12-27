package habitat;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.URI;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import static java.util.Map.of;

/** One user-initiated browser flow. The CLI owns credentials, callback and account storage. */
final class CodexLogin {
    enum Result { CONNECTED, API_KEY, MANAGED, CANCELLED, FAILED, TIMEOUT, BROWSER, UNSUPPORTED, OTHER_WINDOW, MISSING }
    interface Browser { void open(URI url) throws Exception; }
    static final class MissingCli extends IOException {
        MissingCli(){super(Lang.t("无法启动本机 Codex"));}
    }
    private static final AtomicBoolean active=new AtomicBoolean();
    private static final Set<String> HOSTS=Set.of("auth.openai.com","chatgpt.com","auth.chatgpt.com");
    private final AtomicBoolean cancelSent=new AtomicBoolean();
    private volatile String loginId;
    volatile long deadline;
    volatile boolean timedOut;
    static boolean official(URI url){
        return url!=null&&"https".equalsIgnoreCase(url.getScheme())&&url.getRawUserInfo()==null&&
                url.getHost()!=null&&HOSTS.contains(url.getHost().toLowerCase(java.util.Locale.ROOT))&&
                (url.getPort()==-1||url.getPort()==443)&&url.getRawFragment()==null;
    }
    private static String string(JsonObject obj,String key){
        var item=obj==null?null:obj.get(key);
        return item!=null&&item.isJsonPrimitive()&&item.getAsJsonPrimitive().isString()?item.getAsString():"";
    }
    void cancel(Session.Channel w){
        String id=loginId;
        if(id==null||!cancelSent.compareAndSet(false,true))return;
        try{w.send(of("id",-3,"method","account/login/cancel","params",of("loginId",id)));}
        catch(IOException ignored){w.destroy();}
    }
    Result run(Session.Channel w,Browser browser,BooleanSupplier cancelled)throws IOException{
        if(cancelled.getAsBoolean())return Result.CANCELLED;
        var state=Models.status(w);
        if(cancelled.getAsBoolean())return Result.CANCELLED;
        switch(state){
            case CHATGPT: return Result.CONNECTED;
            case KEY: return Result.API_KEY;
            case MANAGED: return Result.MANAGED;
            case UNKNOWN: return Result.UNSUPPORTED;
            case SIGNED_OUT: break;
        }
        if(!active.compareAndSet(false,true))return Result.OTHER_WINDOW;
        try{
            JsonObject data;
            try{data=w.call("account/login/start",of("type","chatgpt"));}
            catch(Session.RpcError ex){return ex.unsupported()?Result.UNSUPPORTED:Result.FAILED;}
            String id=string(data,"loginId");
            if(id.isBlank()||id.length()>256)return Result.FAILED;
            loginId=id;
            if(cancelled.getAsBoolean())return Result.CANCELLED;
            try{
                var uri=URI.create(string(data,"authUrl"));
                if(!"chatgpt".equals(string(data,"type"))||!official(uri))return Result.FAILED;
                deadline=System.nanoTime()+180_000_000_000L;
                browser.open(uri);
            }catch(Exception ignored){return Result.BROWSER;}
            while(!cancelled.getAsBoolean()){
                var msg=w.receive();
                if(cancelled.getAsBoolean())break;
                if(msg.has("id")&&msg.has("method")){w.decline(msg);continue;}
                if(msg.has("id")&&"-3".equals(msg.get("id").getAsString()))break;
                if(!"account/login/completed".equals(string(msg,"method"))||
                        !msg.has("params")||!msg.get("params").isJsonObject())continue;
                var params=msg.getAsJsonObject("params");
                if(!id.equals(string(params,"loginId")))continue;
                loginId=null;
                deadline=0;
                var ok=params.get("success");
                if(ok==null||!ok.isJsonPrimitive()||!ok.getAsJsonPrimitive().isBoolean()||!ok.getAsBoolean())
                    return Result.FAILED;
                return Models.status(w)==Models.Account.CHATGPT?Result.CONNECTED:Result.FAILED;
            }
            return Result.CANCELLED;
        }finally{
            cancel(w);loginId=null;deadline=0;active.set(false);
        }
    }
}
