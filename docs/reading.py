"""Hand-written Habitat reading notes. Bind them to this checkout, never to absolute line numbers."""
import hashlib
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

# Keep the route about the user's actions. Labels are shortcuts, not model prompts.
ROUTE = [
    ("Workbench", "void send()", "点了发送，谁来接？",
     "Codex 正写到一半，你补充一句「也要支持空文件」，会打断它吗？",
     ["发送前先看有没有正在进行的任务", "├─ 正在结对 → 把补充送进这一轮，接着写", "└─ 当前空闲 → 按你选的模式开始工作"]),
    ("ProjectBridge", "private String begin(", "代码是怎样写进去的？",
     "如果你刚刚改过这里，Codex 还能接着写吗？",
     ["先把编辑器里的内容和上次读到的版本对一遍", "├─ 你动过这份文件 → 停下来重读", "└─ 内容没变 → 在原处逐段写入", "写完后，把这段代码的用途单独记下来"]),
    ("NoteLayer", "void update()", "说明从哪里来？",
     "为什么切换文件时，上一页的说明不会跟过来？",
     ["打开一个文件，就按眼前的代码找说明", "等结果回来，再看你是否还在读同一版代码", "├─ 还在读 → 把说明放回对应段落", "└─ 已经改过或切走 → 丢弃这次结果"]),
]

MODULES = {
    "GuideDesk": ("写说明时，哪一步会动到文件？","生成时只把选区交给 Codex|├─ 保留为说明 → 跟着工程走，不改源码|└─ 嵌入源码 → 转成文件中的真实注释"),
    "GuideDraft": ("一条看起来通顺的说明，怎样回到代码里核对？","每一句都要指出选区中的依据行|指向空行或跑到选区外，先停在草稿|行号对得上，还要核对实际行为"),
    "Conversations": ("重新打开工程，怎样接着上次那一段聊？",
                      "按工程找回本机保存的问答|├─ 原代码只出现一次 → 在那一段上方放回讨论入口|└─ 改过或重复出现 → 在侧栏查历史，不猜代码位置"),
    "GuidePolicy": ("自己改好的说明，下次结对时会不会又被覆盖？",
                    "新生成的说明会记住原文的摘要|├─ 人改过文字或分支 → 保留人的版本|└─ 仍是原来的机器说明 → 允许更新，再检查长度、重复和套话"),
    "Workbench": ("想让 Codex 接着写，还是只解释眼前这段？",
                  "提问 → 保留源码，只回答问题|改写 → 只动你选中的那一段|结对 → 围绕同一件事跨文件修改"),
    "MapWindow": ("同时开两个工程，问题会发到哪一个？",
                  "只带上当前工程的选区和会话|关掉侧栏面板时，结束它还在进行的任务"),
    "ProjectBridge": ("Codex 写到一半，你改了同一段代码怎么办？",
                      "落笔前，先核对刚才读到的内容|├─ 你已经改过 → 先重读，再决定怎么改|└─ 还在写时发生冲突 → 保住你的改动，等你选择"),
    "Session": ("明天再打开这个工程，还能接着今天的话题聊吗？",
                "先看这个工程有没有用过的会话|├─ 第一次用 → 等你发送时再创建|└─ 已经聊过 → 尝试接回原来的会话|│  └─ 别处还在用 → 保留草稿，等你接回"),
    "IdeTool": ("这里定义 Codex 能向 IDE 请求哪些操作，也识别你说的「先等等」。",
                "新会话可以直接调用工程工具|恢复旧会话时用已有的 inspect_code|两种入口交给同一个 ProjectBridge 核对"),
    "ThreadBar": ("侧栏显示的会话标识从这里来。它帮助你核对正在和哪条会话交流。",""),
    "LiveEdit": ("编辑器里的代码是在这里逐段写进去的。手改过的位置会受到保护。",
                 "从收到的片段里取出代码|核对目标文档是否变化|├─ 没有冲突 → 用 IDE 写命令更新|└─ 有冲突 → 保留现场和候选"),
    "EditorEvents": ("切换文件时 IDE 可能再次处理界面事件。这里让上一个回调先结束，避免两段写入乱序。",""),
    "Presence": ("跟着 Codex 看了一半，想自己翻回去看看？",
                 "跟随时带你看正在处理的代码|主动离开时保留你的阅读位置|需要决策时记住来处，回答后可以返回"),
    "ProjectNotes": ("把代码挪到别处，说明还会跟着走吗？",
                     "在同一个文件里找原来那段代码|├─ 只找到一处 → 说明跟着移动|└─ 内容改了或有两份 → 先收起，避免指错地方"),
    "NoteLayer": ("说明只跟着你正在看的那一版代码。",
                  "你打开文件时，后台开始找对应的说明|├─ 还在原处 → 就地显示，复制代码时不会带走|└─ 已经切走或改过代码 → 丢弃旧结果"),
    "NoteConversion": ("同一条说明，想让拿到源文件的人也能读，就把它嵌入源码。",
                       "先核对选区和当前文件|移到浮现层 → 复制代码时不带走说明|嵌入源码 → 把文字和步骤放回文件|撤销时，代码和说明一起恢复"),
    "Verification": ("收到验证请求时，只运行你在这一轮授权的配置。",
                     "检查授权和当前运行配置|启动 IDE 中选好的测试|把输出和退出码交回当前轮"),
    "Atlas": ("工程图和源码在这里相互定位。小图与完整画布共用同一份节点。",
              "点功能 → 按关联位置打开代码|选代码 → 找覆盖选区的功能|内容变了 → 重新核对位置"),
    "AtlasData": ("这里保存功能、连线和代码位置。自动发现的文件关系会标为推测。",
                  "先找工程共享的地图|找不到时尝试恢复本机记录|都没有才扫描源码生成草图"),
    "AtlasEditorProvider": ("让工程图像一个文件一样在 IDE 标签页打开。图和侧栏共享数据。",""),
    "SourceIndex": ("代码移到别处时，用内容重新找行号。出现多个相同片段时避免猜错位置。",""),
    "NodeDetails": ("点开地图节点后，功能说明和能跳转的代码位置都在这里排列。",""),
    "TaskMemory": ("这里记住上次做到哪一步。回看记录不会自动再执行一次。",
                   "记录目标和当前阶段|记下相关位置与验证结果|重开工程后恢复最近的任务"),
    "ProjectFiles": ("当你只说「这个工程」时，这里先找可能相关的文件，跳过依赖和敏感路径。",""),
    "FileReview": ("重选记住路径，附加只影响这次提问。源码要等发送时才会交给 Codex。","点重选 → 按路径重新查找|点附加 → 回到当前草稿|发送前核对文件是否变化|删除始终重新勾选"),
    "FeatureDeck": ("从图上选中一个功能后，在这里勾选本轮想讨论或修改的实现。",""),
    "FeatureScope": ("地图上的关联可能已经过期，发送前要把每一段和编辑器里的文字再对一遍。",""),
    "FeatureTask": ("把勾选的代码块编成有顺序的任务，防止同一段代码被重复覆盖。",""),
    "FeatureFlow": ("协调一次涉及多个文件的地图任务。叫停时保留已经完成的段落。",
                    "按计划依次定位和写入|记下每一段的结果|选择还原时按相反顺序处理"),
    "Ink": ("侧栏和浮窗共用的颜色、图标和输入框。想调整外观可以先看这里。",""),
}

