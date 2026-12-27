package habitat;

import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.progress.*;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;

/** The editor supplies the only writable range. A turn returns code and notes, without file tools. */
public final class GuideRevision extends DumbAwareAction {
    static String title(){return Lang.EN?"Rewrite with explanations":"改写并生成说明";}
    @Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.EDT;}
    @Override public void update(AnActionEvent e){
        Lang.action(e,"Rewrite with explanations…","Replace selected lines and add verified maintenance notes");
        var ed=e.getData(CommonDataKeys.EDITOR);
        var file=ed==null?null:FileDocumentManager.getInstance().getFile(ed.getDocument());
        e.getPresentation().setEnabledAndVisible(e.getProject()!=null&&ed!=null&&!ed.isDisposed()&&!ed.isViewer()&&
                file!=null&&file.isInLocalFileSystem()&&ProjectFiles.accepted(file.getName())&&
                (ed.getSelectionModel().hasSelection()||ed.getDocument().getTextLength()==0));
    }
    @Override public void actionPerformed(AnActionEvent e){
        var ed=e.getData(CommonDataKeys.EDITOR);var project=e.getProject();
        if(project==null||ed==null||ed.isDisposed())return;
        if(!TrustedProjects.isProjectTrusted(project)){GuideActions.notifyUser(project,Lang.t("请先打开可信的本地工程"),true);return;}
        var layer=project.getService(NoteLayer.class);
        if(!GuideActions.idle(layer))return;
        try{
            var target=capture(layer,ed);
            var dialog=new Prompt(layer,target);
            if(dialog.showAndGet()&&GuideActions.idle(layer))start(layer,target,dialog.input.getText().strip());
        }catch(Exception ex){GuideActions.notifyUser(project,GuideActions.message(ex),true);}
    }
    private static final class Prompt extends DialogWrapper {
        final Target target;
        final JTextArea input=new JTextArea(4,40);
        Prompt(NoteLayer layer,Target target){
            super(layer.project,true);this.target=target;
            setTitle(title());init();setOKButtonText(Lang.EN?"Send and replace":"发送并替换");
            setOKActionEnabled(false);
            input.getDocument().addDocumentListener(new DocumentListener(){
                private void check(){String text=input.getText().strip();setOKActionEnabled(!text.isEmpty()&&text.length()<=4000);}
                public void insertUpdate(DocumentEvent e){check();}
                public void removeUpdate(DocumentEvent e){check();}
                public void changedUpdate(DocumentEvent e){check();}
            });
        }
        @Override public JComponent getPreferredFocusedComponent(){return input;}
        @Override protected JComponent createCenterPanel(){
            var panel=new JPanel(new BorderLayout(0,JBUI.scale(8)));
            String label=target.path+"    L"+target.first+(target.last==target.first?"":"–"+target.last);
            var location=new JLabel();location.putClientProperty("html.disable",true);location.setText(label);
            location.setToolTipText(label);location.setPreferredSize(JBUI.size(420,22));panel.add(location,BorderLayout.NORTH);
            input.setLineWrap(true);input.setWrapStyleWord(true);input.setFont(UIManager.getFont("Label.font"));
            input.setBorder(JBUI.Borders.empty(6,8));panel.add(new JBScrollPane(input));
            panel.add(new JLabel(Lang.EN?"Codex receives the selection and request. The edit includes its notes.":
                    "将选区和要求发送至 Codex。改写与说明可一起撤销。"),BorderLayout.SOUTH);
            return panel;
        }
    }
    record Target(Editor editor,VirtualFile file,String path,long stamp,int start,int end,int first,int last,
                  int from,int to,String original){
        String slice(){return original.substring(from,to);}
        void verify(NoteLayer layer){
            NoteConversion.available(layer,editor,file);
            var sel=editor.getSelectionModel();
            if(editor.getDocument().getModificationStamp()!=stamp||sel.getSelectionStart()!=start||sel.getSelectionEnd()!=end||
                    !file.toNioPath().toAbsolutePath().normalize().equals(layer.root.resolve(path)))
                throw new IllegalArgumentException(Lang.t("代码或说明已改变，请重新选择"));
        }
    }
    static Target capture(NoteLayer layer,Editor ed){
        var doc=ed.getDocument();var file=FileDocumentManager.getInstance().getFile(doc);
        NoteConversion.available(layer,ed,file);
        var full=file.toNioPath().toAbsolutePath().normalize();
        if(!full.startsWith(layer.root))throw new IllegalArgumentException(Lang.t("不支持的源码路径"));
        String path=layer.root.relativize(full).toString().replace('\\','/');
        if(!ProjectFiles.accepted(path)||doc.getTextLength()>ProjectFiles.MAX_CHARS)
            throw new IllegalArgumentException(Lang.t("文件不可用或过大"));
        var sel=ed.getSelectionModel();
        int start=sel.getSelectionStart(),end=sel.getSelectionEnd();
        int first=doc.getLineNumber(start),last=doc.getLineNumber(Math.max(start,end-1));
        int from=doc.getLineStartOffset(first),to=doc.getLineEndOffset(last);
        String original=doc.getText();
        if((start==end&&!original.isEmpty())||!original.substring(from,start).isBlank()||
                (end<to&&!original.substring(end,to).isBlank())||to-from>24000||doc.getRangeGuard(from,to)!=null)
            throw new IllegalArgumentException(Lang.EN?"Select complete, editable lines (up to 24,000 characters).":"请选择完整且可编辑的代码行，最多 24,000 字符。");
        return new Target(ed,file,path,doc.getModificationStamp(),start,end,first+1,last+1,from,to,original);
    }
    static void start(NoteLayer layer,Target t,String instruction){
        if(instruction.isBlank()||instruction.length()>4000||!GuideActions.idle(layer))return;
        t.verify(layer);
        var session=GuideActions.connection(layer);
        var save=GuideActions.binding(layer,session);
        layer.filling=true;
        new Task.Backgroundable(layer.project,title(),true){
            GuidePacket.Revision revision;
            Set<ProjectNotes.Note> replaced=Set.of();
            String failure;
            @Override public void run(ProgressIndicator indicator){
                try{
                    ProjectFiles.safePath(layer.root,t.path);
                    var answer=new GuidePass.Response(save,()->indicator.isCanceled()||layer.dead||layer.project.isDisposed()||
                        !TrustedProjects.isProjectTrusted(layer.project)||t.editor.getDocument().getModificationStamp()!=t.stamp,true);
                    var source=new GuidePacket.Source(t.path,t.first,t.slice());
                    var result=GuidePass.request(session,GuidePacket.input(instruction,List.of(source)),answer);
                    revision=GuidePacket.revision(result,t.path,t.first,t.original.substring(0,t.from),t.original.substring(t.to));
                    if(!t.slice().equals(revision.replacement())&&!t.slice().isBlank())
                        replaced=ProjectNotes.replaced(layer.book.all(),t.path,t.first,t.last,t.original);
                }catch(CancellationException stopped){indicator.cancel();}
                catch(Exception invalid){failure=GuideActions.message(invalid);}
            }
            @Override public void onSuccess(){
                if(layer.dead||layer.project.isDisposed())return;
                try{
                    if(failure!=null){GuideActions.notifyUser(layer.project,failure,true);return;}
                    t.verify(layer);
                    ProjectFiles.safePath(layer.root,t.path);
                    var merged=NoteConversion.revise(layer,t.editor,t.from,t.slice(),revision,replaced);
                    if(merged.kept()>0)GuideActions.notifyUser(layer.project,Lang.EN?"Existing explanations preserved.":"已保留原有说明。",false);
                }catch(Exception invalid){GuideActions.notifyUser(layer.project,GuideActions.message(invalid),true);}
            }
            @Override public void onCancel(){GuideActions.notifyUser(layer.project,Lang.EN?"Stopped. Selection unchanged.":"已停止，选区未被替换。",false);}
            @Override public void onFinished(){layer.filling=false;}
        }.queue();
    }
}
