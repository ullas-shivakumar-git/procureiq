"""
End-to-end smoke test against a running ProcureIQ (local jar, Docker/H2 or Docker/Postgres).

    python scripts/smoke_test.py [--url http://localhost:8080]

Exits non-zero if any check fails. Standard library only.
"""
import argparse
import json
import sys
import threading
import urllib.error
import urllib.request
import uuid

URL = "http://localhost:8080"
results = []

# Demo bearer tokens (application.yml). The server decides who acts from the token, not from the body.
ASHA, PRIYA, RAVI, BALA, AGENT = (f"demo-{n}-token" for n in ("asha", "priya", "ravi", "bala", "agent"))


def call(method, path, body=None, headers=None, token=ASHA):
    data = None if body is None else json.dumps(body).encode("utf-8")
    auth = {"Authorization": f"Bearer {token}"} if token else {}
    req = urllib.request.Request(URL + path, data=data, method=method,
                                 headers={"Content-Type": "application/json; charset=utf-8", **auth, **(headers or {})})
    try:
        with urllib.request.urlopen(req, timeout=120) as r:
            text = r.read().decode("utf-8")
            return r.status, dict(r.headers), json.loads(text) if text and text.lstrip()[:1] in "{[" else text
    except urllib.error.HTTPError as e:
        text = e.read().decode("utf-8")
        return e.code, dict(e.headers), json.loads(text) if text else None


def check(name, ok, detail=""):
    results.append(ok)
    print(f"[{'PASS' if ok else 'FAIL'}] {name}" + (f"  ({detail})" if detail else ""))


def mcp(method, params=None, id_=1):
    return call("POST", "/mcp", {"jsonrpc": "2.0", "id": id_, "method": method, "params": params or {}}, token=AGENT)[2]


