"""Offline rubric for reviewing independent first drafts. No credentials or network."""
import argparse
import json
from pathlib import Path

CASES = json.loads(Path(__file__).with_name("guide-cases.json").read_text(encoding="utf-8"))
KEYS = ("accurate", "style_ok", "ready_as_written", "invented_motive")


def template():
    return [dict(id=c["id"], source=c["source"], draft="", facts=c["facts"],
                 covered=[None] * len(c["facts"]), **dict.fromkeys(KEYS)) for c in CASES]


def score(rows):
    if not isinstance(rows, list) or len(rows) != len(CASES):
        raise ValueError(f"每轮需要完整的 {len(CASES)} 个场景")
    matched = {row["id"]: row for row in rows}
    for case in CASES:
        row = matched.get(case["id"])
        if not row or any(row[k] != case[k] for k in ("facts", "source")):
            raise ValueError("缺少场景或依据已改动 · " + case["id"])
        if not isinstance(row["draft"], str) or not row["draft"].strip():
            raise ValueError("尚未录入首稿 · " + row["id"])
        flags = row["covered"]
        if (not isinstance(flags, list) or len(flags) != len(case["facts"]) or
                any(type(x) is not bool for x in flags + [row[k] for k in KEYS])):
            raise ValueError("请逐项填写 true 或 false · " + row["id"])
        if row["invented_motive"] and row["accurate"]:
            raise ValueError("存在臆测时不能标记为准确 · " + row["id"])
        if row["ready_as_written"] and not (row["accurate"] and row["style_ok"] and all(flags)):
            raise ValueError("首稿直接采用需要准确、覆盖完整且符合风格 · " + row["id"])
    facts = [value for row in rows for value in row["covered"]]
    values = [(name, sum(row[key] for row in rows), len(rows))
              for key, name in zip(KEYS, ("事实准确", "风格符合", "首稿可用", "臆测动机"))]
    values.append(("关键行为覆盖", sum(facts), len(facts)))
    return values


def compare(rounds):
    """Compare human evaluations by case and fact, regardless of prose or row order."""
    if len(rounds) < 2:
        raise ValueError("至少需要两轮独立评审")
    runs = []
    for rows in rounds:
        score(rows)
        runs.append({row["id"]: row for row in rows})
    ready, gaps = [], []
    for case in CASES:
        answers = [run[case["id"]] for run in runs]
        if all(a["ready_as_written"] for a in answers):
            ready.append(case["id"])
        for i, fact in enumerate(case["facts"]):
            omitted = [k for k, a in enumerate(answers, 1) if not a["covered"][i]]
            if omitted:
                gaps.append((case["name"], fact, omitted))
    return ready, gaps


def main():
    parser = argparse.ArgumentParser(description="只汇总人工评审，不能代替事实判断")
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--template", type=Path)
    mode.add_argument("--score", type=Path)
    mode.add_argument("--compare", type=Path, nargs="+", help="比较同一组场景的多轮人工评审")
    mode.add_argument("--self-test", action="store_true")
    args = parser.parse_args()
    if args.template:
        with args.template.open("x", encoding="utf-8") as out:
            json.dump(template(), out, ensure_ascii=False, indent=2)
    elif args.compare:
        if len(set(p.resolve() for p in args.compare)) != len(args.compare):
            parser.error("同一份评审不能作为多轮记录")
        runs = [json.loads(p.read_text(encoding="utf-8-sig")) for p in args.compare]
        ready, gaps = compare(runs)
        print(f"共 {len(runs)} 轮，每轮首稿均可用的场景 {len(ready)}/{len(CASES)}")
        for case in CASES:
            if case["id"] in ready:
                continue
            failed = [k for k, rows in enumerate(runs, 1)
                      if not next(r for r in rows if r["id"] == case["id"])["ready_as_written"]]
            print(f"{case['name']} · 首稿需修改的轮次 {failed}")
        for name, fact, omitted in gaps:
            print(f"{name} · 未覆盖「{fact}」的轮次 {omitted}")
    elif args.score:
        rows = json.loads(args.score.read_text(encoding="utf-8-sig"))
        for name, count, total in score(rows):
            print(f"{name}  {count}/{total}  {count / total:.1%}")
    else:
        rows = template()
        for row in rows:
            row.update(draft="synthetic", accurate=True, style_ok=True, ready_as_written=True,
                       invented_motive=False, covered=[True] * len(row["facts"]))
        baseline = json.loads(json.dumps(rows))
        rows[0].update(accurate=False, ready_as_written=False)
        rows[0]["covered"][0] = False
        result = score(rows)
        assert result[0][1] == len(CASES) - 1 and result[-1][1] == result[-1][2] - 1
        ready, gaps = compare([list(reversed(baseline)), rows, baseline])
        assert len(ready) == len(CASES) - 1 and CASES[0]["id"] not in ready
        assert gaps == [(CASES[0]["name"], CASES[0]["facts"][0], [2])]
        assert compare([rows, rows])[1][0][-1] == [1, 2]
        try:
            compare([rows])
        except ValueError:
            pass
        else:
            raise AssertionError("a single round cannot measure stability")
        for invalid in (template(), rows[1:], [rows[0]] * len(rows)):
            try:
                score(invalid)
            except ValueError:
                continue
            raise AssertionError("incomplete reviews accepted")
        print("Rubric and repeated reviews passed. Synthetic grades only.")


if __name__ == "__main__":
    main()
