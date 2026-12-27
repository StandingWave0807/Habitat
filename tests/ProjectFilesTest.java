package habitat;

import java.nio.file.*;
import java.io.IOException;
import java.util.*;
import static habitat.ProjectFiles.*;

public final class ProjectFilesTest {
    static void check(boolean ok,String s){if(!ok)throw new AssertionError(s);}
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("habitat-file-fixture-").toRealPath();
        try{
            var paths=List.of("Main.java","examples/Trial.java","tests/Smoke.java","test_math.py",
                    "build/test.py",".hidden/a.py","dist/script.js","pkg/token.py","node_modules/s.py",".idea/demo.java","game.bin","api_key.py");
            for(String s:paths){
                Path f=root.resolve(s);Files.createDirectories(f.getParent());Files.writeString(f,"print(1)");
            }
            for(String s:List.of("../x.py","/x.py","a\\b.py","c:/test.java","a/./test.py","bad\u202e.py","env/private.py"))
                check(!accepted(s),"not safe "+s);
            var result=scan(root);
            check(result.items().size()==4,"excluded files "+result);
            var first=result.items().getFirst();
            check(first.name().equals("Main.java")&&result.items().equals(scan(root).items()),"stable order");
            for(var item:result.items())safePath(root,item.name());
            for(var name:List.of("build/test.py","../x.py","bad.py","./test.py","api_key.py")){
                try{safePath(root,name);throw new AssertionError("unsafe "+name);}catch(IOException expected){}
            }
            check(verify(root,first).equals(root.resolve(first.name())),"binding");
            Files.writeString(root.resolve(first.name()),"modified from another process");
            try{verify(root,first);throw new AssertionError("stale file accepted");}catch(IOException expected){}
            check(!Files.exists(root.resolve(".habitat")),"a scan must not write a map");
            System.out.println("ProjectFiles OK: deterministic scan, closed files, exclusions, untrusted paths, stale selection.");
        }finally{
            try(var tree=Files.walk(root)){
                for(Path p:tree.sorted(Comparator.reverseOrder()).toList())if(p.startsWith(root))Files.deleteIfExists(p);
            }
        }
    }
}
