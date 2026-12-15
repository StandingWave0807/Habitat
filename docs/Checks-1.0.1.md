# Habitat 1.0.1 · 实测记录

**2026-12-13 · Windows · PyCharm 与 IntelliJ IDEA 262**

两个 IDE 中实际运行了插件的编辑、导航、讲解和语法检查代码。Codex 一侧由内存测试程序发出预设指令。插件没有调用真实模型、读取登录凭据或新建真实会话。测试配置与日常配置分开。

## 先在 Luma 里看一眼

在插件设置里通过 Install Plugin from Disk 选择 Habitat-1.0.1.jar。用 PyCharm 打开解压后含 app.py 的目录，打开右侧 Habitat，再打开 images/loader.py。以下两张图取自隔离 PyCharm 里的原生组件。上方流程可折叠，代码左侧短线标出解释。点书本图标可以暂时隐藏它们。

![Luma 原生编辑器中的缓存分支与代码讲解](evidence/1.0.1/editor.png)

![Luma 的 Graph、Chat 和输入框](evidence/1.0.1/sidebar.png)

从磁盘直接打开样例时，图有 4 个功能，工程文件内有 10 条常驻讲解。检查了 storage.py 的 4 条解释和 images/loader.py 的 3 条解释，以及两份流程图。源码、图和讲解文件保持原样。整个启动没有产生会话或轮次。

## 哪些动作经过了验证

| 操作 | 实际观察 |
|---|---|
| 从目标开始 | 不选代码。预设工具请求读取工程图、列文件、搜索计价函数，读到实际行后改写两个文件，并创建子目录和新源码 |
| 跟随和插话 | 第一段写入后文档已变化。切到另一文件追问，消息携带发送时的位置和当前轮 ID。关闭跟随后，普通读取保留当前文件 |
| 叫停 | 点写入位置停笔，上一段保留，未完成段还原。迟到的追加请求遭拒。再测发送「等等，先别改」，同样立即恢复未完成段，未自动恢复 |
| 保护手改 | 拒绝未读就改、版本过期和新建覆盖。实际读取与搜索包含未保存文本。与手改重叠后保留现场和完整候选 |
| 现场决策 | 提问时定位到代码，回答回到原工具请求，之后回到原文件与选区 |
| 工程记忆 | 重建侧栏后讲解和工程绑定恢复。模拟重新加载任务摘要后，图优先显示新的跨文件改动。开关阅读模式无新消息 |
| 限定范围 | 只传被勾选的代码，继续未完成位置，按反序回退。冲突候选经明确采用后仍可还原手改 |
| 查错和修复 | 故意为 Python 和 Java 各写入一个语法错误。两套 IDE 均返回实际错误，按脚本更正后语法问题为零。工具拒绝再次覆盖创建 |
| 发布包 | 检查产品类文件与测试版中的对应类逐个一致。测试入口与测试通道只加入临时插件。发布包不包含测试启动项 |

每个隔离计价工程共 7 轮脚本消息，复用 1 个内存会话。两个测试实例均不连接真实 Codex。记录中的拒绝和冲突是有意触发的保护测试。

## 语法通过后再验证行为

在 IDE 外单独执行从编辑器导出的样例，使用 Python 解释器和 IntelliJ 自带的 Java 编译器与运行时。计价要求为单价 7 元，满 5 件整单只减 2 元。两种语言入口均输出 33，额外创建的边界函数也返回 33。

| 数量 | 预期 | Python | Java |
|---|---|---|---|
| 4 件 | 28 | 28 | 28 |
| 5 件 | 33 | 33 | 33 |
| 6 件 | 40 | 40 | 40 |

Luma 另跑两项离线行为测试。读同一个地址两次只触发一次模拟下载。两个地址各自缓存，重新创建磁盘缓存对象后能读回第一张。真实网络、错误重试和并发下载未测试。

## 哪些仍需真人或真实模型

真实模型能否读懂复杂意图、自行选择工具、发现架构矛盾并正确发问，仍需在线联调。现有登录的恢复、新旧线程的动态工具可用性及插话的真实送达延迟也待验证。没有模拟逐字打字。一次工具调用给完整代码，编辑器就一次显示。语法核查、示例运行与通用调试是三件事，本版只提供语法核查工具，示例运行独立完成。

## 离线复现

使用 Windows PowerShell 7，在源码目录执行。系统中需要两套 262 IDE、jar.exe 和 Python 3.10 以上。每次隔离启动都等待前一进程退出。只对随附的样例运行验证。

```powershell
./build.ps1
./test.ps1 -WithMap
$parent = (New-Item -ItemType Directory -Path (Join-Path $env:TEMP (New-Guid))).FullName
$cases = @()
foreach ($case in 'PyCharm','IDEA','Luma') {
    $run = ./tests/OfflineProject.ps1 -Parent $parent -IdeaTest:($case -eq 'IDEA') -Luma:($case -eq 'Luma')
    $proc = Get-Process -Id $run[-1] -ErrorAction SilentlyContinue
    if ($proc) { Wait-Process -InputObject $proc -Timeout 180 -ErrorAction Stop }
    $cases += "$case=$(Split-Path $run[-2] -Leaf)"
}
python tests/CheckOffline.py $parent "$env:LOCALAPPDATA/Programs/IntelliJ IDEA/jbr/bin" @cases
```

测试项目使用独立配置、缓存、插件、日志和工程副本。IDE 自身可能执行启动检查。共用的产品类来自构建后的 JAR。验证脚本检查离线参数、正常退出、日志、类文件、样例输出及测试结果。摘要位于源码包 docs/evidence/1.0.1。