BLOCKS = {
    "在当前位置打开讨论":"右键选中源码或把光标停在一行，问题就开在旁边。只有按发送才会联系 Codex。",
    "发出前核对问题所在的代码":"写问题时若换了文件或改过这段代码，先保留草稿，避免把问题发到另一段上。",
    "在原会话中换话题":"新话题只把本机的问答分开。同一工程仍共用一个模型会话，所以先前讨论的内容可能影响回答。",
    "预览之后再保存":"草稿出来以后仍能修改。代码若已变化，先重新选择，以免把旧说明写到新位置。",
    "核对依据行":"说明引用到选区外的行，或只指向空白行，就不能直接保存。",
    "找回说明时复核位置":"旧位置仍然有效、选区不唯一或已有说明时，保留原文。只有确认位置无冲突，才把说明移过来。",
    "过滤套话与重复分支":"保存前先看这句话有没有具体信息。能筛出函数清单和套话，数字和边界仍要回到代码里核实。",
    "保护人工修改":"收到机器说明后再核对一次原文。若你在等待期间改过说明，保留你的版本。",
    "提示将随问题发送的选区":"输入框上方显示本轮范围。手动附加文件时，改为只显示附件，避免把当前选区一起发出去。",
    "发送前再次取得真实选区":"你可能在写问题时换了文件，所以这里重新读取当前选区。",
    "在地图里勾选本轮范围":"同一功能可能分散在多个文件。先列出相关位置，等你勾选。",
    "从工程里找候选文件":"按问题和文件名筛选候选，优先考虑你正在看的文件。",
    "复查勾选范围":"核对你勾选的文件，避免把选择之后发生变化的旧内容发出去。",
    "为本轮准备文件快照":"整理本轮允许读取的正文。编辑器里还没保存的内容也算当前版本。",
    "发送前核对每段代码":"逐段确认原文和范围，防止旧地图把修改带到别处。",
    "建立或恢复工程绑定":"恢复前核对原 ID。遇到写入占用就停在发送之前，保留同一个工程会话。",
    "按完整 ID 打开对话":"点击短编号，先释放 Habitat 自己的空闲连接，再用完整编号打开桌面上的同一条对话。",
    "把绑定保存在本机":"记住工程与会话的对应关系，下一次打开时用它接着聊。",
    "在同一轮处理多个位置":"把本次勾选的多段实现放进同一轮，保留上下文。",
    "检查文件和行号":"只从这次提供的内容里取需要的行，顺便告诉编辑器正在看哪里。",
    "跟随到有效的来源":"跳转前核对文档版本，避免把你带到已经变化的内容。",
    "在编辑器标出读取范围":"用临时高亮标出正在读的范围，文件里不会多出注释。",
    "取出核对过的原文":"根据摘要找到这一段，代码移动后也能重新定位。",
    "把步骤和分支画在代码上方":"把计划画到对应的代码上方，点某一步就能围绕它追问。",
    "在实现位置提出问题":"暂停当前操作，把需要你决定的问题放到相关代码旁边。",
    "回到提问前的位置":"讨论结束后，用之前保存的位置找回你刚才的选区。",
    "校验分步计划和顺序":"检查计划是否覆盖本轮选择的代码，防止重复或遗漏。",
    "接收真实输出片段":"文字进入回答区，代码片段交给相应的写入流程。",
    "解码并追加有效代码":"一条回复会分几次送达，先辨认代码边界，再交给编辑器。",
    "通过 IDE 写命令落笔":"写入前再次检查目标，发现你也在改这一段就暂停覆盖。",
    "逐段处理增量与边界":"识别这一段从哪里开始、何时结束，再切换到下一个文件。",
    "在光标位置打断":"点正在写的标记即可打断，在这个位置说你想怎么改。",
    "同步停止文档写入":"先让后续写入失效，再中断当前任务，等你明确继续。",
    "核对是否可以还原":"只在目标仍然符合预期时还原，避免把你的手改一起抹掉。",
    "按相反顺序回退整项任务":"从最后一次修改开始撤回，防止前面的行号先发生偏移。",
    "记录本轮任务和目标":"把这轮请求的首行缩成任务标题，连同位置留在工程记录里。",
    "更新结果与代码位置":"记录这轮完成、叫停或冲突的状态，方便回来继续。",
    "从上次位置继续":"先打开原位置并准备追问，等你决定是否发送。",
    "显示任务和剩余位置":"区分已做和未做的部分，方便只继续剩下的工作。",
    "用选区反查功能":"用文件、选区和代码摘要找对应功能。命中多个时让你选择。",
    "核对移动后的代码块":"行号对不上时查找原文。找到多份相同代码就不猜位置。",
    "定位并选中源码":"跳转前重新核对编辑器里的文字，阅读入口只移动光标。",
    "从原生编辑器回到地图":"记下当前选区，打开地图后再找它对应的功能。",
    "从一个目标开始":"建立本轮任务，把你的目标和当前指向的位置交给同一工程会话。",
    "按模式选择工程工具入口":"结对时按会话绑定选择工程工具或兼容入口。只读提问仍遵守本轮范围。",
    "过滤敏感路径和不支持的文件":"先检查相对路径，排除敏感文件、忽略目录和不支持的文件类型。",
    "检索工程并返回续查位置":"按文件名或原文搜索，优先读取未保存的文档。达到单页上限时返回下次续查的位置。",
    "拒绝链接和越界路径":"从工程根目录逐层核对真实路径，拒绝符号链接和越界访问。",
    "按行读取并记录文档版本":"读取指定行，记下文档版本和范围，供后续修改前核对。",
    "查看功能关系":"把图里的功能、连线和代码位置提供给 Codex，保留推测标记。",
    "核对文档和行范围":"写完问题之后你可能改了代码。版本不一致时必须重新读取。",
    "分发工程操作":"已经叫停时，晚到的请求也必须停下，不能再改你的文件。",
    "写入片段与提交":"写到一半叫停，当前这段会尝试恢复。写完整的部分才留下说明，仍要核验结果。",
    "语法检查":"用 IDE 的解析结果指出语法问题。功能是否正确还要跑测试。",
    "补充到本轮":"你中途发来的补充会带上当前任务编号，避免送到下一轮。",
    "添加或修改说明":"取你选中的整行作为定位依据，说明可以单独编辑。",
    "写入独立文件":"如果别人刚改过说明文件，这次保存会停下来，免得盖掉对方的文字。",
    "查找唯一位置":"复制一份相同代码后，旧行号也不再可靠。要重新关联，可以多选一行能区分两处的内容。",
    "授权本轮测试":"你选好本地运行配置后，才能把这一次运行权限交给当前任务。",
    "确认配置未被替换":"核对 IDE 顶栏的选择。切换配置后需要重新授权。",
    "执行并返回结果":"把实际退出码和末尾输出送回当前轮，供 Codex 判断下一步。",
    "监听当前运行":"只接收本次启动的进程事件，避免把另一项测试的结果算进来。",
}

