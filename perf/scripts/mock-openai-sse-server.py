#!/usr/bin/env python3
"""
Local Mock OpenAI-compatible SSE Server for deterministic WebFlux/SSE capacity benchmarks.

Eliminates external LLM provider rate limits (HTTP 429) and network jitter so
`perf/scripts/sse-benchmark.ps1` measures the Java backend's own concurrency,
R2DBC pool, Redis admission lease, and Netty direct memory limits.

Usage:
    python -X utf8 perf/scripts/mock-openai-sse-server.py --port 18080 --ttft-ms 120 --token-interval-ms 25 --tokens 16
"""

from __future__ import annotations

import argparse
import hashlib
import json
import math
import time
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any


class MockOpenAiConfig:
    def __init__(self, ttft_ms: int = 120, token_interval_ms: int = 25,
                 tokens: int = 16, embedding_dim: int = 1024):
        self.ttft_ms = max(0, ttft_ms)
        self.token_interval_ms = max(0, token_interval_ms)
        self.tokens = max(1, tokens)
        self.embedding_dim = max(8, embedding_dim)


def deterministic_vector(text: str, dim: int) -> list[float]:
    digest = hashlib.sha256(text.encode("utf-8")).digest()
    raw = [((digest[i % len(digest)] / 255.0) * 2.0 - 1.0) for i in range(dim)]
    norm = math.sqrt(sum(v * v for v in raw)) or 1.0
    return [round(v / norm, 6) for v in raw]


def build_handler(config: MockOpenAiConfig):
    sample_tokens = [
        "SSE", "（Server-Sent Events）", "基于", "HTTP", "长连接", "实现",
        "服务端", "到", "客户端", "的", "单向", "流式", "文本", "推送", "。", "\n"
    ]

    class MockOpenAiHandler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, format: str, *args: Any) -> None:
            return

        def _read_json(self) -> dict[str, Any]:
            length = int(self.headers.get("Content-Length", "0") or "0")
            raw = self.rfile.read(length) if length > 0 else b"{}"
            try:
                return json.loads(raw.decode("utf-8"))
            except json.JSONDecodeError:
                return {}

        def _send_json(self, status: int, payload: dict[str, Any]) -> None:
            body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def do_GET(self) -> None:
            if self.path.rstrip("/") in ("", "/health", "/v1/models"):
                self._send_json(200, {
                    "status": "ok",
                    "object": "list",
                    "data": [{"id": "mock-chat", "object": "model"}],
                })
                return
            self._send_json(404, {"error": "not_found"})

        def do_POST(self) -> None:
            path = self.path.split("?", 1)[0].rstrip("/")
            body = self._read_json()

            if path.endswith("/embeddings"):
                inputs = body.get("input", [""])
                if isinstance(inputs, str):
                    inputs = [inputs]
                data = [
                    {"object": "embedding", "index": idx, "embedding": deterministic_vector(str(text), config.embedding_dim)}
                    for idx, text in enumerate(inputs)
                ]
                self._send_json(200, {
                    "object": "list",
                    "model": body.get("model", "mock-embedding"),
                    "data": data,
                    "usage": {"prompt_tokens": len(inputs) * 8, "total_tokens": len(inputs) * 8},
                })
                return

            if path.endswith("/chat/completions"):
                model = body.get("model", "mock-chat")
                stream = bool(body.get("stream", False))
                tokens = [sample_tokens[i % len(sample_tokens)] for i in range(config.tokens)]

                if config.ttft_ms > 0:
                    time.sleep(config.ttft_ms / 1000.0)

                if not stream:
                    text = "".join(tokens)
                    self._send_json(200, {
                        "id": f"chatcmpl-{uuid.uuid4().hex[:12]}",
                        "object": "chat.completion",
                        "created": int(time.time()),
                        "model": model,
                        "choices": [{
                            "index": 0,
                            "message": {"role": "assistant", "content": text},
                            "finish_reason": "stop",
                        }],
                        "usage": {"prompt_tokens": 32, "completion_tokens": len(tokens), "total_tokens": 32 + len(tokens)},
                    })
                    return

                self.send_response(200)
                self.send_header("Content-Type", "text/event-stream; charset=utf-8")
                self.send_header("Cache-Control", "no-cache")
                self.send_header("Connection", "close")
                self.end_headers()

                completion_id = f"chatcmpl-{uuid.uuid4().hex[:12]}"
                created = int(time.time())
                try:
                    for idx, token in enumerate(tokens):
                        if idx > 0 and config.token_interval_ms > 0:
                            time.sleep(config.token_interval_ms / 1000.0)
                        chunk = {
                            "id": completion_id,
                            "object": "chat.completion.chunk",
                            "created": created,
                            "model": model,
                            "choices": [{"index": 0, "delta": {"content": token}, "finish_reason": None}],
                        }
                        self.wfile.write(f"data: {json.dumps(chunk, ensure_ascii=False)}\n\n".encode("utf-8"))
                        self.wfile.flush()

                    final_chunk = {
                        "id": completion_id,
                        "object": "chat.completion.chunk",
                        "created": created,
                        "model": model,
                        "choices": [{"index": 0, "delta": {}, "finish_reason": "stop"}],
                    }
                    self.wfile.write(f"data: {json.dumps(final_chunk, ensure_ascii=False)}\n\n".encode("utf-8"))
                    self.wfile.write(b"data: [DONE]\n\n")
                    self.wfile.flush()
                except (BrokenPipeError, ConnectionResetError):
                    return
                return

            self._send_json(404, {"error": f"unsupported path: {path}"})

    return MockOpenAiHandler


def create_server(host: str, port: int, config: MockOpenAiConfig) -> ThreadingHTTPServer:
    return ThreadingHTTPServer((host, port), build_handler(config))


def main() -> None:
    parser = argparse.ArgumentParser(description="Mock OpenAI SSE Server for AI-chat benchmarks")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=18080)
    parser.add_argument("--ttft-ms", type=int, default=120)
    parser.add_argument("--token-interval-ms", type=int, default=25)
    parser.add_argument("--tokens", type=int, default=16)
    parser.add_argument("--embedding-dim", type=int, default=1024)
    args = parser.parse_args()

    config = MockOpenAiConfig(
        ttft_ms=args.ttft_ms,
        token_interval_ms=args.token_interval_ms,
        tokens=args.tokens,
        embedding_dim=args.embedding_dim,
    )
    server = create_server(args.host, args.port, config)
    print(
        f"Mock OpenAI SSE Server listening on http://{args.host}:{args.port}/v1 "
        f"(ttft={config.ttft_ms}ms, interval={config.token_interval_ms}ms, tokens={config.tokens})",
        flush=True,
    )
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
