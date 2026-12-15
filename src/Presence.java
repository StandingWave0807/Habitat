package habitat;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.editor.*;
import com.intellij.openapi.editor.event.*;
import com.intellij.openapi.editor.ex.EditorEx;
import com.intellij.openapi.editor.markup.*;
import com.intellij.openapi.fileEditor.*;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.util.ui.JBUI;
import java.awt.*;
import java.awt.event.*;
import java.util.List;
import java.util.ArrayList;
import java.util.function.Consumer;
import javax.swing.*;

/** 管理当前工程的编辑器提示。阅读高亮、计划、AI 光标和改动回放各自维护状态，交互与绘制都在 Swing 事件线程上处理。 */
final class Presence implements Disposable {
    private final Project project;
    // detach 让用户接管视图，任务仍可继续。interrupt 请求停止当前任务。
    private final Runnable detach, interrupt;
    private final AWTEventListener wheels;
    private RangeHighlighter range;
    Inlay<?> pointer, note, diagram;
    private Editor reader, planner, highlighted;
    private Inlay<?> reading;
    private int sourceLine;
    private String[] lines;
    String currentExplanation(){return lines==null?"":String.join("\n",lines);}
    private long version, planVersion, rangeVersion;
    private int at, planAt;
    private boolean showing = true, navigating, disposed;
    private VirtualFile expected;
    private Bookmark saved;
    private EditorEx hovered;
    private List<Step> steps = List.of();
    private Consumer<String> discuss;
    private String stage="plan";
    private boolean writing;
    private int hoverRow=-1;
    private final Timer pulse = new Timer(85, e -> animate());

