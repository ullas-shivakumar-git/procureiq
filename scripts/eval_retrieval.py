"""
Retrieval eval: sends the 40 labelled questions in retrieval_questions.json to the search_policy MCP
tool of a running ProcureIQ (postgres profile) and scores what comes back.

    python scripts/eval_retrieval.py                       # score the mode the app runs in
    python scripts/eval_retrieval.py --sweep               # app started with PROCUREIQ_RAG_MIN_SIMILARITY=0:
                                                           # choose the "not covered" cut-off on the tuning set
    python scripts/eval_retrieval.py --baseline scripts/retrieval_baseline.json --max-drop 5   # CI gate

The retriever mode (hybrid, vector or keyword) is a server setting, PROCUREIQ_RAG_MODE; restart the app
to compare modes. Standard library only.

Metrics, computed separately for the 30 tuning and the 10 held-out questions:
  Recall@5      share of labelled sections that appear in the top 5 (a declined question finds nothing)
  MRR           mean of 1 / rank of the first labelled section, over answerable questions (0 if absent)
  Decline rate  share of the 12 uncovered questions answered with covered: false
  False decline share of answerable questions wrongly answered with covered: false
  p95 latency   over --latency calls after a warm-up, embedding included, measured at the client
"""
import argparse
import json
import pathlib
import statistics
import sys
import time
import urllib.request

HERE = pathlib.Path(__file__).parent
TOP_K = 5


def post_json(url, body, timeout=120):
    req = urllib.request.Request(url, data=json.dumps(body).encode("utf-8"),
                                 headers={"Content-Type": "application/json; charset=utf-8"})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.load(r)


def search(base, question):
    """One search_policy call. Returns (covered, [(label, similarity), ...], milliseconds)."""
    body = {"jsonrpc": "2.0", "id": 1, "method": "tools/call",
            "params": {"name": "search_policy", "arguments": {"question": question, "top_k": TOP_K}}}
    start = time.perf_counter()
    result = post_json(base + "/mcp", body)["result"]
    ms = (time.perf_counter() - start) * 1000
    if result["isError"]:
        raise RuntimeError("search_policy failed: " + result["content"][0]["text"])
    payload = json.loads(result["content"][0]["text"])
    hits = [(f"{h['slug']}#{h['section']}", h["similarity"]) for h in payload["results"]]
    return payload["covered"], hits, ms


def best_similarity(row):
    """The server decides "covered" on the best similarity of any chunk, not on the first result: in
    hybrid mode the first fused result is not always the most similar one. The best of the top 5 is
    the closest the client can see."""
    sims = [s for _, s in row["hits"] if s is not None]
    return max(sims) if sims else 0.0


def score(rows, threshold=None):
    """Metrics for a list of rows. With a threshold, "covered" is re-decided from the best similarity
    (used by --sweep, where the server returns everything)."""
    def covered(r):
        if threshold is None:
            return r["covered"]
        return best_similarity(r) >= threshold

    answerable = [r for r in rows if r["labels"]]
    uncovered = [r for r in rows if not r["labels"]]
    found = total = 0
    reciprocal = []
    for r in answerable:
        ranked = [label for label, _ in r["hits"]] if covered(r) else []
        total += len(r["labels"])
        found += sum(1 for label in r["labels"] if label in ranked)
        ranks = [ranked.index(label) + 1 for label in r["labels"] if label in ranked]
        reciprocal.append(1 / min(ranks) if ranks else 0.0)
    return {
        "questions": len(rows),
        "recall_at_5": found / total if total else None,
        "mrr": statistics.mean(reciprocal) if reciprocal else None,
        "decline_rate": sum(1 for r in uncovered if not covered(r)) / len(uncovered) if uncovered else None,
        "false_decline_rate": sum(1 for r in answerable if not covered(r)) / len(answerable) if answerable else None,
    }


def pct(x):
    return "  -  " if x is None else f"{100 * x:5.1f}%"


def print_scores(name, s):
    print(f"{name:9} n={s['questions']:>2}  Recall@5 {pct(s['recall_at_5'])}  MRR {s['mrr']:.3f}  "
          f"decline {pct(s['decline_rate'])}  false decline {pct(s['false_decline_rate'])}")


