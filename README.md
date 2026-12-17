[![Habitat · 同一行代码，两个光标。在 IntelliJ IDEA 和 PyCharm 中跟随 Codex 写入。点击查看 28 秒离线演示。](docs/media/habitat.png)](docs/media/pairing.gif)

**Habitat** 是一款 IntelliJ IDEA 和 PyCharm 插件。在原生编辑器里选中代码提问，跟随 Codex 跨文件写入，或在它正在修改的那一行停下任务。

**[下载插件 · 2.7.6](https://github.com/StandingWave0807/Habitat/releases/download/v2.7.6/Habitat-2.7.6.jar)**　·　[下载 Luma 示例](https://github.com/StandingWave0807/Habitat/releases/download/v2.7.6/Habitat-2.7.6-Luma.zip)　·　[版本说明与 SHA-256](https://github.com/StandingWave0807/Habitat/releases/tag/v2.7.6)　·　[使用指南](docs/Guide.md)

<details>
<summary><strong>观看 28 秒演示</strong>　预览和导出共用一次下载，取消预览会怎样？</summary>

<p align="center">
  <img src="docs/media/pairing.gif" width="450" alt="金色光标从 pool.py 移到 transport.py。点击行尾的 Codex 标记后，保留了 shield(task)，共享请求的参数恢复原样。">
</p>

预览和导出正在等待同一张图片。`pool.py` 用 `asyncio.shield` 隔离预览的取消信号，让导出继续等待。接下来，金色光标移到 `transport.py`。如果把两秒超时加在共享请求上，导出也会受影响。

点击行尾的 **Codex** 停止任务。这次没有冲突，`pool.py` 的修复保留，`transport.py` 未完成的修改已还原。发生冲突时，可在 IDE 中对照当前内容与候选修改。

停止后用模拟 HTTP 请求运行了 4 项测试，验证请求复用、取消隔离、失败重试和不同地址的独立请求。

演示由隔离环境中的 PyCharm 截图剪辑而成。模型输出由离线脚本提供，文件标签、位置标注、指针与字幕用于讲解。

</details>

## 安装与构建

已验证的环境为 **Windows · IntelliJ IDEA 或 PyCharm · 构建号 `262.*`**。在 **Help → About** 查看 IDE 构建号。

1. 下载 [Habitat-2.7.6.jar](https://github.com/StandingWave0807/Habitat/releases/download/v2.7.6/Habitat-2.7.6.jar)，无需解压。
2. 在 **Settings → Plugins → ⚙ → Install Plugin from Disk…** 选择 JAR，按提示重启 IDE。
3. 打开工程，选择 **View → Tool Windows → Habitat**。

阅读工程图和已有说明无需登录。提问与改写使用[本机已登录的 Codex](docs/Guide.md#开始结对)，发送请求可能产生用量。开发者可[从源码构建](docs/Guide.md#从源码构建)。

## 用 Luma 读懂一次缓存命中

解压 [Luma 示例](https://github.com/StandingWave0807/Habitat/releases/download/v2.7.6/Habitat-2.7.6-Luma.zip)，用 PyCharm 打开包含 `app.py` 和 `.habitat` 的 **Luma** 目录。

**缓存中只有空字节串，程序会重新下载图片吗？**

打开 [images/loader.py](example-luma/images/loader.py#L10-L19)，查看 `load_image` 上方的说明。常规读取只在缓存返回 `None` 时下载。`b""` 是已缓存的结果，因此会直接返回。沿工程图查找实现与测试，或查看[验证空字节串的用例](example-luma/test_loader.py#L61-L67)。

| 在编辑器中 | 操作 |
| --- | --- |
| 询问一段实现 | 选中代码，右键选择「向 Codex 提问…」，确认发送范围。 |
| 跟随与停止 | 金色光标标出写入位置。点击行尾的 **Codex** 可停止任务。 |
| 维护说明 | 在「Habitat 风格」与「代码翻译」之间切换，也可以将说明[转换为源码注释](docs/Guide.md#代码说明与源码注释的转换)。 |
| 选择阅读方式 | **Learn** 说明执行过程和分支，**Pro** 优先展示依赖、变更影响与验证结果。 |

「工程读写」允许访问工程源码，包括未保存的内容。运行测试配置需另行授权。[查看权限与本地记录](docs/Guide.md#本轮运行权限)

[使用指南](docs/Guide.md)　·　[开发导读](docs/Guide.md#源码导读)　·　[版本记录](docs/Guide.md#版本记录)　·　[离线测试](docs/Checks-2.7.6.md)　·　[反馈问题](https://github.com/StandingWave0807/Habitat/issues)
