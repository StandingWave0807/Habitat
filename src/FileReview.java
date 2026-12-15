package habitat;

import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.ide.util.DeleteHandler;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.vfs.*;
import com.intellij.psi.*;
import javax.swing.*;
import javax.swing.event.*;
import java.awt.*;
import java.awt.event.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import static habitat.Ink.*;
import static habitat.ProjectFiles.*;

/** In-window, single-turn picker. Scanning is local; no selection or deletion can come from a model. */
final class FileReview extends JPanel {
    final Workbench desk;
    final MapWindow.Panel ui;
    final Path root;
    final JLabel caption=label("",14,text,true), detail=label("",12,sub,false);
    final JTextField filter=new JTextField(){
        @Override protected void paintComponent(Graphics raw){
            super.paintComponent(raw);
            if(!getText().isEmpty()||isFocusOwner())return;
            var g=pen(raw);g.setColor(muted);g.setFont(getFont());
            var fm=g.getFontMetrics();
            g.drawString("按名称或路径筛选",s(2),(getHeight()+fm.getAscent()-fm.getDescent())/2);g.dispose();
        }
    };
    final JList<Item> list=new JList<>(){
        @Override public boolean getScrollableTracksViewportWidth(){return true;}
    };
    final Set<Item> chosen=new LinkedHashSet<>();
    final Key confirm,remove,plain,clearFiles,reuse;
    List<Item> all=List.of();
    String request="";
    boolean visible,working,partial;
    int generation;
    Thread worker;
    // Names are only suggestions on explicit reopen. Only an attached draft can be sent from chat.
    final Set<String> previous=new LinkedHashSet<>();
    List<Item> attached=List.of();
    String deletionQuestion="";

    FileReview(Workbench desk){
        super(new BorderLayout(0,s(7)));
        this.desk=desk;ui=desk.ui;root=desk.atlas.root;
        setOpaque(false);setBorder(pad(2,13,5,13));
        var header=clear(new BorderLayout(0,s(6)));
        var title=clear(new BorderLayout());
        title.add(caption);
        clearFiles=new Key("清空",null,"取消所有勾选，包括被筛选隐藏的文件",26,()->{
            if(!visible||working)return;
            chosen.clear();if(!review(request))previous.clear();
            ui.state.setText("已清空勾选");buttons();
        });
        reuse=new Key("用上次",null,"重新查找上次勾选的文件",26,()->{
            if(!visible||working||review(request))return;
            hideFiles();showFiles(ui.question.getText().strip(),true);
        });
        var actions=Ink.row();actions.add(reuse);actions.add(clearFiles);
        title.add(actions,BorderLayout.EAST);
        header.add(title,BorderLayout.NORTH);
        var search=new Ink.Round(9,field,line,new BorderLayout(s(5),0));
        search.setBorder(pad(6,9,6,9));
        var icon=label("",12,sub,false);icon.setIcon(new Iconic("search",muted,15));
        search.add(icon,BorderLayout.WEST);
        filter.setBorder(null);filter.setOpaque(false);filter.setFont(font(13,false));filter.setForeground(text);
        filter.setCaretColor(tint);filter.getAccessibleContext().setAccessibleName("按路径或文件名筛选");
        filter.setToolTipText("输入路径或文件名筛选");
        filter.getDocument().addDocumentListener(new DocumentListener(){
            public void insertUpdate(DocumentEvent e){refresh();}
            public void removeUpdate(DocumentEvent e){refresh();}
            public void changedUpdate(DocumentEvent e){}
        });
        search.add(filter);header.add(search);
        header.add(detail,BorderLayout.SOUTH);add(header,BorderLayout.NORTH);
        list.setBackground(paper);list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFixedCellHeight(s(48));list.setCellRenderer(new Row());
        list.getAccessibleContext().setAccessibleName("工程文件，空格勾选，回车定位");
        list.addMouseListener(new MouseAdapter(){
            @Override public void mouseClicked(MouseEvent e){
                if(!SwingUtilities.isLeftMouseButton(e)||e.getClickCount()!=1||working)return;
                int i=list.locationToIndex(e.getPoint());
                if(i<0||!list.getCellBounds(i,i).contains(e.getPoint()))return;
                var item=list.getModel().getElementAt(i);
                if(e.getX()>=list.getWidth()-s(34))preview(item);else toggle(item);
            }
        });
        bind(list,"SPACE",()->toggle(list.getSelectedValue()));
        bind(list,"ENTER",()->preview(list.getSelectedValue()));
        bind(filter,"ESCAPE",this::hideFiles);bind(list,"ESCAPE",this::hideFiles);
        add(scroll(list));
        var footer=clear(new BorderLayout(0,s(4)));
        ui.share.setText("持续共享已打开的源码");ui.share.setOpaque(false);ui.share.setFont(font(12,false));
        ui.share.setToolTipText("持续共享打开的工程源码，含未保存内容。再次点击可关闭");
        ui.share.addActionListener(e->{if(visible&&ui.share.isSelected())hideFiles();});
        footer.add(ui.share,BorderLayout.NORTH);
        var bar=clear(new BorderLayout(s(4),0));
        remove=new Key("删除…",null,"逐项确认，再交给 IDE 删除",30,this::reviewDelete);
        remove.danger=true;
        plain=new Key("只发文字",null,"不附带文件或选区，只发送输入框内容",30,()->{
            if(visible&&!working&&!review(request)&&ready())ui.onlyQuestion();
        });
        var left=Ink.row();left.add(remove);left.add(plain);
        bar.add(left,BorderLayout.WEST);
        confirm=new Key("附加 0 项",null,"返回对话，发送时只附带所选源码",32,()->{
            if(!visible||working||chosen.isEmpty())return;
            if(review(request)){send();return;}
            if(!samePurpose())return;
            attached=List.copyOf(chosen);ui.share.setSelected(false);
            dismiss();desk.filesView(false);
            ui.state.setText("已附加 · 尚未发送");ui.question.requestFocusInWindow();
        });
        confirm.primary=true;var right=Ink.row();right.add(confirm);bar.add(right,BorderLayout.EAST);
        footer.add(bar);add(footer,BorderLayout.SOUTH);
    }

