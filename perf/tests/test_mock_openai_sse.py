import importlib.util
import json
import threading
import unittest
import urllib.request
from pathlib import Path

SCRIPT_PATH = Path(__file__).resolve().parents[1] / "scripts" / "mock-openai-sse-server.py"
SPEC = importlib.util.spec_from_file_location("mock_openai_sse_server", SCRIPT_PATH)
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)


class MockOpenAiSseServerTest(unittest.TestCase):
    def setUp(self):
        self.server = MODULE.create_server(
            "127.0.0.1", 0, MODULE.MockOpenAiConfig(ttft_ms=5, token_interval_ms=1, tokens=4, embedding_dim=16)
        )
        self.port = self.server.server_address[1]
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()

    def test_streaming_chat_completions_emits_valid_sse_and_done(self):
        req = urllib.request.Request(
            f"http://127.0.0.1:{self.port}/v1/chat/completions",
            data=json.dumps({"model": "mock-chat", "stream": True, "messages": [{"role": "user", "content": "hi"}]}).encode(),
            headers={"Content-Type": "application/json"},
            method="POST",
        )
        with self.opener.open(req, timeout=5) as resp:
            self.assertEqual(200, resp.status)
            self.assertIn("text/event-stream", resp.headers.get("Content-Type", ""))
            lines = [line.decode("utf-8").strip() for line in resp if line.strip()]

        data_lines = [line[6:] for line in lines if line.startswith("data: ")]
        self.assertEqual("[DONE]", data_lines[-1])
        chunks = [json.loads(item) for item in data_lines[:-1]]
        content = "".join(c["choices"][0]["delta"].get("content", "") for c in chunks)
        self.assertTrue(len(content) > 0)
        self.assertEqual("stop", chunks[-1]["choices"][0]["finish_reason"])

    def test_embeddings_returns_normalized_vectors(self):
        req = urllib.request.Request(
            f"http://127.0.0.1:{self.port}/v1/embeddings",
            data=json.dumps({"model": "mock-emb", "input": ["hello", "world"]}).encode(),
            headers={"Content-Type": "application/json"},
            method="POST",
        )
        with self.opener.open(req, timeout=5) as resp:
            payload = json.loads(resp.read().decode("utf-8"))
        self.assertEqual(2, len(payload["data"]))
        self.assertEqual(16, len(payload["data"][0]["embedding"]))


if __name__ == "__main__":
    unittest.main()
