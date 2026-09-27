"""
Extraction eval: sends labelled intake sentences to a running ProcureIQ and scores the result.

    python scripts/eval_extraction.py                 # LLM path (whatever provider the app runs with)
    python scripts/eval_extraction.py --rules         # force the rule-based parser
    python scripts/eval_extraction.py --url http://localhost:8080

For each sentence it reports which extractor answered (LLM or RULES after a fallback), how many of
the labelled fields match, and the latency. Standard library only.
"""
import argparse
import datetime as dt
import json
import time
import urllib.request

TODAY = dt.date.today()


def next_date(month, day):
    d = dt.date(TODAY.year, month, day)
    return d if d >= TODAY else dt.date(TODAY.year + 1, month, day)


# (text, expected fields). Only the listed fields are scored; money is compared as numbers.
CASES = [
    ("Need 25 laptops for new joiners in Bangalore by 15 Oct, budget around 20 lakh",
     dict(category="IT_HARDWARE", quantity=25, totalBudget=2_000_000, neededBy=next_date(10, 15), location="Bangalore")),
    ("Order 40 ergonomic office chairs for the Pune office within 3 weeks, around ₹12,000 each",
     dict(category="FURNITURE", quantity=40, unitPrice=12_000, neededBy=TODAY + dt.timedelta(weeks=3), location="Pune")),
    ("20 whiteboard markers for the Chennai office next week at 60 each",
     dict(category="OFFICE_SUPPLIES", quantity=20, unitPrice=60, neededBy=TODAY + dt.timedelta(weeks=1), location="Chennai")),
    ("We need 100 Microsoft 365 licences for the Mumbai team from 1st November, budget 15L",
     dict(category="SOFTWARE", quantity=100, totalBudget=1_500_000, neededBy=next_date(11, 1), location="Mumbai")),
    ("Require 5000 A4 paper reams for Chennai office",
     dict(category="OFFICE_SUPPLIES", quantity=5000, location="Chennai")),
    ("3 printers at 25k per unit for the Hyderabad office",
     dict(category="IT_HARDWARE", quantity=3, unitPrice=25_000, location="Hyderabad")),
    ("200 desktops for Hyderabad by 1 Dec, total 1.2 crore",
     dict(category="IT_HARDWARE", quantity=200, totalBudget=12_000_000, neededBy=next_date(12, 1), location="Hyderabad")),
    ("Please arrange 12 standing desks for the design team in Bengaluru, about 18 thousand each",
     dict(category="FURNITURE", quantity=12, unitPrice=18_000, location="Bangalore")),
    ("Get us 30 noise cancelling headsets for the Gurugram support floor in 10 days",
     dict(category="IT_HARDWARE", quantity=30, neededBy=TODAY + dt.timedelta(days=10), location="Gurgaon")),
    ("Monthly deep cleaning for the Delhi office, 2 visits, budget 50k",
     dict(category="FACILITIES_SERVICES", quantity=2, totalBudget=50_000, location="Delhi")),
    # Long tail: phrasing the regex parser handles badly. This is where the LLM earns its place.
    ("twenty five laptops for the Pune office by 20 Nov, around 70k each",
     dict(category="IT_HARDWARE", quantity=25, unitPrice=70_000, neededBy=next_date(11, 20), location="Pune")),
    ("Need ergonomic seating for the Noida office, 30 of them",
     dict(category="FURNITURE", quantity=30, location="Noida")),
    ("Our new Kolkata hires need something to type on - a dozen mechanical keyboards",
     dict(category="IT_HARDWARE", quantity=12, location="Kolkata")),
]


def preview(url, text, force_rules):
    req = urllib.request.Request(
        url + "/api/intake/preview",
        data=json.dumps({"text": text, "forceRules": force_rules}).encode("utf-8"),
        headers={"Content-Type": "application/json; charset=utf-8"},
    )
    with urllib.request.urlopen(req, timeout=120) as r:
        return json.load(r)


def same(expected, actual):
    if isinstance(expected, dt.date):
        return actual == expected.isoformat()
    if isinstance(expected, (int, float)) and actual is not None:
        return abs(float(actual) - expected) < 0.01
    return expected == actual


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--url", default="http://localhost:8080")
    ap.add_argument("--rules", action="store_true", help="force the rule-based parser")
    args = ap.parse_args()

    total_fields = total_ok = llm_answers = 0
    latencies = []
    print(f"{'#':>2}  {'src':5} {'fields':>6} {'ms':>6}  misses")
    for i, (text, expected) in enumerate(CASES, 1):
        start = time.perf_counter()
        ex = preview(args.url, text, args.rules)["extraction"]
        ms = (time.perf_counter() - start) * 1000
        latencies.append(ms)
        misses = [f"{k}={ex.get(k)!r} (want {v})" for k, v in expected.items() if not same(v, ex.get(k))]
        ok = len(expected) - len(misses)
        total_fields += len(expected)
        total_ok += ok
        llm_answers += ex["source"] == "LLM"
        print(f"{i:>2}  {ex['source']:5} {ok:>2}/{len(expected):<3} {ms:>6.0f}  {'; '.join(misses)}")

    latencies.sort()
    print()
    print(f"field accuracy : {total_ok}/{total_fields} = {100 * total_ok / total_fields:.0f}%")
    print(f"answered by LLM: {llm_answers}/{len(CASES)} (the rest fell back to rules)")
    print(f"latency        : median {latencies[len(latencies) // 2]:.0f} ms, max {latencies[-1]:.0f} ms")


if __name__ == "__main__":
    main()
