"""Build the functional map for the source distribution, leaving the developer's map intact."""
import hashlib
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def anchor(file, label, start, stop=None):
    path = (file if file.startswith("tests/") else "src/" + file) + ".java"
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

    node("point","选区提问","提交前核对选区",
         "在编辑器中关联问题与源码。发送前重新核对文档，任务执行期间可追加要求。","1、4、15",
         anchor("MapWindow","在当前位置打开讨论","public static final class AskHere "),
         anchor("Conversations","发出前核对问题所在的代码","void submit("),
         anchor("Workbench","提示将随问题发送的选区","void sync(){","scope.on(picker.visible"),
         anchor("MapWindow","发送前再次取得真实选区","Selection a=null;","if(a==null&&(wantWrite"),
         anchor("FeatureDeck","从工程图选择本轮范围","void choose("))
    node("scope","选择提问范围","只读提问按本轮附件核对",
         "工程文件在本机筛选，仅按本轮选择附加。删除文件须重新勾选并在 IDE 中确认。","2、15、30",
         anchor("ProjectFiles","检索候选文件","static Result scan("),
         anchor("FileReview","复查勾选范围","void resolve("),
         anchor("MapWindow","为本轮准备文件快照","Map<String,String> files=new LinkedHashMap<>();","String target="),
         anchor("FeatureScope","发送前核对每段代码","void send("))
    node("thread","工程会话","同一工程复用会话标识",
         "会话被占用时保留绑定与草稿，等待手动重新连接。在 Codex 桌面端打开会话前，先释放本窗口的空闲连接。","13、32",
         anchor("FirstRun","点击登录与返回原草稿","void start()"),
         anchor("CodexLogin","浏览器授权与身份复核","Result run("),
         anchor("tests/LoginTest","取消重试与会话隔离","public static void main("),
         anchor("Models","只读模型目录","static Catalog read("),
         anchor("ModelPicker","在工程中选择模型","private void commit("),
         anchor("Session","建立或恢复工程绑定","private void connect("),
         anchor("Conversations","在原会话中换话题","void select("),
         anchor("ThreadBar","按完整 ID 打开对话","private void openThread()"),
         anchor("MapWindow","保存本机会话绑定","void remember()"),
         anchor("Session","在同一轮处理多个位置","String runFeature("))
    node("read","读取位置跟随","按读取记录定位源码",
         "按行读取会产生可点击的来源。主动离开时停止跟随，文件已经改变时跳过旧坐标。","2、8、9",
         anchor("Session","检查文件和行号","private Object inspect("),
         anchor("MapWindow","跟随到有效的来源","void showSpot("),
         anchor("Presence","在编辑器标出读取范围","void illuminate("),
         anchor("FeatureTask","取出核对过的原文","static Block resolve("))
    node("clarify","代码决策","在相关实现处确认待定事项",
         "执行计划显示在编辑器的说明层。遇到待确认事项时暂停写入，并保留原文件中的阅读位置。","5、7.2、16–21",
         anchor("Presence","显示执行步骤与分支","void plan("),
         anchor("MapWindow","在实现位置提出问题","void requestDecision("),
         anchor("Presence","回到提问前的位置","boolean goBack("),
         anchor("FeatureTask","校验分步计划和顺序","private List<Step> order("))
    node("write","实时写入","将增量写入编辑器文档",
         "选区改写只写选中的部分，工程结对由 Codex 通过 IDE 工具定位。收到可识别的代码片段就更新目标选区，同时检查用户是否改动了同一位置。","1、10、17",
         anchor("MapWindow","接收真实输出片段","void delta("),
         anchor("LiveEdit","解码并追加有效代码","public void feed("),
         anchor("LiveEdit","执行 IDE 写入命令","private boolean write("),
         anchor("FeatureTask","逐段处理增量与边界","private void parse("))
    node("stop","停止与还原","停止后仅可手动继续",
         "单击写入光标或停止按钮可中断任务。未完成且无冲突的代码段将还原。发生冲突时保留当前内容和候选修改。","3、6、7.2、11、33",
         anchor("MapWindow","在光标位置停止写入","void pauseHere()"),
         anchor("MapWindow","同步停止文档写入","void cancel()"),
         anchor("LiveEdit","核对是否可以还原","public boolean restore()"),
         anchor("FeatureFlow","按相反顺序回退整项任务","void undo("),
         anchor("IdeTool","识别自然语言停止指令","static boolean stopWords("))
    node("memory","任务记录","区分已完成、已停止和待核验",
         "目标、位置和进度保存在本机。重新打开工程时恢复记录，继续任务前需确认发送。","13、29、32",
         anchor("ProjectBook","检索本机任务与问答","private void index("),
         anchor("TaskMemory","新建本机任务","Task plan("),
         anchor("TaskMemory","记录本轮任务和目标","Task begin(String request,boolean write,Anchor anchor,boolean feature)"),
         anchor("MapWindow","更新结果与代码位置","void recordTask("),
         anchor("Workbench","从上次位置继续","void recall("),
         anchor("FeatureFlow","显示任务和剩余位置","void record("))
    node("map","工程图导航","从功能到代码，再反查功能",
         "全图按功能组织。源码关联使用相对路径、行范围和摘要。原位置失效后只跟随同一文件里唯一匹配的整段内容。","21–25、29、30",
         anchor("Experience","按读者调整讲解","String instruction("),
         anchor("NoteLayer","切换本机工作方式","void choose("),
         anchor("ProjectBook","查看功能流程","private void flow("),
         anchor("AtlasData","记录设计决策","void decide("),
         anchor("AtlasData","追踪潜在影响","List<Impact> impact("),
         anchor("tests/AtlasTest","核对循环依赖和推测边界","private static void impact("),
         anchor("Atlas","用选区反查功能","void locate("),
         anchor("SourceIndex","核对移动后的代码块","Result resolve(Anchor a,boolean unique)"),
         anchor("Atlas","定位并选中源码","void open(Path path,Anchor original"),
         anchor("MapWindow","从编辑器定位工程图节点","public static final class FindOnMap "))
    node("pair","工程结对","按任务目标检索工程源码",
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
         "按工具实际传入的片段写入。收到停止指令后取消操作，保留已完成的修改和冲突候选。","1、3、6、10、34",
         anchor("ProjectBridge","分发工程操作","public String apply("),
         anchor("ProjectBridge","写入片段与提交","private String append("),
         anchor("ProjectBridge","语法检查","private String check("),
         anchor("Session","补充到本轮","boolean steer("))
    node("notes","代码说明","说明与源码分开存储",
         "保存注释、逻辑与位置摘要。重新打开文件时核对原文，无法唯一匹配时隐藏旧说明。","16、17、18、29、32",
         anchor("NoteLayer","添加或修改说明","void pin("),
         anchor("GuideDesk","预览之后再保存","void publish("),
         anchor("GuideDraft","核对依据行","private static Result parse("),
         anchor("GuidePolicy","检查草稿中的条件","static String evidenceIssue("),
         anchor("ReadingLens","从说明详情定位源码","private void jump("),
         anchor("Lesson","分析条件表达式","static Lesson read("),
         anchor("GuideDraft","重新关联时核对位置","static Note destination("),
         anchor("GuidePolicy","过滤套话与重复分支","static String issue("),
         anchor("ProjectNotes","保护人工修改","synchronized void generated("),
         anchor("ProjectNotes","写入独立文件","synchronized void put("),
         anchor("ProjectNotes","查找唯一位置","static List<Note> locate("),
         anchor("NoteLayer","切换文件时恢复说明","void update("))
    node("verification","工程验证","按行为核对测试结果",
         "写入前约定用户能观察到的变化。按本轮授权运行配置，逐项核对测试，在工程簿保留未覆盖的目标。","3、34–36",
         anchor("Workbench","授权本轮测试","void authorizeRun("),
         anchor("Verification","确认配置未被替换","void recheck("),
         anchor("Verification","执行并返回结果","String request("),
         anchor("Verification","监听当前运行","synchronized void observe("),
         anchor("Acceptance","逐项核对验收目标","void record("),
         anchor("ProjectBook","查看成果与验收","private void delivery("),
         anchor("tests/AtlasTest","验证验收边界","private static void acceptance("))
    routes = {
        "point": "选择代码 → 提交问题 → 在关联位置查看答复",
        "scope": "选择文件 → 核对本轮范围 → 发送一次",
        "thread": "读取工程绑定 → 恢复原会话\n若已被占用，保留草稿并提示重新连接",
        "read": "收到读取位置 → 核对文件和行号 → 跟随或自行浏览",
        "clarify": "提出分支问题 → 等待选择 → 从停下的位置继续",
        "write": "核对目标 → 逐段写入 → 检查文档版本",
        "stop": "打断当前写入 → 检查有无重叠\n发生冲突时保留双方内容，等待确认",
        "memory": "记下目标 → 按本轮实际结果更新状态 → 从记录返回源码",
        "map": "选择功能 → 查看流程和影响 → 核对实现或测试",
        "pair": "授权工程范围 → 查找实现 → 按需要修改并汇报结果",
        "trace": "查找引用 → 定位定义 → 检查调用方",
        "tools": "核对操作权限 → 交给 IDE 执行 → 将结果送回原会话",
        "notes": "定位同一段代码 → 加载已有讲解 → 按需要展开细节",
        "verification": "约定目标 → 运行授权配置 → 对照测试结果 → 查看未覆盖项"
    }
    for item in nodes:
        item["workflow"]=routes[item["id"]]
        if item["id"]=="memory":
            item["decisions"]=["任务和代码问答只保存在本机，切换话题沿用同一个工程会话。"]
        if item["id"]=="map":
            item["decisions"]=["推测的关系保留虚线，只有人确认的调用和数据流才用来追踪潜在影响。"]
    return dict(version=1,nodes=nodes,edges=edges)


def sample(java):
    folder="example-java" if java else "example"
    files=["Main.java","Price.java"] if java else ["main.py","price.py"]
    line=3 if java else 2
    links=[]
    for name,label in zip(files,["入口显示","价格规则"]):
        content=(ROOT/folder/name).read_text(encoding="utf-8-sig").splitlines()[line-1]
        links.append(dict(path=name,label=label,first=line,last=line,digest=hashlib.sha256(content.encode()).hexdigest()))
    node=dict(id="checkout",title="整单优惠",description="计价函数计算结算金额，入口负责显示结果。",x=0,y=0,state=3,note=False,anchors=links)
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
