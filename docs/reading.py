"""Hand-written Habitat reading notes. Bind them to this checkout, never to absolute line numbers."""
import hashlib
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

# Keep the route about the user's actions. Labels are shortcuts, not model prompts.
ROUTE = [
    ("Workbench", "void send()", "消息与权限",
     "结对过程中发送的补充要求进入当前任务。空闲时，写入范围由本轮授权决定。",
     ["先核对当前任务状态", "├─ 正在结对 → 将补充要求交给当前任务", "└─ 当前空闲 → 按本轮权限处理，默认为只读"]),
    ("ProjectBridge", "private String begin(", "写入前的版本检查",
     "目标文档在读取后发生变化时，旧版本上的写入请求失效。",
     ["核对目标文件和文档版本", "├─ 版本变化 → 拒绝写入，要求重新读取", "└─ 版本一致 → 在已核对的位置开始写入"]),
    ("NoteLayer", "void update()", "说明与源码的对应",
     "后台定位完成后，只有编辑器和文档版本仍匹配，说明才会显示。",
     ["按当前源码定位已有说明", "核对编辑器和文档版本", "├─ 匹配 → 在对应代码上方显示说明", "└─ 文件切换或内容变化 → 丢弃过期结果"]),
]

MODULES = {
    "Experience": ("阅读模式决定后续讲解的详略，不改变已保存的说明。","专业版强调调用契约与异常路径|入门版解释决定行为的条件和术语"),
    "Acceptance": ("验收结论关联到本轮测试和对应的源码版本。","写入前记录可观察的行为|逐项核对 IDE 返回的测试结果|源码变化后保留旧记录并提示重新验证"),
    "ProjectBook": ("工程簿按功能组织设计依据、实现位置和关联测试。","从功能节点查看依赖和决定|按记录核对实现与测试|本机任务和代码问答分别检索"),
    "Intent": ("本地分类只决定如何处理输入，写入权限由 IDE 单独核对。","识别提问、设计讨论和修改请求|区分删除操作与对删除原因的询问|写入前检查授权范围"),
    "Lesson": ("对受支持的整数条件表达式进行边界推演，不执行工程代码。","识别条件、阈值和分支结果|比较阈值及相邻两个整数的输出|无法可靠求值时省略推演"),
    "ReadingLens": ("有逐句依据时可跳转到对应源码行，否则只标明关联范围。","按行号在原生编辑器定位|文档变化后关闭过期内容|语法示例在本机生成"),
    "FirstRun": ("首次打开侧栏只显示操作提示。点击登录后检查本机身份，已有登录可直接选择模型。","跳过 → 仍可查看工程图与说明|登录 → 交给本机 Codex 验证，保留输入草稿"),
    "CodexLogin": ("浏览器登录由本机 Codex 完成。只有对应的授权成功且账号复核通过，界面才显示已登录。","先读取本机账号|├─ 已登录 → 沿用现有账号|└─ 未登录 → 打开官方授权页并等待本次授权结果"),
    "Models": ("查询模型目录不会创建或恢复工程会话。","读取服务和可用模型|将选择保存在本机|发送时再建立会话连接"),
    "ModelPicker": ("模型和推理强度的更改从下一次发送开始生效。","当前任务结束后允许更改|应用时保存到当前工程的设置"),
    "GuideDesk": ("生成草稿不会改动源码。嵌入操作才会把说明写入文件。","生成时提交选区及补充要求|保留为说明 → 存入工程说明文件|嵌入源码 → 写入代码注释"),
    "GuideDraft": ("两种读法独立记录依据行。手改某一版会清除该版原有的逐句引用。","核对每句对应的选区行|拒绝空行、越界引用和可识别的矛盾|引用有效只能确认来源位置"),
    "Conversations": ("历史问答按工程恢复，代码旁的入口依赖原文的唯一匹配。",
                      "按工程加载本机问答|├─ 原文仅匹配一处 → 恢复代码旁的讨论入口|└─ 无匹配或重复 → 保留侧栏历史"),
    "GuidePolicy": ("新生成的说明需通过措辞和依据检查，已有人工说明保留原文。",
                    "核对条件、结果和引用范围|用正文和分支的摘要识别自动生成的版本|保护人工修改，避免后续生成覆盖"),
    "Workbench": ("本轮授权决定 Codex 可以读取或修改的代码范围。",
                  "默认只读 → 讨论当前提供的内容|选区改写 → 仅修改选中范围|工程读写 → 允许跨文件修改"),
    "MapWindow": ("侧栏使用当前工程的会话绑定，发送前重新核对选区和附件。",
                  "读取本轮授权的上下文|面板销毁时结束仍在进行的任务"),
    "ProjectBridge": ("写入前核对文档版本，写入期间检测重叠修改。",
                      "先核对读取时的文档版本|├─ 版本变化 → 暂停写入并要求重读|└─ 写入发生冲突 → 保留现场和候选内容"),
    "Session": ("已有会话被占用时，保留绑定和草稿，等待显式重连。",
                "读取当前工程的会话标识|├─ 首次使用 → 发送时创建会话|└─ 已有绑定 → 尝试恢复原会话|   └─ 写入端被占用 → 保留草稿，不自动重发"),
    "IdeTool": ("工程操作和自然语言停止指令由同一接口识别。", "新会话可直接调用工程工具|旧会话沿用 inspect_code|两种入口均由 ProjectBridge 核对权限"),
    "ThreadBar": ("会话菜单显示当前工程绑定的标识，支持复制完整 ID 和在桌面端打开同一会话。", ""),
    "LiveEdit": ("代码片段按接收顺序写入。目标范围出现重叠修改时停止写入。", "解析代码片段|核对目标文档版本|├─ 无冲突 → 通过 IDE 写入|└─ 存在冲突 → 保留当前内容与候选修改"),
    "EditorEvents": ("切换文件可能触发嵌套的界面事件。按顺序完成回调可防止写入顺序颠倒。", ""),
    "Presence": ("主动离开跟随位置后，后续写入不再移动阅读视图。", "跟随模式下定位当前操作|手动浏览时保留阅读位置|需要确认时记录原位置，便于答复后返回"),
    "ProjectNotes": ("同一文件中的代码移动后，说明仅在原文唯一匹配时重新定位。", "在原文件中检索关联源码|├─ 唯一匹配 → 更新说明位置|└─ 无匹配或多处匹配 → 暂时隐藏说明"),
    "NoteLayer": ("说明仅显示在定位时所依据的文档版本上。", "打开文件后在后台定位说明|├─ 文档版本一致 → 在代码上方显示|└─ 文件切换或内容变化 → 丢弃过期结果"),
    "NoteConversion": ("代码说明与源码注释可双向转换，撤销操作同时恢复两处内容。", "核对选区与当前文档|转换为代码说明 → 从源码移除注释并保存至 .hab|嵌入源码 → 将说明写入文件"),
    "Verification": ("运行授权仅适用于本轮选定的 IDE 配置。", "核对授权与当前配置|启动指定配置|将退出码与末尾输出返回当前任务"),
    "Atlas": ("侧栏和编辑器共用同一份工程图，支持功能与源码之间的双向定位。", "选择功能 → 定位关联源码|选择代码 → 查找对应功能|内容变化 → 重新核对位置"),
    "AtlasData": ("工程图保存功能、关系和源码位置。自动发现的关联标记为推测。", "优先加载共享工程图|未提供共享工程图时恢复本机记录|缺少已有记录时扫描源码"),
    "AtlasEditorProvider": ("工程图在独立的编辑器标签页中打开，与侧栏共享节点和关联数据。", ""),
    "SourceIndex": ("按代码内容重新定位已移动的实现。存在多处匹配时暂停自动跳转。", ""),
    "NodeDetails": ("节点详情汇总功能说明和可跳转的源码位置。", ""),
    "TaskMemory": ("本机记录保留任务目标、源码位置和验证结果。打开历史任务不会触发执行。", "记录目标与当前阶段|更新关联位置和验证结果|重新打开工程时恢复最近任务"),
    "ProjectFiles": ("检索范围限于当前工程，排除依赖目录、敏感路径和不支持的文件。", ""),
    "FileReview": ("恢复选择时按路径查找文件，发送前重新核对源码。删除操作须单独确认。", "恢复选择 → 在本机查找原路径|附加文件 → 更新当前草稿|确认发送 → 核对文件版本"),
    "FeatureDeck": ("功能节点可关联多个实现位置。勾选结果限定本轮讨论或改写范围。", ""),
    "FeatureScope": ("发送前逐段核对源码与工程图中的关联，避免修改已失效的位置。", ""),
    "FeatureTask": ("所选代码段按确定的顺序执行，防止同一范围被重复覆盖。", ""),
    "FeatureFlow": ("跨文件任务按计划逐段写入。停止时保留已完成的修改。", "逐段定位和写入|记录每段的执行结果|回退时按相反顺序还原"),
    "Ink": ("侧栏与浮窗共用颜色、图标及输入控件。", ""),
}

