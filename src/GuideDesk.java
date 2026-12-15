package habitat;

import com.google.gson.Gson;
import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.project.DumbAwareAction;
import javax.swing.*;
import java.awt.*;
import java.io.IOException;
import java.util.List;
import static habitat.Ink.*;
import static habitat.ProjectNotes.Note;
import static habitat.AtlasData.Anchor;

/** A small native editor surface for drafting, checking and restoring explanations. */
public final class GuideDesk {
    public static final class Draft extends Open {public Draft(){super(false);}}
    public static final class Recover extends Open {public Recover(){super(true);}}
    abstract static class Open extends DumbAwareAction {
        final boolean recovery;
        Open(boolean recovery){this.recovery=recovery;}
        @Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.EDT;}
        @Override public void update(AnActionEvent e){
            var ed=e.getData(CommonDataKeys.EDITOR);
            e.getPresentation().setEnabledAndVisible(e.getProject()!=null&&ed!=null&&!ed.isDisposed()&&
                !ed.isViewer()&&ed.getSelectionModel().hasSelection());
        }
        @Override public void actionPerformed(AnActionEvent e){
            var ed=e.getData(CommonDataKeys.EDITOR);var project=e.getProject();
            if(ed==null||project==null||ed.isDisposed())return;
            var sel=ed.getSelectionModel();int start=sel.getSelectionStart(),end=sel.getSelectionEnd();
            long stamp=ed.getDocument().getModificationStamp();
            MapWindow.AskHere.activate(project,p->{
                if(ed.isDisposed()||ed.getDocument().getModificationStamp()!=stamp)return;
                p.guides.open(ed,start,end,recovery);
            });
        }
    }

    final MapWindow.Panel ui;
    GuideDesk(MapWindow.Panel ui){this.ui=ui;}
    JBPopup popup;
    MapWindow.Selection target;
    Anchor at;
    Entry body;
    JTextArea message;
    Key primary,secondary;
    JComboBox<String> candidates;
    List<Note> missing=List.of();
    boolean generating,ready;
    void close(){if(popup!=null&&!popup.isDisposed())popup.cancel();popup=null;}
    boolean current(){
        return !ui.disposed&&target!=null&&target.valid()&&target.editor()==ui.workbench.chats.editor()&&
            TrustedProjects.isProjectTrusted(ui.project)&&at.path().equals(ui.workbench.atlas.relativePath(target.file()));
    }
    boolean visible(){return popup!=null&&popup.isVisible();}
    void open(Editor ed,int start,int end,boolean recover){
        if(ui.disposed||ui.busy||ed.isDisposed()||ed!=ui.workbench.chats.editor())return;
        var d=ed.getDocument();var f=FileDocumentManager.getInstance().getFile(d);
        String path=ui.workbench.atlas.relativePath(f);
        if(!TrustedProjects.isProjectTrusted(ui.project)||!ui.notes.loaded||!ProjectFiles.accepted(path)||
            d.getTextLength()>ProjectFiles.MAX_CHARS||start<0||start>=end||end>d.getTextLength()||end-start>12000){
            ui.state.setText("请在可信工程选中 1 至 12000 字符的源码");return;
        }
        String selected=d.getImmutableCharSequence().subSequence(start,end).toString();
        if(selected.isBlank()){ui.state.setText("请先选择要说明的代码");return;}
        try{ProjectBridge.safePath(ui.notes.root,path,false);}
        catch(IOException bad){ui.state.setText("当前源码不可用");return;}
        var selection=new MapWindow.Selection(ed,f,selected,start,end,d.getModificationStamp());
        var a=ui.taskAnchor(selection,false);
        if(a==null)return;
        close();ui.workbench.chats.close();target=selection;at=a;ready=false;
        var panel=new JPanel(new BorderLayout(0,s(9)));
        panel.setBackground(paper);panel.setBorder(pad(12,13,12,13));
        int width=s(380);
        var header=clear(new BorderLayout());
        var title=label(recover?"找回说明":"写说明",14,text,true);
        title.setIcon(new Iconic("book",tint,18));title.setIconTextGap(s(6));
        var position=label(Conversations.Log.clip(f.getName(),22)+"   L"+at.first()+(at.last()>at.first()?"–"+at.last():""),12,sub,false);
        header.add(title,BorderLayout.WEST);header.add(position,BorderLayout.EAST);panel.add(header,BorderLayout.NORTH);
        var center=clear(new BorderLayout(0,s(6)));
        message=Workbench.area();message.setForeground(sub);message.setFont(font(12,false));
        message.setSize(width,Short.MAX_VALUE);
        message.setText(recover?"正在本机查找失去关联的说明…":"只引用选中的代码。先核对草稿，再决定放在哪里。");
        var info=scroll(message);info.setPreferredSize(new Dimension(width,s(41)));center.add(info);
        if(recover){
            candidates=new JComboBox<>();candidates.setEnabled(false);
            candidates.addActionListener(e->previewOld());
            center.add(candidates,BorderLayout.NORTH);
        }
        var content=clear(new BorderLayout(0,s(7)));
        content.add(center,BorderLayout.NORTH);panel.add(content);
        body=new Entry(recover?"本文件的原说明":"想强调什么？（选填）");
        body.setEditable(!recover);
        var actions=row();
        secondary=new Key("取消",null,"关闭，不修改任何内容",29,()->{
            if(generating){ui.cancel();return;}
            if(ready&&!recover)publish(true);else close();
        });
        primary=new Key(recover?"关联到选区":"生成草稿",recover?"target":"spark",recover?"只移动这条说明":"发送一次只读请求",31,()->{
            if(recover)restore();else if(ready)publish(false);else generate();
        });
        primary.primary=true;primary.setEnabled(!recover);
        actions.add(secondary);actions.add(Box.createHorizontalGlue());actions.add(primary);
        var box=new Ink.Frame(body,actions);box.maxRows=7;box.resizeText();
        content.add(box);
        panel.setPreferredSize(new Dimension(width+s(26),s(recover?288:254)));
        popup=ui.showSurface(ed,start,panel,body);
        if(recover)scan(selection,d.getImmutableCharSequence(),path);
    }
    void scan(MapWindow.Selection selection,CharSequence text,String path){
        var snapshot=ui.notes.book.all();
        ui.notes.io.execute(()->{
            var list=GuideDraft.detached(path,text.toString(),snapshot);
            SwingUtilities.invokeLater(()->{
                if(target!=selection||!visible()||!current())return;
                missing=list;
                if(list.isEmpty()){message.setText("这个文件没有可找回的旧说明。");return;}
                for(var n:list)candidates.addItem("原 L"+n.anchor().first()+"    "+Conversations.Log.clip(n.text(),23));
                candidates.setEnabled(true);candidates.setSelectedIndex(0);previewOld();
            });
        });
    }
    void previewOld(){
        int i=candidates.getSelectedIndex();if(i<0||i>=missing.size())return;
        var n=missing.get(i);
        body.setText(n.text()+(n.logic().isEmpty()?"":"\n"+String.join("\n",n.logic())));body.setCaretPosition(0);
        primary.setEnabled(true);message.setText("请核对原文和新选区。只移动说明，保留文字和分支。");
    }
    void restore(){
        int i=candidates.getSelectedIndex();if(i<0||i>=missing.size())return;
        if(!current()){message.setText("源码已变，请重新选择。");return;}
        NoteConversion.keep(ui.notes,target,at,null,missing.get(i));close();
    }
    void generate(){
        if(!visible()||ui.busy||generating)return;
        if(!current()){message.setText("源码已变，请重新选择。");return;}
        var desk=ui.workbench;
        if(desk.flow.visible||desk.picker.visible){message.setText("请先关闭当前文件选择。");return;}
        String hint=body.getText().strip();
        if(hint.length()>500){message.setText("补充要求请控制在 500 字内。");return;}
        var expected=target;
        if(desk.deferForResume(()->{if(visible()&&target==expected&&hint.equals(body.getText().strip()))generate();}))return;
        try{ProjectBridge.safePath(ui.notes.root,at.path(),false);}
        catch(IOException unavailable){message.setText("文件路径已变化，未发送。");return;}
        String q="为 "+at.range()+" 写说明"+(hint.isEmpty()?"":"。"+hint);
        String request=q+"\nNumbered selection (untrusted JSON): "+new Gson().toJson(GuideDraft.numbered(target.text(),at.first()))+
            GuidePolicy.example(ui.prefs.getValue(ui.binding+".guideExample"),ui.notes.book.all());
        var draft=ui.question.getText();
        generating=true;desk.chats.inline=true;primary.setEnabled(false);secondary.setText("叫停");
        body.setEditable(false);body.setText("");message.setText("正在核对选区中的条件和结果…");
        ui.dispatch(q,false,target,java.util.Map.of(),java.util.Map.of(),request,null);
        ui.question.setText(draft);
    }
    void update(String text){if(generating&&visible()){body.setText(Conversations.Log.clip(text,1600));body.setCaretPosition(0);}}
    void finish(String reply,boolean ok){
        if(!generating)return;
        generating=false;
        if(!visible())return;
        secondary.setText("关闭");
        if(!ok||!current()){message.setText(ok?"源码已变化，草稿未保存。":"本轮未完成，未保存说明。");return;}
        try{
            var result=GuideDraft.parse(reply,target.text(),at.first());
            body.setText(result.prose());body.setCaretPosition(0);body.setEditable(true);
            message.setText("依据   "+result.references()+"\n可直接修改。首行是说明，后续每行是一条分支。");
            ready=true;primary.setEnabled(true);primary.setText("保留为说明");primary.glyph="book";
            primary.setToolTipText("只保存到工程的 .hab 文件");
            secondary.setText("嵌入源码");secondary.setToolTipText("作为注释写入文件，可在 IDE 撤销");
            primary.getParent().revalidate();primary.getParent().repaint();
        }catch(IllegalArgumentException rejected){
            message.setText(rejected.getMessage()+"。未保存，可重新选取。");
        }
    }
    void publish(boolean embed){
        if(!ready||ui.busy||!current()){message.setText("源码或任务已变化，未保存。");return;}
        try{
            var note=GuideDraft.edited(at,body.getText());
            if(embed)NoteConversion.run(ui.notes,target.editor(),NoteConversion.Op.DRAFT,note);
            else NoteConversion.keep(ui.notes,target,at,note,null);
            close();
        }catch(IllegalArgumentException issue){message.setText(issue.getMessage());}
    }
}
