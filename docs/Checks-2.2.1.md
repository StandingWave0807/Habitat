# Habitat 2.2.1 · 在侧栏里读代码

| PyCharm 深色 | IntelliJ IDEA 浅色 |
| --- | --- |
| ![深色侧栏](evidence/2.2.1/dark.png) | ![浅色侧栏](evidence/2.2.1/light.png) |

## 四轮调整

1. 输入框用细边提示焦点。提问、改写和结对共用一组开关。深色界面的发送按钮用浅金，浅色用松绿，叫停用珊瑚色。
2. [就地提问](evidence/2.2.1/inline.png)和[写说明](evidence/2.2.1/draft.png)把文件名和行号放在右上方。两种读法可以直接切换，分别保留草稿。
3. 原先话题行的自然宽度会把源码跳转按钮推到可见范围之外。现在标题、位置、次数分列，缩窄时优先保留行号和跳转按钮。悬停可见完整文件名。[看窄栏](evidence/2.2.1/narrow.png)。
4. [首页](evidence/2.2.1/welcome.png)把四个入口收在一起。单节点地图自动缩小。展开话题时，列表高度根据侧栏剩余空间调整。手动折叠对话后，地图仍可占用余下空间。

## 复核方法

- 运行 `./build.ps1`、`./test.ps1 -WithMap` 和 `python -B example-luma/test_loader.py`。核对说明、源码定位、会话绑定、模型切换和编辑回退。
- 在隔离的 [IDEA](evidence/2.2.1/IDEA.txt) 与 [PyCharm](evidence/2.2.1/PyCharm.txt) 中用固定回复运行 OfflineProject。Capture 在 206、252、360 和 460 像素下检查首页和话题。确认模式与发送按钮无重叠、长输入可滚动、源码跳转不出界，展开列表后仍能读回答。超长文件名使用独立排版断言。
- [打开 Habitat](evidence/2.2.1/Reading.txt) 与 [Luma](evidence/2.2.1/Luma.txt) 检查说明、导航与返回。ModeContext 使用本机回环响应。Studio 在两个隔离环境中复核同一绑定、停止和按轮授权。

截图来自测试工程。账号状态、模型和问答均为固定数据，未向线上模型发送请求。验证范围覆盖两套 IDE 的默认明暗主题。自定义主题与其他系统缩放比例尚未逐项验证。

[安装包校验值](evidence/2.2.1/sha256.txt) · [模型接入](Checks-2.2.0.md)
