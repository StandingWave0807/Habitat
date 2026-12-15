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
            for(var t:items)b.append("你  ·  ").append(t.question).append("\n\n").append(t.reply).append("\n\n");
            return b.toString();
        }
    }

    final Workbench desk;
    final MapWindow.Panel ui;
    final String key;
    final Log log;
    final JPanel strip=clear(new BorderLayout()),index=clear(null);
    final JTextArea prior=Workbench.area();
    final Key topics,create;
    final JScrollPane list;
    String active="";
    Turn live;
    boolean fresh,inline;
    String streamed="";
    JBPopup popup;
    Entry field;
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
        create=new Key("＋ 新话题",null,"在当前 Codex 会话里另起话题，不会新建会话",26,()->select(""));
        var row=clear(new BorderLayout());
        row.setBorder(pad(1,8,3,10));row.add(topics);row.add(create,BorderLayout.EAST);
        index.setLayout(new BoxLayout(index,BoxLayout.Y_AXIS));
        list=scroll(index);list.setPreferredSize(new Dimension(s(100),s(108)));list.setVisible(false);
        strip.add(row,BorderLayout.NORTH);strip.add(list);
        prior.setForeground(sub);prior.setFont(font(13,false));
    }
    boolean listOpen(){return list.isVisible();}
    void toggle(boolean show){
        index.removeAll();list.setVisible(show);topics.glyph=show?"fold":"right";
        if(show){
            var ids=new LinkedHashSet<String>();
            for(var t:log.turns.reversed())ids.add(t.topic);
            for(String id:ids){
                var items=log.topic(id);var first=items.getFirst();
                String title=Log.clip(first.question.replaceAll("\\s+"," "),first.at==null?15:10);
                String tag=first.at==null?"工程":Log.clip(first.at.path().substring(first.at.path().lastIndexOf('/')+1),13)+"  L"+first.at.first();
                var line=clear(new BorderLayout());line.setAlignmentX(0);
                line.setMaximumSize(new Dimension(Integer.MAX_VALUE,s(27)));
                var button=new Key(tag+"   "+title+"   · "+items.size(),null,"打开本机话题",27,()->select(id));
                button.on(id.equals(active));line.add(button);
                if(first.at!=null){
                    var jump=Ink.key("target","回到源码 · "+first.at.range(),()->{
                        if(!ui.busy&&!ui.disposed){ui.follow.setSelected(false);desk.atlas.readOnly(first.at);}
                    });
                    line.add(jump,BorderLayout.EAST);
                }
                index.add(line);
            }
            if(ids.isEmpty())index.add(label("还没有本地记录",12,sub,false));
        }
        strip.revalidate();strip.repaint();
    }
    void select(String id){
        if(ui.busy||ui.disposed)return;
        active=id;fresh=id.isEmpty();toggle(false);showSaved();desk.foldChat(false);
        ui.state.setText(fresh?"新话题 · 沿用工程会话":"本机记录 · 沿用工程会话");
    }
    void showSaved(){
        var items=log.topic(active);
        if(items.isEmpty()){
            desk.body.removeAll();desk.body.add(desk.welcome,BorderLayout.NORTH);
            desk.user.setText("");desk.response.setText("");topics.setText("本机话题");
        }else{
            var last=items.getLast();
            desk.user.setText(last.question);desk.response.setText(last.reply);
            layout(items.subList(0,items.size()-1),items.getFirst().question);
        }
        desk.body.revalidate();desk.body.repaint();
    }
    void layout(List<Turn> older,String title){
        topics.setText(Log.clip(title.replaceAll("\\s+"," "),10));
        desk.body.removeAll();
        if(!older.isEmpty()){
            prior.setText(Log.transcript(older));desk.body.add(prior,BorderLayout.NORTH);
        }
        desk.body.add(desk.exchange,BorderLayout.CENTER);
        desk.body.revalidate();desk.body.repaint();
        SwingUtilities.invokeLater(()->{
            var bar=desk.feed.getVerticalScrollBar();
            bar.setValue(older.isEmpty()?0:prior.getHeight());
        });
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
            stream.setText(Log.transcript(log.topic(live.topic))+"你  ·  "+live.question+"\n\n"+text);
            stream.setCaretPosition(stream.getDocument().getLength());
        }
    }
    void persist(){
        ui.prefs.setValue(key,log.save());
        if(ui.notes!=null&&!ui.disposed){ui.notes.clear();ui.notes.update();}
    }
    void finish(){
        if(live==null)return;
        String reply=streamed;
        int cutoff=reply.indexOf("保留的候选");
        if(cutoff<0)cutoff=reply.indexOf("本轮候选");
        if(cutoff>=0)reply=reply.substring(0,cutoff);
        if(reply.isBlank())reply=ui.state.getText();
        log.add(new Turn(live.topic,live.question,reply,live.at));
        live=null;inline=false;streamed="";persist();
    }
    void decision(String question,String reply,Anchor anchor){
        if(anchor==null||question.startsWith("【架构】"))return;
        String id=log.forCode(anchor);
        if(id.isEmpty())id=UUID.randomUUID().toString();
        if(live!=null&&live.topic.equals(id))return;
        log.add(new Turn(id,"Codex 提问 · "+question,"你的决定 · "+reply,anchor));persist();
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
        if(end-start>12000){ui.state.setText("请选中要讨论的部分，最多 12000 字");return;}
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
        var entry=new Entry("问这段代码…");field=entry;
        entry.setText(drafts.getOrDefault(address,draft));
        var transcript=Workbench.area();stream=transcript;
        var items=log.topic(popupTopic);
        String intro=items.isEmpty()?(ui.agentActive()?"把这里的问题补充到正在进行的结对。":"只发送这里的代码和问题。"):Log.transcript(items).strip();
        transcript.setText(intro);
        boolean duringPair=ui.agentActive();
        int epoch=ui.epoch;
        var send=new Key(duringPair?"补充":"提问","send",duringPair?"补充到当前结对":"只读提问 · Enter",31,()->{
            if(duringPair!=ui.agentActive()||duringPair&&epoch!=ui.epoch){transcript.setText("任务状态已变，请重新打开讨论。");return;}
            submit(entry,target,at);
        });
        send.primary=true;entry.shortcuts(()->send.doClick(0));
        var hide=new Key("收起","fold","保留未发送的草稿",30,this::close);
        popup=ui.popupText(ed,start,f.getName()+"  L"+at.first()+(at.last()==at.first()?"":"–"+at.last()),
            transcript,entry,hide,send);
        popup.addListener(new com.intellij.openapi.ui.popup.JBPopupListener(){
            @Override public void onClosed(com.intellij.openapi.ui.popup.LightweightWindowEvent event){
                if(entry.getText().isBlank())drafts.remove(address);else drafts.put(address,entry.getText());
            }
        });
        transcript.setCaretPosition(transcript.getDocument().getLength());
    }
    void submit(Entry entry,MapWindow.Selection target,Anchor at){
        if(ui.disposed||entry!=field||popup==null||!popup.isVisible())return;
        String q=entry.getText().strip();
        if(q.isEmpty())return;
        if(!target.valid()||target.editor()!=editor()||!TrustedProjects.isProjectTrusted(ui.project)||
                !at.path().equals(desk.atlas.relativePath(target.file()))){
            stream.setText("代码或工程已变化。请收起后在原处重新提问。");return;
        }
        try{ProjectBridge.safePath(java.nio.file.Path.of(ui.base),at.path(),false);}
        catch(java.io.IOException invalid){stream.setText("源码不可用，未发送。");return;}
        if(ui.agentActive()){
            if(IdeTool.stopWords(q)){ui.cancel();close();return;}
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
                output.setText("补充已送达。结对仍在进行，可随时叫停。");
                String id=log.forCode(at);
                if(id.isBlank())id=UUID.randomUUID().toString();
                log.add(new Turn(id,q,"已补充到结对 · "+Log.clip(ui.instruction,80),at));persist();
                ui.answer.append("\n\n你  ·  "+q+"   /   "+at.range()+"\n\n");
            })))output.setText("本轮暂时无法接收补充，草稿已保留。");
            return;
        }
        if(ui.busy||desk.picker.visible||desk.flow.visible){
            stream.setText("先完成当前任务或关闭文件选择，草稿会留在这里。");return;
        }
        if(desk.deferForResume(()->{if(entry.getText().strip().equals(q))submit(entry,target,at);}))return;
        String oldDraft=ui.question.getText();
        inline=true;
        String prompt=q+previous(log.forCode(at))+"\nSelected "+at.range()+" (selection as JSON): "+new Gson().toJson(target.text());
        ui.dispatch(q,false,target,Map.of(),Map.of(),prompt,null);
        entry.setText("");ui.question.setText(oldDraft);
        stream.setText("正在核对…");
    }
}
