"""Build an offline viewer from the native component captures in two successful isolated runs."""
from pathlib import Path
import sys,base64,json

def encode(p):
    content=p.read_bytes()
    assert content.startswith(b'\x89PNG\r\n')
    return 'data:image/png;base64,'+base64.b64encode(content).decode('ascii')

py,idea,output=map(Path,sys.argv[1:])
images={}
for folder,ide in [(py,'py'),(idea,'idea')]:
    assert (folder/'result.txt').read_text(encoding='utf8').strip().endswith('PASS')
    for stage in ('scope','writing-task','paused-task','conflict-task'):
        for width in (252,360,460):
            images[f'{ide}-{stage}-{width}']=encode(folder/f'{stage}-{width}.png')
preview=Path('build/map/Habitat-map-PyCharm.png')
images['map']=encode(preview if preview.is_file() else Path('build/Habitat-map-PyCharm.png'))

page="""<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src data:; style-src 'unsafe-inline'; script-src 'unsafe-inline'">
<title>Habitat 1.0 · 从功能图到一次跨文件改动</title>
<style>
*{box-sizing:border-box}body{margin:0;color:#202636;background:#f5f6fa;font:15px/1.65 "Segoe UI","Microsoft YaHei UI",sans-serif}
main{max-width:1140px;margin:auto;padding:32px clamp(16px,4vw,56px)}header{display:flex;align-items:center;gap:12px;border-bottom:1px solid #dae0ea;padding-bottom:18px}
header b{font-size:19px;letter-spacing:-.5px}small,footer{font-size:12px;color:#616d85}header span{background:#e7eafa;color:#4656af;padding:2px 10px;font-size:12px;border-radius:10px}header small{margin-left:auto}
h1{font-size:clamp(24px,3vw,34px);line-height:1.35;letter-spacing:-1px;margin:22px 0 10px}p{margin:0 0 20px;color:#525f75}h2{font-size:20px;margin:16px 0 8px}
.grid{display:grid;grid-template-columns:minmax(265px,.89fr) minmax(348px,1.11fr);gap:clamp(25px,5vw,74px);align-items:start;padding:18px 0}
nav{display:grid;gap:9px;margin:24px 0}button,select{font:inherit;color:inherit;background:transparent;cursor:pointer;border:1px solid #d6dcea;border-radius:9px;padding:7px 11px}button:hover{background:#edf0fb}button:focus-visible,select:focus-visible{outline:3px solid #8091eb}
nav button{display:grid;grid-template-columns:2em 1fr;text-align:left;padding:14px 16px;line-height:1.45;gap:4px 8px;background:#fff;border-color:#e0e4eb}
nav small{grid-column:2;font-size:13px}nav b{font-size:15px}nav em{font:13px/1.6 Consolas,monospace;color:#7682a0}
nav button[aria-pressed=true]{background:#eaedff;border-color:#8f9feb;color:#394aae}
.toolbar{display:flex;align-items:center;justify-content:space-between;gap:6px;padding:0 0 16px;font-size:13px}
.toolbar button[aria-pressed=true]{background:#353d57;border-color:#353d57;color:white}
figure{margin:0;display:grid;justify-items:center;background:#e9edf5;border:1px solid #e0e5ef;border-radius:15px;padding:15px 12px;min-height:310px}
#shot{max-width:100%;height:auto;box-shadow:0 6px 25px #15204419;border-radius:7px}figcaption{text-align:center;color:#53617b;font-size:12px;margin-top:13px}
.evidence{padding:16px 0;border-top:1px solid #d6dce6}.nums{display:flex;gap:24px}strong{display:block;font-size:25px;font-weight:550;line-height:1.3}
details{margin:18px 0}summary{font-weight:bold;cursor:pointer;padding:10px 0}details img{max-width:100%;border:1px solid #d6dcea;border-radius:12px}
footer{padding-top:16px;border-top:1px solid #d6dcea}
@media(max-width:750px){main{max-width:560px;padding-top:18px}.grid{grid-template-columns:1fr;gap:14px}.toolbar{flex-wrap:wrap}nav{grid-template-columns:1fr 1fr;gap:6px;margin-top:12px}nav button{display:block;padding:10px}nav em{display:none}nav small{display:block;font-size:12px;margin-top:4px}.evidence{display:none}header small{display:none}h1{margin-top:0}}
</style></head><body><main>
<header><b>✧ Habitat</b><span>1.0 预览版</span><small>2026.12.13　 /　 JetBrains 原生侧栏</small></header>
<div class="grid"><section>
<h1>两处代码，一次改口</h1><p>你提出「满五件，整单减两元」。观察计价函数和入口如何依次修改，选一步看看当时的侧栏。</p>
<nav aria-label="工作阶段">
<button data-stage="scope"><em>01</em><b>从地图圈定范围</b><small>勾选入口显示和价格规则，核对发送的行号。</small></button>
<button data-stage="writing-task"><em>02</em><b>看着代码写进去</b><small>价格规则待核验，入口仍在撰写。</small></button>
<button data-stage="paused-task"><em>03</em><b>中途叫停</b><small>当前段还原。改口后，只继续剩下的入口。</small></button>
<button data-stage="conflict-task"><em>04</em><b>同时改到了同一行</b><small>单独的冲突用例。保留手写内容和完整候选。</small></button>
</nav>
<div class="evidence"><p>Python 和 Java 均已执行下列边界检查。</p><div class="nums"><div><small>4 件</small><strong>28 元</strong></div><div><small>5 件</small><strong>33 元</strong></div><div><small>6 件</small><strong>40 元</strong></div></div></div>
</section><section><div class="toolbar"><div><button data-ide="py">PyCharm</button> <button data-ide="idea">IntelliJ IDEA</button></div>
<select id="width" aria-label="侧栏宽度"><option value="252">窄屏 · 252</option><option value="360" selected>标准 · 360</option><option value="460">宽屏 · 460</option></select></div>
<figure><img id="shot" alt="原生侧栏"><figcaption id="caption" aria-live="polite"></figcaption></figure>
</section></div>
<details><summary>展开 Habitat 自身的功能图 · 9 个功能，36 处源码</summary><p>这是离线绘制的地图组件。源码包中可以从节点跳到具体实现。</p><img id="map" alt="Habitat 工程地图"></details>
<footer>本页只在本地切换图片。截图取自隔离的 IDE 测试实例，使用插件的真实界面和文档写入逻辑。测试回复由内存脚本提供，图中的会话编号是示例编号。没有向真实模型发请求。</footer>
</main>
<script>
const images=__IMAGES__;
let ide='py',stage='writing-task';
const width=document.querySelector('#width'),shot=document.querySelector('#shot');
function show(){
 document.querySelectorAll('[data-stage]').forEach(b=>b.setAttribute('aria-pressed',String(b.dataset.stage===stage)));
 document.querySelectorAll('[data-ide]').forEach(b=>b.setAttribute('aria-pressed',String(b.dataset.ide===ide)));
 shot.src=images[[ide,stage,width.value].join('-')];shot.width=Number(width.value);
 const label=document.querySelector('[data-stage][aria-pressed=true] b').textContent;
 shot.alt=(ide==='py'?'PyCharm 深色':'IntelliJ IDEA 浅色')+'  /  '+label+'  /  '+width.value+' px';
 document.querySelector('#caption').textContent=shot.alt;
}
document.querySelectorAll('[data-stage]').forEach(b=>b.onclick=()=>{stage=b.dataset.stage;show()});
document.querySelectorAll('[data-ide]').forEach(b=>b.onclick=()=>{ide=b.dataset.ide;show()});
document.getElementById('map').src=images.map;width.onchange=show;show();
</script></body></html>"""
output.write_text(page.replace('__IMAGES__',json.dumps(images,separators=(',',':'))),encoding='utf8')
