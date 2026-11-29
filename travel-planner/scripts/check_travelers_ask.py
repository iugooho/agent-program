"""验证：没说人数时，智能体必须停下来问人数，而不是默认 1 人直接出稿。

跑法：.venv\\Scripts\\python.exe ..\\scripts\\check_travelers_ask.py
"""
import json
import time
import urllib.request

BASE = "http://127.0.0.1:8100"
HEADERS = {"X-Internal-Token": "dev-internal-token", "Content-Type": "application/json"}


def call(method, path, body=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(BASE + path, data=data, headers=HEADERS, method=method)
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.loads(resp.read().decode())


def main():
    # 没提人数，也没提出发地
    run = call("POST", "/internal/runs", {
        "query": "想去西安玩3天，预算5000", "user_id": "tester", "intent": "plan"})
    run_id = run["run_id"]
    snap = {}
    for _ in range(60):
        time.sleep(2)
        snap = call("GET", f"/internal/runs/{run_id}")
        if snap.get("status") in {"completed", "failed", "awaiting_input", "cancelled"}:
            break
    print("status:", snap.get("status"))
    # 追问的题目走 SSE 的 clarify 事件下发，GET 快照里只有一个状态位
    assert snap.get("status") == "awaiting", "没说人数就该停下来问，而不是直接出稿"

    # 补齐人数后应继续出稿
    resume = call("POST", f"/internal/runs/{run_id}/resume",
                  {"answers": [{"field": "travelers", "value": "2"}]})
    for _ in range(60):
        time.sleep(2)
        snap = call("GET", f"/internal/runs/{run_id}")
        if snap.get("status") in {"completed", "failed", "awaiting_input", "cancelled"}:
            break
    print("after resume:", snap.get("status"), snap.get("error") or "")
    it = call("GET", f"/internal/runs/{run_id}/itinerary").get("itinerary") or {}
    print("people:", it.get("people"), "total:", it.get("estimated_total"))


if __name__ == "__main__":
    main()
