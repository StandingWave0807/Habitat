package habitat;

import java.util.*;
import static habitat.AtlasData.*;

/** Immutable editor snapshot. An unchanged line block can move within a file.
 * Only a unique exact match may replace stale coordinates. Never persists source. */
final class SourceIndex {
    enum Status { EXACT, MOVED, MULTIPLE, CHANGED, LIMIT }
    record Result(Status status, Anchor link) {}
    private final String text;
    private final int[] offsets;
    private int budget=32_000_000, probes=80000;

    SourceIndex(String source){
        text=source.replace("\r\n","\n").replace('\r','\n');
        offsets=new int[(int)text.chars().filter(c->c=='\n').count()+2];
        int row=1;
        for(int i=0;i<text.length();i++)if(text.charAt(i)=='\n')offsets[row++]=i+1;
        offsets[row]=text.length()+1;
    }
    private String slice(int first,int last){
        return text.substring(offsets[first-1],offsets[last]-1);
    }
    private int size(int first,int last){return offsets[last]-1-offsets[first-1];}
    Result resolve(Anchor a){return resolve(a,false);}
    Result resolve(Anchor a,boolean unique){
        int rows=offsets.length-1, span=a.last()-a.first();
        if(a.first()<1||a.last()<a.first()||span>=rows)return new Result(Status.CHANGED,null);
        if(!unique && a.last()<=rows && (a.digest().isEmpty() || (size(a.first(),a.last())<=100000 &&
            digest(slice(a.first(),a.last())).equals(a.digest()))))return new Result(Status.EXACT,a);
        if(a.digest().isEmpty())return new Result(Status.CHANGED,null);
        int found=0;
        for(int first=1;first<=rows-span;first++){
            int last=first+span;
            if(!unique && first==a.first())continue;
            int length=size(first,last);
            if(length>100000||length==0)continue;
            if((budget-=length)<0||--probes<0)return new Result(Status.LIMIT,null);
            String candidate=slice(first,last);
            if(candidate.isBlank()||!digest(candidate).equals(a.digest()))continue;
            if(found!=0)return new Result(Status.MULTIPLE,null);
            found=first;
        }
        if(found==0)return new Result(Status.CHANGED,null);
        return new Result(found==a.first()?Status.EXACT:Status.MOVED,new Anchor(a.path(),found,found+span,a.digest(),a.label()));
    }
    // 只在当前快照中复用唯一的源码位置。文件级入口和没有对应框架的片段留在模块顶部。
    Map<Anchor,Integer> owners(String path,List<Anchor> anchors,List<ProjectNotes.Frame> frames){
        var ends=new HashMap<Integer,Integer>();
        for(var frame:frames)ends.put(frame.source.first(),frame.source.last());
        var result=new HashMap<Anchor,Integer>();
        for(var a:anchors){
            if(!path.equals(a.path()))continue;
            if(a.digest().isEmpty()){result.put(a,1);continue;}
            var local=resolve(a,true).link();
            if(local==null)continue;
            result.put(a,ends.getOrDefault(local.first(),0)>=local.last()?local.first():1);
        }
        return result;
    }
    record Binding(String id,Anchor anchor){}
    // 一次分析内每个文件只核对一次。超出预算时整份结果作废，避免漏掉第二个候选。
    List<Binding> verifiedBindings(List<Binding> bindings){
        var verified=new ArrayList<Binding>();
        var cache=new HashMap<Anchor,Result>();
        for(var binding:bindings){
            Anchor a=binding.anchor();
            if(a.digest().isEmpty()){verified.add(binding);continue;}
            var result=cache.computeIfAbsent(a,key->resolve(key,true));
            if(result.link()==null)return List.of();
            verified.add(new Binding(binding.id(),result.link()));
        }
        return List.copyOf(verified);
    }
    static String uniqueOwner(List<Binding> bindings,int line){
        var exact=new HashSet<String>();
        var files=new HashSet<String>();
        for(var binding:bindings){
            Anchor a=binding.anchor();
            if(a.digest().isEmpty())files.add(binding.id());
            else if(a.first()<=line&&line<=a.last())exact.add(binding.id());
        }
        var owners=exact.isEmpty()?files:exact;
        return owners.size()==1?owners.iterator().next():null;
    }
    static List<Node> matching(List<Node> nodes,String path,int first,int last,Map<Anchor,Anchor> verified){
        var exact=new LinkedHashSet<Node>();
        var files=new LinkedHashSet<Node>();
        for(Node n:nodes)for(Anchor a:n.anchors){
            if(!a.path().equals(path))continue;
            if(a.digest().isEmpty()){files.add(n);continue;}
            Anchor r=verified.get(a);
            if(r!=null&&r.first()<=last&&first<=r.last())exact.add(n);
        }
        return List.copyOf(exact.isEmpty()?files:exact);
    }
}
