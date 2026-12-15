"""Build the functional map for the source distribution, leaving the developer's map intact."""
import hashlib
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def anchor(file, label, start, stop=None):
    path = "src/" + file + ".java"
    lines = (ROOT / path).read_text(encoding="utf-8-sig").splitlines()
    matches = [i for i, line in enumerate(lines) if line.strip().startswith(start)]
    if len(matches) != 1:
        raise ValueError((file, start, matches))
    first = matches[0]
    if stop is None:
        indent = lines[first][:len(lines[first])-len(lines[first].lstrip())]
        last = next(i for i in range(first+1,len(lines)) if lines[i].rstrip()==indent+"}")
    else:
        last = next(i for i in range(first,len(lines)) if lines[i].strip().startswith(stop))
    data = "\n".join(lines[first:last+1]).encode("utf-8")
    return dict(label=label,path=path,first=first+1,last=last+1,digest=hashlib.sha256(data).hexdigest())


def architecture():
    nodes, edges = [], []
    def node(uid, title, summary, why, questions, *links):
        row, col = divmod(len(nodes),3)
        if row%2: col=2-col
        description = summary+"\n\n"+why+"\n\n设计题  "+questions
        nodes.append(dict(id=uid,title=title,description=description,x=col*248,y=row*144,
                          state=5,note=False,anchors=links))
        if len(nodes)>1:
            edges.append(dict(**{"from":nodes[-2]["id"]},to=uid,inferred=False))

    node("point","指着代码提问","保留选区，先写问题",
         "在编辑器里打开问题。发送前再检查源文件，结对时可补充到正在进行的任务。","1、4、15",
         anchor("MapWindow","在当前位置打开讨论","public static final class AskHere "),
         anchor("Conversations","发出前核对问题所在的代码","void submit("),
         anchor("Workbench","提示将随问题发送的选区","void sync(){","scope.on(picker.visible"),
         anchor("MapWindow","发送前再次取得真实选区","Selection a=null;","if(a==null&&(wantWrite"),
         anchor("FeatureDeck","在地图里勾选本轮范围","void choose("))
    node("scope","选择提问范围","只读提问按本轮附件核对",
         "点文件或重选，在本机筛选后附加到这次提问。普通追问不自动携带附件。删除要重新勾选并交给 IDE 确认。","2、15、30",
         anchor("ProjectFiles","从工程里找候选文件","static Result scan("),
         anchor("FileReview","复查勾选范围","void resolve("),
         anchor("MapWindow","为本轮准备文件快照","Map<String,String> files=new LinkedHashMap<>();","String target="),
         anchor("FeatureScope","发送前核对每段代码","void send("))
    node("thread","接续工程会话","一个工程，沿用同一 ID",
         "先恢复原会话。其他窗口占用时保留草稿，等你接回。点击短 ID 时先释放本窗口的空闲连接，再打开桌面端。","13、32",
         anchor("Session","建立或恢复工程绑定","private void connect("),
         anchor("Conversations","在原会话中换话题","void select("),
         anchor("ThreadBar","按完整 ID 打开对话","private void openThread()"),
         anchor("MapWindow","把绑定保存在本机","void remember()"),
         anchor("Session","在同一轮处理多个位置","String runFeature("))
    node("read","跟着 Codex 读","从实际读取跳回源码",
         "按行读取会产生可点击的来源。主动离开时停止跟随，文件已经改变时跳过旧坐标。","2、8、9",
         anchor("Session","检查文件和行号","private Object inspect("),
         anchor("MapWindow","跟随到有效的来源","void showSpot("),
         anchor("Presence","在编辑器标出读取范围","void illuminate("),
         anchor("FeatureTask","取出核对过的原文","static Block resolve("))
    node("clarify","原地讨论逻辑","看见分支，遇到疑问再停",
         "逻辑图属于编辑器的虚拟说明。需要做决定时，在写作位置等你回答，保留回到原文件的入口。","5、7.2、16–21",
         anchor("Presence","把步骤和分支画在代码上方","void plan("),
         anchor("MapWindow","在实现位置提出问题","void requestDecision("),
         anchor("Presence","回到提问前的位置","boolean goBack("),
         anchor("FeatureTask","校验分步计划和顺序","private List<Step> order("))
    node("write","边写边看","增量直接进入原生文档",
         "选区改写只写选中的部分，工程结对由 Codex 通过 IDE 工具定位。收到可识别的代码片段就更新目标选区，同时检查用户是否改动了同一位置。","1、10、17",
         anchor("MapWindow","接收真实输出片段","void delta("),
         anchor("LiveEdit","解码并追加有效代码","public void feed("),
         anchor("LiveEdit","通过 IDE 写命令落笔","private boolean write("),
         anchor("FeatureTask","逐段处理增量与边界","private void parse("))
    node("stop","叫停与还原","停笔后由你决定何时继续",
         "点击写作光标或停止键可以打断本轮。无冲突时还原原文，有重叠时保留当前文档和候选。","3、6、7.2、11、33",
         anchor("MapWindow","在光标位置打断","void pauseHere()"),
         anchor("MapWindow","同步停止文档写入","void cancel()"),
         anchor("LiveEdit","核对是否可以还原","public boolean restore()"),
         anchor("FeatureFlow","按相反顺序回退整项任务","void undo("),
         anchor("IdeTool","识别口语叫停","static boolean stopWords("))
    node("memory","记住任务进度","区分完成、叫停和待核验",
         "任务记录留在本机，保存目标位置和状态。继续上次任务只会准备提问草稿，避免在重开时自动执行。","13、29、32",
         anchor("TaskMemory","记录本轮任务和目标","Task begin("),
         anchor("MapWindow","更新结果与代码位置","void recordTask("),
         anchor("Workbench","从上次位置继续","void recall("),
         anchor("FeatureFlow","显示任务和剩余位置","void record("))
    node("map","回到工程地图","从功能到代码，再反查功能",
         "全图按功能组织。源码关联使用相对路径、行范围和摘要。原位置失效后只跟随同一文件里唯一匹配的整段内容。","21–25、29、30",
         anchor("Atlas","用选区反查功能","void locate("),
         anchor("SourceIndex","核对移动后的代码块","Result resolve(Anchor a,boolean unique)"),
         anchor("Atlas","定位并选中源码","void open(Path path,Anchor original"),
         anchor("MapWindow","从原生编辑器回到地图","public static final class FindOnMap "))
    node("pair","工程结对","直接说目标，无需预先选文件",
         "会话按本轮模式启用工程工具。先查看功能关系，再从目标或指定文件出发查找相关代码。修改前核对已读范围和文档版本。","2、15、22、27、35",
         anchor("ProjectBridge","从一个目标开始","static void start("),
         anchor("Session","按模式选择工程工具入口","private String rules("),
         anchor("ProjectBridge","查看功能关系","private String map("),
         anchor("ProjectBridge","核对文档和行范围","private Receipt receipt("))
    node("trace","跨文件追踪","从引用找到定义和调用方",
         "在当前工程内按文件名或原文搜索，沿引用逐段读取源码，优先使用编辑器中的未保存内容。结果有下一页时按文件和行位置继续。扫描不完整时保留提示。","2、15、22",
         anchor("ProjectFiles","过滤敏感路径和不支持的文件","static boolean accepted("),
         anchor("ProjectBridge","检索工程并返回续查位置","private String listing("),
         anchor("ProjectBridge","拒绝链接和越界路径","static void safePath("),
         anchor("ProjectBridge","按行读取并记录文档版本","private String read("))
    node("tools","工具和中途干预","在同一会话内操作与追问",
         "按工具实际传入的片段写入。收到明确叫停时取消操作，保留完成的代码段和冲突候选。","1、3、6、10、34",
         anchor("ProjectBridge","分发工程操作","public String apply("),
         anchor("ProjectBridge","写入片段与提交","private String append("),
         anchor("ProjectBridge","语法检查","private String check("),
         anchor("Session","补充到本轮","boolean steer("))
    node("notes","浮现说明","说明随工程，显示在代码上方",
         "保存注释、逻辑与位置摘要。重开时核实原文，无法唯一匹配时隐藏旧说明。","16、17、18、29、32",
         anchor("NoteLayer","添加或修改说明","void pin("),
         anchor("GuideDesk","预览之后再保存","void publish("),
         anchor("GuideDraft","核对依据行","static Result parse("),
         anchor("GuideDraft","找回说明时复核位置","static Note destination("),
         anchor("GuidePolicy","过滤套话与重复分支","static String issue("),
         anchor("ProjectNotes","保护人工修改","synchronized void generated("),
         anchor("ProjectNotes","写入独立文件","synchronized void put("),
         anchor("ProjectNotes","查找唯一位置","static List<Note> locate("),
         anchor("NoteLayer","切换文件时恢复说明","void update("))
    node("verification","工程验证","一次选择，按本轮授权运行",
         "只允许本轮已选的 IDE 配置。结合退出码、有限输出及文档版本，把真实失败交回原轮修正。","3、34–36",
         anchor("Workbench","授权本轮测试","void authorizeRun("),
         anchor("Verification","确认配置未被替换","void recheck("),
         anchor("Verification","执行并返回结果","String request("),
         anchor("Verification","监听当前运行","synchronized void observe("))
    return dict(version=1,nodes=nodes,edges=edges)


