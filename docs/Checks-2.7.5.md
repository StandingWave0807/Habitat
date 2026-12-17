# Habitat 2.7.5 · 技术说明与验证

**空字节串也是一次缓存命中。** 在 [Luma 的加载器](../example-luma/images/loader.py#L12-L15) 中，只有 `None` 表示未命中。若把 `cached is not None` 改成 `if cached`，空字节串也会触发下载。

![PyCharm 中的常驻说明](evidence/2.7.5/luma-editor.png)

## 一条说明需要交代什么

首句给出这段实现能支持的结论。补充内容解释成立条件、例外或改动后能观察到的差异。Learn 用当前实现解释术语，Pro 优先写清契约与失败路径。两种模式对证据的要求相同。

| 事件 | 本次调用的行为 | 证据边界 |
| --- | --- | --- |
| 普通读取返回空字节串 | 命中缓存，直接返回 | 缓存命中不能证明图片格式有效 |
| 强制刷新时下载抛出异常 | 跳过写入，异常传给调用方 | 这一结果无法证明写入具有原子性 |
| 写入部分字节后抛出异常 | 加载器不执行回滚，显示回调也不会执行 | 测试注入了部分写入，证明该条件下可能读到残缺内容。具体文件系统故障仍需单独验证 |

核对 [写入顺序](../example-luma/images/loader.py#L17-L19)、[磁盘存储](../example-luma/storage.py#L17-L19) 和 [回归测试](../example-luma/test_loader.py#L45)。也可以[切换到代码翻译](evidence/2.7.5/luma-code.png)，或[从异常分支起草追问](evidence/2.7.5/luma-question.png)。

## 同一标准如何落到不同入口

- 新生成的常驻说明、分支和代码翻译都检查设问、引导语、空泛评价和无依据的测试结论。普通对话、手写内容和既有说明保持原样。
- 有逐句引用时，按引用行检查可识别的比较条件、简单返回值和异常处理声明。仅有关联范围时保留整段依据。规则只能识别部分明确矛盾，不能证明任意自然语言结论成立。
- [工程导读](evidence/2.7.5/reading-editor.png)从消息权限、写入版本和说明定位进入实现。计价回归样例保留了区分固定扣减与累加扣减的边界测试。[IDEA 草稿](evidence/2.7.5/idea-guide-draft.png)和 [PyCharm 翻译](evidence/2.7.5/pycharm-guide-code.png)使用离线脚本回复。

## 如何评估首稿稳定性

用[同一组源码与关键事实](../tests/guide-cases.json)独立收集多轮首稿。固定模型、阅读模式和输入范围，每轮单独评审。允许措辞不同，逐项检查事实、覆盖范围和是否需要人工改写。

```powershell
python -B tests/guide_review.py --template round1.json
python -B tests/guide_review.py --score round1.json
python -B tests/guide_review.py --compare round1.json round2.json round3.json
```

第一条命令创建空评审表。后两条读取已填写的评审表。比较结果按场景列出每轮都可直接采用的首稿、需要修改的轮次和遗漏的关键事实。脚本不调用模型。合成评分只用于检验统计逻辑，本版没有在线模型的首稿通过率。

## 验证记录

[IDEA](evidence/2.7.5/IDEA.txt) 与 [PyCharm](evidence/2.7.5/PyCharm.txt) 覆盖只读草稿、两版切换、手改与引用、重开、嵌入和撤销。[Luma](evidence/2.7.5/Luma.txt) 覆盖 6 项缓存测试及源码导航。[工程导读](evidence/2.7.5/Reading.txt)核对 3 个入口。[IDEA 结对](evidence/2.7.5/StudioIDEA.txt)和 [PyCharm 结对](evidence/2.7.5/StudioPyCharm.txt)检查更新后的验收与叫停流程。

隔离结对场景故意保留两个验收缺口。6 项缓存测试通过，其中 4 项对应本轮验收目标，另 2 项检查空字节串和部分写入。磁盘配额用例被跳过，多窗口并发刷新没有绑定用例，因此 6 项验收目标中只有 4 项得到验证。
