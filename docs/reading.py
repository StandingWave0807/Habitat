"""Handwritten maintenance notes for the distribution. Never read the developer's private .habitat."""
from pathlib import Path
import hashlib
import json
import re

ROOT = Path(__file__).resolve().parent.parent

# Each entry names a source, its related implementation files and relevant offline checks.
# "Related" does not assert call direction or that a test has run.
MODULES = {
    "NoteLayer": ("编辑器说明", "编辑器只展示当前文件能定位的说明。异步计算结束时，文件或版本已变化的结果会被丢弃。",
                  "ProjectNotes ReadingLens GuideText", "EditorLayoutTest MapLinksTest"),
    "ProjectNotes": ("说明存储", "每条说明关联到文件内的一段原文。同一段文字出现多次时，旧说明需要人工核对。",
                     "SourceIndex NoteTrail ReviewNotes", "ReadingTest GuidePacketTest"),
    "SourceIndex": ("原文定位", "行号用于缩小查找范围。只有唯一匹配的原文可以恢复位置，重复片段不能依靠旧行号消除歧义。",
                    "ProjectNotes", "MapLinksTest"),
    "NoteTrail": ("复核线索", "保存少量代表行的摘要，供原文变化后查找候选范围。候选范围不能直接替换旧位置。",
                  "ReviewNotes SourceIndex", "GuidePacketTest"),
    "ReadingLens": ("源码依据", "行号指向说明引用的源码。测试链接仅表示已有的关联，打开链接不会执行测试。",
                    "NoteLayer AtlasData", "EditorLayoutTest MapLinksTest"),
    "ReviewNotes": ("重新关联", "核对说明时保留原文和原记录。提交新的关联范围前，再检查选区和文档版本。",
                    "NoteConversion NoteTrail", "GuidePacketTest"),
    "NoteConversion": ("注释转换", "移动注释会同时改变源码和说明文件。撤销时只恢复本次操作涉及的记录。",
                       "ProjectNotes GuideDraft", "NoteConversionTest"),
    "AtlasData": ("跨文件索引", "读取旧版 atlas.json 中的显式关联。索引缺失时，当前文件的说明仍可单独读取。",
                  "SourceIndex NoteLayer", "MapLinksTest"),
    "GuideText": ("编辑器排版", "说明沿用代码字号和主题色。中英文与行内标识符一起测量，换行和点击位置来自同一次排版。",
                  "NoteLayer Ink", "EditorLayoutTest TypographyTest"),
    "Ink": ("排版", "测量和绘制使用相同的字体与换行结果。改变字号时，需同时核对文字边界和点击范围。",
            "NoteLayer", "TypographyTest EditorLayoutTest"),
    "Reply": ("答复排版", "只显示文本及有限的行内样式。围栏内的代码保留缩进和标点，外部资源不会被加载。",
              "Ink EditorQuestions", "TypographyTest"),
    "EditorContext": ("选区快照", "提问发送选中的文本，说明按整行原文定位。切换文件或修改文档会使快照失效。",
                      "ProjectFiles", "EditorSurfaceTest"),
    "EditorQuestions": ("原处提问", "提问只附带相对路径、起始行和所选文字。未选择代码时使用光标所在行，结果不自动保存为说明。",
                        "EditorContext EditorRequest Reply", "EditorSurfaceTest IdentityTest"),
    "EditorRequest": ("请求生命周期", "每个工程一次只处理一个编辑器请求。选区失效或弹窗关闭时，停止当前请求并丢弃迟到的答复。",
                      "Session GuideActions", "IdentityTest"),
    "GuideDesk": ("生成说明", "说明和代码翻译共用一次生成请求。保存前可以分别编辑，未保存的草稿不会覆盖现有记录。",
                  "GuideDraft EditorRequest NoteConversion", "ReadingTest GuideQualityTest"),
    "GuideDraft": ("草稿校验", "草稿引用的行号必须落在选区内。补写代码翻译时保留已有说明。",
                   "GuidePolicy GuideEvidence", "GuideQualityTest ReadingTest"),
    "GuidePolicy": ("表述规范", "检查可从源码直接核对的条件、返回值与异常类型。通过检查不能证明说明的全部结论成立。",
                    "GuideEvidence GuidePacket", "GuideQualityTest"),
    "GuideEvidence": ("局部事实", "比较说明与引用位置附近能识别的条件和结果。无法判定的表达式仍需读者核对。",
                      "GuidePolicy", "GuidePacketTest GuideQualityTest"),
    "GuidePacket": ("结构化答复", "补写与改写使用相同的说明格式。改写还必须给出替换后的源码，并以新代码的局部行号引用依据。",
                    "GuidePolicy GuideEvidence", "GuidePacketTest"),
    "GuidePass": ("批量补写", "先列出符合条件的已保存源码，确认范围后串行补写。每批写回前重新检查源码，变更过的内容不使用旧答复。",
                  "GuidePacket ProjectFiles ProjectNotes", "GuidePacketTest ProjectFilesTest"),
    "GuideActions": ("补写范围", "选择文件、目录或工程后，先核对待发送范围和请求数。取消确认不会发起生成请求。",
                     "GuidePass Session", "GuidePacketTest"),
    "GuideRevision": ("选区改写", "只允许改写完整选区或空文件。应用前再次检查原文，源码与说明使用同一撤销操作。",
                      "GuidePacket NoteConversion", "GuidePacketTest"),
    "ProjectFiles": ("文件范围", "按工程相对路径筛选源码，跳过隐藏目录、构建产物、敏感文件名和链接。读取时再次检查文件身份。",
                     "GuidePass", "ProjectFilesTest"),
    "Session": ("工程会话", "同一工程复用已绑定的会话。恢复失败会结束本次请求，不会自动新建对话或重发。",
                "Models CodexLogin", "IdentityTest ModelsTest LoginTest"),
    "Models": ("模型选择", "模型目录来自本机 Codex。工程偏好只保存服务、模型和推理强度的标识。",
               "Session HabitatSettings", "ModelsTest"),
    "CodexLogin": ("登录", "登录通过本机 Codex 和浏览器完成。只接受允许的官方授权地址，不会为登录新建会话。",
                   "HabitatSettings Session", "LoginTest"),
    "HabitatSettings": ("工程设置", "阅读方式和模型按工程保存。界面语言在重启后生效，打开设置本身不会发起模型请求。",
                        "Lang Models CodexLogin", "EnglishTest EditorSurfaceTest"),
    "Lang": ("界面语言", "插件启动时确定界面语言。翻译仅用于预设文字，源码、手写说明和模型答复保持原文。",
             "English", "EnglishTest"),
    "English": ("英文文案", "未收录的界面文字保留原文。新增菜单项时需同时核对英文界面和按钮宽度。",
                "Lang", "EnglishTest EditorSurfaceTest"),
}

