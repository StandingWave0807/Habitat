# Habitat 2.7.1 · 精简 Pro

Pro 的空会话直接显示工程图和输入框。欢迎卡、快捷提问、导读和两条未绑定提示已移除。模型、跟随、说明开关和权限仍在输入框附近。绑定后可以查会话和话题，执行时保留叫停、错误和待决定事项。

| 首次进入 Pro | 同一工程切回 Learn |
| --- | --- |
| ![PyCharm 中的 Pro 首页](evidence/2.7.1/pycharm-pro-start-360.png) | ![PyCharm 中的 Learn 首页](evidence/2.7.1/pycharm-start-360.png) |

打开文件时，Pro 保留已保存的说明，跳过自动生成的临时导读。细读条件表达式仍能核对[临界值](evidence/2.7.1/idea-pro-syntax.png)。需要语法讲解时，右键选「拆开这行看」。简单提问默认要求模型用一两句给出结论，涉及决策时保留约束和风险。

## 验收时先看缺口

同一次运行，6 项中有 4 项通过，磁盘配额用例被跳过，双窗口刷新缺少对应测试。点「详情」可查用例名、配置、退出码和源码摘要。展开或收起只读取本机记录。

| 默认 | 展开详情 |
| --- | --- |
| ![六项目标和操作入口](evidence/2.7.1/idea-pro-receipt-360.png) | ![用例和源码版本](evidence/2.7.1/idea-pro-details-360.png) |

## 验证范围

- [IntelliJ IDEA](evidence/2.7.1/IDEA.txt) 和 [PyCharm](evidence/2.7.1/PyCharm.txt) 在 Windows 262 系列隔离配置下检查空会话、空文件、失败提示、模式切换、草稿、跟随和叫停。另见 [206 宽的侧栏](evidence/2.7.1/idea-pro-start-206.png)。
- [Luma](evidence/2.7.1/Luma.txt) 核对功能与依赖两种读法。[Habitat 副本](evidence/2.7.1/Reading.txt) 核对工程导读、代码位置和说明。
- [IDEA 结对](evidence/2.7.1/StudioIDEA.txt) 和 [PyCharm 结对](evidence/2.7.1/StudioPyCharm.txt) 使用固定回复触发本地失败、修复、复测和叫停。核对两个模式及详情开关共用同一份验收结果，修改源码后旧结果失效。
- 两套 SDK 的离线测试、Luma 单测、讲解规则自测和本机回环检查覆盖请求指引及权限。未访问在线模型，真实回复的文风稳定性仍待验证。

[安装包 SHA-256](evidence/2.7.1/sha256.txt) · [工作方式与阅读风格](Checks-2.7.0.md)
