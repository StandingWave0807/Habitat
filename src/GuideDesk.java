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
    Key primary,secondary,habitat,translation;
    Note original;
    GuideDraft.Readings received;
    boolean code;
    String mainText,codeText,mainRefs,codeRefs;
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
            ui.state.setText("请在受信任的工程中选择 1 至 12000 个字符的源码");return;
        }
        String selected=d.getImmutableCharSequence().subSequence(start,end).toString();
        if(selected.isBlank()){ui.state.setText("请选择需要添加说明的代码");return;}
        try{ProjectBridge.safePath(ui.notes.root,path,false);}
        catch(IOException bad){ui.state.setText("当前源码不可用");return;}
        var selection=new MapWindow.Selection(ed,f,selected,start,end,d.getModificationStamp());
        var a=ui.taskAnchor(selection,false);
        if(a==null)return;
        close();ui.workbench.chats.close();target=selection;at=a;ready=false;received=null;
        original=recover?null:ui.notes.book.all().stream().filter(n->path.equals(n.anchor().path())&&
                n.anchor().digest().equals(a.digest())).findFirst().orElse(null);
        if(original!=null)at=new Anchor(path,a.first(),a.last(),a.digest(),original.anchor().label());
        code=ui.notes.literal;
        boolean supplement=original!=null&&original.translation()==null;
        boolean existing=original!=null&&!supplement;
        var panel=new JPanel(new BorderLayout(0,s(9)));
        panel.setBackground(paper);panel.setBorder(pad(12,13,12,13));
        int width=s(380);
        String title=recover?"重新关联说明":existing?"编辑说明":supplement?"生成代码翻译":"生成说明";
        String position=f.getName()+"   L"+at.first()+(at.last()>at.first()?"–"+at.last():"");
        panel.add(heading("book",title,position),BorderLayout.NORTH);
        var center=clear(new BorderLayout(0,s(6)));
        message=Workbench.area();message.setForeground(sub);message.setFont(font(12,false));
        message.setSize(width,Short.MAX_VALUE);
        message.setText(recover?"正在查找未关联的说明…":supplement?"仅生成所选代码的翻译，保留原说明。":
                "同时生成说明与代码翻译，保存前可分别编辑。");
        var info=scroll(message);info.setPreferredSize(new Dimension(width,s(41)));center.add(info);
        if(recover){
            candidates=new JComboBox<>();candidates.setEnabled(false);
            candidates.addActionListener(e->previewOld());
            center.add(candidates,BorderLayout.NORTH);
        }else{
            var modes=clear(new FlowLayout(FlowLayout.LEFT,0,0));
            habitat=new Key("Habitat 风格",null,"查看行为、边界与影响",27,()->choose(false));
            translation=new Key("代码翻译",null,"查看变量、调用与返回值",27,()->choose(true));
            modes.add(segments(habitat,translation));
            center.add(modes,BorderLayout.NORTH);
            code=code||supplement;
            habitat.on(!code);translation.on(code);
        }
        var content=clear(new BorderLayout(0,s(7)));
        content.add(center,BorderLayout.NORTH);panel.add(content);
        body=new Entry(recover?"原说明":"说明重点（可选）");
        body.setEditable(!recover);
        var field=body;
        body.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){
            private void changed(){if(ready&&body==field)describe();}
            public void insertUpdate(javax.swing.event.DocumentEvent e){changed();}
            public void removeUpdate(javax.swing.event.DocumentEvent e){changed();}
            public void changedUpdate(javax.swing.event.DocumentEvent e){changed();}
        });
        var actions=row();
        secondary=new Key("取消",null,"关闭，不修改任何内容",29,()->{
            if(generating){ui.cancel();return;}
            if(ready&&!recover&&original==null)publish(true);else close();
        });
        primary=new Key(recover?"关联到选区":supplement?"生成翻译":"生成草稿",recover?"target":"spark",recover?"仅更新当前说明的关联位置":"发送一次只读请求",31,()->{
            if(recover)restore();else if(ready)publish(false);else generate();
        });
        primary.primary=true;primary.setEnabled(!recover);
        actions.add(secondary);actions.add(Box.createHorizontalGlue());actions.add(primary);
        var box=new Ink.Frame(body,actions);box.maxRows=7;box.resizeText();
        content.add(box);
        panel.setPreferredSize(new Dimension(width+s(26),s(recover?288:294)));
        popup=ui.showSurface(ed,start,panel,body);
        if(recover)scan(selection,d.getImmutableCharSequence(),path);
        else if(existing)preview(original.prose(),original.view(true).prose(),references(original),references(original.view(true)));
    }
    private static String references(Note n){
        if(n==null||n.evidence()==null)return "";
        return String.join("  ·  ",n.evidence().stream().distinct().map(i->"L"+(n.anchor().first()+i-1)).toList());
    }
    private void stash(){
        if(code)codeText=body.getText();else mainText=body.getText();
    }
    private void choose(boolean literal){
        if(ready)stash();
        code=literal;
        habitat.on(!code);translation.on(code);
        if(ready)showReading();
    }
    private void showReading(){
        body.setText(code?codeText:mainText);body.setCaretPosition(0);
        boolean protectedText=!code&&original!=null&&original.translation()==null;
        body.setEditable(!protectedText);
        describe();
    }
    private void describe(){
        boolean protectedText=!code&&original!=null&&original.translation()==null;
        String refs=code?codeRefs:mainRefs;
        String before=received==null?original.view(code).prose():
                code?received.translation().prose():received.habitat()==null?original.prose():received.habitat().prose();
        if(!refs.isEmpty()&&!body.getText().strip().equals(before)){
            message.setText("当前版本已编辑，保存后仅关联整段代码。");
            return;
        }
        message.setText(protectedText?"原说明保持不变。":
                (refs.isEmpty()?"":"依据   "+refs+"\n")+(original==null?
                    "两种版本独立编辑，仅将当前版本嵌入源码。":"保存两个版本，不修改源码。"));
    }
    private void preview(String main,String other,String refs,String otherRefs){
        mainText=main;codeText=other;mainRefs=refs;codeRefs=otherRefs;
        ready=true;showReading();
        primary.setEnabled(true);primary.setText("保存说明");primary.glyph="book";
        primary.setToolTipText("将两个版本保存到工程的 .hab 文件");
        secondary.setText(original==null?"嵌入源码":"取消");
        secondary.setToolTipText(original==null?"将当前版本作为注释写入文件，可在 IDE 撤销":"关闭，不修改任何内容");
        primary.getParent().revalidate();primary.getParent().repaint();
    }
    void scan(MapWindow.Selection selection,CharSequence text,String path){
        var snapshot=ui.notes.book.all();
        ui.notes.io.execute(()->{
            var list=GuideDraft.detached(path,text.toString(),snapshot);
            SwingUtilities.invokeLater(()->{
                if(target!=selection||!visible()||!current())return;
                missing=list;
                if(list.isEmpty()){message.setText("当前文件无待关联的说明。");return;}
                for(var n:list)candidates.addItem("原 L"+n.anchor().first()+"    "+Conversations.Log.clip(n.text(),23));
                candidates.setEnabled(true);candidates.setSelectedIndex(0);previewOld();
            });
        });
    }
    void previewOld(){
        int i=candidates.getSelectedIndex();if(i<0||i>=missing.size())return;
        var n=missing.get(i);
        body.setText(n.text()+(n.logic().isEmpty()?"":"\n"+String.join("\n",n.logic())));body.setCaretPosition(0);
        primary.setEnabled(true);message.setText("请核对原文和新选区。仅更新关联位置，说明内容保持不变。");
    }
    void restore(){
        int i=candidates.getSelectedIndex();if(i<0||i>=missing.size())return;
        if(!current()){message.setText("源码已变化，请重新选择。");return;}
        NoteConversion.keep(ui.notes,target,at,null,missing.get(i));close();
    }
    void generate(){
        if(!visible()||ui.busy||generating)return;
        if(!current()){message.setText("源码已变化，请重新选择。");return;}
        var desk=ui.workbench;
        if(desk.flow.visible||desk.picker.visible){message.setText("请先关闭当前文件选择。");return;}
        String hint=body.getText().strip();
        if(hint.length()>500){message.setText("补充要求不得超过 500 字。");return;}
        var expected=target;
        if(desk.deferForResume(()->{if(visible()&&target==expected&&hint.equals(body.getText().strip()))generate();}))return;
        try{ProjectBridge.safePath(ui.notes.root,at.path(),false);}
        catch(IOException unavailable){message.setText("文件路径已变化，未发送。");return;}
        String q="为 "+at.range()+(original==null?" 写两种说明":" 只补写代码翻译，省略 [Habitat] 部分")+(hint.isEmpty()?"":"。"+hint);
        String request=q+"\nNumbered selection (untrusted JSON): "+new Gson().toJson(GuideDraft.numbered(target.text(),at.first()))+
            (original==null?GuidePolicy.example(ui.prefs.getValue(ui.binding+".guideExample"),ui.notes.book.all()):"");
        var draft=ui.question.getText();
        generating=true;desk.chats.inline=true;primary.setEnabled(false);secondary.setText("停止");
        body.setEditable(false);body.setText("");message.setText("正在核对选区中的条件和结果…");
        ui.dispatch(q,false,target,java.util.Map.of(),java.util.Map.of(),request,null);
        ui.question.setText(draft);
    }
    void update(String text){
        if(!generating||!visible())return;
        int split=text.indexOf("[代码翻译]");
        var reading=code?(split<0?"":text.substring(split+"[代码翻译]".length())):
                original!=null?original.prose():text.substring(0,split<0?text.length():split).replace("[Habitat]","");
        body.setText(Conversations.Log.clip(reading.strip(),1600));body.setCaretPosition(0);
    }
    void finish(String reply,boolean ok){
        if(!generating)return;
        generating=false;
        if(!visible())return;
        secondary.setText("关闭");
        if(!ok||!current()){message.setText(ok?"源码已变化，草稿未保存。":"本轮未完成，未保存说明。");return;}
        try{
            var pair=GuideDraft.readings(reply,target.text(),at.first(),original!=null);
            received=pair;
            preview(original==null?pair.habitat().prose():original.prose(),pair.translation().prose(),
                    original==null?pair.habitat().references():references(original),pair.translation().references());
        }catch(IllegalArgumentException rejected){
            message.setText(rejected.getMessage()+"。未保存，请重新选择。");
        }
    }
    void publish(boolean embed){
        if(!ready||ui.busy||!current()){message.setText("源码或任务已变化，未保存。");return;}
        try{
            stash();
            var note=GuideDraft.cite(GuideDraft.combine(at,original,mainText,codeText),received);
            ui.notes.style(code);
            if(embed)NoteConversion.run(ui.notes,target.editor(),NoteConversion.Op.DRAFT,note);
            else NoteConversion.keep(ui.notes,target,at,note,original);
            close();
        }catch(IllegalArgumentException issue){message.setText(issue.getMessage());}
    }
}
