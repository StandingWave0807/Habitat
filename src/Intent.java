package habitat;

import java.util.Locale;
import java.util.regex.Pattern;

/** Local hints for routing a draft. Only an explicit UI action can grant write access. */
enum Intent {
    ASK, HERE, DESIGN, CHANGE, PROJECT, CLARIFY, FILES, STOP, CONTINUE;

    private static final Pattern POINT=Pattern.compile("这里|这[一几]?[段处行块]|这儿|选[中区]|当前行|光标|\\b(here|this (line|block|selection))\\b");
    private static final Pattern QUESTION=Pattern.compile("为什么|什么原因|能否|可不可以|怎么|如何|能不能|是否|可否|建议|分析|讲解|解释|只问|看看|检查|[?？]|(?:吗|呢)[呀啊哦]*[。！! ]*$|\\b(why|explain|how|what|should|could|can|review)\\b");
    private static final Pattern NEGATIVE=Pattern.compile("先别|暂不|不[要必用许能可想]|不改|别动|先不|无需|不用|仅讨论|只讨论|只读|\\b(don't|do not|never|without)\\b");
    private static final Pattern PLAN=Pattern.compile("讨论|聊聊|设计|架构|规划|方案|构想|我们.{0,8}(?:加|做|建|开发)|\\b(design|plan|discuss)\\b");
    private static final Pattern WRITE=Pattern.compile("改成|改为|修改|改写|改掉|换成|修[复好]|重[构写]|替换|优化|实现|加上|增加|新增|新建|创建|添加|写个|写一个|补上|迁移|改(?:一下|改|下)|\\b(rewrite|change|replace|fix|implement|create|refactor|update|add)\\b");
    private static final Pattern WHOLE=Pattern.compile("跨文件|整个|全局|工程|项目|多个文件|所有|新建|创建|\\b(project|across|codebase|create)\\b");
    private static final Pattern AGAIN=Pattern.compile("^(?:请|那就|帮我)?(?:继续|恢复|接着|resume\\b|continue\\b)(?:刚才的?|刚刚的?|上次的?|之前的?|这个)?(?:任务|工作|写|改|做|开发|结对|实现)?(?:吧|啊|呀|喵|哦)?(?:[，,。！!~～\\s].*)?$",Pattern.DOTALL);

    private static boolean discussion(String q){
        return NEGATIVE.matcher(q).find()||QUESTION.matcher(q).find();
    }

    // A question about deletion is safe to discuss in read-only chat. Never use
    // its wording to skip the file review in a write-capable mode.
    static boolean fileReview(String text,boolean writing){
        return ProjectFiles.review(text)&&(writing||!discussion(text.strip().toLowerCase(Locale.ROOT)));
    }

    static Intent read(String text){return read(text,false);}
    static Intent read(String text,boolean writing){
        String q=text.strip().toLowerCase(Locale.ROOT);
        if(q.isEmpty())return ASK;
        if(IdeTool.stopWords(q))return STOP;
        if(fileReview(q,writing))return FILES;
        boolean here=POINT.matcher(q).find();
        if(!discussion(q)){
            if(AGAIN.matcher(q).matches())return CONTINUE;
            if(PLAN.matcher(q).find()&&!here&&!q.contains("直接实现"))return DESIGN;
            if(WRITE.matcher(q).find()||ProjectFiles.removal(q)){
                if(WHOLE.matcher(q).find())return PROJECT;
                if(here&&!q.matches(".*(?:改一下|改改|处理一下)[吧呀啊。!！~～ ]*$"))return CHANGE;
                return CLARIFY;
            }
        }
        return here?HERE:PLAN.matcher(q).find()?DESIGN:ASK;
    }
}
