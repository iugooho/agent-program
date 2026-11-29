"""多轮验证：正常规划 → 闲聊 → 确认行程未被污染 → 继续调整。"""

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
sys.stdout.reconfigure(encoding="utf-8", errors="replace")

from app.engine import create_engine

e = create_engine(echo=False)
print("=" * 60)

s1 = e.chat("成都出发，去云南5天4晚，两个人，预算8000，休闲不累")
print("[1] intent =", s1.get("intent"), "| 有 draft =", bool(s1.get("draft")),
      "| 总费用 =", (s1.get("draft") or {}).get("total_cost"))

for i, text in enumerate(["你是谁", "你好", "谢谢", "你能做什么", "帮我做份PPT"], start=2):
    s = e.chat(text)
    print(f"[{i}] {text} → intent={s.get('intent')} | {str(s.get('answer'))[:34]}".replace("\n", " "))

state = e.snapshot()
print("[7] 闲聊后 draft 还在 =", bool(state.get("draft")),
      "| 行程单字数 =", len(str(state.get("final_markdown") or "")))
print("[8] /show 首行 =", e.current_markdown()[:52].replace("\n", " "))

s = e.chat("谢谢，帮我加一天丽江")
print("[9] 调整意图 → intent =", s.get("intent"),
      "| 天数 =", (s.get("requirements") or {}).get("days"),
      "| 有新 draft =", bool(s.get("draft")))
print("=" * 60)
print("done")
