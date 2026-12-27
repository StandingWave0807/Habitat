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
        if(unique)return resolveAll(List.of(a)).get(a);
        int rows=offsets.length-1, span=a.last()-a.first();
        if(a.first()<1||a.last()<a.first()||span>=rows)return new Result(Status.CHANGED,null);
        if(a.last()<=rows && (a.digest().isEmpty() || (size(a.first(),a.last())<=100000 &&
            digest(slice(a.first(),a.last())).equals(a.digest()))))return new Result(Status.EXACT,a);
        if(a.digest().isEmpty())return new Result(Status.CHANGED,null);
        return resolveAll(List.of(a)).get(a);
    }
    boolean available(String file,int first,int last,Set<String> occupied){
        if(first<1||last<first||last>=offsets.length||size(first,last)>100000)return false;
        String block=slice(first,last);
        if(block.isBlank())return false;
        String id=digest(block);
        return !occupied.contains(id)&&match(new Anchor(file,first,last,id),first,block).link()!=null;
    }
    private Result match(Anchor a,int first,String content){
        int expected=offsets[first-1];
        // A second match can lie beyond the hashing budget, including an overlapping block.
        for(int p=text.indexOf(content);p>=0;p=text.indexOf(content,p+1)){
            int end=p+content.length();
            if(p!=expected&&(p==0||text.charAt(p-1)=='\n')&&(end==text.length()||text.charAt(end)=='\n'))
                return new Result(Status.MULTIPLE,null);
        }
        return first==a.first()?new Result(Status.EXACT,a):
            new Result(Status.MOVED,new Anchor(a.path(),first,first+(a.last()-a.first()),a.digest(),a.label()));
    }
    record Lookup(Map<Anchor,Result> results,Set<Anchor> retried){}
    // Only an explicit review spends a second search budget. Group by span again,
    // so one long source file cannot trigger a full search per missing note.
    Lookup forReview(Collection<Anchor> anchors){
        var table=resolveAll(anchors);
        var skipped=new HashSet<Anchor>();
        table.forEach((anchor,result)->{if(result.status()==Status.LIMIT)skipped.add(anchor);});
        if(!skipped.isEmpty())table.putAll(new SourceIndex(text).resolveAll(skipped));
        return new Lookup(table,skipped);
    }
    // Hash each candidate only once per span. Cheap short ranges go first, independent
    // of book order. Keep only requested digests and the original per-file budget.
    Map<Anchor,Result> resolveAll(Collection<Anchor> anchors){
        int rows=offsets.length-1;
        var results=new HashMap<Anchor,Result>();
        var pending=new TreeMap<Integer,Map<String,List<Anchor>>>();
        for(var a:anchors){
            int span=a.last()-a.first();
            if(a.first()<1||a.last()<a.first()||span>=rows||a.digest().isEmpty()){
                results.put(a,new Result(Status.CHANGED,null));continue;
            }
            if(a.last()<=rows&&size(a.first(),a.last())<=100000){
                String block=slice(a.first(),a.last());
                if(!block.isBlank()&&digest(block).equals(a.digest())){
                    results.put(a,match(a,a.first(),block));continue;
                }
            }
            pending.computeIfAbsent(span,k->new HashMap<>()).computeIfAbsent(a.digest(),k->new ArrayList<>()).add(a);
        }
        for(var group:pending.entrySet()){
            int span=group.getKey();
            var wanted=group.getValue();
            Status missing=Status.CHANGED;
            for(int first=1;!wanted.isEmpty()&&first<=rows-span;first++){
                int last=first+span,length=size(first,last);
                if(length>100000||length==0)continue;
                if((budget-=length)<0||--probes<0){missing=Status.LIMIT;break;}
                String block=slice(first,last);
                if(block.isBlank())continue;
                var hits=wanted.remove(digest(block));
                if(hits!=null)for(var a:hits)results.put(a,match(a,first,block));
            }
            for(var left:wanted.values())for(var a:left)results.put(a,new Result(missing,null));
        }
        return results;
    }
    // 只在当前快照中复用唯一的源码位置。文件级入口和没有对应框架的片段留在模块顶部。
    Map<Anchor,Integer> owners(String path,List<Anchor> anchors,List<ProjectNotes.Frame> frames){
        var ends=new HashMap<Integer,Integer>();
        for(var frame:frames)ends.put(frame.source.first(),frame.source.last());
        var result=new HashMap<Anchor,Integer>();
        var resolved=resolveAll(anchors.stream().filter(a->path.equals(a.path())&&!a.digest().isEmpty()).toList());
        for(var a:anchors){
            if(!path.equals(a.path()))continue;
            if(a.digest().isEmpty()){result.put(a,1);continue;}
            var local=resolved.get(a).link();
            if(local==null)continue;
            result.put(a,ends.getOrDefault(local.first(),0)>=local.last()?local.first():1);
        }
        return result;
    }
}
