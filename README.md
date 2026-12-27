# Habitat

[English](README.en.md) · [使用指南](docs/Guide.md) · [下载 2.13.1](https://github.com/StandingWave0807/Habitat/releases/tag/v2.13.1) · [验证记录](docs/Checks-2.13.1.md)

**在源码旁读懂一处修改会影响什么。** Habitat 把维护说明放在对应代码上方，连接条件、实现和相关测试。支持 IntelliJ IDEA、PyCharm 和 VS Code。

[`cached is not None`](example-luma/images/loader.py#L12-L15) 能简化成 `if cached` 吗？这里空字节串 `b""` 也表示缓存命中。改用真值判断后，程序会重复下载。[对应的回归测试](example-luma/test_loader.py#L61-L67) 验证了这一点。

<picture>
  <source media="(prefers-color-scheme: light)" srcset="docs/evidence/2.13.1/reader-light-840.png">
  <img src="docs/evidence/2.13.1/reader-dark-840.png" width="840" alt="Luma 的三条说明与缓存分支对齐，函数摘要收起">
</picture>

*JetBrains 说明层与 [Luma](example-luma/) 示例的离线预览。测试程序模拟周围的代码。[查看展开后的依据和测试](docs/evidence/2.13.1/expanded-dark-840.png)*

## 从一处条件开始

- **阅读**　打开带有 `.habitat/project.hab` 的工程。在 JetBrains 中点击带箭头的摘要，展开后点依据行回到源码。关联的文件和测试只有在能定位时才可打开。阅读无需登录。
- **写作**　用 Codex 改写选区时一并生成说明，也可以为已有文件、目录或工程补写。补写前会列出范围。插件不会监听其他工具的写入并自动发送源码。
- **维护**　原文在同一文件内移动且匹配唯一时，说明跟随原文。遇到条件变化或位置失效，打开 [核对说明](docs/Guide.md#核对与重新关联)。定位结果和自然语言的正确性需要分别判断。

## 安装 2.13.1

| 平台 | 从磁盘安装 | 手动开关 |
| --- | --- | --- |
| IntelliJ IDEA / PyCharm 2026.2（262.*） | 设置 → 插件 → 齿轮 → 从磁盘安装插件，选择[中文 JAR](https://github.com/StandingWave0807/Habitat/releases/download/v2.13.1/Habitat-2.13.1.jar) 或 [English JAR](https://github.com/StandingWave0807/Habitat/releases/download/v2.13.1/Habitat-2.13.1-English.jar) | 工具 → Habitat → 显示代码说明 |
| VS Code 1.100 起的兼容版本 | 扩展 → 从 VSIX 安装，选择 [VSIX](https://github.com/StandingWave0807/Habitat/releases/download/v2.13.1/Habitat-2.13.1.vsix) | 命令面板 → Habitat → 显示或隐藏代码说明 |

解压 [Luma 示例](https://github.com/StandingWave0807/Habitat/releases/download/v2.13.1/Habitat-2.13.1-Luma.zip)，直接打开其中的 **Luma** 文件夹，再打开 `images/loader.py`。第 10、12、17 行各有一条说明。开关只影响当前项目或工作区，隐藏时保留已有说明。

从 2.8.0 升级后，独立侧栏和工程图窗口已移除。在 JetBrains 中右键选区打开 **Habitat**，在 VS Code 中使用命令面板。CLion、Rider 和 WebStorm 的验证范围见[兼容性记录](docs/Checks-2.13.1.md#编辑器验证)。

两端共用同一份说明。JetBrains 在代码上方显示多行说明，支持[原处提问](docs/Guide.md#在选区提问或改写)和源码注释互转。[VS Code](vscode/README.md) 使用 CodeLens、悬停和原生选择列表。模型操作会发送确认范围内的内容，可能产生用量。

[本机构建步骤](docs/Guide.md#从源码构建) · [2.13.1 验证范围与限制](docs/Checks-2.13.1.md) · [校验文件](https://github.com/StandingWave0807/Habitat/releases/download/v2.13.1/SHA256SUMS.txt)
