r"""真实 PG 冒烟：建表、写状态、换进程读回，验证"重启后还能接着改"。

不属于 pytest（依赖外部实例），手动跑：
  $env:CHECKPOINT_DB_URL="postgresql://postgres@127.0.0.1:5434/tripstar_checkpoint"
  ..\.venv\Scripts\python.exe scripts\checkpoint_smoke.py write
  ..\.venv\Scripts\python.exe scripts\checkpoint_smoke.py read
"""

from __future__ import annotations

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from langchain_core.messages import HumanMessage  # noqa: E402

from app import checkpoint  # noqa: E402
from app.engine import TripPlannerEngine  # noqa: E402

THREAD = "trip:pg-smoke"


def main() -> None:
    mode = sys.argv[1] if len(sys.argv) > 1 else "write"
    print("describe:", checkpoint.describe())
    print("saver:", type(checkpoint.get_checkpointer()).__name__)
    engine = TripPlannerEngine(thread_id=THREAD, echo=False)

    if mode == "write":
        before = engine.snapshot()
        print("before keys:", sorted(before))
        # 直接往这一 thread 写一条带消息的状态，模拟"跑过一轮后的存档"
        engine.graph.update_state(
            {"configurable": {"thread_id": THREAD}},
            {"messages": [HumanMessage(content="我想去大理 5 天")]},
        )
        after = engine.snapshot()
        print("after messages:", len(after.get("messages") or []))
    else:
        state = engine.snapshot()
        msgs = state.get("messages") or []
        print("messages:", len(msgs), [m.content for m in msgs][:2])
        assert msgs, "新进程没读到存档，PG 持久化没生效"
        print("OK: 换进程后仍能读到同一 thread 的存档")

    checkpoint.close_checkpointer()


if __name__ == "__main__":
    main()
