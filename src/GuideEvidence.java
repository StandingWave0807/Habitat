package habitat;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

/** Recognize a few local contradictions. An unknown path is not evidence of an error.
 * The grammar and contrast tests are shared with vscode/evidence.js. */
final class GuideEvidence {
    private GuideEvidence() {}

    private static final Map<String,Pattern> SOURCE=new HashMap<>(), CLAIM=new HashMap<>();
    private static final Map<String,String> OPERATORS=new HashMap<>(), TYPES=new HashMap<>(), OPPOSITES=new HashMap<>();
    private static final Map<String,List<String>> DIRECTIONS=new LinkedHashMap<>();
    // An observation can add a concrete counterexample to the inspector. It is
    // advisory only. A local definition or an overloaded operation may differ.
    private record Observation(Pattern shape,Pattern check,String zh,String en){}
    private static final Map<String,Observation> OBSERVATIONS=new LinkedHashMap<>();
    private static final Pattern BOUNDARY;
    static {
        try(var in=GuideEvidence.class.getResourceAsStream("/META-INF/habitat-evidence.json")){
            if(in==null)throw new IOException("Missing Habitat evidence rules");
            JsonObject grammar=JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8)).getAsJsonObject();
            grammar.getAsJsonObject("source").entrySet().forEach(e->
                SOURCE.put(e.getKey(),Pattern.compile(e.getValue().getAsString())));
            grammar.getAsJsonObject("claim").entrySet().forEach(e->
                CLAIM.put(e.getKey(),Pattern.compile(e.getValue().getAsString(),Pattern.CASE_INSENSITIVE)));
            grammar.getAsJsonObject("comparisons").entrySet().forEach(e->
                e.getValue().getAsJsonArray().forEach(word->OPERATORS.put(word.getAsString(),e.getKey())));
            grammar.getAsJsonObject("returns").entrySet().forEach(e->
                e.getValue().getAsJsonArray().forEach(word->TYPES.put(word.getAsString(),e.getKey())));
            grammar.getAsJsonObject("opposites").entrySet().forEach(e->
                OPPOSITES.put(e.getKey(),e.getValue().getAsString()));
            grammar.getAsJsonObject("observations").entrySet().forEach(e->{
                var fields=e.getValue().getAsJsonArray();
                OBSERVATIONS.put(e.getKey(),new Observation(Pattern.compile(fields.get(0).getAsString()),
                    Pattern.compile(fields.get(1).getAsString(),Pattern.CASE_INSENSITIVE),
                    fields.get(2).getAsString(),fields.get(3).getAsString()));
            });
            grammar.getAsJsonObject("directions").entrySet().forEach(e->
                DIRECTIONS.put(e.getKey(),e.getValue().getAsJsonArray().asList().stream().map(v->v.getAsString()).toList()));
            var words=OPERATORS.keySet().stream().sorted(Comparator.comparingInt(String::length).reversed())
                .map(Pattern::quote).toList();
            BOUNDARY=Pattern.compile("(?<![A-Za-z不未非])(?<!not )(?<!no )("+String.join("|",words)+")"+
                CLAIM.get("boundary").pattern(),Pattern.CASE_INSENSITIVE);
        }catch(IOException failure){throw new ExceptionInInitializerError(failure);}
    }
    private static String line(List<String> rows,int at){
        return at<0||at>=rows.size()||rows.get(at).length()>512?"":rows.get(at).strip();
    }
    private static int indent(String row){return row.length()-row.stripLeading().length();}
    private static Matcher source(String key,List<String> rows,int at){return SOURCE.get(key).matcher(line(rows,at));}
    private static boolean has(String key,String text){return CLAIM.get(key).matcher(text).find();}
    private static String op(Matcher m){return OPERATORS.get(m.group(1).toLowerCase(Locale.ROOT));}
    private static long number(Matcher m,int group){return Long.parseLong(m.group(group));}
    private static boolean testAt(String op,long k,long x){
        return switch(op){
            case ">" -> x>k;
            case ">=" -> x>=k;
            case "<" -> x<k;
            case "<=" -> x<=k;
            default -> throw new IllegalArgumentException(op);
        };
    }
    private static boolean shadowed(List<String> rows){
        return rows.stream().anyMatch(r->r.length()>512||SOURCE.get("assignBuiltin").matcher(r).find());
    }

    // A narrower sufficient condition can be true. Reject that case only when
    // the author also asserts exclusivity, e.g. "only when".
    private static boolean guardConflict(String text,List<String> rows,int at,boolean java){
        for(int i=at;i>=at-1;i--){
            var test=source(java?"javaGuard":"pyGuard",rows,i);
            var exit=source("number",rows,i+1);
            if(!test.matches()||!exit.matches()||!java&&indent(rows.get(i+1))<=indent(rows.get(i)))continue;
            var stated=BOUNDARY.matcher(text);
            while(stated.find()){
                String actual=test.group(2),claimed=op(stated);
                if(number(stated,3)!=number(exit,1))continue;
                long n=number(stated,2),k=number(test,3);
                for(long x:new long[]{n-1,n,n+1,k-1,k,k+1}){
                    boolean branch=testAt(actual,k,x),condition=testAt(claimed,n,x);
                    if(condition&&!branch||branch&&!condition&&has("exclusive",text))return true;
                }
            }
        }
        return false;
    }
    private record Pair(String op,long value){}
    private static Pair pair(Matcher m,boolean java){
        if((m.group(1)!=null)!=java)return null;
        boolean a=m.group(3).matches("-?\\d+"),b=m.group(4).matches("-?\\d+");
        return a==b?null:new Pair(m.group(2),number(m,a?3:4));
    }
    private record Bounds(long low,long high){}
    private static Bounds bounds(String row,boolean java){
        if(!row.startsWith("return "))return null;
        String expr=row.substring(7).replaceFirst(";$","").strip();
        var m=SOURCE.get("minMax").matcher(expr);
        if(!m.find())return null;
        var inner=pair(m,java);
        if(inner==null)return null;
        var other=SOURCE.get("minMax").matcher(expr.substring(0,m.start())+"_"+expr.substring(m.end()));
        if(!other.matches())return null;
        var outer=pair(other,java);
        if(outer==null||inner.op.equals(outer.op))return null;
        long lo=inner.op.equals("max")?inner.value:outer.value;
        long hi=inner.op.equals("min")?inner.value:outer.value;
        if(lo>hi)return null;
        return new Bounds(lo,hi);
    }
    private static Reading clamp(String text,String row,boolean java){
        var limit=bounds(row,java);
        if(limit==null)return CLEAR;
        if(has("negative",text))return new Reading(null,"bounds");
        long lo=limit.low,hi=limit.high;
        for(String key:List.of("boundedMin","boundedMax")){
            var value=CLAIM.get(key).matcher(text);
            if(value.matches())return compare(number(value,capture(value))==(key.equals("boundedMin")?lo:hi),"bounds");
        }

        var low=CLAIM.get("lower").matcher(text);
        var high=CLAIM.get("upper").matcher(text);
        var range=CLAIM.get("range").matcher(text);
        boolean known=false;
        if(low.find()){if(number(low,1)!=lo)return compare(false,"bounds");known=true;}
        if(high.find()){if(number(high,1)!=hi)return compare(false,"bounds");known=true;}
        if(range.find()){if(number(range,1)!=lo||number(range,2)!=hi)return compare(false,"bounds");known=true;}
        var stated=BOUNDARY.matcher(text);
        while(stated.find()){
            long n=number(stated,2);
            for(long x:new long[]{n-1,n,n+1,lo,hi})
                if(testAt(op(stated),n,x)&&number(stated,3)!=Math.max(lo,Math.min(hi,x)))return compare(false,"bounds");
            known=true;
        }
        return known?CLEAR:new Reading(null,"bounds");
    }

    private static boolean refersTo(String prefix,String callee){
        var named=CLAIM.get("otherCall").matcher(prefix);
        return !named.find()||named.group().split("\\(",2)[0].equals(callee);
    }
    private static boolean calls(String result,String callee){
        for(String key:List.of("target","passive")){
            var call=CLAIM.get(key).matcher(result);
            if(call.find()&&call.group(1).equals(callee))return true;
        }
        return false;
    }
    private static boolean afterThrow(String text,List<String> rows,int at,boolean java){
        var thrown=CLAIM.get("throws").matcher(text);
        if(!thrown.find()||has("negative",text))return false;
        String prefix=text.substring(0,thrown.start()),result=text.substring(thrown.end());
        if(has("alternative",prefix))return false;
        var first=source("call",rows,at);
        var next=source("call",rows,at+1);
        if(first.matches()&&next.matches()&&!first.group(1).equals(next.group(1))&&
                indent(rows.get(at))==indent(rows.get(at+1))&&refersTo(prefix,first.group(1))&&
                (calls(result,next.group(1))||SOURCE.get("writeTarget").matcher(next.group(1)).find()&&has("laterWrite",result))){
            for(int i=0;i<rows.size();i++)if(i!=at+1&&rows.get(i).contains(next.group(1)+"("))return false;
            return true;
        }
        // Only a complete delegating method, without an enclosing catch/finally.
        if(!java||at<4||!has("nullResult",result)||!source("handler",rows,at-1).matches()||
                !source("delegated",rows,at-2).matches()||!line(rows,at-3).matches("try\\s*\\{")||
                !source("method",rows,at-4).matches()||!line(rows,at+1).equals("}")||!line(rows,at+2).equals("}"))return false;
        var returned=source("delegated",rows,at);
        return returned.matches()&&refersTo(prefix,returned.group(1));
    }
    private static boolean afterReturn(String text,List<String> rows,int at){
        var empty=CLAIM.get("empty").matcher(text);
        if(!empty.find()||has("negative",text)||has("alternative",text))return false;
        String result=text.substring(empty.end());
        for(int i=at;i>=at-2;i--){
            var guard=source("notNone",rows,i);
            var exit=source("returned",rows,i+1);
            var later=source("call",rows,i+2);
            if(guard.matches()&&exit.matches()&&guard.group(1).equals(exit.group(1))&&later.matches()&&
                indent(rows.get(i+1))>indent(rows.get(i))&&indent(rows.get(i+2))<=indent(rows.get(i))&&
                calls(result,later.group(1)))return true;
        }
        return false;
    }
    // A matching citation and a supported claim are different. Extract a local fact
    // from the expression first. Unsupported phrasing keeps a concrete review cue.
    private record Reading(String conflict,String check) {}
    private static final Reading CLEAR=new Reading(null,null);
    private static Reading compare(boolean same,String error){
        return same?CLEAR:new Reading(error,null);
    }
    private static int capture(Matcher match){
        for(int i=1;i<=match.groupCount();i++)if(match.group(i)!=null)return i;
        throw new IllegalArgumentException("No matched alternative");
    }
    private static boolean inside(Matcher expr,long n){
        return testAt(expr.group(2),n,number(expr,1))&&testAt(expr.group(4),number(expr,5),n);
    }
    private static Reading interval(String text,Matcher expr){
        var notation=CLAIM.get("intervalNotation").matcher(text);
        if(notation.matches()){
            if(number(expr,1)>=number(expr,5))return new Reading(null,"threshold");
            boolean left="[【".contains(notation.group(1)),right="]】".contains(notation.group(4));
            return compare(number(expr,1)==number(notation,2)&&number(expr,5)==number(notation,3)&&
                    left==expr.group(2).equals("<=")&&right==expr.group(4).equals("<="),"threshold");
        }
        for(String key:List.of("memberPair","closed","membership")){
            var two=CLAIM.get(key).matcher(text);
            if(!two.matches())continue;
            int first=capture(two);
            boolean last=inside(expr,number(two,first+1));
            return compare(inside(expr,number(two,first))&&last!=key.equals("membership"),"threshold");
        }
        return new Reading(null,"threshold");
    }
    private static Reading direct(String text,List<String> rows,int at){
        if(at>1||at!=rows.size()-1)return CLEAR;
        var fn=source("oneArgument",rows,0);
        if(at==1&&!fn.matches())return CLEAR;
        for(var rule:DIRECTIONS.entrySet()){
            String key=rule.getKey();
            var expr=source(key,rows,at);
            if(!expr.matches()||at==1&&!fn.group(1).equals(expr.group(1))||
                    line(rows,at).contains("sorted(")&&shadowed(rows))continue;
            var d=rule.getValue();
            boolean agrees=has(d.get(0),text),opposes=has(d.get(1),text);
            if(!has("negative",text)&&has(OPPOSITES.get(key),text))return compare(false,"direction");
            if(has(d.get(2),text)&&!has("qualified",text)&&agrees!=opposes)return compare(agrees,"direction");
            return new Reading(null,d.get(3));
        }
        var range=source("interval",rows,at);
        if(range.matches()&&(at==0||fn.group(1).equals(range.group(3))))return interval(text,range);
        if(!has("negative",text))for(var entry:OBSERVATIONS.entrySet()){
            var clue=entry.getValue();
            var expr=clue.shape.matcher(line(rows,at));
            if(expr.matches()&&(at==0||fn.group(1).equals(expr.group(1)))&&clue.check.matcher(text).find())
                return new Reading(null,entry.getKey());
        }
        return CLEAR;
    }

    private static String localResult(String text,List<String> rows,int at,boolean java){
        if(has("negative",text))return null;
        if(source("constantDiscount",rows,at).matches()&&has("scales",text))return "fixed";
        if(java)return null;
        if(source("slice",rows,at).matches()&&has("tail",text))return "slice";
        var conversion=source("conversion",rows,at);
        var named=CLAIM.get("returnsType").matcher(text);
        if(conversion.matches()&&named.find()&&!conversion.group(1).equals(TYPES.get(named.group(1).toLowerCase(Locale.ROOT)))
                &&!shadowed(rows))return "type";
        if(line(rows,at).equals("raise")&&has("discarded",text)){
            int i=source("call",rows,at-1).matches()?at-2:at-1;
            if(source("handlerPy",rows,i).matches()&&indent(rows.get(i))<indent(rows.get(at))&&
                    rows.stream().noneMatch(r->r.stripLeading().startsWith("finally:")))return "rethrow";
        }
        return null;
    }
    static String conflict(String text,String path,List<String> rows,int at){
        boolean java=path.endsWith(".java");
        if((!java&&!path.endsWith(".py"))||text.length()>180||line(rows,at).isEmpty())return null;
        if(guardConflict(text,rows,at,java))return "threshold";
        if((java||!shadowed(rows))&&clamp(text,line(rows,at),java).conflict!=null)return "bounds";
        if(!java){
            var reading=direct(text,rows,at);
            if(reading.conflict!=null)return reading.conflict;
        }
        if(afterThrow(text,rows,at,java))return "thrown";
        if(!java&&afterReturn(text,rows,at))return "earlyExit";
        return localResult(text,rows,at,java);
    }
    // These statements need a caller or a callee. A plausible interpretation of a
    // name must not invalidate a correct draft, or become a verified business rule.
    private static boolean named(String text,String id){
        return Pattern.compile("(?<![A-Za-z0-9_])"+Pattern.quote(id)+"(?![A-Za-z0-9_])").matcher(text).find();
    }
    static String caution(String text,String path,List<String> rows,int at){
        if(text.length()>180||line(rows,at).isEmpty())return null;
        boolean java=path.endsWith(".java");
        if(!java&&!path.endsWith(".py"))return null;
        if(java||!shadowed(rows)){
            var limit=clamp(text,line(rows,at),java);
            if(limit.check!=null)return limit.check;
        }
        if(source("boolExit",rows,at).matches()&&has("authorization",text))
            return "caller";
        if(!path.endsWith(".py"))return null;
        var read=direct(text,rows,at);
        if(read.check!=null)return read.check;
        if(source("totalAdjustment",rows,at).matches()&&
                (has("adjustment",text)||has("outerUnit",text)||!has("unitMath",text)))return "unit";
        if(at<1)return null;
        var guard=source("notNone",rows,at-1);
        var value=source("returned",rows,at);
        var fallback=source("returned",rows,at+1);
        if(guard.matches()&&value.matches()&&fallback.matches()&&guard.group(1).equals(value.group(1))&&
                !value.group(1).equals(fallback.group(1))&&indent(rows.get(at))>indent(rows.get(at-1))&&
                indent(rows.get(at-1))==indent(rows.get(at+1))&&has("emptyInput",text)){
            if(has("resultOrigin",text)||!named(text,value.group(1))||named(text,fallback.group(1))||has("negative",text))

                return "origin";
        }
        if(source("lockContext",rows,at-1).matches()&&indent(rows.get(at-1))<indent(rows.get(at))&&has("lockState",text))
            return "lock";
        if(source("handlerPy",rows,at-1).matches()&&source("fallback",rows,at).matches()&&
                indent(rows.get(at-1))<indent(rows.get(at))&&has("lookup",text))return "callee";
        return null;
    }
    static String message(String key){
        var clue=OBSERVATIONS.get(key);
        if(clue!=null)return Lang.EN?clue.en:clue.zh;
        return switch(key){
            case "firstItem" -> Lang.EN?"Index 0 selects the first item.":"下标 0 取首项，请核对说明。";
            case "lastItem" -> Lang.EN?"Index −1 selects the last item.":"下标 −1 取末项，请核对说明。";
            case "leftSide" -> Lang.EN?"lstrip acts on the leading edge.":"lstrip 仅处理开头，请核对说明。";
            case "rightSide" -> Lang.EN?"rstrip acts on the trailing edge.":"rstrip 仅处理末尾，请核对说明。";
            case "ascending" -> Lang.EN?"Check against the ascending order of sorted.":"按 sorted 的升序结果核对。";
            case "descending" -> Lang.EN?"Check the descending order with reverse=True.":"按 reverse=True 的降序结果核对。";
            case "caller" -> Lang.EN?"Check how the caller interprets the Boolean result.":"核对调用方如何解释布尔返回值。";
            case "unit" -> Lang.EN?"Subtraction follows multiplication. Check the billing unit.":"先乘后减，请核对计价单位。";
            case "origin" -> Lang.EN?"Check the source of the value returned for empty input.":"请核对空值分支的返回来源。";
            case "lock" -> Lang.EN?"Check the context manager’s lock lifetime.":"核对上下文管理器获取和释放锁的时机。";
            case "callee" -> Lang.EN?"Check the fallback implementation for external calls.":"核对备用函数是否实际发起查询或请求。";
            case "threshold" -> Lang.EN?"Check whether the boundary is inclusive.":"请核对条件是否包含边界值。";
            case "direction" -> Lang.EN?"Check the direction against the return statement.":"请核对说明与返回语句的处理方向。";
            case "bounds" -> Lang.EN?"Check the clamp bounds and returned values.":"请核对限幅的上下界与返回值。";
            case "thrown" -> Lang.EN?"Check the control flow after the exception.":"请核对异常抛出后的执行路径。";
            case "earlyExit" -> Lang.EN?"Empty values other than None also return early.":"空字节串等非 None 值也会提前返回。";
            case "fixed" -> Lang.EN?"The conditional deduction uses constants.":"请核对扣减额，条件表达式的两个结果均为常量。";
            case "type" -> Lang.EN?"Check the conversion result type.":"请核对类型转换后的返回值类型。";
            case "slice" -> Lang.EN?"This slice preserves a prefix in order.":"此处按原顺序截取开头的元素。";
            case "rethrow" -> Lang.EN?"A bare raise rethrows the active exception.":"此处的 raise 会重新抛出当前异常。";
            default -> throw new IllegalArgumentException(key);
        };
    }
}
