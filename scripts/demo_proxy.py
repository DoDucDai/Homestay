#!/usr/bin/env python3
"""Loopback-only gateway to the published Homestay demo; never opens SQL."""
from http.client import HTTPSConnection, HTTPException
from http.cookies import SimpleCookie, CookieError
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import html
import re
import ssl
from urllib.parse import urlsplit

UPSTREAM_HOST = "homestay-mochi-demo.vercel.app"
UPSTREAM = "https://" + UPSTREAM_HOST
LOCAL_COOKIE = "HOMESTAY_DEMO_SESSION"
REMOTE_COOKIE = "HOMESTAY_SESSION"
MAX_BODY = 8 * 1024 * 1024
MAX_RESPONSE = 32 * 1024 * 1024
REQUEST_HEADERS = frozenset((
    "accept", "accept-language", "content-type", "cache-control", "user-agent",
    "x-csrf-token", "x-xsrf-token", "x-requested-with", "idempotency-key",
    "if-match", "if-none-match", "if-modified-since", "range", "if-range",
))
HOP_HEADERS = frozenset((
    "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
    "te", "trailer", "transfer-encoding", "upgrade", "content-length",
    "set-cookie", "location", "strict-transport-security", "alt-svc",
    "cache-control", "access-control-allow-origin", "access-control-allow-credentials",
))


def session_cookie(value):
    cookies = SimpleCookie()
    try:
        cookies.load(value or "")
    except CookieError:
        return None
    if LOCAL_COOKIE in cookies:
        return REMOTE_COOKIE + "=" + cookies[LOCAL_COOKIE].coded_value
    return None


def response_cookie(value):
    cookies = SimpleCookie()
    try:
        cookies.load(value)
    except CookieError:
        return None
    if REMOTE_COOKIE not in cookies:
        return None
    cookie = cookies[REMOTE_COOKIE]
    if cookie["domain"] and cookie["domain"].lstrip(".").lower() not in (
            UPSTREAM_HOST, "homestay-mochi-demo.onrender.com"):
        return None
    cookie["domain"] = ""
    return LOCAL_COOKIE + cookie.OutputString()[len(REMOTE_COOKIE):]


class DemoServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = False
    request_queue_size = 32

    def __init__(self, port, scheme="http"):
        super().__init__(("127.0.0.1", port), DemoHandler)
        self.scheme = scheme
        self.origin = f"{scheme}://localhost:{self.server_port}"
        self.allowed_hosts = {f"localhost:{self.server_port}", f"127.0.0.1:{self.server_port}"}


