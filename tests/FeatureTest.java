package habitat;

import java.util.*;
import java.nio.file.*;
import static habitat.AtlasData.*;
import static habitat.FeatureTask.*;

public final class FeatureTest {
    static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    static void reject(Runnable bad,String why){
        try{bad.run();throw new AssertionError("accepted "+why);}catch(IllegalArgumentException expected){}
    }
    static final class Log implements Sink {
        final List<Integer> order=new ArrayList<>();
        final Map<Integer,String> writes=new HashMap<>();
        LiveEdit.Frame current;
        public void plan(List<Step> steps){
            check(order.isEmpty(),"replanned");for(Step s:steps)order.add(s.number());
        }
        public void begin(Step s){check(current==null&&!order.isEmpty(),"unexpected begin");current=new LiveEdit.Frame();}
        public void delta(String s){current.accept(s);}
        public void commit(Step step,String code){
            check(current.complete()&&current.text().equals(code),"decoder mismatch");
            writes.put(step.number(),code);current=null;
        }
        public void keep(Step s){check(!order.isEmpty(),"no plan");}
    }
    static void protocol(){
        String a="    return '📖' + name\n",b="print('你好')";
        String plan=OfflineChannel.PLAN,ordered=plan+"\n<<<CODE:2>>>"+a+"<<<END>>>\n<<<CODE:1>>>"+b+"<<<END>>><<<DONE>>>\n";
        for(int split=0;split<=ordered.length();split++){
            var log=new Log();var stream=new Stream(2,log);
            stream.accept(ordered.substring(0,split));stream.accept(ordered.substring(split));stream.finish();
            check(log.order.equals(List.of(2,1))&&log.writes.equals(Map.of(1,b,2,a)),"split "+split);
        }
        Log each=new Log();var s=new Stream(2,each);
        for(int i=0;i<ordered.length();i++)s.accept(ordered.substring(i,i+1));
        s.finish();check(each.writes.get(2).equals(a),"split unicode");
        var keep=new Log();var skip=new Stream(2,keep);
        skip.accept(plan+"<<<KEEP:2>>><<<KEEP:1>>><<<DONE>>>");skip.finish();
        check(keep.writes.isEmpty(),"KEEP should not write");
        for(String bad:List.of("","<<<STOP>>>先确认架构","<<<CODE:1>>>abc<<<END>>>",
            plan.replace("\"id\":1","\"id\":2"),plan.replace("\"id\":1","\"id\":3"),plan.replace("\"id\":1","\"id\":\"1\""),
            plan+"<<<CODE:1>>>wrong<<<END>>>",plan+"<<<CODE:2>>>abc<<<CODE:1>>>abc<<<END>>>",
            plan+"<<<CODE:2>>>    <<<END>>>",plan+"<<<CODE:2>>>bad\0<<<END>>>",
            plan+"<<<KEEP:2>>><<<KEEP:1>>><<<DONE>>>extra",plan+"<<<KEEP:2>>><<<KEEP:1>>>",
            plan+"<<<CODE:2>>>partial")){
            Log invalid=new Log();var stream=new Stream(2,invalid);
            reject(()->{stream.accept(bad);stream.finish();},"untrusted frame");
            check(invalid.writes.isEmpty(),"committed rejected block");
        }
        System.out.println("Feature protocol OK, "+(ordered.length()+1)+" split points, Unicode, keep, rejection and early stop");
    }
    static void privacy(){
        String target="    return count * 7";
        Anchor a=new Anchor("price.py",2,2,digest(target),"单价");
        var block=resolve(a,"def total(count):\n"+target+"\nUNSHARED = 42\n");
        var req=new Request("购物车","只讨论数量",List.of(block));
        String text=req.prompt("解释",false);
        check(!text.contains("UNSHARED")&&!text.contains("def total")&&text.contains("return count"),"scope");
        check(!new Request("购物车","",List.of()).prompt("设计",false).contains("price.py"),"nothing selected");
        reject(()->new Request("a","",List.of()).prompt("改",true),"empty write");
        reject(()->new Request("a","",List.of(block,block)),"overlap");
        reject(()->resolve(a,"not the same"),"stale range");
        reject(()->resolve(new Anchor("secrets.py",1,1,digest(target)),target),"sensitive file");
        reject(()->resolve(new Anchor("../price.py",1,1,digest(target)),target),"escape");
        check(resolve(a,"# extra\n\n"+target).anchor().first()==3,"relocation");
        var mem=new TaskMemory();var task=mem.begin("新规则",true,a);task.attach("checkout",req);
        task.plan(List.of(new Step(1,List.of("先计算","再验证"))));task.phase="已叫停";task.parts.getFirst().phase="已叫停";
        task.rememberDecision("只打一次折");
        var newer=new Anchor("price.py",4,4,digest("newer"));task.parts.getFirst().position=newer;
        var node=new Node("优惠",0,0,false);node.id="checkout";node.anchors.add(a);
        String saved=mem.save();
        var restored=TaskMemory.restore(saved);
        check(restored.last().label().startsWith("已停止 · ")&&restored.stage(node,restored.last()).equals("已停止")&&
            restored.last().phase.equals("已叫停")&&restored.last().parts.getFirst().phase.equals("已叫停")&&
            TaskMemory.phaseLabel("撰写中").equals("正在写入")&&TaskMemory.phaseLabel("保留现场").equals("已保留当前内容"),
            "task presentation changed persisted state");
        check(!saved.contains(target)&&!saved.contains("UNSHARED"),"persisted code");
        check(restored.forNode(node).decisions.contains("只打一次折")&&restored.latest(node,a).equals(newer),"task reload");
        check(TaskMemory.restore(saved.replace("已叫停","forged")).last()==null,"invalid phase");
        check(!FeatureFlow.Rollback.ready(List.of(true,false,true),Boolean::booleanValue),"rollback collision");
        check(FeatureFlow.Rollback.ready(List.of(true,true),Boolean::booleanValue),"rollback ready");
        System.out.println("Feature scope, checkpoints and local history OK");
    }
    public static void main(String[] argv)throws Exception{
        if(!Boolean.getBoolean("habitatOffline"))throw new AssertionError("offline tests only");
        protocol();privacy();
        Deque<Runnable> pending=new ArrayDeque<>();
        var lane=new EditorEvents(pending::addLast);
        var order=new ArrayList<String>();
        lane.execute(()->{
            order.add("begin-open");
            lane.execute(()->order.add("finish"));
            while(!pending.isEmpty())pending.removeFirst().run();
            order.add("end-open");
        });
        lane.execute(()->order.add("delta"));
        while(!pending.isEmpty())pending.removeFirst().run();
        check(order.equals(List.of("begin-open","end-open","delta","finish")),"nested EDT dispatch");
        System.out.println("Nested event loop ordering OK");
        if(argv.length>0)for(String example:List.of("example","example-java")){
            var map=AtlasData.load(Path.of(argv[0],example));
            var node=map.find("checkout");check(node!=null&&node.anchors.size()==2,"sample anchors");
            for(var a:node.anchors)check(resolve(a,Files.readString(Path.of(example,a.path()))).anchor().equals(a),"sample");
        }
    }
}