    // 颜色随 IDE 主题切换，尺寸按界面缩放比例换算。
    private static final Color INDIGO=Ink.tint, BLUE=Ink.blue, GREEN=Ink.mint,
        AMBER=Ink.amber, RED=Ink.coral, MUTED=Ink.muted;
    private static int px(int n){return JBUI.scale(n);}
    private static Color fade(Color c,int a){return new Color(c.getRed(),c.getGreen(),c.getBlue(),a);}
    private static boolean alive(Editor ed){return ed!=null&&!ed.isDisposed();}
    private static boolean valid(Inlay<?> i){return i!=null&&i.isValid()&&alive(i.getEditor());}
    private static void remove(Inlay<?> i){if(valid(i))i.dispose();}
    private static int clamp(Editor ed,int n){return Math.max(0,Math.min(ed.getDocument().getTextLength(),n));}
    // 按提示在编辑器中的实际边界判断点击位置，避免点到旁边的源码也触发操作。
    private boolean hit(EditorMouseEvent e,Inlay<?> i){
        if(!valid(i)||e.getEditor()!=i.getEditor())return false;
        var b=i.getBounds();
        if(i==pointer)return e.getInlay()==i||b!=null&&b.contains(e.getMouseEvent().getPoint());
        return b!=null&&Ink.guideBounds(i,b).contains(e.getMouseEvent().getPoint());
    }
    // 把编辑器输入、文档变化和文件切换接到当前工程的跟随逻辑。
    Presence(Project p, Runnable detach, Runnable interrupt) {
        this.project=p; this.detach=detach; this.interrupt=interrupt;
        var events=EditorFactory.getInstance().getEventMulticaster();
        events.addVisibleAreaListener(e->{
            if(reader!=e.getEditor()||!valid(note)||e.getOldRectangle()!=null&&
                    e.getOldRectangle().width==e.getNewRectangle().width)return;
            SwingUtilities.invokeLater(()->{
                if(!disposed&&valid(note)&&note.getWidthInPixels()!=Ink.explanationWidth(note.getEditor()))note.update();
            });
        },this);
        // 点击 AI 光标可叫停，点击计划步骤可讨论，点击正文则退出自动跟随。
        events.addEditorMouseListener(new EditorMouseListener(){
            @Override public void mousePressed(EditorMouseEvent e){
                if(e.getEditor().getProject()!=p||disposed)return;
                if(editReply!=null&&hit(e,note)&&version==e.getEditor().getDocument().getModificationStamp()){
                    e.consume();
                    editReply.run();
                    return;
                }
                if(SwingUtilities.isLeftMouseButton(e.getMouseEvent())){
                    for(var review:List.copyOf(reviews)){
                        if(!hit(e,review.badge))continue;
                        var bounds=Ink.guideBounds(review.badge,review.badge.getBounds());
                        if(bounds==null)continue;
                        int x=e.getMouseEvent().getX()-bounds.x;
                        if(e.getMouseEvent().getY()>=bounds.y+bounds.height-px(14)){
                            e.consume();
                            review.seek(x,bounds.width);
                            return;
                        }
                        if(x<0||x>=px(234))continue;
                        e.consume();
                        review.click(x);
                        return;
                    }
                }
                if(hit(e,pointer)||buildDetail!=null&&valid(pointer)&&hit(e,note)){
                    e.consume();interrupt.run();return;
                }
                if(navigating)return;
                if(hit(e,diagram)){
                    e.consume();
                    int row=rowAt(e);
                    if(row>=0&&discuss!=null){
                        Step step=steps.get(row);
                        int x=e.getMouseEvent().getX()-Ink.guideBounds(diagram,diagram.getBounds()).x;
                        String item=step.text;
                        if(x<px(step.branch?45:27)&&row>0){
                            int prev=row-1;
                            if(step.branch)while(prev>0&&steps.get(prev).branch)prev--;
                            item=steps.get(prev).text+" → "+item;
                        }
                        discuss.accept(item);
                    }
                    return;
                }
                detach.run();
            }
            @Override public void mouseExited(EditorMouseEvent e){if(e.getEditor()==hovered)hover(null,-1);}
        },this);
        // 鼠标经过计划时标出可讨论的步骤，移出后恢复原来的样式。
        events.addEditorMouseMotionListener(new EditorMouseMotionListener(){
            @Override public void mouseMoved(EditorMouseEvent e){
                if(disposed||e.getEditor().getProject()!=p)return;
                int row=rowAt(e);
                hover((row>=0||hit(e,pointer)||buildDetail!=null&&valid(pointer)&&hit(e,note))&&e.getEditor() instanceof EditorEx ex?ex:null,row);
            }
        },this);
        // 仅在用户主动导航时退出跟随。IDE 恢复光标或更新内嵌提示时也会触发选区变化。
        wheels=e->{
            if(disposed||navigating||p.isDisposed()||!(e instanceof InputEvent input))return;
            if(input instanceof KeyEvent k){
                if(k.getID()!=KeyEvent.KEY_PRESSED)return;
                switch(k.getKeyCode()){
                    case KeyEvent.VK_LEFT,KeyEvent.VK_RIGHT,KeyEvent.VK_UP,KeyEvent.VK_DOWN,
                         KeyEvent.VK_HOME,KeyEvent.VK_END,KeyEvent.VK_PAGE_DOWN,KeyEvent.VK_PAGE_UP -> {}
                    case KeyEvent.VK_A -> {if(!k.isControlDown()&&!k.isMetaDown())return;}
                    default -> {return;}
                }
            }else if(!(input instanceof MouseWheelEvent)&&
                    !(input.getID()==MouseEvent.MOUSE_PRESSED&&SwingUtilities.getAncestorOfClass(JScrollBar.class,input.getComponent())!=null))return;
            var ed=FileEditorManager.getInstance(p).getSelectedTextEditor();
            if(alive(ed)&&SwingUtilities.isDescendingFrom(input.getComponent(),ed.getComponent()))detach.run();
        };
        Toolkit.getDefaultToolkit().addAWTEventListener(wheels,AWTEvent.MOUSE_WHEEL_EVENT_MASK|AWTEvent.KEY_EVENT_MASK|AWTEvent.MOUSE_EVENT_MASK);
        events.addSelectionListener(new SelectionListener(){
            @Override public void selectionChanged(SelectionEvent e){
                if(disposed||navigating||e.getEditor().getProject()!=p)return;
                if(EventQueue.getCurrentEvent() instanceof KeyEvent key&&
                    SwingUtilities.isDescendingFrom(key.getComponent(),e.getEditor().getComponent()))detach.run();
            }
        },this);
        // 编辑器关闭时，移除属于它的提示并释放引用。
        EditorFactory.getInstance().addEditorFactoryListener(new EditorFactoryListener(){
            @Override public void editorReleased(EditorFactoryEvent ev){
                var ed=ev.getEditor();
                if(hovered==ed)hover(null,-1);
                if(highlighted==ed)clear();
                if(pointer!=null&&pointer.getEditor()==ed)hidePointer();
                if(reader==ed)forget();
                if(planner==ed)clearPlan();
            }
        },this);
        // 等本次文档修改结束，再核对提示所依赖的版本。
        events.addDocumentListener(new DocumentListener(){
            @Override public void documentChanged(DocumentEvent event){
                var d=event.getDocument();
                if(disposed||!(d==readDoc||d==planDoc||d==rangeDoc))return;
                SwingUtilities.invokeLater(()->invalidate(d));
            }
        },this);
        // 用户切换到预期之外的文件时停止跟随，避免视图又被拉回。
        p.getMessageBus().connect(this).subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER,new FileEditorManagerListener(){
            @Override public void selectionChanged(FileEditorManagerEvent e){
                if(disposed||navigating||p.isDisposed())return;
                var next=e.getNewFile();
                var current=FileEditorManager.getInstance(p).getSelectedEditor();
                if(next==null||current==null||!next.equals(current.getFile()))return;
                if(!next.equals(expected))detach.run();
                expected=next;
            }
        });
    }

    private volatile Document readDoc, planDoc, rangeDoc;
    // 文档变化后清除过期的阅读提示。仍在执行的计划随代码位置移动。
    private void invalidate(Document d){
        if(disposed||project.isDisposed())return;
        long stamp=d.getModificationStamp();
        if(d==rangeDoc&&rangeVersion!=stamp)clear();
        if(d==readDoc&&version!=stamp)forget();
        if(d==planDoc&&planVersion!=stamp){
            if(stage.equals("writing")||stage.equals("plan")){
                if(valid(diagram))planAt=diagram.getOffset();
                planVersion=stamp;
            }else clearPlan();
        }
    }
    // 记录鼠标悬停的编辑器和步骤，让绘制与点击使用同一行。
    private void hover(EditorEx ed,int row){
        if(hovered!=ed){
            if(alive(hovered))hovered.setCustomCursor(this,null);
            if(alive(ed))ed.setCustomCursor(this,Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            hovered=ed;
        }
        if(hoverRow!=row){hoverRow=row;if(valid(diagram))diagram.repaint();}
    }
    private int rowAt(EditorMouseEvent e){
        if(!hit(e,diagram)||diagram.getBounds()==null)return -1;
        int h=rowHeight(e.getEditor());
        int y=e.getMouseEvent().getY()-diagram.getBounds().y-px(7)-h;
        return y>=0&&y/h<steps.size()?y/h:-1;
    }

    // 记住预期打开的文件，区分插件跳转和用户主动切换。
    void trackActiveFile(){
        var selected=FileEditorManager.getInstance(project).getSelectedEditor();
        expected=selected==null?null:selected.getFile();
    }
    Editor open(VirtualFile file) {
        if(disposed||project.isDisposed()||file==null||!file.isValid())return null;
        boolean old=navigating;
        navigating=true;
        expected=file;
        try{
            var manager=FileEditorManager.getInstance(project);
            var editors=manager.openFile(file,false);
            var selected=manager.getSelectedTextEditor();
            if(alive(selected)&&file.equals(FileDocumentManager.getInstance().getFile(selected.getDocument())))return selected;
            for(var fe:editors)if(fe instanceof TextEditor te)return te.getEditor();
            return null;
        }finally{navigating=old;}
    }

    // 跟随 AI 前保存文件、光标、选区和滚动位置，供用户返回原处。
    private record Bookmark(VirtualFile file, List<CaretState> carets, int x, int y){}
    private final java.util.ArrayDeque<Bookmark> trail=new java.util.ArrayDeque<>();
    void bookmark(){
        if(disposed||project.isDisposed())return;
        var ed=FileEditorManager.getInstance(project).getSelectedTextEditor();
        if(!alive(ed))return;
        var file=FileDocumentManager.getInstance().getFile(ed.getDocument());
        if(file==null||!file.isValid())return;
        var area=ed.getScrollingModel().getVisibleArea();
        var next=new Bookmark(file,List.copyOf(ed.getCaretModel().getCaretsAndSelections()),area.x,area.y);
        if(saved!=null&&!saved.equals(next)){
            trail.push(saved);
            if(trail.size()>31)trail.removeLast();
        }
        saved=next;
    }
    boolean canGoBack(){
        while(saved!=null&&!saved.file.isValid())saved=trail.poll();
        return !disposed&&saved!=null&&!project.isDisposed();
    }
    // 原文件仍可用时重新打开，并恢复保存的编辑位置。
    boolean goBack(){
        if(!canGoBack())return false;
        Bookmark dest=saved;
        navigating=true;
        try{
            var ed=open(dest.file);
            if(!alive(ed))return false;
            ed.getCaretModel().setCaretsAndSelections(dest.carets);
            var scroll=ed.getScrollingModel();
            scroll.disableAnimation();
            try{scroll.scroll(dest.x,dest.y);}finally{scroll.enableAnimation();}
            saved=trail.poll();clear();
            var notes=project.getServiceIfCreated(NoteLayer.class);
            if(notes!=null)notes.editorChanged();
            return true;
        }finally{navigating=false;}
    }

    // 将工具返回的行号转换为文档范围，高亮正在阅读的代码并滚动到该处。
    void illuminate(Editor ed,int first,int last){
        illuminate(ed,first,last,true);
    }
    private boolean codexReading;
    void navigateTo(Editor ed,int line){
        illuminate(ed,line,line,false);
    }
    private void illuminate(Editor ed,int first,int last,boolean codex){
        clear();
        codexReading=codex;
        if(disposed||!alive(ed))return;
        var d=ed.getDocument();
        if(first<1||last<first||last>d.getLineCount())return;
        int a=d.getLineStartOffset(first-1),b=d.getLineEndOffset(last-1);
        if(!codex)unfoldAt(ed,a);
        range=ed.getMarkupModel().addRangeHighlighter(a,b,HighlighterLayer.SELECTION-1,
            new TextAttributes(null,Ink.tone(0xE3EDFF,0x293750),null,null,0),
            HighlighterTargetArea.LINES_IN_RANGE);
        range.setErrorStripeTooltip(codex?"Codex · L"+first+"–"+last:"说明 · L"+first);
        highlighted=ed;rangeDoc=d;rangeVersion=d.getModificationStamp();
        sourceLine=a;
        readLabel();
        ed.getScrollingModel().scrollTo(ed.offsetToLogicalPosition(a),ScrollType.CENTER);
    }

    // 在阅读范围旁显示位置提示，方便用户辨认 AI 正在查看的代码。
    private void readLabel(){
        remove(reading);reading=null;
        if(codexReading&&showing&&marked()&&alive(highlighted)&&rangeDoc.getModificationStamp()==rangeVersion)
            reading=highlighted.getInlayModel().addAfterLineEndElement(sourceLine,true,new Paint(Kind.READING));
    }

    // 把计划文本拆成主步骤和条件分支，保留点击步骤时使用的讨论回调。
    private record Step(String text,boolean branch){}
    void plan(Editor ed,int offset,List<String> items,Consumer<String> callback){
        clearPlan();
        if(disposed||!alive(ed)||items==null)return;
        var parsed=new ArrayList<Step>();
        for(String raw:items){
            if(raw==null)continue;
            for(String s:raw.lines().toList()){
                if(s.isBlank())continue;
                boolean branch=!parsed.isEmpty()&&s.matches("^(?:\\s{2,}|\\t|\\s*[├└│↳]|\\s*(?:若|如果|否则|当.+时|命中|未命中)).*");
                String label=s.replaceFirst("^[\\s├└│─↳•]+","").strip();
                if(!label.isBlank())parsed.add(new Step(label,branch));
            }
        }
        if(parsed.isEmpty())return;
        steps=List.copyOf(parsed);planner=ed;planDoc=ed.getDocument();discuss=callback;
        planAt=clamp(ed,offset);planVersion=planDoc.getModificationStamp();stage="plan";
        renderPlan();
    }
    // 根据计划位置和显示开关重新创建编辑器内的步骤列表。
    private void renderPlan(){
        remove(diagram);diagram=null;
        if(showing&&alive(planner)&&!steps.isEmpty()&&planVersion==planDoc.getModificationStamp())
            diagram=planner.getInlayModel().addBlockElement(clamp(planner,planAt),true,true,-50,new Paint(Kind.PLAN));
        animate();
    }
    // 任务阶段变化时刷新计划提示，让文案和颜色反映当前进度。
    void planState(String state){
        stage=state==null?"plan":state;
        if(valid(diagram))diagram.update();
        if(valid(pointer))pointer.update();
        animate();
    }
    void clearPlan(){
        hover(null,-1);remove(diagram);diagram=null;planner=null;planDoc=null;
        discuss=null;steps=List.of();stage="plan";animate();
    }

    // 统一计划行高和字体，使绘制位置与鼠标命中范围一致。
    private static int rowHeight(Editor ed){return Math.max(ed.getLineHeight()+px(3),px(22));}
    private static Font font(){
        Font f=UIManager.getFont("Label.font");
        return f!=null?f:new Font(Font.DIALOG,Font.PLAIN,px(13));
    }
    private enum Kind { CURSOR, NOTE, PLAN, READING }
    // 根据任务阶段分别选择光标和计划栏的提示文字与颜色。
    private String caption(boolean cursor){
        return switch(stage){
            case "waiting" -> "等待回答";
            case "error" -> "遇到问题";
            case "stopped" -> "已暂停";
            case "done" -> "已写入 · 待核验";
            case "unchanged" -> "内容未变";
            case "writing" -> "撰写中";
            default -> cursor?(writing?"撰写中":"思考中"):"预计逻辑";
        };
    }
    private Color tone(boolean cursor){
        return switch(stage){
            case "waiting","stopped" -> AMBER;
            case "error" -> RED;
            case "done" -> GREEN;
            case "writing" -> INDIGO;
            case "unchanged" -> MUTED;
            default -> cursor?(writing?INDIGO:BLUE):MUTED;
        };
    }
    // 通过透明度变化表现工作状态，按需启停重绘计时器。
    private int alpha(){return 100+(int)(70*Math.sin(System.nanoTime()/350000000.0));}
    private void animate(){
        boolean live=!disposed&&(stage.equals("plan")||stage.equals("writing"));
        if(live&&(valid(pointer)||valid(diagram)&&stage.equals("writing"))){
            if(!pulse.isRunning())pulse.start();
            if(valid(pointer))pointer.repaint();
            if(valid(diagram)&&stage.equals("writing"))diagram.repaint();
        }else pulse.stop();
    }
    // 按字体实际宽度裁剪过长的文字，避免提示超出可用区域。
    private static String fit(String text,FontMetrics fm,int w){
        if(fm.stringWidth(text)<=w)return text;
        int end=0,limit=w-fm.stringWidth("…");
        while(end<text.length()){
            int next=text.offsetByCodePoints(end,1);
            if(fm.stringWidth(text.substring(0,next))>limit)break;
            end=next;
        }
        return text.substring(0,end)+"…";
    }
    // 为阅读标记、AI 光标、临时讲解和计划计算尺寸，并绘制到编辑器中。
    private final class Paint implements EditorCustomElementRenderer {
        final Kind kind;
        Paint(Kind kind){this.kind=kind;}
        private Ink.Explanation explanation;
        private Ink.Explanation layout(Inlay in){
            var ed=in.getEditor();
            return new Ink.Explanation(ed.getContentComponent(),calcWidthInPixels(in),ed.getLineHeight(),
                    "",lines==null?new String[0]:lines,6);
        }
        private String cursorText(int line){
            return "Codex   "+caption(true)+"  L"+line;
        }
        public int calcWidthInPixels(Inlay in){
            Editor ed=in.getEditor();
            var fm=ed.getContentComponent().getFontMetrics(font());
            if(kind==Kind.READING)return fm.stringWidth("Codex   读取位置")+px(30);
            // 创建行内标记时，IDE 会在位置稳定之前请求宽度。测量只需要行号占几位。
            if(kind==Kind.CURSOR)return fm.stringWidth(cursorText(ed.getDocument().getLineCount()))+px(45);
            if(kind==Kind.NOTE)return Ink.explanationWidth(ed);
            int max=px(273);
            if(kind==Kind.PLAN)for(Step s:steps)max=Math.max(max,px(84)+fm.stringWidth(s.text));
            int view=ed.getComponent().getWidth();
            return Math.min(max,Math.min(px(630),view>px(160)?view-px(24):px(480)));
        }
        public int calcHeightInPixels(Inlay in){
            if(kind==Kind.NOTE)return (explanation=layout(in)).height();
            int count=kind==Kind.PLAN?steps.size()+1:1;
            return rowHeight(in.getEditor())*count+px(14);
        }
        @Override public void paint(Inlay in,Graphics graphics,Rectangle b,TextAttributes attr){
            if(kind==Kind.PLAN||kind==Kind.NOTE)b=Ink.guideBounds(in,b);
            if(kind==Kind.NOTE){
                if(explanation==null)explanation=layout(in);
                explanation.paint(graphics,b,accent);
                return;
            }
            Graphics2D g=(Graphics2D)graphics.create();
            try{
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                g.setFont(font());
                var fm=g.getFontMetrics();
                int x=b.x,y=b.y,w=Math.min(b.width,in.getWidthInPixels()),h=b.height;
                int base=(fm.getAscent()-fm.getDescent())/2;
                if(kind==Kind.READING){
                    int mid=y+h/2;
                    g.setColor(BLUE);
                    g.drawOval(x+px(9),mid-px(4),px(8),px(8));
                    g.fillOval(x+px(12),mid-px(1),px(2),px(2));
                    g.drawString("Codex   读取位置",x+px(23),mid+base);
                    return;
                }
                if(kind==Kind.CURSOR){
                    Color c=tone(true);
                    if(!in.isValid())return;
                    var doc=in.getEditor().getDocument();
                    int offset=in.getOffset();
                    if(offset<0||offset>doc.getTextLength())return;
                    int mid=y+h/2;
                    g.setColor(c);g.fillRoundRect(x+px(2),y+1,px(2),h-2,px(2),px(2));
                    g.setColor(fade(c,32));g.fillRoundRect(x+px(6),y+1,w-px(8),h-2,px(8),px(8));
                    g.setColor(fade(c,pulse.isRunning()?alpha():170));g.fillOval(x+px(11),mid-px(3),px(6),px(6));
                    g.setColor(c);g.drawString(cursorText(doc.getLineNumber(offset)+1),x+px(23),mid+base);
                    for(int i=0;i<2;i++)g.fillRect(x+w-px(16-i*4),mid-px(4),px(2),px(8));
                    return;
                }
                int step=rowHeight(in.getEditor()),mid=y+px(7)+step/2;
                g.setColor(fade(INDIGO,15));g.fillRoundRect(x+px(3),y+px(3),w-px(6),h-px(6),px(12),px(12));
                var c=tone(false);
                g.setColor(INDIGO);g.drawString("Codex  ·  预计行为",x+px(14),mid+base);
                int label=x+w-px(15)-fm.stringWidth(caption(false));
                if(label>x+px(147)){
                    g.setColor(fade(c,stage.equals("writing")?alpha():150));
                    g.fillOval(label-px(12),mid-px(3),px(6),px(6));
                    g.setColor(c);g.drawString(caption(false),label,mid+base);
                }
                for(int i=0;i<steps.size();i++){
                    var s=steps.get(i);
                    mid+=step;
                    int spine=x+px(19),node=spine+(s.branch?px(22):0);
                    if(hoverRow==i){
                        g.setColor(fade(BLUE,24));g.fillRoundRect(x+px(8),mid-step/2,w-px(16),step,px(7),px(7));
                    }
                    g.setColor(fade(MUTED,135));
                    if(i>0)g.drawLine(spine,mid-step+(steps.get(i-1).branch?0:px(5)),spine,mid-(s.branch?0:px(5)));
                    if(s.branch)g.drawLine(spine,mid,node-px(4),mid);
                    g.setColor(hoverRow==i?BLUE:Ink.semantic(s.text,s.branch?"branch":"logic"));
                    int r=px(s.branch?3:4);
                    g.drawOval(node-r,mid-r,2*r,2*r);
                    g.setColor(hoverRow==i?BLUE:Ink.semantic(s.text,s.branch?"branch":"logic"));
                    g.drawString(fit(s.text,fm,x+w-node-px(32)),node+px(13),mid+base);
                    if(hoverRow==i){g.setColor(BLUE);g.drawString("›",x+w-px(19),mid+base);}
                }
            }finally{g.dispose();}
        }
    }

    // 在写入位置更新 AI 光标，同时跟踪随代码移动的计划和讲解。用户的输入光标保持独立。
    void point(Editor ed,int offset,boolean writing){
        if(disposed||!alive(ed))return;
        this.writing=writing;
        if(writing&&planner==ed){
            planVersion=ed.getDocument().getModificationStamp();
            if(valid(diagram))planAt=diagram.getOffset();
            else if(showing)renderPlan();
        }
        if(writing&&reader==ed&&buildDetail!=null){
            version=ed.getDocument().getModificationStamp();
            if(valid(note))at=note.getOffset();else if(showing)refresh();
        }
        int pos=clamp(ed,offset);
        if(valid(pointer)&&pointer.getEditor()==ed&&pointer.getOffset()==pos)pointer.update();
        else{
            remove(pointer);
            pointer=ed.getInlayModel().addInlineElement(pos,true,new Paint(Kind.CURSOR));
        }
        animate();
    }
    // IDEA 可将短方法折成一行，连同当中的写入目标和叫停按钮一起藏住。
    // 只在明确跟随或点击跳转时展开目标所在的折叠区，不触碰其他折叠。
    static void unfoldAt(Editor editor,int offset){
        var folding=editor.getFoldingModel();
        if(!folding.isOffsetCollapsed(offset))return;
        folding.runBatchFoldingOperation(()->{
            for(var region:folding.getAllFoldRegions())
                if(region.isValid()&&!region.isExpanded()&&region.getStartOffset()<=offset&&offset<region.getEndOffset())
                    region.setExpanded(true);
        });
    }
    /** 跟随时检查整个光标标记是否可见。只有超出视口才滚动，避免每次写入都移动画面。 */
    void revealPointer(){
        if(!valid(pointer))return;
        var ed=pointer.getEditor();
        if(writing){
            if(reader==ed&&buildDetail!=null&&valid(note))unfoldAt(ed,note.getOffset());
            if(valid(pointer))unfoldAt(ed,pointer.getOffset());
        }
        if(!ed.getContentComponent().isShowing()||!valid(pointer))return;
        var b=pointer.getBounds();
        if(b==null)return;
        var scroll=ed.getScrollingModel();
        var v=scroll.getVisibleArea();
        if(v.width<=0||v.height<=0)return;
        int x=v.x,y=v.y;
        if(b.x+b.width<=v.width)x=0;
        else if(b.x<v.x)x=Math.max(0,b.x-v.width/3);
        else if(b.x+b.width>v.x+v.width)x=Math.min(b.x,b.x+b.width-v.width+px(18));
        if(b.y<v.y||b.y+b.height>v.y+v.height)y=Math.max(0,b.y-v.height*2/3);
        if(x==v.x&&y==v.y)return;
        scroll.disableAnimation();
        try{scroll.scroll(x,y);}finally{scroll.enableAnimation();}
    }
    // 将临时讲解绑定到当前文档版本和位置，源码变化后不再展示旧说明。
    private String buildDetail;
    private Color accent=INDIGO;
    void building(Editor ed,LiveEdit edit,String detail){
        editReply=null;
        if(disposed||!alive(ed))return;
        buildDetail=detail;
        progress(ed,edit);
        var layer=project.getServiceIfCreated(NoteLayer.class);
        if(layer!=null)layer.writingAt(ed,edit.start());
    }
    void progress(Editor ed,LiveEdit edit){
        if(disposed||!alive(ed)||buildDetail==null)return;
        var doc=ed.getDocument();
        int start=clamp(ed,edit.start());
        int first=doc.getLineNumber(start)+1;
        int last=doc.getLineNumber(Math.max(start,clamp(ed,edit.offset())-1))+1;
        String range="L"+first+(first==last?"":"–"+last);
        String status=edit.updates()==0?"准备写入":"正在写入";
        display(ed,start,status+" · "+range+" · 点此叫停\n"+buildDetail,INDIGO);
    }
    private Runnable editReply;
    void reply(Editor ed,int offset,String text,Runnable edit){
        annotate(ed,offset,"✧ "+text);
        editReply=edit;
    }
    boolean covers(Editor ed,int line,boolean hint){
        return buildDetail!=null&&reader==ed&&(hint||ed.getDocument().getLineNumber(clamp(ed,at))+1==line);
    }
    private void endBuild(){
        if(buildDetail==null)return;
        buildDetail=null;
        if(disposed||project.isDisposed())return;
        var layer=project.getServiceIfCreated(NoteLayer.class);
        if(layer!=null)layer.afterWrite(reader);
    }
    void annotate(Editor ed,int offset,String text){
        editReply=null;
        endBuild();
        if(text!=null)display(ed,offset,text,Ink.semantic(text.lines().findFirst().orElse(""),"detail"));
    }
    private void display(Editor ed,int offset,String text,Color color){
        if(disposed||!alive(ed))return;
        boolean reuse=reader==ed&&valid(note)&&note.getOffset()==offset;
        accent=color;
        reader=ed;readDoc=ed.getDocument();at=clamp(ed,offset);version=readDoc.getModificationStamp();
        lines=text.lines().filter(s->!s.isBlank()).limit(6).toArray(String[]::new);
        if(reuse)note.update();else refresh();
    }
    void refresh(){
        remove(note);note=null;
        if(showing&&lines!=null&&lines.length>0&&alive(reader)&&version==reader.getDocument().getModificationStamp())
            note=reader.getInlayModel().addBlockElement(clamp(reader,at),true,true,0,new Paint(Kind.NOTE));
    }
    // 阅读模式控制讲解、计划和阅读标签的显示，已写入代码的回放独立运行。
    void mode(boolean on){showing=on;hover(null,-1);refresh();renderPlan();readLabel();}
    void forget(){editReply=null;endBuild();reader=null;readDoc=null;lines=null;refresh();}
    boolean marked(){return range!=null&&range.isValid();}
    // 清除阅读范围和标签，保留独立的写入光标及计划。
    void clear(){
        remove(reading);reading=null;
        if(marked())range.dispose();
        range=null;rangeDoc=null;highlighted=null;
    }
    void hidePointer(){remove(pointer);pointer=null;hover(null,-1);animate();}
    // 每个编辑器只回放最近一次修改，整个工程最多同时保留四处回放。
    private final List<Review> reviews=new ArrayList<>();
    // 使用从零开始、右端不含的行区间，保留换行符。
    record Change(int left,int leftEnd,int right,int rightEnd){}
    record Clip(String title,String before,String after){
        List<Change> changes(){
            if(before.equals(after))return List.of();
            String[] a=before.isEmpty()?new String[0]:before.split("(?<=\\n)");
            String[] b=after.isEmpty()?new String[0]:after.split("(?<=\\n)");
            int start=0,m=a.length,n=b.length;
            while(start<m&&start<n&&a[start].equals(b[start]))start++;
            while(m>start&&n>start&&a[m-1].equals(b[n-1])){m--;n--;}
            int stride=n-start+1;
            long cells=(long)(m-start+1)*stride;
            // 限制事件线程的对齐开销，超大修改仅展示公共首尾之间的范围。
            if(m==start||n==start||cells>500000)return List.of(new Change(start,m,start,n));
            int[] lengths=new int[(int)cells];
            for(int i=m-1;i>=start;i--)for(int j=n-1;j>=start;j--){
                int k=(i-start)*stride+j-start;
                lengths[k]=a[i].equals(b[j])?1+lengths[k+stride+1]:Math.max(lengths[k+stride],lengths[k+1]);
            }
            var result=new ArrayList<Change>();
            int i=start,j=start,left=start,right=start;
            while(i<m&&j<n){
                int k=(i-start)*stride+j-start;
                if(a[i].equals(b[j])){
                    if(left<i||right<j)result.add(new Change(left,i,right,j));
                    left=++i;right=++j;
                }else if(lengths[k+stride]>=lengths[k+1])i++;else j++;
            }
            if(left<m||right<n)result.add(new Change(left,m,right,n));
            return result;
        }
    }
    final java.util.ArrayDeque<Clip> history=new java.util.ArrayDeque<>();
    void completed(Editor ed,int start,int end,String before){
        if(disposed||!alive(ed))return;
        var doc=ed.getDocument();
        var file=FileDocumentManager.getInstance().getFile(doc);
        if(file!=null&&start>=0&&end>=start&&end<=doc.getTextLength()&&before.length()+end-start<=200000){
            String after=doc.getImmutableCharSequence().subSequence(start,end).toString();
            if(!before.equals(after)){
                history.addLast(new Clip(file.getName()+"  L"+(doc.getLineNumber(start)+1),before,after));
                while(history.size()>24)history.removeFirst();
            }
        }
        completed(ed,start,end);
    }
    void completed(Editor ed,int start,int end){
        if(disposed||!alive(ed))return;
        for(var old:List.copyOf(reviews))if(old.editor==ed)old.close();
        if(reviews.size()>=4)reviews.getFirst().close();
        var review=new Review(ed,clamp(ed,start),clamp(ed,end));
        reviews.add(review);
        review.tick();
    }
    // 播放只改变高亮，不重新执行写入。长段分成最多 48 组，避免快速跳过中间行。
    private static final int LEAD=600,PER_GROUP=460;
    static int replayGroup(int x,int width,int groups){
        return (int)Math.min(groups-1,(long)Math.max(0,x)*groups/Math.max(1,width));
    }
    private int reviewSpeed=1;
    private final class Review implements EditorCustomElementRenderer {
        final Editor editor;
        final Document doc;
        final long stamp;
        final int first,last,groups;
        final Timer timer=new Timer(50,e->tick());
        RangeHighlighter block,focus;
        Inlay<?> badge;
        long previous=System.nanoTime(),elapsed,hold;
        int step=-1,opacity=100;
        boolean paused,wasHidden;
        void seek(int x,int width){
            int target=replayGroup(x,width,groups);
            paused=true;
            elapsed=LEAD+(long)target*PER_GROUP;
            hold=0;
            previous=System.nanoTime();
            tick();
        }
        Review(Editor ed,int start,int end){
            editor=ed;doc=ed.getDocument();stamp=doc.getModificationStamp();
            first=doc.getLineNumber(start);
            last=doc.getLineNumber(Math.max(start,end-1));
            groups=Math.min(48,last-first+1);
            block=highlight(first,last,14);
            // 尽量把控件放在当前视口内，不移动用户的输入光标。
            var area=ed.getScrollingModel().getVisibleArea();
            int top=ed.xyToLogicalPosition(new Point(area.x,area.y+ed.getLineHeight())).line;
            int line=Math.max(first,Math.min(last,top));
            badge=ed.getInlayModel().addBlockElement(doc.getLineStartOffset(line),false,true,50,this);
            timer.start();
        }
        // 把主题背景色与绿色混合。整段使用浅色，当前扫过的行使用更深的颜色。
        RangeHighlighter highlight(int a,int b,int percent){
            Color bg=editor.getColorsScheme().getDefaultBackground();
            int p=100-percent;
            Color shade=new Color((bg.getRed()*p+GREEN.getRed()*percent)/100,
                (bg.getGreen()*p+GREEN.getGreen()*percent)/100,
                (bg.getBlue()*p+GREEN.getBlue()*percent)/100);
            return editor.getMarkupModel().addRangeHighlighter(doc.getLineStartOffset(a),doc.getLineEndOffset(b),
                HighlighterLayer.SELECTION-(percent>14?2:3),new TextAttributes(null,shade,null,null,0),
                HighlighterTargetArea.LINES_IN_RANGE);
        }
        // 控件和 AI 叫停按钮互相独立，暂停或重播都不会影响后台任务。
        void click(int x){
            if(x<px(62)){
                if(step>=groups)restart();
                else paused=!paused;
            }else if(x<px(120))reviewSpeed=(reviewSpeed+1)%3;
            else if(x<px(182))restart();
            else {close();return;}
            previous=System.nanoTime();
            timer.setInitialDelay(50);
            timer.restart();
            tick();
        }
        void restart(){
            paused=false;elapsed=hold=0;step=-1;
        }
        void tick(){
            if(disposed||!alive(editor)||!valid(badge)||doc.getModificationStamp()!=stamp){
                close();return;
            }
            long now=System.nanoTime();
            long delta=Math.min(100,(now-previous)/1_000_000);
            previous=now;
            var bounds=Ink.guideBounds(badge,badge.getBounds());
            boolean visible=editor.getContentComponent().isShowing()&&bounds!=null&&
                    editor.getScrollingModel().getVisibleArea().intersects(bounds);
            timer.setDelay(paused||!visible?300:50);
            if(!visible){wasHidden=true;return;}
            if(wasHidden){delta=0;wasHidden=false;}
            if(!paused){
                if(step<groups)elapsed+=reviewSpeed==0?delta/2:reviewSpeed==1?delta:delta*2;
                else hold+=delta;
            }
            if(hold>=4800){close();return;}
            int next=(int)Math.min(groups,Math.max(0,elapsed-LEAD)/PER_GROUP);
            int alpha=(int)Math.min(100,(4800-hold)/8);
            if(alpha!=opacity){
                opacity=alpha;
                if(block.isValid())block.dispose();
                block=highlight(first,last,14*alpha/100);
            }
            if(step!=next){
                step=next;
                if(focus!=null&&focus.isValid())focus.dispose();
                if(step<groups){
                    int count=last-first+1;
                    int lo=first+step*count/groups,hi=first+(step+1)*count/groups-1;
                    focus=highlight(lo,hi,34);
                }
            }
            if(valid(badge))badge.repaint();
        }
        public int calcWidthInPixels(Inlay in){return px(350);}
        public int calcHeightInPixels(Inlay in){return Math.max(px(44),editor.getLineHeight()+px(21));}
        @Override public void paint(Inlay in,Graphics graphics,Rectangle b,TextAttributes attr){
            b=Ink.guideBounds(in,b);
            var g=(Graphics2D)graphics.create();
            try{
                g.setComposite(AlphaComposite.SrcOver.derive(opacity/100f));
                g.setFont(font());
                g.setColor(fade(GREEN,23));
                g.fillRoundRect(b.x,b.y,b.width,b.height,px(8),px(8));
                var fm=g.getFontMetrics();
                int y=b.y+(b.height-px(14)+fm.getAscent()-fm.getDescent())/2;
                g.setColor(GREEN);
                g.drawString(step>=groups?"再看":paused?"继续":"暂停",b.x+px(12),y);
                g.drawString(reviewSpeed==0?"0.5×":reviewSpeed==1?"1×":"2×",b.x+px(70),y);
                g.drawString("重播",b.x+px(128),y);
                g.setColor(MUTED);
                g.drawString("关闭",b.x+px(188),y);
                int current=Math.min(groups-1,Math.max(0,step));
                int count=last-first+1;
                int lo=first+current*count/groups+1,hi=first+(current+1)*count/groups;
                String range=step>=groups?"已写入":"L"+lo+(lo==hi?"":"–"+hi);
                g.drawString(fit(range,fm,b.width-px(246)),b.x+px(242),y);
                int track=b.y+b.height-px(10);
                g.setColor(fade(GREEN,55));
                g.fillRoundRect(b.x,track,b.width,px(4),px(4),px(4));
                g.setColor(GREEN);
                int progress=b.width*(current+1)/groups;
                g.fillRoundRect(b.x,track,progress,px(4),px(4),px(4));
                int knob=Math.min(b.width-px(5),Math.max(px(5),b.width*(2*current+1)/(2*groups)));
                g.fillOval(b.x+knob-px(4),track-px(2),px(8),px(8));
            }finally{g.dispose();}
        }
        // 结束一次回放，停止计时并移除高亮和行尾标记。
        void close(){
            timer.stop();reviews.remove(this);remove(badge);
            if(block!=null&&block.isValid())block.dispose();
            if(focus!=null&&focus.isValid())focus.dispose();
        }
    }
    // 释放整个组件时，停止所有回放和动画，并注销全局输入监听。
    @Override public void dispose(){
        for(var review:List.copyOf(reviews))review.close();
        if(disposed)return;
        disposed=true;pulse.stop();saved=null;
        trail.clear();history.clear();
        Toolkit.getDefaultToolkit().removeAWTEventListener(wheels);
        clear();hidePointer();forget();clearPlan();
    }
}

