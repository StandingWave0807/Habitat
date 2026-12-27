package habitat;

import com.intellij.openapi.editor.*;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.ui.popup.*;
import javax.swing.*;
import java.awt.*;
import java.util.List;
import static habitat.Ink.*;

/** Read-only source references and related tests for the selected note. */
final class ReadingLens {
    private JBPopup popup;
    JPanel panel;
    private Editor editor;
    private long stamp;
    private int width,line;
    private ProjectNotes.Note note;
    Key firstLink;
    private final NoteLayer layer;
    ReadingLens(NoteLayer layer){this.layer=layer;}
    void selected(Editor current){if(editor!=null&&editor!=current)close();}
    void changed(Document d){
        if(editor!=null&&editor.getDocument()==d)
            SwingUtilities.invokeLater(()->{if(editor!=null&&!valid())close();});
    }
    boolean visible(){return popup!=null&&!popup.isDisposed()&&popup.isVisible();}
    void close(){
        if(visible())popup.cancel();
        popup=null;editor=null;note=null;panel=null;firstLink=null;
    }
    void open(Editor ed,ProjectNotes.Note shown,int at){show(ed,shown,at,List.of());}
    void openTests(Editor ed,ProjectNotes.Note shown,int at,List<AtlasData.Anchor> tests){
        if(!tests.isEmpty())show(ed,shown,at,tests);
    }
    private void show(Editor ed,ProjectNotes.Note shown,int at,List<AtlasData.Anchor> tests){
        close();
        if(shown==null||ed==null||ed.isDisposed()||layer.dead||!ed.getContentComponent().isShowing())return;
        var d=ed.getDocument();
        var file=FileDocumentManager.getInstance().getFile(d);
        if(file==null||at<1||at>d.getLineCount())return;
        editor=ed;note=shown;stamp=d.getModificationStamp();line=at;
        int last=note.anchor().last();
        if(last>d.getLineCount()){close();return;}
        var view=ed.getScrollingModel().getVisibleArea();
        width=Math.max(s(218),Math.min(s(408),view.width-s(36)));
        panel=new JPanel(new BorderLayout(0,s(10)));panel.setBackground(paper);
        panel.setBorder(pad(13,15,12,15));
        panel.add(heading("book",tests.isEmpty()?Lang.t("实现依据"):(Lang.EN?"Related tests":"相关测试"),file.getName()+"   L"+line+(last==line?"":"–"+last)),BorderLayout.NORTH);
        if(tests.isEmpty())pausedFrame();
        references(tests);
        var built=JBPopupFactory.getInstance().createComponentPopupBuilder(panel,firstLink)
                .setRequestFocus(true).setMovable(true).setResizable(true).setCancelOnClickOutside(true)
                .setBorderColor(Ink.line).createPopup();
        popup=built;
        built.addListener(new JBPopupListener(){
            @Override public void onClosed(LightweightWindowEvent event){
                if(popup==built){popup=null;close();}
            }
        });
        var xy=ed.offsetToXY(d.getLineStartOffset(at-1));
        xy.x=Math.max(view.x,Math.min(xy.x,view.x+view.width-panel.getPreferredSize().width));
        xy.y=Math.max(view.y,Math.min(xy.y+ed.getLineHeight(),view.y+view.height-panel.getPreferredSize().height));
        built.show(new com.intellij.ui.awt.RelativePoint(ed.getContentComponent(),xy));
    }
    // Navigate within an already paused debugger. No new process, evaluation or sample collection.
    private void pausedFrame(){
        var session=com.intellij.xdebugger.XDebuggerManager.getInstance(layer.project).getCurrentSession();
        if(session==null||!session.isSuspended())return;
        var pos=session.getCurrentPosition();
        if(pos==null||pos.getLine()<0||!pos.getFile().isValid())return;
        var bar=clear(new BorderLayout(0,s(4)));
        String location=pos.getFile().getName()+"  L"+(pos.getLine()+1);
        var frame=new Key(Lang.t("定位当前栈帧"),"target",location,27,()->{
            if(!valid()||session!=com.intellij.xdebugger.XDebuggerManager.getInstance(layer.project).getCurrentSession()
                ||!session.isSuspended()){close();return;}
            close();session.showExecutionPoint();
        });
        bar.add(frame,BorderLayout.WEST);
        bar.add(prose(location+Lang.t("  ·  核对调用栈、局部变量和异常。"),width-s(36)),BorderLayout.SOUTH);
        panel.add(bar,BorderLayout.SOUTH);
    }
    private boolean valid(){
        return !layer.dead&&editor!=null&&!editor.isDisposed()&&editor.getDocument().getModificationStamp()==stamp;
    }
    private void jump(int n){
        if(!valid()){close();return;}
        var ed=editor;
        int at=ed.getDocument().getLineStartOffset(n-1);
        close();
        EditorContext.unfoldAt(ed,at);
        EditorContext.navigate(ed,at,layer.project);
        ed.getContentComponent().requestFocusInWindow();
    }
    private void push(JPanel parent,JComponent item,int gap){
        item.setAlignmentX(Component.LEFT_ALIGNMENT);
        parent.add(item);
        if(gap>0)parent.add(Box.createVerticalStrut(s(gap)));
    }
    private JTextArea prose(String value,int available){
        var t=new JTextArea(value);
        t.setLineWrap(true);t.setWrapStyleWord(true);t.setEditable(false);
        t.setOpaque(false);t.setBorder(null);t.setForeground(text);t.setFont(font(13,false));
        t.setSize(available,Short.MAX_VALUE);
        return t;
    }
    private Key link(String caption,int n){
        var k=new Key(caption,null,Lang.t("定位到源码第 ")+n+Lang.t(" 行"),25,()->jump(n));
        k.on(true);if(firstLink==null)firstLink=k;return k;
    }
    private void references(List<AtlasData.Anchor> onlyTests){
        var list=clear(null);list.setLayout(new BoxLayout(list,BoxLayout.Y_AXIS));
        int room=width-s(42);
        if(onlyTests.isEmpty()){
            boolean exact=note.evidence()!=null;
            String id=note.anchor().digest();
            String warning=layer.review.changed().contains(id)
                ?(Lang.EN?"The enclosing code changed. Review the condition.":"外层代码已变化，请核对这段逻辑的生效条件。")
                :layer.review.checks().get(id);
            if(warning!=null){
                var detail=prose(warning.strip().replaceFirst("·$","").stripTrailing(),room);
                detail.setForeground(amber);push(list,detail,7);
            }
            if(note.automatic()||exact){
                String caption=(note.automatic()?(Lang.EN?"AI · ":"AI 生成 · "):"")+
                    (Lang.EN?"Source references only · Behavior unverified":"源码定位 · 行为未经验证");
                var origin=prose(caption,room);
                origin.setFont(font(12,false));origin.setForeground(muted);
                push(list,origin,6);
            }
            if(!exact){
                var header=row();
                header.add(link("L"+line+(line==note.anchor().last()?"":"–"+note.anchor().last())+" ↗",line));
                header.add(label(Lang.t("  整段关联"),11,muted,false));push(list,header,8);
            }
            List<String> parts=note.prose().lines().toList();
            for(int i=0;i<parts.size();i++){
                var r=clear(new BorderLayout(s(8),0));int space=room;
                var block=clear(new BorderLayout());
                if(exact){
                    int n=note.lineFor(i);
                    var ref=link("L"+n+" ↗",n);
                    block.add(ref,BorderLayout.NORTH);r.add(block,BorderLayout.WEST);
                    space-=ref.getPreferredSize().width+s(8);
                }
                var t=prose(parts.get(i),space);
                t.setBorder(pad(3,0,3,0));r.add(t);
                push(list,r,3);
            }
        }
        var tests=onlyTests.isEmpty()?layer.relatedTests(note):onlyTests;
        if(!tests.isEmpty()){
            var head=label(Lang.EN?"Tests for this feature":"所在功能的测试",11,muted,true);
            if(onlyTests.isEmpty()){head.setBorder(pad(6,0,0,0));push(list,head,3);}
            for(var a:tests){
                String title=a.label().isBlank()?a.path():a.label();
                var test=new Key(fit(head.getFontMetrics(font(12,false)),title,room-s(22)),null,
                        (Lang.EN?"Open test · ":"定位测试 · ")+a.caption(),24,()->{
                    if(!valid()){close();return;}
                    close();layer.openTest(a);
                });
                test.on(true);if(firstLink==null)firstLink=test;push(list,test,0);
            }
        }
        var scroll=Ink.scroll(list);
        int h=Math.min(Math.max(s(96),editor.getScrollingModel().getVisibleArea().height-s(142)),
                Math.min(s(420),list.getPreferredSize().height+s(4)));
        scroll.setPreferredSize(new Dimension(width-s(30),h));
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        panel.add(scroll,BorderLayout.CENTER);
    }
}
