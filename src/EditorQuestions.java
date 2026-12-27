package habitat;

import com.google.gson.Gson;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.ui.popup.JBPopup;
import java.awt.*;
import java.util.Map;
import javax.swing.*;
import static habitat.Ink.*;

/** Ask about exactly one range. The answer is temporary, selectable and never saved automatically. */
public final class EditorQuestions {
    public static final class Ask extends DumbAwareAction {
        @Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.EDT;}
        @Override public void update(AnActionEvent event){
            Lang.action(event,"Ask about this code…","Read only the selected code or the current line");
            var ed=event.getData(CommonDataKeys.EDITOR);
            event.getPresentation().setEnabledAndVisible(event.getProject()!=null&&ed!=null&&!ed.isDisposed()&&!ed.isViewer());
        }
        @Override public void actionPerformed(AnActionEvent event){
            var ed=event.getData(CommonDataKeys.EDITOR);var project=event.getProject();
            if(project!=null&&ed!=null&&!project.isDisposed())open(project.getService(NoteLayer.class),ed,null,"");
        }
    }
    public static final class Pin extends DumbAwareAction {
        @Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.EDT;}
        @Override public void update(AnActionEvent event){
            Lang.action(event,"Add or edit note…","Save a note above this code in .habitat/project.hab");
            var ed=event.getData(CommonDataKeys.EDITOR);
            event.getPresentation().setEnabledAndVisible(event.getProject()!=null&&ed!=null&&!ed.isDisposed()&&!ed.isViewer());
        }
        @Override public void actionPerformed(AnActionEvent event){
            var ed=event.getData(CommonDataKeys.EDITOR);var project=event.getProject();
            if(ed!=null&&project!=null&&!project.isDisposed())project.getService(NoteLayer.class).pin(ed,null);
        }
    }
    static void open(NoteLayer layer,Editor ed,AtlasData.Anchor block,String initial){
        if(!GuideActions.idle(layer)||!EditorContext.available(layer,ed))return;
        var d=ed.getDocument();var sel=ed.getSelectionModel();
        int first=d.getLineNumber(ed.getCaretModel().getOffset());
        int lo=sel.hasSelection()?sel.getSelectionStart():d.getLineStartOffset(first);
        int hi=sel.hasSelection()?sel.getSelectionEnd():d.getLineEndOffset(first);
        if(block!=null){
            if(block.first()<1||block.last()<block.first()||block.last()>d.getLineCount())return;
            lo=d.getLineStartOffset(block.first()-1);hi=d.getLineEndOffset(block.last()-1);
        }
        var target=EditorContext.capture(layer,ed,lo,hi);
        if(target==null){layer.error(Lang.t("请在受信任的工程中选择 1 至 12000 个字符的源码"));return;}
        var path=EditorContext.relative(layer,target.file());
        if(block!=null&&!block.path().equals(path))return;
        var at=target.anchor(path);
        if(at==null)return;
        new EditorQuestions(layer,target,at,initial);
    }
    static String prompt(String path,int first,String selection,String question){
        return new Gson().toJson(Map.of("question",question,"file",path,"firstLine",first,"selection",selection));
    }
    private final NoteLayer layer;
    private final EditorContext.Selection target;
    private final EditorContext.Range range;
    private final AtlasData.Anchor at;
    static final class Prompt extends JPanel {
        final Entry input=new Entry(Lang.EN?"Ask about this code…":"询问这段代码…");
        final Reply reply=new Reply(text);
        final Key send,stop;
        final JScrollPane pane;
        Prompt(AtlasData.Anchor at,String initial,int width,Runnable submit,Runnable cancel){
            super(new BorderLayout(0,s(9)));
            setBackground(paper);setBorder(pad(13,15,10,15));
            add(heading("spark","Codex",at.range()),BorderLayout.NORTH);
            pane=scroll(reply);pane.setPreferredSize(new Dimension(width,Math.max(s(84),reply.getFontMetrics(font(13,false)).getHeight()*4+s(12))));pane.setVisible(false);
            add(pane,BorderLayout.CENTER);
            var actions=row();
            stop=new Key(Lang.t("停止"),null,Lang.t("停止"),28,cancel);
            stop.setVisible(false);
            var hint=label(Lang.EN?"Read only":"只读",12,muted,false);
            send=new Key(Lang.EN?"Ask":"提问","send",Lang.EN?"Send this range and question":"仅发送当前范围和问题",30,submit);
            send.primary=true;
            actions.add(hint);actions.add(Box.createHorizontalGlue());actions.add(stop);actions.add(send);
            input.setText(initial);input.shortcuts(()->send.doClick(0));
            // The native popup keeps its outer height while typing. Scroll long drafts
            // inside a stable two-line field so the separator never crosses the file name.
            var form=new Ink.Frame(input,actions);
            form.minRows=form.maxRows=2;
            form.resizeText();
            add(form,BorderLayout.SOUTH);
            int height=getPreferredSize().height;
            setPreferredSize(new Dimension(width,height));
            setMinimumSize(new Dimension(Math.min(width,s(262)),height));
        }
        void busy(boolean working){
            input.setEditable(!working);send.setVisible(!working);stop.setVisible(working);
            revalidate();repaint();
        }
    }
    private final Prompt view;
    private JBPopup popup;
    private EditorRequest request;
    private EditorQuestions(NoteLayer layer,EditorContext.Selection target,AtlasData.Anchor at,String initial){
        this.layer=layer;this.target=target;this.at=at;
        var ed=target.editor();range=EditorContext.Range.read(ed);
        layer.closePopup();
        view=new Prompt(at,initial,EditorContext.width(ed,428),this::submit,()->{if(request!=null)request.stop();});
        popup=EditorContext.show(ed,target.start(),view,view.input,()->{if(request!=null)request.stop();});
        layer.popup=popup;
    }
    private boolean current(){
        return popup!=null&&popup.isVisible()&&target.current(layer,at.path())&&range.matches(target.editor());
    }
    private void submit(){
        if(request!=null)return;
        if(!current()){layer.error(Lang.t("源码已变化，请重新选择。"));return;}
        var input=view.input;var reply=view.reply;
        var q=input.getText().strip();
        if(q.isEmpty()){input.requestFocusInWindow();return;}
        if(q.length()>4000){layer.error(Lang.EN?"Limit the question to 4,000 characters.":"问题请限制在 4,000 字符内。");return;}
        if(!GuideActions.idle(layer))return;
        if(!view.pane.isVisible()){
            view.pane.setVisible(true);
            var size=popup.getSize();
            var point=popup.getLocationOnScreen();
            var ed=target.editor();
            var visible=ed.getScrollingModel().getVisibleArea();
            var origin=visible.getLocation();
            SwingUtilities.convertPointToScreen(origin,ed.getContentComponent());
            int extra=Math.max(s(90),Math.min(visible.height-size.height-s(20),view.pane.getPreferredSize().height+s(11)));
            int height=size.height+extra;
            point.y=Math.max(origin.y,Math.min(point.y,origin.y+visible.height-height));
            popup.setSize(point,new Dimension(size.width,height));
        }
        reply.message(Lang.EN?"Reading selection…":"正在读取选区…");
        view.busy(true);
        request=new EditorRequest(layer,false,this::current,reply::render,(answer,issue)->{
            request=null;
            if(popup.isDisposed())return;
            if(issue!=null)reply.message(issue);else reply.render(answer);
            reply.setCaretPosition(0);
            view.busy(false);
            if(issue==null)input.setText("");
            input.requestFocusInWindow();
        });
        request.start(at.path(),prompt(at.path(),at.first(),target.text(),q));
    }
}
