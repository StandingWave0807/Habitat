# Habitat 2.3.0 · 从一行读懂一段代码

第一阶段解决三个问题。讲解会挤走源码，首稿需要反复修改，遇到陌生语法时还要离开编辑器找例子。本版在 IntelliJ IDEA 与 PyCharm 共用的编辑器里处理这三件事。

## 读到哪儿，展开到哪儿

| 场景 | PyCharm | IntelliJ IDEA |
| --- | --- | --- |
| 初次打开，已保存的讲解只留一行 | ![紧凑讲解](evidence/2.3.0/dark-compact.png) | ![紧凑讲解](evidence/2.3.0/light-compact.png) |
| 点「细读」核对每句话 | ![逐句依据](evidence/2.3.0/dark-evidence.png) | ![逐句依据](evidence/2.3.0/light-evidence.png) |
| 拆开条件表达式 | ![Python 示例](evidence/2.3.0/dark-syntax.png) | ![Java 示例](evidence/2.3.0/light-syntax.png) |

- **看一眼**　讲解保存在工程内。点带箭头的标题展开逻辑，再点收回。最近 256 个主动展开或收起的选择随本机工程保留。初次定位到子步骤时可临时展开，尊重用户主动收起的选择。
- **核对一句话**　新生成的双版草稿分别记录每句话对应的源码行。点行号回到源码。插行导致整段移动，依据跟着移动。修改某一版会撤掉那一版的逐句行号。旧讲解、手写内容、普通结对说明等缺少逐句依据时标记为「整段关联」。重绑到不同内容时不沿用原有行号。
- **想知道语法怎么读**　右键 Python 或 Java 代码选「拆开这行看」，也可从「细读」进入。在设备上识别条件表达式、判断、循环、异常、赋值和返回语句。没有匹配时明确说明。文件中没有讲解也能从右键打开。
- **试一下边界**　支持一部分单行整数条件表达式，如 `return count * 7 - (2 if count >= 5 else 0)`。依次代入 4、5、6，结果为 28、33、40。普通示例单独标注。这里用受限规则和整数计算，没有调用解释器、调试器或工程代码。遇到函数调用、复杂表达式等不推算实际值。

在 [NoteLayer](../src/NoteLayer.java) 看折叠和行内入口，在 [ReadingLens](../src/ReadingLens.java) 看范围与逐句跳转，在 [Lesson](../src/Lesson.java) 看表达式识别与边界试算。阅读、切换讲解和查看示例都不需要模型请求。

## 看着 Codex 写

| 先看目标 | 追加真实片段 | 展开计划和原说明 |
| --- | --- | --- |
| ![写入](evidence/2.3.0/dark-in-progress.png) | ![新位置](evidence/2.3.0/dark-cursor-next.png) | ![展开](evidence/2.3.0/dark-live-expanded.png) |
| ![写入](evidence/2.3.0/light-in-progress.png) | ![新位置](evidence/2.3.0/light-cursor-next.png) | ![展开](evidence/2.3.0/light-live-expanded.png) |

写入时默认收起预计步骤。点击「预计行为」查看详情。点光标、行尾 Codex 或叫停提示均可打断。书本开关隐藏讲解时光标仍在。一次性提交的整段代码只标记真实落点。参见[实时光标](Checks-2.2.2.md)。

## 怎样约束首稿

1. 生成前要求核对条件、结果、例外与先后顺序。缺乏依据时允许明确给出「依据不足」。同一份选区一次请求生成两种读法。
2. [GuideDraft](../src/GuideDraft.java) 检查行号、翻译中出现的标识符和两版内容。[GuidePolicy](../src/GuidePolicy.java) 检查重复、套话、部分无法由源码证明的断言，以及显式变量比较中的边界。能识别的简单整数表达式还可以检查形如「count 为 5 时，返回 33」的例子。
3. 保存前可修改。人工讲解与导入的源码注释仍由人决定，不因生成规则而被重写。切换读法、保存和重新打开不触发二次生成。

