package habitat;

import com.intellij.openapi.fileEditor.*;
import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.util.Disposer;
import com.intellij.util.ui.JBUI;
import javax.swing.*;
import javax.swing.event.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.datatransfer.StringSelection;
import static habitat.Ink.*;

/** A compact map, reading column and one composer. All actions reference the same project session. */
final class Workbench extends JPanel {
    final MapWindow.Panel ui;
    final Conversations chats;
    final ThreadBar threadBar=new ThreadBar(this::openDesktop);
    final Key reconnect;
    final JPanel recovery;
    boolean connecting,handingOff;
    final FileReview picker;
    final FeatureFlow flow;
    final Key reopenFiles,detach;
    final Atlas atlas;
    final JPanel map,route,top,controls;
    final Ink.Frame box;
    final Key history,send,askMode,writeMode,scope,fold,follow,book,back,undo,copy,pair,steerStop;
    private JDialog replayWindow;
    boolean pairing,chatFolded;
    final Key chatToggle,run;
    Verification.Grant nextRun;
    final JLabel hint=label("",12,sub,false);

    final JTextArea response=area(), user=area();
    final JPanel body;
    final JScrollPane feed;
    final Timer timer;
    final JPanel welcome,exchange;
    final JPanel tour=clear(null);
    boolean compose, collapsed;
    int routeCount=-1;
    final JLabel topic=label("",12,sub,false);
    final Key decide,conflict;
    final Key trailBtn;
    final JScrollPane reads;

    static JTextArea area(){
        var a=new JTextArea();
        a.setEditable(false);a.setOpaque(false);a.setWrapStyleWord(true);a.setLineWrap(true);
        a.setBorder(null);a.setFont(font(14,false));a.setForeground(text);return a;
    }

