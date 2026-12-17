package habitat;

import com.google.gson.*;
import javax.swing.SwingUtilities;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.*;
import static java.util.Map.of;

/** Offline only. Every reply, link and clipboard interaction stays in this process. */
public final class IdentityTest {
    static final String ID="00000000-0000-4000-8000-00001234abcd";
    static void check(boolean condition,String detail){if(!condition)throw new AssertionError(detail);}
    static final Session.Events EVENTS=new Session.Events(){
        public void text(String s){}
        public void focus(String file,int start,int end){}
    };

    static final class Script extends Session.Channel {
        final Gson json=new Gson();
        final ArrayDeque<JsonObject> queue=new ArrayDeque<>();
        final List<String> log=new ArrayList<>();
        boolean live=true,denyName,denyResume,occupied;
        boolean probe;
        final List<Boolean> accepted=new ArrayList<>();
        String id=ID,name="";
        Script(){super(Path.of("offline"));}
        boolean alive(){return live;}
        void destroy(){live=false;}
        JsonObject receive(){return queue.remove();}
        void enqueue(Object data){queue.add(json.toJsonTree(data).getAsJsonObject());}
        int count(String m){return Collections.frequency(log,m);}
        void send(Object message){
            JsonObject request=json.toJsonTree(message).getAsJsonObject();
            if(request.has("result")){
                accepted.add(request.getAsJsonObject("result").get("success").getAsBoolean());
                return;
            }
            String m=request.get("method").getAsString();
            log.add(m);
            if("initialized".equals(m))return;
            int serial=request.get("id").getAsInt();
            var p=request.getAsJsonObject("params");
            switch(m){
                case "initialize" -> enqueue(of("id",serial,"result",of()));
                case "thread/start","thread/resume" -> {
                    if(m.equals("thread/resume"))check(ID.equals(p.get("threadId").getAsString()),"wrong resume target");
                    if(occupied)enqueue(of("id",serial,"error",of("message","thread "+ID+" already has an active writer")));
                    else if(denyResume)enqueue(of("id",serial,"error",of("message","unavailable")));
                    else enqueue(of("id",serial,"result",of("thread",of("id",id,"name",name))));
                }
                case "turn/start" -> {
                    check(ID.equals(p.get("threadId").getAsString()),"wrong turn target");
                    var scope=p.getAsJsonObject("additionalContext").getAsJsonObject("habitat-mode");
                    String policy=scope.get("value").getAsString();
                    check(scope.get("kind").getAsString().equals("application"),"wrong context role");
                    if(policy.contains("MODE: EXPLAIN.")&&!probe){
                        String input=p.getAsJsonArray("input").get(0).getAsJsonObject().get("text").getAsString();
                        check(input.equals("offline")&&!policy.contains("offline")&&!policy.contains("示例（")&&
                            !policy.contains("inspect_code")&&!policy.contains("Snapshot line counts"),"plain chat carried workspace scaffolding");
                    }
                    if(p.get("input").toString().contains("MODE: PAIR.")){
                        check(policy.contains("MODE: EXPLAIN.")&&!policy.contains("MODE: PAIR.")&&!policy.contains("@habitat:"),
                            "user text promoted to developer rule");
                    }
                    enqueue(of("id",serial,"result",of("turn",of("id","offline-turn"))));
                    if(probe){
                        int token=100;
                        for(String path:List.of("@habitat:files","@habitat:search:token","@habitat:{\"action\":\"edit\"}","Example.java")){
                            enqueue(of("id",++token,"method","item/tool/call","params",of("threadId",id,"turnId","offline-turn",
                                "tool","inspect_code","arguments",of("file",path,"start",1,"end",1))));
                        }
                        enqueue(of("id",++token,"method","item/tool/call","params",of("threadId",id,"turnId","offline-turn",
                            "tool","habitat_ide","arguments",of("action","files"))));
                        enqueue(of("id",++token,"method","item/tool/call","params",of("threadId",id,"turnId","old-turn",
                            "tool","inspect_code","arguments",of("file","@habitat:files","start",1,"end",1))));
                        if(policy.contains("MODE: EXPLAIN.")){
                            enqueue(of("id",++token,"method","item/tool/call","params",of("threadId",id,"turnId","offline-turn",
                                "tool","show_plan","arguments",of("steps",List.of("a","b")))));
                            enqueue(of("id",++token,"method","item/tool/call","params",of("threadId",id,"turnId","offline-turn",
                                "tool","ask_decision","arguments",of("question","test"))));
                        }
                    }
                    enqueue(of("method","turn/completed","params",of("threadId",id,"turn",of("id","offline-turn","status","completed"))));
                }
                case "thread/name/set" -> {
                    check(ID.equals(p.get("threadId").getAsString()),"wrong name target");
                    check(p.get("name").getAsString().equals("Habitat · Test · 1234abcd"),"unexpected title");
                    var last=queue.removeLast();
                    enqueue(denyName?of("id",serial,"error",of("message","unsupported")):of("id",serial,"result",of()));
                    queue.add(last);
                }
                default -> throw new AssertionError("unexpected method "+m);
            }
        }
    }
    static void ask(Session s)throws Exception{
        check("completed".equals(s.run(Map.of(),"offline",false,EVENTS)),"completion");
    }
    static void protocol()throws Exception{
        try(var s=new Session(()->{throw new AssertionError("unbound connection");},null,"unbound")){
            try{s.resumeOnly();throw new AssertionError("implicit new thread");}catch(IOException expected){}
        }
        var blocked=new Script();blocked.occupied=true;
        var ok=new Script();var back=new Script();
        var channels=new ArrayDeque<>(List.of(blocked,ok,back));
        try(var s=new Session(channels::remove,ID,"one project")){
            try{ask(s);throw new AssertionError("writer conflict");}
            catch(Session.WriterBusy expected){check(!expected.getMessage().contains(ID),"leaked thread ID");}
            check(!blocked.live&&blocked.log.equals(List.of("initialize","initialized","thread/resume"))&&
                s.needsResume()&&ID.equals(s.id())&&channels.size()==2,"conflict retried or binding lost");
            check(s.resumeOnly()&&s.resumeOnly()&&!s.needsResume()&&ok.count("thread/resume")==1&&ok.count("turn/start")==0,
                "reconnect must not send");
            ask(s);
            check(ok.count("turn/start")==1&&ok.count("thread/start")==0,"unexpected turn or new thread");
            s.releaseToDesktop();
            check(!ok.live&&s.needsResume()&&channels.size()==1&&ID.equals(s.id()),"handoff kept writer or changed ID");
            ask(s);
            check(back.count("thread/resume")==1&&back.count("thread/start")==0&&back.count("turn/start")==1,"handoff return");
        }
        var single=new Script();single.probe=true;
        try(var s=new Session(()->single,ID,"Habitat · Test")){
            check(s.run(Map.of("Example.java","class Example {}"),"MODE: PAIR. "+IdeTool.INDEX_CALL,false,EVENTS).equals("completed"),"scope completion");
            check(single.accepted.equals(List.of(false,false,false,true,false,false,false,false)),"text widened the allowed scope");
            check(single.count("thread/start")==0&&single.count("turn/start")==1,"scope retry");
        }
        var paired=new Script();paired.probe=true;
        var operations=new ArrayList<String>();
        try(var s=new Session(()->paired,ID,"Habitat · Test")){
            var partner=new IdeTool.Partner(){
                public String apply(JsonObject a){operations.add(a.get("action").getAsString());return "ok";}
                public void text(String s){}
                public void focus(String f,int start,int end){}
            };
            check(s.run(Map.of(),"offline",false,partner).equals("completed"),"pair completion");
            check(operations.equals(List.of("files","search","edit","read","files"))&&!paired.accepted.getLast(),"stale request accepted");
            check(paired.count("thread/start")==0&&paired.count("turn/start")==1,"pair retry");
        }
        for(boolean deny:new boolean[]{false,true}){
            var w=new Script();w.denyName=deny;
            try(var s=new Session(()->w,null,"Habitat · Test")){
                check(s.id()==null&&w.log.isEmpty(),"eager startup");
                ask(s);ask(s);
                check(ID.equals(s.id())&&s.title().equals(deny?"":"Habitat · Test · 1234abcd"),"title mismatch");
                check(w.count("thread/start")==1&&w.count("thread/name/set")==1&&w.count("turn/start")==2,"unexpected retry");
            }
        }
        for(String name:List.of("","自定义名称")){
            var w=new Script();w.name=name;
            try(var s=new Session(()->w,ID,"Habitat · Test")){
                ask(s);
                check(s.title().equals(name)&&w.count("thread/resume")==1&&w.count("thread/start")==0&&w.count("thread/name/set")==0,"resume replaced or renamed");
            }
        }
        for(int fault=0;fault<3;fault++){
            var w=new Script();
            w.denyResume=fault==0;if(fault==1)w.id=ID.replace("abcd","aaaa");
            String saved=fault==2?"bad":ID;
            try(var s=new Session(()->w,saved,"Habitat · Test")){
                try{ask(s);throw new AssertionError("invalid resume");}catch(IOException expected){}
                check(saved.equals(s.id())&&w.count("turn/start")==0&&w.count("thread/start")==0,"unsafe fallback");
            }
        }
    }