本地规则不能证明任意中文陈述为真。行号是查证入口。嵌入源码会生成普通注释，不保证逐句行号跟着注释往返。自动检查不衡量教学效果。

## 质量基线与待测指标

[固定样本](../tests/guide-cases.json) 包括优惠、缓存、事务、登录限制、互斥、类型转换、空输入和超时。两个 SDK 各自运行 [GuideQualityTest](../tests/GuideQualityTest.java)。每个场景一份参考草稿，另加条件或名称篡改、行号越界、工作计划、虚构通过测试四种错误。验收要求 8 份参考通过，32 份变体被拦截。另测注释行、计算示例、整数溢出、手动修改、重开与位置迁移。样本是固定输入，不能当作线上模型表现。

| 人工指标 | 口径 | 目标 | 状态 |
| --- | --- | --- | --- |
| 事实准确 | 没有事实错误的首稿占比 | ≥ 98% | 待测 |
| 关键行为覆盖 | 正确讲到的要点占全部要点的比例 | ≥ 95% | 待测 |
| 风格符合 | 语言自然、两种读法角色分明的首稿占比 | ≥ 95% | 待测 |
| 首稿可用 | 无需修改的首稿占比 | ≥ 90% | 待测 |
| 臆测动机 | 包含无依据设计理由的首稿占比 | 尽可能为零 | 待测 |

用 `python -B tests/guide_review.py --template review.json` 生成一份空白评审表。只把场景代码作为生成输入，参考讲解和评分要点留给评审人。保留首次回答，按实际情况逐项填入布尔值。用 `python -B tests/guide_review.py --score review.json` 汇总，缺项时会拒绝评分。每个模型和提示版本分开记录。八例适合发现回归，精度不足以验证 98% 目标。该工具没有联网和模型调用能力。

## 复核记录

构建使用 `./build.ps1`。离线检查使用 `./test.ps1 -WithMap`、`python -B tests/guide_review.py --self-test`、`python -B example-luma/test_loader.py` 和本机回环的 ModeContext。

按顺序在独立配置中打开 [IntelliJ IDEA](evidence/2.3.0/IDEA.txt)、[PyCharm](evidence/2.3.0/PyCharm.txt)、[Luma](evidence/2.3.0/Luma.txt) 和 [Habitat 工程副本](evidence/2.3.0/Reading.txt)。OfflineProject 向真实编辑器派发点击，检查每个场景的源码和讲解，并对比分发包与测试插件中的产品类。Studio 在 [IDEA](evidence/2.3.0/StudioIDEA.txt) 和 [PyCharm](evidence/2.3.0/StudioPyCharm.txt) 中各用同一个模拟会话做两轮结对。两轮分别给 Luma 刷新和 Habitat 的口语叫停引入故障，确认测试能失败，再修复并重跑。两套 IDE 都验证了临时授权到期、拒绝替换运行配置和叫停运行。未登录真实账号或在线测试模型，未更新日常 IDE。

2026-12-16 实测中，两个 SDK 都接受 8 份参考讲解，拦下 32 份错误变体。Luma 的四个缓存用例通过。工程副本中的三个阅读入口都到达了对应的源码和浮现讲解。开发目录原有的地图和讲解文件保留不变。

两个隔离工程中，Java 和 Python 示例都实际跑出了 4、5、6、10 件分别为 28、33、40、68 元的结果。前三个值与「拆开看」的本地试算一致。示例执行只发生在离线测试里。

首次完整回归时，IDEA 在回答问题后返回原选区的断言失败一次（`bookmark missing`）。随后只调整了测试，在 IDE 的原标签页准备好后按键盘选择方式建立选区，提问前检查两端，返回后再核对文件和两端。相同安装包在 IDEA 和 PyCharm 串行复测均通过。首次失败原因尚未确认，保留这项回归检查。

[安装包校验值](evidence/2.3.0/sha256.txt)