_TESTS = {
    "ReadingTest":"检查人改过的说明能否保住、范例会不会误发，以及话题过多时还剩下哪些记录。",
    "OfflineProject":"在隔离 IDE 中模拟操作，检查打开文件、跟随、叫停和说明恢复。",
    "OfflineChannel":"用本地脚本替代模型消息，让离线测试不消耗真实会话。",
    "ModeProbe":"用插件本身发送六轮合成测试消息，检查恢复旧会话后各个模式如何切换。",
    "Capture":"把真实 IDE 组件绘制成测试截图，用来核对布局。",
    "Studio":"在隔离工程中检查工具能否运行选定的验证配置。",
    "StudioChannel":"限制验收任务的会话与轮次，防止失败后重复发送。",
    "StudioBudgetTest":"验证重复启动、重开和切换阶段都不能突破联调次数。",
    "MapLinksTest":"检查图上的位置和浮现说明能否找到对应代码。",
    "PairTest":"用具体例子验证插话、口语叫停和说明保存。",
    "StreamTest":"把真实格式的片段从不同位置切开，检查解码会不会丢字。",
    "FollowTest":"检查什么时候跟随，什么时候把阅读位置留给你。",
    "AtlasTest":"检查生成地图、保存和恢复时能否保留原有内容。",
    "ProjectFilesTest":"检查查找范围和文件过滤，确保不越过工程边界。",
    "DecisionTest":"检查提问、等待答复与继续执行的顺序。",
    "FeatureTest":"验证多段任务的边界、检查点与叫停行为。",
    "IdentityTest":"用离线消息核对会话标识和侧栏状态。",
    "SessionTest":"真实会话测试入口，运行会消耗额度，需要单独授权。",
    "Lab":"早期隔离 IDE 验收工具。日常测试看 OfflineProject。",
    "Reopen":"早期会话重开实验。日常离线检查无需运行它。",
    "ScopeLab":"早期跨文件验收实验。日常离线检查无需运行它。",
}
_OTHER = {
    "build.ps1":"先用两套 IDE 编译，通过后才替换 build/Habitat.jar。",
    "test.ps1":"用两套 IDE 的运行环境逐个检查插件，默认不连接模型。",
    "smoke.ps1":"先跑离线检查，只有单独授权的真实测试才需要额外开关。",
    "scripts/Invoke-BuildStage.ps1":"给每次构建分配临时目录，结束后只清理本轮的文件。",
    "docs/architecture.py":"把功能和真实源码位置连起来，生成供分发的地图。",
    "docs/reading.py":"这里维护你正在看的工程导读，每条说明都要和一段真实源码对应。",
    "docs/render.py":"把目标、37 道题、技术文档和实测结果合成离线阅读页。",
    "docs/showcase.py":"把两套 IDE 的验收截图整理成可浏览的页面。",
    "docs/preview.py":"生成早期版本的预览材料，当前功能以插件实测为准。",
    "tests/OfflineProject.ps1":"启动独立的 IDE 测试副本，使用内存消息核对实际编辑行为。",
    "tests/ModeContext.ps1":"在一次性目录中启动协议检查，结束后清理临时文件。",
    "tests/ModeContext.py":"在本机模拟模型响应，检查 App Server 发出的模式规则和工具请求。",
    "tests/CheckOffline.py":"核对测试日志和构建版本，再运行样例检查结果。",
    "tests/Studio.ps1":"给验收工程准备隔离环境，默认走离线流程。",
    "tests/StudioVerify.py":"从验收工程外部核对 Luma 缓存行为和 Habitat 叫停识别。",
    "example/main.py":"计价样例从这里开始。把件数传给 price.py，打印总价。",
    "example/price.py":"根据数量算总价。修改优惠规则时从这里看。",
    "example-java/Main.java":"Java 计价样例入口。把件数传给 Price，打印总价。",
    "example-java/Price.java":"根据数量算总价。修改优惠规则时从这里看。",
}