BLOCKS = {
    "检索本机任务与问答":"可按文件名或问答内容检索历史记录。查阅记录不会发送消息。",
    "新建本机任务":"新建任务的初始状态为待开始，仅在发送后进入执行流程。",
    "按读者调整讲解":"专业模式突出行为约束，学习模式补充输入与结果之间的关系。切换后从下次提问起生效。",
    "切换本机工作方式":"阅读偏好按工程保存在本机。切换模式时保留已有说明。",
    "查看功能流程":"从功能进入已保存的步骤和相关实现，能沿着调用方回到受影响的入口。",
    "记录设计决策":"设计决策经确认后保存至共享工程图，推测关系仍须单独确认。",
    "追踪潜在影响":"影响分析只沿已确认的调用和数据依赖关系展开。",
    "核对循环依赖和推测边界":"循环依赖中的每个功能仅列出一次，未确认的关系不参与影响分析。",
    "在当前位置打开讨论":"编辑器使用选区或当前行定位问题。确认发送后才向 Codex 提交内容。",
    "发出前核对问题所在的代码":"文件切换或源码变化后保留草稿，重新核对位置后才能发送。",
    "在原会话中换话题":"话题仅在本机分组。工程仍沿用同一会话，已有上下文可能影响答复。",
    "预览之后再保存":"草稿可在保存前编辑。关联源码变化后须重新选取范围。",
    "核对依据行":"每句话都要指向选区内的实际语句。只引用空行或单独的注释会退回草稿。",
    "检查草稿中的条件":"核对引用行中的比较运算符和阈值，区分包含边界与排除边界的条件。",
    "从说明详情定位源码":"单击行号定位源码。文档变化后关闭过期说明，避免沿用旧行号。",
    "分析条件表达式":"仅对支持的整数条件推演临界值。独立语法示例不代表工程运行结果。",
    "重新关联时核对位置":"原关联有效、选区不唯一或目标已有说明时，保留原关联。",
    "过滤套话与重复分支":"保存前检查重复分支和缺少具体行为的表述。数值与边界仍需核对源码。",
    "保护人工修改":"收到生成结果后重新核对原文，保留等待期间的人工修改。",
    "提示将随问题发送的选区":"输入框上方显示本轮范围。附加文件后仅发送所选附件，排除当前选区。",
    "发送前再次取得真实选区":"发送前重新读取当前选区，避免使用切换文件前的位置。",
    "从工程图选择本轮范围":"同一功能可跨多个文件，勾选关联位置可限定本轮范围。",
    "检索候选文件":"按问题和文件名筛选候选，优先匹配当前文件。",
    "复查勾选范围":"发送前核对所选文件，拒绝提交已失效的快照。",
    "为本轮准备文件快照":"本轮快照包含授权范围内的当前文档内容，包括尚未保存的修改。",
    "发送前核对每段代码":"逐段核对原文和范围，避免按过期关联写入。",
    "点击登录与返回原草稿":"登录不提交输入框中的内容。用户取消、授权失败或项目关闭时，草稿不会自动发送。",
    "浏览器授权与身份复核":"忽略其他登录请求的回调。当前回调成功后，再从本机 Codex 核实账号。",
    "取消重试与会话隔离":"模拟取消和重试，检查登录过程中没有建立或恢复工程会话。",
    "只读模型目录":"查询模型目录不会创建或占用会话，也不会发送输入草稿。",
    "在工程中选择模型":"模型和推理强度按工程保存，从下次发送起生效。",
    "建立或恢复工程绑定":"恢复前核对会话标识。会话被占用时停止发送，保留原绑定与草稿。",
    "按完整 ID 打开对话":"先释放本窗口的空闲连接，再按完整标识在桌面端打开原会话。",
    "保存本机会话绑定":"会话标识按工程保存在本机，重新打开后可恢复原会话。",
    "在同一轮处理多个位置":"多个选区共用本轮上下文。",
    "检查文件和行号":"只读取本轮授权范围内的指定行，并在编辑器中标明位置。",
    "跟随到有效的来源":"定位前核对文档版本，跳过失效的位置。",
    "在编辑器标出读取范围":"临时高亮标识当前读取范围，源文件保持不变。",
    "取出核对过的原文":"根据内容摘要定位已移动的代码段。",
    "显示执行步骤与分支":"执行计划显示在对应代码上方，单击步骤可讨论该步骤的实现。",
    "在实现位置提出问题":"遇到需要确认的事项时暂停操作，在关联代码旁显示问题。",
    "回到提问前的位置":"讨论结束后按已保存的位置恢复原选区。",
    "校验分步计划和顺序":"检查计划是否覆盖本轮选择的代码，防止重复或遗漏。",
    "接收真实输出片段":"文字进入回答区，代码片段交给相应的写入流程。",
    "解码并追加有效代码":"增量输出可能跨越多个片段，识别代码边界后再写入编辑器。",
    "执行 IDE 写入命令":"写入前重新核对目标，检测到重叠修改时停止覆盖。",
    "逐段处理增量与边界":"识别当前代码段的起止边界后再切换至下一目标。",
    "在光标位置停止写入":"单击写入标记可停止任务，并在原位置调整要求。",
    "同步停止文档写入":"先使后续写入失效，再中断当前任务。继续执行须手动确认。",
    "核对是否可以还原":"仅在目标内容与预期一致时还原，以保留并发的人工修改。",
    "按相反顺序回退整项任务":"从最后一次修改开始撤回，防止前面的行号先发生偏移。",
    "记录本轮任务和目标":"任务标题取自请求首行，与源码位置一同保存在本机。",
    "更新结果与代码位置":"任务记录保留执行结果、停止位置和冲突状态。",
    "从上次位置继续":"恢复原位置并准备草稿，等待手动发送。",
    "显示任务和剩余位置":"区分已处理和未处理的位置，支持继续剩余任务。",
    "用选区反查功能":"按路径、选区和源码摘要定位功能。命中多个节点时显示选择列表。",
    "核对移动后的代码块":"原行号失效后按内容检索，仅在唯一匹配时自动定位。",
    "定位并选中源码":"跳转前重新核对编辑器里的文字，阅读入口只移动光标。",
    "从编辑器定位工程图节点":"根据当前选区定位工程图中的关联功能。",
    "从一个目标开始":"本轮任务使用当前工程会话，提交目标和关联位置。",
    "按模式选择工程工具入口":"结对时按会话绑定选择工程工具或兼容入口。只读提问仍遵守本轮范围。",
    "过滤敏感路径和不支持的文件":"先检查相对路径，排除敏感文件、忽略目录和不支持的文件类型。",
    "检索工程并返回续查位置":"按文件名或原文搜索，优先读取未保存的文档。达到单页上限时返回下次续查的位置。",
    "拒绝链接和越界路径":"从工程根目录逐层核对真实路径，拒绝符号链接和越界访问。",
    "按行读取并记录文档版本":"读取指定行，记下文档版本和范围，供后续修改前核对。",
    "查看功能关系":"把图里的功能、连线和代码位置提供给 Codex，保留推测标记。",
    "核对文档和行范围":"文档版本与读取时不一致时，必须重新读取目标范围。",
    "分发工程操作":"任务停止后拒绝延迟到达的写入请求。",
    "写入片段与提交":"中断时尝试还原未完成的代码段。已完成的修改保留，行为仍待验证。",
    "语法检查":"IDE 解析结果用于定位语法问题。功能行为仍需通过测试验证。",
    "补充到本轮":"补充要求与当前任务标识关联，避免误用于下一轮。",
    "添加或修改说明":"选区覆盖的完整代码行用于定位，说明内容可独立编辑。",
    "写入独立文件":"检测到说明文件已在外部修改时停止保存，保留磁盘上的版本。",
    "查找唯一位置":"重复代码会使原关联失效。扩大选区并加入可区分的上下文后可重新关联。",
    "授权本轮测试":"运行授权限于本轮选定的本地配置。",
    "确认配置未被替换":"核对 IDE 顶栏的选择。切换配置后需要重新授权。",
    "执行并返回结果":"把实际退出码和末尾输出送回当前轮，供 Codex 判断下一步。",
    "逐项核对验收目标":"同名测试可能属于不同模块。只有名称唯一、结果完整的用例，才能说明这项目标的结果。",
    "查看成果与验收":"点验收可见目标和缺口。实现和用例都回到 IDE 打开，继续讨论会保留已有草稿。",
    "验证验收边界":"即使退出码为零，也可能没有测试、出现重名或读到旧结果。这些情况都不能算验收通过。",
    "监听当前运行":"只接收本次启动的进程事件，避免把另一项测试的结果算进来。",
}

