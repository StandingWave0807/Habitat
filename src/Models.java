package habitat;

import com.google.gson.*;
import java.io.IOException;
import java.util.*;
import static java.util.Map.of;

/** Catalog data is read through the user's CLI. Only three identifiers may enter IDE preferences. */
final class Models {
    static final Choice INHERIT=new Choice("","","");
    record Choice(String provider,String model,String effort){
        Choice{
            if(!token(provider)||!token(model)||!token(effort)||
                    model.isEmpty()&&(!provider.isEmpty()||!effort.isEmpty()))throw new IllegalArgumentException(Lang.t("模型选项无效"));
        }
        boolean inherit(){return model.isEmpty();}
        String save(){return new Gson().toJson(this);}
        static Choice load(String stored){
            if(stored==null||stored.isBlank())return INHERIT;
            try{return Objects.requireNonNull(new Gson().fromJson(stored,Choice.class));}
            catch(RuntimeException ex){throw new IllegalArgumentException(Lang.t("请重新选择模型"));}
        }
        void turn(Map<String,Object> params){
            if(!inherit())params.put("model",model);
            if(!effort.isBlank())params.put("effort",effort);
        }
    }
    record Provider(String id,String name){
        @Override public String toString(){return name;}
        boolean custom(){return !id.isBlank()&&!id.equals("openai");}
    }
    record Model(String id,String name,List<String> efforts,String suggested,boolean recommended){
        @Override public String toString(){return name;}
    }
    record Catalog(String account,List<Provider> providers,Provider selected,List<Model> models){
        Model find(String id){return models.stream().filter(m->m.id.equals(id)).findFirst().orElse(null);}
        Choice choose(String id,String effort){
            var m=find(id);
            if(id.isBlank()||m==null&&!selected.custom()||
                    !effort.isEmpty()&&(m==null||!m.efforts.contains(effort)))
                throw new IllegalArgumentException(Lang.t("请核对模型和推理强度"));
            return new Choice(selected.id,id,effort);
        }
    }
    private static boolean token(String s){
        return s!=null&&s.length()<=160&&!s.contains("://")&&!s.startsWith("sk-")&&s.matches("[a-zA-Z0-9._/+@~:-]*");
    }
    private static String field(JsonObject o,String name){
        var v=o==null?null:o.get(name);
        return v!=null&&v.isJsonPrimitive()&&v.getAsJsonPrimitive().isString()?v.getAsString():"";
    }
    private static String title(JsonObject o,String name,String fallback){
        var s=field(o,name).strip();
        return s.isEmpty()||s.length()>100||s.contains("<")||s.contains(">")||
                s.codePoints().anyMatch(Character::isISOControl)?fallback:s;
    }
    private static JsonArray items(JsonObject obj,String name)throws IOException{
        if(obj==null||!obj.has(name)||!obj.get(name).isJsonArray())throw new IOException(Lang.t("无法读取模型目录"));
        return obj.getAsJsonArray(name);
    }
    enum Account {
        CHATGPT(Lang.t("ChatGPT 已登录")), KEY("API Key"), SIGNED_OUT(Lang.t("未登录")),
        MANAGED(Lang.t("由 Codex 管理")), UNKNOWN(Lang.t("登录状态未知"));
        final String label;
        Account(String label){this.label=label;}
    }
    static Account status(Session.Channel w)throws IOException{
        try{
            var result=w.call("account/read",of("refreshToken",false));
            if(result==null)return Account.UNKNOWN;
            var a=result.get("account");
            if(a==null)return Account.UNKNOWN;
            if(a.isJsonNull()){
                var required=result.get("requiresOpenaiAuth");
                if(required==null||!required.isJsonPrimitive()||!required.getAsJsonPrimitive().isBoolean())return Account.UNKNOWN;
                return required.getAsBoolean()?Account.SIGNED_OUT:Account.MANAGED;
            }
            if(!a.isJsonObject())return Account.UNKNOWN;
            return switch(field(a.getAsJsonObject(),"type")){
                case "chatgpt"->Account.CHATGPT;
                case "apiKey"->Account.KEY;
                case ""->Account.UNKNOWN;
                default->Account.MANAGED;
            };
        }catch(Session.RpcError unsupported){return Account.UNKNOWN;}
    }

    static Catalog read(Session.Channel w,String requested)throws IOException{
        if(!token(requested))throw new IOException(Lang.t("服务标识无效"));
        String account=status(w).label;
        var providers=new LinkedHashMap<String,Provider>();
        String fallback="";
        try{
            var reply=w.call("modelProvider/list",of());
            fallback=field(reply,"defaultProviderId");
            for(var v:items(reply,"data")){
                if(!v.isJsonObject())continue;
                var row=v.getAsJsonObject();String id=field(row,"id");
                if(!id.isBlank()&&token(id))providers.putIfAbsent(id,new Provider(id,title(row,"name",id)));
            }
        }catch(Session.RpcError unsupported){
            if(!unsupported.unsupported())throw unsupported;
            // Earlier CLI releases have model/list only. Never silently switch a pinned provider.
        }
        if(providers.isEmpty()&&requested.isEmpty()){
            providers.put("",new Provider("",Lang.t("Codex 默认连接")));fallback="";
        }
        var selected=providers.get(requested.isEmpty()?fallback:requested);
        if(selected==null)throw new IOException(Lang.t("当前服务不可用，请重新选择"));
        return new Catalog(account,List.copyOf(providers.values()),selected,list(w,selected));
    }
    private static List<Model> list(Session.Channel w,Provider provider)throws IOException{
        var params=new LinkedHashMap<String,Object>();
        params.put("limit",100);params.put("includeHidden",false);
        if(!provider.id.isEmpty())params.put("modelProvider",provider.id);
        var seen=new HashSet<String>();
        var out=new LinkedHashMap<String,Model>();
        for(int page=0;page<20;page++){
            var reply=w.call("model/list",params);
            for(var v:items(reply,"data")){
                if(!v.isJsonObject())continue;
                var o=v.getAsJsonObject();
                if(o.has("hidden")&&o.get("hidden").getAsBoolean())continue;
                String id=field(o,"model");
                if(id.isEmpty())id=field(o,"id");
                if(id.isEmpty()||!token(id))continue;
                var levels=new LinkedHashSet<String>();
                if(o.has("supportedReasoningEfforts"))for(var opt:items(o,"supportedReasoningEfforts")){
                    if(!opt.isJsonObject())continue;
                    String effort=field(opt.getAsJsonObject(),"reasoningEffort");
                    if(!effort.isEmpty()&&token(effort))levels.add(effort);
                }
                var suggested=field(o,"defaultReasoningEffort");
                out.putIfAbsent(id,new Model(id,title(o,"displayName",id),List.copyOf(levels),
                        levels.contains(suggested)?suggested:"",o.has("isDefault")&&o.get("isDefault").getAsBoolean()));
            }
            String cursor=field(reply,"nextCursor");
            if(cursor.isEmpty())return List.copyOf(out.values());
            if(!seen.add(cursor)||cursor.length()>4096)break;
            params.put("cursor",cursor);
        }
        throw new IOException(Lang.t("模型列表分页异常"));
    }
    static String level(String value){
        return switch(value){
            case ""->Lang.t("沿用会话");
            case "none"->Lang.t("关闭");
            case "minimal"->Lang.t("极低");
            case "low"->Lang.t("低");
            case "medium"->Lang.t("中");
            case "high"->Lang.t("高");
            case "xhigh"->Lang.t("极高");
            default->value;
        };
    }
}
