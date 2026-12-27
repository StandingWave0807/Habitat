"""Build read-only source links and example notes without touching the active project's files."""
from pathlib import Path
import hashlib
import json
from reading import MODULES, header, reading

ROOT = Path(__file__).resolve().parent.parent
CHECKS = {
    "EditorLayoutTest":"编辑区布局与点击范围", "EditorSurfaceTest":"选区提问与弹窗",
    "EnglishTest":"英文文案与答复格式", "ReadingTest":"两种读法与人工说明",
    "GuidePacketTest":"说明生成、补写与改写", "GuideQualityTest":"说明表述与局部事实",
    "IdentityTest":"会话复用与占用冲突", "LoginTest":"浏览器登录与取消",
    "MapLinksTest":"原文定位与跨文件关联", "ModelsTest":"模型路由与偏好",
    "NoteConversionTest":"注释与说明互转", "ProjectFilesTest":"路径边界与文件变化",
    "TypographyTest":"混合文字与代码换行",
}


def architecture():
    nodes,edges=[],[]
    for i,(name,(title,summary,related,tests)) in enumerate(MODULES.items()):
        links = [header(f"src/{name}.java",title)]
        links.extend(header(f"tests/{test}.java",CHECKS[test]) for test in tests.split())
        nodes.append(dict(id=name,title=title,description=summary,state=3,note=False,anchors=links,
                          x=(i%4)*300,y=(i//4)*180))
        for target in related.split():
            if target not in MODULES:
                raise ValueError(target)
            edges.append({"from":name,"to":target,"inferred":False,"relation":"related"})
    sample_links = json.loads((ROOT/"example-luma/.habitat/atlas.json").read_bytes())
    for n in sample_links["nodes"]:
        for a in n["anchors"]:
            a["path"]="example-luma/"+a["path"]
            a["label"]=a.get("label") or n["title"]
        n["x"]+=1500
        nodes.append(n)
    edges.extend(sample_links["edges"])
    return dict(version=1,nodes=nodes,edges=edges)


def sample(java):
    folder="example-java" if java else "example"
    files=["Main.java","Price.java"] if java else ["main.py","price.py"]
    line=3 if java else 2
    links=[]
    for name,label in zip(files,["入口显示","价格规则"]):
        content=(ROOT/folder/name).read_text(encoding="utf-8-sig").splitlines()[line-1]
        links.append(dict(path=name,label=label,first=line,last=line,digest=hashlib.sha256(content.encode()).hexdigest()))
    node=dict(id="checkout",title="整单优惠",description="计价函数计算结算金额，入口负责显示结果。",x=0,y=0,state=3,note=False,anchors=links)
    dest=ROOT/"build"/"map"/folder/".habitat"/"atlas.json"
    dest.parent.mkdir(exist_ok=True,parents=True)
    dest.write_text(json.dumps(dict(version=1,nodes=[node],edges=[]),indent=2,ensure_ascii=False)+"\n",encoding="utf-8")


if __name__=="__main__":
    import argparse
    parser=argparse.ArgumentParser()
    parser.add_argument("--graph-only",action="store_true",help="仅生成跨文件索引，保留已有说明和示例")
    args=parser.parse_args()
    target=ROOT/"build"/"map"/".habitat"/"atlas.json"
    target.parent.mkdir(parents=True,exist_ok=True)
    graph=architecture()
    if not args.graph_only:
        sample(False);sample(True)
        target.with_name("project.hab").write_text(reading(),encoding="utf-8")
    target.write_text(json.dumps(graph,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
    print("Reference index:",len(graph["nodes"]),"groups,",sum(len(n["anchors"]) for n in graph["nodes"]),"source links")