class DemoHandler(BaseHTTPRequestHandler):
    server_version = "HomestayDemo/1"
    protocol_version = "HTTP/1.0"

    def setup(self):
        super().setup()
        self.connection.settimeout(30)

    def log_message(self, *_):
        # Recovery URLs may contain tokens. Never log paths, cookies or request bodies.
        pass

    def error(self, status, message):
        self.close_connection = True
        body = ("<!doctype html><html lang='vi'><meta charset='utf-8'>"
                "<title>Homestay demo</title><h1>Demo dùng dữ liệu online</h1><p>"
                + html.escape(message) + "</p></html>").encode()
        self.send_response(status)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Homestay-Mode", "shared-demo")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def proxy(self):
        self.close_connection = True
        # The base handler normalizes //; inspect the original wire target too.
        target = self.requestline.split()[1]
        if not target.startswith("/") or target.startswith("//"):
            return self.error(400, "Đường dẫn không hợp lệ.")
        hosts = self.headers.get_all("Host", [])
        if len(hosts) != 1 or hosts[0].lower() not in self.server.allowed_hosts:
            return self.error(421, "Hãy dùng địa chỉ localhost được hiển thị trong terminal.")
        if "\\" in self.path or any(ord(c) < 32 or ord(c) == 127 for c in self.path):
            return self.error(400, "Đường dẫn không hợp lệ.")
        origin = self.server.scheme + "://" + hosts[0].lower()
        origins = self.headers.get_all("Origin", [])
        if len(origins) > 1 or (origins and origins[0] != origin):
            return self.error(403, "Yêu cầu phải xuất phát từ trang demo local này.")
        if self.command not in ("GET", "HEAD", "OPTIONS"):
            if self.headers.get("Sec-Fetch-Site") == "cross-site":
                return self.error(403, "Không chấp nhận thao tác từ trang khác.")
            if not origins and self.headers.get("Sec-Fetch-Site") != "same-origin":
                return self.error(403, "Thiếu thông tin nguồn của thao tác.")
        lengths = self.headers.get_all("Content-Length", [])
        if self.headers.get("Transfer-Encoding") or len(lengths) > 1:
            return self.error(400, "Định dạng nội dung không được hỗ trợ.")
        if lengths and (not lengths[0].isascii() or not lengths[0].isdigit()):
            return self.error(400, "Kích thước nội dung không hợp lệ.")
        size = int(lengths[0]) if lengths else 0
        if size > MAX_BODY:
            return self.error(413, "Nội dung vượt giới hạn 8 MiB.")
        try:
            body = self.rfile.read(size) if size else None
        except OSError:
            return self.error(408, "Hết thời gian nhận yêu cầu.")
        if size and len(body) != size:
            return self.error(400, "Nội dung chưa đầy đủ.")
        headers = {key: value for key, value in self.headers.items() if key.lower() in REQUEST_HEADERS}
        headers["Accept-Encoding"] = "identity"
        cookie = session_cookie(self.headers.get("Cookie"))
        # Only fingerprinted static files can share a cached response across sessions.
        parts = urlsplit(self.path)
        public_asset = self.command in ("GET", "HEAD") and bool(re.fullmatch(
            r"/assets/[a-f0-9]{20}/(?:css|js|ai)/(?:[a-zA-Z0-9_-]+/)*[a-zA-Z0-9_-]+\.[a-zA-Z0-9]+",
            parts.path))
        if cookie and not public_asset:
            headers["Cookie"] = cookie
        if origins:
            headers["Origin"] = UPSTREAM
        if self.headers.get("Referer", "").startswith(origin + "/"):
            headers["Referer"] = UPSTREAM + "/"
        upstream = HTTPSConnection(UPSTREAM_HOST, timeout=45, context=ssl.create_default_context())
        started_response = False
        try:
            upstream.request(self.command, self.path, body=body, headers=headers)
            response = upstream.getresponse()
            data = response.read(MAX_RESPONSE + 1)
            if len(data) > MAX_RESPONSE:
                return self.error(502, "Phản hồi online vượt giới hạn demo local.")
            response_headers = response.getheaders()
            if (self.command != "HEAD" and "text/html" in response.getheader("Content-Type", "").lower()
                    and not response.getheader("Content-Encoding") and b"</body>" in data):
                banner = (b'<aside aria-label="Demo online" style="position:fixed;bottom:8px;left:8px;'
                          b'z-index:2147483647;padding:6px 10px;border-radius:8px;background:#172554;'
                          b'color:white;font:12px system-ui;pointer-events:none">'
                          + "DEMO · Dữ liệu online dùng chung".encode() + b'</aside>')
                data = data.replace(b"</body>", banner + b"</body>", 1)
                response_headers = [(k, v) for k, v in response_headers
                                    if k.lower() not in ("etag", "content-md5", "digest")]
            started_response = True
            self.send_response(response.status)
            connection_headers = {x.strip().lower() for x in response.getheader("Connection", "").split(",")}
            for key, value in response_headers:
                lower = key.lower()
                if lower == "set-cookie":
                    mapped = response_cookie(value)
                    if mapped:
                        self.send_header("Set-Cookie", mapped)
                elif lower == "location":
                    parts = urlsplit(value)
                    if parts.scheme == "https" and parts.netloc.lower() in (
                            UPSTREAM_HOST, "homestay-mochi-demo.onrender.com"):
                        value = origin + (parts.path or "/")
                        if parts.query:
                            value += "?" + parts.query
                        if parts.fragment:
                            value += "#" + parts.fragment
                    self.send_header(key, value)
                elif lower not in HOP_HEADERS and lower not in connection_headers:
                    self.send_header(key, value)
            cache = response.getheader("Cache-Control", "")
            directives = {part.strip().lower() for part in cache.split(",")}
            asset_cached = (public_asset and response.status == 200 and not response.getheader("Set-Cookie")
                            and {"immutable", "public"} <= directives and not {"no-store", "private"} & directives
                            and "text/html" not in response.getheader("Content-Type", "").lower())
            self.send_header("Cache-Control", cache if asset_cached else "no-store")
            self.send_header("X-Homestay-Mode", "shared-demo")
            self.send_header("Content-Length", str(len(data)) if self.command != "HEAD"
                             else response.getheader("Content-Length", "0"))
            self.end_headers()
            if self.command != "HEAD":
                self.wfile.write(data)
        except (OSError, ValueError, HTTPException) as error:
            if not started_response:
                self.error(504 if isinstance(error, TimeoutError) else 502,
                           "Không kết nối được demo online. Hãy thử lại; dữ liệu local không được sử dụng.")
        finally:
            upstream.close()

    do_GET = do_HEAD = do_POST = do_PUT = do_PATCH = do_DELETE = do_OPTIONS = proxy


def run(port=8080, tls_cert=None, tls_key=None):
    if not 1 <= port <= 65535:
        raise ValueError("Demo port must be 1..65535.")
    if bool(tls_cert) != bool(tls_key):
        raise ValueError("Provide both --tls-cert and --tls-key.")
    with DemoServer(port, "https" if tls_cert else "http") as server:
        if tls_cert:
            context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
            context.load_cert_chain(tls_cert, tls_key)
            server.socket = context.wrap_socket(server.socket, server_side=True)
        print(f"DEMO — DỮ LIỆU ONLINE DÙNG CHUNG\n{server.origin}\nNguồn: {UPSTREAM}\n"
              "Mọi thay đổi sẽ ghi vào demo online. Ctrl+C để dừng.", flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass
    return 0
