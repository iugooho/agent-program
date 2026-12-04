r"""查看某个 thread 存档里到底有什么（验证跨进程读到旧行程）。

  ..\.venv\Scripts\python.exe scripts\checkpoint_state.py trip:1
"""

from __future__ import annotations

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from app import checkpoint  # noqa: E402
from app.engine import TripPlannerEngine  # noqa: E402


def main() -> None:
    thread = sys.argv[1] if len(sys.argv) > 1 else "trip:1"
    engine = TripPlannerEngine(thread_id=thread, echo=False)
    state = engine.snapshot()
    draft = state.get("draft") or {}
    days = draft.get("days") or []
    print("thread:", thread)
    print("keys:", sorted(state))
    print("title:", draft.get("title"))
    print("days:", len(days), [d.get("theme") or d.get("city") for d in days])
    print("final_markdown len:", len(state.get("final_markdown") or ""))
    checkpoint.close_checkpointer()


if __name__ == "__main__":
    main()
