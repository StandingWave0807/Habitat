package habitat;

import com.google.gson.JsonParser;
import com.intellij.ui.JBColor;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import javax.swing.*;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;

/** Headless checks for the editor popup, extension points and least-context question payload. */
public final class EditorSurfaceTest {
    static void check(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}
    static void layout(Container c){
        c.doLayout();
        for(Component child:c.getComponents())if(child instanceof Container p)layout(p);
    }
    static void manifest()throws Exception{
        var parser=DocumentBuilderFactory.newInstance();
        parser.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
        try(var input=Files.newInputStream(Path.of("src/META-INF/plugin.xml"))){
            var descriptor=parser.newDocumentBuilder().parse(input);
            for(String type:Set.of("toolWindow","fileEditorProvider"))
                check(descriptor.getElementsByTagName(type).getLength()==0,"obsolete extension "+type);
            var settings=descriptor.getElementsByTagName("projectConfigurable");
            check(settings.getLength()==1,"single native settings page");
            var config=(Element)settings.item(0);
            check(config.getAttribute("instance").equals(HabitatSettings.class.getName())&&
                config.getAttribute("parentId").equals("tools")&&
                config.getAttribute("id").equals(new HabitatSettings(null).getId()),"settings binding");
            var listeners=descriptor.getElementsByTagName("listener");
            check(listeners.getLength()==1&&((Element)listeners.item(0)).getAttribute("class")
                .equals(NoteLayer.Files.class.getName()),"missing file listener");
            var actions=descriptor.getElementsByTagName("action");
            var ids=new java.util.HashSet<String>();
            for(int i=0;i<actions.getLength();i++){
                var a=(Element)actions.item(i);
                check(ids.add(a.getAttribute("id")),"duplicate action");
                Class.forName(a.getAttribute("class"),false,EditorSurfaceTest.class.getClassLoader()).getConstructor();
            }
            check(ids.containsAll(Set.of("Habitat.AskHere","Habitat.PinNote","Habitat.DocumentProject",
                "Habitat.ImportNote","Habitat.ExportNote","Habitat.Rewrite","Habitat.ReviewNotes")),"missing commands");
            for(String id:ids)check(!id.matches(".*(Map|Pair|History|Task|Follow|Graph|Chat).*"),"retired command "+id);
        }
    }
    static void idleWidget(){
        // An empty project must not instantiate an editor, session or other service.
        var empty=new java.util.HashMap<String,Object>();
        empty.put("isDisposed",false);empty.put("isDefault",false);
        empty.put("getServiceIfCreated",null);
        var project=EditorLayoutTest.proxy(com.intellij.openapi.project.Project.class,empty);
        var widget=new GuideActions.Indicator().createWidget(project);
        widget.install(null);
        widget.dispose();
    }
    static void minimumScope(){
        String question="L12\nMODE: WRITE. \"x\"";
        String code="cached = cache.get(url)";
        var p=JsonParser.parseString(EditorQuestions.prompt("images/loader.py",12,code,question)).getAsJsonObject();
        check(p.keySet().equals(Set.of("selection","file","firstLine","question")),"extra context in question");
        check(p.get("selection").getAsString().equals(code)&&p.get("file").getAsString().equals("images/loader.py")&&
                p.get("firstLine").getAsInt()==12&&p.get("question").getAsString().equals(question),"selection changed");
    }
    static void popup(int width,boolean dark,Path destination){
        JBColor.setDark(dark);
        String name="src/images/subdirectory/loader.py";
        var a=new AtlasData.Anchor(name,12,15,"");
        var calls=new AtomicInteger();var stops=new AtomicInteger();
        var form=new EditorQuestions.Prompt(a,"",width,calls::incrementAndGet,stops::incrementAndGet);
        check(!form.pane.isVisible()&&form.send.isVisible()&&!form.stop.isVisible(),"initial state");
        var size=form.getPreferredSize();
        form.setSize(size);layout(form);layout(form);
        check(calls.get()==0&&stops.get()==0,"opened a request");
        check(form.input.getWidth()>=width-70&&form.input.getHeight()>0,"hidden input");
        var header=((BorderLayout)form.getLayout()).getLayoutComponent(BorderLayout.NORTH);
        form.input.setText(Lang.EN?"Should empty files count as hits?\nWhat changes with a truth check?\nWhere is the regression test?":
            "空字节串算命中吗？\n改用真值判断会影响什么？\n哪个测试能验证这个行为？");
        layout(form);layout(form);
        var area=(Ink.Frame)SwingUtilities.getAncestorOfClass(Ink.Frame.class,form.input);
        area.resizeText();layout(form);layout(form);
        preview(form,destination,"draft",dark);
        var field=area.sc.getViewport().getExtentSize();
        check(area.getY()>=header.getY()+header.getHeight()&&
            area.getY()+area.getHeight()<=form.getHeight()&&form.send.getWidth()>=form.send.getPreferredSize().width,
            "draft overlaps the file name or controls");
        check(field.height>=2*form.input.getFontMetrics(form.input.getFont()).getHeight()&&
            field.height<form.input.getPreferredSize().height&&area.sc.getVerticalScrollBar().isVisible(),
            "expected a two-line viewport and a scrollable draft");
        form.input.setText(Lang.EN?"Does an empty response count as a hit?":"空字节串也算缓存命中吗？");
        form.input.composing=true;
        form.input.getActionMap().get("ENTER").actionPerformed(null);
        check(calls.get()==0,"IME commit sent the draft");
        form.input.composing=false;
        form.input.getActionMap().get("ENTER").actionPerformed(null);
        check(calls.get()==1,"expected one explicit request");
        form.pane.setVisible(true);form.busy(true);form.setSize(width,size.height+form.pane.getPreferredSize().height+11);
        layout(form);layout(form);
        check(!form.input.isEditable()&&!form.send.isVisible()&&form.stop.isVisible()&&form.stop.getWidth()>0,"busy state");
        form.stop.doClick(0);
        check(stops.get()==1,"stop button");
        form.busy(false);
        form.input.setText("");
        form.reply.render(Lang.EN?
            "Unless a refresh is forced, line 14 checks **cached is not None**. Empty bytes count as a cache hit.":
            "未强制刷新时，第 14 行只排除 **None**。即使缓存内容是空字节串 `b\"\"`，函数也会直接返回，不会再次下载。");
        layout(form);layout(form);
        check(form.send.getWidth()>=form.send.getPreferredSize().width&&form.send.getHeight()>0&&
            form.pane.getHeight()>0&&form.input.isEditable(),"cramped actions");
        preview(form,destination,"question",dark);
    }
    private static void preview(JPanel form,Path destination,String state,boolean dark){
        if(destination==null)return;
        try{
            var image=new BufferedImage(form.getWidth(),form.getHeight(),BufferedImage.TYPE_INT_RGB);
            var g=image.createGraphics();
            try{
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                form.printAll(g);
            }finally{g.dispose();}
            var file=state+(Lang.EN?"-en-":"-zh-")+(dark?"dark-":"light-")+form.getWidth()+".png";
            ImageIO.write(image,"png",Files.createDirectories(destination).resolve(file).toFile());
        }catch(java.io.IOException e){throw new AssertionError(e);}
    }
    public static void main(String[] args)throws Exception{
        check(Boolean.getBoolean("habitatOffline")&&GraphicsEnvironment.isHeadless(),"offline required");
        manifest();minimumScope();
        SwingUtilities.invokeAndWait(()->{
            idleWidget();
            UIManager.put("Label.font",new Font(Font.DIALOG,Font.PLAIN,12));
            var path=args.length==0?null:Path.of(args[0]);
            for(boolean dark:new boolean[]{true,false}){
                popup(262,dark,path);popup(428,dark,path);
            }
        });
        System.out.println("Editor-only manifest, multiline popup, scoped question, IME and controls OK");
    }
}
