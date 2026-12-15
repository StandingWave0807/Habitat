package habitat;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.*;
import java.util.regex.Pattern;
import static java.nio.file.FileVisitResult.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Local metadata only. Neither prompts nor model output are used as file paths. */
final class ProjectFiles {
    static final int MAX_FILES=12, MAX_CHARS=250_000;
    static final Set<String> TYPES=Set.of("java","kt","kts","scala","py","pyi","go","rs","c","h","cpp","hpp",
            "cc","cs","swift","js","jsx","ts","tsx","mjs","vue","rb","php","sh","ps1","bat","cmd","sql","html");
    static final Set<String> EXCLUDE=Set.of("external","packages","deps","artifacts","coverage","cache",
            "tmp-cache","bower_components","libs","lib64","jdk","jre","__pypackages__");
    static final Pattern PRIVATE=Pattern.compile("(^|[./_-])(secrets?|credentials?|passwords?|private[-_]?keys?|tokens?|api[-_]?keys?)([./_-]|$)");
    static final Pattern REMOVE=Pattern.compile("删|清理|清除|移除|丢掉|扔掉|\\b(?:delete|remove|clean(?:up| up)?|trash)\\b");
    static final Pattern TEST=Pattern.compile("测试|样例|示例|演示|临时|试验|实验|调试|demo|example|test|sample|sandbox|scratch");
    static final Pattern REQUEST=Pattern.compile("项目|工程|源[码文]|代码|程序|文件|目录|模块|实现在哪|入口|找[出到下]|这个类|这段|这个函数|调用[链方]|\\b(?:project|codebase|source|files?|repo|implementation)\\b|\\.[a-z]{1,5}\\b");
    record Item(String name,long bytes,FileTime modified,Object key,String reason,int rank){}
    record Result(List<Item> items,boolean partial){}
    static boolean removal(String q){return REMOVE.matcher(q.toLowerCase(Locale.ROOT)).find();}
    static boolean wantsFiles(String q){
        String lower=q.toLowerCase(Locale.ROOT);
        return REQUEST.matcher(lower).find()||TEST.matcher(lower).find();
    }
    static boolean review(String q){
        String s=q.toLowerCase(Locale.ROOT);
        return removal(s)&&(TEST.matcher(s).find()||s.matches("(?s).*(文件|程序|脚本|源码|目录|\\bfiles?\\b|\\bprograms?\\b|\\bscripts?\\b|\\.[a-z]{1,5}\\b).*"));
    }
    static boolean accepted(String path){
        if(!AtlasData.relative(path)||path.codePoints().anyMatch(c->Character.isISOControl(c)||Character.getType(c)==Character.FORMAT))return false;
        String lower=path.toLowerCase(Locale.ROOT);
        if(PRIVATE.matcher(lower).find())return false;
        for(String part:lower.split("/"))if(skip(part))return false;
        String name=lower.substring(lower.lastIndexOf('/')+1);
        int dot=name.lastIndexOf('.');
        return dot>0&&TYPES.contains(name.substring(dot+1))&&!name.endsWith(".min.js")&&!name.endsWith(".generated.cs");
    }
    static boolean skip(String s){return s.startsWith(".")||AtlasData.SKIP.contains(s)||EXCLUDE.contains(s);}
    static Item describe(String name,BasicFileAttributes a,String q,Set<String> opened,String active){
        String lower=name.toLowerCase(Locale.ROOT);
        String leaf=name.substring(name.lastIndexOf('/')+1);
        String stem=leaf.substring(0,leaf.lastIndexOf('.'));
        int score=0;
        String reason="工程源码";
        boolean preferTests=TEST.matcher(q).find();
        String path="/"+lower;
        if(path.matches(".*/(examples?|example-[^/]+|samples?|demo[s]?|sandbox|playground|scratch|示例|样例)/.*")){
            reason="示例目录";score=90;
        }else if(path.matches(".*/(test|tests|testing|__tests__|androidtest|testfixtures|spec|测试)/.*")){
            reason="测试目录";score=72;
        }else if(stem.matches("(?i)(test|demo|sample|example|scratch|tmp|temp|smoke|sandbox)([._-].*|\\d*)?")||
                stem.matches(".*(Test|Tests|Spec|Demo|Sample|Example|Smoke|Lab)|(?:Test|Demo|Example|Sample)[A-Z].*")||
                lower.matches(".*[._-](test|spec|demo|sample)\\.[^.]+|.*/?test_[^/]+\\.[^.]+")||
                TEST.matcher(stem.replaceAll("[a-zA-Z]","")).find()){
            score=65;reason="测试或示例命名";
        }
        if(score>0&&!preferTests)score=1;
        if(opened.contains(name)){score+=6;if(score==6)reason="已打开";}
        if(name.equals(active)){score+=8;if(score<=14)reason="当前文件";}
        if(q.contains(leaf.toLowerCase(Locale.ROOT))){score+=200;reason="提到了文件名";}
        else if(stem.length()>=3&&q.contains(stem.toLowerCase(Locale.ROOT))){score+=35;reason="名称匹配";}
        return new Item(name,a.size(),a.lastModifiedTime(),a.fileKey(),reason,score);
    }
    static Result scan(Path directory,String query,Set<String> opened,String current)throws IOException{
        Path root=directory.toRealPath();
        if(!Files.isDirectory(root))throw new IOException("无法访问工程目录");
        var found=new ArrayList<Item>();String q=query.toLowerCase(Locale.ROOT);
        class Walker extends SimpleFileVisitor<Path>{
            boolean partial;
            int seen;
            boolean limit(){
                if(++seen>16000||found.size()>=2000||Thread.currentThread().isInterrupted()){partial=true;return true;}
                return false;
            }
            @Override public FileVisitResult preVisitDirectory(Path d,BasicFileAttributes a){
                if(limit())return TERMINATE;
                if(!root.equals(d)&&(skip(d.getFileName().toString().toLowerCase(Locale.ROOT))||a.isOther()||a.isSymbolicLink()))return SKIP_SUBTREE;
                return CONTINUE;
            }
            @Override public FileVisitResult visitFileFailed(Path f,IOException e){partial=true;return CONTINUE;}
            @Override public FileVisitResult visitFile(Path f,BasicFileAttributes a){
                if(limit())return TERMINATE;
                if(a.isDirectory()){partial=true;return CONTINUE;}
                if(!a.isRegularFile()||a.isOther()||a.isSymbolicLink())return CONTINUE;
                String name=root.relativize(f).toString().replace('\\','/');
                if(!accepted(name))return CONTINUE;
                if(a.size()>MAX_CHARS*4L){partial=true;return CONTINUE;}
                found.add(describe(name,a,q,opened,current));return CONTINUE;
            }
        }
        var walker=new Walker();
        Files.walkFileTree(root,EnumSet.noneOf(FileVisitOption.class),20,walker);
        found.sort(Comparator.comparingInt(Item::rank).reversed().thenComparing(Item::name));
        return new Result(List.copyOf(found),walker.partial);
    }
    /** Recheck every component and the exact file the user reviewed, including after confirmation. */
    static Path verify(Path directory,Item item)throws IOException{
        if(!accepted(item.name))throw new IOException("不支持的路径");
        Path root=directory.toRealPath(),p=root;
        for(String part:item.name.split("/")){
            p=p.resolve(part);
            var a=Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(a.isOther()||a.isSymbolicLink())throw new IOException("跳过链接");
        }
        var a=Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!a.isRegularFile()||!p.toRealPath().equals(p)||!p.startsWith(root)||a.size()!=item.bytes||
                !a.lastModifiedTime().equals(item.modified)||!Objects.equals(a.fileKey(),item.key))throw new IOException("文件已变化");
        return directory.resolve(item.name).normalize();
    }
}
