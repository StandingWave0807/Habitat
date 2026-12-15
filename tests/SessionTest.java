package habitat;
import java.nio.file.*;
import java.util.*;

/** Live integration check. Uses synthetic snapshots and a new test-only Codex thread. */
public class SessionTest implements Session.Events {
    final Set<String> seen=new LinkedHashSet<>();
    final StringBuilder reply=new StringBuilder();
    int chunks, plans;
    public void plan(List<String> steps){
        check(steps.size()>=2&&steps.size()<=5&&!reply.toString().contains("<<<CODE>>>"),"plan before output");
        plans++;
    }

    public void text(String t){chunks++;reply.append(t);}
    public void focus(String f,int a,int b){seen.add(f);System.out.println("inspect "+f+" "+a+"-"+b);}
    static void check(boolean ok,String name){ if(!ok)throw new AssertionError(name); }

    String send(Session s,Map<String,String> files,String question,boolean write)throws Exception{
        chunks=0;plans=0;seen.clear();reply.setLength(0);
        String status=s.run(files,question,write,this);
        System.out.println(status+" chunks="+chunks+" markers="+reply.toString().contains("<<<CODE>>>"));
        check("completed".equals(status)&&chunks>0,"missing stream");
        return reply.toString();
    }

    public static void main(String[] args)throws Exception{
        if(!Boolean.getBoolean("habitatLiveCodex"))throw new IllegalStateException("Live Codex test disabled");
        String exe=args[0];
        var fixture=Files.createTempDirectory("habitat-session-check-");
        var test=new SessionTest();
        var files=Map.of("basket.py","from quote import total\nprint(total(3))","quote.py","def total(count):\n    return count * 7");
        String memo="Blue"+UUID.randomUUID().toString().substring(0,7);
        String id;
        try(var s=new Session(exe,fixture.toString(),null,"Habitat 测试")){
            String answer=test.send(s,files,"basket.py L2: Why does this cost what it does? Tell me the exact number. Remember my test label "+memo,false);
            check(test.seen.size()==2&&answer.contains("21"),"cross file lookup");
            id=s.id();
            check(test.send(s,Map.of(),"Reply only with the test label I gave you.",false).contains(memo),"in-process memory");
            check(id!=null&&id.equals(s.id()),"stable thread id");
        }
        try(var s=new Session(exe,fixture.toString(),id)){
            String answer=test.send(s,Map.of("updated.py","price = 98765"),"Call inspect_code to read updated.py and return the number plus the test label I told you earlier.",false);
            check(id.equals(s.id())&&test.seen.contains("updated.py")&&answer.contains("98765")&&answer.contains(memo),"resume and tool");
            String code=test.send(s,Map.of(),"Selection: def total(count):\n    return count * 7\nReplace with the same Python function using unit price 12. Keep two lines, no comments.",true);
            check(test.plans>=1,"missing plan in resumed session");
            check(code.startsWith("<<<CODE>>>def total(count):")&&code.contains("12")&&code.stripTrailing().endsWith("<<<END>>>"),"replacement format");
            System.out.println("SESSION OK");
        } finally { Files.deleteIfExists(fixture); }
    }
}
