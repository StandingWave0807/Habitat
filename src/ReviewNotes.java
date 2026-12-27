package habitat;

import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.editor.*;
import com.intellij.openapi.fileEditor.*;
import com.intellij.openapi.project.*;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.ui.popup.JBPopupListener;
import com.intellij.openapi.ui.popup.LightweightWindowEvent;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import java.awt.*;
import java.io.IOException;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import static habitat.AtlasData.Anchor;
import static habitat.ProjectNotes.Note;

/** The editor, Tools menu and status count share one local reader. Preview never persists a candidate. */
public final class ReviewNotes extends AnAction implements DumbAware {
    private static String tr(String zh,String en){return Lang.EN?en:zh;}
    private static String title(){return tr("核对说明","Review notes");}
    record Entry(Note note,SourceIndex.Status status,Anchor current,NoteTrail.Range candidate,String reason,int condition) {
        String location(){
            var a=current!=null?current:note.anchor();
            return (current==null?tr("原 ","Was "):"")+lines(a.first(),a.last())+
                (candidate==null?"":tr("      候选 ","      Suggested ")+lines(candidate.first(),candidate.last()));
        }
        @Override public String toString(){return location()+"  "+note.text();}
    }
    static List<Entry> entries(List<Note> book,String file,String source,Map<String,NoteTrail> hints,ProjectNotes.Review review){
        var local=book.stream().filter(n->n.anchor().path().equals(file)).toList();
        var index=new SourceIndex(source);
        var table=index.forReview(local.stream().map(Note::anchor).toList());
        var occupied=new HashSet<String>();
        local.forEach(n->occupied.add(n.anchor().digest()));

        var list=new ArrayList<Entry>();
        NoteTrail.Candidates candidates=null;
        for(var n:local){
            var a=n.anchor();
            var result=table.results().get(a);
            if(result.link()!=null){
                String detail=review.prefix(n).strip().replaceFirst("·$","").stripTrailing();
                if(detail.isBlank()&&table.retried().contains(a))detail=tr("已定位","Located");
                int condition=review.conditions().getOrDefault(a.digest(),-1);
                if(condition>=0)detail=tr("条件已变","Context changed");
                if(!detail.isBlank())list.add(new Entry(n,result.status(),result.link(),null,detail,condition));
                continue;
            }
            var status=result.status();
            NoteTrail.Range candidate=null;
            if(status==SourceIndex.Status.CHANGED){
                var trail=n.trail()!=null?n.trail():hints.get(AtlasData.digest(file+"\n"+a.digest()));
                if(trail!=null){
                    if(candidates==null)candidates=new NoteTrail.Candidates(file,source.lines().toList());
                    var range=candidates.suggest(trail,a);
                    if(range!=null&&index.available(file,range.first(),range.last(),occupied))candidate=range;
                }
            }
            String reason=switch(status){
                case MULTIPLE->tr("多处匹配","Multiple matches");
                case LIMIT->tr("查找受限","Search limit");
                default->tr("实现已变","Source changed");
            };
            list.add(new Entry(n,status,null,candidate,reason,-1));
        }
        list.sort(Comparator.comparingInt(n->n.note().anchor().first()));
        return List.copyOf(list);
    }
    private static String lines(int first,int last){return "L"+first+(last>first?"–"+last:"");}
    @Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.EDT;}
    @Override public void update(AnActionEvent e){
        Lang.action(e,"Review notes…","Inspect changed code and restore a note");
        var project=e.getProject();
        var ed=e.getData(CommonDataKeys.EDITOR);
        boolean context=ActionPlaces.EDITOR_POPUP.equals(e.getPlace());
        boolean ready=project!=null&&!project.isDisposed()&&TrustedProjects.isProjectTrusted(project);
        if(context){
            // A popup belonging to a preview or diff must never review a different editor.
            ready=ready&&ed!=null&&!ed.isDisposed()&&!ed.isViewer()&&
                    FileEditorManager.getInstance(project).getSelectedTextEditor()==ed;
            e.getPresentation().setEnabledAndVisible(ready);
        }else e.getPresentation().setEnabled(ready);
    }
    @Override public void actionPerformed(AnActionEvent e){
        var project=e.getProject();
        if(project==null||project.isDisposed())return;
        if(ActionPlaces.EDITOR_POPUP.equals(e.getPlace())&&
                e.getData(CommonDataKeys.EDITOR)!=FileEditorManager.getInstance(project).getSelectedTextEditor())return;
        open(project);
    }
    static void open(Project project){
        if(project==null||project.isDisposed()||!TrustedProjects.isProjectTrusted(project))return;
        var layer=project.getService(NoteLayer.class);
        var ed=FileEditorManager.getInstance(project).getSelectedTextEditor();
        if(ed==null||ed.isDisposed()||layer.dead||!layer.loaded||layer.root==null){
            GuideActions.notifyUser(project,tr("请先打开源码文件。","Open a source file first."),false);return;
        }
        var doc=ed.getDocument();
        var vf=FileDocumentManager.getInstance().getFile(doc);
        if(vf==null||!vf.isInLocalFileSystem()||!vf.toNioPath().normalize().startsWith(layer.root)||
                doc.getTextLength()>ProjectFiles.MAX_CHARS)return;
        String file=layer.root.relativize(vf.toNioPath().normalize()).toString().replace('\\','/');
        if(!ProjectFiles.accepted(file))return;
        var snapshot=doc.getImmutableCharSequence();
        var book=layer.book.all();
        var s=ed.getSelectionModel();
        var target=new Target(layer,ed,vf,doc.getModificationStamp(),book,file,s.getSelectionStart(),s.getSelectionEnd());
        layer.io.execute(()->{
            if(layer.dead)return;
            try{
                ProjectFiles.safePath(layer.root,file);
                layer.book.requireUnchanged();
                var source=snapshot.toString();
                var notes=ProjectNotes.locate(book,file,source);
                var checks=layer.assess(book,file,notes,source);
                var list=entries(book,file,source,layer.book.recovery(),checks);
                SwingUtilities.invokeLater(()->{if(target.current())target.choose(list);});
            }catch(IOException ex){GuideActions.notifyUser(project,tr("文件已变化，请重新核对。","Files changed. Review again."),true);}
        });
    }
    private static final class Rows extends JPanel implements ListCellRenderer<Entry> {
        private final JLabel summary=new JLabel(), reason=new JLabel(), location=new JLabel();
        Rows(){
            super(new BorderLayout(0,JBUI.scale(4)));
            setBorder(JBUI.Borders.empty(8,12));
            var info=new JPanel(new FlowLayout(FlowLayout.LEADING,0,0));
            info.setOpaque(false);
            for(var label:List.of(summary,reason,location)){
                label.putClientProperty("html.disable",Boolean.TRUE);
                label.setFont(Ink.font(label==summary?13:12,false));
            }
            info.add(reason);info.add(location);
            add(summary);add(info,BorderLayout.SOUTH);
        }
        @Override public Dimension getPreferredSize(){
            var size=super.getPreferredSize();
            size.width+=JBUI.scale(16);
            return size;
        }
        @Override public Component getListCellRendererComponent(JList<? extends Entry> list,Entry row,int i,boolean selected,boolean focus){
            setBackground(selected?list.getSelectionBackground():list.getBackground());
            var fg=selected?list.getSelectionForeground():list.getForeground();
            int width=JBUI.scale(492);
            if(list.getWidth()>JBUI.scale(120))width=Math.min(width,list.getWidth()-JBUI.scale(40));
            summary.setText(Ink.fit(summary.getFontMetrics(summary.getFont()),row.note.text(),width));
            summary.setForeground(fg);
            location.setText("     "+row.location()+"    ");
            location.setForeground(selected?fg:Ink.editorTone(list.getBackground(),0x435970,0xA5B7CC));
            int room=Math.max(JBUI.scale(65),width-location.getPreferredSize().width);
            reason.setText(Ink.fit(reason.getFontMetrics(reason.getFont()),row.reason,room));
            reason.setForeground(selected?fg:Ink.editorTone(list.getBackground(),0x83531A,0xEDBD79));
            getAccessibleContext().setAccessibleName(row.reason+" "+row.location()+" "+row.note.text());
            return this;
        }
    }
    private record Target(NoteLayer layer,Editor editor,VirtualFile file,long stamp,List<Note> book,String path,int from,int to){

        boolean current(){
            return !layer.dead&&!layer.project.isDisposed()&&!editor.isDisposed()&&file.isValid()&&book==layer.book.all()&&
                file.toNioPath().normalize().equals(layer.root.resolve(path))&&
                TrustedProjects.isProjectTrusted(layer.project)&&editor.getDocument().getModificationStamp()==stamp&&
                FileEditorManager.getInstance(layer.project).getSelectedTextEditor()==editor&&
                FileDocumentManager.getInstance().getFile(editor.getDocument())==file;
        }
        void choose(List<Entry> entries){
            if(entries.isEmpty()){
                GuideActions.notifyUser(layer.project,tr("当前文件没有待核对的说明。","No pending notes in this file."),false);return;
            }
            JBPopupFactory.getInstance().createPopupChooserBuilder(entries).setTitle(title()+"   ·   "+file.getName())
                .setRenderer(new Rows()).setItemChosenCallback(entry->SwingUtilities.invokeLater(()->preview(entry)))
                .createPopup().showInBestPositionFor(editor);
        }
        void preview(Entry row){
            if(!current())return;
            var doc=editor.getDocument();
            var selected=editor.getSelectionModel();
            if(selected.getSelectionStart()!=from||selected.getSelectionEnd()!=to||editor.getCaretModel().getCaretCount()!=1){
                GuideActions.notifyUser(layer.project,tr("请核对单一选区。","Review one selection at a time."),false);return;
            }
            int first,last;
            if(row.current!=null){first=row.current.first();last=row.current.last();}
            else if(selected.hasSelection()&&editor.getCaretModel().getCaretCount()==1){
                int start=selected.getSelectionStart(),end=selected.getSelectionEnd();
                first=doc.getLineNumber(start)+1;last=doc.getLineNumber(Math.max(start,end-1))+1;
                var text=doc.getImmutableCharSequence();
                if(!text.subSequence(doc.getLineStartOffset(first-1),start).toString().isBlank()||
                        end<doc.getLineEndOffset(last-1)&&!text.subSequence(end,doc.getLineEndOffset(last-1)).toString().isBlank()){
                    GuideActions.notifyUser(layer.project,tr("请选择完整的代码行。","Select complete source lines."),false);return;
                }
            }else if(row.candidate!=null){first=row.candidate.first();last=row.candidate.last();}
            else{
                var panel=excerpt(row.note,null);
                String caption=tr("关联前请先选中目标代码","Select the target lines before linking");
                JBPopupFactory.getInstance().createComponentPopupBuilder(panel,null).setTitle(caption)
                    .setRequestFocus(true).setMovable(true).createPopup().showInBestPositionFor(editor);
                return;
            }
            int start=doc.getLineStartOffset(first-1),end=doc.getLineEndOffset(last-1);
            String block=doc.getImmutableCharSequence().subSequence(start,end).toString();
            if(block.isBlank()||block.length()>100000){
                GuideActions.notifyUser(layer.project,tr("请选择非空的代码段，最多 100,000 字符。","Select a nonempty code block up to 100,000 characters."),false);
                return;
            }
            int caret=editor.getCaretModel().getOffset();
            var viewport=editor.getScrollingModel().getVisibleArea();
            editor.getCaretModel().moveToOffset(start);
            selected.setSelection(start,end);
            editor.getScrollingModel().scrollToCaret(ScrollType.MAKE_VISIBLE);
            if(row.current!=null&&row.condition<0)return;

            var selection=new EditorContext.Selection(editor,file,block,start,end,stamp);
            Anchor a=row.current!=null?row.current:new Anchor(row.note.anchor().path(),first,last,AtlasData.digest(block));
            String context=null;
            if(row.condition>0){
                int index=row.condition-1;
                context="L"+row.condition+"   "+doc.getImmutableCharSequence().subSequence(
                    doc.getLineStartOffset(index),doc.getLineEndOffset(index)).toString().strip();
            }else if(row.condition==0)context=tr("未识别到外层条件。","No enclosing condition detected.");
            confirm(row.note,selection,a,caret,viewport,context);
        }

        boolean matches(EditorContext.Selection selection){
            if(!current()||editor.getCaretModel().getCaretCount()!=1)return false;
            var s=editor.getSelectionModel();
            return s.hasSelection()&&s.getSelectionStart()==selection.start()&&s.getSelectionEnd()==selection.end();
        }
        private static JPanel excerpt(Note note,String context){
            var panel=new JPanel(new BorderLayout(0,JBUI.scale(10)));
            panel.setBorder(JBUI.Borders.empty(12));
            var wording=new JTextPane();
            wording.setFont(Ink.font(13,false));wording.setOpaque(false);wording.setEditable(false);
            String prefix=context==null?"":context+"\n\n";
            wording.setText(prefix+note.prose()+(note.translation()==null?"":"\n\n"+note.view(true).prose()));
            var style=new SimpleAttributeSet();
            StyleConstants.setSpaceBelow(style,JBUI.scale(5));
            var doc=wording.getStyledDocument();
            doc.setParagraphAttributes(0,doc.getLength(),style,false);
            StyleConstants.setForeground(style,Ink.editorTone(panel.getBackground(),0x6047A0,0xC5B6FF));
            doc.setCharacterAttributes(prefix.length(),note.text().length(),style,false);
            if(context!=null){
                StyleConstants.setForeground(style,Ink.editorTone(panel.getBackground(),0x83531A,0xEDBD79));
                doc.setCharacterAttributes(0,context.length(),style,false);
            }
            wording.setCaretPosition(0);
            var scroll=new JBScrollPane(wording);scroll.setBorder(null);
            scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            int width=JBUI.scale(446);
            wording.setSize(width-JBUI.scale(18),Short.MAX_VALUE);
            scroll.setPreferredSize(new Dimension(width,Math.min(JBUI.scale(250),wording.getPreferredSize().height+JBUI.scale(4))));

            panel.add(scroll);
            return panel;
        }
        void confirm(Note note,EditorContext.Selection selection,Anchor a,int caret,Rectangle viewport,String context){
            boolean sameBlock=context!=null;
            var panel=excerpt(note,context);
            var actions=new JPanel(new FlowLayout(FlowLayout.RIGHT,JBUI.scale(6),0));
            var cancel=new JButton(tr("取消","Cancel"));
            var accept=new JButton(sameBlock?tr("采用当前条件","Accept current context"):tr("关联到 ","Link to ")+lines(a.first(),a.last()));
            actions.add(cancel);actions.add(accept);
            panel.add(actions,BorderLayout.SOUTH);
            var box=JBPopupFactory.getInstance().createComponentPopupBuilder(panel,cancel).setRequestFocus(true)
                .setTitle(sameBlock?tr("原说明仍适用于当前条件吗？","Does the note still apply here?"):
                        tr("保留原文，清除旧依据行","Keep the text and clear old citations")).setMovable(true).createPopup();
            box.addListener(new JBPopupListener(){
                @Override public void onClosed(LightweightWindowEvent event){
                    if(event.isOk()||!matches(selection))return;
                    editor.getCaretModel().moveToOffset(caret);
                    if(from==to)editor.getSelectionModel().removeSelection();
                    else editor.getSelectionModel().setSelection(from,to);
                    editor.getScrollingModel().scroll(viewport.x,viewport.y);
                }
            });

            cancel.addActionListener(e->box.cancel());
            accept.addActionListener(e->{
                box.closeOk(null);
                if(!matches(selection)){
                    GuideActions.notifyUser(layer.project,tr("代码或选区已变化，未关联。","Selection changed. Note not linked."),true);
                    return;
                }
                NoteConversion.keep(layer,selection,a,sameBlock?note.at(a):null,note,()->matches(selection));
            });
            box.showInBestPositionFor(editor);
        }
    }
}
