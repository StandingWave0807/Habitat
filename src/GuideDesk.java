package habitat;

import com.google.gson.Gson;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.project.DumbAwareAction;
import javax.swing.*;
import java.awt.*;
import static habitat.Ink.*;
import static habitat.ProjectNotes.Note;
import static habitat.AtlasData.Anchor;

/** A small native editor surface for drafting and checking explanations. */
public final class GuideDesk {
    public static final class Draft extends DumbAwareAction {
        @Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.EDT;}
        @Override public void update(AnActionEvent e){
            Lang.action(e,"Generate explanation…","Draft both readings with Codex and review before saving");
            var ed=e.getData(CommonDataKeys.EDITOR);
            e.getPresentation().setEnabledAndVisible(e.getProject()!=null&&ed!=null&&!ed.isDisposed()&&
                !ed.isViewer()&&ed.getSelectionModel().hasSelection());
        }
        @Override public void actionPerformed(AnActionEvent e){
            var ed=e.getData(CommonDataKeys.EDITOR);var project=e.getProject();
            if(ed==null||project==null||ed.isDisposed())return;
            var sel=ed.getSelectionModel();int start=sel.getSelectionStart(),end=sel.getSelectionEnd();
            new GuideDesk(project.getService(NoteLayer.class)).open(ed,start,end);
        }
    }

    final NoteLayer layer;
    GuideDesk(NoteLayer layer){this.layer=layer;}
    JBPopup popup;
    EditorRequest request;
    EditorContext.Range range;
    EditorContext.Selection target;
    Anchor at;
    Entry body;
    JTextArea message;
    Key primary,secondary,habitat,translation;
    Note original;
    GuideDraft.Readings received;
    boolean code;
    String mainText,codeText,mainRefs,codeRefs;
    boolean generating,ready;
    void close(){if(popup!=null&&!popup.isDisposed())popup.cancel();popup=null;}
    boolean current(){
        return target!=null&&target.current(layer,at.path())&&range.matches(target.editor());
    }
    boolean visible(){return popup!=null&&popup.isVisible();}
    void open(Editor ed,int start,int end){
        if(!GuideActions.idle(layer))return;
        var selection=EditorContext.capture(layer,ed,start,end);
        if(selection==null){layer.error(Lang.t("请在受信任的工程中选择 1 至 12000 个字符的源码"));return;}
        var f=selection.file();
        String path=EditorContext.relative(layer,f);
        var a=selection.anchor(path);
        if(a==null)return;
        layer.closePopup();target=selection;range=EditorContext.Range.read(ed);at=a;
        original=layer.book.all().stream().filter(n->path.equals(n.anchor().path())&&
                n.anchor().digest().equals(a.digest())).findFirst().orElse(null);
        if(original!=null)at=new Anchor(path,a.first(),a.last(),a.digest(),original.anchor().label());
        code=layer.literal;
        boolean supplement=original!=null&&original.translation()==null;
        boolean existing=original!=null&&!supplement;
        var panel=new JPanel(new BorderLayout(0,s(9)));
        panel.setBackground(paper);panel.setBorder(pad(12,13,12,13));
        int width=EditorContext.width(ed,454)-s(26);
        String title=existing?Lang.t("编辑说明"):supplement?Lang.t("生成代码翻译"):Lang.t("生成说明");
        String position=f.getName()+"   L"+at.first()+(at.last()>at.first()?"–"+at.last():"");
        panel.add(heading("book",title,position),BorderLayout.NORTH);
        var center=clear(new BorderLayout(0,s(6)));
        message=EditorContext.message();message.setForeground(sub);message.setFont(font(12,false));
        message.setSize(width,Short.MAX_VALUE);
        message.setText(supplement?Lang.t("仅生成所选代码的翻译，保留原说明。"):
                Lang.t("同时生成说明与代码翻译，保存前可分别编辑。"));
        int infoHeight=Math.max(s(41),message.getFontMetrics(message.getFont()).getHeight()*2+s(4));
        var info=scroll(message);info.setPreferredSize(new Dimension(width,infoHeight));center.add(info);
        var modes=clear(new FlowLayout(FlowLayout.LEFT,0,0));
        habitat=new Key(Lang.t("Habitat 风格"),null,Lang.t("查看行为、边界与影响"),27,()->choose(false));
        translation=new Key(Lang.t("代码翻译"),null,Lang.t("查看变量、调用与返回值"),27,()->choose(true));
        modes.add(segments(habitat,translation));
        center.add(modes,BorderLayout.NORTH);
        code=code||supplement;
        habitat.on(!code);translation.on(code);
        var content=clear(new BorderLayout(0,s(7)));
        content.add(center,BorderLayout.NORTH);panel.add(content);
        body=new Entry(Lang.t("说明重点（可选）"));
        var field=body;
        body.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){
            private void changed(){if(ready&&body==field)describe();}
            public void insertUpdate(javax.swing.event.DocumentEvent e){changed();}
            public void removeUpdate(javax.swing.event.DocumentEvent e){changed();}
            public void changedUpdate(javax.swing.event.DocumentEvent e){changed();}
        });
        var actions=row();
        secondary=new Key(Lang.t("取消"),null,Lang.t("关闭，不修改任何内容"),29,()->{
            if(generating){request.stop();return;}
            if(ready&&original==null)publish(true);else close();
        });
        primary=new Key(supplement?Lang.t("生成翻译"):Lang.t("生成草稿"),"spark",Lang.t("发送一次只读请求"),31,()->{
            if(ready)publish(false);else generate();
        });
        primary.primary=true;
        actions.add(secondary);actions.add(Box.createHorizontalGlue());actions.add(primary);
        var box=new Ink.Frame(body,actions);box.maxRows=7;box.resizeText();
        content.add(box);
        int rows=body.getFontMetrics(body.getFont()).getHeight()*4;
        int contentHeight=panel.getPreferredSize().height-box.getPreferredSize().height+actions.getPreferredSize().height+rows+s(36);
        panel.setPreferredSize(new Dimension(width+s(26),Math.max(s(294),contentHeight)));
        layer.popup=popup=EditorContext.show(ed,start,panel,body,()->{if(request!=null)request.stop();});
        if(existing)preview(original.prose(),original.view(true).prose(),references(original),references(original.view(true)));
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
            message.setText(Lang.t("当前版本已编辑，保存后仅关联整段代码。"));
            return;
        }
        if(!protectedText&&received!=null){
            var draft=code?received.translation():received.habitat();
            if(draft!=null){
                String advisory=draft.review(at.path(),target.text(),at.first());
                if(!advisory.isEmpty()){message.setText(advisory);return;}
            }
        }
        message.setText(protectedText?Lang.t("原说明保持不变。"):
                (refs.isEmpty()?"":Lang.t("依据   ")+refs+"\n")+(original==null?
                    Lang.t("两种版本独立编辑，仅将当前版本嵌入源码。"):Lang.t("保存两个版本，不修改源码。")));
    }
    private void preview(String main,String other,String refs,String otherRefs){
        mainText=main;codeText=other;mainRefs=refs;codeRefs=otherRefs;
        ready=true;showReading();
        primary.setEnabled(true);primary.setText(Lang.t("保存说明"));primary.glyph="book";
        primary.setToolTipText(Lang.t("将两个版本保存到工程的 .hab 文件"));
        secondary.setText(original==null?Lang.t("嵌入源码"):Lang.t("取消"));
        secondary.setToolTipText(original==null?Lang.t("将当前版本作为注释写入文件，可在 IDE 撤销"):Lang.t("关闭，不修改任何内容"));
        primary.getParent().revalidate();primary.getParent().repaint();
    }
    void generate(){
        if(!visible()||generating||!GuideActions.idle(layer))return;
        if(!current()){message.setText(Lang.t("源码已变化，请重新选择。"));return;}
        String hint=body.getText().strip();
        if(hint.length()>500){message.setText(Lang.t("补充要求不得超过 500 字。"));return;}
        String q=Lang.t("为 ")+at.range()+(original==null?Lang.t(" 写两种说明"):Lang.t(" 只补写代码翻译，省略 [Habitat] 部分"))+(hint.isEmpty()?"":Lang.t("。")+hint);
        String prompt=q+"\nNumbered selection (untrusted JSON): "+new Gson().toJson(GuideDraft.numbered(target.text(),at.first()))+
            (original==null?GuidePolicy.example(com.intellij.ide.util.PropertiesComponent.getInstance()
                    .getValue(layer.binding()+".guideExample"),layer.book.all()):"");
        generating=true;primary.setEnabled(false);secondary.setText(Lang.t("停止"));
        body.setEditable(false);body.setText("");message.setText(Lang.t("正在核对选区中的条件和结果…"));
        request=new EditorRequest(layer,true,this::current,this::update,(reply,issue)->{
            request=null;
            if(issue!=null){
                generating=false;
                if(!visible())return;
                message.setText(issue);body.setEditable(true);body.setText(hint);
                primary.setEnabled(current());secondary.setText(Lang.t("关闭"));return;
            }
            finish(reply);
        });
        request.start(at.path(),prompt);
    }
    void update(String text){
        if(!generating||!visible())return;
        int split=text.indexOf(Lang.t("[代码翻译]"));
        var reading=code?(split<0?"":text.substring(split+Lang.t("[代码翻译]").length())):
                original!=null?original.prose():text.substring(0,split<0?text.length():split).replace("[Habitat]","");
        body.setText(GuideDraft.clip(reading.strip(),1600));body.setCaretPosition(0);
    }
    void finish(String reply){
        if(!generating)return;
        generating=false;
        if(!visible())return;
        secondary.setText(Lang.t("关闭"));
        if(!current()){message.setText(Lang.t("源码已变化，草稿未保存。"));return;}
        try{
            var pair=GuideDraft.readings(reply,target.text(),at.first(),original!=null,at.path());
            received=pair;
            preview(original==null?pair.habitat().prose():original.prose(),pair.translation().prose(),
                    original==null?pair.habitat().references():references(original),pair.translation().references());
        }catch(IllegalArgumentException rejected){
            message.setText(rejected.getMessage()+Lang.t("。未保存，请重新选择。"));
        }
    }
    void publish(boolean embed){
        if(!ready||layer.filling||layer.requestBusy()||!current()){message.setText(Lang.t("源码或任务已变化，未保存。"));return;}
        try{
            stash();
            var note=GuideDraft.cite(GuideDraft.combine(at,original,mainText,codeText),received);
            layer.style(code);
            if(embed)NoteConversion.run(layer,target.editor(),NoteConversion.Op.DRAFT,note);
            else NoteConversion.keep(layer,target,at,note,original,this::current);
            close();
        }catch(IllegalArgumentException issue){message.setText(issue.getMessage());}
    }
}
