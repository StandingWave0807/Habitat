package habitat;

import java.nio.file.*;
import java.io.IOException;
import java.util.*;
import static habitat.ProjectFiles.*;

public final class ProjectFilesTest {
    static void check(boolean ok,String s){if(!ok)throw new AssertionError(s);}
    public static void main(String[] args)throws Exception{
        var prompt="先删掉我们的测试所用的程序";
        check(review(prompt)&&review("清理这个项目里的测试样例")&&review("remove the test program"),"cleanup");
        check(!review("删除这段代码里的注释")&&!review("这个函数怎么跑？")&&wantsFiles("这个项目的入口文件在哪")&&!wantsFiles("你好呀"),"routing");
        Path root=Files.createTempDirectory("habitat-file-fixture-").toRealPath();
        try{
            var paths=List.of("Main.java","examples/Trial.java","tests/Smoke.java","test_math.py",
                    "build/test.py",".hidden/a.py","dist/script.js","pkg/token.py","node_modules/s.py",".idea/demo.java","game.bin","api_key.py");
            for(String s:paths){
                Path f=root.resolve(s);Files.createDirectories(f.getParent());Files.writeString(f,"print(1)");
            }
            for(String s:List.of("../x.py","/x.py","a\\b.py","c:/test.java","a/./test.py","bad\u202e.py","env/private.py"))
                check(!accepted(s),"not safe "+s);
            var result=scan(root,prompt,Set.of("Main.java"),"Main.java");
            check(result.items().size()==4,"excluded files "+result);
            var first=result.items().getFirst();
            check(first.name().equals("examples/Trial.java"),"examples priority");
            check(result.items().getLast().name().equals("Main.java"),"regular implementation last");
            check(scan(root,"请核对 Main.java",Set.of(),"").items().getFirst().name().equals("Main.java"),"file name");
            check(verify(root,first).equals(root.resolve(first.name())),"binding");
            Files.writeString(root.resolve(first.name()),"modified from another process");
            try{verify(root,first);throw new AssertionError("stale file accepted");}catch(IOException expected){}
            check(!Files.exists(root.resolve(".habitat")),"a scan must not write a map");
            System.out.println("ProjectFiles OK: request routing, ranking, closed files, exclusions, untrusted paths, stale selection.");
        }finally{
            try(var tree=Files.walk(root)){
                for(Path p:tree.sorted(Comparator.reverseOrder()).toList())if(p.startsWith(root))Files.deleteIfExists(p);
            }
        }
    }
}
