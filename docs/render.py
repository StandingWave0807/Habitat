"""Render project notes as a single offline HTML. Usage: python docs/render.py build/Guide.html"""
from pathlib import Path
from html import escape, unescape
from markdown_it import MarkdownIt
import base64
import re
import sys

HERE = Path(__file__).resolve().parent
MD = MarkdownIt("commonmark", {"html": False}).enable("table")


def page(filename, key):
    body = MD.render((HERE / filename).read_text(encoding="utf-8-sig"))
    body = re.sub(r'href="(?:\./)?(Decisions|Habitat)\.md(?:#[^"]*)?"',
                  lambda m: 'href="#' + ('decisions' if m[1] == 'Decisions' else 'design') + '"', body)
    body = body.replace('href="Goal-1.1.0.md"','href="#goal"').replace('href="Checks-1.1.0.md"','href="#previous"')
    body = body.replace('href="Checks-1.1.1.md"','href="#checks"')
    body = body.replace('href="Goal-1.0.1.md"','href="#baseline"').replace('href="Checks-1.0.1.md"','href="#design-15"')
    if key in ("checks","previous"):
        version="1.1.1" if key=="checks" else "1.1.0"
        for name in ("sidebar","editor"):
            file = f"evidence/{version}/{name}.png"
            encoded = base64.b64encode((HERE/file).read_bytes()).decode("ascii")
            body = body.replace(f'src="{file}"', f'class="{name}" src="data:image/png;base64,{encoded}"')
        body = re.sub(r'<p>(<img [^>]+>)</p>\s*<p>(<img [^>]+>)</p>',r'<div class="shots">\1\2</div>',body)
    parts = re.split(r'<h2>(.*?)</h2>', body)
    out = [f'<article id="{key}">', parts[0]]
    toc, options = [], []
    for i in range(1, len(parts), 2):
        title = parts[i]
        number = (i + 1) // 2
        anchor = f'{key}-{number}'
        name = unescape(re.sub(r'<[^>]+>', '', title))
        name = escape(re.sub(r'^(?:[一二三四五六七八九十]+、|[\d]+[.、]\s+)', '', name))
        toc.append(f'<a href="#{anchor}"><span>{number:02d}</span>{name}</a>')
        options.append(f'<option value="{anchor}">{name}</option>')
        out.append(f'<section id="{anchor}"><h2>{title}</h2>{parts[i+1]}</section>')
    out.append('</article>')
    links = f'<div class="index" data-view="{key}"><p>快速跳转</p>{"".join(toc)}</div>'
    select = (f'<select aria-label="跳转章节" data-view="{key}">'
              f'<option value="{key}">跳转章节</option>{"".join(options)}</select>')
    return ''.join(out), links, select