_TESTS = {
    "GuideQualityTest":"八个场景各有一份参考讲解，另做四种有意写错的变体。这里只测本地规则，不代表模型准确率。",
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
    "AtlasTest":"检查生成工程图、保存和恢复时能否保留原有内容。",
    "ProjectFilesTest":"检查查找范围和文件过滤，确保不越过工程边界。",
    "DecisionTest":"检查提问、等待答复与继续执行的顺序。",
    "FeatureTest":"验证多段任务的边界、检查点与叫停行为。",
    "LoginTest":"在内存中模拟授权和取消，不打开网页，也不使用真实账号。",
    "ModelsTest":"模拟切换模型，核对工程会话不变、选错服务不会发送源码。",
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
    "docs/architecture.py":"把功能和真实源码位置连起来，生成供分发的工程图。",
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
     "工程图变化后先刷新画布和详情，再把当前快照交给后台保存。若磁盘内容已变化，状态栏会提示未保存。"),
    ("AtlasData", "String extend(String id,String title,String description,String from,Anchor source,String relation)throws IOException{", "validate();",
     "给已有功能补充源码，或把新功能标为推测。重复关联不会再添加，原有标题、说明和位置保持不变。"),
    ("AtlasData", "static AtlasData load(Path root,String fallback)throws IOException{", "String text=stored(storage(root));",
     "优先读取工程图。没有共享文件时尝试恢复本机草稿，两者都没有才根据源码推测结构。"),
    ("AtlasData", "synchronized void save(Path root,String text)throws IOException{", "Path file=storage(root);",
     "写入前比较磁盘内容和上次加载的版本，避免覆盖其他窗口刚保存的工程图。"),
    ("AtlasEditorProvider", "public FileEditor createEditor(Project p,VirtualFile f){return new Page((Sheet)f);}", "",
     "工程图在编辑器标签页中打开，与侧栏共享节点和连线。"),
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
     "IDE 创建工具窗口时在这里装入工程面板，后续提问、结对和工程图操作都从这个面板进入。"),
    ("MapWindow", "public static final class PinNote extends DumbAwareAction {", "@Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.BGT;}",
     "代码说明与选区关联，添加说明时保持源码不变。"),
    ("MapWindow", "public static final class FindOnMap extends DumbAwareAction {", "@Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.BGT;}",
     "根据选区反查工程图中关联的功能。"),
    ("NodeDetails", "void showNode(Node node){", "if(node==null){shown=null;setVisible(false);return;}",
     "选中节点后更新标题、状态、说明和源码列表。内容未变时保留当前位置，取消选择时收起详情。"),
    ("NodeDetails", "private JButton link(Anchor a){", "var button=new JButton();",
     "把源码位置做成可点击的卡片，显示文件名和行号。点击后交给 IDE 打开原文件。"),
    ("NoteLayer", "private void sections(VirtualFile file,String text,long generation,List<ProjectNotes.Section> result){", "",
     "编辑器负责找位置。没有人写过用途的地方，保留代码原貌。"),
    ("NoteLayer", "private void display(ProjectNotes.Frame frame,ProjectNotes.Note hint){", "",
     "说明描述预期行为，单击带行号的步骤可核对对应实现。"),
    ("NoteLayer", "private void reveal(int line){", "",
     "单击步骤时展开目标位置，保留手动折叠的说明。"),
    ("NoteLayer", "void clear(){", "hovered=null;",
     "离开文件时只撤下浮现层，源码里的文字留在原处。"),
    ("NoteLayer", "static final class Label implements EditorCustomElementRenderer{", "final ProjectNotes.Note note;",
     "初次阅读只显示一行。移入鼠标就能点「细读」核对源码，点标题展开步骤。"),
    ("Pair", "public String run(String exe,String prompt)throws Exception{", "Path dir=Files.createTempDirectory(\"habitat-pair-\");",
     "早期的只读会话入口。它在临时目录中启动本机服务，只向模型提供获准的源码快照。"),
    ("Presence", "if(kind==Kind.NOTE){", "if(explanation==null)explanation=layout(in);",
     "临时说明使用与常驻说明相同的排版，单独绘制后直接返回，避免叠上计划栏的背景。"),
    ("Presence", "if(kind==Kind.CURSOR||kind==Kind.LANDING){", "boolean active=kind==Kind.CURSOR;",
     "光标跟随实际写入位置。单击光标或行尾的 Codex 可停止当前写入。"),
    ("Presence", "int step=rowHeight(in.getEditor()),mid=y+px(7)+step/2;", "g.setColor(fade(INDIGO,15));g.fillRoundRect(x+px(3),y+px(3),w-px(6),h-px(6),px(12),px(12));",
     "写入时先留出源码空间。展开预计行为，可以看到计划和能核对的旧说明。"),
    ("Presence", "for(int i=0;i<steps.size();i++){", "var s=steps.get(i);",
     "逐行绘制执行步骤。分支按层级缩进，鼠标悬停时突出当前行，点击即可围绕这一步讨论。"),
    ("Presence", "void completed(Editor ed,int start,int end,String before){", "if(disposed||!alive(ed))return;",
     "修改结束后只把前后内容加入本机会话的历史。需要对照时，从时钟菜单打开。"),
    ("Presence", "int pos=clamp(ed,offset);", "if(!valid(pointer)||pointer.getEditor()!=ed||pointer.getOffset()!=pos){",
     "位置来自刚写入的文档。暂时没收到新代码时，光标停在原处，不会自行往前走。"),
    ("ProjectBridge", "private Editor writingEditor(){", "return writeView!=null&&!writeView.isDisposed()?writeView:target.editor();",
     "定位到后台新建的文件后，后续写入与停止按钮均显示在当前标签页。"),
    ("ProjectBridge", "static Receipt covered(List<Receipt> pages,int first,int last)throws IOException{", "for(var page:pages)",
     "只要目标完整落在本轮同一版本的一次读取范围内，就可以复用该记录。两段之间没读过的代码不能一起修改。"),
    ("ProjectBridge", "private String extendGraph(IdeTool.Call c,VirtualFile v)throws IOException{", "requireLive();",
     "将已核对的源码范围关联到工程图。已有节点只补充关联，新节点标为推测，保存结果由工程图状态栏反馈。"),
    ("ProjectFiles", "static Item describe(String name,BasicFileAttributes a,String q,Set<String> opened,String active){", "String lower=name.toLowerCase(Locale.ROOT);",
     "根据文件名、问题和已打开的文件计算候选顺序，让更相关的文件优先出现在选择器中。"),
    ("ProjectFiles", "static Path verify(Path directory,Item item)throws IOException{", "if(!accepted(item.name))throw new IOException(\"不支持的路径\");",
     "真正读取前重新核对文件身份和路径，避免扫描后被替换的文件沿用之前的检查结果。"),
    ("NoteConversion", "static List<String> bodies(String text,List<Token> tokens,int start,int end,String prefix){", "",
     "仅转换 IDE 识别的注释，避免将地址字符串中的双斜杠误判为注释。"),
    ("NoteConversion", "private static void apply(NoteLayer layer,Editor ed,Change change,Op op)throws IOException{", "",
     "按一次撤销，源码和说明会一起回到转换前的状态。"),
    ("ProjectNotes", "List<Jump> guide(Note note){", "",
     "说明里只留作者写下的步骤。改了方法名，也不应该凭空多出一条操作。"),
    ("ProjectNotes", "static List<Frame> outline(String path,int rows,List<Section> sections,List<Note> notes){", "var positions=new TreeMap<Integer,Frame>();",
     "同一行有几条说明时，只展开一份步骤，其他文字仍然可以单独编辑。"),
    ("ProjectNotes", "private static void mergeSteps(List<Jump> steps){", "if(steps.isEmpty()||steps.getFirst().target()!=null)return;",
     "两个步骤都叫「保存」时，点它可以追问。只有一个匹配位置才会直接跳过去。"),
    ("ProjectNotes", "static Note intro(String path,String source){", "if(!ProjectFiles.accepted(path)||source.length()>ProjectFiles.MAX_CHARS)return null;",
     "缺少说明时可起草变更影响分析请求，确认后发送给 Codex。"),
    ("ProjectNotes", "synchronized void load()throws IOException{", "String raw=read(target());",
     "打开工程时从 .habitat/project.hab 读取说明。解析失败时保留原文件。"),
    ("Session", "private Object handleTool(JsonObject p, Map<String,String> files, Events events, Run run) {",  'if(events.guideDraft())return invalid("Guide drafts accept only the selection. No tools available.");',
     "收到工具请求后先区分当前任务模式。工程操作交给结对接口，普通提问按本轮快照处理。"),
    ("SourceIndex", "static List<Node> matching(List<Node> nodes,String path,int first,int last,Map<Anchor,Anchor> verified){", "var exact=new LinkedHashSet<Node>();",
     "反查功能时优先使用已核实的代码范围。找不到具体片段时，才返回整个文件关联的功能。"),
    ("TaskMemory", "Anchor latest(Node n,Anchor original){", "for(Task t:entries){",
     "从最近的写入记录找回某个功能更新后的源码位置，避免沿用修改前的行号。"),
    ("ThreadBar", "private void copyId(){", "if(!Session.validId(id))return;",
     "复制完整会话标识，方便核对当前工程绑定的对话。复制本身不会启动新的会话。"),
    ("Verification", "boolean passed(){", "",
     "进程正常退出后仍需核对测试结果。部分用例通过时，工程簿会单列跳过和未覆盖的目标。"),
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