# Section labels are tied to complete method bodies. Every citation uses a unique source marker.
SECTIONS = [
    ("NoteLayer", "void update()", "切换文件后，仅将仍属于当前文档的结果提交到编辑器。", [
        ("var snapshot=d.getImmutableCharSequence()", "固定本次读取的文本版本。"),
        ("var list=ProjectNotes.locate(", "在同一文件中重新定位原说明。"),
        ("d.getModificationStamp()!=version", "版本变化时放弃结果，等待新的读取。"),
        ("display(frame,note)", "在对应代码上方显示说明。")]),
    ("NoteLayer", "private void openLink(", "跨文件跳转前先核对目标原文。位置变化可以恢复，原文失效或出现重复则拒绝跳转。", []),
    ("NoteLayer", "static void addLinks(", "同一功能的测试集中为一个入口。推测的关系不进入跨文件链接。", []),
    ("EditorQuestions", "private void submit(", "提交前核对当前选区。只有成功收到答复后才清空输入框。", []),
    ("EditorRequest", "void start(", "本机连接建立期间选区仍可能变化，发送前需要重新检查。", [
        ("session.prepare(this)", "首次发送前检查本机登录状态。"),
        ("!TrustedProjects.isProjectTrusted(", "再次核对工程信任和选区。"),
        ("session.run(prompt,this)", "当前请求只发送一次。")]),
    ("Session", "private void connect(", "工程已有绑定时只能恢复原会话。恢复结果的标识不一致时拒绝继续。", []),
    ("Session", "private String exchange(", "会话中来自旧版本的工具调用会被拒绝，不能借此读取或改写工程。", []),
    ("GuidePass", "static void run(", "每批请求独立核对源码。中途停止时，已经保存的前几批说明仍然有效。", []),
    ("GuideDraft", "static Note destination(", "新增或重新关联说明前，拒绝指向不唯一原文的范围。", []),
    ("GuideRevision", "static void start(", "确认请求后先获取替换内容。只有原选区仍有效时才提交源码和说明。", [
        ("var result=GuidePass.request", "同一轮取得替换代码及其说明。"),
        ("revision=GuidePacket.revision", "核对新代码中的引用位置。"),
        ("var merged=NoteConversion.revise", "将源码和说明纳入同一次修改。")]),
    ("ProjectNotes", "static Set<Note> replaced(", "改写只能替换完整落在旧选区内的说明，不能顺带移除包含该选区的外层说明。", []),
    ("ProjectNotes", "static List<Anchor> relatedTests(", "用当前说明或上层说明的摘要查找已记录的测试，按文件和原文去重。", []),
    ("ProjectNotes", "synchronized void requireUnchanged(", "保存前比较磁盘内容，避免覆盖其他编辑器刚写入的说明。", []),
    ("ProjectFiles", "static void safePath(", "逐级检查文件路径。隐藏目录、符号链接和工程外的目标都不能作为请求来源。", []),
    ("NoteConversion", "static ProjectNotes.Merged revise(", "更新受保护的说明失败时，对应的源码替换也不能单独生效。", []),
    ("GuidePacket", "static Revision revision(", "替换文本的引用行号从 1 开始。定位到文件时需加上选区前面的行数。", []),
    ("EditorContext", "static Selection capture(", "单次选择最多包含 12000 个字符。空白选区和不支持的文件不会形成请求快照。", []),
    ("GuideDesk", "void generate(", "补写翻译时沿用已保存的说明。用户选定的写作范例只附加到新说明请求中。", []),
    ("SourceIndex", "Map<Anchor,Result> resolveAll(", "批量查找同一文件里的原文。出现多个匹配时，原行号也不能证明哪一处是目标。", []),
    ("NoteTrail", "static NoteTrail capture(", "保存代表行的摘要和外层条件线索，复核时无需保存整段旧源码。", []),
]


