package habitat;

import java.util.*;
import java.util.regex.*;

/** Local teaching examples. Recognise a small syntax subset, never evaluate project code. */
record Lesson(String title,String meaning,String expanded,List<Trial> trials,String subject,String expression,Change change){
    record Change(String original,String replacement,long result){}
    record Trial(int input,boolean yes,long result){}
    private static final String NAME="[A-Za-z_][A-Za-z_0-9]{0,63}";
    private static final String NUMBER="(?:0|[1-9][0-9]{0,4})";
    private static final String COND="("+NAME+")\\s*(>=|<=|==|!=|>|<)\\s*("+NUMBER+")";
    private static final Pattern PY=Pattern.compile("("+NUMBER+")\\s+if\\s+"+COND+"\\s+else\\s+("+NUMBER+")");
    private static final Pattern JAVA=Pattern.compile(COND+"\\s*\\?\\s*("+NUMBER+")\\s*:\\s*("+NUMBER+")");
    private static final Pattern BASE=Pattern.compile("("+NAME+")\\s*\\*\\s*("+NUMBER+")\\s*([+-])\\s*\\(");
    private static final Pattern CODE=Pattern.compile("(?:return\\s+|(?:(?:int|long|var)\\s+)?"+NAME+"\\s*=\\s*)(.+)");
    private static final Pattern ASSIGN=Pattern.compile("(?:(?:final\\s+)?[\\w<>]+\\s+)?"+NAME+"\\s*=(?!=).+");
    private static Lesson example(String title,String meaning,String expanded){
        return new Lesson(title,meaning,expanded,List.of(),"","",null);
    }
    static Lesson read(String path,String raw){
        boolean py=path.endsWith(".py");
        if(!py&&!path.endsWith(".java")||raw.length()>800)return null;
        String row=raw.strip();
        if(row.isEmpty()||row.startsWith("#")||row.startsWith("/")||row.startsWith("*"))return null;
        if(row.endsWith(";")&&!py)row=row.substring(0,row.length()-1).strip();
        var statement=CODE.matcher(row);
        String body=statement.matches()?statement.group(1).strip():row;
        var m=(py?PY:JAVA).matcher(body);
        if(m.find()){
            String before=body.substring(0,m.start()).strip(),after=body.substring(m.end()).strip();
            var base=BASE.matcher(before);
            String name=m.group(py?2:1),op=m.group(py?3:2),bound=m.group(py?4:3);
            boolean product=base.matches()&&base.group(1).equals(name)&&after.equals(")");
            if(product||before.isEmpty()&&after.isEmpty()||before.equals("(")&&after.equals(")")){
                String yes=m.group(py?1:4),no=m.group(5),test=name+" "+op+" "+bound;
                String term=product?name+" * "+base.group(2)+" "+base.group(3)+" ":"";
                String target=name.equals("choice")?"picked":"choice";
                String block=py?"if "+test+":\n    "+target+" = "+yes+"\nelse:\n    "+target+" = "+no:
                        "int "+target+";\nif ("+test+") {\n    "+target+" = "+yes+";\n} else {\n    "+target+" = "+no+";\n}";
                String last=term+target;
                if(row.startsWith("return "))block+="\nreturn "+last+(py?"":";");
                else if(product)block+="\n"+(py?"# ":"// ")+last;
                int k=Integer.parseInt(bound);
                var trials=new ArrayList<Trial>();
                for(int n=k-1;n<=k+1;n++){
                    boolean hit=switch(op){
                        case ">="->n>=k;case "<="->n<=k;case "=="->n==k;
                        case "!="->n!=k;case ">"->n>k;default->n<k;
                    };
                    long value=Long.parseLong(hit?yes:no);
                    if(product)value=(long)n*Integer.parseInt(base.group(2))+(base.group(3).equals("-")?-value:value);
                    if(!py&&(value<Integer.MIN_VALUE||value>Integer.MAX_VALUE||
                            product&&(long)n*Integer.parseInt(base.group(2))>Integer.MAX_VALUE))return null;
                    trials.add(new Trial(n,hit,value));
                }
                // At equality, swapping an inclusive and exclusive bound selects the other arm.
                // Only report a hypothetical value when the same arithmetic model supports it.
                var at=trials.get(1);
                String opposite=switch(op){
                    case ">="->">";case ">"->">=";case "<="->"<";case "<"->"<=";case "=="->"!=";default->"==";
                };
                long other=Long.parseLong(at.yes()?no:yes);
                if(product)other=(long)k*Integer.parseInt(base.group(2))+(base.group(3).equals("-")?-other:other);
                Change change=py||other>=Integer.MIN_VALUE&&other<=Integer.MAX_VALUE?new Change(op,opposite,other):null;
                return new Lesson(py?"条件表达式":"三元条件运算符",
                    "判断 "+test+"。成立时取 "+yes+"，否则取 "+no+"。"+
                    (product?"再用 "+name+" × "+base.group(2)+(base.group(3).equals("-")?" 减去":" 加上")+"该值。":""),
                    block,List.copyOf(trials),name,test,change);
            }
        }
        if(py&&body.matches("[^\"'#]+\\sif\\s[^\"'#]+\\selse\\s[^\"'#]+"))
            return example("条件表达式","先判断 if 后的条件，仅对选中的分支求值。下方两种写法在此示例中等价。",
                "value = a if ready else b\n\nif ready:\n    value = a\nelse:\n    value = b");
        if(!py&&body.matches("[^\"'?:]+\\?[^\"'?:]+:[^\"'?:]+"))
            return example("三元条件运算符","先判断问号左侧的条件，仅对命中的分支求值。",
                "int x = ready ? 1 : 0;\n\nint x;\nif (ready) x = 1;\nelse x = 0;");
        if(row.matches("if\\b.*")||py&&row.startsWith("elif "))
            return example("条件判断","条件成立时执行分支。比较运算符决定是否包含边界值。",
                py?"if count >= 5:\n    discount = 2":"if (count >= 5) {\n    discount = 2;\n}");
        if(row.matches("for\\b.*"))
            return example("循环","每次迭代读取一个元素，并将累加结果保留到下一次迭代。",
                py?"total = 0\nfor n in [2, 3]:\n    total += n\n# total = 5":"int total = 0;\nfor (int n : new int[]{2, 3}) {\n    total += n;\n}\n// total = 5");
        if(row.matches("(?:try|catch|except|finally)\\b.*"))
            return example("异常处理","执行 try 中的语句时，如果出现匹配的异常，控制会转入对应的处理分支。示例中无效输入得到 0。",
                py?"try:\n    n = int(text)\nexcept ValueError:\n    n = 0":"int n;\ntry {\n    n = Integer.parseInt(text);\n} catch (NumberFormatException e) {\n    n = 0;\n}");
        if(row.matches("return\\b.*"))
            return example("返回值","return 结束当前调用，并将结果返回给调用方。",
                py?"def twice(n):\n    return n * 2\n\nresult = twice(3)  # 6":"int twice(int n) {\n    return n * 2;\n}\n// twice(3) → 6");
        if(ASSIGN.matcher(row).matches())
            return example("赋值","赋值语句先对右侧表达式求值，再将结果写入左侧变量。",
                    py?"count = 5\nready = count == 5  # True":"int count = 5;\nboolean ready = count == 5; // true");
        return null;
    }
}
