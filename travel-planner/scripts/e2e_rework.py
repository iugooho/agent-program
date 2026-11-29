"""端到端验证：生成一版稿 → 删一项 + 跨天挪一项 + 换酒店 → 重排 → 打印前后对比。

跑法：.venv\\Scripts\\python.exe ..\\scripts\\e2e_rework.py
"""
import json
import time
import urllib.request

BASE = "http://127.0.0.1:8100"
HEADERS = {"X-Internal-Token": "dev-internal-token", "Content-Type": "application/json"}
TERMINAL = {"completed", "failed", "awaiting", "cancelled"}


def call(method, path, body=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(BASE + path, data=data, headers=HEADERS, method=method)
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.loads(resp.read().decode())


def wait(run_id, limit=120):
    for _ in range(limit):
        time.sleep(2)
        snap = call("GET", f"/internal/runs/{run_id}")
        if snap.get("status") in TERMINAL:
            return snap
    return snap


def show(it, tag):
    print(f"--- {tag} ---")
    print(f"total={it.get('estimated_total')} costs={it.get('budget_breakdown')} hotel={it.get('selected_hotel')}")
    print(f"narrative={(it.get('narrative') or '')[:60]}")
    for day in it.get("days") or []:
        print(f"D{day['day']} {day.get('date')} cost={day.get('cost')}")
        for seg in day.get("segments") or []:
            print(f"   [{seg.get('slot')}]{seg.get('start')}-{seg.get('end')} {seg.get('name')} ¥{seg.get('cost')}")


def main():
    run = call("POST", "/internal/runs", {
        "query": "成都出发去西安玩2天，2个人，预算5000，休闲一点",
        "user_id": "tester", "intent": "plan"})
    run_id = run["run_id"]
    print("run", run_id)
    snap = wait(run_id)
    print("status", snap.get("status"), snap.get("error") or "")
    if snap.get("status") != "completed":
        return

    it = call("GET", f"/internal/runs/{run_id}/itinerary")["itinerary"]
    if not it:
        print("空成稿")
        return
    show(it, "before")
    print("hotel_options", [(h["name"], h["price"]) for h in (it.get("hotel_options") or [])])

    days = []
    for day in it.get("days") or []:
        items = []
        for seg in day.get("segments") or []:
            if seg.get("type") in {"transport", "hotel"}:
                continue
            items.append({"name": seg.get("name"), "kind": seg.get("type"), "cost": seg.get("cost"),
                          "duration_min": seg.get("duration_min"), "lat": seg.get("lat"),
                          "lng": seg.get("lng"), "address": seg.get("address"),
                          "open_time": seg.get("open_time"), "note": seg.get("note")})
        days.append({"day": day.get("day"), "date": day.get("date"), "theme": day.get("label"), "items": items})

    # 删掉第一天第二项（模拟“这个不想去”）
    if len(days[0]["items"]) > 1:
        removed = days[0]["items"].pop(1)
        print("删掉", removed["name"])
    # 把第二天第一项挪到第一天末尾（跨天挪）
    if len(days) > 1 and days[1]["items"]:
        moved = days[1]["items"].pop(0)
        days[0]["items"].append(moved)
        print("挪到第一天", moved["name"])
    # 手动补一个
    days[0]["items"].append({"name": "大唐不夜城", "kind": "attraction", "cost": 0, "duration_min": 90,
                             "lat": 0, "lng": 0, "address": "", "open_time": ""})

    hotel = None
    if len(it.get("hotel_options") or []) > 1:
        second = it["hotel_options"][1]
        hotel = {"name": second["name"], "price": second["price"]}
        print("换酒店 ->", hotel)

    new = call("PUT", f"/internal/runs/{run_id}/itinerary", {"days": days, "hotel": hotel})["itinerary"]
    show(new, "after")

    # 再取一次，确认写回内存/库里（后续“加一天”才有底稿）
    again = call("GET", f"/internal/runs/{run_id}/itinerary")["itinerary"]
    print("回写校验 total 一致:", again.get("estimated_total") == new.get("estimated_total"))


if __name__ == "__main__":
    main()