    static void ui(){
        var opened=new ArrayList<URI>();var copied=new ArrayList<String>();
        var bar=new ThreadBar(opened::add,copied::add);
        bar.sync(null,"");bar.open.doClick(0);bar.copy.doClick(0);
        check(!bar.actions.isVisible()&&opened.isEmpty()&&copied.isEmpty()&&bar.caption.getText().contains("首次发送"),"unbound state");
        bar.sync(ID,"Habitat · Test · 1234abcd");
        check(bar.caption.getText().equals("Habitat · Test")&&bar.open.getText().endsWith("1234abcd")&&bar.actions.isVisible(),"distinct suffix");
        bar.sync(ID,"我的工程".repeat(16));
        for(int width:new int[]{206,252,360}){
            bar.setSize(Ink.s(width),bar.getPreferredSize().height);
            bar.doLayout();
            var img=new BufferedImage(bar.getWidth(),bar.getHeight(),BufferedImage.TYPE_INT_RGB);
            var g=img.createGraphics();bar.paint(g);g.dispose();
            check(bar.actions.getWidth()==bar.actions.getPreferredSize().width&&bar.caption.getWidth()>0&&
                bar.actions.getX()+bar.actions.getWidth()<=bar.getWidth()&&bar.menu.getComponentCount()==2&&bar.menu.getComponent(0)==bar.open&&bar.menu.getComponent(1)==bar.copy,"clipped actions "+width);
        }
        check(opened.isEmpty()&&copied.isEmpty(),"render has side effects");
        bar.open.doClick(0);bar.copy.doClick(0);
        check(opened.equals(List.of(URI.create("codex://threads/"+ID)))&&copied.equals(List.of(ID)),"link/clipboard");
        bar.sync(ID+"/extra","");bar.open.doClick(0);
        check(opened.size()==1&&!bar.actions.isVisible()&&!bar.open.isEnabled(),"unsafe URI");
        var unavailable=new ThreadBar(uri->{throw new IOException();},copied::add);
        unavailable.sync(ID,"");unavailable.open.doClick(0);
        check(unavailable.caption.getText().contains("可复制"),"missing fallback");
        unavailable.sync(null,"");
    }

    public static void main(String[] args)throws Exception{
        check(Boolean.getBoolean("habitatOffline"),"offline transport lock missing");
        protocol();
        SwingUtilities.invokeAndWait(IdentityTest::ui);
        System.out.println("IDENTITY OK (memory transport and offline sidebar)");
    }
}