def main():
    global URL
    ap = argparse.ArgumentParser()
    ap.add_argument("--url", default=URL)
    URL = ap.parse_args().url

    s, _, body = call("GET", "/", token=None)
    check("UI is served", s == 200 and "ProcureIQ" in str(body))
    s, _, _ = call("GET", "/v3/api-docs")
    check("OpenAPI docs", s == 200)
    s, _, suppliers = call("GET", "/api/suppliers")
    check("12 seeded suppliers", s == 200 and len(suppliers) == 12, f"got {len(suppliers)}")

    laptops = "Need 25 laptops for new joiners in Bangalore in 4 weeks, budget around 20 lakh"
    s, _, p = call("POST", "/api/intake/preview", {"text": laptops})
    check("preview: 25 laptops, FINANCE, 3 suppliers",
          s == 200 and p["extraction"]["quantity"] == 25 and p["policy"]["approvalLevel"] == "FINANCE"
          and len(p["suppliers"]) == 3, f"source={p['extraction']['source']}")

    key = str(uuid.uuid4())
    s, _, r = call("POST", "/api/requests", {"text": laptops}, {"Idempotency-Key": key})
    check("create -> 201 PENDING_APPROVAL", s == 201 and r["status"] == "PENDING_APPROVAL")
    rid, v0 = r["id"], r["version"]
    s, h, r2 = call("POST", "/api/requests", {"text": laptops}, {"Idempotency-Key": key})
    check("idempotent replay -> 200, same id", s == 200 and r2["id"] == rid and h.get("Idempotent-Replayed") == "true")

    s, _, prob = call("POST", f"/api/requests/{rid}/approve", {"expectedVersion": v0}, token=PRIYA)
    check("manager on a finance-level request -> 403", s == 403 and prob["type"].endswith("/forbidden"))
    s, _, prob = call("POST", f"/api/requests/{rid}/approve", {"actor": "ravi", "expectedVersion": v0}, token=ASHA)
    check("approving your own request -> 403 (body 'actor' ignored)", s == 403)
    s, _, a = call("POST", f"/api/requests/{rid}/approve", {"expectedVersion": v0}, token=RAVI)
    check("finance approves with current version", s == 200 and a["status"] == "APPROVED")
    s, _, prob = call("POST", f"/api/requests/{rid}/issue-po", {"expectedVersion": v0}, token=BALA)
    check("stale version -> 409 problem+json", s == 409 and prob["type"].endswith("/stale-version"))
    s, _, po = call("POST", f"/api/requests/{rid}/issue-po", {"expectedVersion": a["version"]}, token=BALA)
    check("buyer issues PO", s == 200 and po["status"] == "PO_ISSUED")
    s, _, prob = call("POST", f"/api/requests/{rid}/reject", {}, token=RAVI)
    check("illegal transition -> 409", s == 409 and prob["type"].endswith("/invalid-transition"))
    s, _, audit = call("GET", f"/api/requests/{rid}/audit")
    check("audit trail has 3 events", s == 200 and [e["toStatus"] for e in audit] == ["PENDING_APPROVAL", "APPROVED", "PO_ISSUED"])

    s, _, m = call("POST", "/api/requests", {"text": "20 whiteboard markers for the Chennai office next week at 60 each"})
    check("small request auto-approved at 1200", s == 201 and m["status"] == "APPROVED" and m["approvalLevel"] == "AUTO"
          and float(m["totalAmount"]) == 1200, f"total={m.get('totalAmount')}")

    s, _, prob = call("POST", "/api/requests", {"text": "please help"})
    check("incomplete text -> 422 with missingFields", s == 422 and "missingFields" in prob)
    s, _, _ = call("POST", "/api/intake/preview", {"text": " "})
    check("blank text -> 400", s == 400)
    s, _, _ = call("GET", "/api/requests/999999")
    check("unknown id -> 404", s == 404)
    s, _, _ = call("GET", "/api/requests", token=None)
    check("no token -> 401", s == 401)

    s, _, q = call("GET", "/api/suppliers/quotes?category=IT_HARDWARE&qty=25")
    check("parallel quotes under deadline", s == 200 and q["elapsedMs"] < 1500 and len(q["quotes"]) + len(q["timedOut"]) == 3,
          f"{len(q['quotes'])} quotes, {len(q['timedOut'])} dropped, {q['elapsedMs']} ms")

    # Race: 6 concurrent approvals of the same version over HTTP -> exactly one wins.
    s, _, c = call("POST", "/api/requests", {"text": "Order 40 office chairs for the Pune office within 3 weeks, around 12,000 each"})
    statuses = []
    barrier = threading.Barrier(6)

    def approve(i):
        barrier.wait()
        statuses.append(call("POST", f"/api/requests/{c['id']}/approve", {"expectedVersion": c["version"]}, token=PRIYA)[0])

    threads = [threading.Thread(target=approve, args=(i,)) for i in range(6)]
    [t.start() for t in threads]
    [t.join() for t in threads]
    check("6 concurrent approvals: one 200, five 409", sorted(statuses) == [200, 409, 409, 409, 409, 409], str(sorted(statuses)))

    init = mcp("initialize", {"protocolVersion": "2025-06-18", "capabilities": {}, "clientInfo": {"name": "smoke", "version": "1"}})
    check("MCP initialize", init["result"]["serverInfo"]["name"] == "procureiq")
    tools = mcp("tools/list")["result"]["tools"]
    names = {t["name"] for t in tools}
    # 4 tools in H2 mode; the postgres profile adds search_policy (policy search needs pgvector).
    check("MCP lists 4 tools, or 5 with search_policy", len(tools) == 4 or (len(tools) == 5 and "search_policy" in names),
          ", ".join(sorted(names)))
    if "search_policy" in names:
        res = mcp("tools/call", {"name": "search_policy",
                                 "arguments": {"question": "What is ErgoNest's late delivery penalty?"}})["result"]
        found = json.loads(res["content"][0]["text"]) if not res["isError"] else {}
        top = found.get("results", [{}])[0] if found.get("results") else {}
        check("MCP search_policy cites ErgoNest's late delivery penalty",
              found.get("covered") and top.get("section") == "Late delivery penalty" and "ErgoNest" in top.get("title", ""),
              f"{top.get('title')} / {top.get('section')}" if top else res["content"][0]["text"][:120])
        res = mcp("tools/call", {"name": "search_policy",
                                 "arguments": {"question": "What is the travel expense limit for international flights?"}})["result"]
        found = json.loads(res["content"][0]["text"]) if not res["isError"] else {}
        check("MCP search_policy says travel expenses are not covered", found.get("covered") is False)
    res = mcp("tools/call", {"name": "create_purchase_request",
                             "arguments": {"text": "Need 10 office chairs for Pune in 3 weeks at 12k each", "requester": "asha"}})["result"]
    created = json.loads(res["content"][0]["text"])["request"]
    check("MCP create_purchase_request", not res["isError"] and created["approvalLevel"] == "MANAGER")
    res = mcp("tools/call", {"name": "get_request_status", "arguments": {"id": created["id"]}})["result"]
    st = json.loads(res["content"][0]["text"]) if not res["isError"] else {}
    check("MCP get_request_status, audit says 'claude for asha'",
          st.get("request", {}).get("id") == created["id"] and st["audit"][0]["actor"] == "claude for asha")
    res = mcp("tools/call", {"name": "get_request_status", "arguments": {"id": 424242}})["result"]
    check("MCP tool error is a result the model can read", res["isError"])

    s, _, summary = call("GET", "/api/analytics/summary")
    ex = summary["extraction"]
    check("analytics summary", s == 200 and summary["totalRequests"] >= 4,
          f"provider={ex['provider']} model={ex['model']} llm ok={ex['llmSuccesses']}/{ex['llmCalls']} "
          f"fallbacks={ex['fallbacks']} rule fixes={ex['ruleCorrections']}")

    passed = sum(results)
    print(f"\n{passed}/{len(results)} checks passed")
    sys.exit(0 if passed == len(results) else 1)


if __name__ == "__main__":
    main()
