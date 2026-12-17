# Habitat 2.7.2 · 侧栏与验收

| 工程图 · PyCharm | 验收 · IntelliJ IDEA |
| --- | --- |
| ![Luma 的图片加载与两条依赖](evidence/2.7.2/luma-pro-map-360.png) | ![验收条保留每项目标的文字状态](evidence/2.7.2/idea-pro-receipt-360.png) |

## 在同一处写问题、看代码、核对结果

- **工程图**　Pro 的空会话有足够高度时，节点分开展示名称、状态与文件名。点击节点查看功能，Shift 点击直达源码。侧栏保留局部关系，右上角可以展开完整画布。对照 [206](evidence/2.7.2/luma-pro-map-206.png)、[252](evidence/2.7.2/luma-pro-map-252.png) 和 [460](evidence/2.7.2/luma-pro-map-460.png) 三种宽度。
- **输入框**　两种模式都从一行开始，长草稿在框内滚动。[引用代码时](evidence/2.7.2/idea-confirm-360.png)，文件与行号单独显示。文件名过长时优先保留行号，悬停可查看完整内容。
- **工程簿**　当前页签用下划线标识。Pro 的[依赖与影响范围](evidence/2.7.2/luma-pro-flow-360.png)在空间充足时把名称和补充信息放在同一行，窄栏自动换回上下排列。
- **验收**　Pro 的分段条按下方目标的顺序显示本次运行结果。图中有四项通过、一项跳过、一项未验证。只要有目标缺少证据，整组就不能算通过。点[详情](evidence/2.7.2/pycharm-pro-details-360.png)查看用例和版本。查看历史或源码已变化时隐藏分段条。

## 验证范围

[IDEA](evidence/2.7.2/IDEA.txt) 和 [PyCharm](evidence/2.7.2/PyCharm.txt) 在 Windows 262 系列隔离环境中检查控件宽度、草稿滚动、模式切换、原生跟随与叫停。两套 IDE 分别在 Learn 和 Pro 打开模型弹窗，检查读取模型列表期间的按钮归属。Pro 额外核对按钮坐标。[Luma](evidence/2.7.2/Luma.txt) 检查四个节点在四种宽度下不重叠、中心点击命中正确节点。[Habitat 源码副本](evidence/2.7.2/Reading.txt) 检查导读跳转和浮现说明。

[IDEA 结对](evidence/2.7.2/StudioIDEA.txt) 和 [PyCharm 结对](evidence/2.7.2/StudioPyCharm.txt) 用固定回复触发本地失败、修复和复测，逐项对比验收条与运行记录。另运行两套 SDK 的离线测试、讲解规则自测、Luma 单测和本机回环协议检查。没有调用在线模型，也未做真人可用性测试。

[安装包 SHA-256](evidence/2.7.2/sha256.txt) · [上一版界面](Checks-2.7.1.md)
