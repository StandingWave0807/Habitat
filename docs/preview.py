"""Generate an offline gallery from two isolated Lab runs. No client scripts or outside resources."""
import base64
from pathlib import Path
import struct
import sys

def shot(folder, filename, title, text):
    b = (folder / (filename + ".png")).read_bytes()
    assert b.startswith(b"\x89PNG\r\n")
    width, height = struct.unpack(">II", b[16:24])
    raw = base64.b64encode(b).decode("ascii")
    return f"""<figure><figcaption><b>{title}</b><span>{text}</span></figcaption>
    <img loading="lazy" alt="{title}" width="{width}" height="{height}" src="data:image/png;base64,{raw}"></figure>"""

def view(folder, kind):
    first = shot(folder, "start-360", "从选中的代码开始", "核对文件与行号。Enter 发送，Shift + Enter 换行。")
    restored = shot(folder, "resume-360", "重开工程", "上次任务和文件位置已经恢复。测试最后还原了代码，所以会显示已还原。")
    pause = shot(folder, "pause", "我想叫停", "点写作光标，当场改口。明确要求重写后才继续。")
    decision = shot(folder, "extra" if (folder / "extra.png").exists() else "decision", "Codex 有疑问", "需要你做决定时，回答后接着工作。")
    write = shot(folder, "writing", "写到一半的原生编辑器", "这是叫停前的第一版要求，满五件打九折。停笔后改成了满五件减两元。")
    answer = shot(folder, "answer-360", "从解释回到实现", "点来源，查看本次真实读取的位置。")
    narrow = shot(folder, "start-252", "侧栏缩到 252 像素", "输入较长时，框内单独滚动。")
    atlas = shot(folder, "map", "工程地图", "打开完整画布，在推测的关系上继续讨论、连线或绑定具体代码。")
    return f"""<section class="{kind}"><div class="pair"><div>{first}</div><div class="stack">{decision}{pause}</div></div>
    {write}<div class="pair">{answer}{restored}</div>{atlas}<div class="narrow">{narrow}</div></section>"""

html = """<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; img-src data:">
<title>Habitat 0.7 · 现场预览</title><style>
*{box-sizing:border-box}
body{margin:0;background:#f3f5fa;color:#222938;font:15px/1.65 "Segoe UI","Microsoft YaHei UI",sans-serif}
main{max-width:918px;margin:auto;padding:42px clamp(18px,5vw,52px) 62px}
h1{margin:0;letter-spacing:-1px;line-height:1.4;font-size:30px}
small{font-weight:550;color:#636bd1;font-size:16px;letter-spacing:0}
p,span{color:#606d82}p{margin:8px 0 22px}
input{position:absolute;opacity:0}
label{display:inline-block;padding:7px 13px;background:#e4e8f1;margin:0 5px 8px 0;border-radius:8px;font-size:14px;font-weight:550;cursor:pointer}
input:checked+label{background:#505fd0;color:white}
input:focus-visible+label{outline:2px solid #818bed;outline-offset:2px}
#py:checked~.idea,#idea:checked~.py{display:none}
.pair{display:grid;grid-template-columns:1fr 1fr;gap:0 42px;align-items:start}
.stack{display:grid;gap:12px}
figure{margin:30px 0 0}
figcaption{margin-bottom:13px}b{display:block;font-size:17px}span{display:block;font-size:13px;margin-top:3px}
img{display:block;max-width:100%;height:auto;border-radius:10px;box-shadow:0 0 0 1px #48546b1c,0 10px 24px #23294610}
.narrow img{width:252px}.stack img{width:94%}
footer{border-top:1px solid #8894ac55;margin-top:38px;padding-top:20px;color:#697790;font-size:13px}
@media(max-width:700px){.pair{display:block}.pair img{max-width:min(100%,390px)}main{max-width:466px;padding-top:22px}.stack{gap:0}label{font-size:13px;padding:6px 9px}}
@media(prefers-color-scheme:dark){body{background:#16181e;color:#e4e7f0}p,span,footer{color:#a9b3c6}small{color:#a1acfc}label{background:#2c3039}}
</style><main><h1>Habitat <small>0.7</small></h1><p>两次隔离测试里的真实 IDE 组件。切换主题，看看选中代码、提问和叫停时的样子。</p>
<input type="radio" name="sample" id="py" checked><label for="py">PyCharm · 深色</label>
<input type="radio" name="sample" id="idea"><label for="idea">IntelliJ IDEA · 浅色</label>"""
if __name__=="__main__":
    py, idea, output = map(Path, sys.argv[1:])
    output.write_text(html + view(py, "py") + view(idea, "idea") +
        "<footer>图片来自测试扩展对原生组件的绘制。侧栏按指定宽度排版，编辑器只截取写作区域。演示使用合成样例，测试代码代为回答。图中的控件为静态图像。</footer></main></html>", encoding="utf-8")
