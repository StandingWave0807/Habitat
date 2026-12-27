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
    static final int MAX_CHARS=250_000;
    static final Set<String> TYPES=Set.of("java","kt","kts","scala","py","pyi","go","rs","c","h","cpp","hpp",
            "cc","cs","swift","js","jsx","ts","tsx","mjs","vue","rb","php","sh","ps1","bat","cmd","sql","html");
    static final Set<String> EXCLUDE=Set.of("external","packages","deps","artifacts","coverage","cache",
            "tmp-cache","bower_components","libs","lib64","jdk","jre","__pypackages__");
    static final Pattern PRIVATE=Pattern.compile("(^|[./_-])(secrets?|credentials?|passwords?|private[-_]?keys?|tokens?|api[-_]?keys?)([./_-]|$)");
    record Item(String name,long bytes,FileTime modified,Object key){}
    record Result(List<Item> items,boolean partial){}
    static void safePath(Path base,String file)throws IOException{
        if(!ProjectFiles.accepted(file))throw new IOException(Lang.t("不支持的源码路径"));
        Path root=base.toRealPath(),p=root;
        for(String part:file.split("/")){
            if(!part.equals(part.strip())||part.endsWith(".")||part.matches("(?i)(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?"))
                throw new IOException(Lang.t("不支持的路径分量"));
            p=p.resolve(part);
            var a=Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(a.isSymbolicLink()||a.isOther()||!p.toRealPath().equals(p)||!p.startsWith(root))
                throw new IOException(Lang.t("跳过链接或越界路径"));
        }
        if(!Files.isRegularFile(p,NOFOLLOW_LINKS)||Files.size(p)>ProjectFiles.MAX_CHARS*4L)
            throw new IOException(Lang.t("文件不可用或过大"));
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
    static Item describe(String name,BasicFileAttributes a){
        return new Item(name,a.size(),a.lastModifiedTime(),a.fileKey());
    }
    static Result scan(Path directory)throws IOException{
        Path root=directory.toRealPath();
        if(!Files.isDirectory(root))throw new IOException(Lang.t("无法访问工程目录"));
        var found=new ArrayList<Item>();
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
                found.add(describe(name,a));return CONTINUE;
            }
        }
        var walker=new Walker();
        Files.walkFileTree(root,EnumSet.noneOf(FileVisitOption.class),20,walker);
        found.sort(Comparator.comparing(Item::name));
        return new Result(List.copyOf(found),walker.partial);
    }
    /** Recheck every component and the exact file the user reviewed, including after confirmation. */
    static Path verify(Path directory,Item item)throws IOException{
        if(!accepted(item.name))throw new IOException(Lang.t("不支持的路径"));
        Path root=directory.toRealPath(),p=root;
        for(String part:item.name.split("/")){
            p=p.resolve(part);
            var a=Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(a.isOther()||a.isSymbolicLink())throw new IOException(Lang.t("跳过链接"));
        }
        var a=Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!a.isRegularFile()||!p.toRealPath().equals(p)||!p.startsWith(root)||a.size()!=item.bytes||
                !a.lastModifiedTime().equals(item.modified)||!Objects.equals(a.fileKey(),item.key))throw new IOException(Lang.t("文件已变化"));
        return directory.resolve(item.name).normalize();
    }
}
