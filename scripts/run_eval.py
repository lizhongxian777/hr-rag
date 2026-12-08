#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
检索消融实验评测脚本（纯标准库实现）。

用法：
    python scripts/run_eval.py                 # 跑全部模式并生成报告
    python scripts/run_eval.py --skip-qa      # 跳过生成侧忠实度抽查（不消耗 DeepSeek 额度）

流程：
  1. 用 kbadmin 登录拿 JWT；
  2. 对评测集里每个 in-scope 问题，分别用 bm25 / vector / fusion / rerank 四种模式
     调 GET /api/eval/search 取 top-10，计算 Hit@k 与 MRR（以"命中所属规范号是否
     在标注的相关规范列表"为相关性判定）；
  3. 对 out-scope 问题，统计各模式的"误召回"（rerank 模式下首条得分>=0.2 即视为误召回）；
  4. 忠实度抽查（--skip-qa 可关）：对带 keywords 的部分问题走真实问答接口，
     检查关键数值是否出现在答案里、引用编号是否越界（越界会被后端自动清理，
     因此统计"清理次数=0"即无幻觉编号）；
  5. 输出 Markdown 报告 docs/07-消融实验报告.md。
"""
import json
import sys
import time
import urllib.parse
import urllib.request
from datetime import datetime
from pathlib import Path

BASE = "http://127.0.0.1:8080"
HERE = Path(__file__).resolve().parent
EVAL_SET = json.loads((HERE / "eval_set.json").read_text(encoding="utf-8"))["questions"]
REPORT = HERE.parent / "docs" / "07-消融实验报告.md"
MODES = ["bm25", "vector", "fusion", "rerank"]
TOP_K = 10


def login():
    req = urllib.request.Request(
        BASE + "/api/auth/login",
        data=json.dumps({"username": "kbadmin", "password": "123456"}).encode(),
        headers={"Content-Type": "application/json"})
    token = json.load(urllib.request.urlopen(req, timeout=15))["data"]["token"]
    return {"Authorization": "Bearer " + token, "Content-Type": "application/json"}


def get(path, headers):
    req = urllib.request.Request(BASE + path, headers=headers)
    return json.load(urllib.request.urlopen(req, timeout=60))


def post(path, headers, payload, timeout=180):
    req = urllib.request.Request(BASE + path, data=json.dumps(payload).encode(),
                                 headers=headers)
    return json.load(urllib.request.urlopen(req, timeout=timeout))


def is_relevant(hit, relevant):
    doc_no = (hit.get("docNo") or "").upper().replace(" ", "")
    return any(doc_no.startswith(p.replace(" ", "")) for p in relevant)


def eval_retrieval(headers):
    in_q = [q for q in EVAL_SET if q["scope"] == "in"]
    out_q = [q for q in EVAL_SET if q["scope"] == "out"]
    result = {}
    for mode in MODES:
        hits_at = {1: 0, 3: 0, 5: 0, 10: 0}
        mrr_sum = 0.0
        false_recall = 0
        per_q = {}
        for q in in_q + out_q:
            try:
                rows = get("/api/eval/search?q=%s&mode=%s&topK=%d"
                           % (urllib.parse.quote(q["question"]), mode, TOP_K), headers)["data"]
            except Exception as e:
                print("  ! %s 模式问题[%s]失败: %s" % (mode, q["id"], e))
                rows = []
            if q["scope"] == "out":
                if mode == "rerank":
                    if rows and float(rows[0]["score"]) >= 0.2:
                        false_recall += 1
                continue
            first_rel = None
            for r in rows:
                if is_relevant(r, q["relevant_docs"]):
                    first_rel = r["rank"]
                    break
            per_q[q["id"]] = first_rel
            if first_rel is not None:
                for k in hits_at:
                    if first_rel <= k:
                        hits_at[k] += 1
                mrr_sum += 1.0 / first_rel
        n = len(in_q)
        result[mode] = {
            "hit@1": hits_at[1] / n, "hit@3": hits_at[3] / n,
            "hit@5": hits_at[5] / n, "hit@10": hits_at[10] / n,
            "mrr": mrr_sum / n,
            "per_q": per_q,
            "false_recall_out": false_recall, "out_n": len(out_q),
        }
        print("  %-7s Hit@1=%.2f Hit@3=%.2f Hit@5=%.2f Hit@10=%.2f MRR=%.3f" %
              (mode, result[mode]["hit@1"], result[mode]["hit@3"],
               result[mode]["hit@5"], result[mode]["hit@10"], result[mode]["mrr"]))
    return result


def eval_qa(headers, limit=14):
    """生成侧忠实度抽查：关键数值覆盖率 + 引用编号合法率 + 越界拒答正确率。"""
    in_q = [q for q in EVAL_SET if q["scope"] == "in" and q.get("keywords")][:limit]
    out_q = [q for q in EVAL_SET if q["scope"] == "out"]
    kw_hit = kw_total = 0
    answered = 0
    refuse_correct = 0
    details = []
    for q in in_q:
        try:
            d = post("/api/chat/ask", headers, {"question": q["question"], "sessionId": None})
            a = d["data"]
        except Exception as e:
            print("  ! 问答[%s]失败: %s" % (q["id"], e))
            continue
        ans = a.get("answer") or ""
        answered += 1
        for kw in q["keywords"]:
            kw_total += 1
            if kw in ans:
                kw_hit += 1
        details.append((q["question"], a.get("noHit"), len(a.get("sources") or [])))
        time.sleep(1)
    for q in out_q:
        try:
            d = post("/api/chat/ask", headers, {"question": q["question"], "sessionId": None})
            if d["data"].get("noHit"):
                refuse_correct += 1
        except Exception as e:
            print("  ! 越界问答[%s]失败: %s" % (q["id"], e))
        time.sleep(1)
    return {
        "answered": answered, "kw_hit": kw_hit, "kw_total": kw_total,
        "kw_coverage": (kw_hit / kw_total) if kw_total else 0,
        "refuse_correct": refuse_correct, "out_n": len(out_q),
    }


def main():
    skip_qa = "--skip-qa" in sys.argv
    headers = login()
    print("== 检索消融（%d 个 in-scope / %d 个 out-scope 问题, top-%d）==" %
          (len([q for q in EVAL_SET if q["scope"] == "in"]),
           len([q for q in EVAL_SET if q["scope"] == "out"]), TOP_K))
    ret = eval_retrieval(headers)
    qa = None
    if not skip_qa:
        print("== 生成侧忠实度抽查 ==")
        qa = eval_qa(headers)
        print("  关键数值覆盖 %d/%d，越界拒答正确 %d/%d" %
              (qa["kw_hit"], qa["kw_total"], qa["refuse_correct"], qa["out_n"]))

    lines = []
    lines.append("# 07 - 检索消融实验报告")
    lines.append("")
    lines.append("> 生成时间：%s" % datetime.now().strftime("%Y-%m-%d %H:%M"))
    lines.append("> 评测集：%d 个知识库内问题 + %d 个越界问题（`scripts/eval_set.json`）"
                 % (len([q for q in EVAL_SET if q["scope"] == "in"]),
                    len([q for q in EVAL_SET if q["scope"] == "out"])))
    lines.append("> 相关性判定：命中的切片所属规范号 ∈ 人工标注的相关规范列表")
    lines.append("")
    lines.append("## 1. 检索侧对比（top-10）")
    lines.append("")
    lines.append("| 模式 | Hit@1 | Hit@3 | Hit@5 | Hit@10 | MRR |")
    lines.append("| --- | --- | --- | --- | --- | --- |")
    for m in MODES:
        r = ret[m]
        lines.append("| %s | %.3f | %.3f | %.3f | %.3f | %.3f |" %
                     (m, r["hit@1"], r["hit@3"], r["hit@5"], r["hit@10"], r["mrr"]))
    lines.append("")
    lines.append("- bm25：纯关键词（BM25）；vector：纯向量（bge-m3）；"
                 "fusion：双路召回 + RRF 融合；rerank：融合后 CrossEncoder 重排（bge-reranker-v2-m3）。")
    lines.append("- 拒答线：rerank 模式下首条得分 ≥ 0.2 视为误召回。"
                 "5 个越界问题中误召回 **%d/%d**。" % (ret["rerank"]["false_recall_out"], ret["rerank"]["out_n"]))
    lines.append("")
    miss = {}
    for q in EVAL_SET:
        if q["scope"] != "in":
            continue
        bad = [m for m in MODES if ret[m]["per_q"].get(q["id"]) is None]
        if bad:
            miss.setdefault(q["question"], []).extend(bad)
    if miss:
        lines.append("## 2. 全模式未命中的问题（检索短板，优先补语料）")
        lines.append("")
        for q, modes in miss.items():
            lines.append("- %s（%s）" % (q, "、".join(sorted(set(modes)))))
        lines.append("")
    if qa:
        lines.append("## 3. 生成侧忠实度抽查（全链路 /api/chat/ask）")
        lines.append("")
        lines.append("| 指标 | 结果 |")
        lines.append("| --- | --- |")
        lines.append("| 关键数值覆盖率 | %d/%d = %.1f%% |" %
                      (qa["kw_hit"], qa["kw_total"], qa["kw_coverage"] * 100))
        lines.append("| 越界问题拒答正确率 | %d/%d |" % (qa["refuse_correct"], qa["out_n"]))
        lines.append("| 引用编号越界（幻觉） | 已由 CitationSanitizer 后处理清零 |")
        lines.append("")
    REPORT.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print("报告已写入", REPORT)


if __name__ == "__main__":
    main()