STYLE = """
:root{--bg:#f7f8fa;--paper:#fff;--ink:#1c2938;--text:#344255;--sub:#596778;--rule:#dde3e8;--green:#11665d;--light:#e6f4f0;--alert:#945622;--note:#fff1df;--gap:26px;--top:74px}
@media(prefers-color-scheme:dark){
:root{color-scheme:dark;--bg:#15191f;--paper:#1e242c;--ink:#f0f4fa;--text:#d4ddea;--sub:#abb9cc;--rule:#343e49;--green:#89ddc5;--light:#213e3d;--alert:#ffc68e;--note:#473629}}
*{box-sizing:border-box}
[hidden]{display:none!important}
html{scroll-padding-top:calc(var(--top) + 17px)}
body{margin:0;background:var(--bg);color:var(--text);font:15px/1.85 "Segoe UI","PingFang SC","Microsoft YaHei",sans-serif}
a{color:var(--green);text-underline-offset:4px}
header{position:sticky;top:0;background:var(--paper);border-bottom:1px solid var(--rule);z-index:3}
.head,.shell{max-width:1210px;margin:auto;padding-inline:var(--gap)}
.head,.logo,nav,.controls,.search{display:flex;align-items:center}
.head{height:var(--top);gap:33px}
.logo{font:650 21px "Segoe UI",sans-serif;letter-spacing:-.6px;gap:11px;color:var(--ink)}
.logo svg{width:29px;height:29px}
nav{height:100%;gap:22px}
nav a{display:grid;align-items:center;height:100%;border-bottom:3px solid transparent;padding:3px 2px 0;text-decoration:none;font-size:15px;color:var(--sub)}
nav a[aria-current]{border-color:var(--green);color:var(--green);font-weight:650}
.controls{gap:10px;margin-left:auto;min-width:0}
.search,select{color:var(--sub);background:var(--bg);border:1px solid var(--rule);border-radius:7px;padding:0 11px;min-width:0;height:38px;font-size:14px}
.search:focus-within,:focus-visible{outline:2px solid var(--green);outline-offset:2px}
.search svg{width:17px;height:17px;margin-right:7px;flex:none}
.search input{border:0;background:transparent;font:inherit;min-width:0;width:186px;outline:0;color:var(--ink)}
input::placeholder{color:var(--sub)}
select{display:none}
.shell{display:grid;grid-template-columns:222px minmax(0,1fr);gap:36px;align-items:start;padding-block:37px 90px}
aside{position:sticky;top:calc(var(--top) + 20px);max-height:calc(100dvh - var(--top) - 45px);overflow:auto}
.index p,.label{font-size:12px;letter-spacing:1px;color:var(--sub);margin:0 0 12px;font-weight:600}
.index a{display:flex;gap:12px;text-decoration:none;font-size:14px;line-height:1.5;padding:9px 6px 9px 0;color:var(--text)}
.index span{font:12px/21px Consolas,monospace;color:var(--green)}
.index a:hover,.index a.now{color:var(--green);font-weight:600}
aside footer{margin-top:20px;padding-top:16px;border-top:1px solid var(--rule);font-size:13px;color:var(--sub)}
aside footer a{display:inline-block;margin:10px 18px 0 0}
main{min-width:0;overflow-wrap:anywhere}
h1,h2,h3{color:var(--ink);line-height:1.45;text-wrap:pretty}
h1{font-size:clamp(23px,2.1vw,29px);letter-spacing:-.5px;margin:0 0 10px}
h2{font-size:19px;margin:32px 0 13px}
h3{font-size:16px;margin:20px 0 7px}
article>p{color:var(--sub);margin:7px 0 0}
#count{display:block;color:var(--green);font-size:14px}
#count:empty{display:none}
table{border-spacing:0;width:100%;background:var(--paper);border-radius:10px;overflow:hidden;border:1px solid var(--rule);font-size:14px;line-height:1.75}
th,td{text-align:left;vertical-align:top;padding:14px 13px}
th{font-size:13px;font-weight:600;color:var(--sub);padding-block:10px}
td{border-top:1px solid var(--rule)}
#decisions tbody tr:target,tbody tr:hover{background:var(--light)}
#decisions td:first-child{font:600 14px/1.75 Consolas,monospace;color:var(--green);width:57px}
#decisions td:nth-child(2){color:var(--green);font-size:13px;font-weight:600;width:115px}
#decisions td:nth-child(3){font-weight:600;color:var(--ink);width:28%}
#decisions #q31 td:nth-child(2){color:var(--alert)}
#decisions td:first-child a{text-decoration:none}
.shots{display:grid;grid-template-columns:1.43fr 1fr;align-items:start;gap:14px;margin:24px 0}
.shots img{width:100%;border-radius:10px;display:block;box-shadow:0 4px 22px #0002}
details{margin-top:28px}summary{color:var(--green);cursor:pointer}
#goal td:first-child{white-space:nowrap;color:var(--green);font-weight:600}
#checks td:first-child{font-weight:600;color:var(--ink);min-width:95px}
@media(max-width:600px){.shots{grid-template-columns:1fr}.sidebar{max-width:360px;justify-self:center}}
#design p{margin-block:10px}
#design section{padding-bottom:8px;border-bottom:1px solid var(--rule)}
#design table{margin-block:16px}
#design table td:first-child{color:var(--ink);font-weight:600;min-width:96px}
pre,blockquote{margin:16px 0;padding:15px 18px;background:var(--paper);border:1px solid var(--rule);border-radius:8px}
blockquote{border-left:3px solid var(--green);padding-block:6px}
code{font:14px/1.7 Consolas,monospace}
pre{overflow:auto}
ul,ol{padding-left:1.5em}
li+li{margin-top:.5em}
@media(max-width:970px){
:root{--gap:18px}
aside{display:none}.shell{display:block;padding-block:24px 54px}
select{display:block;width:112px;flex-shrink:0}.head{gap:20px}nav{gap:14px}.search input{width:158px}
}
@media(max-width:720px){
:root{--top:108px;--gap:15px}
.head{display:grid;grid-template-columns:1fr auto;grid-template-rows:53px 47px;gap:0}
.logo{font-size:19px;gap:7px}.logo svg{width:24px;height:24px}
.controls{grid-column:1/-1;margin:0}select{margin-left:auto}.search,.search input{width:100%}
nav a{font-size:14px}
h1{font-size:22px}h2{font-size:18px;margin-top:25px}
article>p{font-size:14px}
table,tbody{display:block}thead{display:none}
tbody tr{display:grid;border-top:1px solid var(--rule);padding:14px 15px;row-gap:5px}
tbody tr:first-child{border-top:0}
td{display:block;border:0;padding:0}
#decisions tbody tr{grid-template-columns:auto 1fr;column-gap:12px}
#decisions tbody td:nth-child(n){width:auto}
#decisions td:nth-child(n+3){grid-column:1/-1}
#decisions td:first-child:before{content:"Q"}
#decisions td:nth-child(3){font-size:15px}
article:not(#decisions) td:before{content:attr(data-col);color:var(--green);font-size:12px;margin-right:10px}
}
@media(max-width:375px){
:root{--gap:11px}nav{gap:7px}nav a{font-size:13px}.head{gap:6px}.logo{font-size:16px;gap:4px}.logo svg{width:19px;height:19px}
.search{font-size:13px;padding:0 7px}select{width:98px;padding:0 5px}
}
@media print{
:root{--bg:white;--paper:white;--ink:black;--text:black;--sub:#333;--green:#164d40;--rule:#ccc}
header,aside,#count{display:none!important}
.shell{display:block;padding:0}article[hidden],section[hidden]{display:block!important}
tbody tr[hidden]{display:table-row!important}tr{break-inside:avoid}h2,h3{break-after:avoid}
#design{break-before:page}pre{white-space:pre-wrap}
}
"""
SCRIPT = r"""
const one = q => document.querySelector(q), all = q => [...document.querySelectorAll(q)];
const query=one('#query'), rows=all('#decisions tbody tr'), count=one('#count');
for (const row of rows) {
  const c=row.cells[0], n=c.textContent.trim(), a=document.createElement('a');
  row.id='q'+n; a.href='#'+row.id; a.textContent=n; a.title='定位第 '+n+' 题'; c.replaceChildren(a);
}
for (const table of all('article:not(#decisions) table')) {
  for (const tr of table.tBodies[0].rows)
    [...tr.cells].forEach((cell,i)=>cell.dataset.col=table.tHead.rows[0].cells[i].textContent);
}
function search(){
  const term=query.value.trim().normalize('NFKC').toLowerCase();
  const id=term.match(/^(?:第\s*|q\s*|#\s*)?(\d+(?:\.\d+)?)\s*题?$/)?.[1];
  let found=0;
  for(const r of rows){
    const n=r.cells[0].textContent.trim();
    r.hidden=id ? !(n===id || n.startsWith(id+'.')) :
      !term.split(/\s+/).every(k=>r.textContent.toLowerCase().includes(k));
    if(!r.hidden) found++;
  }
  for(const s of all('#decisions section')) s.hidden=!s.querySelector('tbody tr:not([hidden])');
  count.textContent=!term?'':found?'找到 '+found+' 条决定':'没有匹配项。可以试试「Codex」「跟随」或「7.2」。';
}
function jump(){
  const target=document.getElementById(location.hash.slice(1)) || one('#checks');
  const details=target.closest('details');
  if(details)details.open=true;
  const view=target.closest('article')?.id || 'decisions';
  for(const a of all('article'))a.hidden=a.id!==view;
  for(const x of all('[data-view]')) x.hidden=x.dataset.view!==view;
  for(const a of all('nav a')){
    if(a.hash==='#'+view)a.setAttribute('aria-current','page');
    else a.removeAttribute('aria-current');
  }
  for(const a of all('.index a'))a.classList.toggle('now',a.hash===location.hash);
  if(view==='decisions'&&query.value){query.value='';search()}
  if(target.tagName==='ARTICLE')window.scrollTo(0,0);
  else target.scrollIntoView({block:'start'});
}
query.addEventListener('input',()=>{ search();window.scrollTo(0,0) });
query.addEventListener('keydown',e=>{if(e.key==='Enter')rows.find(r=>!r.hidden)?.scrollIntoView()});
all('select').forEach(s=>s.onchange=()=>{
  const hash='#'+s.value;s.selectedIndex=0;
  if(hash===location.hash)jump();else location.hash=hash;
});
all('a[href^="#"]').forEach(a=>a.addEventListener('click',e=>{
  if(a.hash===location.hash){e.preventDefault();jump()}
}));
window.addEventListener('hashchange',jump);
jump();
"""


