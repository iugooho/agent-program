"""磁盘缓存，减少高德/天气等重复请求。"""

from __future__ import annotations

import hashlib
import json
import time
from pathlib import Path
from typing import Any

from app.config import settings


class DiskCache:
    def __init__(self, root: Path | None = None, enabled: bool = True) -> None:
        self.root = root or settings.cache_dir
        self.root.mkdir(parents=True, exist_ok=True)
        self.enabled = enabled

    def _path(self, namespace: str, key: str) -> Path:
        digest = hashlib.sha1(key.encode("utf-8")).hexdigest()[:20]
        folder = self.root / namespace
        folder.mkdir(parents=True, exist_ok=True)
        return folder / f"{digest}.json"

    def get(self, namespace: str, key: str, ttl: int) -> Any | None:
        if not self.enabled:
            return None
        path = self._path(namespace, key)
        if not path.exists():
            return None
        try:
            payload = json.loads(path.read_text(encoding="utf-8"))
        except Exception:
            return None
        if time.time() - payload.get("_ts", 0) > ttl:
            return None
        return payload.get("data")

    def set(self, namespace: str, key: str, data: Any) -> None:
        if not self.enabled:
            return
        path = self._path(namespace, key)
        try:
            path.write_text(
                json.dumps({"_ts": time.time(), "data": data}, ensure_ascii=False),
                encoding="utf-8",
            )
        except Exception:
            pass


cache = DiskCache()
