# Habitat 1.1.3 · 在旧会话里继续结对

2026-12-13　Windows　·　IntelliJ IDEA 和 PyCharm 262

升级前创建的部分会话只登记了 inspect_code、ask_decision 和 show_plan。1.1.2 已经支持兼容调用，但每轮又要求模型使用缺失的 habitat_ide。模型可能因此直接停止，提示没有文件快照。

## 使用方式

选「结对」，直接说目标。Graph 顶栏的代码图标可以查看实际收到的工具操作。看到「工程工具 · inspect_code」表示已有一次工程操作成功。若回复结束但未收到工程操作，状态栏会说明这一点。打开面板、浏览源码和重选文件都不会发送消息。

## 实现

1. 新建会话继续注册工程工具。有原绑定时调用 [thread/resume](https://developers.openai.com/codex/app-server/)，校验返回的完整 ID。本机安装的 App Server 实验协议里，动态工具注册字段位于创建参数中，[恢复参数](https://github.com/openai/codex/blob/main/codex-rs/app-server-protocol/schema/typescript/v2/ThreadResumeParams.ts)不包含该字段。插件不会修改存档、另建线程或重发。
2. 面板从已有绑定恢复时，结对说明优先使用两代共有的 inspect_code。通过虚拟入口列出文件、查看地图、搜索文本和检查语法。读取源码仍用相对路径和实际行号。编辑沿用已有的结构化操作。插件不会将模型回复中的文字当作工具调用执行。
3. 入口由 IDE 的当前模式决定。Session 校验线程、轮次和停止状态，ProjectBridge 统一检查工程范围、链接、文件类型、文档版本、读取过的行和运行授权。旧会话仍需 show_plan 才能写入。普通提问只读本轮指定的内容。
4. 相关代码在 src/Session.java、src/IdeTool.java 和 src/ProjectBridge.java。src/Pair.java 是早期原型，不参与构建。

## 实测范围

[IDEA 隔离记录](evidence/1.1.3/IDEA.txt) · [PyCharm 隔离记录](evidence/1.1.3/PyCharm.txt) · [安装包校验值](evidence/1.1.3/sha256.txt)

两套测试各自先走原有场景，再用同一个模拟 ID 恢复面板。恢复后仅提供上述三种旧工具，第一条调用参数从本轮实际提示中提取。测试通过真实 IDE 查找工程文件、读图、搜索引用、追踪两个源文件并写入一个空文件。未读目标位置的写入和未经授权的运行都被拒绝。另有内存测试覆盖普通提问中伪造模式、非法参数和迟到的工具调用。

测试通道使用脚本代替模型，未消耗真实会话或发送用户源码。真实模型能否在用户的历史上下文中稳定选对工具，仍需实际使用验证。
