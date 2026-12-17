package habitat;

import com.google.gson.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Stdio ONLY to tests/ModeContext.py, which owns the isolated fixture and its fixed responses. */
final class ModeProbe {
    static final Gson JSON=new Gson();
    static final class Local extends Session.Channel {
        final BufferedReader input=new BufferedReader(new InputStreamReader(System.in,UTF_8));
        final PrintWriter output=new PrintWriter(System.out,true,UTF_8);
        boolean stopped;
        Local(){super(Path.of("").toAbsolutePath());}
        boolean alive(){return !stopped;}
        void destroy(){stopped=true;}
        void send(Object data){output.println(JSON.toJson(data));}
        JsonObject receive()throws IOException{
            String s=input.readLine();
            if(s==null)throw new EOFException("Synthetic transport closed");
            return JsonParser.parseString(s).getAsJsonObject();
        }
    }
    static class Client implements Session.Events {
        public void text(String delta){}
        public void focus(String file,int first,int last){}
    }
    static final class Partner extends Client implements IdeTool.Partner {
        int calls;
        boolean grant;
        public boolean mayVerify(){return grant;}
        public String apply(JsonObject args){
            if(!IdeTool.Call.parse(args).action().equals("files"))throw new AssertionError("Unexpected test operation");
            calls++;
            return "FixtureEntry.java";
        }
    }
    static void complete(String status){
        if(!"completed".equals(status))throw new AssertionError(status);
    }
    public static void main(String[] args)throws Exception{
        if(!Boolean.getBoolean("habitatOffline")||Boolean.getBoolean("habitatLiveCodex")||
                !Files.exists(Path.of("fixture.only")))throw new AssertionError("Isolated fixture required");
        var channel=new Local();
        var partner=new Partner();
        var client=new Client();
        try(var session=new Session(()->channel,args[0],"Local fixture")){
            if(args.length==2&&"busy".equals(args[1])){
                try{session.resumeOnly();throw new AssertionError("Second writer was admitted");}
                catch(Session.WriterBusy expected){
                    if(!args[0].equals(session.id())||!channel.stopped)throw new AssertionError("Binding or channel leaked");
                }
                return;
            }
            var catalog=session.catalog("");
            if(!catalog.selected().id().equals("fixture")||!session.needsResume())
                throw new AssertionError("Metadata must not bind the session or switch providers");
            session.prefer(catalog.choose("habitat-fixture",""));
            if(!session.resumeOnly())throw new AssertionError("Failed to reacquire released thread");
            complete(session.run(Map.of(),"PAIR_INPUT_SENTINEL",false,partner));
            if(partner.calls!=1)throw new AssertionError("Missing tool response");
            session.experience=Experience.PRO;
            session.prefer(catalog.choose("habitat-fixture-b",""));
            complete(session.run(Map.of("Sample.java","class Sample {}"),"ASK_INPUT_SENTINEL",false,client));
            session.prefer(catalog.choose("habitat-fixture",""));
            complete(session.run(Map.of(),"WRITE_INPUT_SENTINEL",true,client));
            String source="int n = 1;";
            var a=new AtlasData.Anchor("Sample.java",1,1,AtlasData.digest(source));
            var task=new FeatureTask.Request("sample","",List.of(new FeatureTask.Block(a,source)));
            complete(session.runFeature(task,"FEATURE_INPUT_SENTINEL",true,client));
            partner.grant=true;
            complete(session.run(Map.of(),"GRANTED_INPUT_SENTINEL",false,partner));
            session.experience=Experience.LEARN;
            partner.grant=false;
            complete(session.run(Map.of(),"CLOSED_INPUT_SENTINEL",false,partner));
            if(!args[0].equals(session.id())||partner.calls!=1)throw new AssertionError("Unexpected test lifecycle");
        }
    }
}
