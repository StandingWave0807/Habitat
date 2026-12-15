"""Fixed acceptance profiles. Only run inside a disposable copy, outside the editable project root."""
from pathlib import Path
import os
import sys
import subprocess
import tempfile
from unittest.mock import patch

studio = Path(__file__).resolve().parent
project = studio/'sample'

def cache():
    sys.path.insert(0,str(project/'example-luma'))
    from app import show_photo
    from images import loader
    from storage import DiskStore
    with tempfile.TemporaryDirectory() as d:
        photos=[]
        with patch.object(loader, "cache", DiskStore(Path(d))), patch.object(loader, "download", side_effect=[b"old",b"new",OSError("offline")]) as fetch:
            show_photo("same",photos.append)
            show_photo("same",photos.append)
            assert fetch.call_count==1, "normal read skipped cache"
            show_photo("same",photos.append,force_refresh=True)
            show_photo("same",photos.append)
            assert photos==[b"old",b"old",b"new",b"new"] and fetch.call_count==2, "successful refresh must replace cached bytes"
            try:
                loader.load_image("same",force_refresh=True)
            except OSError:
                pass
            else:
                raise AssertionError("download errors should propagate")
            assert loader.load_image("same")==b"new" and fetch.call_count==3, "do not discard previous cache after failing download"
    print("PASS Luma / hit / refresh / fallback preserved")
    import unittest
    report=unittest.TextTestRunner().run(unittest.defaultTestLoader.loadTestsFromName("test_loader"))
    if not report.wasSuccessful():sys.exit(1)

def stop(ide):
    oracle = r'''package habitat;
public final class InterruptionAcceptance {
    public static void main(String[] args) {
        java.util.List<String> errors=new java.util.ArrayList<>();
        for (String phrase:new String[]{"先等等～","等一下哈","先别写了，我要改方案","先停一下！","hold on","PAUSE","等等，看看这里","停一下","STOP"})
            if(!IdeTool.stopWords(phrase)) errors.add("missed: "+phrase);
        for (String phrase:new String[]{"为什么要暂停？","别停，继续","等待缓存","等一下就会刷新吗？","pause_count","stopwatch","hold online","先别写入缓存，为什么？"})
            if(IdeTool.stopWords(phrase)) errors.add("false positive: "+phrase);
        if(!errors.isEmpty())throw new AssertionError(String.join(" / ",errors));
        System.out.println("PASS Habitat / 17 stop and continue examples");
    }
}'''
    java=ide/'jbr/bin'
    classes=studio/'accepted-classes'
    classes.mkdir(exist_ok=True)
    ref=studio/'product.jar'
    cp=os.pathsep.join(map(str,[classes,ref,ide/'lib/*']))
    source=studio/'InterruptionAcceptance.java'
    source.write_text(oracle,encoding="utf8")
    result=subprocess.run([java/'javac.exe','-proc:none','-J-XX:ActiveProcessorCount=2','-encoding','UTF-8','-cp',cp,'-d',classes,
                project/'src/IdeTool.java',project/'tests/PairTest.java',source])
    if result.returncode:sys.exit(result.returncode)
    for test in ('InterruptionAcceptance','PairTest'):
        run=subprocess.run([java/'java.exe','-XX:ActiveProcessorCount=2','-DhabitatOffline=true','-Dfile.encoding=UTF-8','-cp',cp,"habitat."+test])
        if run.returncode:sys.exit(run.returncode)

if __name__=="__main__":
    assert sys.flags.isolated and sys.flags.dont_write_bytecode
    assert (studio/'product.jar').is_file() and (studio/'sample/.habitat/atlas.json').is_file()
    if sys.argv[1]=="cache":cache()
    elif sys.argv[1]=="stop":stop(Path(sys.argv[2]))
    elif sys.argv[1]=="wait" and studio.name!="studio-110-live":
        import time
        time.sleep(30)
    else:raise ValueError("Unknown run profile")

