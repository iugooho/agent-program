# -*- coding: utf-8 -*-
"""E 部分（行程引擎与导出）端到端自测脚本。

用法（后端已在 8080 启动）：
    python scripts/e2e-itinerary.py
可用环境变量覆盖：E2E_BASE / E2E_USER / E2E_PASSWORD
"""
import json
import os
import sys
import time
import urllib.error
import urllib.request

BASE = os.environ.get("E2E_BASE", "http://localhost:8080/api/v1")
USER = os.environ.get("E2E_USER", "demo")
PASSWORD = os.environ.get("E2E_PASSWORD", "Travel@2026")

PASS = 0
FAIL = 0


def call(method, path, token=None, body=None, raw=False):
    url = BASE + path
    data = None
    headers = {}
    if body is not None:
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
        headers["Content-Type"] = "application/json; charset=utf-8"
    if token:
        headers["Authorization"] = "Bearer " + token
    request = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(request, timeout=120) as response:
            payload = response.read()
            if raw:
                return response.status, payload, dict(response.headers)
            return response.status, json.loads(payload.decode("utf-8")), dict(response.headers)
    except urllib.error.HTTPError as error:
        payload = error.read()
        try:
            parsed = json.loads(payload.decode("utf-8"))
        except Exception:
            parsed = {"raw": payload[:200].decode("utf-8", "replace")}
        return error.code, parsed, dict(error.headers)


def check(name, ok, detail=""):
    global PASS, FAIL
    if ok:
        PASS += 1
        print("  [PASS] %-42s %s" % (name, detail))
    else:
        FAIL += 1
        print("  [FAIL] %-42s %s" % (name, detail))


def login():
    status, data, _ = call("POST", "/auth/login", body={
        "loginType": "PASSWORD", "username": USER, "password": PASSWORD})
    if status != 200:
        print("登录失败：", json.dumps(data, ensure_ascii=False))
        sys.exit(1)
    print("登录成功：用户 %s" % USER)
    return data["data"]["accessToken"]


def export_once(token, itinerary_id, kind, prefix):
    status, data, _ = call("POST", "/itineraries/%d/export/%s" % (itinerary_id, kind), token)
    if status != 200:
        check("导出 %s 提交" % kind, False, "http=%s" % status)
        return
    task_id = data["data"]["taskId"]
    file_id = data["data"]["fileId"]
    for _ in range(40):
        time.sleep(0.5)
        _, task_body, _ = call("GET", "/export-tasks/" + task_id, token)
        task = task_body["data"]
        if task["status"] in ("SUCCEEDED", "FAILED"):
            break
    if task["status"] != "SUCCEEDED":
        check("导出 %s 渲染" % kind, False, task.get("failureReason") or "")
        return
    _, file_body, _ = call("GET", "/export-files/%d" % file_id, token)
    part = file_body["data"]["downloadUrl"].split("token=")[-1]
    # 故意不带 Authorization：验证 token 下载链接可匿名使用
    status, payload, headers = call("GET", "/export-files/%d/content?token=%s" % (file_id, part), raw=True)
    ok = status == 200 and payload.startswith(prefix)
    check("导出 %s" % kind, ok, "%d 字节 %s" % (len(payload), headers.get("Content-Type")))


