[![Habitat · 同一行代码，两个光标。点击下载 42.4 秒终剪版](docs/media/habitat.png)](https://github.com/StandingWave0807/Habitat/releases/download/v2.8.0/Habitat-2.8.0-Final.mp4)

**Habitat** 把 Codex 接入 IntelliJ IDEA 和 PyCharm 的原生编辑器。选中代码就地提问，跟着金色光标看它跨文件写入。想打断时，点正在修改的那一行。

**[下载插件 · 2.8.0](https://github.com/StandingWave0807/Habitat/releases/download/v2.8.0/Habitat-2.8.0.jar)**　·　[终剪版 · 42.4 秒](https://github.com/StandingWave0807/Habitat/releases/download/v2.8.0/Habitat-2.8.0-Final.mp4)　·　[互动版 · HTML](https://github.com/StandingWave0807/Habitat/releases/download/v2.8.0/Habitat-2.8.0-Interactive.html)　·　[下载 Luma 示例](https://github.com/StandingWave0807/Habitat/releases/download/v2.8.0/Habitat-2.8.0-Luma.zip)　·　[使用指南](docs/Guide.md)

用 Chrome 或 Edge 打开下载的互动版。影片在第 26 秒前停住时，点击行尾的金色 **Codex** 标记。

<details>
<summary><strong>快速预览 · 16 秒</strong>　从工程图到写入现场</summary>

![在 Habitat 中登录 Codex，从工程图定位源码、展开说明并提问，跟随光标跨文件写入，点击行尾停止。](docs/media/pairing.gif)

[下载 16 秒短片](https://github.com/StandingWave0807/Habitat/releases/download/v2.8.0/Habitat-2.8.0-Trailer.mp4)

画面取自隔离的 PyCharm，经过加速剪辑。模型输出与登录回调由离线脚本提供。三维光标与点按播放器为影片特效。

</details>

## 安装与构建

已验证 **Windows · IntelliJ IDEA 或 PyCharm · 构建号 `262.*`**。可在 **Help → About** 查看构建号。

1. [下载插件](https://github.com/StandingWave0807/Habitat/releases/download/v2.8.0/Habitat-2.8.0.jar)，在 **Settings → Plugins → ⚙ → Install Plugin from Disk…** 选择 JAR，无需解压。按 IDE 提示重启。
2. 打开可信工程，选择 **View → Tool Windows → Habitat**。只想看工程图和代码说明，可以点「稍后」。
3. 点击 **登录 Codex**。已有本机登录时直接沿用，需要授权时在浏览器完成。未安装 Codex CLI 时，按「安装指南」配置。可从 **⋯ → 登录与入门…** 重新打开引导。
4. 选中代码，右键 **向 Codex 提问…**，确认范围后发送。发送可能产生用量。登录本身不会创建会话或发送源码。

[版本说明与 SHA-256](https://github.com/StandingWave0807/Habitat/releases/tag/v2.8.0)　·　[从源码构建](docs/Guide.md#从源码构建)　·　[登录与验证](docs/Checks-2.8.0.md)

## 在同一份代码里协作

| 你想做什么 | 在 Habitat 里 |
| --- | --- |
| 理清一个功能 | 在工程图上选择节点，沿实现与测试跳到源码。 |
| 读懂一段实现 | 展开代码上方的说明，切换「Habitat 风格」与「代码翻译」。也可[转换为源码注释](docs/Guide.md#代码说明与源码注释的转换)。 |
| 跟随 Codex | 金色光标标出实际写入位置。离开后，可从侧栏恢复跟随。 |
| 中途改变方向 | 点击行尾的 **Codex** 停止写入。已完成的修改会保留，未完成的部分尝试还原。出现冲突时由你决定。 |
| 切换阅读方式 | **Learn** 说明执行过程和分支，**Pro** 优先展示依赖、变更影响与验证结果。 |

「工程读写」允许访问工程源码，包括未保存的内容。运行测试配置需另行授权。[查看权限与本地记录](docs/Guide.md#本轮运行权限)

## 用 Luma 试一次

[下载 Luma](https://github.com/StandingWave0807/Habitat/releases/download/v2.8.0/Habitat-2.8.0-Luma.zip) 并解压，用 PyCharm 打开包含 `app.py` 和 `.habitat` 的 **Luma** 目录。

从工程图进入「图片加载」，打开 [loader.py](example-luma/images/loader.py#L10-L19) 上方的说明。试着找出程序如何区分空字节串与缓存未命中，再从「实现与测试」跳到[对应的测试](example-luma/test_loader.py#L61-L67)。整个过程可以离线完成。

[源码导读](docs/Guide.md#源码导读)　·　[版本记录](docs/Guide.md#版本记录)　·　[反馈问题](https://github.com/StandingWave0807/Habitat/issues)