def sweep(tuning, held_out):
    """Pick the cut-off that gets the most covered/not-covered decisions right on the tuning set,
    then report what it does on the held-out set. Ties go to the middle of the best range."""
    def decisions_right(rows, t):
        ok = 0
        for r in rows:
            ok += (best_similarity(r) >= t) == bool(r["labels"])
        return ok

    if any(not r["covered"] for r in tuning + held_out):
        sys.exit("--sweep needs every question covered: start the app with PROCUREIQ_RAG_MIN_SIMILARITY=0")
    candidates = [round(0.40 + i / 100, 2) for i in range(51)]  # 0.40 .. 0.90
    best = max(decisions_right(tuning, t) for t in candidates)
    best_range = [t for t in candidates if decisions_right(tuning, t) == best]
    chosen = best_range[len(best_range) // 2]

    print("\nBest similarity per tuning question (A = answerable, U = uncovered):")
    for r in sorted(tuning, key=best_similarity):
        print(f"  {best_similarity(r):.3f}  {'A' if r['labels'] else 'U'}  {r['question']}")
    print(f"\nBest cut-off range on tuning: {best_range[0]:.2f}-{best_range[-1]:.2f} "
          f"({best}/{len(tuning)} decisions right); chosen {chosen:.2f}")
    print(f"Held-out at {chosen:.2f}: {decisions_right(held_out, chosen)}/{len(held_out)} decisions right")
    print_scores("tuning", score(tuning, chosen))
    print_scores("held-out", score(held_out, chosen))
    return chosen


def latency(base, questions, calls):
    for q in questions[:5]:  # warm-up: model load, JIT, connection pool
        search(base, q)
    times = sorted(search(base, questions[i % len(questions)])[2] for i in range(calls))
    p95 = times[min(len(times) - 1, int(0.95 * len(times)))]
    return statistics.median(times), p95


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--url", default="http://localhost:8080")
    ap.add_argument("--questions", default=str(HERE / "retrieval_questions.json"))
    ap.add_argument("--latency", type=int, default=100, help="timed calls after warm-up (0 to skip)")
    ap.add_argument("--sweep", action="store_true", help="choose the not-covered cut-off (server cut-off must be 0)")
    ap.add_argument("--json", help="write the scores to this file")
    ap.add_argument("--baseline", help="recorded scores (JSON) to compare against")
    ap.add_argument("--max-drop", type=float, default=5.0, help="allowed Recall@5 drop in points vs the baseline")
    ap.add_argument("-v", "--verbose", action="store_true", help="print every question's top results")
    args = ap.parse_args()

    status = urllib.request.urlopen(args.url + "/api/policy/status", timeout=30)
    status = json.load(status)
    if not status.get("enabled"):
        sys.exit("Policy search is off: start the app with the postgres profile.")
    mode = status["mode"]
    data = json.loads(pathlib.Path(args.questions).read_text(encoding="utf-8"))

    rows = []
    for q in data["questions"]:
        covered, hits, ms = search(args.url, q["question"])
        rows.append({**q, "covered": covered, "hits": hits, "ms": ms})
        if args.verbose:
            labels = set(q["labels"])
            marks = ", ".join(f"{'*' if l in labels else ''}{l} {s:.2f}" for l, s in hits[:3])
            print(f"{q['id']:>2} {'held' if q['heldOut'] else 'tune'} covered={covered!s:5} {q['question']}\n     {marks}")

    tuning = [r for r in rows if not r["heldOut"]]
    held_out = [r for r in rows if r["heldOut"]]
    print(f"\nMode: {mode}   documents: {status['documents']}   sections: {status['chunks']}")
    if args.sweep:
        sweep(tuning, held_out)
        return

    result = {"mode": mode, "tuning": score(tuning), "held_out": score(held_out), "all": score(rows)}
    print_scores("tuning", result["tuning"])
    print_scores("held-out", result["held_out"])
    print_scores("all", result["all"])
    if args.latency:
        p50, p95 = latency(args.url, [q["question"] for q in data["questions"]], args.latency)
        result["latency_ms"] = {"p50": round(p50), "p95": round(p95), "calls": args.latency}
        print(f"latency   {args.latency} calls after warm-up: p50 {p50:.0f} ms, p95 {p95:.0f} ms")

    if args.json:
        pathlib.Path(args.json).write_text(json.dumps(result, indent=1), encoding="utf-8")

    if args.baseline:
        recorded = json.loads(pathlib.Path(args.baseline).read_text(encoding="utf-8"))[mode]["all"]["recall_at_5"]
        now = result["all"]["recall_at_5"]
        drop = 100 * (recorded - now)
        print(f"baseline  Recall@5 recorded {pct(recorded)}, now {pct(now)} (drop {drop:.1f} points, allowed {args.max_drop})")
        if drop > args.max_drop:
            sys.exit(1)


if __name__ == "__main__":
    main()