def lines(path):
    return (ROOT/path).read_text(encoding="utf-8-sig").splitlines()


def unique(code, predicate, label):
    found = [n for n, line in enumerate(code) if predicate(line)]
    if len(found) != 1:
        raise ValueError((label, found))
    return found[0]


def location(path, code, start, end, title=""):
    block = "\n".join(code[start:end+1])
    return dict(path=path, first=start+1, last=end+1, label=title,
                digest=hashlib.sha256(block.encode("utf-8")).hexdigest())


def header(path, title):
    code = lines(path)
    end = unique(code, lambda s: re.match(r"^(?:public |final )*(?:class|record|enum|interface) ", s), path)
    return location(path, code, 0, end, title)


def authored():
    """Contents are part of this distribution, never inferred from the running project."""
    entries = [dict(anchor=header("src/"+k+".java", title), text=text, logic=[])
               for k, (title,text,_,_) in MODULES.items()]
    for name, start, text, steps in SECTIONS:
        path = "src/"+name+".java"
        code = lines(path)
        top = unique(code, lambda s: s.startswith("    "+start), (path,start))
        bottom = next(i for i in range(top+1,len(code)) if code[i]=="    }")
        body = code[top:bottom+1]
        item = dict(anchor=location(path,code,top,bottom), text=text, logic=[s for _,s in steps])
        if steps:
            item["evidence"] = [1]+[1+unique(body,lambda s: needle in s,needle) for needle,_ in steps]
        entries.append(item)
    return entries


def reading():
    entries = authored()
    luma = json.loads((ROOT/"example-luma/.habitat/project.hab").read_bytes())
    for item in luma["notes"]:
        item["anchor"]["path"] = "example-luma/"+item["anchor"]["path"]
        entries.append(item)
    seen = set()
    for item in entries:
        a = item["anchor"]
        key = a["path"], a["digest"]
        if key in seen:
            raise ValueError(("duplicate anchor",key))
        seen.add(key)
        code = lines(a["path"])
        if location(a["path"],code,a["first"]-1,a["last"]-1)["digest"] != a["digest"]:
            raise ValueError(("stale element",a))
    return json.dumps(dict(format="habitat.notes",version=1,notes=entries),ensure_ascii=False,indent=2)+"\n"