    Workbench(MapWindow.Panel owner){
        super(new BorderLayout());ui=owner;setBackground(paper);
        setPreferredSize(new Dimension(s(354),s(690)));setMinimumSize(new Dimension(s(206),s(275)));
        atlas=new Atlas(ui.project,this::discuss,ui.memory,ui.prefs.getValue(ui.binding+".map"),()->{
            ui.checkpoint();
            if(!ui.disposed)ui.notes.reloadLinks();
        });
        atlas.beforeJump=ui.presence::bookmark;
        atlas.afterJump=(ed,a)->{
            ui.follow.setSelected(false);
            ui.notes.arrived(ed,a.first());
            ui.presence.navigateTo(ed,a.first());
            sync();
        };
        top=clear(new BorderLayout());
        map=clear(new BorderLayout());
        map.add(atlas.mini());
        JPanel mapTitle=row();mapTitle.setBorder(pad(5,8,5,8));
        fold=new Key("Graph","fold","收起或展开工程地图",28,()->{collapsed=!collapsed;layoutMap();});
        fold.setFont(font(13,true));
        mapTitle.add(fold);mapTitle.add(Box.createHorizontalGlue());
        topic.setText(ui.project.getName());mapTitle.add(topic);
        mapTitle.add(Box.createHorizontalStrut(s(5)));
        mapTitle.add(key("expand","在编辑器中打开完整画布",atlas::expand));
        top.add(mapTitle,BorderLayout.NORTH);
        top.add(map);
        var tools=row();tools.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(s(1),0,0,0,line),pad(7,15,1,10)));
        chatToggle=new Key("Chat","fold","折叠或展开本轮对话，保留输入框",27,()->foldChat(!chatFolded));
        chatToggle.setFont(font(13,true));tools.add(chatToggle);
        tools.add(Box.createHorizontalGlue());
        history=key("history","任务历史、修改回看与工具记录",this::historyMenu);
        back=key("undo","返回上一个阅读位置",()->{if(ui.presence.goBack()){ui.follow.setSelected(false);sync();}});
        follow=key("target","跟随 Codex · 再点一次自由浏览",()->{
            if(ui.follow.isSelected())ui.follow.doClick(0);
            else {ui.follow.setSelected(true);if(ui.back.isEnabled())ui.back.doClick(0);}
            sync();
        });
        book=key("book","显示或隐藏浮现说明",()->{ui.readMode.doClick(0);sync();});
        copy=key("copy","复制本轮回答",()->{
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(response.getText()),null);
            copyMark();
        });
        for(Key k:new Key[]{back,history,follow,book,copy}){tools.add(k);tools.add(Box.createHorizontalStrut(s(3)));}
        var header=clear(new BorderLayout());
        header.add(tools,BorderLayout.NORTH);
        chats=new Conversations(this);
        header.add(threadBar);header.add(chats.strip,BorderLayout.SOUTH);
        top.add(header,BorderLayout.SOUTH);add(top,BorderLayout.NORTH);

        // Selection-aware quick prompts disappear once the first question has been sent.
        welcome=clear(null);welcome.setLayout(new BoxLayout(welcome,BoxLayout.Y_AXIS));
        welcome.setBorder(pad(6,3,2,3));
        JLabel greeting=label(ui.session.id()==null?"想一起做什么？":"接着上次的工程",16,text,true);
        greeting.setAlignmentX(0);welcome.add(greeting);welcome.add(Box.createVerticalStrut(s(8)));
        var tip=label("选「结对」说目标，或指着代码提问。",12,sub,false);tip.setAlignmentX(0);welcome.add(tip);
        welcome.add(Box.createVerticalStrut(s(15)));
        tour.setLayout(new BoxLayout(tour,BoxLayout.Y_AXIS));
        tour.setAlignmentX(0);tour.setVisible(false);welcome.add(tour);
        var last=ui.memory.last();
        if(last!=null){
            var info=label("上次任务  ·  "+last.phase,12,tint,true);info.setAlignmentX(0);welcome.add(info);
            var title=area();title.setText(last.title);title.setFont(font(13,false));title.setAlignmentX(0);
            title.setSize(s(200),Short.MAX_VALUE);title.setBorder(pad(4,0,5,0));
            title.setMaximumSize(new Dimension(Short.MAX_VALUE,s(103)));welcome.add(title);
            var here=new Key(last.target==null?"查看任务记录":"回到上次任务","history",last.label(),33,
                ()->{if(last.target==null)historyMenu();else recall(last);});
            here.setAlignmentX(0);welcome.add(here);welcome.add(Box.createVerticalStrut(s(8)));
        }
        Key beginPair=new Key("从工程目标开始","spark","进入工程结对 · 可读写源码",34,this::pairMode);
        beginPair.setAlignmentX(0);welcome.add(beginPair);
        welcome.add(prompt("branch","带我看这段逻辑","从这里开始，按功能带我看清这段逻辑。"));
        welcome.add(prompt("code","检查边界情况","这里有哪些容易漏掉的边界情况？"));
        welcome.add(prompt("map","打开工程地图",null));

        exchange=clear(new BorderLayout(0,s(12)));
        var wrap=clear(new BorderLayout());
        var bubble=new Round(12,tone(0xEBEFFB,0x303541),null,new BorderLayout());
        bubble.setBorder(pad(9,12,9,12));bubble.add(user);
        user.setFont(font(13,false));
        wrap.add(bubble);wrap.setBorder(pad(2,24,0,0));
        exchange.add(wrap,BorderLayout.NORTH);
        exchange.add(response);
        body=new ThreadColumn();body.setBorder(pad(0,15,10,15));body.add(welcome,BorderLayout.NORTH);
        feed=scroll(body);add(feed);
        picker=new FileReview(this);
        flow=new FeatureFlow(this);atlas.feature=node->{
            if((pairing||ui.agentActive())&&!picker.visible&&!flow.visible){
                discuss("关于工程图中的「"+node.title+"」("+AtlasData.STATES[node.state]+")，");
            }else flow.choose(node);
        };
        var lower=clear(new BorderLayout());
        lower.setBorder(pad(0,10,10,10));
        var activity=clear(new BorderLayout());
        var status=clear(new BorderLayout(s(5),0));status.setBorder(pad(3,4,5,2));
        hint.setIconTextGap(s(4));
        status.add(hint);
        var end=row();
        undo=key("undo","还原上次写入",()->ui.undo.doClick(0));
        conflict=new Key("冲突","branch","保留现场或采用候选",25,ui::singleChoice);
        decide=new Key("回答","ask","回到 Codex 的问题",25,ui::reopenDecision);
        trailBtn=new Key("来源","fold","展开本轮读取位置",25,()->toggleRoutes());
        reopenFiles=new Key("重选删除项",null,"回看上次删除要求，需重新勾选",25,()->{
            if(!ui.question.getText().isBlank()||picker.deletionQuestion.isEmpty()||ui.busy)return;
            ui.question.setText(picker.deletionQuestion);
            picker.showFiles(picker.deletionQuestion);
        });
        end.add(reopenFiles);end.add(decide);end.add(conflict);end.add(undo);end.add(trailBtn);status.add(end,BorderLayout.EAST);
        status.setPreferredSize(new Dimension(s(120),s(36)));
        recovery=clear(new BorderLayout(s(4),0));
        recovery.setBorder(pad(3,4,0,2));
        var help=label("先在另一端离开此会话",12,sub,false);
        help.setToolTipText("先在 Codex 桌面端切到别的对话，或关闭占用会话的其他工程窗口。等释放后再接回。");
        reconnect=new Key("接回会话",null,"仅恢复原连接，保留草稿，不发消息",27,()->deferForResume(null));
        reconnect.on(true);
        recovery.add(help);recovery.add(reconnect,BorderLayout.EAST);recovery.setVisible(false);
        var info=clear(new BorderLayout());
        info.add(recovery,BorderLayout.NORTH);info.add(status);
        activity.add(info,BorderLayout.NORTH);
        route=clear(null);route.setLayout(new BoxLayout(route,BoxLayout.Y_AXIS));
        reads=scroll(route);reads.setVisible(false);activity.add(reads);
        lower.add(activity,BorderLayout.NORTH);

        controls=clear(new BorderLayout(0,0));
        var modes=row();
        askMode=new Key("提问","ask","提问 · 不修改代码",28,()->{if(pairing||compose)mode(false);});
        writeMode=new Key("改写","edit","改写选区 · 直接写入源文件",28,()->mode(true));
        pair=new Key("结对","spark","Codex 可查找、读取、修改与新建工程源码，包含未保存内容",28,this::pairMode);
        modes.add(pair);modes.add(Box.createHorizontalStrut(s(2)));
        modes.add(askMode);modes.add(Box.createHorizontalStrut(s(2)));modes.add(writeMode);
        controls.add(modes,BorderLayout.WEST);
        var aux=row();
        scope=key("stack","选择源码范围",this::toggleFiles);
        steerStop=key("stop","立即叫停 · Esc",ui::cancel);
        steerStop.danger=true;aux.add(steerStop);
        run=key("play","本轮验证 · 使用 IDE 选中的运行配置",this::authorizeRun);
        aux.add(run);
        aux.add(scope);aux.add(Box.createHorizontalStrut(s(6)));
        send=new Key("","send","发送 · Enter",32,this::send);send.primary=true;
        aux.add(send);controls.add(aux,BorderLayout.EAST);
        box=new Ink.Frame(ui.question,controls);
        var reference=clear(new BorderLayout());
        detach=new Key("×",null,"移除本轮附件，保留重选记录",22,()->{
            picker.attached=java.util.List.of();ui.state.setText("已移除附件");sync();ui.question.requestFocusInWindow();
        });
        reference.add(box.context);reference.add(detach,BorderLayout.EAST);
        box.add(reference,BorderLayout.NORTH);
        lower.add(box,BorderLayout.CENTER);add(lower,BorderLayout.SOUTH);
        box.addMouseListener(new MouseAdapter(){
            @Override public void mousePressed(MouseEvent e){ui.question.requestFocusInWindow();}
        });
        ui.question.shortcuts(()->{
            if(!ui.busy||ui.agentActive())send();
            else if(IdeTool.stopWords(ui.question.getText()))ui.cancel();
        });
        bind(ui.question,"ESCAPE",()->{if(ui.busy)ui.cancel();else if(flow.visible)flow.hide();else if(picker.visible)picker.hideFiles();else mode(false);});
        ui.question.setToolTipText("Enter 发送，Shift + Enter 换行，Esc 叫停");
        ui.answer.getDocument().addDocumentListener(new DocumentListener(){
            public void insertUpdate(DocumentEvent e){updateAnswer();}
            public void removeUpdate(DocumentEvent e){updateAnswer();}
            public void changedUpdate(DocumentEvent e){}
        });
        ui.state.addPropertyChangeListener("text",e->sync());
        addComponentListener(new ComponentAdapter(){public void componentResized(ComponentEvent e){layoutMap();}});
        timer=new Timer(280,e->{if(isShowing()&&!ui.disposed&&!ui.project.isDisposed())sync();});
        timer.start();chats.showSaved();layoutMap();sync();
    }

    void readingLinks(java.util.List<ProjectNotes.Note> notes){
        tour.removeAll();
        var links=ProjectNotes.entrances(notes).stream().limit(3).toList();
        if(!links.isEmpty()){
            var title=label("从这里读起",12,tint,true);title.setAlignmentX(0);tour.add(title);
            for(var a:links){
                var link=new Key(a.label(),"alias","打开 "+a.range(),30,()->atlas.readOnly(a));
                link.setAlignmentX(0);tour.add(link);
            }
            tour.add(Box.createVerticalStrut(s(9)));
        }
        tour.setVisible(!links.isEmpty());welcome.revalidate();welcome.repaint();
    }
    Key prompt(String glyph,String title,String q){
        Key btn=new Key(title,glyph,title,34,()->{if(q==null)atlas.expand();else discuss(q);});
        btn.setAlignmentX(0);return btn;
    }
    void recall(TaskMemory.Task task){
        if(!task.nodeId.isEmpty()){
            if(!ui.busy)flow.record(task);
            return;
        }
        if(task.target!=null)atlas.revisit(task.target);
        if(!task.title.isBlank()){
            String draft="关于上次的任务「"+task.title+"」（"+task.phase+"），";
            if(!ui.question.getText().contains(draft))discuss(draft);
        }
    }
    JPopupMenu historyItems(){
        var menu=new JPopupMenu();
        for(var item:ui.memory.entries){
            String name=item.title.codePointCount(0,item.title.length())>20?
                item.title.substring(0,item.title.offsetByCodePoints(0,20))+"…":item.title;
            if(item.nodeId.isEmpty()&&!item.changes.isEmpty()){
                var group=new JMenu(item.phase+"   "+name);group.setToolTipText(item.label());menu.add(group);
                if(!item.verification.isBlank())group.add("当时的验证 · "+item.verification).setEnabled(false);
                group.add("接着讨论…").addActionListener(e->recall(item));
                group.addSeparator();
                for(int i=item.changes.size()-1;i>=0;i--){
                    var spot=item.changes.get(i);
                    group.add(spot.range()).addActionListener(e->{
                        if(ui.busy)ui.follow.setSelected(false);
                        atlas.revisit(spot);
                    });
                }
                if(!item.decisions.isEmpty()){
                    group.addSeparator();
                    for(String choice:item.decisions){
                        String compact=choice.codePointCount(0,choice.length())>24?
                                choice.substring(0,choice.offsetByCodePoints(0,24))+"…":choice;
                        var entry=group.add("已答 · "+compact);entry.setToolTipText("已答 · "+choice);entry.setEnabled(false);
                    }
                }
                continue;
            }
            var b=menu.add(item.phase+"   "+name);
            b.setToolTipText(item.label()+(item.target==null?"":" · "+item.target.path()+" L"+item.target.first()));
            b.addActionListener(e->recall(item));
        }
        return menu;
    }
    void historyMenu(){
        var menu=historyItems();
        if(ui.agent!=null&&!ui.agent.ledger.isEmpty()){
            var item=new JMenuItem("本轮工具记录");
            item.addActionListener(e->toolHistory());menu.insert(item,0);
        }
        if(!ui.presence.history.isEmpty()){
            var item=new JMenuItem("修改对照与连续回放");
            item.addActionListener(e->reviewChanges());menu.insert(item,0);
        }
        menu.show(history,0,history.getHeight());
    }

    // 只读回看不会移动真实光标，也不重放写入命令。
    private static void showChanges(JTextArea area,String source,java.util.List<Presence.Change> changes,boolean left){
        var marks=area.getHighlighter();
        marks.removeAllHighlights();
        area.setText(source);
        int first=-1;
        try{
            for(var change:changes){
                int from=left?change.left():change.right();
                int to=left?change.leftEnd():change.rightEnd();
                int start=from>=area.getLineCount()?source.length():area.getLineStartOffset(from);
                if(first<0)first=start;
                if(from==to)continue;
                int end=to>=area.getLineCount()?source.length():area.getLineStartOffset(to);
                boolean replace=change.left()<change.leftEnd()&&change.right()<change.rightEnd();
                Color shade=replace?new Color(233,154,35,72):left?new Color(230,70,78,68):new Color(30,185,108,68);
                marks.addHighlight(start,end,new javax.swing.text.DefaultHighlighter.DefaultHighlightPainter(shade));
            }
            area.setCaretPosition(Math.max(0,first));
        }catch(javax.swing.text.BadLocationException ex){
            marks.removeAllHighlights();
            area.setCaretPosition(0);
        }
    }
    private void reviewChanges(){
        var clips=java.util.List.copyOf(ui.presence.history);
        if(clips.isEmpty())return;
        if(replayWindow!=null)replayWindow.dispose();
        var dialog=new JDialog(SwingUtilities.getWindowAncestor(this),"修改回看 · 当前会话",Dialog.ModalityType.MODELESS);
        replayWindow=dialog;
        var title=new JLabel();
        var before=new JTextArea();
        var after=new JTextArea();
        var columns=new JPanel(new GridLayout(1,2,s(10),0));
        for(var area:new JTextArea[]{before,after}){
            area.setEditable(false);area.setFont(new Font(Font.MONOSPACED,Font.PLAIN,s(13)));
            area.setTabSize(4);
            var pane=new JScrollPane(area);
            pane.setBorder(BorderFactory.createTitledBorder(area==before?"修改前":"修改后"));
            columns.add(pane);
        }
        var position=new JSlider(0,clips.size()-1,clips.size()-1);
        var play=new JButton("连续播放");
        var previous=new JButton("上一段");
        var next=new JButton("下一段");
        var speed=new JComboBox<>(new String[]{"0.5×","1×","2×"});
        speed.setSelectedIndex(1);
        Runnable render=()->{
            int index=position.getValue();
            var clip=clips.get(index);
            var changes=clip.changes();
            title.setText((index+1)+" / "+clips.size()+"    "+clip.title()+"    "+changes.size()+" 处差异    绿 · 新增    红 · 删除    橙 · 替换");
            showChanges(before,clip.before(),changes,true);
            showChanges(after,clip.after(),changes,false);
            previous.setEnabled(index>0);next.setEnabled(index+1<clips.size());
        };
        position.addChangeListener(e->render.run());
        previous.addActionListener(e->position.setValue(position.getValue()-1));
        next.addActionListener(e->position.setValue(position.getValue()+1));
        var playback=new Timer(3200,null);
        playback.addActionListener(e->{
            if(position.getValue()==position.getMaximum()){
                playback.stop();play.setText("重新播放");
            }else position.setValue(position.getValue()+1);
        });
        speed.addActionListener(e->{
            int ms=6400>>speed.getSelectedIndex();
            playback.setDelay(ms);playback.setInitialDelay(ms);
            if(playback.isRunning())playback.restart();
        });
        play.addActionListener(e->{
            if(playback.isRunning()){playback.stop();play.setText("继续");}
            else{
                if(position.getValue()==position.getMaximum())position.setValue(0);
                playback.start();play.setText("暂停");
            }
        });
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.addWindowListener(new WindowAdapter(){
            @Override public void windowClosed(WindowEvent e){
                playback.stop();if(replayWindow==dialog)replayWindow=null;
            }
        });
        var controls=new JPanel();
        for(var c:new JComponent[]{previous,play,next,speed,position})controls.add(c);
        var content=new JPanel(new BorderLayout(0,s(8)));
        content.setBorder(pad(12,12,12,12));
        content.add(title,BorderLayout.NORTH);content.add(columns);content.add(controls,BorderLayout.SOUTH);
        dialog.setContentPane(content);render.run();
        dialog.setSize(s(860),s(490));dialog.setLocationRelativeTo(this);dialog.setVisible(true);
    }
    void copyMark(){
        copy.glyph="tick";copy.repaint();
        var once=new Timer(1200,e->{copy.glyph="copy";copy.repaint();});once.setRepeats(false);once.start();
    }
    void toggleRoutes(){
        boolean open=!reads.isVisible();
        if(open){route.removeAll();
            for(int i=0;i<ui.trail.size();i++){
                var pt=ui.trail.get(i);var k=new Key(pt.toString(),"file",pt.toString(),25,()->ui.showSpot(pt));
                k.setAlignmentX(0);route.add(k);
            }
            reads.setPreferredSize(new Dimension(s(90),s(Math.min(3,ui.trail.size())*25+4)));
        }
        reads.setVisible(open);revalidate();repaint();
    }
    void foldChat(boolean folded){
        chatFolded=folded;
        chatToggle.glyph=folded?"right":"fold";
        feed.setVisible(!folded);threadBar.setVisible(!folded);chats.strip.setVisible(!folded);
        if(folded)collapsed=false;
        layoutMap();revalidate();repaint();
    }
    void begin(String q){
        if(chats.inline){chats.begin(q,ui.taskAnchor(ui.anchor,false));return;}
        foldChat(false);
        reads.setVisible(false);user.setText(q);response.setText("");
        chats.begin(q,ui.taskAnchor(ui.anchor,false));
    }
    void updateAnswer(){
        String value=ui.answer.getText();
        String prefix="你  ·  "+ui.instruction+"\n\n";
        if(!value.startsWith(prefix))return;
        String reply=value.substring(prefix.length());
        chats.update(reply);
        if(chats.inline)return;
        var bar=feed.getVerticalScrollBar();
        boolean atEnd=bar.getMaximum()-bar.getValue()-bar.getVisibleAmount()<s(22);
        int before=response.getDocument().getLength();
        if(reply.length()>=before)response.append(reply.substring(before));else response.setText(reply);
        body.revalidate();
        if(atEnd)SwingUtilities.invokeLater(()->bar.setValue(bar.getMaximum()));
    }
    void toggleFiles(){
        if(ui.busy||flow.visible)return;
        if(picker.visible){picker.hideFiles();return;}
        picker.showFiles(ui.question.getText().strip(),true);
    }
    void filesView(boolean show){
        if(show){pairing=false;nextRun=null;if(chatFolded)foldChat(false);}
        remove(show?feed:picker);
        add(show?picker:feed,BorderLayout.CENTER);
        reads.setVisible(false);compose=false;layoutMap();sync();revalidate();repaint();
    }
    void layoutMap(){
        chatToggle.setEnabled(!picker.visible&&!flow.visible);
        boolean compact=getHeight()>0&&getHeight()<s(485);
        boolean visible=!flow.visible&&!picker.visible&&!collapsed&&(!compact||getHeight()>=s(425));
        map.setVisible(visible);fold.glyph=visible?"fold":"right";
        int height=chatFolded?Math.max(s(80),getHeight()-s(253)-box.getPreferredSize().height):Math.max(s(80),Math.min(s(195),getHeight()/4));
        map.setPreferredSize(new Dimension(s(100),height));
        box.maxRows=picker.visible?2:getHeight()<s(610)?3:6;box.resizeText();
        topic.setVisible(getWidth()>=s(278));
        compactControls();
        revalidate();repaint();
    }
    void compactControls(){
        int withIcons=s(42+4+6+32+4*35)+4*pair.getFontMetrics(pair.getFont()).stringWidth("结对");
        boolean tight=getWidth()>0&&getWidth()<withIcons;
        glyph(pair,tight?null:"spark");glyph(askMode,tight?null:"ask");glyph(writeMode,tight?null:"edit");
        glyph(scope,tight?null:picker.visible?"undo":"stack");
        String label=picker.visible?"返回":picker.previous.isEmpty()?"文件":"重选";
        if(!label.equals(scope.getText()))scope.setText(label);
    }
    static void glyph(Key key,String glyph){
        if(java.util.Objects.equals(key.glyph,glyph))return;
        key.glyph=glyph;
        key.getParent().invalidate();key.revalidate();key.repaint();
    }
    void authorizeRun(){
        if(ui.busy||!pairing||ui.disposed)return;
        if(nextRun!=null){nextRun=null;sync();return;}
        try{
            var selected=Verification.Grant.selected(ui.project);
            String name=selected.name();
            var menu=new JPopupMenu();
            var enable=menu.add("本轮允许运行  ·  "+name);
            enable.addActionListener(e->{
                if(!ui.busy&&pairing&&!ui.disposed){nextRun=selected;sync();ui.question.requestFocusInWindow();}
            });
            menu.addSeparator();
            menu.add("将执行工程代码，最多 4 次").setEnabled(false);
            menu.add("IDE 可保存文档，输出末尾发给 Codex").setEnabled(false);
            menu.show(run,run.getWidth()-menu.getPreferredSize().width,-menu.getPreferredSize().height);
        }catch(Exception ex){ui.state.setText(ex instanceof java.io.IOException?ex.getMessage():"无法读取配置，请在 IDE 里检查");}
    }
    void pairMode(){
        if(ui.busy)return;
        if(flow.visible)flow.hide();
        if(picker.visible)picker.hideFiles();
        picker.attached=java.util.List.of();
        foldChat(false);
        compose=false;pairing=true;
        sync();ui.question.requestFocusInWindow();
    }
    void toolHistory(){
        if(ui.agent==null)return;
        var info=area();
        info.setText(String.join("\n\n",ui.agent.ledger));
        info.setCaretPosition(info.getDocument().getLength());
        var scroll=scroll(info);
        scroll.setPreferredSize(new Dimension(s(336),s(215)));
        var pop=new JPopupMenu();pop.setBorder(pad(10,10,10,10));
        pop.add(scroll);pop.show(history,history.getWidth()-s(336),history.getHeight());
    }
    void mode(boolean value){
        if(picker.visible&&!ui.busy)picker.hideFiles();
        picker.attached=java.util.List.of();
        nextRun=null;pairing=false;compose=value;sync();ui.question.requestFocusInWindow();
    }
    void discuss(String q){
        if(ui.disposed)return;
        if(!ui.busy&&!pairing)mode(false);
        if(chatFolded)foldChat(false);
        var area=ui.question;
        if(area.getText().isBlank())area.setText(q);
        else area.append("\n"+q);
        area.setCaretPosition(area.getDocument().getLength());area.requestFocusInWindow();
    }
    // Resume before consuming the draft, attachments, task slot, or previous undo point.
    private record SendContext(String draft, boolean pair, boolean write, boolean share, Verification.Grant grant,
            Editor editor,long stamp,int start,int end,boolean reviewing,int reviewVersion,
            java.util.List<AtlasData.Anchor> blocks,boolean picking,int pickerVersion,
            java.util.List<ProjectFiles.Item> files,java.util.List<com.intellij.openapi.vfs.VirtualFile> opened){}
    private SendContext context(){
        var manager=FileEditorManager.getInstance(ui.project);
        var ed=manager.getSelectedTextEditor();
        var sm=ed==null?null:ed.getSelectionModel();
        return new SendContext(ui.question.getText(),pairing,compose,ui.share.isSelected(),nextRun,
            ed,ed==null?0:ed.getDocument().getModificationStamp(),sm==null?0:sm.getSelectionStart(),
            sm==null?0:sm.getSelectionEnd(),flow.reviewing(),flow.scope.generation,
            java.util.List.copyOf(flow.deck.checked),picker.visible,picker.generation,
            java.util.List.copyOf(picker.chosen),ui.share.isSelected()?java.util.List.of(manager.getOpenFiles()):java.util.List.of());
    }
    boolean deferForResume(Runnable sendAfterResume){
        if(ui.disposed||ui.busy||ui.project.isDisposed())return true;
        if(!ui.session.needsResume())return false;
        if(!TrustedProjects.isProjectTrusted(ui.project)){ui.state.setText("仅在可信工程中启用");return true;}
        var before=sendAfterResume==null?null:context();
        connecting=ui.busy=true;ui.cancelled=false;
        ui.state.setText("正在接回原会话");sync();
        Thread.startVirtualThread(()->{
            String failure=null;
            try{
                if(!ui.session.resumeOnly())failure="连接已取消";
            }catch(Session.WriterBusy busy){failure="会话被占用";}
            catch(Exception e){failure="连接失败 · "+e.getMessage();}
            String issue=failure;
            ui.editorEvents.execute(()->{
                if(ui.disposed||ui.project.isDisposed())return;
                connecting=ui.busy=false;
                if(ui.cancelled||issue!=null||ui.session.needsResume()){
                    nextRun=null;
                    recovery.setVisible(!ui.cancelled&&"会话被占用".equals(issue));
                    ui.state.setText((ui.cancelled?"已取消":issue==null?"连接已断开":issue)+" · 未发送");
                }else{
                    recovery.setVisible(false);
                    if(before==null)ui.state.setText("已接回 · 未发送");
                    else if(!before.equals(context())||!TrustedProjects.isProjectTrusted(ui.project)){
                        nextRun=null;ui.state.setText("内容或范围已变化 · 未发送");
                    }else sendAfterResume.run();
                }
                sync();
            });
        });
        return true;
    }
    private void openDesktop(java.net.URI target){
        if(ui.disposed||ui.busy||picker.working||flow.scope.checking)return;
        handingOff=connecting=ui.busy=true;
        ui.state.setText("正在交给桌面端");sync();
        Thread.startVirtualThread(()->{
            String status;
            try{
                ui.session.releaseToDesktop();
                if(ui.disposed)return;
                Desktop.getDesktop().browse(target);
                status="已交给桌面端";
            }catch(Exception failed){status="交接失败 · 可复制会话 ID";}
            String result=status;
            ui.editorEvents.execute(()->{
                if(ui.disposed||ui.project.isDisposed())return;
                handingOff=connecting=ui.busy=false;
                recovery.setVisible(ui.session.needsResume());
                ui.state.setText(result);sync();
            });
        });
    }
    void send(){
        if(ui.busy&&ui.agentActive())ui.agent.steer(ui.question.getText().strip());
        else if(ui.busy)ui.cancel();
        else if(flow.visible&&!flow.reviewing())ui.state.setText("请先选择继续或返回对话");
        else if(flow.reviewing())flow.scope.send(compose);
        else if(picker.visible)picker.send();
        else if(pairing)ProjectBridge.start(ui);
        else {
            if(compose)ui.write.doClick(0);else ui.ask.doClick(0);
            if(ui.busy&&!connecting)compose=false;
        }
        sync();
    }
    void sync(){
        if(ui.disposed||ui.project.isDisposed())return;
        threadBar.sync(ui.session.id(),ui.session.title());
        chats.create.setEnabled(!ui.busy);chats.topics.setEnabled(!ui.busy);
        chats.strip.setVisible(!chatFolded&&!picker.visible&&!flow.visible);
        threadBar.actions.setToolTipText("会话操作 · "+ui.session.modelInfo());
        threadBar.open.setEnabled(!ui.busy&&!picker.working&&!flow.scope.checking&&Session.validId(ui.session.id()));
        reconnect.setEnabled(!ui.busy&&!picker.working&&!flow.scope.checking);
        boolean pending=ui.pending!=null;
        var ed=FileEditorManager.getInstance(ui.project).getSelectedTextEditor();
        String selection="";
        if(ed!=null&&!ed.isDisposed()&&ed.getSelectionModel().hasSelection()){
            var d=ed.getDocument();
            var f=FileDocumentManager.getInstance().getFile(d);
            var m=ed.getSelectionModel();
            int a=d.getLineNumber(m.getSelectionStart())+1,b=d.getLineNumber(Math.max(m.getSelectionEnd()-1,0))+1;
            if(f!=null)selection=f.getName()+"   L"+a+(b>a?"–"+b:"");
        }
        boolean shared=ui.share.isSelected();
        String note=selection+(shared?(selection.isEmpty()?"已打开的源码":"   + 打开的源码"):"");
        boolean attached=!picker.attached.isEmpty()&&!flow.visible&&!pairing&&!compose;
        if(attached){
            String path=picker.attached.getFirst().name();
            note="仅附加 "+(picker.attached.size()==1?path.substring(path.lastIndexOf('/')+1):picker.attached.size()+" 个文件");
        }
        if(flow.active())note="";
        if(flow.reviewing())note=flow.deck.checked.isEmpty()?"仅讨论设计":
            (compose?"改写 ":"引用 ")+flow.deck.checked.size()+" 段 · "+flow.deck.node.title;
        if(picker.visible)note=picker.chosen.isEmpty()?(ProjectFiles.review(picker.request)?"请逐项勾选":"可直接提问，或切换到结对"):"本轮 "+picker.chosen.size()+" 项 · 含未保存内容";
        boolean agent=ui.agentActive()&&ui.busy;
        boolean whole=pairing&&!flow.visible&&!picker.visible;
        if(whole||agent){
            String cursor=ProjectBridge.context(ui);
            var grant=agent?ui.agent.verification.grant:nextRun;
            note="工程读写"+(grant!=null?" · 验证 "+grant.name():"")+(cursor.isBlank()?(grant==null?" · 含未保存源码":""):"   ·   "+cursor);
        }
        String prompt=agent?(pending?"直接回答，或点「回答」…":"指着代码追问，或说「等等」…"):whole?"说说你想实现什么…":ui.busy?"可以先写下一个问题…":compose?"希望怎样改写？":"问 Codex，或说说你的想法…";
        if(!ui.question.prompt.equals(prompt)){ui.question.prompt=prompt;ui.question.repaint();}
        if(!box.context.getText().equals(note)){
            box.context.setText(note);
            box.context.setIcon(new Iconic("code",tint,15));box.context.setVisible(!note.isEmpty());
        }
        detach.setVisible(attached);
        box.context.getParent().setVisible(!note.isEmpty());
        box.context.setToolTipText(attached?String.join(" · ",picker.attached.stream().map(ProjectFiles.Item::name).toList()):note);
        scope.on(picker.visible||attached||shared&&!whole);scope.setEnabled(!ui.busy&&!flow.scope.checking);
        scope.setVisible(!flow.visible&&!agent);
        if(!whole&&!agent)nextRun=null;
        run.setVisible(whole&&!ui.busy);
        run.on(nextRun!=null);
        String title=nextRun==null?"本轮验证 · 使用 IDE 选中的运行配置":"取消本轮验证 · "+nextRun.name();
        run.setToolTipText(title);run.getAccessibleContext().setAccessibleName(title);
        pair.setVisible(!flow.visible&&!agent);
        pair.setEnabled(!ui.busy&&!flow.scope.checking);

        steerStop.setVisible(agent);steerStop.setEnabled(!ui.cancelled);
        askMode.setVisible(!agent);
        writeMode.setVisible(!agent&&!whole&&!picker.visible);
        pair.on(whole);
        compactControls();
        if(flow.reviewing()&&compose&&getWidth()>=s(295)){
            String label="写 "+flow.deck.checked.size()+" 段";
            if(!send.getText().equals(label))send.setText(label);
        }
        else if(!send.getText().isEmpty())send.setText("");
        scope.setToolTipText(picker.visible?"收起列表，保留勾选但不附加":whole||compose?"切换到提问，选择工程文件":"选择或更换工程文件，管理打开的源码共享");
        scope.getAccessibleContext().setAccessibleName(scope.getToolTipText());
        reopenFiles.setVisible(!flow.visible&&!picker.visible&&!ui.busy&&!whole&&!compose&&!attached&&
            !picker.deletionQuestion.isEmpty()&&ui.question.getText().isBlank());
        fold.setEnabled(!picker.visible&&!flow.visible);
        follow.on(ui.follow.isSelected());book.on(ui.readMode.isSelected());
        back.setVisible(ui.presence.canGoBack());history.setVisible(ui.memory.last()!=null||!ui.presence.history.isEmpty()||ui.agent!=null&&!ui.agent.ledger.isEmpty());
        copy.setVisible(!flow.visible&&!response.getText().isBlank()&&getWidth()>=s(280));
        undo.setToolTipText(flow.hasChanges()?"回退这次任务中未冲突的写入":"还原上次写入");
        conflict.setVisible(ui.singleConflict!=null&&!ui.busy&&!flow.visible);
        undo.setVisible(ui.undo.isEnabled()&&!flow.visible&&!connecting);decide.setVisible(pending);
        boolean newCount=routeCount!=ui.trail.size();
        if(newCount){routeCount=ui.trail.size();trailBtn.setText("来源 "+routeCount);trailBtn.setVisible(routeCount>0);reads.setVisible(false);}
        trailBtn.setVisible(routeCount>0&&!pending&&!picker.visible);
        askMode.on(!whole&&!compose);writeMode.on(compose);
        boolean readingHistory=flow.visible&&!flow.reviewing()&&!ui.busy;
        box.setVisible(!readingHistory);
        askMode.setEnabled(!ui.busy&&!picker.visible&&!flow.scope.checking);
        writeMode.setEnabled(!ui.busy&&!picker.visible&&!flow.scope.checking&&(!flow.reviewing()||!flow.deck.checked.isEmpty()));
        boolean bare=picker.visible&&picker.chosen.isEmpty();
        send.setEnabled(flow.reviewing()?!flow.scope.checking&&(!compose||!flow.deck.checked.isEmpty()):picker.visible?!picker.working&&(!bare||!ProjectFiles.review(picker.request)):!ui.cancelled||!ui.busy);
        if(connecting)send.setEnabled(!handingOff&&!ui.cancelled);
        boolean isStop=ui.busy&&!agent;
        if(send.danger!=isStop){
            send.danger=isStop;send.glyph=isStop?"stop":"send";send.repaint();
        }
        String help=agent?"补充到当前轮 · Esc 叫停":whole?"发送目标并允许工程源码读写":flow.reviewing()?(compose?"仅改写勾选的代码段":"只讨论当前功能与勾选的代码"):bare?"只发送问题，不附带源码":picker.visible||attached?"只发送勾选的文件供本轮核对":ui.busy?"立即叫停":compose?"发送并直接改写选区":"发送问题";
        send.setToolTipText(help);send.getAccessibleContext().setAccessibleName(help);
        String state=ui.state.getText();
        if(whole&&!ui.busy&&ui.epoch==0&&state.startsWith("Codex"))state="可查找和改写工程源码";
        if(ui.epoch==0&&state.startsWith("Codex"))state=ui.session.id()==null?"新工程会话":"工程会话已保存";
        if(compose&&!flow.visible&&!ui.busy&&!state.contains("未发送")&&(state.contains("会话")||state.equals("已回答")||state.contains("已写入")))
            state=selection.isBlank()?"请先选中要改的代码":"发送后直接写入选区";
        if(flow.reviewing()&&!flow.scope.checking&&state.equals("核对范围后发送")&&compose)
            state="发送后按计划写入";
        boolean warning=state.contains("失败")||state.contains("冲突")||state.contains("重叠")||state.contains("需检查")||state.contains("占用");
        Color color=warning?coral:pending||compose||state.contains("叫停")?amber:ui.busy?tint:muted;
        if(!hint.getText().equals(state)||!hint.getForeground().equals(color)){
            hint.setIcon(new Iconic("dot",color==muted&&ui.session.id()!=null?mint:color,13));
            hint.setText(state);hint.setForeground(color);hint.setToolTipText(state);
        }
    }
    void release(){chats.close();timer.stop();if(replayWindow!=null)replayWindow.dispose();flow.dispose();picker.dismiss();Disposer.dispose(atlas);}
    class ThreadColumn extends JPanel implements Scrollable {
        ThreadColumn(){super(new BorderLayout());setOpaque(false);}
        public Dimension getPreferredScrollableViewportSize(){return new Dimension(s(140),s(120));}
        public int getScrollableUnitIncrement(Rectangle r,int o,int dir){return s(20);}
        public int getScrollableBlockIncrement(Rectangle r,int o,int dir){return Math.max(s(40),r.height-s(30));}
        public boolean getScrollableTracksViewportWidth(){return true;}
        public boolean getScrollableTracksViewportHeight(){return false;}
        @Override public Dimension getPreferredSize(){
            if(exchange!=null&&exchange.getParent()==this){
                int w=Math.max(s(100),getWidth()-s(30));
                user.setSize(Math.max(s(80),w-s(48)),Short.MAX_VALUE);
                response.setSize(w,Short.MAX_VALUE);
                if(chats!=null)chats.prior.setSize(w,Short.MAX_VALUE);
            }
            return super.getPreferredSize();
        }
    }
}
