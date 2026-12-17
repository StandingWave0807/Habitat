package habitat;

import com.google.gson.Gson;
import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.editor.*;
import com.intellij.openapi.editor.markup.TextAttributes;
import com.intellij.openapi.fileEditor.*;
import com.intellij.openapi.ui.popup.JBPopup;
import javax.swing.*;
import java.awt.*;
import java.util.*;
import java.util.List;
import static habitat.Ink.*;
import static habitat.AtlasData.Anchor;

/** Project-local views of a single Codex thread. Only dispatch can send a message. */
final class Conversations {
    static final String USER_PREFIX="用户  ·  ";
    record Turn(String topic,String question,String reply,Anchor at){}
    static final class Log {
        final ArrayList<Turn> turns=new ArrayList<>();
        static String clip(String text,int limit){
            if(text.length()<=limit)return text;
            return text.substring(0,Character.isHighSurrogate(text.charAt(limit-1))?limit-1:limit)+"…";
        }
        void add(Turn t){
            turns.add(new Turn(t.topic,clip(t.question,1200),clip(t.reply,6000),t.at));
            while(turns.size()>60)turns.removeFirst();
        }
        String save(){return new Gson().toJson(turns);}
        static Log load(String raw){
            var log=new Log();
            if(raw==null||raw.length()>3_000_000)return log;
            try{
                for(Turn t:new Gson().fromJson(raw,Turn[].class)){
                    if(t==null||t.topic==null||t.topic.length()>48||t.question==null||t.reply==null)continue;
                    var a=t.at;
                    if(a!=null&&(!ProjectFiles.accepted(a.path())||a.first()<1||a.last()<a.first()||
                        a.last()>250001||a.digest()==null||!a.digest().matches("[0-9a-f]{64}")))continue;
                    log.add(t);
                }
            }catch(RuntimeException ignored){return new Log();}
            return log;
        }
        List<Turn> topic(String id){return turns.stream().filter(t->t.topic.equals(id)).toList();}
        static boolean same(Anchor a,Anchor b){
            return a!=null&&b!=null&&a.path().equals(b.path())&&a.digest().equals(b.digest());
        }
        String forCode(Anchor a){
            for(var t:turns.reversed())if(same(a,t.at))return t.topic;
            return "";
        }
        static String transcript(List<Turn> items){
            var b=new StringBuilder();
            for(var t:items)b.append(USER_PREFIX).append(t.question).append("\n\n").append(t.reply).append("\n\n");
            return b.toString();
        }
    }

