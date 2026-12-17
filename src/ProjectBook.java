package habitat;

import javax.swing.*;
import javax.swing.event.*;
import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import static habitat.Ink.*;
import static habitat.AtlasData.*;

/** Read-only navigation uses existing, independent sources. Only explicit actions change a record. */
final class ProjectBook extends JPanel {
    private static final String[] TABS={"工程设计","开发任务","代码讨论"};
    final Workbench desk;
    final Atlas atlas;
    final Column column=new Column();
    final JScrollPane scroll=Ink.scroll(column);
    final Key[] tabs=new Key[3];
    final JTextField query=new JTextField(){
        @Override protected void paintComponent(Graphics raw){
            super.paintComponent(raw);
            if(page==null||!getText().isEmpty())return;
            var g=pen(raw);
            try{
                g.setFont(font(12,false));g.setColor(muted);
                String hint=switch(page.tab){
                    case 0->"功能、文件或设计决策";
                    case 1->"目标、状态或文件";
                    default->"问题、答复或文件";
                };
                var fm=g.getFontMetrics();
                g.drawString(fit(fm,hint,getWidth()-s(7)),s(5),(getHeight()+fm.getAscent()-fm.getDescent())/2);
            }finally{g.dispose();}
        }
    };
    final JLabel heading=label("",13,text,true),foot=label("",11,muted,false);
    final JPanel filter=clear(new BorderLayout()),categories=clear(new BorderLayout());
    final Key back=key("undo","返回上一级",this::back);
    final Key returnSource;
    final Key leave=key("close","返回对话",this::close);
    final Deque<Page> history=new ArrayDeque<>();
    record Page(int tab,Object item,boolean code,String query,int y){}
    private Page page;
    private TaskMemory.Task expandedReport;
    boolean displaysResult(TaskMemory.Task task){
        return task!=null&&task.report!=null&&page!=null&&page.item==task;
    }
    private boolean loading;
    private volatile int generation;
    private List<ProjectNotes.Note> notes;
    private String stamp="";
    private final List<Runnable> live=new ArrayList<>();

