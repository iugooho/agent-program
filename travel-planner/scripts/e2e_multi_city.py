"""多城连线端到端：成都 → 重庆 → 贵阳，看排期是否按城分、交通是否按段算。"""

from __future__ import annotations

import json
import sys
import time
import urllib.request

BASE = "http://127.0.0.1:8100"
HEAD = {"Content-Type": "application/json", "X-Internal-Token": "dev-internal-token"}


def call(path: str, body: dict | None = None, method: str = "POST") -> dict:
    data = json.dumps(body, ensure_ascii=False).encode("utf-8") if body is not None else None
    req = urllib.request.Request(BASE + path, data=data, headers=HEAD, method=method)
    with urllib.request.urlopen(req, timeout=60) as resp:
        return json.loads(resp.read().decode("utf-8"))


def wait(run_id: str, timeout: float = 180) -> dict:
    deadline = time.time() + timeout
    while time.time() < deadline:
        snap = call(f"/internal/runs/{run_id}", method="GET")
        if snap.get("status") in ("completed", "failed", "cancelled", "awaiting"):
            return snap
        time.sleep(2)
    return snap


def main() -> int:
    query = sys.argv[1] if len(sys.argv) > 1 else "从成都出发，重庆玩2天，再去贵阳玩2天，2个人，预算5000，12月5日出发"
    started = call("/internal/runs", {"query": query, "user_id": "e2e",
                                      "intent": "plan", "client_ip": "127.0.0.1"})
    run_id = started.get("run_id") or started.get("runId")
    print("run_id", run_id)
    snap = wait(run_id)
    print("status", snap.get("status"), "missing", snap.get("missing_fields"))
    if snap.get("status") != "completed":
        print(json.dumps(snap, ensure_ascii=False)[:1500])
        return 1
    data = call(f"/internal/runs/{run_id}/itinerary", method="GET")
    plan = data["itinerary"]
    print("title", plan.get("title"))
    print("summary", plan.get("summary"))
    print("cities", plan.get("route_cities"))
    print("total", plan.get("estimated_total"), plan.get("budget_breakdown"))
    for day in plan.get("days") or []:
        print(f"  D{day['day']} {day.get('date')} [{day.get('city')}] {day.get('theme')}")
        for seg in day.get("segments") or []:
            note = f"  // {seg['note']}" if seg.get("note") else ""
            print(f"    {seg['start']}-{seg['end']} {seg['type_label']} {seg['name']} ¥{seg['cost']}{note}")
    print("legs:")
    for leg in plan.get("legs") or []:
        picked = leg.get("picked") or {}
        print(f"  {leg['date']} {leg['from']}→{leg['to']} ({leg['role']}) "
              f"候选 {len(leg.get('options') or [])} 首选 {picked.get('no')} "
              f"{picked.get('depart')}→{picked.get('arrive')} ¥{picked.get('price')}")
    print("hotels:", [f"{h.get('city')}:{h.get('name')}/${h.get('price')}"
                      for h in plan.get("hotel_options") or []])
    print("hotel_note", plan.get("hotel_note"))
    print("checklist:")
    for line in plan.get("booking_checklist") or []:
        print("  -", line)
    print("data_notes:")
    for line in plan.get("data_notes") or []:
        print("  -", line)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
