"""Create optional, local review hints from earlier copies of the same project.

Read the current note book and explicitly supplied source archives or folders.
No extraction, code execution, network, changes to source or changes to the book.
Only blocks whose original digest is reproduced can contribute fingerprints.
"""
import argparse
from collections import defaultdict
from hashlib import sha256
import json
from pathlib import Path
import re
import stat
from zipfile import ZipFile

LIMIT = 1_000_000
SKIP = {"build","out","vendor","node_modules","dist","venv","bin","target","cache","__pycache__","third_party","lib","generated"}
SOURCE = set("java kt kts scala py pyi go rs c h cpp hpp cc cs swift js jsx ts tsx mjs vue rb php sh ps1 bat cmd sql html".split())


def digest(text):
    return sha256(text.encode("utf8")).hexdigest()


def allowed(name):
    if not isinstance(name, str) or len(name) > 1024 or re.search(r'[:\\\x00-\x1f]', name):
        return False
    parts = name.split("/")
    if any(not p or p.startswith(".") or p != p.strip() or p.endswith(".") or p.lower() in SKIP for p in parts):
        return False
    if re.search(r'(?:^|[./_-])(?:secrets?|tokens?|credentials?|passwords?|private[-_]?keys?|api[-_]?keys?)(?:[./_-]|$)', name, re.I):
        return False
    return "." in parts[-1] and parts[-1].rsplit(".", 1)[1].lower() in SOURCE


def local(folder, name, limit):
    path = folder
    for part in name.split("/"):
        path = path / part
        if path.is_symlink() or getattr(path, "is_junction", lambda: False)():
            raise ValueError("Linked project paths are excluded")
    if not path.is_file() or not path.resolve().is_relative_to(folder) or path.stat().st_size > limit:
        raise ValueError("Not a bounded local file")
    with path.open("rb") as f:
        return f.read(limit + 1)


def copies(history, paths):
    if history.is_dir():
        for name in sorted(paths):
            try:
                raw = local(history, name, LIMIT)
            except (OSError, ValueError):
                continue
            yield name, raw
        return
    with ZipFile(history) as z:
        files = z.infolist()
        if len(files) > 40000:
            raise ValueError("Too many entries")
        roots = {i.filename.partition("/")[0] for i in files}
        top = next(iter(roots)) if len(roots) == 1 else ""
        for entry in files:
            name = entry.filename
            if name not in paths and top and top not in (".","..") and name.startswith(top + "/"):
                name = name[len(top)+1:]
            if (name not in paths or entry.file_size > LIMIT or entry.flag_bits & 1
                    or stat.S_ISLNK(entry.external_attr >> 16)):
                continue
            with z.open(entry) as f:
                yield name, f.read(LIMIT + 1)


def fingerprint(name, rows, start, length):
    indices = []
    for pos in range(max(0, start-2), min(len(rows), start+length+2)):
        text = rows[pos].strip()
        if (5 <= len(text) <= 512 and not text.startswith(("#", "//", "/*", "*"))
                and any(ch.isalnum() for ch in text)):
            indices.append(pos)
    count = min(len(indices), 8)
    if count < 2:
        return None
    chosen = [indices[i*(len(indices)-1)//(count-1)] for i in range(count)]
    return {"pins": [{"offset":i-start, "hash":digest(name+"\n"+rows[i].strip())} for i in chosen]}


def build(book, history):
    if (book.get("format") != "habitat.notes" or book.get("version") != 1 or len(book["notes"]) > 500):
        raise ValueError("Expected a version 1 Habitat book")
    todo = defaultdict(dict)
    for note in book["notes"]:
        a = note["anchor"]
        if (not allowed(a["path"]) or not re.fullmatch("[a-f0-9]{64}", a["digest"])
                or type(a["first"]) is not int or type(a["last"]) is not int
                or not 1 <= a["first"] <= a["last"] <= 250001):
            continue
        if not note.get("trail"):
            todo[a["path"]][a["digest"]] = (a["first"]-1, a["last"]-a["first"]+1)
    scanned = set()
    items = {}
    budget = 4_000_000
    read = 0
    for i, source in enumerate(history):
        if i >= 64:
            raise ValueError("At most 64 source copies per run")
        for name, raw in copies(source, todo):
            read += len(raw)
            if read > 512_000_000:
                raise ValueError("Source size limit exceeded")
            key = (name,sha256(raw).digest())
            if len(raw) > LIMIT or key in scanned or b"\x00" in raw:
                continue
            scanned.add(key)
            try:
                text = raw.decode("utf-8-sig").replace("\r\n","\n").replace("\r","\n")
            except UnicodeError:
                continue
            if len(text) > 250000:
                continue
            rows = text.split("\n")
            groups = defaultdict(dict)
            for tag, (offset, length) in todo[name].items():
                if length <= len(rows):
                    groups[length][tag] = offset
            for length, wanted in groups.items():
                preferred = set(wanted.values())
                for offset in (*sorted(preferred), *range(len(rows)-length+1)):
                    if not wanted:
                        break
                    if offset+length > len(rows):
                        continue
                    budget -= 1
                    if budget < 0:
                        raise ValueError("Search limit reached. Use fewer snapshots.")
                    block = "\n".join(rows[offset:offset+length])
                    if len(block) > 100000:
                        continue
                    tag = digest(block)
                    if tag not in wanted:
                        continue
                    # A repeated occurrence in the old file cannot establish context.
                    wanted.pop(tag)
                    if ("\n"+text+"\n").find("\n"+block+"\n") != ("\n"+text+"\n").rfind("\n"+block+"\n"):
                        continue
                    hint = fingerprint(name,rows,offset,length)
                    if hint:
                        items[digest(name+"\n"+tag)] = hint
                        todo[name].pop(tag)
            if not todo[name]:
                del todo[name]
        if not todo:
            break
    return {"format":"habitat.recovery","version":1,"items":items}


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("history",type=Path,nargs="+",help="Local project folders or source ZIP files, newest first")
    cli.add_argument("--project",type=Path,default=Path.cwd())
    cli.add_argument("--write",action="store_true",help="Create .habitat/recovery.local.json. Existing files are never replaced.")
    args = cli.parse_args()
    root = args.project.resolve(strict=True)
    book = json.loads(local(root,".habitat/project.hab",2_000_000))
    data = build(book,(p.resolve(strict=True) for p in args.history))
    print("Notes with historical line fingerprints:", len(data["items"]))
    if args.write and data["items"]:
        with (root/".habitat"/"recovery.local.json").open("x",encoding="utf8") as f:
            json.dump(data,f,ensure_ascii=False,sort_keys=True,separators=(",",":"))
            f.write("\n")
        print("Created .habitat/recovery.local.json. Review suggestions in the editor.")


if __name__ == "__main__":
    main()
