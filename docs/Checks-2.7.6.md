# Habitat 2.7.6 · 界面用语

同一项操作在 Learn 和 Pro 中使用相同名称。按钮标明操作，状态说明结果，涉及写入时明确作用范围。学习模式可增加术语说明，专业模式可精简细节。

| 界面位置 | 旧版 | 2.7.6 |
| --- | --- | --- |
| 侧栏输入 | 问问 Codex… | 输入问题或任务… |
| 选区讨论 | 问这里，或说说想改什么… | 输入问题或改写要求… |
| 选区确认 | 只改这里 | 改写选区 |
| 编辑器右键菜单 | 拆开这行看 | 分析当前行 |
| 编辑器右键菜单 | 请 Codex 写说明… | 生成代码说明… |
| 代码说明 | 改这里会影响什么？ | 分析变更影响 |
| 说明关联 | 找回本文件的说明… | 重新关联说明… |
| 会话占用 | 接回会话 | 重新连接 |
| 跨文件导航 | 跟回去 | 恢复跟随 |
| 工程簿 | 记一条 | 记录决策 |
| 任务历史 | 已叫停 | 已停止 |

## 选区与写入

| PyCharm · 选区提问 | IntelliJ IDEA · 说明草稿 |
| --- | --- |
| ![选区问题及改写要求](evidence/2.7.6/pycharm-inline-answer.png) | ![说明与代码翻译的保存范围](evidence/2.7.6/idea-guide-draft.png) |

确认前可选「仅讨论」或「改写选区」。切换至「工程读写」会扩大本轮访问范围，运行配置仍需单独授权。停止任务后保留已完成的修改。存在重叠修改时，当前内容和候选代码分开显示，等待用户处理。

| PyCharm · 确认改写范围 | IntelliJ IDEA · 继续执行下一项任务 |
| --- | --- |
| ![侧栏显示当前内容与候选修改](evidence/2.7.6/pycharm-confirm-206.png) | ![窄栏显示新任务的状态和停止入口](evidence/2.7.6/idea-pair-write-206.png) |

## 历史记录与权限

- [任务记录](../src/TaskMemory.java)沿用已保存的状态值，界面单独生成显示名称。旧项目无需迁移。
- [会话记录](../src/Conversations.java)在显示冲突候选前保留答复。候选源码不随冲突提示存入问答记录，正文中提及「候选修改」仍可完整保留。
- [停止指令](../src/IdeTool.java)继续支持「等等」等自然表达。已有对话、手写说明和项目决策保留原文。界面术语规则只适用于插件提供的内容。

## 离线核验

使用隔离的 IDE 配置和本机测试数据。截图中的会话编号、模型、登录状态与答复均来自测试环境。测试未使用真实账号或在线模型。

| 范围 | 截图 | 记录 |
| --- | --- | --- |
| IntelliJ IDEA | [输入框](evidence/2.7.6/idea-start-360.png) · [权限确认](evidence/2.7.6/idea-confirm-360.png) · [话题与历史](evidence/2.7.6/idea-topics-360.png) | [交互测试](evidence/2.7.6/IDEA.txt) |
| PyCharm | [模型设置](evidence/2.7.6/pycharm-models.png) · [实时写入](evidence/2.7.6/pycharm-pair-write-360.png) · [连续对话](evidence/2.7.6/pycharm-chat-360.png) | [交互测试](evidence/2.7.6/PyCharm.txt) |
| 工程图与源码导读 | [功能关系](evidence/2.7.6/luma-pro-flow-360.png) | [示例工程](evidence/2.7.6/Luma.txt) · [源码定位](evidence/2.7.6/Reading.txt) |
| 任务验收 | [未覆盖目标](evidence/2.7.6/studioidea-pro-receipt-360.png) | [IDEA](evidence/2.7.6/StudioIDEA.txt) · [PyCharm](evidence/2.7.6/StudioPyCharm.txt) |

首轮 PyCharm 多轮验收中，测试记录显示两项目标均通过，但未检测到「验收」按钮。为此补充了面板和控件状态诊断。最终构建的两次独立复测均通过，首次未显示的原因尚未定位。

[安装包 SHA-256](evidence/2.7.6/sha256.txt) · [安装与构建](../README.md#安装与构建)
