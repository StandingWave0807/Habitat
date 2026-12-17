package habitat;

import com.intellij.openapi.editor.*;
import com.intellij.openapi.fileEditor.*;
import com.intellij.openapi.wm.*;
import java.util.*;
import javax.swing.*;
import static habitat.AtlasData.*;
import static habitat.FeatureTask.*;

/** Binds a reviewed plan to native editors. All mutations happen on the IDE event thread. */
final class FeatureFlow implements FeatureTask.Sink {
    final Workbench desk;
    final MapWindow.Panel ui;
    final FeatureDeck deck;
    final FeatureScope scope;
    final LinkedHashMap<Anchor,Anchor> available=new LinkedHashMap<>();
    private final List<Change> changes=new ArrayList<>();
    private record Change(LiveEdit edit,TaskMemory.Task task,TaskMemory.Part part,Anchor previous,MapWindow.Selection selection){}
    private FeatureScope.Prepared prepared;
    private FeatureTask.Stream stream;
    private TaskMemory.Part current;
    private TaskMemory.Task last,continuing;
    private Change conflict;
    boolean visible;
    private String request="";
    FeatureFlow(Workbench desk){
        this.desk=desk;ui=desk.ui;
        deck=new FeatureDeck(desk::sync,desk.atlas::revisit,this::hide);
        scope=new FeatureScope(this);
    }
    boolean active(){return stream!=null;}
    boolean reviewing(){return visible&&deck.review;}
    boolean hasChanges(){return !changes.isEmpty();}
    void show(){
        desk.library.close();
        if(desk.picker.visible)desk.picker.hideFiles();
        desk.picker.attached=java.util.List.of();
        if(!visible){desk.remove(desk.feed);desk.add(deck,java.awt.BorderLayout.CENTER);visible=true;}
        desk.reads.setVisible(false);desk.layoutMap();desk.sync();
    }
    void hide(){
        if(!visible||active())return;
        scope.reset();visible=false;deck.review=false;continuing=null;
        desk.remove(deck);desk.add(desk.feed,java.awt.BorderLayout.CENTER);
        desk.compose=false;desk.layoutMap();desk.sync();
    }
    void choose(Node node){choose(node,null);}
    void choose(Node node,TaskMemory.Task old){
        if(ui.busy||ui.disposed){ui.state.setText("请先结束当前任务");return;}
        scope.reset();continuing=old;available.clear();
        List<Anchor> marked=new ArrayList<>();
        for(var a:node.anchors){
            Anchor latest=ui.memory.latest(node,a);
            available.put(a,latest);
            if(old!=null)for(var p:old.parts)
                if(a.equals(p.original)&&Set.of("待处理","待开始","撰写中","已叫停","需检查","有冲突").contains(p.phase))
                    marked.add(latest);
        }
        deck.choose(node,available,marked);
        desk.compose=false;show();
        ui.state.setText("核对范围后发送");
        if(old!=null&&ui.question.getText().isBlank()){
            String original=old==last?request:old.title;
            ui.question.setText("继续「"+original+"」。仅处理本轮所选的剩余位置。");
        }
        var w=ToolWindowManager.getInstance(ui.project).getToolWindow("Habitat");
        if(w!=null)w.activate(()->{if(!ui.disposed)ui.question.requestFocusInWindow();},true);
        if(old!=null&&old.write&&!marked.isEmpty())desk.mode(true);
    }