    ProjectBook(Workbench desk){
        super(new BorderLayout());this.desk=desk;atlas=desk.atlas;
        returnSource=key("target","返回上一个源码位置",()->desk.back.doClick(0));
        setBackground(paper);
        var head=clear(new BorderLayout());
        var title=clear(new BorderLayout(s(4),0));
        title.setBorder(pad(5,6,4,6));
        title.add(back,BorderLayout.WEST);title.add(heading);
        var actions=row();actions.add(returnSource);actions.add(leave);
        title.add(actions,BorderLayout.EAST);
        head.add(title,BorderLayout.NORTH);
        var switcher=clear(new GridLayout(1,3,s(1),0));
        switcher.setBorder(BorderFactory.createMatteBorder(0,0,s(1),0,line));
        for(int i=0;i<tabs.length;i++){
            int index=i;
            tabs[i]=new Key(TABS[i],null,TABS[i],31,()->root(index)){
                @Override protected void paintComponent(Graphics raw){
                    super.paintComponent(raw);
                    if(!on)return;
                    var g=pen(raw);g.setColor(tint);
                    int width=Math.min(getWidth()-s(6),getFontMetrics(getFont()).stringWidth(getText())+s(12));
                    g.fillRoundRect((getWidth()-width)/2,getHeight()-s(2),width,s(2),s(2),s(2));
                    g.dispose();
                }
            };
            tabs[i].quiet=true;switcher.add(tabs[i]);
        }
        categories.setBorder(pad(0,10,4,10));categories.add(switcher);
        head.add(categories);add(head,BorderLayout.NORTH);
        var search=new Round(9,field,line,new BorderLayout(s(4),0));
        search.setBorder(pad(2,8,2,3));
        search.add(new JLabel(new Iconic("search",muted,15)),BorderLayout.WEST);
        query.setOpaque(false);query.setBorder(pad(1,2,1,1));query.setFont(font(13,false));
        query.setForeground(text);query.getAccessibleContext().setAccessibleName("搜索当前分类");
        query.getDocument().addDocumentListener(new DocumentListener(){
            public void changedUpdate(DocumentEvent e){}
            public void insertUpdate(DocumentEvent e){find();}
            public void removeUpdate(DocumentEvent e){find();}
        });
        search.add(query);search.add(key("close","清空搜索",()->query.setText("")),BorderLayout.EAST);
        filter.setBorder(pad(5,10,4,10));filter.add(search);head.add(filter,BorderLayout.SOUTH);
        add(scroll);foot.setBorder(pad(5,14,6,10));add(foot,BorderLayout.SOUTH);
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke("ESCAPE"),"back");
        getActionMap().put("back",new AbstractAction(){public void actionPerformed(ActionEvent e){back();}});
    }

    boolean showing(){return page!=null;}
    void open(){
        if(showing()||desk.flow.visible||desk.picker.visible||desk.ui.disposed)return;
        desk.remove(desk.feed);desk.top.setVisible(false);desk.add(this,BorderLayout.CENTER);
        root(0);desk.revalidate();desk.repaint();query.requestFocusInWindow();
    }
    void close(){
        if(!showing())return;
        generation++;page=null;expandedReport=null;history.clear();live.clear();notes=null;
        column.removeAll();desk.remove(this);desk.top.setVisible(true);desk.add(desk.feed,BorderLayout.CENTER);
        desk.syncHeader();desk.layoutMap();desk.revalidate();desk.repaint();
    }
    private void root(int tab){
        history.clear();showPage(new Page(tab,null,false,"",0));
    }
    void receipt(TaskMemory.Task task){
        if(task==null||task.report==null)return;
        if(!showing())open();
        if(showing()){root(1);push(1,task,false);}
    }
    void explore(Node node){
        if(!atlas.data.nodes.contains(node))return;
        if(!showing())open();
        if(!showing())return;
        atlas.chosen=node;atlas.refresh();push(0,node,false);
    }
    private void push(int tab,Object item,boolean code){
        history.push(new Page(page.tab,page.item,page.code,query.getText(),scroll.getVerticalScrollBar().getValue()));
        if(history.size()>48)history.removeLast();
        showPage(new Page(tab,item,code,"",0));
    }
    void back(){
        if(history.isEmpty())close();
        else showPage(history.pop());
    }
    private void showPage(Page next){
        page=next;loading=true;
        try{query.setText(page.query);}finally{loading=false;}
        if(page.item instanceof Node node&&atlas.data.nodes.contains(node)){atlas.chosen=node;atlas.refresh();}
        render(next.y);
    }
    private void find(){
        if(!loading&&showing()&&page.item==null)render(0);
    }
    void changed(){
        if(showing())render(scroll.getVerticalScrollBar().getValue());
    }
    void sync(){
        if(!showing())return;
        if(notes!=desk.ui.notes.book.all()||!stamp.equals(currentStamp()))changed();
        for(var update:live)update.run();
        String id=desk.ui.session.id();
        returnSource.setVisible(desk.ui.presence.canGoBack());
        String status=atlas.message;
        if(!atlas.saveProblem.isEmpty())status=atlas.saveProblem;
        else if(status.startsWith("已定位")||status.startsWith("工程图")||
                status.startsWith("已保存")||status.startsWith("本机工程图")||status.startsWith("本地推测")||status.startsWith("已恢复")){
            status=page.tab==0?(atlas.data.original==null?"本机工程图":"工程图"):"仅本机";
            if(Session.validId(id))status+="    ·    Codex #"+id.substring(id.length()-8);
            else if(page.tab==0&&atlas.data.original!=null)status+="    ·    .habitat/atlas.json";
        }
        foot.setText(status);foot.setToolTipText(status);
        foot.setForeground(status.startsWith("未保存")||status.contains("重新关联")?coral:muted);
    }
    private String currentStamp(){
        var last=atlas.history.last();
        var turns=desk.chats.log.turns;
        var r=page!=null&&page.item instanceof TaskMemory.Task viewed?viewed.report:last==null?null:last.report;
        String evidence=r==null?"":r.phase()+"/"+r.attempts+"/"+r.items.size()+"/"+r.syntax+"/"+(last==null?0:last.changes.size());
        return evidence+"/"+(last==null?"":last.label())+"/"+atlas.history.entries.size()+"/"+turns.size()+"/"+
            (turns.isEmpty()?0:System.identityHashCode(turns.getLast()))+"/"+desk.ui.busy;
    }
    private void render(int y){
        int now=++generation;
        stamp=currentStamp();notes=desk.ui.notes.book.all();
        column.removeAll();live.clear();
        for(int i=0;i<3;i++)tabs[i].on(page.tab==i);
        back.setVisible(!history.isEmpty());filter.setVisible(page.item==null);
        categories.setVisible(page.item==null);
        if(page.item==null){
            heading.setText(desk.ui.project.getName()+"   /   工程簿");
            var needle=query.getText().strip().toLowerCase(Locale.ROOT);
            index(needle);
        }else if(page.item instanceof Node node){
            heading.setText(page.code?"实现与测试":desk.pro()?"架构与依赖":"功能流程");
            if(!atlas.data.nodes.contains(node))paragraph("节点已移除",muted);
            else if(page.code)implementation(node);
            else flow(node);
        }else if(page.item instanceof TaskMemory.Task task){
            heading.setText(task.report==null?"任务详情":"成果与验收");task(task);
        }else if(page.item instanceof Locations loc){
            heading.setText(loc.title);
            for(var link:loc.links.entrySet())source(link.getKey(),link.getValue());
        }else if(page.item instanceof Conversations.Turn turn){
            heading.setText("讨论记录");discussion(turn);
        }
        column.revalidate();revalidate();repaint();
        SwingUtilities.invokeLater(()->{
            if(now!=generation)return;
            scroll.getVerticalScrollBar().setValue(y);
            if(!filter.isVisible()&&isFocusOwner())back.requestFocusInWindow();
        });
    }

    private static boolean has(String value,String q){return value.toLowerCase(Locale.ROOT).contains(q);}
    private void index(String q){
        int count=0;
        if(page.tab==0){
            if(!atlas.ready){paragraph(atlas.message,muted);return;}
            section("功能全景",()->{close();atlas.expand();},"打开画布");
            for(var node:atlas.data.nodes){
                if(!q.isBlank()&&!has(node.title,q)&&!has(node.description,q)&&!has(node.workflow(),q)&&!has(node.origin(),q)
                    &&node.decisions().stream().noneMatch(d->has(d,q))&&node.anchors.stream().noneMatch(a->has(a.caption(),q)))continue;
                count++;
                String label=node.origin()+(node.anchors.isEmpty()?"":"    ·    "+node.anchors.size()+" 处关联");
                nodeRow(node,label);
            }
        }else if(page.tab==1){
            section("最近任务",this::plan,"新建任务");
            for(var task:atlas.history.entries){
                if(!task.development())continue;
                var targets=positions(task);
                if(!q.isBlank()&&!has(task.label(),q)&&!has(task.feature,q)&&!has(task.verification,q)
                    &&(task.report==null||task.report.items.stream().noneMatch(i->has(i.goal().behavior(),q)||has(i.goal().test(),q)))
                    &&task.decisions.stream().noneMatch(d->has(d,q))&&targets.stream().noneMatch(a->has(a.caption(),q)))continue;
                count++;
                String label=TaskMemory.phaseLabel(task.phase)+(task.target==null?"":"    ·    "+place(task.target));
                item(task.title,label,phaseColor(task.phase),()->push(1,task,false));
            }
        }else{
            section("代码讨论记录");
            for(var turn:desk.chats.log.turns.reversed()){
                if(turn.at()==null||(!q.isEmpty()&&!has(turn.question(),q)&&!has(turn.reply(),q)&&!has(turn.at().caption(),q)))continue;
                count++;
                item(turn.question(),place(turn.at()),blue,()->push(2,turn,false));
            }
        }
        if(count==0)paragraph(!q.isEmpty()?"无匹配记录":switch(page.tab){
            case 0->"暂无功能节点，可在工程图中添加。";
            case 1->"暂无任务。新建任务后可手动发送。";
            default->"暂无代码讨论记录。";
        },muted);
    }
    private Color phaseColor(String state){
        return switch(state){
            case "验收通过","已讨论"->tint;
            case "运行失败","有冲突","需检查"->coral;
            case "部分验证","待核验","已叫停","结果过期"->amber;
            default->muted;
        };
    }
    private void nodeRow(Node node,String detail){
        var button=item(node.title,detail,node.state==0||detail.contains("推测")?amber:tint,()->explore(node));
        live.add(()->{
            String phase=atlas.live(node);
            button.detail(phase.isEmpty()?detail:"Codex  ·  "+phase+"     "+detail);
        });
    }
    private void flow(Node node){
        title(node.title);
        var badge=label(node.origin(),12,node.state==0?amber:muted,false);
        badge.setBorder(pad(0,7,3,7));column.add(badge);
        live.add(()->badge.setText(node.origin()+(atlas.live(node).isEmpty()?"":"     ·     Codex  "+atlas.live(node))));
        if(!node.description.isBlank())paragraph(node.description,sub);
        var relations=atlas.data.relations(node);
        if(desk.pro()){
            sources(node);dependencies(node,relations);decisions(node);workflow(node);
        }else{
            workflow(node);sources(node);decisions(node);dependencies(node,relations);
        }
        var related=atlas.history.forNode(node);
        if(related!=null){
            section("相关任务");
            item(related.title,atlas.history.stage(node,related),blue,()->push(1,related,false));
        }
    }
    private void workflow(Node node){
        var guides=desk.ui.notes.book.all().stream().filter(n->!n.logic().isEmpty()&&node.anchors.stream()
            .anyMatch(a->!a.digest().isEmpty()&&a.path().equals(n.anchor().path())&&a.first()==n.anchor().first()
                &&a.last()==n.anchor().last()&&a.digest().equals(n.anchor().digest()))).toList();
        if(!node.note)section(node.workflow().isEmpty()&&!guides.isEmpty()?"功能流程":"设计流程",()->editFlow(node),
            node.workflow().isEmpty()?"添加流程":"编辑");
        if(!node.workflow().isEmpty())paragraph(node.workflow(),text);
        else if(!guides.isEmpty()){
            for(var note:guides){
                if(guides.size()>1)paragraph(place(note.anchor()),muted);
                paragraph(String.join("\n",note.logic()),text);
            }
        }
    }
    private void sources(Node node){
        int tests=(int)node.anchors.stream().filter(a->testPath(a.path())).count();
        if(!node.anchors.isEmpty()){
            item("实现与测试",(node.anchors.size()-tests)+" 处源码    ·    "+tests+" 处测试",tint,()->push(0,node,true)).on(true);
        }else if(!node.note)paragraph("尚未关联源码",muted);
    }
    private void decisions(Node node){
        if(!node.note){
            section("设计决策",()->recordDecision(node),"记录决策");
            if(node.decisions().isEmpty())paragraph("暂无设计决策",muted);
            else for(String decision:node.decisions().reversed())paragraph(decision,text);
        }
    }
    private void dependencies(Node node,List<Relation> relations){
        var affected=atlas.data.impact(node);
        for(boolean outgoing:new boolean[]{false,true}){
            var peers=relations.stream().filter(r->r.outgoing()==outgoing&&
                (r.edge().inferred()||!r.edge().relation().equals(outgoing?"data":"call"))).toList();
            if(peers.isEmpty())continue;
            section(outgoing?"依赖与关联":"上游关系");
            for(var r:peers)nodeRow(r.peer(),r.label());
        }
        if(!affected.isEmpty()){
            section(desk.pro()?"影响范围  ·  已确认关系":"潜在影响范围");
            for(var hit:affected){
                var causes=relations.stream().filter(r->r.peer()==hit.node()&&!r.edge().inferred()&&
                    r.edge().relation().equals(r.outgoing()?"data":"call")).map(Relation::label).toList();
                nodeRow(hit.node(),causes.isEmpty()?"经由 "+hit.via().title:String.join("  /  ",causes));
            }
        }
    }
    private void editFlow(Node node){
        String prior=node.workflow();
        var input=new JTextArea(prior,6,25);input.setLineWrap(true);input.setWrapStyleWord(true);
        var dialog=new Object[]{"输入关键步骤，使用箭头或换行分隔。",new JScrollPane(input),
            "保存完整工程图。留空时使用已保存的代码说明步骤。"};
        if(JOptionPane.showConfirmDialog(this,dialog,"设计流程",JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE)
            !=JOptionPane.OK_OPTION||page==null||page.item!=node||atlas.dead||prior.equals(input.getText().strip()))return;
        try{
            if(!prior.equals(node.workflow()))throw new java.io.IOException("流程已变化，请重新查看");
            atlas.data.workflow(node,input.getText());atlas.persist();
        }catch(java.io.IOException ex){atlas.status(ex.getMessage());}
        sync();
    }
    private void recordDecision(Node node){
        var input=new JTextArea(4,24);input.setLineWrap(true);input.setWrapStyleWord(true);
        var dialog=new Object[]{"确认「"+node.title+"」的设计方案与决策依据",new JScrollPane(input),
            "完整工程图将保存至 .habitat/atlas.json，协作者可见。"};
        if(JOptionPane.showConfirmDialog(this,dialog,"记录设计决策",JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE)==JOptionPane.OK_OPTION)
            record(node,input.getText());
    }
    void record(Node node,String text){
        if(atlas.dead||!atlas.ready||page==null||page.item!=node)return;
        try{atlas.data.decide(node,text);atlas.persist();}
        catch(java.io.IOException ex){atlas.status(ex.getMessage());}
        sync();
    }
    private void implementation(Node node){
        title(node.title);
        var anchors=List.copyOf(node.anchors);
        for(boolean test:new boolean[]{false,true}){
            var group=anchors.stream().filter(a->testPath(a.path())==test).toList();
            if(group.isEmpty())continue;
            section(test?"测试  ·  按路径归类":"实现");
            for(var original:group){
                var link=atlas.effective(original);
                var row=source(link,original.label());
                int ticket=generation;
                atlas.check(link,()->generation==ticket,proof->{
                    row.color=proof.matched()?muted:amber;row.detail(proof.label());
                    if(proof.matched())live.add(()->{
                        if(!proof.fresh().getAsBoolean()){
                            row.color=amber;row.detail("源码已变化 · 点击复核");
                        }
                    });
                });
            }
        }
        if(anchors.isEmpty())paragraph("尚未关联源码",muted);
    }
    private static String place(Anchor a){
        return a.path().substring(a.path().lastIndexOf('/')+1)+"  L"+a.first()+(a.first()==a.last()?"":"–"+a.last());
    }
    private Row source(Anchor a,String purpose){
        String name=purpose.isBlank()?a.path():purpose;
        var row=item(name,place(a),blue,()->{
            atlas.status("正在核对源码位置…");
            atlas.readOnly(a);
        });
        row.setToolTipText(" "+a.caption());return row;
    }
    private void plan(){
        if(desk.ui.busy){Toolkit.getDefaultToolkit().beep();return;}
        String goal=JOptionPane.showInputDialog(this,"输入开发目标，最多 46 字。仅保存在本机。","新建任务",JOptionPane.PLAIN_MESSAGE);
        if(goal==null||desk.ui.busy)return;
        var task=atlas.history.plan(goal);
        if(task==null){JOptionPane.showMessageDialog(this,"目标须为 1 至 46 字的单行文本。");return;}
        desk.ui.checkpoint();push(1,task,false);
    }
    static List<Anchor> positions(TaskMemory.Task task){
        var targets=new LinkedHashSet<Anchor>();
        if(task.target!=null)targets.add(task.target);
        targets.addAll(task.changes);
        for(var part:task.ordered())targets.add(part.position);
        return List.copyOf(targets);
    }
    record Locations(String title,Map<Anchor,String> links){}
    private void locations(String title,Map<Anchor,String> links){
        if(links.isEmpty())return;
        int n=links.size();
        var first=links.keySet().iterator().next();
        item(title,n==1?place(first):n+" 处代码",blue,()->{
            if(n==1)atlas.readOnly(first);
            else push(1,new Locations(title,links),false);
        });
    }
    private void delivery(TaskMemory.Task task){
        var r=task.report;
        boolean old=r.previous||r.stale||!r.issue.isBlank();
        var tests=new LinkedHashMap<Anchor,String>();
        var implementations=new LinkedHashMap<Anchor,String>();
        var touched=new HashSet<String>();
        var regions=new HashSet<String>();
        for(var a:task.changes.reversed()){
            touched.add(a.path());
            if(!regions.add(a.path()+"#"+a.first()+"-"+a.last()))continue;
            implementations.put(a,a.label().isBlank()?a.path():a.label());
        }
        var phase=Set.of("已叫停","有冲突","已还原","需检查").contains(task.phase)?task.phase:r.phase();
        String change=touched.isEmpty()?"":"写入 "+touched.size()+" 个文件";
        boolean hasDetails=desk.pro()&&!r.items.isEmpty();
        boolean details=desk.pro()&&(!hasDetails||expandedReport==task);
        boolean counted=!old&&!r.running&&r.exit!=null&&r.complete;
        boolean condensed=hasDetails&&!details&&counted;
        if(hasDetails){
            String progress=counted?"    "+r.verified()+" / "+r.items.size():"";
            var summary=clear(new BorderLayout());
            var state=label(TaskMemory.phaseLabel(phase)+progress,13,phaseColor(phase),true);
            state.setToolTipText(r.summary()+(change.isEmpty()?"":" · "+change));
            var toggle=new Key(details?"收起":"详情",details?"fold":"right",
                "查看完整目标、用例与本轮记录",27,()->{
                    expandedReport=details?null:task;
                    render(0);
                });
            summary.setBorder(pad(2,7,3,1));summary.add(state);summary.add(toggle,BorderLayout.EAST);
            column.add(summary);
            if(details&&!change.isEmpty())paragraph(change,muted);
        }else prose(TaskMemory.phaseLabel(phase)+(change.isEmpty()?"":"  ·  "+change),13,phaseColor(phase),true);
        // The run can contain tests outside the requested goals. Keep their failures and gaps visible.
        boolean otherSkipped=r.skipped>r.items.stream().filter(i->"已跳过".equals(i.result())).count();
        boolean blocked=r.failure()||r.unfinished>0||otherSkipped||!r.accepted()&&r.verified()==r.items.size();
        if(!condensed||blocked)paragraph(r.summary(),sub);
        if(details)runInfo(r);
        if(!desk.pro()&&!old&&r.exit!=null&&!r.accepted()&&!r.items.isEmpty()){
            var left=r.items.size()-r.verified();
            if(left>0)paragraph("尚有 "+left+" 项目标待确认。",muted);
        }
        if(!r.items.isEmpty()){
            if(!desk.pro())section(old?"历史验收目标":"验收目标"+(r.exit==null?"":"    "+r.verified()+" / "+r.items.size()));
            for(var i:r.items){
                var state=i.result();
                if(i.source()!=null)tests.put(i.source(),i.goal().test());
                if(condensed&&"通过".equals(state))continue;
                Color ink=old?muted:outcome(state);
                var line=new Criterion(state,i.goal().behavior(),ink);
                line.getAccessibleContext().setAccessibleName(state+" "+i.goal().behavior());
                line.setToolTipText(i.goal().test().isBlank()?"未绑定用例":" "+i.goal().test());
                column.add(line);
                if(details){
                    String id=i.goal().test();
                    var method=Workbench.area();method.setForeground(muted);
                    method.setText(id.isBlank()?"未绑定用例":id);
                    method.setFont(new Font(Font.MONOSPACED,Font.PLAIN,s(11)));
                    method.setBorder(pad(0,7,5,6));column.add(method);
                }
            }
        }
        if(!desk.pro())section("返回工程");
        locations("查看实现",implementations);
        locations("查看测试",tests);
        if(!old&&r.failure()){
            item(desk.pro()?"排查失败用例":"排查失败原因","仅填入草稿",amber,()->{
                if(!desk.ui.busy)desk.discuss(desk.ui.session.experience.draft(task,true));
            }).setEnabled(!desk.ui.busy);
        }
        item("继续讨论","填入草稿，手动发送",tint,()->{
            if(!desk.ui.busy)desk.discuss(desk.ui.session.experience.draft(task,false));
        }).setEnabled(!desk.ui.busy);
        if(!desk.pro())runInfo(r);
        var unlinked=r.items.stream().filter(i->i.source()==null&&!i.goal().test().isBlank()).map(i->i.goal().test()).toList();
        if(!desk.pro()&&!unlinked.isEmpty()){section("未定位到源码的用例");paragraph(String.join("\n",unlinked),muted);}
    }
    private void runInfo(Acceptance r){
        if(!r.profile.isBlank()){
            if(!desk.pro())section("验证记录");
            paragraph(r.profile+"  ·  第 "+r.attempts+" 次"+(r.exit==null?"":"  ·  退出码 "+r.exit),sub);
            if(!r.version.isBlank())prose((desk.pro()?"SHA-256  ":"源码版本  ")+r.version.substring(0,Math.min(10,r.version.length())),11,muted,false);
        }
        if(!r.syntax.isBlank()&&!r.stale)paragraph(r.syntax+"  ·  "+r.syntaxFile,muted);
    }
    private static Color outcome(String state){
        return switch(state){
            case "通过"->muted;
            case "失败"->coral;
            case "未验证"->muted;
            default->amber;
        };
    }
    static final class Criterion extends JTextArea {
        final String state;
        final Color ink;
        Criterion(String state,String behavior,Color ink){
            super(behavior);this.state=state;this.ink=ink;
            setEditable(false);setOpaque(false);setLineWrap(true);setWrapStyleWord(true);
            setFont(font(13,false));setForeground(text);
            int left=getFontMetrics(font(12,false)).stringWidth("同名用例")+s(15);
            setBorder(BorderFactory.createEmptyBorder(s(5),left,s(5),s(5)));
        }
        @Override protected void paintComponent(Graphics raw){
            super.paintComponent(raw);
            var g=pen(raw);g.setFont(font(12,false));g.setColor(ink);
            g.drawString(state,s(7),getInsets().top+getFontMetrics(getFont()).getAscent());
            g.dispose();
        }
    }
    private void task(TaskMemory.Task task){
        if(task.report==null)title(task.title);
        else{
            String head=task.title.split("[。！？]",2)[0].strip();
            title(head.isEmpty()?task.title:head);
            ((JTextArea)column.getComponent(column.getComponentCount()-1)).setToolTipText(" "+task.title);
        }
        if(task.report!=null)delivery(task);
        else paragraph(TaskMemory.phaseLabel(task.phase),phaseColor(task.phase));
        if(task.report==null&&!task.verification.isBlank())paragraph(task.verification,sub);
        if(task.phase.equals("待开始")){
            var fill=item("载入草稿","手动发送后开始",tint,()->{
                if(!desk.ui.busy&&desk.ui.question.getText().isBlank()){
                    close();desk.ui.question.setText(task.title);atlas.history.pending=task;
                    desk.ui.question.requestFocusInWindow();
                }
            });
            fill.setEnabled(desk.ui.question.getText().isBlank()&&!desk.ui.busy);
            if(!fill.isEnabled())paragraph("请先结束当前任务并处理现有草稿。",muted);
        }
        var node=atlas.data.find(task.nodeId);
        if(node!=null)nodeRow(node,"工程设计");
        if(!task.decisions.isEmpty()){
            section("历史答复");
            for(String d:task.decisions)paragraph(d,sub);
        }
        var targets=positions(task);
        if(task.report!=null)targets=targets.stream().filter(a->!task.changes.contains(a)).toList();
        if(!targets.isEmpty())section("代码位置");
        for(var a:targets)source(a,a.label());
        if(!task.reads.isEmpty()&&(!desk.pro()||task.report==null||task.report.items.isEmpty()||expandedReport==task)){
            section("已读取的文件");paragraph(String.join("\n",task.reads),muted);
        }
    }
    private void discussion(Conversations.Turn current){
        source(current.at(),"定位源码");
        title(current.question());
        paragraph(current.reply(),text);
        var others=desk.chats.log.topic(current.topic()).stream().filter(t->t!=current&&t.at()!=null).toList();
        if(!others.isEmpty())section("同一话题");
        for(var t:others)item(t.question(),place(t.at()),blue,()->push(2,t,false));
    }

    private void section(String name){section(name,null,null);}
    private void section(String name,Runnable action,String title){
        var bar=clear(new BorderLayout());bar.setBorder(pad(8,7,3,2));
        bar.add(label(name,12,muted,false));
        if(action!=null){
            String icon="打开画布".equals(title)?"expand":"编辑".equals(title)?"branch":"add";
            var key=new Key(title,icon,title,26,action);
            if("新建任务".equals(title))key.setEnabled(!desk.ui.busy);
            bar.add(key,BorderLayout.EAST);
        }
        column.add(bar);
    }
    private void title(String value){prose(value,15,text,true);}
    private void paragraph(String value,Color color){prose(value,13,color,false);}
    private void prose(String value,int size,Color color,boolean bold){
        var area=Workbench.area();area.setFont(font(size,bold));area.setForeground(color);
        area.setBorder(pad(bold?6:2,7,desk.pro()?3:5,7));area.setText(value);area.setCaretPosition(0);
        column.add(area);
    }
    private Row item(String name,String detail,Color color,Runnable click){
        var row=new Row(name.replaceAll("\\s+"," ").strip(),detail,color,click);
        if(desk.pro())row.height=43;
        column.add(row);return row;
    }
    static final class Row extends Key {
        String detail;
        Color color;
        Row(String name,String detail,Color color,Runnable click){
            super("",null," "+name+"  ·  "+detail,51,click);
            this.detail=detail;this.color=color==coral||color==amber?color:muted;
            quiet=true;putClientProperty("html.disable",true);setText(name);setFont(font(13,false));
        }
        void detail(String value){
            if(detail.equals(value))return;
            detail=value;repaint();
        }
        @Override void paintLabel(Graphics2D g,Color ink,int w,int h){
            int start=s(7),room=w-start-s(23);
            g.setFont(getFont());g.setColor(on?tint:text);
            var fm=g.getFontMetrics();
            var minor=font(11,false);
            int occupied=fm.stringWidth(getText())+s(14)+g.getFontMetrics(minor).stringWidth(detail);
            if(height==43&&occupied<=room){
                g.drawString(getText(),start,(h+fm.getAscent()-fm.getDescent())/2);
                g.setFont(minor);fm=g.getFontMetrics();g.setColor(detail.startsWith("Codex")?tint:color);
                g.drawString(detail,start+room-fm.stringWidth(detail),(h+fm.getAscent()-fm.getDescent())/2);
                new Iconic("right",muted,13).paintIcon(this,g,w-s(18),(h-s(13))/2);
                return;
            }
            g.drawString(fit(fm,getText(),room),start,s(height==43?17:21));
            g.setFont(font(11,false));g.setColor(detail.startsWith("Codex")?tint:color);
            g.drawString(fitLocation(g.getFontMetrics(),detail,room),start,s(height==43?33:39));
            new Iconic("right",muted,13).paintIcon(this,g,w-s(18),(h-s(13))/2);
        }
    }
    /** A fixed-width column, allowing arbitrary wrapping without horizontal scroll. */
    static final class Column extends JPanel implements Scrollable {
        Column(){super(null);setOpaque(false);}
        private int sizeRows(boolean place){
            int y=s(2),w=Math.max(s(90),getWidth()-s(20));
            for(var child:getComponents()){
                if(child instanceof JTextArea&&child.getWidth()!=w)child.setSize(w,Short.MAX_VALUE);
                int h=child.getPreferredSize().height;
                if(place)child.setBounds(s(10),y,w,h);
                y+=h+s(2);
            }
            return y+s(10);
        }
        public void doLayout(){sizeRows(true);}
        public Dimension getPreferredSize(){return new Dimension(s(120),sizeRows(false));}
        public Dimension getPreferredScrollableViewportSize(){return getPreferredSize();}
        public boolean getScrollableTracksViewportWidth(){return true;}
        public boolean getScrollableTracksViewportHeight(){return false;}
        public int getScrollableUnitIncrement(Rectangle r,int axis,int direction){return s(20);}
        public int getScrollableBlockIncrement(Rectangle r,int axis,int direction){return r.height;}
    }
}