# 用源码内容定位，避免插入新代码后把说明贴到旧行号。
SECTIONS = [
    ("Atlas", "void persist(){", "if(!ready||dead)return;",
     "地图变化后先刷新画布和详情，再把当前快照交给后台保存。若磁盘内容已变化，状态栏会提示未保存。"),
    ("AtlasData", "String extend(String id,String title,String description,String from,Anchor source,String relation)throws IOException{", "validate();",
     "给已有功能补充源码，或把新功能标为推测。重复关联不会再添加，原有标题、说明和位置保持不变。"),
    ("AtlasData", "static AtlasData load(Path root,String fallback)throws IOException{", "String text=stored(storage(root));",
     "优先读取工程地图。没有共享文件时尝试恢复本机草稿，两者都没有才根据源码推测结构。"),
    ("AtlasData", "synchronized void save(Path root,String text)throws IOException{", "Path file=storage(root);",
     "写入前比较磁盘内容和上次加载的版本，避免覆盖其他窗口刚保存的地图。"),
    ("AtlasEditorProvider", "public FileEditor createEditor(Project p,VirtualFile f){return new Page((Sheet)f);}", "",
     "把工程地图作为编辑器标签页打开。大画布和侧栏小图使用同一份地图数据。"),
    ("EditorEvents", "@Override public void execute(Runnable callback){", "synchronized(queue){",
     "文件切换时可能同时收到多个界面请求。先按到达顺序排队，逐个执行，避免后来的操作抢先改变编辑器。"),
    ("FeatureDeck", "void range(Anchor a,String status,Color color,boolean allowCheck,List<String> logic){", "boolean live=status.equals(\"撰写中\");",
     "每个关联位置显示为一张卡片。卡片标出当前进度，并根据位置是否可用决定能否勾选。"),
    ("FeatureFlow", "void refreshLocations(){", "for(var change:changes){",
     "多段修改会让后面的行号移动。任务结束前重新计算每段代码的位置，冲突片段留给用户检查。"),
    ("FeatureScope", "static ProjectFiles.Item verify(Path root,String name)throws IOException{", "if(!ProjectFiles.accepted(name))throw new IOException(\"不支持的路径\");",
     "发送前检查关联文件是否仍在工程内且允许读取。路径不合规则停止准备这段源码。"),
    ("FeatureTask", "static final class Stream {", "private final int count;",
     "按输出中的分段标记识别当前目标，即使标记被拆在多次回复中，也要先拼完整再交给写入流程。"),
    ("FileReview", "void showFiles(String q,boolean reselect){", "if(ui.busy||ui.disposed||visible||desk.flow.visible)return;",
     "打开文件选择器时，根据问题查找候选文件。重选时沿用之前的选择，方便增减本轮范围。"),
    ("IdeTool", "static JsonObject args(String tool,JsonObject a){", "if(NAME.equals(tool))return a;",
     "将直接调用和旧会话发来的读取请求转换为相同的操作参数，后续统一执行路径和权限检查。"),
    ("IdeTool", "private static JsonObject virtual(String resource,JsonObject a){", "if(Call.number(a,\"start\")!=1||Call.number(a,\"end\")!=1)",
     "旧会话通过虚拟资源请求文件列表、搜索或语法检查。这里先解析操作，真正的读写由工程桥接层执行。"),
    ("Ink", "static final class Explanation {", "final Font body=font(13,false),tag=font(11,true);",
     "常驻说明与临时说明共用排版。先按字体宽度拆行，再用同一组行计算高度和绘制，防止文字被下方代码遮住。"),
    ("Ink", "record Iconic(String name,Color color,int size) implements Icon {", "public int getIconWidth(){return s(size);}",
     "根据图标名称和界面缩放比例绘制按钮符号，颜色由使用图标的控件传入。"),
    ("LiveEdit", "static int shiftFor(int start, int width, int at, int removed, int added) {", "if (width == 0 && start == at && removed == 0) return Integer.MIN_VALUE;",
     "用户在目标之前编辑时，写入位置随之移动。目标之后的改动不影响写入，重叠时交给冲突处理。"),
    ("LiveEdit", "private boolean ready() {", "if (project.isDisposed() || file == null || !file.isValid() || !file.isWritable()",
     "落笔前确认文档和目标文本仍与预期一致，防止流式输出覆盖刚刚手动修改的代码。"),
    ("MapWindow", "@Override public void createToolWindowContent(Project p,ToolWindow w) {", "var ui=new Panel(p);",
     "IDE 创建工具窗口时在这里装入工程面板，后续提问、结对和地图操作都从这个面板进入。"),
    ("MapWindow", "public static final class PinNote extends DumbAwareAction {", "@Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.BGT;}",
     "把编辑器选区交给浮现层，让你为这段代码添加说明，原文保持不变。"),
    ("MapWindow", "public static final class FindOnMap extends DumbAwareAction {", "@Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.BGT;}",
     "从选中的代码反查关联功能，帮助你从实现细节回到工程地图。"),
    ("NodeDetails", "void showNode(Node node){", "if(node==null){shown=null;setVisible(false);return;}",
     "选中节点后更新标题、状态、说明和源码列表。内容未变时保留当前位置，取消选择时收起详情。"),
    ("NodeDetails", "private JButton link(Anchor a){", "var button=new JButton();",
     "把源码位置做成可点击的卡片，显示文件名和行号。点击后交给 IDE 打开原文件。"),
    ("NoteLayer", "private void sections(VirtualFile file,String text,long generation,List<ProjectNotes.Section> result){", "",
     "编辑器负责找位置。没有人写过用途的地方，保留代码原貌。"),
    ("NoteLayer", "private void display(ProjectNotes.Frame frame,ProjectNotes.Note hint){", "",
     "你看到的是这段代码要保证的行为。点带行号的那一步，就能核对实际处理。"),
    ("NoteLayer", "private void reveal(int line){", "",
     "点击步骤时展开目标位置。你亲手收起的说明会保持折叠。"),
    ("NoteLayer", "void clear(){", "token++;",
     "离开文件时只撤下浮现层，源码里的文字留在原处。"),
    ("NoteLayer", "static final class Label implements EditorCustomElementRenderer{", "final ProjectNotes.Note note;",
     "普通说明按宽度换行，模块逻辑可展开查看步骤。分支向右缩进，便于辨认条件和处理顺序。"),
    ("Pair", "public String run(String exe,String prompt)throws Exception{", "Path dir=Files.createTempDirectory(\"habitat-pair-\");",
     "早期的只读会话入口。它在临时目录中启动本机服务，只向模型提供获准的源码快照。"),
    ("Presence", "if(kind==Kind.NOTE){", "if(explanation==null)explanation=layout(in);",
     "临时说明使用与常驻说明相同的排版，单独绘制后直接返回，避免叠上计划栏的背景。"),
    ("Presence", "if(kind==Kind.CURSOR){", "Color c=tone(true);",
     "AI 光标旁显示当前状态和暂停标记。写入时圆点明暗变化，点击标记可以请求叫停任务。"),
    ("Presence", "int step=rowHeight(in.getEditor()),mid=y+px(7)+step/2;", "g.setColor(fade(INDIGO,15));g.fillRoundRect(x+px(3),y+px(3),w-px(6),h-px(6),px(12),px(12));",
     "侧栏挤窄编辑区时，优先让你看清这一轮打算做什么。"),
    ("Presence", "for(int i=0;i<steps.size();i++){", "var s=steps.get(i);",
     "逐行绘制执行步骤。分支按层级缩进，鼠标悬停时突出当前行，点击即可围绕这一步讨论。"),
    ("Presence", "void completed(Editor ed,int start,int end){", "if(disposed||!alive(ed))return;",
     "写入完成后启动视觉回放。同一编辑器只保留最近一次改动，回放不会再次修改文档。"),
    ("Presence", "void click(int x){", "if(x<px(62)){",
     "点击控制条可暂停、继续、变速、重播或关闭。暂停只冻结画面，AI 仍可继续工作。"),
    ("Presence", "void tick(){", "if(disposed||!alive(editor)||!valid(badge)||doc.getModificationStamp()!=stamp){",
     "按实际经过的时间推进高亮。短段逐行显示，长段最多分成 48 组。切走时暂停，源码变化时结束旧回放。"),
    ("Presence", "public int calcWidthInPixels(Inlay in){return px(350);}", "public int calcHeightInPixels(Inlay in){return Math.max(px(44),editor.getLineHeight()+px(21));}",
     "控制条按编辑器行高计算高度，把播放操作、修改行号和进度条放在同一区域。"),
    ("ProjectBridge", "static Receipt covered(List<Receipt> pages,int first,int last)throws IOException{", "for(var page:pages)",
     "只要目标完整落在本轮同一版本的一次读取范围内，就可以复用该记录。两段之间没读过的代码不能一起修改。"),
    ("ProjectBridge", "private String extendGraph(IdeTool.Call c,VirtualFile v)throws IOException{", "requireLive();",
     "将已核对的源码范围关联到地图。已有节点只补充关联，新节点标为推测，保存结果由地图状态栏反馈。"),
    ("ProjectFiles", "static Item describe(String name,BasicFileAttributes a,String q,Set<String> opened,String active){", "String lower=name.toLowerCase(Locale.ROOT);",
     "根据文件名、问题和已打开的文件计算候选顺序，让更相关的文件优先出现在选择器中。"),
    ("ProjectFiles", "static Path verify(Path directory,Item item)throws IOException{", "if(!accepted(item.name))throw new IOException(\"不支持的路径\");",
     "真正读取前重新核对文件身份和路径，避免扫描后被替换的文件沿用之前的检查结果。"),
    ("NoteConversion", "static List<String> bodies(String text,List<Token> tokens,int start,int end,String prefix){", "",
     "网址里的双斜杠看起来像注释。只有 IDE 确认这里真是注释，我们才移动它。"),
    ("NoteConversion", "private static void apply(NoteLayer layer,Editor ed,Change change,Op op)throws IOException{", "",
     "按一次撤销，源码和说明会一起回到转换前的状态。"),
    ("ProjectNotes", "List<Jump> guide(Note note){", "",
     "说明里只留作者写下的步骤。改了方法名，也不应该凭空多出一条操作。"),
    ("ProjectNotes", "static List<Frame> outline(String path,int rows,List<Section> sections,List<Note> notes){", "var positions=new TreeMap<Integer,Frame>();",
     "同一行有几条说明时，只展开一份步骤，其他文字仍然可以单独编辑。"),
    ("ProjectNotes", "private static void mergeSteps(List<Jump> steps){", "if(steps.isEmpty()||steps.getFirst().target()!=null)return;",
     "两个步骤都叫「保存」时，点它可以追问。只有一个匹配位置才会直接跳过去。"),
    ("ProjectNotes", "static Note intro(String path,String source){", "if(!ProjectFiles.accepted(path)||source.length()>ProjectFiles.MAX_CHARS)return null;",
     "缺少说明时，可以先问改动会影响谁。只有你按发送，问题才会交给 Codex。"),
    ("ProjectNotes", "synchronized void load()throws IOException{", "String raw=read(target());",
     "每次打开工程，都会从 .habitat/project.hab 找回上次写的说明。文件读不懂时会保留原件。"),
    ("Session", "private Object handleTool(JsonObject p, Map<String,String> files, Events events, Run run) {",  'if(events.guideDraft())return invalid("Guide drafts accept only the selection. No tools available.");',
     "收到工具请求后先区分当前任务模式。工程操作交给结对接口，普通提问按本轮快照处理。"),
    ("SourceIndex", "static List<Node> matching(List<Node> nodes,String path,int first,int last,Map<Anchor,Anchor> verified){", "var exact=new LinkedHashSet<Node>();",
     "反查功能时优先使用已核实的代码范围。找不到具体片段时，才返回整个文件关联的功能。"),
    ("TaskMemory", "Anchor latest(Node n,Anchor original){", "for(Task t:entries){",
     "从最近的写入记录找回某个功能更新后的源码位置，避免沿用修改前的行号。"),
    ("ThreadBar", "private void copyId(){", "if(!Session.validId(id))return;",
     "复制完整会话标识，方便核对当前工程绑定的对话。复制本身不会启动新的会话。"),
    ("Verification", "boolean passed(){return last!=null&&last.exit()==0&&!last.stale()&&revision==verifiedRevision;}", "",
     "只有测试正常退出、结果未过期且此后没有新改动，才把本轮标为验证通过。"),
]


