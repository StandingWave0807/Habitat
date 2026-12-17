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
        if(java.util.Set.of("reading.png","preparing.png","waiting.png","overlap.png","live-expanded.png","writing.png","compact.png","in-progress.png","editor-notes.png","cursor-next.png","cursor-stop.png").contains(dest.getFileName().toString()))h=Math.min(h,Ink.s(370));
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
        for(int width:desk.library.showing()||name.equals("chat")||name.equals("topics")||name.equals("start")||name.equals("intro")||name.equals("auth")||name.equals("ready")||name.equals("pro-start")||name.equals("pro-map")||name.equals("confirm")||name.equals("pair-start")||name.equals("pair-write")?new int[]{360,252,206,460}:new int[]{360,252,460}){
            if(width==252&&name.equals("start"))p.question.setText("检查边界条件是否与约定一致。\n现有测试能否区分单次扣减与按倍数扣减？\n"+"请核对零值和临界值的覆盖范围。".repeat(12));
            else p.question.setText(original);
            desk.setSize(width, width==252?560:740);
            for(int k=0;k<4;k++){desk.layoutMap();layout(desk);}
            if(!desk.library.showing()&&desk.top.isVisible()){
                var header=desk.options.getParent();
                int end=0;
                for(var widget:header.getComponents()){
                    if(!widget.isVisible())continue;
                    if(widget.getX()<end||widget.getX()+widget.getWidth()>header.getWidth())
                        throw new AssertionError("clipped project header "+name+" "+width+" / "+widget.getX()+"+"+widget.getWidth()+">"+header.getWidth());
                    end=widget.getX()+widget.getWidth();
                }
            }
            if(desk.library.showing()){
                var lib=desk.library;
                if(desk.top.isVisible())throw new AssertionError("duplicate header in book");
                if(lib.getHeight()<Ink.s(130)||lib.getWidth()!=desk.getWidth()||!desk.steerStop.isVisible()&&p.agentActive())
                    throw new AssertionError("book covered the composer or stop action "+name+" "+width);
                if(lib.categories.isVisible())for(var tab:lib.tabs){
                    if(tab.getWidth()<tab.getFontMetrics(tab.getFont()).stringWidth(tab.getText())+Ink.s(4))
                        throw new AssertionError("cropped category "+tab.getText()+" "+width);
                }
                int bottom=0;
                for(var child:lib.column.getComponents()){
                    if(child.getY()<bottom||child.getWidth()<=0||child.getX()+child.getWidth()>lib.column.getWidth())
                        throw new AssertionError("book content outside viewport "+name+" "+width);
                    bottom=child.getY()+child.getHeight();
                }
            }
            var f=desk.box;
            var modes=desk.access.getParent();var actions=desk.scope.getParent();
            if(desk.top.isVisible()&&desk.header.isVisible()&&!desk.chats.listOpen()&&desk.header.getHeight()>Ink.s(37))
                throw new AssertionError("chat toolbar is not one row: "+desk.header.getHeight());
            if(desk.top.isVisible()&&desk.header.isVisible()&&Session.validId(p.session.id())&&
                    (desk.chatToggle.getWidth()<desk.chatToggle.getPreferredSize().width||
                        !desk.chatToggle.getText().endsWith(p.session.id().substring(28))))
                throw new AssertionError("session identity clipped "+width+" / "+desk.chatToggle.getWidth());
            if(desk.models.button.getParent()!=modes||!desk.models.button.isVisible()||
                desk.models.button.getX()+desk.models.button.getWidth()>modes.getWidth())
                throw new AssertionError("model button outside composer "+name+" "+width);
            if(modes.getX()+modes.getWidth()>actions.getX())
                throw new AssertionError("composer controls overlap "+name+" "+width+" / "+modes.getWidth()+" + "+actions.getWidth()+" > "+desk.controls.getWidth());
            if(f.getWidth()<Math.min(200,width-Ink.s(20)) || f.sc.getHeight()>180 || desk.send.isVisible()&&(desk.send.getWidth()<25 || desk.send.getX()+desk.send.getWidth()>desk.send.getParent().getWidth()+1))
                throw new AssertionError("composer did not fit "+width+" / "+f.sc.getHeight()+" / "+f.getWidth());
            if(width==252&&name.equals("start")&&f.sc.getViewport().getViewSize().height<=f.sc.getHeight())throw new AssertionError("long text did not scroll");
            if(name.equals("topics")){
                var chats=desk.chats;
                var view=chats.list.getViewport();
                if(chats.index.getWidth()>view.getExtentSize().width||desk.feed.getHeight()<Ink.s(65))
                    throw new AssertionError("topic list overflow "+width+" / "+chats.index.getWidth()+" vs "+view.getExtentSize()+" feed "+desk.feed.getHeight());
                var first=(Container)chats.index.getComponent(0);
                var jump=first.getComponent(1);
                if(jump.getWidth()<Ink.s(24)||jump.getX()+jump.getWidth()>first.getWidth())
                    throw new AssertionError("hidden topic link "+width);
                var fm=jump.getFontMetrics(jump.getFont());
                var at=Ink.fitLocation(fm,"a-very-long-unbroken-source-name.java  L123",Ink.s(80));
                if(!at.endsWith("L123")||fm.stringWidth(at)>Ink.s(80))throw new AssertionError(at);
            }
            if(java.util.Set.of("intro","auth","ready").contains(name)){
                var first=desk.firstRun;
                if(!first.isVisible()||first.getHeight()<Ink.s(65))throw new AssertionError("missing login UI "+width);
                for(var button:new JButton[]{first.action,first.secondary}){
                    if(button.isVisible()&&(button.getWidth()<button.getPreferredSize().width||
                            button.getX()+button.getWidth()>button.getParent().getWidth()))
                        throw new AssertionError("login clipped "+width+" "+button.getText());
                }
            }
            if(name.equals("chat")){
                if(desk.chats.prior.getHeight()<=0||desk.exchange.getY()<desk.chats.prior.getHeight()||
                        desk.header.getHeight()<=0||!desk.timeline.isVisible()||desk.connection.isVisible())
                    throw new AssertionError("history overlap or hidden navigation "+width);
            }
            if(name.equals("pair-write")){
                var view=desk.feed.getViewport();
                int bottom=Math.max(0,desk.body.getHeight()-view.getHeight());
                if(view.getViewPosition().y!=bottom)
                    throw new AssertionError("new reply scrolled away "+width+" / "+view.getViewPosition().y+" vs "+bottom);
                if(bottom>Ink.s(45)){
                    view.setViewPosition(new Point(0,Ink.s(12)));
                    layout(desk);
                    if(view.getViewPosition().y!=Ink.s(12))throw new AssertionError("jumped while reading");
                    view.setViewPosition(new Point(0,bottom));
                }
            }
            if(name.equals("pro-start")||name.equals("pro-map")){
                if(desk.fold.iconOnly||!desk.browse.getText().isEmpty()||desk.scope.iconOnly!=(width<Ink.s(265))
                    ||desk.header.isVisible())throw new AssertionError("layout failed to adapt "+width);
                for(var key:new Ink.Key[]{desk.fold,desk.browse,desk.scope,desk.options})
                    if(key.getWidth()<key.getPreferredSize().width)throw new AssertionError("button clipped "+width+" / "+key.getText());
            }
            if(name.equals("pro-start")&&p.question.getText().isEmpty()){
                int line=f.entry.getFontMetrics(f.entry.getFont()).getHeight();
                if(f.sc.getHeight()<line||f.sc.getHeight()>=line*2)
                    throw new AssertionError("empty composer expected a single line "+f.sc.getHeight());
            }
            paint(desk,dir.resolve(name+"-"+width+".png"));
            if(name.equals("pro-map")){
                var mini=desk.atlas.mini;
                if(mini.hit.size()!=4)throw new AssertionError("expected four clickable nodes "+width+" / "+mini.hit.size());
                var bounds=new Rectangle(0,0,mini.getWidth(),mini.getHeight());
                for(var r:mini.hit.values()){
                    if(!bounds.contains(r)||r.height<60)throw new AssertionError("bad map bounds "+width+" / "+r);
                    var center=new java.awt.event.MouseEvent(mini,java.awt.event.MouseEvent.MOUSE_MOVED,
                        System.currentTimeMillis(),0,(int)r.getCenterX(),(int)r.getCenterY(),0,false);
                    if(mini.at(center)==null||mini.hit.get(mini.at(center))!=r)throw new AssertionError("node hit changed");
                    for(var other:mini.hit.values())if(other!=r&&r.intersects(other))
                        throw new AssertionError("overlapping nodes "+width);
                }
            }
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
