package habitat;

import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.editor.*;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.ui.popup.*;
import javax.swing.*;
import java.awt.*;
import java.util.List;
import static habitat.Ink.*;

/** A read-only popup shared by saved guides and the editor's line action. No transport. */
public final class ReadingLens {
    public static final class Here extends DumbAwareAction {
        @Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.EDT;}
        @Override public void update(AnActionEvent e){
            var ed=e.getData(CommonDataKeys.EDITOR);
            var f=ed==null?null:FileDocumentManager.getInstance().getFile(ed.getDocument());
            e.getPresentation().setEnabledAndVisible(e.getProject()!=null&&f!=null&&
                    (f.getName().endsWith(".java")||f.getName().endsWith(".py")));
        }
        @Override public void actionPerformed(AnActionEvent e){
            var ed=e.getData(CommonDataKeys.EDITOR);
            if(ed==null||ed.isDisposed()||ed.getProject()==null)return;
            int n=ed.getDocument().getLineNumber(ed.getCaretModel().getOffset())+1;
            ed.getProject().getService(NoteLayer.class).lens.open(ed,null,n);
        }
    }
    private boolean pro(){return layer.experience==Experience.PRO;}
    private JBPopup popup;
    JPanel panel;
    private Editor editor;
    private long stamp;
    private int width,line;
    private ProjectNotes.Note note;
    private Lesson lesson;
    Key firstLink,syntax;
    private int lessonLine;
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
        popup=null;editor=null;note=null;lesson=null;panel=null;firstLink=null;syntax=null;
    }
    void open(Editor ed,ProjectNotes.Note shown,int at){
        close();
        if(ed==null||ed.isDisposed()||layer.dead||!ed.getContentComponent().isShowing())return;
        var d=ed.getDocument();
        var file=FileDocumentManager.getInstance().getFile(d);
        if(file==null||at<1||at>d.getLineCount())return;
        editor=ed;note=shown;stamp=d.getModificationStamp();line=at;
        int last=note==null?line:note.anchor().last();
        if(last>d.getLineCount()){close();return;}
        int best=-1;
        for(int n=line;n<=Math.min(last,line+79);n++){
            var start=d.getLineStartOffset(n-1);int end=d.getLineEndOffset(n-1);
            if(end-start>800)continue;
            var option=Lesson.read(file.getName(),d.getImmutableCharSequence().subSequence(start,end).toString());
            if(option==null)continue;
            int score=(option.trials().isEmpty()?0:8)+(note!=null&&note.lineFor(0)==n?4:0);
            if(score>best){best=score;lessonLine=n;lesson=option;}
        }
        var view=ed.getScrollingModel().getVisibleArea();
        width=Math.max(s(218),Math.min(s(408),view.width-s(36)));
        panel=new JPanel(new BorderLayout(0,s(10)));panel.setBackground(paper);
        panel.setBorder(pad(13,15,12,15));
        panel.add(heading("book",pro()?(note==null?"表达式分析":"实现依据"):note==null?"分析当前行":"说明详情",file.getName()+"   L"+line+(last==line?"":"–"+last)),BorderLayout.NORTH);
        var content=clear(null);content.setLayout(new BoxLayout(content,BoxLayout.Y_AXIS));
        if(note!=null&&lesson!=null&&(!pro()||!lesson.trials().isEmpty())){
            var context=new Key(pro()?"行为与约束":"说明依据",null,"对照说明与源码",27,()->show(false));
            syntax=new Key((pro()?lesson.trials().isEmpty()?"语义 · L":"边界值 · L":"语法 · L")+lessonLine,null,"查看当前行的语法分析",27,()->show(true));
            var switches=row();switches.add(segments(context,syntax));switches.add(Box.createHorizontalGlue());
            push(content,switches,10);
            panel.putClientProperty("context",context);
        }
        var body=clear(new BorderLayout());
        panel.putClientProperty("body",body);push(content,body,0);
        panel.add(content);
        pausedFrame();
        show(note==null);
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
        var frame=new Key(pro()?"定位当前栈帧":"定位暂停位置","target",location,27,()->{
            if(!valid()||session!=com.intellij.xdebugger.XDebuggerManager.getInstance(layer.project).getCurrentSession()
                ||!session.isSuspended()){close();return;}
            close();session.showExecutionPoint();
        });
        bar.add(frame,BorderLayout.WEST);
        bar.add(prose(pro()?location+"  ·  核对调用栈、局部变量和异常。":
            location+"  ·  在调试器中单步执行，对比变量值的变化。",width-s(36)),BorderLayout.SOUTH);
        panel.add(bar,BorderLayout.SOUTH);
    }
    private boolean valid(){
        return !layer.dead&&editor!=null&&!editor.isDisposed()&&editor.getDocument().getModificationStamp()==stamp;
    }
    private void jump(int n){
        if(!valid()){close();return;}
        var ed=editor;
        int at=ed.getDocument().getLineStartOffset(n-1);
        if(!layer.panels.isEmpty())layer.panels.getFirst().presence.bookmark();
        for(var p:layer.panels)p.follow.setSelected(false);
        close();
        Presence.unfoldAt(ed,at);
        ed.getCaretModel().moveToOffset(at);
        ed.getScrollingModel().scrollToCaret(ScrollType.MAKE_VISIBLE);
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
        var k=new Key(caption,null,"定位到源码第 "+n+" 行",25,()->jump(n));
        k.on(true);if(firstLink==null)firstLink=k;return k;
    }
    private void show(boolean teaching){
        if(!valid()){close();return;}
        if(syntax!=null){
            syntax.on(teaching);((Key)panel.getClientProperty("context")).on(!teaching);
        }
        var list=clear(null);list.setLayout(new BoxLayout(list,BoxLayout.Y_AXIS));
        int room=width-s(42);
        firstLink=null;
        if(teaching)explain(list,room);
        else{
            boolean exact=note.evidence()!=null;
            if(!exact){
                var header=row();
                header.add(link("L"+line+(line==note.anchor().last()?"":"–"+note.anchor().last())+" ↗",line));
                header.add(label("  整段关联",11,muted,false));push(list,header,8);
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
                push(list,r,pro()?3:7);
            }
        }
        var body=(JPanel)panel.getClientProperty("body");body.removeAll();
        var scroll=Ink.scroll(list);
        int h=Math.min(Math.max(s(96),editor.getScrollingModel().getVisibleArea().height-s(142)),
                Math.min(s(420),list.getPreferredSize().height+s(4)));
        scroll.setPreferredSize(new Dimension(width-s(30),h));
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        body.add(scroll);panel.revalidate();panel.repaint();
        if(visible())popup.pack(true,true);
    }
    private void explain(JPanel list,int room){
        if(lesson==null){
            push(list,prose(pro()?"当前语句超出本地语法分析范围。":"当前语句暂无本地示例。支持条件判断、循环、赋值和返回语句。",room),10);
            push(list,link("定位到 L"+line,line),0);return;
        }
        var top=row();top.add(label(lesson.title(),13,tint,true));top.add(Box.createHorizontalGlue());
        top.add(link("L"+lessonLine+" ↗",lessonLine));push(list,top,6);
        boolean numeric=!lesson.trials().isEmpty();
        if(pro()&&numeric){
            push(list,prose(Experience.boundary(lesson),room),8);
            trials(list,room);
            return;
        }
        push(list,prose(lesson.meaning(),room),12);
        push(list,label(numeric?"等价分支":"独立示例",11,muted,true),6);
        var code=prose(lesson.expanded(),room-s(20));
        code.setFont(new Font(Font.MONOSPACED,Font.PLAIN,s(12)));code.setWrapStyleWord(false);
        code.setOpaque(true);code.setBackground(field);code.setBorder(pad(8,10,8,10));
        push(list,code,10);
        if(numeric)trials(list,room);
    }
    private void trials(JPanel list,int room){
        var grid=clear(new GridLayout(0,3,s(4),s(3)));
        for(String x:List.of(lesson.subject(),lesson.expression(),"结果")){
            var title=label(Ink.fit(grid.getFontMetrics(font(11,false)),x,room/3-s(6)),11,muted,false);
            title.setToolTipText(x);grid.add(title);
        }
        for(var trial:lesson.trials()){
            grid.add(label(""+trial.input(),13,text,false));
            grid.add(label(trial.yes()?"成立":"不成立",12,trial.yes()?tint:sub,false));
            grid.add(label(""+trial.result(),13,text,true));
        }
        push(list,grid,9);
        push(list,label(pro()?"边界推演 · 未执行源码":"整数示例 · 未运行工程代码",11,muted,false),0);
    }
}
