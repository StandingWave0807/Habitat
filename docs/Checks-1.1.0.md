# Habitat 1.1.0 · 用它改进了它自己

2026-12-13　Windows　·　PyCharm 与 IntelliJ IDEA 262

在一个隔离的 IntelliJ IDEA 工程里，Codex 先给 Luma 加了强制刷新，随后改进了 Habitat 自己的叫停识别。测试宿主使用已授权的本机 Codex，通过同一个会话发送两轮目标。两轮都有真实的失败结果和通过结果。5 个源码与测试文件经复核后合入 1.1.0。

## 试试 Luma

在 Settings → Plugins → 齿轮 → Install Plugin from Disk 选择 Habitat-1.1.0.jar。用 PyCharm 打开解压后含 app.py 的目录。打开 View → Tool Windows → Habitat，再看 images/loader.py。下图来自隔离 PyCharm 的实际组件。

![原生编辑器里的刷新分支和常驻注释](evidence/1.1.0/editor.png)

![Graph 和 Chat 侧栏](evidence/1.1.0/sidebar.png)

代码上方的流程可以折叠。点书本隐藏或显示说明。右键能问 Codex、写讲解、在图上定位。看图和读讲解不需要创建会话。

## 找到 Habitat 改过的代码

用 IntelliJ IDEA 打开源码包，从 Graph 展开全图，选择「叫停与还原」里的「识别口语叫停」。也可以直接打开 src/IdeTool.java，找到 stopWords。上方的讲解和 tests/PairTest.java 里的解释来自真实联调。打开它们无需向模型发送新消息。

## 两轮真实联调

| 任务 | 发生了什么 | IDE 返回的退出码 |
|---|---|---|
| Luma 强制刷新 | 定位加载器、相册入口和测试。改写 3 个文件，增加刷新成功与失败两项用例 | 1 → 0 → 0 |
| Habitat 口语叫停 | 查找当前轮的叫停判断，修改 IdeTool.java 和 PairTest.java。独立检查 17 种表达 | 1 → 0 |

能识别「先等等～」「等一下哈」「先别写了，我要改方案」「先停一下！」和英文 pause、hold on。普通提问「为什么要暂停？」、变量名 pauseCount 和「别停，继续」保持当前工作。句首短语仍可能有歧义，停止按钮是明确的叫停入口。

测试使用 1.0.2 宿主，模型在隔离工程内阅读实际源码，由工具写进 IDE 文档。测试程序预先选择了两项固定的 JetBrains 运行配置，限定可写的文件，并在工程之外保留独立的验收断言。模型自行选择读取位置、拟定逻辑、实施改动并请求验证。测试过程中没有替用户回答架构问题。没有自动部署到日常 IDE。

联调只新建了 1 个会话，串行发送 2 个用户目标，未自动重发。每轮包含多次工具交互，不能据此推算底层服务请求次数或费用。授权已经用完。出于隐私考虑，交付材料只保存摘要和文件校验值。

## 最终包的离线复测

| 检查 | 实际验证 |
|---|---|
| 运行权限 | 在两套 IDE 里先引入可复现的错误，拿到实际配置输出，恢复代码后复测。没有授权或切换了配置时拒绝启动。发送「先等等～」终止受测进程 |
| 结对与干预 | 跨文件写入、读取未保存内容、从另一文件插话、决策时带看与返回、用户手改冲突、拒绝迟到的写入、空文件读取 |
| 任务延续 | 重建面板后保留绑定和任务。测试多文件历史入口、讲解开关、图与代码的双向定位，以及源码移动和重复时的摘要保护 |
| 工程行为 | 执行 IDE 导出的 Python 与 Java 计价程序。4、5、6 件各自返回 28、33、40。Luma 的 4 项缓存测试均通过 |
| 样例与源码图 | Luma 冷启动载入 4 个功能、12 条讲解，未发模型消息。源码包的 13 个功能与 53 处实现按摘要校验 |

计价和中途干预由内存协议提供模型消息，编辑器、语法树与进程是真实的。新运行器离线验证使用受控的失败与还原。结果与真实联调分开记录。

## 怎样开始自己的任务

在本机 Codex 已登录的情况下，选「结对」，直接说工程目标。只想问问题时用「提问」。如果希望 Codex 运行验证，先在 IDE 顶栏选一个可信的本地测试配置，点结对输入框旁的三角形，选择本轮允许运行。一次授权只覆盖这一轮，最多运行 4 次。

运行会执行工程代码，也可能保存文档并向 Codex 返回末尾约 4,000 字的控制台内容。请避免涉及凭据、发布和破坏性操作的配置。退出码 0 只代表配置返回成功。停止进程的效果取决于具体运行器。

## 还需要验证什么

真实联调覆盖同一 IntelliJ IDEA 进程内的两个任务。PyCharm 的模型交互、重开后的真实登录恢复和真人中途插话仍需另验。完整的结对调试、跨重启自然语言撤销和多人编辑工程图留在长期目标中。

## 离线复现

源码包使用 PowerShell 7、Python 3.10 以上、jar.exe，以及本机两套 262 系列 IDE。从源码根目录开始，按顺序运行。测试脚本以临时配置启动 IDE，等待进程完全退出后才启动下一项。测试使用本机磁盘空间，IDE 自身可能执行更新检查。

```powershell
./build.ps1
./test.ps1 -WithMap
python -B example-luma/test_loader.py
$root = (New-Item -ItemType Directory -Path (Join-Path $env:TEMP (New-Guid))).FullName
$cases = @()
foreach ($case in 'StudioPyCharm','StudioIDEA','Luma','PyCharm','IDEA') {
    if ($case.StartsWith('Studio')) {
        $run = ./tests/Studio.ps1 -Parent $root -IdeaTest:($case -eq 'StudioIDEA')
    } else {
        $run = ./tests/OfflineProject.ps1 -Parent $root -IdeaTest:($case -eq 'IDEA') -Luma:($case -eq 'Luma')
        $cases += "$case=$(Split-Path $run[-2] -Leaf)"
    }
    $proc = Get-Process -Id $run[-1] -ErrorAction SilentlyContinue
    if ($proc) { Wait-Process -InputObject $proc -Timeout 215 -ErrorAction Stop }
    Get-Content (Join-Path $run[-2] 'result.txt') -Encoding utf8 -Tail 3
}
python tests/CheckOffline.py $root "$env:LOCALAPPDATA/Programs/IntelliJ IDEA/jbr/bin" @cases
```

测试记录位于源码包 docs/evidence/1.1.0。早期版本的记录仅用于追溯。
