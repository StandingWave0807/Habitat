package habitat;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.actionSystem.AnActionEvent;

/** A single language for all windows, prompts and parsers for the lifetime of this plugin instance. */
final class Lang {
    private Lang(){}
    private static final String KEY="habitat.language";
    private static final String DEFAULT=Lang.class.getResource("/META-INF/habitat-en")!=null?"en":"zh";
    static String preference(){
        if(com.intellij.openapi.application.ApplicationManager.getApplication()==null)return System.getProperty(KEY,DEFAULT);
        return PropertiesComponent.getInstance().getValue(KEY,DEFAULT);
    }
    static final boolean EN="en".equals(preference());
    static String t(String key){return EN?English.translate(key):key;}

    static void language(String code){
        if(!code.equals("en")&&!code.equals("zh"))throw new IllegalArgumentException();
        PropertiesComponent.getInstance().setValue(KEY,code);
    }

    // Only our own static templates pass through here. Never transform selections, replies or style samples.
    static String prompt(String template){
        if(!EN)return template;
        return template.replace("20 Chinese characters","40 English characters")
            .replace("a Chinese","an English").replace("Chinese","English")
            .replace("「重选」","Reselect").replace("【架构】","[Design]")
            .replace("未命中 → 拉取","Miss → fetch").replace("命中 → 直接返回","Hit → return")
            .replace("检查数量","Check quantity").replace("计算总价","Compute total")
            .replace("说明修改用途","Explain the effect of the change")
            .replace("下载抛出异常时，本次调用跳过缓存写入。","This call skips the cache write if the download throws.")
            .replace("文档版本不匹配时拒绝写入，保留本地修改。","A version mismatch blocks the write and preserves local edits.")
            .replace("下载正常返回后才调用缓存写入操作。","The cache write starts only after the download returns.")
            .replace("下载抛出异常时，本次调用跳过写入，异常向上传播。","A download exception propagates and skips the write.")
            .replace("调用 download(url)，将返回值赋给 data。","Assign the result of download(url) to data.")
            .replace("通过 cache.put(url, data) 写入数据。","Store data under url with cache.put(url, data).")
            .replace("代码翻译",t("代码翻译")).replace("依据不足",t("依据不足"));
    }

    static void action(AnActionEvent event,String title,String description){
        if(!EN)return;
        event.getPresentation().setText(title,false);
        event.getPresentation().setDescription(description);
    }
}
