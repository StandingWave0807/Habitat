package habitat;

import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.*;
import com.intellij.openapi.fileEditor.*;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.project.ProjectManagerListener;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.*;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.ui.content.ContentFactory;
import javax.swing.*;
import java.awt.BorderLayout;
import java.util.concurrent.CompletableFuture;
import java.util.*;

// The panel uses open documents and its own local map. It never requires a ready file index.
public final class MapWindow implements ToolWindowFactory, com.intellij.openapi.project.DumbAware {
    @Override public void createToolWindowContent(Project p,ToolWindow w) {
        var ui=new Panel(p);
        var c=ContentFactory.getInstance().createContent(ui,"",false);
        c.setPreferredFocusableComponent(ui.question);
        c.setDisposer(ui::dispose);
        w.getContentManager().addContent(c);
    }

    /** The editor keeps the selection. Only an explicit send hands it to Codex. */
    public static final class AskHere extends DumbAwareAction {
        @Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.BGT;}
        @Override public void update(AnActionEvent e){
            e.getPresentation().setEnabledAndVisible(e.getProject()!=null&&e.getData(CommonDataKeys.EDITOR)!=null);
        }
        @Override public void actionPerformed(AnActionEvent e){
            var p=e.getProject();
            if(p!=null)show(p);
        }
        static void show(Project p){activate(p,owner->{
            owner.workbench.flow.hide();
            if(owner.agentActive())owner.follow.setSelected(false);
            var chats=owner.workbench.chats;
            if((!owner.busy||owner.agentActive())&&chats.editor()!=null)chats.here(chats.editor(),null,"");
            else IdeFocusManager.getInstance(p).requestFocus(owner.question,true);
        });}
        static void activate(Project p,java.util.function.Consumer<Panel> onReady){
            ToolWindow w=ToolWindowManager.getInstance(p).getToolWindow("Habitat");
            if(w==null)return;
            w.activate(()->{
                if(p.isDisposed())return;
                var content=w.getContentManager().getContent(0);
                if(content==null||!(content.getComponent() instanceof Panel owner)||owner.disposed)return;
                onReady.accept(owner);
            },true);
        }
    }

    public static final class PinNote extends DumbAwareAction {
        @Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.BGT;}
        @Override public void update(AnActionEvent e){
            e.getPresentation().setEnabledAndVisible(e.getProject()!=null&&e.getData(CommonDataKeys.EDITOR)!=null);
        }
        @Override public void actionPerformed(AnActionEvent e){
            var ed=e.getData(CommonDataKeys.EDITOR);
            var p=e.getProject();
            if(ed!=null&&p!=null)AskHere.activate(p,ui->ui.notes.pin(ed,ui));
        }
    }
    public static final class FindOnMap extends DumbAwareAction {
        @Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.BGT;}
        @Override public void update(AnActionEvent e){
            e.getPresentation().setEnabledAndVisible(e.getProject()!=null&&e.getData(CommonDataKeys.EDITOR)!=null);
        }
        @Override public void actionPerformed(AnActionEvent e){
            var p=e.getProject();
            var editor=e.getData(CommonDataKeys.EDITOR);
            if(p==null||editor==null||editor.isDisposed())return;
            var doc=editor.getDocument();var sm=editor.getSelectionModel();
            int start=sm.hasSelection()?sm.getSelectionStart():editor.getCaretModel().getOffset();
            int end=sm.hasSelection()?Math.max(start,sm.getSelectionEnd()-1):start;
            int first=doc.getLineNumber(start)+1,last=doc.getLineNumber(end)+1;
            long stamp=doc.getModificationStamp();
            AskHere.activate(p,ui->ui.workbench.atlas.locate(editor,first,last,stamp));
        }
    }

    record Source(VirtualFile file, Document doc, long stamp) {}
    record Spot(String path,int first,int last){
        public String toString(){return path+"   ·   L"+first+"–"+last;}
    }
    record Selection(Editor editor,VirtualFile file,String text,int start,int end,long stamp){
        boolean valid(){return !editor.isDisposed() && file.isValid() && editor.getDocument().getModificationStamp()==stamp;}
    }
    static String executable(){
        String configured=System.getenv("HABITAT_CODEX");
        if(configured!=null&&!configured.isBlank())return configured;
        try(var stream=MapWindow.class.getResourceAsStream("/habitat/local-cli.txt")){
            if(stream!=null){
                String path=new String(stream.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).strip();
                if(java.nio.file.Files.isRegularFile(java.nio.file.Path.of(path)))return path;
            }
        }catch(Exception ignored){}
        // Check the path again on retry. A new installation may be newer than this IDE's PATH.
        for(String dir:new String[]{System.getProperty("user.home")+"/.local/bin",
                System.getenv("LOCALAPPDATA")+"/Microsoft/WindowsApps"}){
            var path=java.nio.file.Path.of(dir,"codex.exe");
            if(path.isAbsolute()&&java.nio.file.Files.isRegularFile(path))return path.toString();
        }
        return "codex.exe";
    }

    static final class Panel extends JPanel {
        final Project project;
        final String binding;
        final PropertiesComponent prefs=PropertiesComponent.getInstance();
        final JCheckBox follow=new JCheckBox("跟随",true),readMode=new JCheckBox("说明",true);
        final JCheckBox share=new JCheckBox("可读取已打开的工程源码");
        final JButton stop=new JButton("停止"),ask=new JButton("提问"),write=new JButton("改写选区"),
                back=new JButton("恢复跟随"),undo=new JButton("还原上次写入");
        final JLabel state=new JLabel("Codex · 就绪");
        final JTextArea answer=new JTextArea();
        final Ink.Entry question=new Ink.Entry("输入问题或任务…");
        final DefaultListModel<Spot> trail=new DefaultListModel<>();

        final Map<String,Source> sources=new LinkedHashMap<>();
        final Presence presence;
        final NoteLayer notes;
        ProjectBridge agent;
        final java.util.concurrent.atomic.AtomicLong sourceVersion=new java.util.concurrent.atomic.AtomicLong();
        boolean agentActive(){return agent!=null&&!agent.ended&&agent.epoch==epoch;}
        final Session session;
        LiveEdit edit;
        volatile boolean disposed,busy,writing,cancelled;
        int epoch;
        final EditorEvents editorEvents=new EditorEvents(r->ApplicationManager.getApplication().invokeLater(r));
        Selection anchor;
        String lastResult="";
        final String base;
        int streamed;
        String failed;

        final GuideDesk guides=new GuideDesk(this);
        final Workbench workbench;
        final TaskMemory memory;
        TaskMemory.Task task,lastWrite;
        AtlasData.Anchor beforeWrite;
        boolean hasMapCopy;

        AtlasData.Anchor taskAnchor(Selection a,boolean afterWrite){
            if(a==null||a.editor.isDisposed()||!a.file.isValid()||!a.file.isInLocalFileSystem()||
                    !a.file.getPath().startsWith(base+"/"))return null;
            String path=a.file.getPath().substring(base.length()+1);
            if(!AtlasData.relative(path))return null;
            var d=a.editor.getDocument();
            int left=afterWrite?edit.start():a.start,right=afterWrite?edit.offset():a.end;
            if(left<0||right<=left||right>d.getTextLength())return null;
            int first=d.getLineNumber(left),last=d.getLineNumber(right-1);
            int lo=d.getLineStartOffset(first),hi=d.getLineEndOffset(last);
            if(hi-lo>100000)return null;
            String text=d.getImmutableCharSequence().subSequence(lo,hi).toString();
            return new AtlasData.Anchor(path,first+1,last+1,AtlasData.digest(text));
        }
        void checkpoint(){
            if(disposed||project.isDisposed()||memory.last()==null&&task==null)return;
            if(memory.last()!=null)prefs.setValue(binding+".tasks",memory.save());
            var map=workbench.atlas;
            if(map.ready&&!hasMapCopy&&map.data.original==null&&!map.data.nodes.isEmpty()){
                String snapshot=AtlasData.G.toJson(map.data);
                if(snapshot.length()<=200000){
                    prefs.setValue(binding+".map",snapshot);hasMapCopy=true;
                    if(map.message.startsWith("本地推测"))map.status("本机工程图 · 虚线关系待确认");
                }
            }
            map.refresh();
        }
        void recordTask(boolean ok){
            if(task==null)return;
            boolean updated=writing&&ok&&!edit.conflict()&&edit.status().startsWith("已写入");
            task.phase=writing&&edit.conflict()?"有冲突":cancelled?"已叫停":!ok?"需检查":
                    !writing?"已讨论":updated?"待核验":"需检查";
            if(updated)task.target=taskAnchor(anchor,true);
            checkpoint();
        }
        Panel(Project p){this(p,null);}
        Panel(Project p,Session.Factory channel) {
            super(new BorderLayout());
            project=p;
            base=Objects.requireNonNullElse(p.getBasePath(),p.getLocationHash());
            binding="habitat.project."+UUID.nameUUIDFromBytes(base.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            String product=com.intellij.openapi.application.ApplicationNamesInfo.getInstance().getProductName();
            String label=System.getProperty("habitat.lab")==null?"Habitat · "+product:"Habitat 测试 · "+product;
            session=channel==null?new Session(()->new Session.Wire(executable(),base),prefs.getValue(binding),label):
                new Session(channel,prefs.getValue(binding),label);
            session.restorePreference(prefs.getValue(binding+".model"));
            memory=TaskMemory.restore(prefs.getValue(binding+".tasks"));
            presence=new Presence(p,()->{if(busy && follow.isSelected())follow.setSelected(false);},this::pauseHere);
            Verification.watch(this);
            stop.setEnabled(false);back.setEnabled(false);undo.setEnabled(false);
            stop.addActionListener(e->cancel());
            back.addActionListener(e->{follow.setSelected(true);if(agentActive())agent.locate();else if(writing&&busy&&edit!=null)locateWrite();else if(!trail.isEmpty())showSpot(trail.lastElement());});
            follow.addActionListener(e->{if(follow.isSelected())back.doClick();else presence.clear();});
            readMode.addActionListener(e->toggleNotes());
            undo.addActionListener(e->{
                if(workbenchFlow().hasChanges()){workbenchFlow().undo();return;}
                if(edit!=null&&!busy){
                    presence.hidePointer();presence.forget();presence.clearPlan();
                    boolean ok=edit.restore();
                    if(lastWrite!=null){
                        lastWrite.phase=ok?"已还原":"需检查";
                        if(ok)lastWrite.target=beforeWrite;
                        checkpoint();
                    }
                    state.setText(ok?"已还原选区":"选区已变化，已保留当前修改");
                    undo.setEnabled(false);
                }
            });
            ask.addActionListener(e->start(false));write.addActionListener(e->start(true));
            notes=project.getService(NoteLayer.class);
            session.experience=notes.experience;
            workbench=new Workbench(this);
            notes.attach(this);
            ApplicationManager.getApplication().getMessageBus().connect(presence).subscribe(ProjectManager.TOPIC,new ProjectManagerListener(){
                @Override public void projectClosingBeforeSave(Project closing){
                    if(closing==project&&!disposed&&busy&&!closing.isDisposed())cancel();
                }
            });
            add(workbench);
        }

        void toggleNotes(){
            presence.mode(readMode.isSelected());
            notes.reading(readMode.isSelected());
        }
        FeatureFlow workbenchFlow(){return workbench.flow;}
        volatile CompletableFuture<String> pending;
        com.intellij.openapi.ui.popup.JBPopup decisionPopup,pausePopup;
        Ink.Entry decisionInput,revision;
        JButton decisionSend,rewrite;
        String instruction,decisionQuestion;
        AtlasData.Anchor decisionAt;
        AtlasData.Anchor decisionTarget(){
            if(anchor!=null&&anchor.valid())return taskAnchor(anchor,false);
            if(trail.isEmpty())return null;
            var last=trail.lastElement();var src=sources.get(last.path());
            if(src==null||src.stamp()!=src.doc().getModificationStamp()||!ProjectFiles.accepted(last.path()))return null;
            var doc=src.doc();
            if(last.first()<1||last.last()<last.first()||last.last()>doc.getLineCount())return null;
            int start=doc.getLineStartOffset(last.first()-1),end=doc.getLineEndOffset(last.last()-1);
            if(end<=start||end-start>12000)return null;
            return new AtlasData.Anchor(last.path(),last.first(),last.last(),AtlasData.digest(doc.getImmutableCharSequence().subSequence(start,end).toString()));
        }
        JPanel popupSurface;

        void closePopup(){
            if(pausePopup!=null&&!pausePopup.isDisposed())pausePopup.cancel();
            pausePopup=null;
        }
        void endDecision(String reply){
            var future=pending;
            pending=null;presence.clearSignal();
            if(decisionPopup!=null&&!decisionPopup.isDisposed())decisionPopup.cancel();
            decisionPopup=null;
            if(future!=null)future.complete(reply);
        }
        void requestDecision(int n,String message,CompletableFuture<String> future){
            if(disposed||epoch!=n||!busy||cancelled){future.complete(null);return;}
            pending=future;
            decisionQuestion=message;decisionInput=null;
            boolean atPen=agentActive()&&(agent.current!=null||agent.preparing!=null);
            decisionAt=message.startsWith("【架构】")||atPen?null:decisionTarget();
            workbench.chats.close();
            try{
                remember();
                presence.bookmark();
                presence.planState("waiting");
                if(agentActive()&&message.startsWith("【架构】"))workbench.atlas.expand();
                else if(atPen)agent.locate();
                else if(anchor!=null&&anchor.valid()){
                    var ed=presence.open(anchor.file);
                    if(ed!=null)ed.getScrollingModel().scrollTo(ed.offsetToLogicalPosition(anchor.start),ScrollType.CENTER);
                }else if(!trail.isEmpty())showSpot(trail.lastElement());
                state.setText("等待确认");
                answer.append("\n"+message+"\n");
                reopenDecision();
            } catch(RuntimeException ex){failed="提问失败 · "+ex.getMessage();cancel();}
        }
        void reopenDecision(){
            if(pending==null||disposed)return;
            if(decisionPopup!=null&&decisionPopup.isVisible()){decisionInput.requestFocusInWindow();return;}
            String previous=decisionInput==null?"":decisionInput.getText();
            var field=new Ink.Entry("输入答复…");
            field.setText(previous);decisionInput=field;
            var send=new Ink.Key("答复并继续","send","提交答复并继续当前任务",32,()->{
                String reply=field.getText().strip();if(reply.isBlank()||pending==null)return;
                if(IdeTool.stopWords(reply)){cancel();return;}
                answer.append(Conversations.USER_PREFIX+reply+"\n\n");
                presence.planState(agentActive()&&agent.current!=null?"writing":agentActive()&&agent.preparing!=null?"preparing":"plan");
                if(task!=null&&(agentActive()||!task.nodeId.isBlank())){task.rememberDecision(reply);checkpoint();}
                workbench.chats.decision(decisionQuestion,reply,decisionAt);
                endDecision(reply);
                state.setText("已答复 · 任务继续执行");
            });
            send.primary=true;decisionSend=send;field.shortcuts(()->send.doClick(0));
            Editor ed=FileEditorManager.getInstance(project).getSelectedTextEditor();
            var secondary=new Ink.Key("停止本轮",null,"停止本轮，不提交答复",30,this::cancel);
            int pos=anchor!=null&&anchor.editor==ed&&anchor.valid()?anchor.start:-1;
            if(decisionAt!=null&&pos<0&&sources.containsKey(decisionAt.path())){
                var src=sources.get(decisionAt.path());
                if(src.doc().getModificationStamp()==src.stamp()){
                    ed=presence.open(src.file());
                    if(ed!=null&&ed.getDocument()==src.doc())pos=src.doc().getLineStartOffset(decisionAt.first()-1);
                }
            }
            if(!decisionQuestion.startsWith("【架构】")){
                if(agentActive()&&(agent.current!=null||agent.preparing!=null)&&agent.target!=null){
                    ed=presence.open(agent.target.file());
                    if(ed!=null&&ed.getDocument()==agent.target.editor().getDocument())
                        pos=agent.current!=null?agent.current.offset():agent.target.start();
                    presence.planState("waiting");
                }
                if(pos>=0)presence.signal(ed,pos,false);
            }
            decisionPopup=popup(ed,pos,
                    "需要确认",decisionQuestion,field,secondary,send);
        }
        com.intellij.openapi.ui.popup.JBPopup popup(Editor ed,int offset,String title,String detail,
                Ink.Entry field,Ink.Key secondary,Ink.Key primary){
            JTextArea desc=null;
            if(detail!=null){desc=Workbench.area();desc.setText(detail);}
            return popupText(ed,offset,title,desc,field,secondary,primary);
        }
        com.intellij.openapi.ui.popup.JBPopup popupText(Editor ed,int offset,String title,JTextArea desc,
                Ink.Entry field,Ink.Key secondary,Ink.Key primary){
            var shell=new JPanel(new BorderLayout(0,Ink.s(9)));
            shell.setBorder(Ink.pad(12,12,12,12));shell.setBackground(Ink.paper);
            shell.add(Ink.heading("spark","Codex",title),BorderLayout.NORTH);
            int width=Ink.s(370);
            if(ed!=null&&!ed.isDisposed())width=Math.min(width,Math.max(Ink.s(254),ed.getContentComponent().getWidth()-Ink.s(42)));
            if(desc!=null){
                desc.setSize(width,Short.MAX_VALUE);
                desc.setCaretPosition(0);
                var scroll=Ink.scroll(desc);scroll.setPreferredSize(new java.awt.Dimension(width,desc==workbench.chats.stream?Ink.s(134):Math.min(Ink.s(128),desc.getPreferredSize().height+Ink.s(5))));
                shell.add(scroll);
            }
            var actions=Ink.row();
            actions.add(secondary);actions.add(Box.createHorizontalGlue());actions.add(primary);
            var form=new Ink.Frame(field,actions);
            form.maxRows=2;form.resizeText();
            shell.add(form,BorderLayout.SOUTH);
            shell.setPreferredSize(new java.awt.Dimension(width+Ink.s(24),shell.getPreferredSize().height));
            return showSurface(ed,offset,shell,field);
        }
        com.intellij.openapi.ui.popup.JBPopup showSurface(Editor ed,int offset,JPanel shell,JComponent field){
            popupSurface=shell;
            var popup=com.intellij.openapi.ui.popup.JBPopupFactory.getInstance()
                .createComponentPopupBuilder(shell,field).setRequestFocus(true).setMovable(true)
                .setCancelOnClickOutside(true).setResizable(true).setBorderColor(Ink.line).createPopup();
            if(ed!=null&&!ed.isDisposed()&&ed.getContentComponent().isShowing()){
                var pos=ed.offsetToXY(Math.min(ed.getDocument().getTextLength(),offset<0?ed.getCaretModel().getOffset():offset));
                pos.y+=ed.getLineHeight();
                var view=ed.getScrollingModel().getVisibleArea();
                pos.y=Math.max(view.y,Math.min(pos.y,view.y+view.height-shell.getPreferredSize().height));
                pos.x=Math.max(view.x,Math.min(pos.x,view.x+view.width-shell.getPreferredSize().width));
                popup.show(new com.intellij.ui.awt.RelativePoint(ed.getContentComponent(),pos));
            }else popup.showInCenterOf(this);
            return popup;
        }
        void pauseHere(){
            if(agentActive()){agent.pause();return;}
            if(!busy||!writing||cancelled||edit==null||anchor==null)return;
            var target=anchor;
            cancel();
            if(edit.conflict()||target.editor.isDisposed())return;
            if(workbench.flow.active()){
                var note=new Ink.Entry("调整要求（留空沿用原任务）");revision=note;
                var backToDesk=new Ink.Key("保持停止",null,"保持停止",30,this::closePopup);
                var prepare=new Ink.Key("核对剩余范围","right","恢复草稿，不自动发送",31,()->{
                    if(busy||disposed)return;
                    closePopup();var node=workbench.atlas.data.find(task.nodeId);
                    if(node==null){state.setText("工程图节点已变化");return;}
                    workbench.flow.choose(node,task);
                    if(!note.getText().isBlank())question.setText(note.getText());
                });
                rewrite=prepare;prepare.on(true);prepare.setEnabled(!busy);
                pausePopup=popup(target.editor,edit.start(),"写入已停止", "已还原未完成的代码段，已完成的修改保留。可在侧栏调整要求或回退。",note,backToDesk,prepare);
                return;
            }
            int left=edit.start(),right=edit.offset();
            var doc=target.editor.getDocument();
            if(left<0||right>doc.getTextLength()||left>=right||
                    !target.text.equals(doc.getImmutableCharSequence().subSequence(left,right).toString()))return;
            long stamp=doc.getModificationStamp();
            var field=new Ink.Entry("调整要求（留空按原要求重试）");revision=field;
            var discuss=new Ink.Key("转至侧栏",null,"在侧栏继续讨论",30,()->{
                closePopup();workbench.discuss(field.getText());
            });
            var button=new Ink.Key("重新改写","edit","在原选区重新开始",32,()->{
                if(busy||disposed)return;
                closePopup();
                if(target.editor.isDisposed()||!target.file.isValid()||doc.getModificationStamp()!=stamp||
                   FileEditorManager.getInstance(project).getSelectedTextEditor()!=target.editor){
                    state.setText("目标已变化，请重新选中");
                    workbench.discuss(field.getText());return;
                }
                target.editor.getSelectionModel().setSelection(left,right);
                question.setText(field.getText().isBlank()?instruction:field.getText());
                start(true);
            });
            rewrite=button;button.primary=true;rewrite.setEnabled(!busy);
            field.shortcuts(()->rewrite.doClick(0));
            pausePopup=popup(target.editor,left,"写入已停止，原文已恢复",null,field,discuss,button);
        }
        JButton retainConflict,adoptConflict;
        Selection singleConflict;
        record Adoption(LiveEdit edit,Selection selected,AtlasData.Anchor prior){}
        boolean unresolved(){
            if(singleConflict!=null){state.setText("请先处理上次冲突");workbench.flow.hide();singleChoice();return true;}
            return workbench.flow.unresolved();
        }
        void singleChoice(){
            if(singleConflict==null||edit==null||!edit.conflict()||busy)return;
            var pendingEdit=edit;
            resolve(singleConflict,pendingEdit,()->{
                if(edit!=pendingEdit)return;
                presence.clearSignal();singleConflict=null;pendingEdit.dispose();edit=null;
                if(lastWrite!=null)lastWrite.phase="需检查";
                checkpoint();workbench.sync();
            },result->{
                if(edit!=pendingEdit){result.edit.dispose();return;}
                presence.clearSignal();singleConflict=null;pendingEdit.dispose();edit=result.edit;beforeWrite=result.prior;undo.setEnabled(true);
                if(lastWrite!=null){lastWrite.phase="待核验";lastWrite.target=taskAnchor(result.selected,true);}
                checkpoint();workbench.sync();
            });
        }
        void resolve(Selection original,LiveEdit candidate,Runnable keep,
                java.util.function.Consumer<Adoption> adopted){
            if(busy||disposed)return;
            if(!original.file.isValid()){
                if(JOptionPane.showConfirmDialog(this,"原文件不可用。是否保留现有文件并结束冲突处理？","处理冲突",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION)keep.run();
                return;
            }
            var ed=presence.open(original.file);
            if(ed==null||ed.isDisposed())return;
            var sel=ed.getSelectionModel();var doc=ed.getDocument();
            int left=sel.getSelectionStart(),right=sel.getSelectionEnd();
            var before=new Selection(ed,original.file,sel.getSelectedText(),left,right,doc.getModificationStamp());
            var field=new Ink.Entry("输入替代方案，在侧栏继续讨论…");
            var retain=new Ink.Key("保留当前内容",null,"保留当前文档，结束冲突",30,()->{
                if(busy)return;closePopup();keep.run();state.setText("已保留当前内容");
            });
            boolean usable=candidate.completeCandidate()&&right>left&&right-left<=120000;
            var apply=new Ink.Key("替换选区","edit","只用完整候选替换当前选区",30,()->{
                if(busy||disposed||!usable||!before.valid()||sel.getSelectionStart()!=left||sel.getSelectionEnd()!=right||
                   ed.isViewer()||!ed.getDocument().isWritable()||!TrustedProjects.isProjectTrusted(project)){
                    state.setText("请重新选中要替换的范围");return;
                }
                var prior=taskAnchor(before,false);
                if(prior==null){state.setText("无法核对目标，请重新选择");return;}
                var replacement=new LiveEdit(project,ed,left,right);
                replacement.feed("<<<CODE>>>"+candidate.candidate()+"<<<END>>>");replacement.finish(true);
                if(replacement.conflict()||!replacement.canRestore()){
                    replacement.dispose();state.setText("范围已变化，未应用候选修改");return;
                }
                closePopup();adopted.accept(new Adoption(replacement,before,prior));state.setText("已应用候选修改 · 待核验");
            });
            retainConflict=retain;adoptConflict=apply;
            apply.setEnabled(usable);apply.on(usable);
            field.shortcuts(()->{
                if(!field.getText().isBlank()){
                    closePopup();workbench.flow.hide();workbench.discuss(field.getText());
                }
            });
            String detail=(usable?"候选修改将替换选区中的 "+(right-left)+" 个字符。":
                candidate.completeCandidate()?"请在原文件中选择替换范围，然后重新处理冲突。":"候选修改不完整，无法写入。");
            pausePopup=popup(ed,left,"处理冲突",detail+"\n\n"+candidate.candidate(),field,retain,apply);
        }

        static boolean shouldFollow(boolean follow,boolean stopped,boolean disposed){return follow&&!stopped&&!disposed;}
        void dispose(){
            if(agentActive()){agent.abort();agent.release();}
            guides.close();notes.detach(this);
            disposed=true;epoch++;closePopup();endDecision(null);workbench.release();
            remember();
            if(edit!=null)edit.dispose();
            Disposer.dispose(presence);
            session.close();
        }
        void remember(){
            if(session.id()!=null&&!session.id().equals(prefs.getValue(binding)))prefs.setValue(binding,session.id());
        }
        void cancel(){
            if(!busy||cancelled)return;
            if(workbench.connecting){
                if(!workbench.handingOff){
                    cancelled=true;session.stop();if(!workbench.firstRun.working)state.setText("正在取消连接");
                }
                return;
            }
            cancelled=true;
            stop.setEnabled(false);
            session.stop();endDecision(null);presence.planState("stopped");
            presence.hidePointer();presence.clear();presence.forget();
            if(agentActive()){agent.verification.stop();agent.abort();task.phase="已叫停";checkpoint();}
            else if(workbench.flow.active())workbench.flow.interrupt();
            else{
                if(writing){edit.finish(false);workbench.paused(anchor,edit);}
                recordTask(false);
            }
            state.setText("写入已停止 · 等待任务结束");
            question.requestFocusInWindow();
        }
        void showSpot(Spot s){
            var src=sources.get(s.path());presence.clear();
            if(src==null||!src.file.isValid()||src.doc.getModificationStamp()!=src.stamp){
                state.setText("文件已变化，跳过旧位置");return;
            }
            var ed=presence.open(src.file);
            if(ed!=null&&ed.getDocument()==src.doc)presence.illuminate(ed,s.first(),s.last());
        }
        void locateWrite(){
            if(anchor!=null&&!anchor.editor.isDisposed()&&anchor.file.isValid()){
                var ed=anchor.editor;
                if(FileEditorManager.getInstance(project).getSelectedTextEditor()!=ed)presence.open(anchor.file);
                if(cancelled||ed.isDisposed())return;
                int pos=Math.min(ed.getDocument().getTextLength(),edit.offset());
                ed.getScrollingModel().scrollTo(ed.offsetToLogicalPosition(pos),ScrollType.MAKE_VISIBLE);
            }
        }
        void start(boolean wantWrite){
            if(wantWrite&&unresolved())return;
            if(workbench.flow.reviewing()){workbench.flow.scope.send(wantWrite);return;}
            if(workbench.flow.visible){state.setText("请先选择继续或返回对话");return;}
            if(workbench.picker.visible){workbench.picker.send();return;}
            if(!wantWrite&&!workbench.picker.attached.isEmpty()){workbench.picker.sendAttached();return;}
            start(wantWrite,null);
        }
        void askFiles(java.util.List<VirtualFile> files){start(false,files);}
        // A deictic question may refer to the visible caret line. Never attach a whole file implicitly.
        void askLine(){
            var ed=FileEditorManager.getInstance(project).getSelectedTextEditor();
            if(ed==null||ed.isDisposed()||!TrustedProjects.isProjectTrusted(project)||base==null){onlyQuestion();return;}
            var d=ed.getDocument();var f=FileDocumentManager.getInstance().getFile(d);
            String path=workbench.atlas.relativePath(f);
            if(f==null||!ProjectFiles.accepted(path)){onlyQuestion();return;}
            try{ProjectBridge.safePath(java.nio.file.Path.of(base),path,false);}
            catch(java.io.IOException invalid){state.setText("源码不可用 · 未发送");return;}
            int line=d.getLineNumber(ed.getCaretModel().getOffset());
            int a=d.getLineStartOffset(line),b=d.getLineEndOffset(line);
            if(a==b){onlyQuestion();return;}
            if(b-a>12000){state.setText("选区长度不能超过 12000 个字符");return;}
            String code=d.getImmutableCharSequence().subSequence(a,b).toString();
            if(code.isBlank()){onlyQuestion();return;}
            if(workbench.deferForResume(this::askLine))return;
            String q=question.getText().strip();
            dispatch(q,false,new Selection(ed,f,code,a,b,d.getModificationStamp()),Map.of(),Map.of(),
                    q+"\nSelected "+path+" L"+(line+1)+" (selection as JSON): "+new com.google.gson.Gson().toJson(code),null);
        }
        void onlyQuestion(){start(false,java.util.List.of());}
        void start(boolean wantWrite,java.util.List<VirtualFile> reviewed){
            if(disposed||busy)return;
            if(!TrustedProjects.isProjectTrusted(project)){state.setText("仅在可信工程中启用");return;}
            var fm=FileEditorManager.getInstance(project);
            var ed=fm.getSelectedTextEditor();
            var dm=FileDocumentManager.getInstance();
            var picker=workbench.picker;
            String q=question.getText().strip();
            boolean fileReview=Intent.fileReview(q,wantWrite);
            if(reviewed==null&&fileReview&&(!wantWrite||ed==null||!ed.getSelectionModel().hasSelection()
                    ||q.matches("(?s).*(文件|程序|脚本|目录|\\bfiles?\\b).*"))){picker.showFiles(q);return;}
            Selection a=null;
            if(reviewed==null&&ed!=null&&ed.getSelectionModel().hasSelection()){
                var sm=ed.getSelectionModel();
                var d=ed.getDocument();
                var f=dm.getFile(d);
                if(f!=null){
                    if(sm.getSelectionEnd()-sm.getSelectionStart()>12000){state.setText("请缩小选区至 12000 字符以内");return;}
                    a=new Selection(ed,f,sm.getSelectedText(),sm.getSelectionStart(),sm.getSelectionEnd(),d.getModificationStamp());
                }
            }
            if(a==null&&(wantWrite||q.isEmpty())){state.setText("请在编辑器中选择代码");return;}
            if(wantWrite&&(q.isEmpty()||!a.file.isWritable()||!a.editor.getDocument().isWritable()||a.editor.isViewer()
                    ||!a.file.isInLocalFileSystem()||!a.file.getPath().startsWith(base+"/"))){
                state.setText("请输入改写要求并选择工程内可写的代码");return;
            }
            if(q.isEmpty())q="解释这段代码的功能和逻辑。";
            Map<String,String> files=new LinkedHashMap<>();
            Map<String,Source> lookup=new LinkedHashMap<>();
            if(reviewed!=null){
                if(reviewed.size()>ProjectFiles.MAX_FILES){picker.error("本轮最多选 12 项");return;}
                for(var f:reviewed){
                    String name=workbench.atlas.relativePath(f);
                    if(!f.isValid()||!f.isInLocalFileSystem()||!ProjectFiles.accepted(name)||f.isDirectory()){
                        picker.error("文件不可用，请重新选择");return;
                    }
                    var d=dm.getDocument(f);
                    if(d==null||d.getTextLength()>ProjectFiles.MAX_CHARS){picker.error("文件不可读或超过 25 万字符");return;}
                    files.put(name,d.getText());lookup.put(name,new Source(f,d,d.getModificationStamp()));
                }
            }else if(share.isSelected())for(var f:fm.getOpenFiles()){
                if(!f.isInLocalFileSystem()||!f.getPath().startsWith(base+"/")||f.isDirectory()
                    ||!f.getName().matches("(?i).+\\.(py|pyi|java|kt|kts|js|ts|tsx|jsx|go|rs|c|cpp|h|swift)$"))continue;
                var d=dm.getCachedDocument(f);
                if(d==null)continue;
                if(d.getTextLength()>250000||files.size()>=12){
                    picker.showFiles(q);return;
                }
                String name=f.getPath().substring(base.length()+1);
                files.put(name,d.getText());lookup.put(name,new Source(f,d,d.getModificationStamp()));
            }
            if(workbench.deferForResume(()->{
                // A reviewed attachment must go through timestamp and path checks again.
                if(reviewed!=null&&!reviewed.isEmpty())picker.send();
                else start(wantWrite,reviewed);
                if(busy&&!workbench.connecting)workbench.compose=false;
            }))return;
            picker.deletionQuestion=reviewed!=null&&!reviewed.isEmpty()&&fileReview?q:"";
            if(picker.visible){picker.dismiss();workbench.filesView(false);}
            String target="";
            if(a!=null){
                var d=a.editor.getDocument();
                String path=a.file.getPath().startsWith(base+"/")?a.file.getPath().substring(base.length()+1):a.file.getName();
                target="Selected "+path+" L"+(1+d.getLineNumber(a.start))+"–"+(1+d.getLineNumber(a.end-1))+
                    " (selection as JSON): "+new com.google.gson.Gson().toJson(a.text)+"\n";
            }
            String prompt=target.isEmpty()?q:q+"\n"+target;
            if(reviewed!=null&&!reviewed.isEmpty()){
                prompt+="\n本轮仅核对勾选的工程文件，使用 inspect_code 按行读取，结论附文件名和行号。";
                if(fileReview)prompt+="只核对这些候选的用途与保留风险，区分测试基础设施、示例和正式实现。不确定用户指的是哪一种时只解释区别，先问对方想保留哪一类，不猜测应删哪项。只在结论中说明还未删除。文件删除由用户在 Habitat 的回形针列表重新勾选并通过 IDE 确认，禁止声称已经删除。";
            }
            dispatch(q,wantWrite,a,files,lookup,prompt,null);
        }
        void dispatchFeature(String question,boolean write,FeatureScope.Prepared prepared){
            dispatch(question,write,null,Map.of(),Map.of(),"",prepared);
        }
        void dispatch(String q,boolean wantWrite,Selection a,Map<String,String> files,
                      Map<String,Source> lookup,String request,FeatureScope.Prepared bundle){
            var flow=workbench.flow;
            if(bundle==null)workbench.consumed();
            presence.clearSignal();agent=null;
            if(bundle==null)flow.hide();
            trail.clear();sources.clear();sources.putAll(lookup);presence.clear();presence.forget();
            presence.clearPlan();presence.trackActiveFile();
            closePopup();instruction=q;anchor=a;busy=true;writing=wantWrite;cancelled=false;failed=null;streamed=0;
            if(wantWrite){
                if(edit!=null)edit.dispose();
                edit=null;singleConflict=null;
                if(bundle==null){
                    flow.releaseChanges();
                    edit=new LiveEdit(project,a.editor,a.start,a.end);
                    presence.point(a.editor,a.start,false);
                    presence.building(a.editor,edit,q);
                }
            }
            task=memory.begin(q,wantWrite,taskAnchor(a,false),bundle!=null);
            if(wantWrite){lastWrite=task;beforeWrite=task.target;}
            checkpoint();
            var chats=workbench.chats;
            String scopedRequest=request;
            if(!chats.inline&&files.isEmpty()&&bundle==null){
                if(a==null||chats.fresh)scopedRequest+=chats.reference();
                else if(!wantWrite)scopedRequest+=chats.previous(chats.log.forCode(taskAnchor(a,false)));
            }
            final String sent=scopedRequest;
            workbench.begin(q);
            if(bundle!=null){flow.start(bundle,wantWrite);checkpoint();}
            answer.setText(Conversations.USER_PREFIX+q+"\n\n");
            question.setText("");
            state.setText("Codex · "+(session.id()==null?"正在连接":"正在恢复工程会话"));
            ask.setEnabled(false);write.setEnabled(false);share.setEnabled(false);
            undo.setEnabled(false);stop.setEnabled(true);back.setEnabled(writing);
            final int n=++epoch;
            workbench.sync();
            boolean draft=guides.generating;
            var events=new Session.Events(){
                public boolean guideDraft(){return draft;}
                public void bound(){
                    editorEvents.execute(()->{
                        if(!disposed && !project.isDisposed()){remember();workbench.sync();}
                    });
                }
                public String decide(String q){
                    var future=new CompletableFuture<String>();
                    editorEvents.execute(()->requestDecision(n,q,future));
                    try{return future.get();}
                    catch(InterruptedException ex){Thread.currentThread().interrupt();return null;}
                    catch(java.util.concurrent.ExecutionException ex){return null;}
                }
                public void plan(java.util.List<String> steps){post(n,()->{
                    if(anchor==null||!anchor.valid())return;
                    if(follow.isSelected())presence.open(anchor.file);
                    presence.plan(anchor.editor,anchor.start,steps,detail->workbench.discuss("关于「"+detail+"」，"));
                    state.setText("执行计划 · "+steps.size()+" 步");
                });}
                public void text(String t){post(n,()->delta(t));}
                public void focus(String file,int first,int last){post(n,()->{
                    var spot=new Spot(file,first,last);
                    trail.addElement(spot);back.setEnabled(true);
                    if(AtlasData.relative(file)&&!task.reads.contains(file)&&task.reads.size()<12){
                        task.reads.add(file);workbench.atlas.refresh();
                    }
                    state.setText("读取 · "+spot);
                    if(shouldFollow(follow.isSelected(),cancelled,disposed))showSpot(spot);
                });}
            };
            Thread.startVirtualThread(()->{
                String result;
                try{result=bundle==null?session.run(files,sent,wantWrite,events):
                    session.runFeature(bundle.request(),q,wantWrite,events);}
                catch(Exception e){result="连接失败 · "+e.getMessage();}
                final String done=result;
                editorEvents.execute(()->{if(!disposed && n==epoch)finish(done);});
            });
        }
        void post(int n,Runnable task){
            editorEvents.execute(()->{
                if(disposed||n!=epoch||!busy||cancelled)return;
                try{remember();task.run();}
                catch(RuntimeException ex){failed="已停止 · "+(ex instanceof IllegalArgumentException?ex.getMessage():"请检查当前代码位置");cancel();}
            });
        }
        void delta(String t){
            streamed++;
            if(!writing){
                answer.append(t);answer.setCaretPosition(answer.getDocument().getLength());
                return;
            }
            if(workbench.flow.active()){workbench.flow.accept(t);return;}
            writeDelta(t);
        }
        void writeDelta(String t){
            int old=edit.updates();
            edit.feed(t);
            if(edit.updates()>old && !edit.conflict()){
                presence.clear();
                if(old==0){
                    presence.planState("writing");
                    if(follow.isSelected())locateWrite();
                    if(cancelled||disposed||!busy)return;
                }
                presence.progress(anchor.editor,edit);
                presence.point(anchor.editor,edit.offset(),true);
                if(follow.isSelected())presence.revealPointer();
                state.setText("Codex · 正在写入");
            }else if(edit.conflict()){presence.hidePointer();presence.planState("error");presence.signal(anchor.editor,edit.start(),true);state.setText(edit.status());}
        }
        void finish(String result){
            remember();
            busy=false;lastResult=result;
            if(rewrite!=null)rewrite.setEnabled(true);
            boolean ok=!cancelled&&"completed".equals(result);
            presence.hidePointer();
            if(workbench.flow.active()){
                workbench.flow.finish(ok,result);
                unlock();return;
            }
            if(writing){
                presence.forget();
                edit.finish(ok);
                boolean unchanged=ok&&!edit.conflict()&&edit.status().equals("内容未变");
                boolean written=ok&&!edit.conflict()&&edit.changed()&&edit.status().startsWith("已写入");
                presence.planState(cancelled?"stopped":written?"done":unchanged?"unchanged":"error");
                if(written)
                    presence.completed(anchor.editor,edit.start(),edit.offset(),anchor.text());
                answer.append(edit.status()+"\n");
                if(!written&&!unchanged&&!edit.candidate().isBlank())
                    workbench.chats.showCandidate("候选修改",edit.candidate());
                if(edit.conflict()){
                    singleConflict=anchor;presence.signal(anchor.editor,edit.start(),true);
                    answer.append("\n已保留当前文档。请选择处理范围，点击「冲突」查看候选修改。");
                }
            }else if(ok&&!workbench.chats.inline&&anchor!=null&&anchor.valid()&&streamed>0){
                String text=answer.getText();int pos=instruction.length()+Conversations.USER_PREFIX.length();
                var selected=anchor;
                String reply=text.substring(pos+2).strip();
                presence.reply(selected.editor,selected.start,reply,()->{
                    if(!busy&&selected.valid())notes.reply(selected,this,reply);
                });
            }
            String label=failed!=null?failed:cancelled?"已中断 · 等待下一次操作":ok?(writing?edit.status():"已答复"):result;
            if(!ok&&!cancelled)answer.append("\n"+label);
            recordTask(ok);
            state.setText(label);state.setToolTipText(label);
            unlock();
        }
        void unlock(){
            guides.finish(workbench.chats.streamed,!cancelled&&failed==null&&"completed".equals(lastResult));
            workbench.chats.finish();
            ask.setEnabled(true);write.setEnabled(true);share.setEnabled(true);stop.setEnabled(false);
            undo.setEnabled(workbench.flow.hasChanges()||edit!=null&&!edit.conflict()&&edit.status().contains("已写入"));
            workbench.sync();
        }
    }
}