def main():
    token = login()

    print("\n[1] 生成一份规划（旧链路，写入 travel_plan）")
    status, data, _ = call("POST", "/trips/plan", token,
                           {"message": "从上海去杭州玩2天，2个人，预算3000，不要购物，休闲一点"})
    check("POST /trips/plan", status == 200 and data.get("code") == 0,
          "mode=%s" % (data.get("data") or {}).get("mode"))
    if status != 200:
        print("  规划生成失败，后续无法继续：", json.dumps(data, ensure_ascii=False)[:300])
        return report()
    plan_id = data["data"]["savedPlanId"]

    print("\n[2] 采纳为行程（跨表桥：travel_plan -> itineraries）")
    status, data, _ = call("POST", "/itineraries/adopt/%d" % plan_id, token)
    check("POST /itineraries/adopt/{planId}", status == 200 and data.get("code") == 0)
    if status != 200:
        print("  采纳失败：", json.dumps(data, ensure_ascii=False)[:400])
        return report()
    detail = data["data"]
    trip_id = detail["id"]
    print("      itineraryId=%s version=%s days=%s totalCost=%s"
          % (trip_id, detail["version"], len(detail["days"]), detail["budget"]["total"]))

    print("\n[3] 重复采纳应幂等")
    status2, data2, _ = call("POST", "/itineraries/adopt/%d" % plan_id, token)
    check("重复采纳不新增版本", status2 == 200 and data2["data"]["id"] == trip_id)

    print("\n[4] 列表与详情")
    status, data, _ = call("GET", "/itineraries?size=5", token)
    check("GET /itineraries", status == 200 and len(data["data"]["items"]) >= 1,
          "count=%d hasMore=%s" % (len(data["data"]["items"]), data["data"]["hasMore"]))
    status, data, _ = call("GET", "/itineraries/%d" % trip_id, token)
    check("GET /itineraries/{id}", status == 200 and len(data["data"]["days"]) >= 1)
    version = data["data"]["version"]

    print("\n[5] 四类导出")
    export_once(token, trip_id, "word", b"PK\x03\x04")
    export_once(token, trip_id, "pdf", b"%PDF")
    export_once(token, trip_id, "image", b"\x89PNG")
    export_once(token, trip_id, "longtext", b"#")

    print("\n[6] 手动编辑（6 类操作之一：改天数）")
    status, data, _ = call("PATCH", "/itineraries/%d/itinerary" % trip_id, token, {
        "expectedVersion": version,
        "operations": [{"operation": "CHANGE_DAYS", "payload": {"days": 3}}],
        "notes": "延长一天"})
    check("PATCH /itineraries/{id}/itinerary", status == 200 and data["data"]["version"] == version + 1,
          "version %s -> %s" % (version, (data.get("data") or {}).get("version")))
    new_version = (data.get("data") or {}).get("version") or version

    print("\n[7] 用过期版本再改，应 409 / code 2002")
    status, data, _ = call("PATCH", "/itineraries/%d/itinerary" % trip_id, token, {
        "expectedVersion": version,
        "operations": [{"operation": "CHANGE_DAYS", "payload": {"days": 2}}]})
    check("版本冲突保护", status == 409 and data.get("code") == 2002, data.get("message", ""))

    print("\n[8] 版本列表")
    status, data, _ = call("GET", "/itineraries/%d/versions" % trip_id, token)
    check("GET /versions", status == 200 and len(data["data"]) >= 2,
          str([(item["version"], item["current"]) for item in data["data"]]))

    print("\n[9] 增量重算（空操作 = 只修时间轴）")
    status, data, _ = call("POST", "/itineraries/%d/optimize" % trip_id, token,
                           {"expectedVersion": new_version})
    check("POST /optimize", status == 200 and data.get("code") == 0,
          "version=%s" % (data.get("data") or {}).get("version"))

    print("\n[10] 分享链接可匿名访问")
    status, data, _ = call("POST", "/itineraries/%d/share" % trip_id, token)
    share_token = (data.get("data") or {}).get("shareToken")
    check("POST /share", status == 200 and share_token, share_token or "")
    if share_token:
        status, data, _ = call("GET", "/share/" + share_token)
        check("匿名 GET /share/{token}", status == 200 and data.get("code") == 0,
              (data.get("data") or {}).get("title", ""))

    print("\n[11] 未登录访问需 401")
    status, _, _ = call("GET", "/itineraries")
    check("GET /itineraries 无 token", status == 401, "http=%s" % status)

    return report()


def report():
    print("\n===== 汇总：%d 通过 / %d 失败 =====" % (PASS, FAIL))
    return 0 if FAIL == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
