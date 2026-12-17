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
    # --- Added later, written before any run (Hinglish, typos, two items, no quantity, more units) ---
    # Hinglish
    ("Bhai 15 laptops chahiye Pune office ke liye, budget 12 lakh hai",
     dict(category="IT_HARDWARE", quantity=15, totalBudget=1_200_000, location="Pune")),
    ("Mumbai team ko 50 Zoom licences chahiye next month se, 4k per licence",
     dict(category="SOFTWARE", quantity=50, unitPrice=4_000, location="Mumbai")),
    ("Chennai office ke liye 200 notebooks mangwa do, 40 rupees each",
     dict(category="OFFICE_SUPPLIES", quantity=200, unitPrice=40, location="Chennai")),
    ("Hyderabad mein 10 standing desks lagwane hai within 2 weeks, 20k each",
     dict(category="FURNITURE", quantity=10, unitPrice=20_000, neededBy=TODAY + dt.timedelta(weeks=2), location="Hyderabad")),
    ("Delhi office ki cleaning ke liye 4 visits book karo, total 1 lakh",
     dict(category="FACILITIES_SERVICES", quantity=4, totalBudget=100_000, location="Delhi")),
    ("Noida wale team ke liye 8 monitors chahiye asap, 15k each",
     dict(category="IT_HARDWARE", quantity=8, unitPrice=15_000, location="Noida")),
    ("Kolkata office: 25 chairs ka order daalo, budget 3.5 lakh",
     dict(category="FURNITURE", quantity=25, totalBudget=350_000, location="Kolkata")),
    ("Gurgaon ke liye 5 printers chahiye 10 din mein",
     dict(category="IT_HARDWARE", quantity=5, neededBy=TODAY + dt.timedelta(days=10), location="Gurgaon")),
    ("Pune mein 30 headsets, around 2500 each, by 10 Jan",
     dict(category="IT_HARDWARE", quantity=30, unitPrice=2_500, neededBy=next_date(1, 10), location="Pune")),
    # Typos
    ("Need 20 laptps for the Bangalor office, budget 16 lakh",
     dict(category="IT_HARDWARE", quantity=20, totalBudget=1_600_000, location="Bangalore")),
    ("40 offce chairs for Pune, 11k each",
     dict(category="FURNITURE", quantity=40, unitPrice=11_000, location="Pune")),
    ("Pls order 100 A4 paper reams for Chenai, 250 each",
     dict(category="OFFICE_SUPPLIES", quantity=100, unitPrice=250, location="Chennai")),
    ("need 12 moniters in hyderabad by 5 jan",
     dict(category="IT_HARDWARE", quantity=12, neededBy=next_date(1, 5), location="Hyderabad")),
    ("Get 60 Adobe licenses for Mumbai, budjet 9 lakh",
     dict(category="SOFTWARE", quantity=60, totalBudget=900_000, location="Mumbai")),
    ("15 desks for the Dehli office within 4 weeks at 9000 each",
     dict(category="FURNITURE", quantity=15, unitPrice=9_000, neededBy=TODAY + dt.timedelta(weeks=4), location="Delhi")),
    ("securty guards for Noida office, 3 guards",
     dict(category="FACILITIES_SERVICES", quantity=3, location="Noida")),
    # Two items in one request: only the fields both items share are scored
    ("Need 10 laptops and 10 laptop bags for Pune by 20 Jan, total 8 lakh",
     dict(category="IT_HARDWARE", totalBudget=800_000, neededBy=next_date(1, 20), location="Pune")),
    ("Order 20 chairs and 5 tables for the Chennai office, budget 4 lakh",
     dict(category="FURNITURE", totalBudget=400_000, location="Chennai")),
    ("We want 30 pens and 30 notebooks for Mumbai next week",
     dict(category="OFFICE_SUPPLIES", neededBy=TODAY + dt.timedelta(weeks=1), location="Mumbai")),
    ("5 monitors plus 5 keyboards for Hyderabad, 1.2 lakh in total",
     dict(category="IT_HARDWARE", totalBudget=120_000, location="Hyderabad")),
    ("Book cleaning and pest control for the Delhi office, 2 visits, budget 60k",
     dict(category="FACILITIES_SERVICES", quantity=2, totalBudget=60_000, location="Delhi")),
    # No quantity: the right answer is null, not a guess
    ("Need laptops for the new Bangalore team, budget 25 lakh",
     dict(category="IT_HARDWARE", quantity=None, totalBudget=2_500_000, location="Bangalore")),
    ("Some ergonomic chairs for Pune please, around 12k each",
     dict(category="FURNITURE", quantity=None, unitPrice=12_000, location="Pune")),
    ("Renew our Slack subscription for the Mumbai office",
     dict(category="SOFTWARE", quantity=None, location="Mumbai")),
    ("Stationery for the Chennai office by end of month",
     dict(category="OFFICE_SUPPLIES", quantity=None, location="Chennai")),
    ("Office deep cleaning in Gurugram before the audit, budget 40k",
     dict(category="FACILITIES_SERVICES", quantity=None, totalBudget=40_000, location="Gurgaon")),
    # More units, currencies and number words
    ("Require 3 servers for the Hyderabad data room, total 18 lakh, by 1 Feb",
     dict(category="IT_HARDWARE", quantity=3, totalBudget=1_800_000, neededBy=next_date(2, 1), location="Hyderabad")),
    ("25 webcams for Noida at Rs. 3,200 each",
     dict(category="IT_HARDWARE", quantity=25, unitPrice=3_200, location="Noida")),
    ("Need 2 crore worth of laptops for Bangalore, 250 units",
     dict(category="IT_HARDWARE", quantity=250, totalBudget=20_000_000, location="Bangalore")),
    ("8 filing cabinets for Kolkata, 14 thousand each, within a month",
     dict(category="FURNITURE", quantity=8, unitPrice=14_000, location="Kolkata")),
    ("Catering for 120 people at the Pune offsite on 15 Feb, 900 per person",
     dict(category="FACILITIES_SERVICES", quantity=120, unitPrice=900, neededBy=next_date(2, 15), location="Pune")),
    ("toner cartridges x 40 for Mumbai, 3500 each",
     dict(category="OFFICE_SUPPLIES", quantity=40, unitPrice=3_500, location="Mumbai")),
    ("Figma seats for 18 designers in Bangalore, 1,500 per seat per month",
     dict(category="SOFTWARE", quantity=18, unitPrice=1_500, location="Bangalore")),
    ("Our Ahmedabad branch needs 6 lockers, budget 50 thousand",
     dict(category="FURNITURE", quantity=6, totalBudget=50_000, location="Ahmedabad")),
    ("Get two dozen mice for the Chennai support team",
     dict(category="IT_HARDWARE", quantity=24, location="Chennai")),
    ("Need fifteen docking stations in Pune by 30 Jan",
     dict(category="IT_HARDWARE", quantity=15, neededBy=next_date(1, 30), location="Pune")),
    ("Security guards for the Delhi office for 3 months, 2 guards, total 1.3 lakh",
     dict(category="FACILITIES_SERVICES", quantity=2, totalBudget=130_000, location="Delhi")),
]


def preview(url, text, force_rules, token):
    req = urllib.request.Request(
        url + "/api/intake/preview",
        data=json.dumps({"text": text, "forceRules": force_rules}).encode("utf-8"),
        headers={"Content-Type": "application/json; charset=utf-8", "Authorization": f"Bearer {token}"},
    )
    with urllib.request.urlopen(req, timeout=120) as r:
        return json.load(r)


def same(expected, actual):
    if isinstance(expected, dt.date):
        return actual == expected.isoformat()
    if expected is None:
        return actual is None
    if isinstance(expected, (int, float)) and actual is not None:
        return abs(float(actual) - expected) < 0.01
    return expected == actual


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--url", default="http://localhost:8080")
    ap.add_argument("--rules", action="store_true", help="force the rule-based parser")
    ap.add_argument("--token", default="demo-asha-token", help="bearer token of any signed-in user")
    args = ap.parse_args()

    total_fields = total_ok = llm_answers = 0
    latencies = []
    print(f"{'#':>2}  {'src':5} {'fields':>6} {'ms':>6}  misses")
    for i, (text, expected) in enumerate(CASES, 1):
        start = time.perf_counter()
        ex = preview(args.url, text, args.rules, args.token)["extraction"]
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