# Handwritten alternatives for the source files and the three starting points.
MODULE_CODE = {
    "Experience": "restore 读取工程偏好。instruction 设置讲解深度，boundary 对比临界值处的分支结果。",
    "Acceptance": "goals 只接受预期和测试位置。record 按唯一名称匹配测试，snapshot 对比运行前后的源码版本。",
    "ProjectBook": "explore 打开功能，按节点查关系和决定。代码位置交给 Atlas 复核，读取本机记录时保留对话草稿。",
    "Intent": "read 根据输入和当前读写模式给出处理建议。授权由 Workbench 单独检查。",
    "Lesson": "read 检查表达式的结构。匹配时用三个整数计算结果，保存到 Trial，不执行源码。",
    "ReadingLens": "open 读取当前代码段，show 切换讲解和语法。jump 在定位前核对文档版本。",
    "FirstRun": "start 在后台调用 session.login，finish 在 IDE 线程展示结果，dismiss 保存已关闭引导的偏好。",
    "CodexLogin": "run 读取账号、校验授权网址和 loginId，再调用 Models.status 复核登录结果。",
    "Models": "read 查询服务与可选模型，list 按 nextCursor 读取后续页。Choice.turn 把模型和推理强度加入本轮参数。",
    "ModelPicker": "fetch 在后台读取目录，levels 随所选模型更新可用强度，commit 只保存当前工程的选择。",
    "GuideDesk": "choose 切换草稿前用 stash 暂存输入，publish 再把两版文字交给 GuideDraft.combine。",
    "GuideDraft": "readings 把回复拆成两部分。parse 分别检查每句话的依据行，再返回正文、步骤和行号。",
    "GuidePolicy": "issue 检查说明的长度、措辞和重复项。signature 计算正文和步骤的摘要，用来识别人工修改。",
    "Conversations": "persist 把 log.save() 返回的 JSON 存入当前工程的本地偏好，重新打开时用 Log.load 读取。",
    "Workbench": "send 根据任务状态、本轮权限和输入内容分派请求，最后调用 sync 更新侧栏控件。",
    "MapWindow": "每个 Panel 持有自己的 project 和 session。taskAnchor 将编辑器选区换算为文件路径、起止行和内容摘要。",
    "ProjectBridge": "begin 确定写入位置，append 追加后续片段。每轮操作使用当前工程的文件和编辑器。",
    "Session": "先向本机 Codex 发送 initialize。已有会话标识时请求 thread/resume，首次创建时请求 thread/start。",
    "IdeTool": "Call 保存解析后的操作参数，stopWords 判断一条输入是否要求暂停。",
    "ThreadBar": "sync 更新会话控件。copyId 复制当前标识，openThread 用这个标识定位会话。",
    "LiveEdit": "feed 接收输出片段，write 更新文档。出现冲突时，candidate 返回待核对的候选内容。",
    "EditorEvents": "runOne 从 queue 头部取出回调并执行，在 finally 中检查是否还有下一个回调。",
    "Presence": "bookmark 记录当前位置，goBack 恢复阅读位置。renderPlan 在目标代码附近绘制计划。",
    "ProjectNotes": "load 从 project.hab 读取说明。Note.view 根据阅读偏好返回原文或 translation 中的文字。",
    "NoteLayer": "update 在后台定位说明，display 用 note.view(literal) 选择文字，再把 Label 加到编辑器。",
    "NoteConversion": "prepare 算出源码和说明的变更，apply 在 IDE 写命令中应用两处修改并登记撤销操作。",
    "Verification": "request 用当前授权的配置启动运行。stop 请求中止，Result 保存运行结果。",
    "Atlas": "scanCalls 查找调用位置，locate 定位源码，navigate 负责打开相应位置。",
    "AtlasData": "Anchor 记录文件和代码范围，Edge 表示节点间的连接。load 和 save 负责读写工程图。",
    "AtlasEditorProvider": "accept 只接受 Sheet，createEditor 用这个文件创建 Page，页面中显示完整的 Atlas.View。",
    "SourceIndex": "resolve 按 Anchor 查找代码范围。返回的 Result 包含定位状态，无法确定时没有可用链接。",
    "NodeDetails": "showNode 显示节点详情，link 为关联的代码位置创建跳转入口。",
    "TaskMemory": "每个 Part 同时保存 original 和 position。save 序列化任务记录，restore 读取本地记录。",
    "ProjectFiles": "scan 收集候选文件，skip 排除不参与扫描的路径，accepted 检查文件是否受支持。",
    "FileReview": "toggle 调整文件选择，remember 记录选择，sendAttached 发送本轮附件。",
    "FeatureDeck": "choose 展示可选范围，counts 汇总勾选情况，progress 显示执行进度。",
    "FeatureScope": "verify 核对当前源码，send 将确认的范围交给本轮任务。",
    "FeatureTask": "resolve 从源码快照定位 Block。Request 收集选中的代码块，数量不能超过 MAX。",
    "FeatureFlow": "record 记录修改，saveProgress 保存进度。interrupt 中断当前任务，undo 撤销修改。",
    "Ink": "s 将界面尺寸换算到当前缩放比例，explanationWidth 计算说明可用宽度，Entry 处理文本输入。",
}
ROUTE_CODE = {
    "Workbench": "send 在结对进行中调用 agent.steer 补充指令，空闲且选中结对时调用 ProjectBridge.start。",
    "ProjectBridge": "begin 检查 plan 和 note。修改已有文件前调用 receipt 核对版本，再按 first 和 last 计算写入范围。",
    "NoteLayer": "update 保存文档快照和 stamp，后台调用 ProjectNotes.locate。回到界面线程后，版本或编辑器变了就丢弃结果。",
}