    final class Row extends JPanel implements ListCellRenderer<Item>{
        final JLabel file=label("",13,text,false),why=label("",11,sub,false),arrow=label("",12,sub,false);
        final JCheckBox check=new JCheckBox();
        Row(){
            super(new BorderLayout(s(6),0));setBorder(pad(2,4,2,4));
            check.setOpaque(false);check.setFocusable(false);add(check,BorderLayout.WEST);
            var labels=clear(new GridLayout(2,1));labels.add(file);labels.add(why);add(labels);
            arrow.setIcon(new Iconic("alias",sub,15));arrow.setBorder(pad(0,5,0,5));add(arrow,BorderLayout.EAST);
        }
        public Component getListCellRendererComponent(JList<? extends Item> l,Item item,int i,boolean selected,boolean focused){
            boolean picked=chosen.contains(item);
            setBackground(picked?hi:selected?hover:paper);
            check.setSelected(picked);
            String path=item.name();int pos=path.lastIndexOf('/');
            file.setText(path.substring(pos+1));file.setForeground(picked?tint:text);
            why.setText(item.reason()+(pos<0?"  ·  根目录":"  ·  "+path.substring(0,pos)));
            setToolTipText("打开文件 ↗   "+path);
            getAccessibleContext().setAccessibleName((picked?"已选 ":"")+path);
            return this;
        }
    }

