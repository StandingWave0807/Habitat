# Habitat 2.2.2 · 看着 Codex 落笔

跟随开着时，竖线指向 Codex 在当前文件刚写到的位置。你可以点竖线或行尾的 **Codex** 叫停，在原处改口。已经完成的代码段保留。未写完的部分会还原，遇到手动修改冲突时保留现场和候选。

| 写入过程 | PyCharm · 深色 | IntelliJ IDEA · 浅色 |
| --- | --- | --- |
| 第一段刚写入 | ![Python 第一段](evidence/2.2.2/dark-in-progress.png) | ![Java 第一段](evidence/2.2.2/light-in-progress.png) |
| 再收到 10 个字符 | ![Python 新落点](evidence/2.2.2/dark-cursor-next.png) | ![Java 新落点](evidence/2.2.2/light-cursor-next.png) |
| 写完，撤下光标 | ![Python 说明](evidence/2.2.2/dark-editor-notes.png) | ![Java 说明](evidence/2.2.2/light-editor-notes.png) |

## 光标什么时候动

- 改写选区和地图任务收到可写的代码片段后，在原生文档中更新。[LiveEdit](../src/LiveEdit.java) 给出写入终点，[Presence](../src/Presence.java) 把细光标放在那里。呼吸效果只调节亮度。
- 工程结对按 [IDE 工具](../src/IdeTool.java) 交付的片段推进。每次有效的 edit、create 或 append 都可更新光标。工具一次提交整段时，Habitat 看不到这次调用内部的打字过程。尚未显示过的终点会短暂停留，收笔后不再提供叫停操作。
- 想读别处就滚动或切换文件，点侧栏准星可重新跟随。如果你在自由浏览时 Codex 开始写新文件，点准星后，后续片段也会在打开的编辑器里跟上。需要对照修改时打开历史菜单里的「修改对照与连续回放」。

## 怎样复核

在 [IDEA](evidence/2.2.2/IDEA.txt) 和 [PyCharm](evidence/2.2.2/PyCharm.txt) 的隔离测试工程中，[OfflineProject](../tests/OfflineProject.java) 先写入部分源码，两次截图之间追加 10 个字符。检查文档还未完成、Codex 光标前进 10 个位置、用户输入光标未移动。切换文件后，IDEA 点击细光标，PyCharm 点击行尾标记。随后另做一次整段写入，核对终点和自动消失。最后关掉跟随，在后台新建文件，点准星后再次追加，检查光标是否留在可见的标签页。

另以 [Habitat](evidence/2.2.2/Reading.txt) 与 [Luma](evidence/2.2.2/Luma.txt) 副本检查阅读和导航。打包前运行构建、离线测试、ModeContext 和两套 IDE 的 Studio。所有模型消息均来自固定测试数据。截图记录实际编辑器状态，线上模型的分段频率仍取决于本次响应。

两套 IDE 的光标测试均通过。最终构建的 Studio 集成测试中，IDEA 首次运行在打开 Luma 文件时超时，日志同时记录了线程池长时间无响应。保留同一份插件，使用新的隔离目录和 JVM 参数 `-XX:TieredStopAtLevel=1` 单独重跑后通过。该次超时的根因尚未确认。

[安装包校验值](evidence/2.2.2/sha256.txt) · [侧栏与原处问答](Checks-2.2.1.md)
