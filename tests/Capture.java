package habitat;

import javax.swing.*;
import java.nio.file.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import com.intellij.ide.ui.LafManager;
import com.intellij.openapi.fileEditor.FileEditorManager;

final class Capture {
    static void theme(boolean light) {
        var manager=LafManager.getInstance();
        manager.setCurrentLookAndFeel(light?manager.getDefaultLightLaf():manager.getDefaultDarkLaf(),false);
        manager.updateUI();
    }
    static void layout(Container c){
        c.doLayout();
        for(Component k:c.getComponents())if(k.isVisible()&&k instanceof Container cc)layout(cc);
    }
    static void paint(JComponent c,Path dest){
        int w=c.getWidth(),h=c.getHeight();
        if(w<10||h<10)throw new AssertionError("No real component bounds "+w+"x"+h);
        if(java.util.Set.of("writing.png","in-progress.png","editor-notes.png").contains(dest.getFileName().toString()))h=Math.min(h,Ink.s(370));
        int scale=w<=900?2:1;
        var img=new BufferedImage(w*scale,h*scale,BufferedImage.TYPE_INT_RGB);
        var g=img.createGraphics();g.scale(scale,scale);
        g.setColor(Ink.paper);g.fillRect(0,0,w,h);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        try{c.printAll(g);}finally{
            g.dispose();
        }
        try{ImageIO.write(img,"png",dest.toFile());}catch(Exception e){throw new RuntimeException(e);}
    }
    static void take(MapWindow.Panel p,Path dir,String name){
        if(name.equals("pause")||name.equals("decision")){
            paint(p.popupSurface,dir.resolve(name+".png"));return;
        }
        var desk=p.workbench;desk.sync();
        var orig=desk.getSize();String original=p.question.getText();
        for(int width:new int[]{360,252,460}){
            if(width==252&&name.equals("start"))p.question.setText("检查临界值是否按约定处理。\n请说明：四件、五件、六件的价格分别是多少？\n"+"也要考虑数量为零时的情况。".repeat(12));
            else p.question.setText(original);
            desk.setSize(width, width==252?560:740);
            for(int k=0;k<4;k++){desk.layoutMap();layout(desk);}
            var f=desk.box;
            var modes=desk.pair.getParent();var actions=desk.scope.getParent();
            if(modes.getX()+modes.getWidth()>actions.getX())
                throw new AssertionError("composer controls overlap "+name+" "+width+" / "+modes.getWidth()+" + "+actions.getWidth()+" > "+desk.controls.getWidth());
            if(f.getWidth()<200 || f.sc.getHeight()>180 || desk.send.getWidth()<25 || desk.send.getX()+desk.send.getWidth()>desk.send.getParent().getWidth()+1)
                throw new AssertionError("composer did not fit "+width+" / "+f.sc.getHeight()+" / "+f.getWidth());
            if(width==252&&name.equals("start")&&f.sc.getViewport().getViewSize().height<=f.sc.getHeight())throw new AssertionError("long text did not scroll");
            paint(desk,dir.resolve(name+"-"+width+".png"));
        }
        p.question.setText(original);desk.setSize(orig);desk.layoutMap();layout(desk);desk.revalidate();
    }
    static void atlas(MapWindow.Panel p,Path dir){
        var a=p.workbench.atlas;
        if(!a.ready||a.data.nodes.size()!=2)throw new AssertionError("missing initial map");
        a.expand();
        var page=FileEditorManager.getInstance(p.project).getSelectedEditor();
        if(!(page instanceof AtlasEditorProvider.Page rendered))throw new AssertionError("missing IDE map page "+page);
        var view=rendered.view;
        var host=view.host;
        host.setSize(840,460);layout(host);paint(host,dir.resolve("map.png"));
        if(view.hit.size()!=2)throw new AssertionError("map layout");
        a.navigate(a.data.nodes.getFirst());

    }
}