    void showFiles(String q){showFiles(q,false);}
    void showFiles(String q,boolean reselect){
        if(ui.busy||ui.disposed||visible||desk.flow.visible)return;
        if(root==null||!TrustedProjects.isProjectTrusted(ui.project)){ui.state.setText("请先打开可信本地工程");return;}
        attached=List.of();
        var restore=reselect&&!review(q)?Set.copyOf(previous):Set.<String>of();
        request=q;visible=true;working=true;partial=false;
        chosen.clear();all=List.of();filter.setText("");
        caption.setText(review(q)?"核对删除范围":"本轮工程文件");
        remove.setVisible(review(q));plain.setVisible(!review(q));
        confirm.setToolTipText(review(q)?"发送问题，只核对勾选的源码":"附加到输入框，含未保存文本，尚不发送");
        confirm.getAccessibleContext().setAccessibleName(confirm.getToolTipText());
        desk.filesView(true);refresh();ui.state.setText("本机查找中…");
        Set<String> opened=new HashSet<>();
        var fm=FileEditorManager.getInstance(ui.project);
        for(var f:fm.getOpenFiles())if(f.isInLocalFileSystem()&&f.getPath().startsWith(ui.base+"/"))
            opened.add(f.getPath().substring(ui.base.length()+1));
        var ed=fm.getSelectedTextEditor();
        String current=ed==null?null:desk.atlas.relativePath(FileDocumentManager.getInstance().getFile(ed.getDocument()));
        int ticket=++generation;
        worker=Thread.startVirtualThread(()->{
            try{
                var result=scan(root,q,opened,current);
                later(ticket,()->{
                    all=result.items();partial=result.partial();
                    if(!restore.isEmpty()){
                        // Checked items first, even when the new question ranks files differently.
                        all=all.stream().sorted(Comparator.comparing(i->!restore.contains(i.name()))).toList();
                        for(Item item:all)if(restore.contains(item.name()))chosen.add(item);
                        remember();
                    }
                    working=false;refresh();
                    ui.state.setText(chosen.size()<restore.size()?"部分文件已不可用，请核对":all.isEmpty()?"没有可用源码 · 可返回":"仅本机查找 · 尚未发送");
                });
            }catch(Exception e){later(ticket,()->error("无法读取目录，请检查工程路径"));}
        });
    }
    void later(int ticket,Runnable action){
        ApplicationManager.getApplication().invokeLater(()->{
            if(visible&&!ui.disposed&&!ui.project.isDisposed()&&ticket==generation)action.run();
        });
    }
    void error(String why){working=false;refresh();ui.state.setText(why);detail.setText(why);detail.setToolTipText(why);}
    void refresh(){
        String match=filter.getText().strip().toLowerCase(Locale.ROOT);
        var result=all.stream().filter(i->i.name().toLowerCase(Locale.ROOT).contains(match)).toArray(Item[]::new);
        list.setListData(result);
        detail.setText(working?"正在核对本机文件…":result.length==0?(all.isEmpty()?"没有找到可用源码":"没有匹配项，试试其他名称"):
            result.length+(partial?" 项（部分）":" 项")+"   ·   勾选核对   ↗ 打开");
        detail.setToolTipText(partial?"仅显示扫描范围内的源码，生成目录、链接和过大文件等已跳过":"勾选文件，或点击行尾箭头打开");
        buttons();
    }
    void buttons(){
        int n=chosen.size();
        confirm.setText((review(request)?"核对 ":"附加 ")+n+" 项");confirm.setEnabled(!working&&n>0);
        clearFiles.setVisible(n>0);clearFiles.setEnabled(!working);
        reuse.setVisible(!working&&n==0&&!previous.isEmpty()&&!review(request));
        ui.share.setVisible(!review(request));
        ui.share.setEnabled(!working&&(n==0||ui.share.isSelected()));
        remove.setEnabled(!working&&n>0);plain.setEnabled(!working);list.setEnabled(!working);
        filter.setEnabled(!working);list.repaint();revalidate();repaint();
        if(visible)desk.sync();
    }
    void toggle(Item i){
        if(working||i==null||!visible)return;
        if(!chosen.remove(i)){
            if(chosen.size()>=MAX_FILES){ui.state.setText("本轮最多选 12 项");return;}
            chosen.add(i);
        }
        if(!review(request))remember();
        ui.state.setText(chosen.isEmpty()?"未选文件":"只核对勾选的源码");
        buttons();
    }
    void remember(){
        previous.clear();
        for(Item item:chosen)previous.add(item.name());
    }
    void dismiss(){
        generation++;visible=false;working=false;
        if(worker!=null)worker.interrupt();
        chosen.clear();all=List.of();list.setListData(new Item[0]);
    }
    void hideFiles(){
        if(!visible)return;
        dismiss();desk.filesView(false);
        ui.state.setText("已返回 · 未发送");ui.question.requestFocusInWindow();
    }
    void preview(Item item){
        if(item==null||working||!visible)return;
        resolve(List.of(item),files->{
            ui.presence.open(files.getFirst());ui.state.setText("本机查看 · 未发送");
        });
    }
    void resolve(List<Item> items,Consumer<List<VirtualFile>> next){
        if(working||!visible||items.isEmpty()||items.size()>MAX_FILES)return;
        working=true;buttons();
        int ticket=++generation;
        worker=Thread.startVirtualThread(()->{
            try{
                var files=new ArrayList<VirtualFile>();
                for(Item item:items){
                    var path=verify(root,item);
                    var f=LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path);
                    if(f==null||!f.isValid()||f.isDirectory()||!f.isInLocalFileSystem()||
                            !f.toNioPath().normalize().equals(path))throw new java.io.IOException();
                    files.add(f);
                }
                later(ticket,()->{
                    working=false;buttons();
                    if(!TrustedProjects.isProjectTrusted(ui.project)){error("需要可信工程");return;}
                    try{
                        for(int i=0;i<files.size();i++){
                            var f=files.get(i);
                            if(!f.isValid()||f.isDirectory()||f.getFileType().isBinary()||
                                !items.get(i).name().equals(desk.atlas.relativePath(f)))throw new IllegalStateException();
                        }
                        next.accept(files);
                    }catch(RuntimeException e){error("文件不可用，请重新选择");}
                });
            }catch(Exception ex){later(ticket,()->error("文件已变化，请返回后重新选择"));}
        });
    }
    boolean samePurpose(){
        String q=ui.question.getText().strip();
        if(review(q)==review(request)&&(!review(q)||request.equals(q)))return true;
        hideFiles();showFiles(q);return false;
    }
    boolean ready(){
        if(!samePurpose())return false;
        if(!ui.question.getText().isBlank())return true;
        ui.state.setText("请先输入问题");ui.question.requestFocusInWindow();return false;
    }
    void sendAttached(){
        if(visible||working||attached.isEmpty()||ui.busy||ui.disposed)return;
        String q=ui.question.getText().strip();
        if(review(q)){showFiles(q);return;}
        if(q.isEmpty()){ui.state.setText("请先输入问题");ui.question.requestFocusInWindow();return;}
        // Reuse the same path, timestamp, trust and document checks as a send from the list.
        request=q;chosen.addAll(attached);all=attached;attached=List.of();
        visible=true;partial=false;filter.setText("");
        caption.setText("本轮工程文件");remove.setVisible(false);plain.setVisible(true);
        desk.filesView(true);refresh();send();
    }
    void send(){
        if(working||!visible||!ready())return;
        if(chosen.isEmpty()){
            if(!review(request))ui.onlyQuestion();
            else ui.state.setText("请先勾选要核对的文件");
            return;
        }
        String q=ui.question.getText().strip();
        var items=List.copyOf(chosen);
        resolve(items,files->{
            if(!ui.question.getText().strip().equals(q)){error("问题已变化，请重新发送");return;}
            ui.askFiles(files);
        });
    }
    void reviewDelete(){
        if(!visible||working||chosen.isEmpty()||!review(request)||ui.busy||!remove.isVisible())return;
        var items=List.copyOf(chosen);
        if(!request.equals(ui.question.getText().strip())){error("要求已更改，请重新选择");return;}
        var lines=new JTextArea(String.join("\n",items.stream().map(Item::name).toList()));
        lines.setEditable(false);lines.setOpaque(false);lines.setFont(font(13,false));
        var paths=new JScrollPane(lines);paths.setPreferredSize(new Dimension(s(410),s(Math.min(230,36+items.size()*22))));
        int choice=JOptionPane.showOptionDialog(this,new Object[]{"仅将以下 "+items.size()+" 个文件交给 IDE 删除。请核对完整路径。",paths},
            "核对删除范围",JOptionPane.DEFAULT_OPTION,JOptionPane.WARNING_MESSAGE,null,new String[]{"取消","继续到 IDE 删除"},"取消");
        if(choice!=1||!visible||!items.equals(List.copyOf(chosen)))return;
        resolve(items,files->{
            if(!request.equals(ui.question.getText().strip())){error("要求已更改，请重新选择");return;}
            var dm=FileDocumentManager.getInstance();var psi=PsiManager.getInstance(ui.project);
            var targets=new ArrayList<PsiElement>();
            for(var file:files){
                var f=psi.findFile(file);
                if(f==null||!f.isWritable()||dm.isFileModified(file)||!f.isValid()||!file.equals(f.getVirtualFile())){
                    error("有未保存或只读文件，未删除");return;
                }
                targets.add(f);
            }
            var array=targets.toArray(PsiElement[]::new);
            if(!DeleteHandler.shouldEnableDeleteAction(array)){error("当前无法删除，请在工程树中核对");return;}
            hideFiles();ui.state.setText("已交给 IDE · 请核对结果");
            DeleteHandler.deletePsiElement(array,ui.project);
        });
    }
}