def render():
    record, menu1, mobile1 = page("Decisions.md", "decisions")
    design, menu2, mobile2 = page("Habitat.md", "design")
    goal, menu3, mobile3 = page("Goal-1.1.0.md", "goal")
    checks, menu4, mobile4 = page("Checks-1.1.1.md", "checks")
    previous, _, _ = page("Checks-1.1.0.md", "previous")
    checks = checks.replace("</article>",previous.replace('<article id="previous">','<details id="previous"><summary>1.1.0 · 真实联调与验证记录</summary>').replace("</article>","</details>")+"</article>")
    baseline, _, _ = page("Goal-1.0.1.md", "baseline")
    goal = goal.replace("</article>", baseline.replace('<article id="baseline">','<details id="baseline" open><summary>1.0.1 基线与逐题对照</summary>').replace("</article>","</details>")+"</article>")
    return f"""<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="referrer" content="no-referrer">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src data:; style-src 'unsafe-inline'; script-src 'unsafe-inline'">
<title>Habitat 1.1.1 · 工程导读与 37 题设计决定</title><style>{STYLE}</style></head>
<body>
<header><div class="head">
<div class="logo"><svg viewBox="0 0 32 32" aria-hidden="true">
<rect width="32" height="32" rx="8" fill="#126859"/>
<path d="M9 8v16M23 8v16M9 18l14-4" fill="none" stroke="white" stroke-width="2.5" stroke-linecap="round"/>
<circle cx="9" cy="18" r="3" fill="#a8f0d4"/><circle cx="23" cy="14" r="3" fill="#a8f0d4"/></svg>Habitat</div>
<nav aria-label="阅读视图"><a href="#checks">实测</a><a href="#goal">目标</a><a href="#decisions">37 题</a><a href="#design">技术</a></nav>
<div class="controls"><label class="search" data-view="decisions"><svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.6" aria-hidden="true"><circle cx="8" cy="8" r="5.8"/><path d="m12.5 12.5 5 5"/></svg>
<input type="search" id="query" aria-label="搜索决定" placeholder="题号或关键词"></label>{mobile1}{mobile2}{mobile3}{mobile4}</div>
</div></header>
<div class="shell">
<aside>{menu1}{menu2}{menu3}{menu4}<footer>重点回看<br><a href="#q13">13 工程会话</a><a href="#q31">31 待定</a><br><a href="#q37">37 首期范围</a></footer></aside>
<main><div class="label">HABITAT　/　1.1.1　　PyCharm · IntelliJ IDEA 262</div><output id="count" aria-live="polite"></output>
{checks}{goal}{record}{design}</main></div><script>{SCRIPT}</script>
</body></html>"""


if __name__ == "__main__":
    Path(sys.argv[1]).write_text(render(), encoding="utf-8")


