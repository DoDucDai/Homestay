"""Loopback HTTP regression tests. Never send writes to the online demo."""
import http.client
import subprocess
import sys
import threading
import unittest
from pathlib import Path
from unittest.mock import patch

import demo_proxy
from ubuntu_dev import development_environment


class Response:
    status = 200

    def __init__(self, data=b'{"success":true}', headers=None):
        self.data = data
        self.headers = headers or [("Content-Type", "application/json")]

    def read(self, limit):
        return self.data[:limit]

    def getheaders(self):
        return self.headers

    def getheader(self, name, default=None):
        return next((v for k, v in self.headers if k.lower() == name.lower()), default)


class ProxyTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server = demo_proxy.DemoServer(0)
        cls.origin = f"http://127.0.0.1:{cls.server.server_port}"
        cls.worker = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.worker.start()

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()
        cls.worker.join()

    def setUp(self):
        self.mock = patch("demo_proxy.HTTPSConnection").start()
        self.addCleanup(patch.stopall)
        self.mock.return_value.getresponse.return_value = Response()

    def request(self, method="GET", path="/api/auth/me", body=None, headers=None):
        c = http.client.HTTPConnection("127.0.0.1", self.server.server_port, timeout=3)
        try:
            c.request(method, path, body, headers or {})
            r = c.getresponse()
            return r.status, dict(r.getheaders()), r.read()
        finally:
            c.close()

    def test_pages_assets_and_api_use_same_fixed_upstream(self):
        for path in ("/pages/account.html", "/js/api.js", "/api/auth/me", "/ai/health"):
            self.assertEqual(self.request(path=path)[0], 200)
            self.assertEqual(self.mock.call_args.args[0], demo_proxy.UPSTREAM_HOST)
            self.assertEqual(self.mock.return_value.request.call_args.args[1], path)

    def test_preserves_csrf_and_payment_idempotency(self):
        status, _, _ = self.request("POST", body=b'{}', headers={"Origin": self.origin,
            "X-CSRF-TOKEN": "csrf", "Idempotency-Key": "one-payment",
            "Cookie": "HOMESTAY_SESSION=dev; HOMESTAY_DEMO_SESSION=online; other=private",
            "Authorization": "Bearer no", "X-Forwarded-Host": "evil.example"})
        self.assertEqual(status, 200)
        h = self.mock.return_value.request.call_args.kwargs["headers"]
        self.assertEqual(h["Origin"], demo_proxy.UPSTREAM)
        self.assertEqual(h["X-CSRF-TOKEN"], "csrf")
        self.assertEqual(h["Idempotency-Key"], "one-payment")
        self.assertEqual(h["Cookie"], "HOMESTAY_SESSION=online")
        self.assertNotIn("Authorization", h)
        self.assertNotIn("X-Forwarded-Host", h)

    def test_cookie_and_logout_keep_security_flags(self):
        for value in ("abc", ""):
            cookie = f"HOMESTAY_SESSION={value}; Path=/; Max-Age=0; Secure; HttpOnly; SameSite=Lax"
            self.mock.return_value.getresponse.return_value = Response(headers=[("Set-Cookie", cookie)])
            _, h, _ = self.request()
            self.assertTrue(h["Set-Cookie"].startswith("HOMESTAY_DEMO_SESSION="))
            for flag in ("Secure", "HttpOnly", "SameSite=Lax", "Max-Age=0"):
                self.assertIn(flag, h["Set-Cookie"])

    def test_cookie_rejects_foreign_domain(self):
        self.assertIsNone(demo_proxy.response_cookie("HOMESTAY_SESSION=x; Domain=evil.example"))

    def test_does_not_forward_other_localhost_cookies(self):
        self.assertIsNone(demo_proxy.session_cookie("HOMESTAY_SESSION=dev; other=private"))

    def test_redirect_returns_to_local_demo(self):
        self.mock.return_value.getresponse.return_value = Response(headers=[
            ("Location", demo_proxy.UPSTREAM + "/pages/login.html?changed=1#form")])
        self.assertEqual(self.request()[1]["Location"], self.origin + "/pages/login.html?changed=1#form")

    def test_untrusted_origins_are_rejected(self):
        for origin in ("null", "https://evil.example", self.origin + ".evil.example"):
            self.assertEqual(self.request("POST", headers={"Origin": origin})[0], 403)
        self.mock.assert_not_called()

    def test_cross_site_write_is_rejected(self):
        self.assertEqual(self.request("POST", headers={"Sec-Fetch-Site": "cross-site"})[0], 403)
        self.mock.assert_not_called()

    def test_write_needs_origin_context(self):
        self.assertEqual(self.request("POST")[0], 403)
        self.mock.assert_not_called()

    def test_untrusted_host_is_rejected(self):
        self.assertEqual(self.request(headers={"Host": "evil.example"})[0], 421)
        self.mock.assert_not_called()

    def test_absolute_and_backslash_paths_are_rejected(self):
        for path in ("https://evil.example/", "//evil.example/", "/bad\\path"):
            self.assertEqual(self.request(path=path)[0], 400)
        self.mock.assert_not_called()

    def test_body_limits_and_chunked_are_rejected(self):
        self.assertEqual(self.request("POST", headers={"Origin": self.origin,
            "Content-Length": str(demo_proxy.MAX_BODY + 1)})[0], 413)
        self.assertEqual(self.request("POST", headers={"Origin": self.origin,
            "Transfer-Encoding": "chunked"})[0], 400)
        self.mock.assert_not_called()

    def test_failure_never_uses_local_database(self):
        self.mock.return_value.request.side_effect = OSError("offline")
        status, headers, body = self.request()
        self.assertEqual(status, 502)
        self.assertEqual(headers["X-Homestay-Mode"], "shared-demo")
        self.assertIn("dữ liệu local không được sử dụng".encode(), body)

    def test_timeout_returns_504(self):
        self.mock.return_value.getresponse.side_effect = TimeoutError()
        self.assertEqual(self.request()[0], 504)

    def test_truncated_upstream_returns_502(self):
        self.mock.return_value.getresponse.side_effect = http.client.IncompleteRead(b"bad")
        self.assertEqual(self.request()[0], 502)

    def test_only_fingerprinted_public_assets_can_be_cached(self):
        cache = "public, max-age=31536000, immutable"
        url = "/assets/0123456789abcdefabcd/css/style.css"
        self.mock.return_value.getresponse.return_value = Response(b"body{}", [
            ("Content-Type", "text/css"), ("Cache-Control", cache)])
        self.assertEqual(self.request(path=url, headers={"Cookie": "HOMESTAY_DEMO_SESSION=abc"})[1]["Cache-Control"], cache)
        self.assertNotIn("Cookie", self.mock.return_value.request.call_args.kwargs["headers"])
        self.assertEqual(self.request(path="/api/auth/me")[1]["Cache-Control"], "no-store")
        self.mock.return_value.getresponse.return_value = Response(b"starting", [
            ("Content-Type", "text/html"), ("Cache-Control", cache)])
        self.assertEqual(self.request(path=url)[1]["Cache-Control"], "no-store")

    def test_html_has_demo_label_and_no_cache(self):
        self.mock.return_value.getresponse.return_value = Response(b"<html><body>Hello</body></html>", [
            ("Content-Type", "text/html; charset=utf-8"), ("ETag", "old"),
            ("Strict-Transport-Security", "max-age=31536000"), ("Cache-Control", "public")])
        status, headers, body = self.request()
        self.assertEqual(status, 200)
        self.assertIn("Dữ liệu online dùng chung".encode(), body)
        self.assertEqual(headers["Cache-Control"], "no-store")
        self.assertNotIn("ETag", headers)
        self.assertNotIn("Strict-Transport-Security", headers)
        self.assertEqual(int(headers["Content-Length"]), len(body))

    def test_listener_is_loopback(self):
        self.assertEqual(self.server.server_address[0], "127.0.0.1")

    def test_launcher_demo_does_not_need_java_or_env(self):
        r = subprocess.run([sys.executable, str(Path(__file__).with_name("ubuntu.py")),
                            "demo", "--port", "0"], capture_output=True, text=True)
        self.assertEqual(r.returncode, 1)
        self.assertIn("Demo port must be", r.stderr)


