package habitat;

import java.util.*;
import static habitat.AtlasData.*;

/** Per-project local task diary. No code, model outputs or user messages in the shared map. */
final class TaskMemory {
    static final int LIMIT=24;
    // 已存任务沿用原始状态值。仅在显示时转换，避免影响恢复与冲突判断。
    static String phaseLabel(String phase){
        return switch(phase){
            case "已叫停" -> "已停止";
            case "撰写中" -> "正在写入";
            case "保留现场" -> "已保留当前内容";
            case "读过" -> "已读取";
            default -> phase;
        };
    }
    static final Set<String> PHASES=Set.of("验收通过","部分验证","历史记录","结果过期","待开始","未完成","运行通过","运行失败","已讨论","待核验","已还原","已叫停","有冲突","需检查");
    static final Set<String> STAGES=Set.of("待处理","待开始","撰写中","待核验","已核验","未改动","已还原","已叫停","有冲突","需检查","保留现场");
    static final class Part {
        Anchor original,position;
        String phase="待处理";
        int order;
        List<String> logic=new ArrayList<>();
        Part(Anchor a){original=position=a;}
        boolean valid(){
            return validAnchor(position)&&validAnchor(original)&&position.path().equals(original.path())&&
                STAGES.contains(phase)&&order>=0&&order<=FeatureTask.MAX&&logic!=null&&logic.size()<=5&&
                logic.stream().allMatch(s->s!=null&&s.length()<=180);
        }
    }
    static boolean validAnchor(Anchor a){
        return FeatureTask.eligible(a)&&a.label().length()<=100;
    }
    static final class Task {
        String nodeId="",feature="";
        List<Part> parts=new ArrayList<>();
        List<String> decisions=new ArrayList<>();
        List<Part> ordered(){
            return parts.stream().sorted(Comparator.comparingInt(p->p.order)).toList();
        }
        void attach(String id,FeatureTask.Request request){
            nodeId=id;feature=request.node();
            for(var b:request.blocks())parts.add(new Part(b.anchor()));
            if(!parts.isEmpty())target=parts.getFirst().position;
        }
        void plan(List<FeatureTask.Step> plan){
            int n=0;
            for(var step:plan){
                var part=parts.get(step.number()-1);
                part.order=++n;part.phase="待开始";part.logic=step.logic();
            }
        }
        void rememberDecision(String reply){
            String s=reply.lines().findFirst().orElse("").strip();
            if(!s.isBlank()){
                if(decisions.size()==4)decisions.removeFirst();
                decisions.add(s.substring(0,s.offsetByCodePoints(0,Math.min(120,s.codePointCount(0,s.length())))));
            }
        }
        boolean valid(){
            return (report==null||report.valid())&&verification!=null&&verification.length()<=100&&changes!=null&&changes.size()<=24&&changes.stream().allMatch(a->a!=null&&relative(a.path())&&
                a.first()>=1&&a.last()>=a.first()&&a.last()<=250001&&a.digest()!=null&&a.digest().matches("[0-9a-f]{64}"))&&
                nodeId!=null&&nodeId.length()<=240&&feature!=null&&feature.length()<=240&&parts!=null&&
                parts.size()<=FeatureTask.MAX&&parts.stream().allMatch(p->p!=null&&p.valid())&&decisions!=null&&
                decisions.size()<=4&&decisions.stream().allMatch(s->s!=null&&s.length()<=240);
        }
        Acceptance report;
        String verification="";
        String title,phase="未完成";
        boolean write,planned,assigned;
        // A stopped task is still a development goal, even if it produced no edits.
        boolean development(){return assigned||planned||write||!nodeId.isBlank()||!changes.isEmpty()||!phase.equals("已讨论");}
        Anchor target;
        // Multiple files in one Pair turn. These positions are for history, never for granting write access.
        List<Anchor> changes=new ArrayList<>();
        void changed(Anchor a){
            target=a;
            changes.remove(a);
            changes.add(a);
            if(changes.size()>24)changes.removeFirst();
        }
        List<String> reads=new ArrayList<>();
        String label(){return phaseLabel(phase)+" · "+title;}
        boolean overlaps(Anchor link,Anchor a){
            return a!=null&&a.path().equals(link.path())&&
                    (link.digest().isEmpty()||a.first()<=link.last()&&a.last()>=link.first());
        }
        boolean targets(Anchor link){
            return overlaps(link,target)||changes.stream().anyMatch(a->overlaps(link,a));
        }
        boolean touches(Anchor link){
            return targets(link)||link.digest().isEmpty()&&reads.contains(link.path());
        }
        String stage(Anchor link){return targets(link)?phase:"读过";}
    }
    final List<Task> entries=new ArrayList<>();
    static TaskMemory restore(String json){
        var result=new TaskMemory();
        if(json==null||json.length()>250000)return result;
        try{
            Task[] tasks=G.fromJson(json,Task[].class);
            if(tasks==null)return result;
            for(Task t:tasks){
                if(t==null||!t.valid()||t.title==null||t.title.length()>100||!PHASES.contains(t.phase)||t.reads==null||
                   t.reads.size()>12||t.reads.stream().anyMatch(p->!relative(p)))continue;
                Anchor a=t.target;
                if(a!=null&&(!relative(a.path())||a.first()<1||a.last()<a.first()||a.digest()==null||!a.digest().matches("[0-9a-f]{64}")))continue;
                if(t.report!=null){
                    t.report.previous=true;
                    if(t.report.exit!=null||!t.report.syntax.isEmpty())t.verification="历史结果 · 需重新验证";
                }
                if(Set.of("验收通过","部分验证","运行通过","运行失败").contains(t.phase)){
                    t.phase="历史记录";
                    if(t.report==null)t.verification="上次运行记录 · 需重新验证";
                }
                result.entries.add(t);if(result.entries.size()==LIMIT)break;
            }
        }catch(RuntimeException ignore){/* malformed local history must not break the project */}
        return result;
    }
    String save(){
        String json=G.toJson(entries);
        while(json.length()>250000&&entries.size()>1){entries.removeLast();json=G.toJson(entries);}
        return json;
    }
    transient Task pending;
    Task plan(String goal){
        String title=goal.strip();
        if(title.isEmpty()||title.codePointCount(0,title.length())>46||title.startsWith("```")||
                title.codePoints().anyMatch(Character::isISOControl))return null;
        var task=new Task();
        task.title=title;task.phase="待开始";task.planned=true;
        entries.addFirst(task);if(entries.size()>LIMIT)entries.removeLast();
        return task;
    }
    Task begin(String request,boolean write,Anchor anchor){return begin(request,write,anchor,false);}
    Task begin(String request,boolean write,Anchor anchor,boolean feature){
        var t=pending;pending=null;
        if(t==null||!t.phase.equals("待开始")||!t.title.equals(request.strip())||!entries.remove(t))t=new Task();
        t.phase="未完成";t.write=write;t.target=anchor;
        String line=request.strip().lines().findFirst().orElse("").replaceAll("[\\p{Cntrl}]+"," ").strip();
        if(line.isBlank()||line.startsWith("```"))line=write?"改写选区":"讨论代码";
        t.title=line.codePointCount(0,line.length())>46?line.substring(0,line.offsetByCodePoints(0,46))+"…":line;
        // A one-off question already lives in Conversations. Keep all 24 slots for development.
        t.assigned=write||feature;
        if(t.assigned||t.planned){
            entries.addFirst(t);
            if(entries.size()>LIMIT)entries.removeLast();
        }
        return t;
    }
    Anchor latest(Node n,Anchor original){
        for(Task t:entries){
            if(!t.nodeId.equals(n.id)||!t.write)continue;
            for(Part p:t.parts)if(original.equals(p.original))return p.position;
        }
        return original;
    }
    Task last(){return entries.isEmpty()?null:entries.getFirst();}
    Task forNode(Node n){
        for(Task t:entries){
            if(!t.development())continue;
            if(t.nodeId.equals(n.id))return t;
            for(Anchor a:n.anchors)if(t.targets(a))return t;
        }
        for(Task t:entries)if(t.development())for(Anchor a:n.anchors)if(t.touches(a))return t;
        return null;
    }
    String stage(Node n,Task t){
        if(t==null)return "";
        if(t.nodeId.equals(n.id))return phaseLabel(t.phase);
        for(Anchor a:n.anchors)if(t.touches(a)&&t.stage(a).equals(t.phase))return phaseLabel(t.phase);
        return phaseLabel("读过");
    }
}