def reading(graph, anchor, local=False):
    entries=[]
    def add(a, text, logic=(), label=""):
        entries.append(dict(anchor=dict(a,label=label),text=text,logic=list(logic)))
    def translated(sentence):
        entries[-1]["translation"] = dict(text=sentence, logic=[])
    for name, start, label, text, logic in ROUTE:
        add(anchor(name,label,start),text,logic,label)
        translated(ROUTE_CODE[name])
    def top(path,text,logic=""):
        lines=(ROOT/path).read_text(encoding="utf-8-sig").splitlines()
        end=next(i+1 for i,s in enumerate(lines) if re.match(r"^(?:public |final )*(?:class|record|enum) ",s)) if path.endswith(".java") else 1
        block="\n".join(lines[:end])
        add(dict(path=path,first=1,last=end,digest=hashlib.sha256(block.encode()).hexdigest()),
            text,logic.split("|") if logic else ())
    for name,(text,steps) in MODULES.items():
        top(f"src/{name}.java",text,steps)
        translated(MODULE_CODE[name])
    for name,text in _TESTS.items():top(f"tests/{name}.java",text)
    for path,text in _OTHER.items():top(path,text)
    if local:
        for path in ["src/Pair.java","tests/Check.java","tests/Smoke.java","tests/AtlasRender.java"]:
            if (ROOT/path).is_file():top(path,"早期原型，当前插件没有编译这个文件。主流程从 Workbench.send 开始。")
    for n in graph["nodes"]:
        for a in n["anchors"]:
            if a["label"] not in {"切换文件时恢复说明","识别自然语言停止指令"}:
                if a["label"]=="查找唯一位置":
                    add(a, BLOCKS[a["label"]], label="唯一匹配 → 更新说明位置")
                else:
                    add(a, BLOCKS[a["label"]])
    original=json.loads((ROOT/"docs/evidence/1.1.0/Self.hab").read_bytes())
    # The stop vocabulary and its fixture grew together in 2.4.0. Both ranges reviewed by hand.
    revised = {
        "d91d637b584faa06d1b409f3b026337d0d57aee3c56e0dea8690a51410727b90":
            "58b9b12050543d2d99dd77707d12ca45babd82caedbd5800fcf01733fee5d029",
        "f2062192fa927504de4076cc94664e1d63af5e171d9e62ef0a4e9fbb6a733d0c":
            "d37cc2d7bf21b4115dbe90b2fc0f95fed31b3b1cf1f60e6bdc571831cda35a3f",
    }
    for note in original["notes"]:
        # Preserve the recorded explanation when its unchanged code has moved.
        a=note["anchor"]
        a["digest"]=revised.get(a["digest"],a["digest"])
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
