"""事件：13 类事件、自增序号、环形缓冲，供 SSE 回放。"""

from __future__ import annotations

import threading
from collections import deque
from datetime import datetime
from typing import Any

EVENT_TYPES = (
    "run.start",
    "agent.plan",
    "agent.dispatch",
    "agent.result",
    "step.start",
    "step.end",
    "tool.call",
    "tool.result",
    "clarify",
    "itinerary",
    "answer",
    "error",
    "run.end",
)

META_KEY = "event_sink"


class EventSink:
    """单次运行的事件出口。线程安全，序号单调递增。"""

    def __init__(self, run_id: str, buffer_size: int = 200) -> None:
        self.run_id = run_id
        self._seq = 0
        self._lock = threading.Lock()
        self._buffer: deque[dict[str, Any]] = deque(maxlen=buffer_size)
        self._listeners: list[Any] = []

    def emit(self, event_type: str, payload: dict[str, Any] | None = None) -> dict[str, Any]:
        if event_type not in EVENT_TYPES:
            raise ValueError(f"unknown event type: {event_type}")
        with self._lock:
            self._seq += 1
            event = {
                "seq": self._seq,
                "type": event_type,
                "run_id": self.run_id,
                "ts": datetime.now().isoformat(timespec="milliseconds"),
            }
            # 载荷直接摊平到信封上：前端与 Java 轨迹表都按顶层字段取 agent/status/ms，
            # 多套一层 data 会让所有消费方取空值。信封字段优先，载荷不覆盖。
            for key, value in (payload or {}).items():
                if key not in event:
                    event[key] = value
            event["data"] = payload or {}
            self._buffer.append(event)
        for listener in list(self._listeners):
            try:
                listener(event)
            except Exception:  # 监听方异常不能影响主流程
                continue
        return event

    def since(self, last_seq: int = 0) -> list[dict[str, Any]]:
        with self._lock:
            return [event for event in self._buffer if event["seq"] > last_seq]

    @property
    def last_seq(self) -> int:
        with self._lock:
            return self._seq

    def subscribe(self, listener) -> None:
        self._listeners.append(listener)

    def unsubscribe(self, listener) -> None:
        if listener in self._listeners:
            self._listeners.remove(listener)


_SINKS: dict[str, EventSink] = {}
_SINKS_LOCK = threading.Lock()


def register_sink(sink: EventSink) -> EventSink:
    with _SINKS_LOCK:
        _SINKS[sink.run_id] = sink
    return sink


def get_sink(run_id: str) -> EventSink | None:
    with _SINKS_LOCK:
        return _SINKS.get(run_id)


def drop_sink(run_id: str) -> None:
    with _SINKS_LOCK:
        _SINKS.pop(run_id, None)


def sink_from_config(config: dict | None) -> EventSink | None:
    if not config:
        return None
    metadata = config.get("metadata") or {}
    sink = metadata.get(META_KEY)
    return sink if isinstance(sink, EventSink) else None


def emit(config: dict | None, event_type: str, payload: dict[str, Any] | None = None) -> None:
    sink = sink_from_config(config)
    if sink is not None:
        sink.emit(event_type, payload)
