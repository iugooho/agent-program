"""本地 OpenAI 兼容 embeddings 服务（景点语义检索用）。

模型：BAAI/bge-small-zh-v1.5（fastembed ONNX，512 维，中文）
用法：python scripts/embed-server.py [port]     默认 8101

配合后端配置：
  APP_SEARCH_ES_ENABLED=true
  APP_SEARCH_ES_ATTRACTION_INDEX=travel_attractions_n5a
  APP_SEARCH_EMBEDDING_DIMS=512
  APP_SEARCH_SEMANTIC_ENABLED=true
  APP_SEARCH_EMBEDDING_ENDPOINT=http://127.0.0.1:8101/v1
  APP_SEARCH_EMBEDDING_MODEL=BAAI/bge-small-zh-v1.5

接口：
  GET  /healthz        健康检查
  GET  /v1/models      模型列表
  POST /v1/embeddings  {"model": "...", "input": "文本" | ["文本", ...]}
"""

from __future__ import annotations

import json
import os
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

MODEL = os.environ.get("EMBED_MODEL", "BAAI/bge-small-zh-v1.5")
CACHE_DIR = os.environ.get("FASTEMBED_CACHE") or None

_embedder = None
_lock = threading.Lock()


def embedder():
    global _embedder
    with _lock:
        if _embedder is None:
            from fastembed import TextEmbedding

            _embedder = TextEmbedding(model_name=MODEL, cache_dir=CACHE_DIR)
        return _embedder


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):  # noqa: A003
        pass

    def _json(self, code: int, payload: dict) -> None:
        body = json.dumps(payload, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):  # noqa: N802
        if self.path.rstrip("/") in ("/healthz", "/v1/models"):
            dims = len(next(iter(embedder().embed(["探针"]))))
            self._json(200, {"status": "ok", "model": MODEL, "dims": dims})
            return
        self._json(404, {"error": "not found"})

    def do_POST(self):  # noqa: N802
        if not self.path.rstrip("/").endswith("/embeddings"):
            self._json(404, {"error": "not found"})
            return
        try:
            length = int(self.headers.get("Content-Length") or 0)
            req = json.loads(self.rfile.read(length) or b"{}")
        except ValueError:
            self._json(400, {"error": "bad json"})
            return

        raw = req.get("input")
        texts = [raw] if isinstance(raw, str) else list(raw or [])
        texts = [str(t) for t in texts if str(t).strip()]
        if not texts:
            self._json(400, {"error": "empty input"})
            return

        t0 = time.time()
        vectors = [v.tolist() for v in embedder().embed(texts)]
        self._json(
            200,
            {
                "object": "list",
                "model": req.get("model") or MODEL,
                "data": [
                    {"object": "embedding", "index": i, "embedding": v}
                    for i, v in enumerate(vectors)
                ],
                "usage": {
                    "prompt_tokens": sum(len(t) for t in texts),
                    "total_tokens": 0,
                    "elapsed_ms": int((time.time() - t0) * 1000),
                },
            },
        )


def main() -> None:
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8101
    print(f"loading {MODEL} ...", flush=True)
    embedder()
    print(f"ready on http://127.0.0.1:{port}", flush=True)
    ThreadingHTTPServer(("127.0.0.1", port), Handler).serve_forever()


if __name__ == "__main__":
    main()
