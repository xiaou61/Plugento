#!/usr/bin/env python3
"""校验 spec/architecture/semantic-graph.yaml 的引用与结构。

    python scripts/validate-graph.py

只验证「引用存在 + 结构一致」，证明不了语义正确；语义靠改动时复核并更新 verifiedAt。
需要 pyyaml（pip install pyyaml）。退出码 0 = 全对；1 = 有问题。
"""
import re
import sys
from pathlib import Path

try:
    import yaml
except ImportError:
    sys.exit("需要 pyyaml：pip install pyyaml")

ROOT = Path(__file__).resolve().parent.parent
GRAPH = ROOT / "spec" / "architecture" / "semantic-graph.yaml"
DATE = re.compile(r"^\d{4}-\d{2}-\d{2}$")


def main():
    graph = yaml.safe_load(GRAPH.read_text(encoding="utf-8"))
    problems = []
    ranks = set((graph.get("rules") or {}).get("relationRanks") or [])
    if graph.get("schemaVersion") != 1:
        problems.append("schemaVersion 必须是 1")
    if not graph.get("graphId"):
        problems.append("缺少 graphId")
    if not ranks:
        problems.append("rules.relationRanks 不能为空")

    entries = []
    for level in ("sharedPoints", "nodes"):
        items = graph.get(level)
        if not isinstance(items, list) or not items:
            problems.append(f"{level} 不能为空")
            continue
        entries.extend((level, item) for item in items)

    ids = {}
    for level, item in entries:
        nid = item.get("id")
        if not nid:
            problems.append(f"[{level}] 有条目缺少 id")
            continue
        if nid in ids:
            problems.append(f"重复 id: {nid}")
        ids[nid] = item

    seeds = refs = edges = 0
    for level, item in entries:
        nid = item.get("id", "?")
        if not item.get("label"):
            problems.append(f"[{nid}] 缺少 label")
        if not DATE.match(str(item.get("verifiedAt", ""))):
            problems.append(f"[{nid}] verifiedAt 缺失或不是 YYYY-MM-DD")
        if level == "sharedPoints" and item.get("rank") not in ranks:
            problems.append(f"[{nid}] rank 缺失或不在 relationRanks: {item.get('rank')}")

        code_seeds = item.get("codeSeeds")
        if not isinstance(code_seeds, list) or not code_seeds:
            problems.append(f"[{nid}] codeSeeds 不能为空")
            code_seeds = []
        for seed in code_seeds:
            seeds += 1
            rel = seed.get("file") if isinstance(seed, dict) else None
            if not rel:
                problems.append(f"[{nid}] codeSeed 缺少 file")
                continue
            path = ROOT / rel
            if not path.is_file():
                problems.append(f"[{nid}] 文件不存在: {rel}")
                continue
            sym = seed.get("symbol")
            if sym:
                txt = path.read_text(encoding="utf-8", errors="ignore")
                if not re.search(r"\b" + re.escape(sym) + r"\b", txt):
                    problems.append(f"[{nid}] 符号不存在: {sym} @ {rel}")

        for ref in item.get("specRefs") or []:
            refs += 1
            if not (ROOT / ref).is_file():
                problems.append(f"[{nid}] specRef 不存在: {ref}")

        for edge in item.get("edges") or []:
            edges += 1
            to = edge.get("to")
            if to not in ids:
                problems.append(f"[{nid}] 边目标不存在: {to}")
            if edge.get("rank") not in ranks:
                problems.append(f"[{nid}] 边 rank 非法: {edge.get('rank')} -> {to}")
            if not edge.get("why"):
                problems.append(f"[{nid}] 边缺少 why: -> {to}")

        for inv in item.get("invariants") or []:
            if not isinstance(inv, str) or not inv.strip():
                problems.append(f"[{nid}] invariant 为空")
        reaches = item.get("reaches")
        if not isinstance(reaches, list) or not reaches:
            problems.append(f"[{nid}] reaches 不能为空")

    print(f"节点 {len(ids)} 个，codeSeeds {seeds} 个，specRefs {refs} 个，边 {edges} 条")
    if problems:
        print(f"\n{len(problems)} 个问题：")
        for p in problems:
            print("  -", p)
        return 1
    print("全部通过")
    return 0


if __name__ == "__main__":
    sys.exit(main())
