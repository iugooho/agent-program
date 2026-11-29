"""验收：需求说不全时，一次给出填空表；留空的可选项按默认继续，不二次追问。"""
import json
import time
import uuid

import httpx

BASE = "http://127.0.0.1:8100"
H = {"x-internal-token": "dev-internal-token"}
trip = "fill-form-" + uuid.uuid4().hex[:6]

with httpx.Client(timeout=30) as c:
    r = c.post(f"{BASE}/internal/runs", headers=H, json={
        "trip_id": trip,
        "thread_id": trip,
        "query": "想去西安玩",
        "intent": "plan",
    })
    r.raise_for_status()
    rid = r.json()["run_id"]
    print("run", rid, r.json()["status"])

    def wait(statuses, limit=150):
        for _ in range(limit):
            d = c.get(f"{BASE}/internal/runs/{rid}", headers=H).json()
            if d["status"] in statuses:
                return d
            if d["status"] == "failed":
                print(json.dumps(d, ensure_ascii=False)[:800])
                raise SystemExit(1)
            time.sleep(1)
        raise SystemExit(f"timeout, last={d['status']}")

    d = wait({"awaiting", "completed", "failed"})
    print("status:", d["status"])
    for q in d.get("questions") or []:
        print(f"  - {q['field']:11s} {q['question']:10s} hint={q.get('hint'):24s} optional={q.get('optional')}")

    if d["status"] != "awaiting":
        raise SystemExit("预期 awaiting")

    # 只填两项必填，出发地/预算故意留空
    r = c.post(f"{BASE}/internal/runs/{rid}/resume", headers=H,
               json={"answers": [{"field": "days", "value": "3"}, {"field": "people", "value": "2"}]})
    r.raise_for_status()
    d = wait({"awaiting", "completed", "failed"})
    if d["status"] == "awaiting":
        print("！！仍被追问：", [q["field"] for q in d["questions"]])
        raise SystemExit(1)
    print("resume 后 status:", d["status"])
    it = c.get(f"{BASE}/internal/runs/{rid}/itinerary", headers=H).json().get("itinerary") or {}
    print("days:", len(it.get("days") or []), "people:", it.get("people"),
          "total:", it.get("estimated_total") or it.get("total"))
    # 出发地留空时应按 IP 定位的城市算，这里把稿子开头打出来人工核对
    md = c.get(f"{BASE}/internal/runs/{rid}/markdown", headers=H).json().get("content", "")
    line = next((x for x in md.splitlines() if "出发" in x and "→" in x), "")
    print("出发段:", line.replace("**", "").strip()[:80])
    for leg in it.get("legs") or []:
        picked = leg.get("picked") or {}
        print(f"  {leg.get('role')}: {picked.get('mode')} | {picked.get('seat')} | ¥{picked.get('price')}")
    print("OK")