class DevTests(unittest.TestCase):
    def test_remote_sql_is_rejected(self):
        with self.assertRaises(ValueError):
            development_environment({"DB_HOST": "vb4300.mgmt.somee.com", "DB_PORT": "1433"})

    def test_local_nonstandard_port_is_rejected(self):
        with self.assertRaises(ValueError):
            development_environment({"DB_HOST": "127.0.0.1", "DB_PORT": "1434"})

    def test_existing_local_database_and_live_reload_are_preserved(self):
        env = development_environment({"DB_HOST": "127.0.0.1", "DB_PORT": "1433",
            "DB_NAME": "HomestayDB", "SERVER_PORT": "8082", "SPRING_PROFILES_ACTIVE": "prod",
            "APP_PUBLIC_URL": "https://example.com", "HOMESTAY_DATABASE_MIGRATE_ON_STARTUP": "true"})
        self.assertEqual(env["DB_NAME"], "HomestayDB")
        self.assertEqual(env["SPRING_PROFILES_ACTIVE"], "dev")
        self.assertEqual(env["APP_PUBLIC_URL"], "http://localhost:8082")
        self.assertEqual(env["HOMESTAY_DATABASE_MIGRATE_ON_STARTUP"], "false")
        self.assertTrue(env["FRONTEND_DIRECTORY"].endswith("frontend"))


if __name__ == "__main__":
    unittest.main()