def sample(java):
    folder="example-java" if java else "example"
    files=["Main.java","Price.java"] if java else ["main.py","price.py"]
    line=3 if java else 2
    links=[]
    for name,label in zip(files,["入口显示","价格规则"]):
        content=(ROOT/folder/name).read_text(encoding="utf-8-sig").splitlines()[line-1]
        links.append(dict(path=name,label=label,first=line,last=line,digest=hashlib.sha256(content.encode()).hexdigest()))
    node=dict(id="checkout",title="整单优惠",description="在计价函数里决定金额，入口只负责显示。",x=0,y=0,state=3,note=False,anchors=links)
    dest=ROOT/"build"/"map"/folder/".habitat"/"atlas.json"
    dest.parent.mkdir(exist_ok=True,parents=True)
    dest.write_text(json.dumps(dict(version=1,nodes=[node],edges=[]),indent=2,ensure_ascii=False)+"\n",encoding="utf-8")


if __name__=="__main__":
    import argparse
    parser=argparse.ArgumentParser()
    parser.add_argument("--graph-only",action="store_true",help="仅生成工程地图，保留已有说明和示例")
    args=parser.parse_args()
    target=ROOT/"build"/"map"/".habitat"/"atlas.json"
    target.parent.mkdir(parents=True,exist_ok=True)
    graph=architecture()
    if not args.graph_only:
        from reading import reading
        sample(False);sample(True)
        target.with_name("project.hab").write_text(reading(graph,anchor),encoding="utf-8")
    target.write_text(json.dumps(graph,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
    print("Distribution map:",len(graph["nodes"]),"features,",sum(len(n["anchors"]) for n in graph["nodes"]),"source links")