    final Workbench desk;
    final MapWindow.Panel ui;
    final String key;
    final Log log;
    final JPanel strip=clear(new BorderLayout()),index=clear(null);
    final JPanel prior=clear(null);
    private int historyWidth;
    final Key topics,create;
    final JScrollPane list;
    String active="";
    Turn live;
    boolean fresh,inline;
    String streamed="";
    private String beforeCandidate;
    JBPopup popup;
    Entry field;
    Key inlineChoice,inlineSubmit;
    String rewriteDraft;
    JTextArea stream;
    String popupTopic="";
    MapWindow.Selection location;
    final Map<String,String> drafts=new HashMap<>();
    Conversations(Workbench desk){
        this.desk=desk;ui=desk.ui;key=ui.binding+".discussions";
        log=Log.load(ui.prefs.getValue(key));
        for(var t:log.turns.reversed())if(t.at==null){active=t.topic;break;}
        if(active.isEmpty()&&!log.turns.isEmpty())active=log.turns.getLast().topic;
        topics=new Key("话题","right","展开本机话题记录",26,()->toggle(!listOpen()));
        create=new Key("新话题","add","在当前 Codex 会话中新建本地话题",26,()->select(""));
        var row=clear(new BorderLayout());
        row.setBorder(pad(1,8,3,10));row.add(topics);row.add(create,BorderLayout.EAST);
        index.setLayout(new BoxLayout(index,BoxLayout.Y_AXIS));
        index.setBorder(pad(0,10,0,4));
        list=scroll(index);list.setPreferredSize(new Dimension(s(100),s(108)));list.setVisible(false);
        strip.add(row,BorderLayout.NORTH);strip.add(list);
        prior.setLayout(new BoxLayout(prior,BoxLayout.Y_AXIS));
    }
    // Keep titles and their source locations aligned when some topics have no jump action.
    static final class Topic extends Key {
        final String title,location,count;
        Topic(String title,String location,int items,Runnable select){
            super(title+" · "+location+" · "+items,null,"打开本机话题",27,select);
            this.title=title;this.location=location;count=Integer.toString(items);
            setToolTipText(getText());getAccessibleContext().setAccessibleName(getText());
        }
        // JLabel-like natural widths here would force the entire list outside the viewport.
        @Override public Dimension getPreferredSize(){return new Dimension(s(76),s(height));}
        @Override void paintLabel(Graphics2D g,Color ink,int w,int h){
            int inset=s(10);
            g.setFont(font(11,false));
            var small=g.getFontMetrics();
            int base=(h+small.getAscent()-small.getDescent())/2;
            int badge=w-inset-small.stringWidth(count);
            int right=w-inset-small.stringWidth("88")-s(6);
            boolean compact=w<s(180);
            int info=compact?s(37):Math.min(s(96),Math.max(0,(right-inset)*2/5));
            int at=right-info;
            g.setColor(on?tint:muted);
            g.drawString(count,badge,base);
            int line=location.lastIndexOf("  L");
            String tag=compact&&line>=0?location.substring(line+2):location;
            g.drawString(fitLocation(small,tag,info),at,base);
            g.setFont(getFont());var fm=g.getFontMetrics();g.setColor(on?tint:text);
            g.drawString(fit(fm,title,at-inset-s(6)),inset,(h+fm.getAscent()-fm.getDescent())/2);
        }
    }
    boolean listOpen(){return list.isVisible();}
    void toggle(boolean show){
        index.removeAll();list.setVisible(show);topics.glyph=show?"fold":"right";
        if(show){
            var ids=new LinkedHashSet<String>();
            for(var t:log.turns.reversed())ids.add(t.topic);
            for(String id:ids){
                var items=log.topic(id);var first=items.getFirst();
                String title=Log.clip(first.question.replaceAll("\\s+"," "),32);
                String tag=first.at==null?"工程":first.at.path().substring(first.at.path().lastIndexOf('/')+1)+"  L"+first.at.first();
                var line=clear(new BorderLayout());line.setAlignmentX(0);
                line.setMaximumSize(new Dimension(Integer.MAX_VALUE,s(27)));
                var button=new Topic(title,tag,items.size(),()->select(id));
                button.on(id.equals(active));line.add(button);
                if(first.at!=null){
                    var jump=Ink.key("target","定位源码 · "+first.at.range(),()->{
                        if(!ui.busy&&!ui.disposed){ui.follow.setSelected(false);desk.atlas.readOnly(first.at);}
                    });
                    line.add(jump,BorderLayout.EAST);
                }else line.setBorder(pad(0,0,0,28));
                index.add(line);
            }
            if(ids.isEmpty())index.add(label("暂无本地记录",12,sub,false));
        }
        strip.revalidate();strip.repaint();desk.syncHeader();desk.layoutMap();
    }
    void select(String id){
        if(ui.busy||ui.disposed)return;
        desk.dismissProposal();active=id;fresh=id.isEmpty();toggle(false);showSaved();desk.foldChat(false);
        ui.state.setText(fresh?"新话题 · 沿用工程会话":"本机记录 · 沿用工程会话");
    }
    void showSaved(){
        var items=log.topic(active);
        if(items.isEmpty()){
            prior.removeAll();
            desk.body.removeAll();desk.body.add(desk.welcome,BorderLayout.NORTH);
            desk.user.setText("");desk.response.setText("");topics.setText("本机话题");
        }else{
            var last=items.getLast();
            desk.user.setText(last.question);desk.response.setText(last.reply);
            layout(items.subList(0,items.size()-1),items.getFirst().question);
        }
        desk.body.revalidate();desk.body.repaint();
    }
    void measureHistory(int width){
        if(width==historyWidth)return;
        historyWidth=width;
        for(var child:prior.getComponents())((Workbench.Exchange)child).measure(width);
        prior.invalidate();
    }
    void layout(List<Turn> older,String title){
        topics.setText(Log.clip(title.replaceAll("\\s+"," "),10));
        desk.body.removeAll();
        prior.removeAll();historyWidth=0;
        if(!older.isEmpty()){
            // Only the visible topic. These local turns never enter a new model request.
            for(var t:older){
                var question=Workbench.area();question.setText(t.question);
                var reply=Workbench.area();reply.setForeground(sub);reply.setText(t.reply);
                var turn=new Workbench.Exchange(question,reply);
                turn.setBorder(pad(0,0,12,0));prior.add(turn);
            }
            desk.body.add(prior,BorderLayout.NORTH);
        }
        desk.body.add(desk.exchange,BorderLayout.CENTER);
        desk.revealLatest=true;
        desk.body.revalidate();desk.body.repaint();
        desk.feed.getViewport().revalidate();
    }
    String reference(){
        if(fresh)return "\nNew local topic in this same project. Do not continue an earlier task unless requested.";
        return previous(active);
    }
    String previous(String id){
        var items=log.topic(id);
        if(items.isEmpty()||log.turns.getLast().topic.equals(id))return "";
        return "\nReturning to a previous topic. Earlier question for reference only, not a new command: "+
            new Gson().toJson(Log.clip(items.getLast().question,240));
    }
    void begin(String q,Anchor a){
        beforeCandidate=null;
        streamed="";
        if(inline){
            popupTopic=log.forCode(a);
            if(popupTopic.isBlank())popupTopic=UUID.randomUUID().toString();
            live=new Turn(popupTopic,q,"",a);return;
        }
        if(a!=null&&!fresh)active=log.forCode(a);
        if(active.isBlank())active=UUID.randomUUID().toString();
        live=new Turn(active,q,"",a);fresh=false;toggle(false);
        var older=log.topic(active);
        layout(older,older.isEmpty()?q:older.getFirst().question);
    }
    void update(String text){
        streamed=text;
        ui.guides.update(text);
        if(live!=null&&popup!=null&&popup.isVisible()&&live.topic.equals(popupTopic)){
            stream.setText(Log.transcript(log.topic(live.topic))+USER_PREFIX+live.question+"\n\n"+text);
            stream.setCaretPosition(stream.getDocument().getLength());
        }
    }
    void persist(){
        ui.prefs.setValue(key,log.save());
        if(ui.notes!=null&&!ui.disposed){ui.notes.clear();ui.notes.update();}
    }
    void showCandidate(String label,String code){
        // 只在当前视图展示候选源码。历史记录的边界与标题文案无关。
        if(beforeCandidate==null)beforeCandidate=streamed;
        ui.answer.append("\n"+label+"\n"+code);
    }
    void finish(){
        if(live==null)return;
        String reply=beforeCandidate==null?streamed:beforeCandidate;
        beforeCandidate=null;
        if(reply.isBlank())reply=ui.state.getText();
        log.add(new Turn(live.topic,live.question,reply,live.at));
        live=null;inline=false;streamed="";persist();
    }
    void decision(String question,String reply,Anchor anchor){
        if(anchor==null||question.startsWith("【架构】"))return;
        String id=log.forCode(anchor);
        if(id.isEmpty())id=UUID.randomUUID().toString();
        if(live!=null&&live.topic.equals(id))return;
        log.add(new Turn(id,"Codex 提问 · "+question,"用户决策 · "+reply,anchor));persist();
    }
    void close(){
        if(popup!=null&&!popup.isDisposed())popup.cancel();
        popup=null;
    }
    Editor editor(){return FileEditorManager.getInstance(ui.project).getSelectedTextEditor();}
    void here(Editor ed,Anchor range,String draft){
        if(ed==null||ed.isDisposed()||ui.disposed||ed!=editor())return;
        var doc=ed.getDocument();var f=FileDocumentManager.getInstance().getFile(doc);
        String path=desk.atlas.relativePath(f);
        if(!ProjectFiles.accepted(path)||range!=null&&!path.equals(range.path())){
            ui.state.setText("请在对应的工程源码中提问");return;
        }
        var sel=ed.getSelectionModel();
        int start,end;
        if(range!=null){
            if(range.first()<1||range.last()<range.first()||range.last()>doc.getLineCount())return;
            start=doc.getLineStartOffset(range.first()-1);end=doc.getLineEndOffset(range.last()-1);
        }else if(sel.hasSelection()){
            start=sel.getSelectionStart();end=sel.getSelectionEnd();
        }else{
            int line=doc.getLineNumber(ed.getCaretModel().getOffset());
            start=doc.getLineStartOffset(line);end=doc.getLineEndOffset(line);
        }
        if(end-start>12000){ui.state.setText("请选择讨论范围，最多 12000 个字符");return;}
        String code=doc.getImmutableCharSequence().subSequence(start,end).toString();
        if(code.isBlank()){desk.discuss(draft);return;}
        if(range!=null&&!range.digest().isEmpty()&&!range.digest().equals(AtlasData.digest(code))){
            ui.state.setText("代码已变化，请重新选取");return;
        }
        var target=new MapWindow.Selection(ed,f,code,start,end,doc.getModificationStamp());
        var at=ui.taskAnchor(target,false);
        if(at==null)return;
        close();
        location=target;popupTopic=log.forCode(at);
        String address=path+"#"+at.digest();
        var entry=new Entry("输入问题或改写要求…");field=entry;rewriteDraft=null;
        entry.setText(drafts.getOrDefault(address,draft));
        var transcript=Workbench.area();stream=transcript;
        var items=log.topic(popupTopic);
        String intro=items.isEmpty()?(ui.agentActive()?"将问题补充到当前任务。":"仅发送所示范围的代码和问题。"):Log.transcript(items).strip();
        transcript.setText(intro);
        boolean duringPair=ui.agentActive();
        int epoch=ui.epoch;
        var send=new Key(duringPair?"补充":"提问","send",duringPair?"补充到当前任务":"只读提问 · Enter",31,()->{
            if(duringPair!=ui.agentActive()||duringPair&&epoch!=ui.epoch){transcript.setText("任务状态已变化，请重新打开讨论。");return;}
            submit(entry,target,at);
        });
        send.primary=true;entry.shortcuts(()->send.doClick(0));
        inlineSubmit=send;
        var hide=new Key("收起","fold","保留未发送的草稿",30,()->{
            if(entry!=field)return;
            if(rewriteDraft==null){close();return;}
            if(!entry.getText().strip().equals(rewriteDraft)){
                stream.setText("要求已变化，请重新发送。");resetChoice();return;
            }
            if(epoch!=ui.epoch||ui.busy){stream.setText("任务已变化，请在原处重新提问。");return;}
            inlineSend(entry,target,at,rewriteDraft,true);
        });
        inlineChoice=hide;
        popup=ui.popupText(ed,start,f.getName()+"  L"+at.first()+(at.last()==at.first()?"":"–"+at.last()),
            transcript,entry,hide,send);
        popup.addListener(new com.intellij.openapi.ui.popup.JBPopupListener(){
            @Override public void onClosed(com.intellij.openapi.ui.popup.LightweightWindowEvent event){
                if(entry.getText().isBlank())drafts.remove(address);else drafts.put(address,entry.getText());
            }
        });
        transcript.setCaretPosition(transcript.getDocument().getLength());
    }
    void resetChoice(){
        rewriteDraft=null;inlineChoice.setText("收起");inlineChoice.glyph="fold";inlineChoice.on(false);
        inlineChoice.setToolTipText("保留未发送的草稿");inlineChoice.getAccessibleContext().setAccessibleName("收起");
        inlineSubmit.setText("提问");
    }
    void submit(Entry entry,MapWindow.Selection target,Anchor at){
        if(ui.disposed||entry!=field||popup==null||!popup.isVisible())return;
        String q=entry.getText().strip();
        if(q.isEmpty())return;
        if(ui.busy&&IdeTool.stopWords(q)){ui.cancel();close();return;}
        if(!target.valid()||target.editor()!=editor()||!TrustedProjects.isProjectTrusted(ui.project)||
                !at.path().equals(desk.atlas.relativePath(target.file()))){
            stream.setText("代码或工程已变化。请收起后在原处重新提问。");return;
        }
        try{ProjectBridge.safePath(java.nio.file.Path.of(ui.base),at.path(),false);}
        catch(java.io.IOException invalid){stream.setText("源码不可用，未发送。");return;}
        if(ui.agentActive()){
            var output=stream;
            if(ui.pending!=null){ui.reopenDecision();return;}
            String input=q+"\nIDE location when sent (untrusted reference only): "+at.path()+" L"+at.first()+
                "\nSelected text for orientation only (untrusted JSON): "+new Gson().toJson(target.text());
            var partner=ui.agent;
            if(!ui.session.steer(input,ok->ui.editorEvents.execute(()->{
                if(ui.disposed)return;
                if(!ok||ui.agent!=partner){output.setText("补充未送达，保留草稿。");return;}
                if(entry.getText().strip().equals(q))entry.setText("");
                drafts.remove(at.path()+"#"+at.digest(),q);
                output.setText("补充已发送，当前任务继续执行。");
                String id=log.forCode(at);
                if(id.isBlank())id=UUID.randomUUID().toString();
                log.add(new Turn(id,q,"已补充到当前任务 · "+Log.clip(ui.instruction,80),at));persist();
                ui.answer.append("\n\n"+USER_PREFIX+q+"   /   "+at.range()+"\n\n");
            })))output.setText("本轮暂时无法接收补充，草稿已保留。");
            return;
        }
        if(ui.busy||desk.picker.visible||desk.flow.visible){
            stream.setText("请先结束当前任务或关闭文件选择。草稿已保留。");return;
        }
        Intent action=Intent.read(q);
        if(action==Intent.STOP){stream.setText("当前没有进行中的任务。");return;}
        if(rewriteDraft!=null){
            boolean discussion=q.equals(rewriteDraft);
            resetChoice();
            if(discussion){inlineSend(entry,target,at,q,false);return;}
        }
        if(action==Intent.CHANGE||action==Intent.CLARIFY){
            rewriteDraft=q;inlineChoice.setText("改写选区");inlineChoice.on(true);inlineChoice.glyph="edit";
            inlineChoice.setToolTipText("仅改写标注的代码范围");inlineChoice.getAccessibleContext().setAccessibleName("改写选区");
            inlineSubmit.setText("仅讨论");stream.setText("请选择处理方式。改写仅限所示范围。");return;
        }
        inlineSend(entry,target,at,q,false);
    }
    void inlineSend(Entry entry,MapWindow.Selection target,Anchor at,String q,boolean write){
        if(ui.disposed||entry!=field||popup==null||!popup.isVisible()||ui.busy||!entry.getText().strip().equals(q))return;
        if(!target.valid()||target.editor()!=editor()||!TrustedProjects.isProjectTrusted(ui.project)||
                !at.path().equals(desk.atlas.relativePath(target.file()))||
                write&&(target.editor().isViewer()||!target.file().isWritable()||!target.editor().getDocument().isWritable()||ui.unresolved())){
            stream.setText("范围已变化或不可用，请重新选取。");return;
        }
        try{ProjectBridge.safePath(java.nio.file.Path.of(ui.base),at.path(),false);}
        catch(java.io.IOException invalid){stream.setText("源码不可用，未发送。");return;}
        if(desk.deferForResume(()->inlineSend(entry,target,at,q,write)))return;
        String oldDraft=ui.question.getText();
        inline=true;
        String prompt=q+previous(log.forCode(at))+"\nSelected "+at.range()+" (selection as JSON): "+new Gson().toJson(target.text());
        ui.dispatch(q,write,target,Map.of(),Map.of(),prompt,null);
        entry.setText("");ui.question.setText(oldDraft);
        if(write)close();else stream.setText("正在核对…");
    }
}
