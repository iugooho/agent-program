"""本地 OpenAI 兼容的 embeddings 端点，只服务 GraphRAG 索引这一件事。

为什么需要它：DeepSeek 只提供 chat，没有 /v1/embeddings（实测 404），而 GraphRAG
在建索引和检索时都要向量。这里用 fastembed 跑 BAAI/bge-small-zh-v1.5（512 维，
中文、ONNX、不需要 torch），暴露成 OpenAI 协议，GraphRAG 侧只改 api_base 就能接上。

不引 FastAPI：整个服务只有一个路由，http.server 足够，少一层依赖少一处装不上的风险。

用法：python embed_server.py [port]
"""

from __future__ import annotations

import json
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

MODEL = "BAAI/bge-small-zh-v1.5"

_embedder = None
_lock = threading.Lock()


def embedder():
    """懒加载：进程起来就加载模型会让第一条健康检查等十几秒。"""
    global _embedder
    with _lock:
        if _embedder is None:
            from fastembed import TextEmbedding

            _embedder = TextEmbedding(model_name=MODEL)
        return _embedder


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):  # noqa: A003 - 覆盖基类签名
        pass  # 索引阶段请求很密，日志只会淹掉真正的报错

    def _json(self, code: int, payload: dict) -> None:
        body = json.dumps(payload, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):  # noqa: N802 - BaseHTTPRequestHandler 约定
        if self.path.rstrip("/") in ("/healthz", "/v1/models"):
            self._json(200, {"status": "ok", "model": MODEL})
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
                "usage": {"prompt_tokens": sum(len(t) for t in texts), "total_tokens": 0},
            },
        )


def main() -> None:
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8101
    print(f"loading {MODEL} ...", flush=True)
    embedder()  # 先加载，别让第一批请求撞上冷启动
    print(f"ready on http://127.0.0.1:{port}", flush=True)
    ThreadingHTTPServer(("127.0.0.1", port), Handler).serve_forever()


if __name__ == "__main__":
    main()
