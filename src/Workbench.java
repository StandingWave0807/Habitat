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
    final ModelPicker models;
    final FirstRun firstRun;
    final ThreadBar threadBar=new ThreadBar(this::openDesktop);
    final Key reconnect;
    final JPanel recovery;
    boolean connecting,handingOff;
    final FileReview picker;
    final FeatureFlow flow;
    final Key reopenFiles,detach;
    final Atlas atlas;
    final ProjectBook library;
    final Key browse,options,timeline;
    final JPanel header=clear(new BorderLayout());
    final JPanel map,route,top,controls,tools,connection;
    private boolean compactStart;
    final Ink.Frame box;
    final Key history,send,access,scope,fold,follow,back,undo,copy,steerStop;
    private JDialog replayWindow;
    boolean pairing,chatFolded,askOnly;
    final Key allow,justAsk;
    final JPanel consent;
    final JLabel clarify=label("",12,sub,false);
    private SendContext proposal;
    private Intent proposed;
    private MapWindow.Selection pausedRange;
    private final java.util.Deque<String> toolLog=new java.util.ArrayDeque<>();
    private boolean queued;

    final Key chatToggle,run;
    Verification.Grant nextRun;
    final JLabel hint=label("",12,sub,false);

    final JTextArea response=area(), user=area();
    final JPanel body;
    final JScrollPane feed;
    boolean revealLatest;
    final Timer timer;
    final JPanel welcome;
    final Exchange exchange=new Exchange(user,response);
    final JPanel tour=clear(null);
    boolean compose,collapsed,smallMap;
    int routeCount=-1;
    final JLabel topic=label("",12,sub,false);
    final Key decide,conflict,delivery;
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
        fold=new Key("工程图","fold","展开或收起工程图",28,this::toggleMap);
        fold.heading=true;fold.setFont(font(12,false));
        mapTitle.add(fold);mapTitle.add(Box.createHorizontalGlue());
        topic.setText(ui.project.getName());topic.setToolTipText(ui.project.getName());
        topic.setMinimumSize(new Dimension());mapTitle.add(topic);
        library=new ProjectBook(this);
        atlas.explore=library::explore;
        atlas.bookChanged=library::changed;
        browse=key("stack","工程簿 · 工程设计、开发任务与代码讨论",library::open);
        mapTitle.add(Box.createHorizontalStrut(s(4)));mapTitle.add(browse);
        mapTitle.add(key("expand","在编辑器中打开工程图",atlas::expand));
        options=key("more","更多",this::showOptions);
        mapTitle.add(options);
        top.add(mapTitle,BorderLayout.NORTH);
        top.add(map);
        var bar=clear(new BorderLayout());
        bar.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(s(1),0,0,0,line),pad(4,8,2,8)));
        chatToggle=new Key("Codex","fold","折叠或展开对话",28,()->foldChat(!chatFolded));
        chatToggle.heading=true;bar.add(chatToggle);
        history=new Key("任务",null,"任务历史、变更记录与工具调用",26,this::historyMenu);
        back=key("undo","返回上一个阅读位置",()->{if(ui.presence.goBack()){ui.follow.setSelected(false);sync();}});
        follow=key("target","切换 Codex 跟随模式",()->{
            if(ui.follow.isSelected())ui.follow.doClick(0);
            else {ui.follow.setSelected(true);if(ui.back.isEnabled())ui.back.doClick(0);}
            sync();
        });
        copy=key("copy","复制本轮答复",()->{
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(response.getText()),null);
            copyMark();
        });
        chats=new Conversations(this);
        timeline=key("history","会话、话题与任务历史",this::toggleTimeline);
        var actions=row();
        for(Key k:new Key[]{back,follow,copy,timeline})actions.add(k);
        follow.quiet=timeline.quiet=true;
        bar.add(actions,BorderLayout.EAST);
        header.add(bar,BorderLayout.NORTH);
        models=new ModelPicker(this);
        connection=clear(new BorderLayout(s(3),0));
        connection.setBorder(pad(0,0,0,9));connection.add(threadBar);
        connection.add(history,BorderLayout.EAST);
        header.add(connection);header.add(chats.strip,BorderLayout.SOUTH);
        top.add(header,BorderLayout.SOUTH);add(top,BorderLayout.NORTH);

        // Only project-specific reading links and unfinished work need room above the draft.
        welcome=clear(null);welcome.setLayout(new BoxLayout(welcome,BoxLayout.Y_AXIS));
        welcome.setBorder(pad(6,3,2,3));

        tour.setLayout(new BoxLayout(tour,BoxLayout.Y_AXIS));
        tour.setAlignmentX(0);tour.setVisible(false);welcome.add(tour);
        var last=ui.memory.last();
        if(last!=null){
            var info=label("上次任务  ·  "+TaskMemory.phaseLabel(last.phase),12,tint,true);info.setAlignmentX(0);welcome.add(info);
            var title=area();title.setText(last.title);title.setFont(font(13,false));title.setAlignmentX(0);
            title.setSize(s(200),Short.MAX_VALUE);title.setBorder(pad(4,0,5,0));
            title.setMaximumSize(new Dimension(Short.MAX_VALUE,s(103)));welcome.add(title);
            var here=new Key(last.target==null?"查看任务记录":"定位上次任务","history",last.label(),33,
                ()->{if(last.target==null)historyMenu();else recall(last);});
            here.setAlignmentX(0);welcome.add(here);welcome.add(Box.createVerticalStrut(s(8)));
        }
        welcomeText();

        body=new ThreadColumn();body.setBorder(pad(5,15,10,15));body.add(welcome,BorderLayout.NORTH);
        feed=scroll(body);add(feed);
        // Reflow can change the height of every previous reply. Keep the bottom anchored only
        // while reading there, or on an explicit topic change / new user turn.
        var view=feed.getViewport();
        var layout=new ViewportLayout(){
            boolean pinned=true,layingOut;
            int width,height,content;
            void scrolled(){
                // Swing clamps the old scroll offset while resizing, before rewrapping text.
                if(!layingOut&&view.getWidth()==width&&view.getHeight()==height&&body.getHeight()==content)
                    pinned=view.getViewPosition().y+height>=content-s(8);
            }
            @Override public void layoutContainer(Container parent){
                layingOut=true;
                try{
                    super.layoutContainer(parent);
                    width=view.getWidth();height=view.getHeight();content=body.getHeight();
                    if((pinned||revealLatest)&&exchange.getParent()==body&&height>0){
                        pinned=true;revealLatest=false;
                        int bottom=Math.max(0,content-height);
                        if(view.getViewPosition().y!=bottom)view.setViewPosition(new Point(0,bottom));
                    }
                }finally{layingOut=false;}
            }
        };
        view.setLayout(layout);
        view.addChangeListener(event->layout.scrolled());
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
        conflict=new Key("冲突","branch","保留当前内容或应用候选修改",25,ui::singleChoice);
        delivery=new Key("验收","target","查看本轮变更与验收结果",25,()->library.receipt(ui.task));
        decide=new Key("答复","ask","查看待答复的问题",25,ui::reopenDecision);
        trailBtn=new Key("来源","fold","展开本轮读取位置",25,()->toggleRoutes());
        reopenFiles=new Key("重选文件",null,"重新选择待删除的文件",25,()->{
            if(!ui.question.getText().isBlank()||picker.deletionQuestion.isEmpty()||ui.busy)return;
            ui.question.setText(picker.deletionQuestion);
            picker.showFiles(picker.deletionQuestion);
        });
        end.add(reopenFiles);end.add(delivery);end.add(decide);end.add(conflict);end.add(undo);end.add(trailBtn);status.add(end,BorderLayout.EAST);
        status.setPreferredSize(new Dimension(s(120),s(36)));
        recovery=clear(new BorderLayout(s(4),0));
        recovery.setBorder(pad(3,4,0,2));
        var help=label("会话已被占用",12,sub,false);
        help.setToolTipText("请在 Codex 桌面端切换会话，或关闭占用该会话的工程窗口，然后重新连接。");
        reconnect=new Key("重新连接",null,"恢复原会话，保留草稿且不发送",27,()->deferForResume(null));
        reconnect.on(true);
        recovery.add(help);recovery.add(reconnect,BorderLayout.EAST);recovery.setVisible(false);
        var info=clear(new BorderLayout());
        info.add(recovery,BorderLayout.NORTH);info.add(status);
        activity.add(info,BorderLayout.NORTH);
        consent=new Round(10,Ink.bubble,null,new BorderLayout(0,s(3)));
        consent.setBorder(pad(7,7,6,7));consent.setVisible(false);
        consent.add(clarify,BorderLayout.NORTH);
        var choicesRow=row();
        justAsk=new Key("仅讨论",null,"仅发送问题，保留只读权限",26,()->accept(false));
        allow=new Key("",null,"确认本轮范围并发送",26,()->accept(true));allow.on(true);
        choicesRow.add(justAsk);choicesRow.add(Box.createHorizontalGlue());choicesRow.add(allow);
        consent.add(choicesRow);activity.add(consent,BorderLayout.SOUTH);
        route=clear(null);route.setLayout(new BoxLayout(route,BoxLayout.Y_AXIS));
        reads=scroll(route);reads.setVisible(false);activity.add(reads);
        firstRun=new FirstRun(this);
        var prompts=clear(new BorderLayout());
        prompts.add(firstRun,BorderLayout.NORTH);
        prompts.add(activity);
        lower.add(prompts,BorderLayout.NORTH);

        controls=clear(new BorderLayout(0,0));
        access=new Key("只读","fold","本轮权限 · 默认只读",28,this::chooseAccess);
        access.dropdown=true;access.quiet=true;
        tools=row();tools.add(access);tools.add(models.button);
        controls.add(tools,BorderLayout.WEST);
        var aux=row();
        scope=key("attach","选择源码范围",this::toggleFiles);
        steerStop=key("stop","停止任务 · Esc",ui::cancel);
        steerStop.danger=true;aux.add(steerStop);
        run=key("play","本轮验证 · 使用 IDE 选中的运行配置",this::authorizeRun);
        aux.add(run);
        aux.add(scope);aux.add(Box.createHorizontalStrut(s(6)));
        send=new Key("","send","发送 · Enter",32,this::send);send.primary=true;
        aux.add(send);controls.add(aux,BorderLayout.EAST);
        box=new Ink.Frame(ui.question,controls,true);
        var reference=clear(new BorderLayout());
        detach=new Key("×",null,"移除本轮附件，保留重选记录",22,()->{
            picker.attached=java.util.List.of();ui.state.setText("已移除附件");sync();ui.question.requestFocusInWindow();
        });
        reference.add(box.context);reference.add(detach,BorderLayout.EAST);
        box.add(reference,BorderLayout.NORTH);
        lower.add(box,BorderLayout.CENTER);
        add(lower,BorderLayout.SOUTH);
        box.addMouseListener(new MouseAdapter(){
            @Override public void mousePressed(MouseEvent e){ui.question.requestFocusInWindow();}
        });
        ui.question.shortcuts(()->{
            if(!ui.busy||ui.agentActive())send();
            else if(IdeTool.stopWords(ui.question.getText()))ui.cancel();
        });
        bind(ui.question,"ESCAPE",()->{if(ui.busy)ui.cancel();else if(flow.visible)flow.hide();else if(picker.visible)picker.hideFiles();else mode(false);});
        ui.question.setToolTipText("Enter 发送，Shift+Enter 换行，Esc 停止");
        ui.question.getDocument().addDocumentListener(new DocumentListener(){
            public void insertUpdate(DocumentEvent e){changed();}
            public void removeUpdate(DocumentEvent e){changed();}
            public void changedUpdate(DocumentEvent e){}
            private void changed(){
                if(!queued){queued=true;SwingUtilities.invokeLater(()->{queued=false;sync();});}
            }
        });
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

    boolean pro(){return ui.session.experience==Experience.PRO;}
    private void showOptions(){
        var menu=optionsMenu();
        menu.show(options,options.getWidth()-menu.getPreferredSize().width,options.getHeight());
    }
    JPopupMenu optionsMenu(){
        var menu=new JPopupMenu();
        var e=ui.session.experience;
        if(!pro()&&!ui.busy&&!flow.visible&&!picker.visible&&!pairing&&!compose&&picker.attached.isEmpty()){
            var prompts=new JMenu("提问示例");
            prompts.add("讨论工程设计").addActionListener(event->discuss("请分析当前工程的设计目标、模块边界和关键依赖。"));
            prompts.add("分析选区").addActionListener(event->discuss(e.question()));
            prompts.add("排查问题").addActionListener(event->discuss(e.debug()));
            menu.add(prompts);
        }
        var setup=menu.add("登录与入门…");
        setup.setEnabled(!ui.busy&&!compose&&!pairing&&!flow.visible&&!picker.visible&&!library.showing());
        setup.addActionListener(event->firstRun.reopen());
        if(history.isVisible())menu.add("任务与工具记录").addActionListener(event->historyMenu());
        if(!copy.isVisible()&&!response.getText().isBlank()&&!flow.visible)
            menu.add("复制答复").addActionListener(event->copy.doClick(0));
        if(menu.getComponentCount()>0)menu.addSeparator();
        var tracking=new JCheckBoxMenuItem("跟随 Codex",ui.follow.isSelected());
        tracking.addActionListener(event->follow.doClick(0));menu.add(tracking);
        var notes=new JCheckBoxMenuItem("显示代码说明",ui.readMode.isSelected());
        notes.addActionListener(event->{ui.readMode.doClick(0);sync();});menu.add(notes);
        menu.addSeparator();ui.notes.styles(menu);
        return menu;
    }
    private void toggleTimeline(){
        boolean open=!chats.listOpen()||chatFolded;
        if(chatFolded)foldChat(false);
        chats.toggle(open);
    }
    private void welcomeText(){
        String label="更多 · "+ui.session.experience.tag+" · 说明与工作方式";
        options.setToolTipText(label);options.getAccessibleContext().setAccessibleName(label);
        welcome.setVisible(!pro());
    }
    void adapt(){
        welcomeText();readingLinks(ui.notes.book.all());
        library.changed();layoutMap();sync();revalidate();repaint();
    }
    void readingLinks(java.util.List<ProjectNotes.Note> notes){
        tour.removeAll();
        if(pro()){tour.setVisible(false);return;}
        var links=ProjectNotes.entrances(notes).stream().limit(3).toList();
        if(!links.isEmpty()){
            var title=label("源码导读",12,tint,true);title.setAlignmentX(0);tour.add(title);
            for(var a:links){
                var link=new Key(a.label(),"alias","打开 "+a.range(),30,()->atlas.readOnly(a));
                link.setAlignmentX(0);tour.add(link);
            }
            tour.add(Box.createVerticalStrut(s(9)));
        }
        tour.setVisible(!links.isEmpty());welcome.revalidate();welcome.repaint();
    }
    void recall(TaskMemory.Task task){
        if(!task.nodeId.isEmpty()){
            if(!ui.busy)flow.record(task);
            return;
        }
        if(task.target!=null)atlas.revisit(task.target);
        if(!task.title.isBlank()){
            String draft="任务「"+task.title+"」（"+TaskMemory.phaseLabel(task.phase)+"）。";
            if(!ui.question.getText().contains(draft))discuss(draft);
        }
    }
    JPopupMenu historyItems(){
        var menu=new JPopupMenu();
        for(var item:ui.memory.entries){
            String name=item.title.codePointCount(0,item.title.length())>20?
                item.title.substring(0,item.title.offsetByCodePoints(0,20))+"…":item.title;
            if(item.nodeId.isEmpty()&&!item.changes.isEmpty()){
                var group=new JMenu(TaskMemory.phaseLabel(item.phase)+"   "+name);group.setToolTipText(item.label());menu.add(group);
                if(!item.verification.isBlank())group.add("历史验证 · "+item.verification).setEnabled(false);
                group.add("继续讨论…").addActionListener(e->recall(item));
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
                        var entry=group.add("已答复 · "+compact);entry.setToolTipText("已答复 · "+choice);entry.setEnabled(false);
                    }
                }
                continue;
            }
            var b=menu.add(TaskMemory.phaseLabel(item.phase)+"   "+name);
            b.setToolTipText(item.label()+(item.target==null?"":" · "+item.target.path()+" L"+item.target.first()));
            b.addActionListener(e->recall(item));
        }
        return menu;
    }
    void historyMenu(){
        var menu=historyItems();
        if(!toolLog.isEmpty()||ui.agent!=null&&!ui.agent.ledger.isEmpty()){
            var item=new JMenuItem("工具记录");
            item.addActionListener(e->toolHistory());menu.insert(item,0);
        }
        if(!ui.presence.history.isEmpty()){
            var item=new JMenuItem("变更对照与回放");
            item.addActionListener(e->reviewChanges());menu.insert(item,0);
        }
        var anchor=history.isShowing()?history:options;
        menu.show(anchor,anchor.getWidth()-menu.getPreferredSize().width,anchor.getHeight());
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
        var dialog=new JDialog(SwingUtilities.getWindowAncestor(this),"变更记录 · 当前会话",Dialog.ModalityType.MODELESS);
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
        feed.setVisible(!folded);
        if(folded)collapsed=false;
        syncHeader();layoutMap();revalidate();repaint();
    }
    void begin(String q){
        if(chats.inline){chats.begin(q,ui.taskAnchor(ui.anchor,false));return;}
        foldChat(false);
        reads.setVisible(false);user.setText(q);response.setText("");
        chats.begin(q,ui.taskAnchor(ui.anchor,false));
    }
    void updateAnswer(){
        String value=ui.answer.getText();
        String prefix=Conversations.USER_PREFIX+ui.instruction+"\n\n";
        if(!value.startsWith(prefix))return;
        String reply=value.substring(prefix.length());
        chats.update(reply);
        if(chats.inline)return;
        int before=response.getDocument().getLength();
        if(reply.length()>=before)response.append(reply.substring(before));else response.setText(reply);
        body.revalidate();
    }
    void toggleFiles(){
        if(ui.busy||flow.visible)return;
        if(picker.visible){picker.hideFiles();return;}
        picker.showFiles(ui.question.getText().strip(),true);
    }
    void filesView(boolean show){
        if(show)library.close();
        if(show){dismissProposal();askOnly=false;pairing=false;nextRun=null;if(chatFolded)foldChat(false);}
        remove(show?feed:picker);
        add(show?picker:feed,BorderLayout.CENTER);
        reads.setVisible(false);compose=false;layoutMap();sync();revalidate();repaint();
    }
    void syncHeader(){
        String id=ui.session.id();
        boolean linked=Session.validId(id);
        compactStart=(models.loading||firstRun.working||!ui.busy&&!connecting)&&!chatFolded&&!flow.visible&&!picker.visible&&
            id==null&&chats.log.turns.isEmpty()&&welcome.getParent()==body;
        boolean visible=!compactStart&&!picker.visible&&(!flow.visible||ui.busy);
        boolean listing=visible&&!chatFolded&&chats.listOpen()&&!flow.visible;
        header.setVisible(visible);
        timeline.setEnabled(!flow.visible);
        timeline.on(listing);
        connection.setVisible(listing||id!=null&&!linked);
        chats.strip.setVisible(listing);
    }
    void fitHeader(){
        copy.setVisible(!flow.visible&&!response.getText().isBlank()&&getWidth()>=s(280));
        compact(delivery,getWidth()<s(290));
        String id=ui.session.id();
        boolean linked=Session.validId(id);
        int room=getWidth()-s(16)-timeline.getParent().getPreferredSize().width;
        String name="Codex";
        if(linked){
            String suffix=id.substring(id.length()-8);
            String full=name+"  ·  "+suffix;
            name=chatToggle.getFontMetrics(chatToggle.getFont()).stringWidth(full)+s(35)<=room?full:suffix;
        }
        if(!name.equals(chatToggle.getText())){
            chatToggle.setText(name);
            chatToggle.setToolTipText("折叠或展开对话"+(linked?" · "+id:""));
            chatToggle.getAccessibleContext().setAccessibleName("折叠或展开对话 · "+name);
        }
    }
    @Override public void doLayout(){
        super.doLayout();
        // Let the map use the empty conversation area. Never cover a reply, a file picker or the book.
        boolean reading=welcome.isVisible()&&(tour.isVisible()||welcome.getComponentCount()>1);
        if(!reading&&compactStart&&top.isVisible()&&map.isVisible()&&feed.getParent()==this&&
            welcome.getParent()==body&&feed.getHeight()>0){
            top.setSize(top.getWidth(),top.getHeight()+feed.getHeight());
            feed.setSize(feed.getWidth(),0);
        }
    }
    void toggleMap(){
        collapsed=map.isVisible();
        if(!collapsed&&chats.listOpen()&&getHeight()<s(530))chats.toggle(false);
        layoutMap();
    }
    void layoutMap(){
        chatToggle.setEnabled(!picker.visible&&!flow.visible);
        boolean listing=!chatFolded&&chats.listOpen()&&chats.strip.isVisible();
        int available=getHeight();
        // Leave space to read a reply while choosing a topic, without changing the saved fold state.
        if(listing){
            int rows=available<s(490)?1:available<s(620)?2:4;
            int n=Math.min(rows,Math.max(1,chats.index.getComponentCount()));
            chats.list.setPreferredSize(new Dimension(s(100),s(n*27)));
        }
        boolean visible=!flow.visible&&!picker.visible&&!collapsed&&
                (available<=0||available>=s(listing?530:425));
        map.setVisible(visible);fold.glyph=visible?"fold":"right";
        int height=chatFolded?Math.max(s(80),getHeight()-s(253)-box.getPreferredSize().height):Math.max(s(80),Math.min(s(195),getHeight()/4));
        smallMap=atlas.ready&&atlas.data.nodes.size()<=1;
        if(smallMap&&!chatFolded)height=Math.min(height,s(128));
        if(listing)height=Math.min(height,Math.max(s(68),available-s(560)));
        if(pro()&&!chatFolded)height=Math.min(s(132),height);
        map.setPreferredSize(new Dimension(s(100),height));
        box.maxRows=picker.visible?2:getHeight()<s(610)?3:6;box.resizeText();
        models.sync();compactControls();
        revalidate();repaint();
    }
    void compactControls(){
        fitHeader();
        glyph(access,ui.busy||getWidth()>0&&getWidth()<s(235)&&run.isVisible()?null:"fold");
        glyph(scope,picker.visible?"undo":"attach");
        String label=picker.visible?"返回":picker.previous.isEmpty()?"":"重选";
        if(!label.equals(scope.getText()))scope.setText(label);
        int width=getWidth()-s(41);
        compact(scope,width<s(224));
        int available=width-access.getPreferredSize().width-scope.getParent().getPreferredSize().width;
        compact(models.button,available<models.labelWidth());
    }
    private static void compact(Key key,boolean iconOnly){
        if(key.iconOnly==iconOnly)return;
        key.iconOnly=iconOnly;
        // BoxLayout caches both sizes. Clear them before the next synchronous layout pass.
        key.getParent().invalidate();key.revalidate();key.repaint();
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
            menu.add("IDE 可能保存文档，部分运行输出将发送给 Codex").setEnabled(false);
            menu.show(run,run.getWidth()-menu.getPreferredSize().width,-menu.getPreferredSize().height);
        }catch(Exception ex){ui.state.setText(ex instanceof java.io.IOException?ex.getMessage():"无法读取配置，请检查 IDE 运行设置");}
    }
    void pairMode(){
        if(ui.busy)return;
        if(flow.visible)flow.hide();
        if(picker.visible)picker.hideFiles();
        picker.attached=java.util.List.of();
        foldChat(false);
        dismissProposal();askOnly=false;compose=false;pairing=true;
        sync();ui.question.requestFocusInWindow();
    }
    void toolHistory(){
        var info=area();
        var lines=new java.util.ArrayList<>(toolLog);
        if(ui.agentActive())lines.addAll(ui.agent.ledger);
        if(lines.isEmpty())return;
        info.setText(String.join("\n",lines));
        info.setCaretPosition(info.getDocument().getLength());
        var scroll=scroll(info);
        scroll.setPreferredSize(new Dimension(s(336),s(215)));
        var pop=new JPopupMenu();pop.setBorder(pad(10,10,10,10));
        var anchor=history.isShowing()?history:options;
        pop.add(scroll);pop.show(anchor,anchor.getWidth()-s(336),anchor.getHeight());
    }
    void mode(boolean value){
        if(picker.visible&&!ui.busy)picker.hideFiles();
        picker.attached=java.util.List.of();
        dismissProposal();askOnly=false;nextRun=null;pairing=false;compose=value;sync();ui.question.requestFocusInWindow();
    }
    void discuss(String q){
        library.close();
        if(ui.disposed)return;
        if(!ui.busy&&!flow.visible&&!picker.visible&&picker.attached.isEmpty())mode(false);
        if(chatFolded)foldChat(false);
        var area=ui.question;
        if(area.getText().isBlank())area.setText(q);
        else area.append("\n"+q);
        area.setCaretPosition(area.getDocument().getLength());area.requestFocusInWindow();
    }
    // Resume before consuming the draft, attachments, task slot, or previous undo point.
    private record SendContext(String draft,String topic,boolean fresh, boolean pair, boolean write, boolean share, Verification.Grant grant,
            Editor editor,long stamp,int start,int end,boolean reviewing,int reviewVersion,
            java.util.List<AtlasData.Anchor> blocks,boolean picking,int pickerVersion,
            java.util.List<ProjectFiles.Item> files,java.util.List<com.intellij.openapi.vfs.VirtualFile> opened){}
    private SendContext context(){
        var manager=FileEditorManager.getInstance(ui.project);
        var ed=manager.getSelectedTextEditor();
        var sm=ed==null?null:ed.getSelectionModel();
        return new SendContext(ui.question.getText(),chats.active,chats.fresh,pairing,compose,ui.share.isSelected(),nextRun,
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
        ui.state.setText("正在恢复原会话");sync();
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
                    if(before==null)ui.state.setText("已重新连接 · 未发送");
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
        ui.state.setText("正在切换至桌面端");sync();
        Thread.startVirtualThread(()->{
            String status;
            try{
                ui.session.releaseToDesktop();
                if(ui.disposed)return;
                Desktop.getDesktop().browse(target);
                status="已切换至桌面端";
            }catch(Exception failed){status="切换失败 · 可复制会话 ID";}
            String result=status;
            ui.editorEvents.execute(()->{
                if(ui.disposed||ui.project.isDisposed())return;
                handingOff=connecting=ui.busy=false;
                recovery.setVisible(ui.session.needsResume());
                ui.state.setText(result);sync();
            });
        });
    }
    void archiveTools(ProjectBridge round){
        if(round.ledger.isEmpty())return;
        toolLog.addLast("◇  "+Conversations.Log.clip(ui.instruction,72));
        toolLog.addAll(round.ledger);
        while(toolLog.size()>240)toolLog.removeFirst();
    }
    JPopupMenu permissions(){
        var menu=new JPopupMenu();
        menu.add("自动识别 · 写入前确认").addActionListener(e->{if(!ui.busy)mode(false);});
        menu.add("只读 · 仅本轮").addActionListener(e->{
            if(ui.busy)return;
            dismissProposal();pairing=compose=false;nextRun=null;askOnly=true;sync();
        });
        if(!picker.visible){
            var change=menu.add(flow.reviewing()?"改写所选范围":"改写选区 · 仅本轮");
            change.setEnabled(!flow.reviewing()||!flow.deck.checked.isEmpty());
            change.addActionListener(e->{if(!ui.busy)mode(true);});
        }
        if(!flow.visible){
            menu.addSeparator();
            menu.add("工程读写 · 仅本轮").addActionListener(e->pairMode());
            menu.add("允许查找、修改和新建源码，含未保存内容").setEnabled(false);
        }
        return menu;
    }
    private void chooseAccess(){
        var menu=permissions();
        menu.show(access,0,-menu.getPreferredSize().height);
    }
    void dismissProposal(){
        proposal=null;proposed=null;consent.setVisible(false);
    }
    private void propose(Intent route,String label,String primary){
        proposal=context();proposed=route;
        clarify.setText(label);clarify.setToolTipText(label);
        allow.setText(primary);allow.setVisible(!primary.isEmpty());
        String tip=route==Intent.PROJECT?"本轮可查找、读取、修改与新建工程源码，含未保存内容，不含运行授权":label;
        allow.setToolTipText(tip);allow.getAccessibleContext().setAccessibleName(tip);
        consent.setVisible(true);revalidate();repaint();
    }
    private boolean freshProposal(){
        if(proposal==null)return false;
        if(!ui.busy&&proposal.equals(context()))return true;
        dismissProposal();ui.state.setText("内容或范围已变化 · 未发送");return false;
    }
    private void accept(boolean write){
        if(!freshProposal())return;
        var action=proposed;dismissProposal();
        if(!write){
            if(action==Intent.CONTINUE||action==Intent.PROJECT||action==Intent.CLARIFY)ui.onlyQuestion();
            else ui.start(false);
        }else if(action==Intent.PROJECT){
            pairMode();ProjectBridge.start(ui);
        }else if(action==Intent.CONTINUE){
            var target=pausedRange;
            if(target==null||!target.valid()||target.editor()!=context().editor()){
                ui.state.setText("原选区已变化 · 未发送");return;
            }
            target.editor().getSelectionModel().setSelection(target.start(),target.end());
            mode(true);ui.start(true);
        }else if(action==Intent.CHANGE){
            mode(true);ui.start(true);
        }
        sync();
    }
    void paused(MapWindow.Selection target,LiveEdit edit){
        pausedRange=null;
        if(target==null||edit==null||edit.conflict()||target.editor().isDisposed())return;
        var d=target.editor().getDocument();
        int a=edit.start(),b=edit.offset();
        if(a>=0&&b>a&&b<=d.getTextLength()&&target.text().equals(d.getImmutableCharSequence().subSequence(a,b).toString()))
            pausedRange=new MapWindow.Selection(target.editor(),target.file(),target.text(),a,b,d.getModificationStamp());
    }
    void consumed(){
        pairing=compose=askOnly=false;nextRun=null;pausedRange=null;dismissProposal();
    }
    private void natural(Intent action){
        var c=context();
        boolean selected=c.editor()!=null&&c.end()>c.start();
        switch(action){
            case STOP -> ui.state.setText("当前没有进行中的任务");
            case CONTINUE -> {
                if(ui.cancelled&&ui.agent!=null&&ui.agent.ended&&!ui.agent.conflict&&ui.task!=null&&"已叫停".equals(ui.task.phase))
                    propose(Intent.PROJECT,"恢复上次工程任务需授权读写","允许工程读写");
                else if(pausedRange!=null&&pausedRange.valid()&&pausedRange.editor()==c.editor())
                    propose(Intent.CONTINUE,"继续改写原选区","继续改写");
                else ui.onlyQuestion();
            }
            case PROJECT -> propose(Intent.PROJECT,"本轮可读写工程，含未保存内容","允许工程读写");
            case CHANGE,CLARIFY -> {
                if(selected)propose(Intent.CHANGE,"修改范围仅限当前选区","改写选区");
                else propose(Intent.CLARIFY,"请选择改写范围或调整权限","");
            }
            case DESIGN -> ui.onlyQuestion();
            case HERE -> {
                if(selected||c.share())ui.start(false);
                else ui.askLine();
            }
            default -> ui.start(false);
        }
    }
    void send(){
        library.close();
        if(firstRun.working){ui.cancel();return;}
        if(ui.busy&&ui.agentActive())ui.agent.steer(ui.question.getText().strip());
        else if(ui.busy)ui.cancel();
        else if(proposal!=null){freshProposal();return;}
        else if(flow.visible&&!flow.reviewing())ui.state.setText("请先选择继续或返回对话");
        else if(flow.reviewing())flow.scope.send(compose);
        else if(picker.visible)picker.send();
        else {
            Intent intent=Intent.read(ui.question.getText(),pairing||compose);
            if(intent==Intent.STOP)natural(intent);
            else if(intent==Intent.FILES&&picker.attached.isEmpty())picker.showFiles(ui.question.getText().strip());
            else if(pairing)ProjectBridge.start(ui);
            else if(compose)ui.start(true);
            else if(!picker.attached.isEmpty()||askOnly)ui.start(false);
            else natural(intent);
        }
        sync();
    }
    void sync(){
        if(ui.disposed||ui.project.isDisposed())return;
        Verification.refresh(ui);
        if(proposal!=null)freshProposal();
        if(smallMap!=(atlas.ready&&atlas.data.nodes.size()<=1))layoutMap();
        threadBar.sync(ui.session.id(),ui.session.title());models.sync();firstRun.sync();
        chats.create.setEnabled(!ui.busy);chats.topics.setEnabled(!ui.busy);
        syncHeader();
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
        if(!attached&&!flow.visible&&!picker.visible&&!ui.busy&&!pairing&&!compose&&!askOnly){
            var route=Intent.read(ui.question.getText());
            if(route==Intent.DESIGN)note="讨论设计 · 仅文字";
            if(proposed==Intent.PROJECT||proposed==Intent.CONTINUE)note="";
            if(route==Intent.HERE&&selection.isEmpty()&&!shared){
                String here=ProjectBridge.context(ui);
                note=here.isEmpty()?"":"当前行 · "+here;
            }
        }
        if(flow.active())note="";
        if(flow.reviewing())note=flow.deck.checked.isEmpty()?"仅讨论设计":
            (compose?"改写 ":"引用 ")+flow.deck.checked.size()+" 段 · "+flow.deck.node.title;
        if(picker.visible)note=picker.chosen.isEmpty()?(ProjectFiles.review(picker.request)?"请逐项勾选":"可直接提问或切换至工程读写"):"本轮 "+picker.chosen.size()+" 项 · 含未保存内容";
        boolean agent=ui.agentActive()&&ui.busy;
        boolean whole=pairing&&!flow.visible&&!picker.visible;
        if(whole||agent){
            String cursor=ProjectBridge.context(ui);
            var grant=agent?ui.agent.verification.grant:nextRun;
            note="工程读写"+(grant!=null?" · 验证 "+grant.name():"")+(cursor.isBlank()?(grant==null?" · 含未保存源码":""):"   ·   "+cursor);
        }
        if(agent&&ui.question.getText().isBlank())note="";
        if(proposed==Intent.CONTINUE&&pausedRange!=null&&pausedRange.valid()){
            var d=pausedRange.editor().getDocument();
            note=pausedRange.file().getName()+"   L"+(d.getLineNumber(pausedRange.start())+1)+"–"+(d.getLineNumber(pausedRange.end()-1)+1);
        }
        String prompt=agent?(pending?"输入答复…":"补充要求…"):whole?"任务目标与验收条件…":
            ui.busy?"起草下一条消息…":compose?"输入改写要求…":"输入问题或任务…";
        if(!ui.question.prompt.equals(prompt)){
            ui.question.prompt=prompt;ui.question.getAccessibleContext().setAccessibleName(prompt);ui.question.repaint();
        }
        String contextIcon=whole||agent?"stack":"code";
        if(!box.context.getText().equals(note)||!(box.context.getIcon() instanceof Iconic icon)||
                !icon.name().equals(contextIcon)){
            box.context.setText(note);
            box.context.setIconTextGap(s(6));box.context.setIcon(new Iconic(contextIcon,muted,14));box.context.setVisible(!note.isEmpty());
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
        access.setEnabled(!ui.busy&&!flow.scope.checking);
        String badge=whole||agent?"工程":compose||ui.busy&&ui.writing?"选区":"只读";
        if(flow.visible&&compose)badge="勾选";
        if(!badge.equals(access.getText()))access.setText(badge);
        access.on(whole||agent||compose||ui.busy&&ui.writing);
        String accessTip=whole||agent?"本轮 · 工程读写":compose?"本轮 · 限定范围改写":askOnly?"本轮 · 仅提问":"本轮权限 · 默认只读，修改前先确认";
        access.setToolTipText(accessTip);access.getAccessibleContext().setAccessibleName(accessTip);
        steerStop.setVisible(agent);steerStop.setEnabled(!ui.cancelled);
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
        browse.setEnabled(!picker.visible&&!flow.visible);
        follow.on(ui.follow.isSelected());
        follow.setVisible(ui.busy&&!models.loading&&!firstRun.working||ui.back.isEnabled());
        back.setVisible(ui.presence.canGoBack());history.setVisible(!toolLog.isEmpty()||ui.memory.last()!=null||!ui.presence.history.isEmpty()||ui.agent!=null&&!ui.agent.ledger.isEmpty());
        undo.setToolTipText(flow.hasChanges()?"还原本次任务中无冲突的修改":"还原上次写入");
        conflict.setVisible(ui.singleConflict!=null&&!ui.busy&&!flow.visible);
        undo.setVisible(ui.undo.isEnabled()&&!flow.visible&&!connecting);decide.setVisible(pending);
        var report=ui.task==null?null:ui.task.report;
        delivery.setVisible(report!=null&&(!report.items.isEmpty()||!ui.task.changes.isEmpty()||report.attempts>0)
            &&!library.showing()&&!flow.visible&&!picker.visible&&!pending&&!connecting&&!conflict.isVisible()&&!reopenFiles.isVisible());
        boolean newCount=routeCount!=ui.trail.size();
        if(newCount){routeCount=ui.trail.size();trailBtn.setText("来源 "+routeCount);trailBtn.setVisible(routeCount>0);reads.setVisible(false);}
        boolean listed=pro()&&!ui.busy&&library.displaysResult(ui.task)&&!ui.task.reads.isEmpty()&&!reads.isVisible();
        trailBtn.setVisible(routeCount>0&&!pending&&!picker.visible&&!listed);
        compactControls();
        boolean readingHistory=flow.visible&&!flow.reviewing()&&!ui.busy;
        box.setVisible(!readingHistory);
        boolean bare=picker.visible&&picker.chosen.isEmpty();
        send.setEnabled(flow.reviewing()?!flow.scope.checking&&(!compose||!flow.deck.checked.isEmpty()):picker.visible?!picker.working&&(!bare||!ProjectFiles.review(picker.request)):!ui.cancelled||!ui.busy);
        if(proposal!=null)send.setEnabled(false);
        if(connecting)send.setEnabled(!handingOff&&!ui.cancelled);
        // The introduction already has a cancel action. Keep the composer and its draft in place.
        send.setVisible(!firstRun.working);
        boolean isStop=ui.busy&&!agent;
        if(send.danger!=isStop){
            send.danger=isStop;send.glyph=isStop?"stop":"send";send.repaint();
        }
        String help=agent?"补充到当前任务 · Esc 停止":whole?"发送目标并允许工程源码读写":flow.reviewing()?(compose?"仅改写勾选的代码段":"只讨论当前功能与勾选的代码"):bare?"只发送问题，不附带源码":picker.visible||attached?"只发送勾选的文件供本轮核对":ui.busy?"停止任务":compose?"发送并直接改写选区":"发送问题";
        send.setToolTipText(help);send.getAccessibleContext().setAccessibleName(help);
        String state=ui.state.getText();
        scene(state,agent,pending);
        if(agent&&!pending&&!ui.cancelled&&(state.startsWith("读取 · ")||state.startsWith("正在写入 · ")||
                state.startsWith("已写入 ")||state.startsWith("执行计划")||state.startsWith("准备 · ")||
                state.startsWith("工程文件")||state.startsWith("文字匹配")))
            state=ui.follow.isSelected()?"跟随中":"自由浏览";
        if(proposal!=null)state="等待确认 · 未发送";
        if(whole&&!ui.busy&&ui.epoch==0&&state.startsWith("Codex"))state="可查找和改写工程源码";
        if(ui.epoch==0&&state.startsWith("Codex"))state=ui.session.id()==null?"尚未绑定会话":"工程会话已保存";
        if(compose&&!flow.visible&&!ui.busy&&!state.contains("未发送")&&(state.contains("会话")||state.equals("已答复")||state.contains("已写入")))
            state=selection.isBlank()?"请选择要改写的代码":"发送后直接写入选区";
        if(flow.reviewing()&&!flow.scope.checking&&state.equals("核对范围后发送")&&compose)
            state="发送后按计划写入";
        boolean redundant=!ui.busy&&!connecting&&!pending&&!recovery.isVisible()&&
            !compose&&!whole&&!picker.visible&&!flow.visible&&
            (state.equals("尚未绑定会话")||state.equals("工程会话已保存")||state.equals("已答复")||
                state.equals("已读取模型列表")||pro()&&library.showing()&&library.displaysResult(ui.task)&&state.equals(ui.task.verification));
        if(compactStart&&(state.equals("尚未绑定会话")||state.equals("已读取模型列表")||models.loading&&models.popup!=null&&models.popup.isVisible()
            &&state.equals("正在读取模型列表")))redundant=true;
        if(firstRun.working)redundant=true;
        hint.setVisible(!redundant);
        boolean actions=reopenFiles.isVisible()||delivery.isVisible()||decide.isVisible()||conflict.isVisible()||
            undo.isVisible()||trailBtn.isVisible();
        hint.getParent().setVisible((proposal==null||recovery.isVisible())&&(!redundant||actions));
        boolean warning=state.contains("失败")||state.contains("冲突")||state.contains("重叠")||state.contains("需检查")||state.contains("占用");
        Color color=warning?coral:pending||compose||state.contains("停止")||state.contains("过期")||state.contains("跳过")||state.contains("未运行")||state.contains("待核验")?amber:ui.busy?tint:muted;
        if(!hint.getText().equals(state)||!hint.getForeground().equals(color)){
            hint.setIcon(new Iconic("dot",color==muted&&ui.session.id()!=null?mint:color,13));
            hint.setText(state);hint.setForeground(color);hint.setToolTipText(state);
        }
    }
    // The map header tracks Codex even while the user is reading another tab.
    private void scene(String state,boolean agent,boolean pending){
        String name=ui.project.getName(),phase="",location="";
        if(ui.busy&&!ui.cancelled&&!connecting){
            if(pending)phase="待答复";
            else if(agent&&ui.agent.conflict)phase="冲突";
            else if(agent&&ui.agent.current!=null)phase="写入"+(ui.agent.commits>0?" · 第 "+(ui.agent.commits+1)+" 段":"");
            else if(agent&&ui.agent.preparing!=null)phase="准备";
            else if(state.startsWith("读取 · "))phase="读取";
            else if(!agent&&ui.writing&&ui.edit!=null)phase=ui.edit.updates()>0?"写入":"准备";
            else if(agent&&state.startsWith("执行计划"))phase="计划";
            else if(agent&&ui.agent.commits>0)phase="已写入 "+ui.agent.commits+" 段";
            if(agent&&(ui.agent.current!=null||ui.agent.preparing!=null||ui.agent.conflict))location=ui.agent.currentFile;
            else if(!ui.trail.isEmpty())location=ui.trail.lastElement().path();
            else if(ui.anchor!=null)location=ui.anchor.file().getName();
        }
        atlas.activity(phase);
        library.sync();
        if(!phase.isEmpty()){
            String file=location.substring(location.lastIndexOf('/')+1);
            name=phase+(file.isEmpty()?"":"  "+file);
        }
        String visible=fit(topic.getFontMetrics(topic.getFont()),name,getWidth()-s(188));
        if(!topic.getText().equals(visible))topic.setText(visible);
        topic.setVisible(!phase.isEmpty()&&getWidth()>=s(245)&&!(map.isVisible()&&atlas.workOnMap()));
        topic.setForeground(phase.equals("冲突")?coral:pending?amber:phase.isEmpty()?sub:tint);
        topic.setToolTipText(location.isEmpty()?name:phase+"  "+location);
    }
    void release(){models.close();chats.close();timer.stop();if(replayWindow!=null)replayWindow.dispose();flow.dispose();picker.dismiss();Disposer.dispose(atlas);}
    static final class Exchange extends JPanel {
        final JTextArea question,reply;
        Exchange(JTextArea question,JTextArea reply){
            super(new BorderLayout(0,s(10)));setOpaque(false);
            this.question=question;this.reply=reply;
            var wrap=clear(new BorderLayout());
            var bubble=new Round(8,Ink.bubble,null,new BorderLayout());
            bubble.setBorder(pad(8,11,8,11));bubble.add(question);
            question.setFont(font(13,false));
            wrap.add(bubble);wrap.setBorder(pad(7,24,0,0));
            add(wrap,BorderLayout.NORTH);add(reply);
        }
        void measure(int width){
            question.setSize(Math.max(s(80),width-s(46)),Short.MAX_VALUE);
            reply.setSize(width,Short.MAX_VALUE);
        }
    }
    class ThreadColumn extends JPanel implements Scrollable {
        ThreadColumn(){super(new BorderLayout());setOpaque(false);}
        public Dimension getPreferredScrollableViewportSize(){return new Dimension(s(140),s(120));}
        public int getScrollableUnitIncrement(Rectangle r,int o,int dir){return s(20);}
        public int getScrollableBlockIncrement(Rectangle r,int o,int dir){return Math.max(s(40),r.height-s(30));}
        public boolean getScrollableTracksViewportWidth(){return true;}
        public boolean getScrollableTracksViewportHeight(){return false;}
        @Override public Dimension getPreferredSize(){
            if(exchange!=null&&exchange.getParent()==this){
                int w=Math.max(s(100),feed.getViewport().getExtentSize().width-s(30));
                exchange.measure(w);
                chats.measureHistory(w);
            }
            return super.getPreferredSize();
        }
    }
}
