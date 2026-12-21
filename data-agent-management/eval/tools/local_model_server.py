#
# Copyright 2024-2026 the original author or authors.
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     https://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.
#
"""Local model endpoint for running the eval with DeepSeek (or any OpenAI-compatible chat API).

DeepSeek offers no embedding API, so this one process serves both models on 127.0.0.1:
  - POST /v1/embeddings      -> computed locally with fastembed (default BAAI/bge-small-zh-v1.5)
  - any other path           -> relayed to UPSTREAM_BASE_URL (default https://api.deepseek.com)

The relay also returns each chat response with a plain Content-Length body. Through some
HTTPS proxies the upstream's chunked responses reached the backend's Apache HttpClient 5
truncated (JSON parse error at line 1, column 1); the JDK client read them fine.

Usage:
  pip install fastembed requests
  UPSTREAM_API_KEY=... python local_model_server.py [model_cache_dir]
Then add two model configs in DataAgent, both with provider "custom" and base URL
http://127.0.0.1:18080: CHAT (model deepseek-flash, completions path /v1/chat/completions)
and EMBEDDING (model bge-small-zh-v1.5, embeddings path /v1/embeddings).
"""
import json
import os
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import requests
from fastembed import TextEmbedding

PORT = int(os.environ.get("LOCAL_MODEL_PORT", "18080"))
UPSTREAM = os.environ.get("UPSTREAM_BASE_URL", "https://api.deepseek.com").rstrip("/")
API_KEY = os.environ.get("UPSTREAM_API_KEY", "")
EMBED_MODEL = os.environ.get("EMBED_MODEL", "BAAI/bge-small-zh-v1.5")
MODEL = TextEmbedding(EMBED_MODEL, cache_dir=sys.argv[1] if len(sys.argv) > 1 else None)
SESSION = requests.Session()


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def _body(self):
        if "chunked" in self.headers.get("Transfer-Encoding", "").lower():
            out = b""
            while True:
                size = int(self.rfile.readline().split(b";")[0].strip() or b"0", 16)
                if size == 0:
                    while self.rfile.readline() not in (b"\r\n", b"\n", b""):
                        pass
                    return out
                out += self.rfile.read(size)
                self.rfile.readline()
        return self.rfile.read(int(self.headers.get("Content-Length", 0)))

    def _send(self, code, body, ctype="application/json"):
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _embed(self, raw):
        req = json.loads(raw or b"{}")
        inp = req.get("input", [])
        texts = [inp] if isinstance(inp, str) else list(inp)
        vectors = [v.tolist() for v in MODEL.embed(texts)] if texts else []
        data = [{"object": "embedding", "index": i, "embedding": v} for i, v in enumerate(vectors)]
        self._send(200, json.dumps({"object": "list", "model": req.get("model", EMBED_MODEL), "data": data,
                                    "usage": {"prompt_tokens": 0, "total_tokens": 0}}).encode())

    def _relay(self, method, raw):
        headers = {"Content-Type": "application/json", "Accept": self.headers.get("Accept", "application/json")}
        if API_KEY:
            headers["Authorization"] = "Bearer " + API_KEY
        r = SESSION.request(method, UPSTREAM + self.path, data=raw or None, headers=headers, stream=True,
                            timeout=600)
        ctype = r.headers.get("Content-Type", "application/json")
        if "text/event-stream" in ctype:
            self.send_response(r.status_code)
            self.send_header("Content-Type", ctype)
            self.send_header("Connection", "close")
            self.end_headers()
            for chunk in r.iter_content(chunk_size=None):
                self.wfile.write(chunk)
                self.wfile.flush()
            self.close_connection = True
        else:
            self._send(r.status_code, r.content, ctype)

    def do_GET(self):
        self._relay("GET", None)

    def do_POST(self):
        raw = self._body()
        if self.path.rstrip("/").endswith("embeddings"):
            self._embed(raw)
        else:
            self._relay("POST", raw)

    def log_message(self, fmt, *args):
        sys.stderr.write("%s %s\n" % (self.command, self.path))


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
