package habitat;

import java.util.List;

/** Offline English mode uses the same persistence values, actions and evidence rules. */
public final class EnglishTest {
    static void check(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}
    static void rejected(String walkthrough){
        try{GuideDraft.readings("[Walkthrough]\nL2 "+walkthrough,"data = download(url)",2,true);}
        catch(IllegalArgumentException expected){return;}
        throw new AssertionError("Unexpected walkthrough: "+walkthrough);
    }
    public static void main(String[] args){
        check(Lang.EN,"English package");
        GuidePacketTest.contract();
        for(String label:List.of("取消","详情","查看说明与依据","生成代码翻译…","上一轮尚未结束"))
            check(!Lang.t(label).matches("(?s).*\\p{IsHan}.*"),"untranslated "+label);
        for(var state:CodexLogin.Result.values())
            check(!HabitatSettings.loginStatus(state).matches("(?s).*\\p{IsHan}.*"),"login "+state);
        for(String s:List.of(GuideDraft.RULES,GuidePolicy.QUALITY,GuidePolicy.instruction())){
            check(!s.contains("Chinese")&&!s.matches("(?s).*\\p{IsHan}.*"),"Mixed language in a prompt: "+s);
        }
        String response="[Habitat]\nL3 The cache write starts only after the download returns.\n"+
            "L2 A download exception propagates and skips the write.\n[Walkthrough]\n"+
            "L2 Assign the result of download(url) to data.\nL3 Store data under url with cache.put(url, data).";
        var result=GuideDraft.readings(response,"data = download(url)\ncache.put(url, data)",2,false);
        check(result.habitat().evidence().equals(List.of(3,2)),"wrong citation");
        check(result.translation().evidence().equals(List.of(2,3)),"wrong order");
        rejected("Assign the result of invented(url) to data.");
        rejected("download(url)");
        rejected("Return the previous value.");
        check(GuidePolicy.issue("download(url) → put(data)",List.of())!=null,"bare names");
        check(GuidePolicy.issue("Imagine a cache.",List.of())!=null,"filler");
        check(GuidePolicy.evidenceIssue("This handler catches all exceptions.","except IOError:")!=null,"exception");
        check(GuidePolicy.evidenceIssue("Returns an empty list.","return None")!=null,"return value");
        check(GuidePolicy.evidenceIssue("Returns an empty list.","return []")==null,"valid return");
        check(GuidePolicy.evidenceIssue("The discount starts at count > 3.","if count >= 3:")!=null,"boundary");
        System.out.println("English prompts, explanations, references and stored status values passed.");
    }
}