    void record(TaskMemory.Task task){
        if(task==null||ui.busy&&!active())return;
        desk.compose=false;
        deck.progress(task,active());show();
        if(active())return;
        if(task==last&&conflict!=null){
            deck.action("处理冲突","branch",this::resolveConflict).on(true);
            deck.revalidate();deck.repaint();return;
        }
        boolean more=task.parts.stream().anyMatch(p->Set.of("待处理","待开始","撰写中","已叫停","需检查","有冲突").contains(p.phase));
        deck.action(more&&task.write?"调整并继续":"继续讨论","ask",()->{
            Node n=desk.atlas.data.find(task.nodeId);
            if(n==null){ui.state.setText("请等待工程图加载完成或重新关联");return;}
            choose(n,task);
        });
        if(task==last&&hasChanges()&&conflict==null)deck.action("回退","undo",this::undo);
        deck.revalidate();deck.repaint();
    }
    void start(FeatureScope.Prepared input,boolean writing){
        var t=ui.task;t.attach(input.node().id,input.request());
        for(int i=0;i<t.parts.size();i++){
            var p=t.parts.get(i);
            p.original=available.entrySet().stream().filter(e->e.getValue().equals(p.position))
                .map(Map.Entry::getKey).findFirst().orElse(p.position);
            if(!writing)p.phase="未改动";
        }
        if(!writing){input.release();hide();return;}
        if(last==null||last!=continuing)releaseChanges();
        else if(conflict!=null){conflict.edit.dispose();conflict=null;}
        last=t;request=ui.instruction;prepared=input;
        stream=new FeatureTask.Stream(input.targets().size(),this);
        current=null;record(last);
    }
    void accept(String text){
        if(!active()||ui.cancelled)return;
        stream.accept(text);
    }
    @Override public void plan(List<Step> steps){
        last.plan(steps);ui.state.setText("计划已生成 · 共 "+steps.size()+" 处");
        saveProgress();
    }
    private void saveProgress(){
        ui.checkpoint();
        if(visible)deck.progress(last,true);
    }
    private FeatureScope.Target target(Step step){
        if(ui.cancelled||ui.disposed||!active())throw bad("任务已停止");
        var t=prepared.targets().get(step.number()-1);
        if(!t.valid()||!t.block().anchor().path().equals(desk.atlas.relativePath(t.file()))){
            last.parts.get(step.number()-1).phase="需检查";
            throw bad("下一处源码已变化，写入已停止");
        }
        return t;
    }
    @Override public void begin(Step step){
        var t=target(step);
        Editor editor;
        if(ui.follow.isSelected())editor=ui.presence.open(t.file());
        else {
            editor=null;
            for(var slot:FileEditorManager.getInstance(ui.project).getEditors(t.file()))
                if(slot instanceof TextEditor te&&!te.getEditor().isDisposed()){editor=te.getEditor();break;}
        }
        if(ui.cancelled||ui.disposed||!active())throw bad("已停止");
        if(editor==null||editor.isDisposed()||editor.isViewer()||editor.getDocument()!=t.doc()||!t.valid())
            throw bad("目标编辑器不可用 · 恢复跟随后可继续");
        int start=t.marker().getStartOffset(),end=t.marker().getEndOffset();
        ui.anchor=new MapWindow.Selection(editor,t.file(),t.block().text(),start,end,t.doc().getModificationStamp());
        ui.edit=new LiveEdit(ui.project,editor,start,end);
        current=last.parts.get(step.number()-1);
        current.phase="撰写中";last.target=current.position;
        ui.presence.plan(editor,start,step.logic(),detail->desk.discuss("关于「"+detail+"」，"));
        ui.presence.point(editor,start,false);
        ui.presence.building(editor,ui.edit,"第 "+current.order+" / "+last.parts.size()+" 处 · "+current.position.caption());
        ui.state.setText("正在处理 "+current.order+" / "+last.parts.size());
        saveProgress();
    }
    @Override public void delta(String data){
        if(ui.cancelled||ui.edit==null)throw bad("已停止");
        ui.writeDelta(data);
    }
    @Override public void commit(Step step,String candidate){
        var edit=ui.edit;
        edit.finish(true);
        if(edit.conflict())throw bad("检测到重叠修改，等待处理");
        if(!edit.completeCandidate()||!candidate.equals(edit.candidate())||!edit.canRestore()||
              !(edit.status().startsWith("已写入")||edit.status().equals("内容未变")))
            throw bad("代码写入不完整");
        if(edit.changed()){
            var result=ui.taskAnchor(ui.anchor,true);
            if(result==null)throw bad("无法核对写入结果");
            changes.add(new Change(edit,last,current,current.position,ui.anchor));
            ui.presence.completed(ui.anchor.editor(),edit.start(),edit.offset(),ui.anchor.text());
            current.position=new Anchor(result.path(),result.first(),result.last(),result.digest(),current.position.label());
            last.target=current.position;current.phase="待核验";
        }else{current.phase="未改动";edit.dispose();}
        ui.presence.planState(current.phase.equals("未改动")?"unchanged":"done");ui.presence.hidePointer();ui.presence.forget();
        current=null;ui.edit=null;ui.anchor=null;
        refreshLocations();saveProgress();
    }
    @Override public void keep(Step step){
        target(step);
        last.parts.get(step.number()-1).phase="未改动";
        saveProgress();
    }
    void refreshLocations(){
        for(var change:changes){
            if(change.edit.conflict()){change.part.phase="需检查";continue;}
            var doc=change.selection.editor().getDocument();
            int lo=change.edit.start(),hi=change.edit.offset();
            if(hi<=lo||hi>doc.getTextLength())continue;
            int first=doc.getLineNumber(lo),end=doc.getLineNumber(hi-1);
            int a=doc.getLineStartOffset(first),b=doc.getLineEndOffset(end);
            if(b-a>120000)continue;
            Anchor old=change.part.position;
            var next=new Anchor(old.path(),first+1,end+1,digest(doc.getImmutableCharSequence().subSequence(a,b).toString()),old.label());
            change.part.position=next;
            if(old.equals(change.task.target))change.task.target=next;
        }
    }
    void interrupt(){
        if(ui.edit!=null)ui.edit.finish(false);
        if(current!=null)current.phase=ui.edit!=null&&ui.edit.conflict()?"有冲突":ui.failed!=null?"需检查":"已叫停";
        last.phase=ui.failed==null?"已叫停":"需检查";saveProgress();
    }
    void finish(boolean success,String result){
        String issue=ui.failed;
        if(success)try{stream.finish();}catch(IllegalArgumentException e){issue=e.getMessage();success=false;}
        if(ui.edit!=null){
            ui.edit.finish(false);
            if(ui.edit.conflict()&&current!=null){
                conflict=new Change(ui.edit,last,current,current.position,ui.anchor);current.phase="有冲突";
            }else{
                if(current!=null)current.phase=ui.cancelled&&issue==null?"已叫停":"需检查";
                ui.edit.dispose();
            }
            ui.edit=null;
        }
        ui.anchor=null;current=null;stream=null;prepared.release();prepared=null;
        refreshLocations();
        boolean unchanged=success&&conflict==null&&last.parts.stream().allMatch(p->p.phase.equals("未改动"));
        last.phase=conflict!=null?"有冲突":ui.cancelled&&issue==null?"已叫停":
            !success||last.parts.stream().anyMatch(p->p.phase.equals("需检查"))?"需检查":unchanged?"未改动":"待核验";
        ui.presence.hidePointer();ui.presence.forget();
        ui.presence.planState(ui.cancelled?"stopped":!success||conflict!=null?"error":unchanged?"unchanged":"done");
        String msg=issue!=null?issue:unchanged?"内容未变":success?"任务完成 · 请核验":ui.cancelled?"任务已停止 · 可手动继续":result;
        ui.answer.append(msg+"\n");
        for(var p:last.ordered())ui.answer.append("\n"+TaskMemory.phaseLabel(p.phase)+"  ·  "+p.position.caption());
        if(conflict!=null){
            ui.answer.append("\n\n已保留当前内容。");
            ui.workbench.chats.showCandidate(conflict.edit.completeCandidate()?"候选修改":"候选修改（未完成）",conflict.edit.candidate());
        }
        ui.state.setText(msg);ui.checkpoint();record(last);
        if((issue!=null||!success&&!ui.cancelled)&&conflict==null)deck.line(msg,Ink.amber);
    }
    void undo(){
        if(ui.busy||!hasChanges())return;
        if(!Rollback.ready(changes,change->change.edit.canRestore())){
            ui.state.setText("源码位置已变化，未执行回退");return;
        }
        ui.presence.clearPlan();ui.presence.forget();
        while(!changes.isEmpty()){
            var change=changes.getLast();
            if(!change.edit.restore()){
                ui.state.setText("回退期间内容已变化，操作已停止");ui.checkpoint();return;
            }
            change.part.phase="已还原";change.part.position=change.previous;
            change.task.target=change.previous;
            change.task.phase=change.task.parts.stream().anyMatch(p->p.phase.equals("待核验"))?"需检查":"已还原";
            change.edit.dispose();changes.removeLast();
        }
        ui.undo.setEnabled(false);ui.checkpoint();
        if(visible)record(last);
        ui.state.setText("已回退本次任务写入");
    }
    boolean unresolved(){
        if(conflict==null)return false;
        ui.state.setText("请先处理上次冲突");record(last);resolveConflict();return true;
    }
    void resolveConflict(){
        if(conflict==null||ui.busy)return;
        var c=conflict;
        ui.resolve(c.selection,c.edit,()->{
            c.part.phase="保留现场";c.task.phase="需检查";
            c.edit.dispose();conflict=null;ui.checkpoint();record(last);
        },result->{
            c.edit.dispose();conflict=null;
            changes.add(new Change(result.edit(),last,c.part,result.prior(),result.selected()));
            c.part.phase="待核验";last.phase="需检查";refreshLocations();ui.undo.setEnabled(true);
            ui.checkpoint();record(last);
        });
    }
    void releaseChanges(){
        for(var change:changes)change.edit.dispose();
        changes.clear();
        if(conflict!=null)conflict.edit.dispose();
        conflict=null;
    }
    void dispose(){
        scope.reset();
        if(prepared!=null)prepared.release();
        releaseChanges();
    }
    static final class Rollback {
        static <T> boolean ready(List<T> edits,java.util.function.Predicate<T> valid){
            return !edits.isEmpty()&&edits.stream().allMatch(valid);
        }
    }
}
