#!/usr/bin/env python3
"""Local frontend server (no Docker/nginx needed).

Serves ./public and reverse-proxies /api/* to the Spring Boot backend so the
frontend's relative /api calls work exactly like they do behind nginx.

Usage:  python serve_local.py [--port 3000] [--backend http://localhost:8080]
"""
import argparse
import os
import urllib.request
import urllib.error
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer

PUBLIC_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), "public")


def make_handler(backend: str):
    class Handler(SimpleHTTPRequestHandler):
        def __init__(self, *args, **kwargs):
            super().__init__(*args, directory=PUBLIC_DIR, **kwargs)

        def log_message(self, fmt, *args):
            print("[frontend]", fmt % args)

        def end_headers(self):
            # Prevent the browser from caching static assets during local dev,
            # so edits show up on a normal refresh (no hard-refresh needed).
            self.send_header("Cache-Control", "no-store, no-cache, must-revalidate")
            super().end_headers()

        def _proxy(self, method):
            body = None
            length = int(self.headers.get("Content-Length", 0) or 0)
            if length:
                body = self.rfile.read(length)
            url = backend + self.path
            req = urllib.request.Request(url, data=body, method=method)
            for h in ("Content-Type", "Accept", "Authorization", "X-Api-Key"):
                if h in self.headers:
                    req.add_header(h, self.headers[h])
            try:
                with urllib.request.urlopen(req) as resp:
                    self.send_response(resp.status)
                    payload = resp.read()
                    ct = resp.headers.get("Content-Type", "application/json")
                    self.send_header("Content-Type", ct)
                    self.send_header("Content-Length", str(len(payload)))
                    self.end_headers()
                    self.wfile.write(payload)
            except urllib.error.HTTPError as e:
                payload = e.read()
                self.send_response(e.code)
                self.send_header("Content-Type", e.headers.get("Content-Type", "application/json"))
                self.send_header("Content-Length", str(len(payload)))
                self.end_headers()
                self.wfile.write(payload)
            except urllib.error.URLError as e:
                msg = ('{"message":"Backend unreachable at %s (%s)"}' % (backend, e.reason)).encode()
                self.send_response(502)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(msg)))
                self.end_headers()
                self.wfile.write(msg)

        def do_GET(self):
            if self.path.startswith("/api/"):
                return self._proxy("GET")
            return super().do_GET()

        def do_POST(self):
            if self.path.startswith("/api/"):
                return self._proxy("POST")
            self.send_error(405)

        def do_DELETE(self):
            if self.path.startswith("/api/"):
                return self._proxy("DELETE")
            self.send_error(405)

        def do_PUT(self):
            if self.path.startswith("/api/"):
                return self._proxy("PUT")
            self.send_error(405)

    return Handler


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=3000)
    ap.add_argument("--backend", default="http://localhost:8080")
    args = ap.parse_args()
    server = ThreadingHTTPServer(("0.0.0.0", args.port), make_handler(args.backend))
    print(f"Frontend on http://localhost:{args.port}  ->  proxying /api to {args.backend}")
    server.serve_forever()


if __name__ == "__main__":
    main()