def section_notes(local=False):
    sources={}
    for name,head,following,text in SECTIONS:
        if name=="Pair" and not local:
            continue
        path=f"src/{name}.java"
        if path not in sources:
            sources[path]=(ROOT/path).read_text(encoding="utf-8-sig").splitlines()
        lines=sources[path]
        hits=[i for i,line in enumerate(lines) if line.strip()==head and
              (not following or (i+1<len(lines) and lines[i+1].strip()==following))]
        if len(hits)!=1:
            raise ValueError(f"请核对说明位置 {path} · {head}，匹配 {len(hits)} 处")
        start=hits[0]
        end=start+(2 if following else 1)
        block="\n".join(lines[start:end])
        yield dict(path=path,first=start+1,last=end,digest=hashlib.sha256(block.encode()).hexdigest()),text


def reading(graph, anchor, local=False):
    entries=[]
    def add(a, text, logic=(), label=""):
        entries.append(dict(anchor=dict(a,label=label),text=text,logic=list(logic)))
    for name, start, label, text, logic in ROUTE:
        add(anchor(name,label,start),text,logic,label)
    def top(path,text,logic=""):
        lines=(ROOT/path).read_text(encoding="utf-8-sig").splitlines()
        end=next(i+1 for i,s in enumerate(lines) if re.match(r"^(?:public |final )*class ",s)) if path.endswith(".java") else 1
        block="\n".join(lines[:end])
        add(dict(path=path,first=1,last=end,digest=hashlib.sha256(block.encode()).hexdigest()),
            text,logic.split("|") if logic else ())
    for name,(text,steps) in MODULES.items():top(f"src/{name}.java",text,steps)
    for name,text in _TESTS.items():top(f"tests/{name}.java",text)
    for path,text in _OTHER.items():top(path,text)
    if local:
        for path in ["src/Pair.java","tests/Check.java","tests/Smoke.java","tests/AtlasRender.java"]:
            if (ROOT/path).is_file():top(path,"早期原型，当前插件没有编译这个文件。主流程从 Workbench.send 开始。")
    for n in graph["nodes"]:
        for a in n["anchors"]:
            if a["label"] not in {"切换文件时恢复说明","识别口语叫停"}:
                if a["label"]=="查找唯一位置":
                    add(a, BLOCKS[a["label"]], label="只找到一处 → 说明跟着移动")
                else:
                    add(a, BLOCKS[a["label"]])
    original=json.loads((ROOT/"docs/evidence/1.1.0/Self.hab").read_bytes())
    for note in original["notes"]:
        # Preserve the recorded explanation when its unchanged code has moved.
        a=note["anchor"]
        lines=(ROOT/a["path"]).read_text(encoding="utf-8-sig").splitlines()
        size=a["last"]-a["first"]+1
        hits=[i for i in range(len(lines)-size+1)
              if hashlib.sha256("\n".join(lines[i:i+size]).encode()).hexdigest()==a["digest"]]
        assert len(hits)==1,a["path"]
        a.update(first=hits[0]+1,last=hits[0]+size)
        entries.append(note)
    for n in json.loads((ROOT/"example-luma/.habitat/project.hab").read_bytes())["notes"]:
        n["anchor"]["path"]="example-luma/"+n["anchor"]["path"]
        entries.append(n)
    # 先保留已有路线、逻辑图和手工说明，再补充还没有说明的代码位置。
    occupied={(n["anchor"]["path"],n["anchor"]["first"]) for n in entries}
    for a,text in section_notes(local):
        if (a["path"],a["first"]) not in occupied:
            add(a,text)
            occupied.add((a["path"],a["first"]))
    seen=set()
    for n in entries:
        a=n["anchor"]
        code=(ROOT/a["path"]).read_text(encoding="utf-8-sig").splitlines()
        block="\n".join(code[a["first"]-1:a["last"]])
        assert block.strip() and hashlib.sha256(block.encode()).hexdigest()==a["digest"],a
        assert (a["path"],a["digest"]) not in seen, a
        seen.add((a["path"],a["digest"]))
    return json.dumps(dict(format="habitat.notes",version=1,notes=entries),ensure_ascii=False,indent=2)+"\n"
