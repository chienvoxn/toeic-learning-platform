"""Kiểm chứng Listening contract-v1 trên stack cô lập của GitHub Actions."""

import base64
import hashlib
import http.client
import json
import os
import re
import secrets
import argparse
import subprocess
from pathlib import Path
import sys
import time


def ensure_utf8_stdio():
    for stream in (sys.stdout, sys.stderr):
        if hasattr(stream, "reconfigure"):
            stream.reconfigure(encoding="utf-8", errors="replace")


ensure_utf8_stdio()


IDENTITY = "/ms/v1/identity"
QUIZZES = "/ms/v1/contents/quizzes"
LISTENING = "/ms/v1/contents/listening"
UPLOADS = f"{LISTENING}/media/uploads"
LESSONS = f"{LISTENING}/lessons"
ADMIN = f"{LISTENING}/admin"
INTERACTION = "/api/v1/interactions/listening"
PERMISSION = "listening:private:write"
SERVICES = ("gateway", "content-service", "identity-service", "interaction-service")
SECRET_KEYS = (
    "DB_PASSWORD", "JWT_SECRET", "INTERNAL_SERVICE_KEY",
    "LISTENING_MEDIA_SIGNING_KEY", "SMOKE_LEARNER_PASSWORD",
)
UUID = r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}"
TOKEN = re.compile(r"(?:v1|eyJ[A-Za-z0-9_-]+)\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+")
TAKEDOWN_NOTE = re.compile(r"smoke-takedown-[0-9a-f]{32}")
INTERNAL_MEDIA_FIELDS = {"storageKey", "storagePath", "filePath", "diskPath", "path", "absolutePath"}
CATALOG_TITLE = "Smoke Catalog Lesson"
CATALOG_TOPIC = "TRAVEL"
CATALOG_LEVEL = "BEGINNER"
ROOT = Path(__file__).resolve().parents[1]
LOCAL_URL = "http://127.0.0.1:18088"
local_stack = None


class CheckFailed(Exception):
    """Thông báo tĩnh hoặc chỉ chứa dữ liệu đã xác thực an toàn."""


def require(condition, message):
    if not condition:
        raise CheckFailed(message)


def compose(*args, env=None, timeout=45, stdin=None, check=True, error=None, local_args=None):
    command = ["docker", "compose", *args]
    encoding = {"encoding": "utf-8", "errors": "replace"} if check else {}
    if local_stack is not None:
        require(local_args is not None, "Thiếu thao tác E2E tương ứng")
        launcher = (["powershell.exe", "-NoProfile", "-NonInteractive", "-File",
                     str(ROOT / "scripts/e2e/compose.ps1")] if os.name == "nt"
                    else ["sh", str(ROOT / "scripts/e2e/compose.sh")])
        command = [*launcher, *local_args]
        env, stdin = local_stack.env, None
        encoding = {"encoding": "utf-8", "errors": "replace"}
    try:
        result = subprocess.run(
            command, env=env, timeout=timeout, input=stdin,
            capture_output=True, text=True, **encoding,
        )
    except (OSError, subprocess.TimeoutExpired):
        operation = local_args[0] if local_stack is not None else f"docker compose {args[0]}"
        raise CheckFailed(error or f"Không hoàn tất {operation}") from None
    if not check:
        return result
    operation = f"Wrapper E2E {local_args[0]}" if local_stack is not None else f"docker compose {args[0]}"
    require(result.returncode == 0, f"{operation} thoát mã {result.returncode}")
    return result.stdout


class Response:
    def __init__(self, method, path, response):
        self.route = f"{method} {path.split('?', 1)[0]}"
        self.status = response.status
        self.headers = response.headers
        # http.client mặc định bỏ qua mọi byte body của HEAD. Đọc trực tiếp
        # đến byte đầu tiên hoặc EOF để phát hiện nếu server thực sự gửi body.
        self.body = response.fp.read(1) if method == "HEAD" else response.read()

    def expect(self, *codes):
        require(self.status in codes, f"{self.route} → HTTP {self.status}, cần {codes}")
        return self

    def data(self):
        payload = self.json_body()
        require(isinstance(payload, dict), f"{self.route} → body không phải JSON object")
        return payload

    def json_body(self):
        try:
            return json.loads(self.body)
        except (ValueError, UnicodeError):
            raise CheckFailed(f"{self.route} → HTTP {self.status}, body không phải JSON") from None

    def header(self, name, expected):
        values = self.headers.get_all(name, [])
        require(values and all(value == expected for value in values),
                f"{self.route} → HTTP {self.status}, header {name} khác giá trị contract")


def request(method, path, *, payload=None, body=None, headers=None, timeout=30):
    headers = dict(headers or {})
    if method == "HEAD":
        headers["Connection"] = "close"
    if payload is not None:
        body = json.dumps(payload).encode()
        headers["Content-Type"] = "application/json"
    conn = http.client.HTTPConnection("127.0.0.1", 18088 if local_stack is not None else 8088, timeout=timeout)
    try:
        # Gateway có thể đóng phía đọc ngay khi trả 413 cho request lớn.
        try:
            conn.request(method, path, body=body, headers=headers)
        except (BrokenPipeError, ConnectionResetError):
            if path != QUIZZES or method != "POST":
                raise
        return Response(method, path, conn.getresponse())
    except (OSError, http.client.HTTPException) as error:
        route = path.split("?", 1)[0]
        raise CheckFailed(f"{method} {route} → lỗi HTTP ({type(error).__name__})") from None
    finally:
        conn.close()


def wait_for_gateway(path, status, seconds):
    deadline = time.monotonic() + seconds
    observed = "chưa kết nối"
    while time.monotonic() < deadline:
        try:
            observed = request("GET", path, timeout=5).status
            if observed == status:
                return
        except CheckFailed:
            observed = "lỗi kết nối"
        time.sleep(2)
    raise CheckFailed(f"GET {path} → cần HTTP {status} trong {seconds}s, lần cuối {observed}")


def mp4(size, *, faststart=True):
    def box(kind, data):
        return (8 + len(data)).to_bytes(4, "big") + kind + data

    # Fixture chỉ kiểm tra cấu trúc container và truyền byte.
    ftyp = box(b"ftyp", b"isom\x00\x00\x02\x00isom")
    moov = box(b"moov", b"")
    payload_size = size - len(ftyp) - len(moov) - 8
    pattern = bytes(range(256))
    mdat = box(b"mdat", pattern * (payload_size // 256) + pattern[:payload_size % 256])
    return ftyp + (moov + mdat if faststart else mdat + moov)


def psql(service, sql):
    # Các biến POSTGRES_* trong container đến từ Compose và .env của runner.
    return compose(
        "exec", "-T", service, "sh", "-c",
        'exec psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -tAc "$1"',
        "psql", sql, local_args=("smoke-sql", service, sql),
    ).strip()


def read_cookie(response, media_id):
    expected_name = "lmt_" + media_id.replace("-", "")
    for raw in response.headers.get_all("Set-Cookie", []):
        pair, *parts = raw.split(";")
        name, _, value = pair.strip().partition("=")
        if name == expected_name:
            attributes = {}
            for part in parts:
                key, _, attribute = part.strip().partition("=")
                attributes[key.lower()] = attribute
            return name, value, attributes
    raise CheckFailed(f"{response.route} → thiếu Set-Cookie cho media")


def response_id(data, field):
    value = data.get(field)
    require(isinstance(value, str) and re.fullmatch(UUID, value), f"{field} không phải UUID")
    return value


def version(data):
    value = data.get("version")
    require(type(value) is int and value >= 0, "Phản hồi thiếu version hợp lệ")
    return value


def item_by_id(response, identifier):
    items = response.data().get("items")
    require(isinstance(items, list) and all(isinstance(item, dict) for item in items),
            f"{response.route} → thiếu danh sách items")
    return next((item for item in items if item.get("id") == identifier), None)


def require_hidden(data, fields, message):
    # Kiểm tra cả DTO lồng nhau như source.media.
    if isinstance(data, dict):
        require(fields.isdisjoint(data), message)
        for value in data.values():
            require_hidden(value, fields, message)
    elif isinstance(data, list):
        for value in data:
            require_hidden(value, fields, message)
    elif isinstance(data, str):
        require("/var/toeic/listening" not in data, message)


def fixture_auth(endpoint, payload):
    # register và login chia sẻ burst theo IP. Chỉ thử lại khi Gateway trả 429.
    deadline = time.monotonic() + 20
    response = request("POST", IDENTITY + endpoint, payload=payload)
    while response.status == 429 and time.monotonic() < deadline:
        time.sleep(2)
        response = request("POST", IDENTITY + endpoint, payload=payload)
    return response.expect(200, 201).data()


def require_rate_limited(response):
    body = response.expect(429).data()
    require(body.get("code") == "RATE_LIMITED" and body.get("message") == "Too many requests",
            f"{response.route} → JSON 429 khác contract RATE_LIMITED")


def wait_for_login_recovery(probe, *, seconds=180, interval=10):
    deadline = time.monotonic() + seconds
    while (remaining := deadline - time.monotonic()) > 0:
        response = probe(min(remaining, interval))
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            break
        if response.status != 429:
            return response
        require_rate_limited(response)
        time.sleep(min(interval, remaining))
    raise CheckFailed(f"Login chưa phục hồi trong {seconds}s")


def failure_logs():
    try:
        raw = compose("logs", "--no-color", "--tail=300", *SERVICES,
                      local_args=("smoke-logs", "diagnostics", *SERVICES))
    except CheckFailed as error:
        print(error)
        return 1
    values = {os.environ.get(key) for key in (*SECRET_KEYS, "RABBIT_PASSWORD", "YOUTUBE_API_KEY")}
    if local_stack is not None:
        values.update(local_stack.secrets)
    for value in sorted(filter(None, values), key=len, reverse=True):
        raw = raw.replace(value, "[REDACTED]")
    raw = TOKEN.sub("[REDACTED]", raw)
    raw = TAKEDOWN_NOTE.sub("[REDACTED]", raw)
    for line in raw.splitlines():
        # Tắt diễn giải workflow commands trong dữ liệu log của container.
        print(line.replace("::", "[::]"))
    return 0


class ListeningSmoke:
    def __init__(self):
        self.email = f"listening-smoke-{secrets.token_hex(8)}@example.test"
        self.token = None
        self.media_id = None
        self.cookie = None
        self.query_probe = "smoke_probe=" + secrets.token_hex(8)
        self.small_mp4 = mp4(5 * 1024 * 1024)
        self.last_fixture_auth = None
        self.lesson_cookies = []

    def authorized(self, method, path, **kwargs):
        require(self.token, "Thiếu JWT từ R02")
        headers = {"Authorization": f"Bearer {self.token}", **kwargs.pop("headers", {})}
        return request(method, path, headers=headers, **kwargs)

    def reserve(self, size):
        return self.authorized("POST", UPLOADS, payload={
            "fileName": "fixture.mp4", "contentType": "video/mp4", "sizeBytes": size,
        })

    def reserved_id(self, size):
        payload = self.reserve(size).expect(201).data()
        media_id = payload.get("mediaId", "")
        require(isinstance(media_id, str) and re.fullmatch(UUID, media_id), "mediaId không phải UUID")
        require(payload.get("status") == "RESERVED", "Đặt chỗ HTTP 201 thiếu trạng thái RESERVED")
        require(payload.get("uploadUrl") == f"{UPLOADS}/{media_id}/content", "uploadUrl sai contract")
        return media_id

    def upload(self, media_id, data):
        return self.authorized(
            "PUT", f"{UPLOADS}/{media_id}/content", body=data, timeout=120,
            headers={"Content-Type": "application/octet-stream", "Content-Length": str(len(data))},
        )

    def uploaded(self, media_id, data, faststart):
        result = self.upload(media_id, data).expect(200).data()
        require(result.get("mediaId") == media_id and result.get("status") == "READY"
                and result.get("sizeBytes") == len(data), "PUT HTTP 200 thiếu kết quả READY đúng kích thước")
        require(result.get("faststart") is faststart, "PUT HTTP 200 báo sai faststart")
        if not faststart:
            require("NOT_FASTSTART" in result.get("warnings", []), "PUT thiếu cảnh báo NOT_FASTSTART")

    def usage(self):
        data = self.authorized("GET", f"{LISTENING}/quota").expect(200).data()
        require(data.get("tier") == "LEARNER" and data.get("limits", {}).get("maxVideos") == 3,
                "Quota thiếu giới hạn ba video cho LEARNER")
        usage = data.get("usage", {})
        used = (usage.get("videoCount"), usage.get("usedBytes"))
        require(all(type(value) is int and value >= 0 for value in used), "Quota thiếu usage hoặc usage âm")
        return used

    def media_path(self):
        require(self.media_id, "Thiếu media READY từ R05")
        return f"{LISTENING}/media/{self.media_id}/"

    def stream(self, method="GET", byte_range=None, query=""):
        require(self.cookie, "Thiếu cookie phát từ R08")
        name, value = self.cookie
        headers = {"Cookie": f"{name}={value}"}
        if byte_range is not None:
            headers["Range"] = byte_range
        return request(method, self.media_path() + "stream" + query, headers=headers)

    def r01(self):
        for service, version in (("identity-db", 4), ("content-db", 5)):
            actual = psql(service, f"SELECT count(*) FROM flyway_schema_history WHERE version='{version}' AND success")
            require(actual == "1", f"{service} thiếu đúng một migration V{version} thành công")
        roles = psql("identity-db", "SELECT role_code FROM identity_role_permissions "
                     f"WHERE permission_code='{PERMISSION}' ORDER BY role_code")
        require(roles.splitlines() == ["ADMIN", "LEARNER", "TEACHER"], "Thiếu hoặc thừa role Listening")
        tables = psql("content-db", "SELECT to_regclass('public.listening_media') IS NOT NULL "
                      "AND to_regclass('public.listening_user_usage') IS NOT NULL")
        require(tables == "t", "Content thiếu listening_media hoặc listening_user_usage")

    def r02(self):
        result = request("POST", IDENTITY + "/register", payload={
            "email": self.email, "displayName": "Listening Runtime Smoke",
            "password": os.environ["SMOKE_LEARNER_PASSWORD"],
        }).expect(200, 201).data()
        token = result.get("accessToken")
        require(isinstance(token, str) and TOKEN.fullmatch(token), "Đăng ký thiếu JWT")
        self.token = token
        require(result.get("user", {}).get("role") == "LEARNER", "Đăng ký không tạo LEARNER")
        access = self.authorized("GET", IDENTITY + "/rbac/me").expect(200).data()
        require(PERMISSION in access.get("permissions", []), "RBAC thiếu listening:private:write")

    def r03(self):
        response = request("GET", QUIZZES).expect(200)
        response.header("Referrer-Policy", "strict-origin-when-cross-origin")
        response.header("X-Frame-Options", "DENY")
        response.header("X-Content-Type-Options", "nosniff")

    def r04(self):
        path = f"{LISTENING}/internal/lessons/00000000-0000-0000-0000-000000000000/access"
        response = request("GET", path).expect(404)
        # Content trả JSON cho lỗi API, còn return 404 của Nginx dùng trang lỗi HTML.
        require(response.headers.get_content_type() == "text/html"
                and response.headers.get("Server", "").startswith("nginx"),
                "Route nội bộ HTTP 404 thiếu dấu hiệu trang lỗi Nginx")

    def r05(self):
        size = len(self.small_mp4)
        require(self.usage() == (0, 0), "Learner mới có usage khác 0")
        media_id = self.reserved_id(size)
        self.uploaded(media_id, self.small_mp4, True)
        self.media_id = media_id
        result = self.authorized("GET", f"{LISTENING}/media/{media_id}").expect(200).data()
        require(result.get("status") == "READY" and result.get("sizeBytes") == size
                and result.get("faststart") is True, "GET media thiếu trạng thái READY, kích thước hoặc faststart")
        require(self.usage() == (1, size), "Usage sau upload 5 MiB sai")

    def r06(self):
        size = 30 * 1024 * 1024
        media_id = self.reserved_id(size)
        self.uploaded(media_id, mp4(size, faststart=False), False)
        response = request("POST", QUIZZES, body=bytes(26 * 1024 * 1024),
                           headers={"Content-Type": "application/octet-stream"}).expect(413)
        require(response.headers.get_content_type() == "text/html",
                "POST quiz HTTP 413 thiếu dấu hiệu trang lỗi Nginx")

    def r07(self):
        before = self.usage()
        html = b"<!doctype html><html><body>Not an MP4</body></html>"
        media_id = self.reserved_id(len(html))
        require(self.usage() == (before[0] + 1, before[1] + len(html)), "Đặt chỗ chưa tính quota")
        result = self.upload(media_id, html).expect(415).data()
        require(result.get("code") == "INVALID_MP4" and result.get("details", {}).get("reason") == "BAD_FTYP",
                "PUT HTML → HTTP 415, thiếu INVALID_MP4/BAD_FTYP")
        result = self.authorized("GET", f"{LISTENING}/media/{media_id}").expect(200).data()
        require(result.get("status") == "REJECTED", "Media HTML chưa chuyển REJECTED")
        require(self.usage() == before, "Quota chưa hoàn sau khi từ chối HTML")

    def r08(self):
        response = self.authorized("POST", self.media_path() + "playback").expect(200)
        name, value, attrs = read_cookie(response, self.media_id)
        require(value, "Cookie phát rỗng")
        self.cookie = (name, value)
        require("httponly" in attrs and attrs.get("samesite", "").lower() == "strict"
                and attrs.get("path") == self.media_path() and "secure" not in attrs,
                "Cookie phát có thuộc tính HttpOnly, SameSite, Path hoặc Secure sai")
        age = attrs.get("max-age", "")
        require(age.isdecimal() and 0 < int(age) <= 300, "Cookie phát có Max-Age ngoài 1–300")
        require(value.encode() not in response.body, "Body playback chứa giá trị cookie")
        stream = response.data().get("stream", {})
        require(stream.get("credential") == "COOKIE" and stream.get("url") == self.media_path() + "stream",
                "Phản hồi playback thiếu credential COOKIE hoặc stream URL sai")

    def r09(self):
        path = self.media_path() + "stream"
        request("GET", path).expect(401)
        self.authorized("GET", path).expect(401)
        response = self.stream(query="?" + self.query_probe).expect(200)
        response.header("Content-Type", "video/mp4")
        response.header("Accept-Ranges", "bytes")
        response.header("X-Content-Type-Options", "nosniff")
        response.header("Content-Length", str(len(self.small_mp4)))
        digest = hashlib.sha256(self.small_mp4).hexdigest()
        response.header("ETag", '"' + digest[:16] + '"')
        require("private" in response.headers.get("Cache-Control", ""), "Stream thiếu Cache-Control private")
        require(hashlib.sha256(response.body).hexdigest() == digest, "SHA-256 của stream khác fixture MP4")

    def r10(self):
        size = len(self.small_mp4)
        for header, start, end in (("bytes=0-99", 0, 99), ("bytes=-50", size - 50, size - 1)):
            response = self.stream(byte_range=header).expect(206)
            response.header("Content-Range", f"bytes {start}-{end}/{size}")
            response.header("Content-Length", str(end - start + 1))
            require(response.body == self.small_mp4[start:end + 1], f"Byte của Range {header} sai")
        for header in (f"bytes={size}-", "bytes=0-10,20-30"):
            self.stream(byte_range=header).expect(416).header("Content-Range", f"bytes */{size}")
        full = self.stream(byte_range="abc").expect(200)
        require(hashlib.sha256(full.body).digest() == hashlib.sha256(self.small_mp4).digest(),
                "Range sai cú pháp không trả toàn bộ MP4")
        head = self.stream(method="HEAD").expect(200)
        head.header("Content-Length", str(size))
        require(not head.body, "HEAD stream trả body")

    def r11(self):
        response = self.authorized("DELETE", self.media_path() + "playback").expect(204)
        _, value, attrs = read_cookie(response, self.media_id)
        require(not value and attrs.get("path") == self.media_path() and attrs.get("max-age") == "0",
                "Cookie xóa có value, Path hoặc Max-Age sai")

    def r12(self):
        # Tái sử dụng các media đã charge trong R05 và R06, bổ sung các slot còn trống.
        before_count, before_bytes = self.usage()
        reserved = []
        size = len(self.small_mp4)
        for _ in range(3 - before_count):
            reserved.append(self.reserved_id(size))
        full = (3, before_bytes + len(reserved) * size)
        require(self.usage() == full, "Không đạt đúng ba slot charged")
        result = self.reserve(size).expect(409).data()
        require(result.get("code") == "QUOTA_EXCEEDED" and result.get("details", {}).get("limit") == "VIDEO_COUNT",
                "Đặt chỗ thứ tư → HTTP 409, thiếu QUOTA_EXCEEDED/VIDEO_COUNT")
        require(self.usage() == full, "Đặt chỗ thứ tư làm đổi usage")
        require(self.media_id or reserved, "Thiếu media có kích thước đã biết để thử DELETE")
        media_id = self.media_id or reserved[0]
        path = f"{LISTENING}/media/{media_id}"
        self.authorized("DELETE", path).expect(204)
        freed = (2, full[1] - size)
        require(self.usage() == freed, "DELETE không hoàn đúng một slot và số byte")
        self.authorized("DELETE", path).expect(204, 404)
        require(self.usage() == freed, "DELETE lần hai làm đổi usage")
        self.reserved_id(size)
        require(self.usage() == full, "Usage sau đặt chỗ lại sai")

    def r13(self):
        result = compose(
            "exec", "-T", "content-service", "sh", "-ec",
            'dir=/var/toeic/listening; test "$(id -u)" = 10001; ls -ldn "$dir"; '
            'probe=$(mktemp "$dir/.smoke-XXXXXX"); rm -- "$probe"', local_args=("probe-media",),
        )
        require(re.search(r"^d\S+\s+\d+\s+10001\s+.* /var/toeic/listening\s*$", result, re.MULTILINE),
                "Listening volume không thuộc UID 10001")

    def r14(self):
        logs = compose("logs", "--no-color", *SERVICES, local_args=("smoke-logs", "assertions", *SERVICES))
        require(self.token and self.cookie, "Thiếu JWT hoặc cookie đã phát để kiểm tra log")
        values = {key: os.environ.get(key) for key in SECRET_KEYS}
        values.update({"JWT learner": self.token, "cookie phát": self.cookie[1]})
        for label, value in values.items():
            require(value, f"Thiếu giá trị kiểm tra cho {label}")
            require(value not in logs, f"Log chứa giá trị nhạy cảm ({label})")
        media_lines = [line for line in logs.splitlines()
                       if re.match(r"^gateway(?:-\d+)?\s*\|", line)
                       and f" {LISTENING}/media/" in line]
        require(any(f'"GET {self.media_path()}stream" 200 ' in line for line in media_lines),
                "Thiếu access log Gateway cho GET stream HTTP 200")
        require(all("?" not in line and self.query_probe not in line
                    and not re.search(r"cookie", line, re.IGNORECASE) for line in media_lines),
                "Log media Gateway chứa query string hoặc Cookie")

    def fixture_account(self, role):
        account = ListeningSmoke()
        credentials = {"email": account.email, "password": os.environ["SMOKE_LEARNER_PASSWORD"]}
        session = fixture_auth("/register", {**credentials, "displayName": "Listening Lesson Smoke"})
        user_id = response_id(session.get("user", {}), "userId")
        require(session.get("user", {}).get("role") == "LEARNER", "Fixture đăng ký thiếu role LEARNER")
        # role phục vụ hồ sơ; identity_user_roles cấp quyền cho JWT mới.
        if role in ("TEACHER", "ADMIN"):
            updated = psql("identity-db",
                           "WITH updated_user AS ("
                           f"UPDATE identity_users SET role='{role}' WHERE user_id='{user_id}' RETURNING user_id), "
                           "updated_role AS ("
                           f"UPDATE identity_user_roles SET role_code='{role}' "
                           "WHERE user_id IN (SELECT user_id FROM updated_user) AND role_code='LEARNER' "
                           "RETURNING role_code) SELECT role_code FROM updated_role")
            require(updated == role, f"Identity chưa gán role {role} cho fixture")
            session = fixture_auth("/login", credentials)
        self.last_fixture_auth = time.monotonic()
        token = session.get("accessToken")
        require(isinstance(token, str) and TOKEN.fullmatch(token), f"Fixture {role} thiếu JWT hợp lệ")
        require(session.get("user", {}).get("userId") == user_id and session["user"].get("role") == role,
                f"Phiên đăng nhập thiếu đúng tài khoản và role {role}")
        account.token = token
        account.user_id = user_id
        access = account.authorized("GET", IDENTITY + "/rbac/me").expect(200).data()
        permission = {"LEARNER": PERMISSION, "TEACHER": "content:write", "ADMIN": "rbac:manage"}[role]
        require(access.get("roles") == [role] and permission in access.get("permissions", []),
                f"RBAC của fixture {role} thiếu role hoặc quyền cần thiết")
        return account

    def upload_fixture(self, account):
        account.media_id = account.reserved_id(len(self.small_mp4))
        account.uploaded(account.media_id, self.small_mp4, True)
        return account.media_id

    def lesson_cookie(self, viewer, lesson_path, media_id, kind):
        response = viewer.authorized("POST", lesson_path + "/playback").expect(200)
        name, value, attrs = read_cookie(response, media_id)
        require(TOKEN.fullmatch(value) and value.startswith("v1."), "Cookie bài nghe sai định dạng")
        self.lesson_cookies.append(value)
        encoded = value.split(".")[1]
        claims = json.loads(base64.urlsafe_b64decode(encoded + "=" * (-len(encoded) % 4)))
        require(claims.get("kind") == kind and claims.get("lid") == lesson_path.rsplit("/", 1)[1]
                and claims.get("mid") == media_id and claims.get("sub") == viewer.user_id,
                f"Cookie bài nghe thiếu kind {kind} hoặc không khớp bài, media, người xem")
        media_path = f"{LISTENING}/media/{media_id}/"
        require("httponly" in attrs and attrs.get("samesite", "").lower() == "strict"
                and attrs.get("path") == media_path and "secure" not in attrs,
                "Cookie bài nghe có thuộc tính HttpOnly, SameSite, Path hoặc Secure sai")
        age = attrs.get("max-age", "")
        require(age.isdecimal() and 0 < int(age) <= 300, "Cookie bài nghe có Max-Age ngoài 1–300")
        require(value.encode() not in response.body, "Body playback bài nghe chứa giá trị cookie")
        data = response.data()
        stream = data.get("stream", {})
        require(data.get("sourceType") == "UPLOAD" and stream.get("credential") == "COOKIE"
                and stream.get("url") == media_path + "stream", "Phản hồi playback bài nghe sai nguồn hoặc URL")
        return name, value

    def verify_lesson_stream(self, media_owner, cookie):
        # Giữ cookie của từng người xem riêng để kiểm tra lại sau takedown và DELETE.
        media_owner.cookie = cookie
        response = media_owner.stream(byte_range="bytes=0-1023", query="?" + self.query_probe).expect(206)
        response.header("Content-Range", f"bytes 0-1023/{len(self.small_mp4)}")
        require(hashlib.sha256(response.body).digest() == hashlib.sha256(self.small_mp4[:1024]).digest(),
                "SHA-256 của Range bài nghe khác fixture MP4")

    def r17(self):
        # R12 đã dùng hết slot của tài khoản cũ. Dùng fixture riêng cho luồng bài nghe.
        self.learner_a = self.fixture_account("LEARNER")
        self.learner_b = self.fixture_account("LEARNER")
        self.teacher = self.fixture_account("TEACHER")
        self.admin = self.fixture_account("ADMIN")
        learner = self.learner_a
        media_id = self.upload_fixture(learner)
        lesson = learner.authorized("POST", LESSONS, payload={
            "scope": "PRIVATE", "title": "Smoke Private Lesson", "description": "Private fixture",
            "sourceType": "UPLOAD", "mediaId": media_id, "rightsConfirmed": True,
        }).expect(201).data()
        self.private_id = response_id(lesson, "id")
        self.private_path = f"{LESSONS}/{self.private_id}"
        require(lesson.get("scope") == "PRIVATE" and lesson.get("status") == "PUBLISHED"
                and lesson.get("source", {}).get("media", {}).get("mediaId") == media_id,
                "Bài PRIVATE mới thiếu trạng thái PUBLISHED hoặc media đính kèm")
        require_hidden(lesson, INTERNAL_MEDIA_FIELDS | {"ownerUserId"},
                       "Phản hồi tạo PRIVATE chứa chủ bài hoặc đường dẫn nội bộ")
        mine = item_by_id(learner.authorized("GET", LESSONS + "/mine").expect(200), self.private_id)
        require(mine and mine.get("scope") == "PRIVATE", "Danh sách mặc định thiếu bài PRIVATE")
        detail = learner.authorized("GET", self.private_path).expect(200).data()
        require(detail.get("id") == self.private_id and detail.get("isOwner") is True,
                "GET bài PRIVATE trả sai bài hoặc không nhận diện chủ bài")
        conflict = learner.authorized("DELETE", learner.media_path().rstrip("/")).expect(409).data()
        require(conflict.get("code") == "MEDIA_IN_USE", "Xóa media đính kèm thiếu lỗi MEDIA_IN_USE")
        youtube = learner.authorized("POST", LESSONS, payload={
            "scope": "PRIVATE", "title": "Smoke YouTube Disabled", "sourceType": "YOUTUBE",
            "youtubeUrl": "https://www.youtube.com/watch?v=abcdefghijk", "rightsConfirmed": True,
        }).expect(409).data()
        require(youtube.get("code") == "YOUTUBE_DISABLED", "Tạo bài YouTube thiếu lỗi YOUTUBE_DISABLED")

    def r18(self):
        learner = self.learner_a
        cookie = self.lesson_cookie(learner, self.private_path, learner.media_id, "PUBLISHED")
        self.verify_lesson_stream(learner, cookie)
        response = learner.stream().expect(200)
        require(hashlib.sha256(response.body).digest() == hashlib.sha256(self.small_mp4).digest(),
                "SHA-256 của toàn bộ stream PRIVATE khác fixture MP4")
        request("GET", learner.media_path() + "stream", headers={"Range": "bytes=0-1023"}).expect(401)

    def r19(self):
        learner = self.learner_a
        progress = f"{INTERACTION}/progress/{self.private_id}"
        payload = {"lastPositionMs": -20, "maxPositionMs": 1500, "playbackRate": 99, "ended": False}
        first = learner.authorized("PUT", progress, payload=payload).expect(200).data()
        require(first.get("lastPositionMs") == 0 and first.get("maxPositionMs") == 1500
                and first.get("playbackRate") == 4, "Tiến độ không kẹp đúng vị trí âm hoặc tốc độ tối đa")
        later = {**payload, "lastPositionMs": 500, "maxPositionMs": 700, "playbackRate": -3, "ended": True}
        updated = learner.authorized("PUT", progress, payload=later).expect(200).data()
        stored = learner.authorized("GET", progress).expect(200).data()
        require(stored == updated and stored.get("lessonId") == self.private_id
                and stored.get("lastPositionMs") == 500 and stored.get("maxPositionMs") == 1500
                and stored.get("playbackRate") == 0.25 and stored.get("completed") is True,
                "Tiến độ lưu không đúng hoặc maxPositionMs bị giảm")

        notes = f"{INTERACTION}/lessons/{self.private_id}/notes"
        created = learner.authorized("POST", notes, payload={
            "positionMs": 500, "body": "Smoke note",
        }).expect(201).data()
        note_id = response_id(created, "noteId")
        require(created.get("lessonId") == self.private_id and created.get("positionMs") == 500
                and created.get("body") == "Smoke note", "Tạo ghi chú trả sai bài hoặc nội dung")
        # POST trả Instant của JVM, còn GET đọc timestamp đã lưu với độ chính xác PostgreSQL.
        listed = learner.authorized("GET", notes).expect(200).json_body()
        note_fields = ("noteId", "lessonId", "positionMs", "body", "version")
        require(isinstance(listed, list) and len(listed) == 1 and isinstance(listed[0], dict)
                and all(listed[0].get(field) == created[field] for field in note_fields),
                "Danh sách ghi chú thiếu bản ghi vừa tạo")
        self.learner_b.authorized("PUT", progress, payload=payload).expect(404)
        self.learner_b.authorized("GET", notes).expect(404)
        request("PUT", progress, payload=payload).expect(401)
        request("GET", notes).expect(401)
        note_path = f"{INTERACTION}/notes/{note_id}"
        note_version = version(created)
        edited = learner.authorized("PUT", note_path, payload={
            "version": note_version, "positionMs": 700, "body": "Smoke note updated",
        }).expect(200).data()
        require(edited.get("noteId") == note_id and edited.get("positionMs") == 700
                and edited.get("body") == "Smoke note updated" and version(edited) == note_version + 1,
                "Sửa ghi chú không cập nhật nội dung, vị trí hoặc version")
        require(learner.authorized("GET", notes).expect(200).json_body() == [edited],
                "Danh sách ghi chú không phản ánh bản sửa")
        learner.authorized("DELETE", note_path).expect(204)
        require(learner.authorized("GET", notes).expect(200).json_body() == [],
                "Danh sách còn ghi chú đã xóa")

    def r20(self):
        self.learner_b.authorized("GET", self.private_path).expect(404)
        for viewer in (self.learner_b, self.admin):
            viewer.authorized("POST", self.private_path + "/playback").expect(404)
        path = ADMIN + "/lessons"
        response = self.admin.authorized("GET", path + "?ownerId=" + self.learner_a.user_id).expect(200)
        item = item_by_id(response, self.private_id)
        require(item and item.get("ownerUserId") == self.learner_a.user_id and item.get("scope") == "PRIVATE"
                and item.get("title") == "Smoke Private Lesson" and item.get("sizeBytes") == len(self.small_mp4),
                "Admin không thấy đúng chủ bài, metadata hoặc kích thước của bài PRIVATE")
        require_hidden(response.data(), INTERNAL_MEDIA_FIELDS | {"playback", "stream", "mediaId", "url"},
                       "Danh sách Admin chứa trường phát hoặc đường dẫn nội bộ")
        self.learner_a.authorized("GET", path).expect(403)

    def public_catalog_item(self, topic=None):
        query = f"?topic={topic}" if topic else ""
        return item_by_id(request("GET", LESSONS + query).expect(200), self.catalog_id)

    def catalog_progress(self, status):
        result = self.learner_b.authorized("PUT", f"{INTERACTION}/progress/{self.catalog_id}", payload={
            "lastPositionMs": 300, "maxPositionMs": 300, "playbackRate": 1, "ended": False,
        }).expect(status).data()
        if status == 200:
            require(result.get("lessonId") == self.catalog_id and result.get("lastPositionMs") == 300,
                    "Interaction lưu sai tiến độ CATALOG của learner B")

    def r21(self):
        create = {"scope": "CATALOG", "title": CATALOG_TITLE, "sourceType": "UPLOAD", "rightsConfirmed": True}
        learner_media = self.learner_a.media_id
        self.learner_a.authorized("POST", LESSONS, payload={**create, "mediaId": learner_media}).expect(403)
        teacher = self.teacher
        media_id = self.upload_fixture(teacher)
        draft = teacher.authorized("POST", LESSONS, payload={**create, "mediaId": media_id}).expect(201).data()
        self.catalog_id = response_id(draft, "id")
        self.catalog_path = f"{LESSONS}/{self.catalog_id}"
        require(draft.get("scope") == "CATALOG" and draft.get("status") == "DRAFT",
                "Bài CATALOG mới của Teacher không ở DRAFT")
        require(self.public_catalog_item() is None, "Thư viện công khai chứa bản nháp CATALOG")
        self.verify_lesson_stream(teacher, self.lesson_cookie(teacher, self.catalog_path, media_id, "PREVIEW_DRAFT"))
        self.learner_b.authorized("POST", self.catalog_path + "/playback").expect(404)

        publish = self.catalog_path + "/publish"
        metadata = {"title": CATALOG_TITLE, "topic": CATALOG_TOPIC}
        draft_version = version(draft)
        for missing, update in (("topic", None), ("level", metadata)):
            if update is not None:
                draft_version = version(teacher.authorized("PUT", self.catalog_path, payload={
                    **update, "version": draft_version,
                }).expect(200).data())
            error = teacher.authorized("POST", publish, payload={"version": draft_version}).expect(400).data()
            require(error.get("code") == "VALIDATION_FAILED" and error.get("details", {}).get("field") == missing,
                    f"Từ chối publish không chỉ ra trường {missing} còn thiếu")
        ready = teacher.authorized("PUT", self.catalog_path, payload={
            **metadata, "level": CATALOG_LEVEL, "version": draft_version,
        }).expect(200).data()
        published = teacher.authorized("POST", publish, payload={"version": version(ready)}).expect(200).data()
        require(published.get("id") == self.catalog_id and published.get("status") == "PUBLISHED",
                "Publish CATALOG không trả đúng bài ở trạng thái PUBLISHED")
        self.catalog_version = version(published)
        item = self.public_catalog_item(CATALOG_TOPIC)
        require(item and item.get("title") == CATALOG_TITLE and item.get("topic") == CATALOG_TOPIC
                and item.get("level") == CATALOG_LEVEL and item.get("source") == {"type": "UPLOAD"},
                "Danh sách công khai lọc topic không trả đúng metadata CATALOG")
        require(self.public_catalog_item("OFFICE") is None, "Lọc topic OFFICE vẫn trả bài TRAVEL")
        require_hidden(item, INTERNAL_MEDIA_FIELDS | {"ownerUserId", "mediaId", "playback", "stream", "url"},
                       "Phần tử công khai chứa chủ bài, mediaId hoặc đường dẫn nội bộ")
        self.catalog_cookie = self.lesson_cookie(self.learner_b, self.catalog_path, media_id, "PUBLISHED")
        self.verify_lesson_stream(teacher, self.catalog_cookie)
        self.catalog_progress(200)

    def r22(self):
        path = f"{ADMIN}/lessons/{self.catalog_id}"
        self.takedown_note = "smoke-takedown-" + secrets.token_hex(16)
        removed = self.admin.authorized("POST", path + "/takedown", payload={
            "version": self.catalog_version, "reasonCode": "COPYRIGHT", "note": self.takedown_note,
        }).expect(200).data()
        require(removed.get("id") == self.catalog_id and removed.get("status") == "TAKEN_DOWN",
                "Admin takedown không trả đúng bài ở trạng thái TAKEN_DOWN")
        require(self.public_catalog_item(CATALOG_TOPIC) is None, "Thư viện còn hiển thị bài đã takedown")
        self.learner_b.authorized("POST", self.catalog_path + "/playback").expect(404)
        self.teacher.cookie = self.catalog_cookie
        self.teacher.stream(byte_range="bytes=1024-2047").expect(410)
        self.catalog_progress(404)

        removed_version = version(removed)
        for action in ("restore", "publish", "archive"):
            self.teacher.authorized("POST", f"{self.catalog_path}/{action}",
                                    payload={"version": removed_version}).expect(404)
        mine = item_by_id(self.teacher.authorized("GET", LESSONS + "/mine?scope=CATALOG").expect(200),
                          self.catalog_id)
        require(mine and mine.get("status") == "TAKEN_DOWN" and version(mine) == removed_version,
                "Teacher không thấy đúng bài TAKEN_DOWN trong thư viện của mình")
        require_hidden(mine, {"reason", "reasonCode", "note", "takedownReason", "takedownNote"},
                       "Danh sách của Teacher chứa lý do kiểm duyệt")
        require(self.takedown_note not in json.dumps(mine) and "COPYRIGHT" not in json.dumps(mine),
                "Metadata bài TAKEN_DOWN tiết lộ nội dung kiểm duyệt")

        restored = self.admin.authorized("POST", path + "/restore", payload={
            "version": removed_version,
        }).expect(200).data()
        require(restored.get("id") == self.catalog_id and restored.get("status") == "PUBLISHED",
                "Admin restore không đưa bài về PUBLISHED")
        require(self.public_catalog_item(CATALOG_TOPIC) is not None, "Thư viện chưa hiển thị lại bài sau restore")
        cookie = self.lesson_cookie(self.learner_b, self.catalog_path, self.teacher.media_id, "PUBLISHED")
        self.verify_lesson_stream(self.teacher, cookie)
        actions = psql("content-db", "SELECT action FROM listening_moderation_log "
                       f"WHERE lesson_id='{self.catalog_id}' ORDER BY action")
        require(actions.splitlines() == ["RESTORE", "TAKEDOWN"],
                "Nhật ký kiểm duyệt không có đúng hai hành động TAKEDOWN và RESTORE")

    def r23(self):
        learner = self.learner_a
        user_path = f"{ADMIN}/users/{learner.user_id}"
        usage_path, quota_path = user_path + "/usage", user_path + "/quota"
        storage_path = ADMIN + "/storage"
        usage = {"videoCount": 1, "usedBytes": len(self.small_mp4)}
        initial = self.admin.authorized("GET", usage_path).expect(200).data()
        require(initial.get("userId") == learner.user_id and initial.get("usage") == usage,
                "Admin usage không khớp một video đang gắn bài PRIVATE")
        baseline = initial.get("effectiveLimits", {}).get("LEARNER", {}).get("maxVideos")
        require(baseline == 3, "Admin usage thiếu hạn mức mặc định ba video của LEARNER")

        for viewer in (learner, self.teacher):
            viewer.authorized("GET", usage_path).expect(403)
            viewer.authorized("PUT", quota_path, payload={"maxVideos": 0}).expect(403)
            viewer.authorized("GET", storage_path).expect(403)
        limited = self.admin.authorized("PUT", quota_path, payload={"maxVideos": 1}).expect(200).data()
        require(limited.get("overrides", {}).get("maxVideos") == 1
                and limited.get("effectiveLimits", {}).get("LEARNER", {}).get("maxVideos") == 1,
                "Admin đặt maxVideos=1 nhưng hạn mức hiệu lực chưa đổi")
        # Hạn mức được kiểm tra ngay khi đặt chỗ, trước khi nhận byte upload.
        blocked = learner.reserve(len(self.small_mp4)).expect(409).data()
        require(blocked.get("code") == "QUOTA_EXCEEDED" and blocked.get("details", {}).get("limit") == "VIDEO_COUNT",
                "Vượt maxVideos ghi đè không bị chặn bằng QUOTA_EXCEEDED/VIDEO_COUNT")
        require(self.admin.authorized("GET", usage_path).expect(200).data().get("usage") == usage,
                "Đặt chỗ bị chặn vẫn làm đổi usage")

        cleared = self.admin.authorized("PUT", quota_path, payload={"maxVideos": None}).expect(200).data()
        require(cleared.get("overrides", {}).get("maxVideos") is None
                and cleared.get("effectiveLimits", {}).get("LEARNER", {}).get("maxVideos") == baseline,
                "maxVideos=null chưa khôi phục hạn mức LEARNER mặc định")
        reservation = learner.reserved_id(len(self.small_mp4))
        learner.authorized("DELETE", f"{LISTENING}/media/{reservation}").expect(204)
        require(learner.usage() == (1, len(self.small_mp4)), "Dọn đặt chỗ thử làm đổi usage PRIVATE")

        storage = self.admin.authorized("GET", storage_path).expect(200).data()
        used, cap, free = (storage.get(key) for key in ("usedBytes", "capBytes", "diskFreeBytes"))
        require(all(type(value) is int for value in (used, cap, free))
                and 2 * len(self.small_mp4) <= used <= cap and free > 0,
                "Admin storage báo usedBytes, capBytes hoặc diskFreeBytes không hợp lệ")

    def r24(self):
        learner = self.learner_a
        before = learner.usage()
        require(before == (1, len(self.small_mp4)), "Trước khi xóa PRIVATE phải có đúng một video tính quota")
        # Làm mới trước khi xóa để 410 chứng minh thu hồi, độc lập với thời hạn phát.
        self.verify_lesson_stream(
            learner, self.lesson_cookie(learner, self.private_path, learner.media_id, "PUBLISHED"),
        )
        learner.authorized("DELETE", self.private_path).expect(204)
        media = learner.authorized("GET", learner.media_path().rstrip("/")).expect(200).data()
        require(media.get("status") == "DELETED", "Xóa bài PRIVATE chưa chuyển media sang DELETED")
        require(learner.usage() == (0, 0), "Xóa PRIVATE chưa hoàn đúng một slot và số byte")
        learner.stream(byte_range="bytes=1024-2047").expect(410)
        learner.authorized("GET", self.private_path).expect(404)
        learner.authorized("DELETE", self.private_path).expect(404)
        require(learner.usage() == (0, 0), "Xóa PRIVATE lần hai làm đổi usage")

    def r25(self):
        logs = compose("logs", "--no-color", "gateway", "content-service",
                       local_args=("smoke-logs", "assertions", "gateway", "content-service"))
        require(self.lesson_cookies and TAKEDOWN_NOTE.fullmatch(self.takedown_note),
                "Thiếu cookie bài nghe hoặc nội dung takedown dùng để đối chiếu log")
        test_values = {
            "khóa ký media": os.environ["LISTENING_MEDIA_SIGNING_KEY"],
            "JWT learner A": self.learner_a.token,
            "JWT learner B": self.learner_b.token,
            "JWT Teacher": self.teacher.token,
            "JWT Admin": self.admin.token,
            "nội dung takedown": self.takedown_note,
        }
        for label, value in test_values.items():
            require(value and value not in logs, f"Log Gateway/Content chứa hoặc thiếu mẫu kiểm tra {label}")
        require(all(cookie not in logs for cookie in self.lesson_cookies) and TOKEN.search(logs) is None,
                "Log Gateway/Content chứa cookie phát hoặc JWT")
        require(self.query_probe not in logs and not re.search(rf"{LISTENING}/media/[^\s\"?]*\?", logs),
                "Log Gateway/Content chứa query string trên đường dẫn media")
        gateway_lines = [line for line in logs.splitlines() if re.match(r"^gateway(?:-\d+)?\s*\|", line)]
        for owner in (self.learner_a, self.teacher):
            require(any(f'"GET {owner.media_path()}stream" 206 ' in line for line in gateway_lines),
                    "Gateway thiếu access log Range 206 của fixture bài nghe")

    def r26(self):
        internal = f"/internal/lessons/{self.catalog_id}"
        routes = (internal + "/exercise-snapshot",
                  internal + f"/access?userId={self.learner_a.user_id}")
        for route in routes:
            request("GET", "/ms/v1/contents" + route).expect(404)
            blocked = request("GET", LISTENING + route).expect(404)
            require(blocked.headers.get_content_type() == "text/html",
                    "Gateway không chặn đường nội bộ Listening bằng trang lỗi Nginx")

        # Alpine của Gateway có BusyBox wget. Đọc key qua stdin và bỏ body nội bộ.
        key = os.environ.get("INTERNAL_SERVICE_KEY")
        require(key, "Thiếu khóa dịch vụ của runner")
        command = (
            'IFS= read -r key; '
            'if [ -n "$key" ]; then set -- --header "X-Service-Key: $key" "$1"; fi; '
            'wget -S -O /dev/null "$@" 2>&1 || :'
        )
        for supplied, expected in (("", "403"), ("smoke-invalid-key", "403"), (key, "200")):
            for route in routes:
                mode = "missing" if not supplied else "fixture" if supplied == key else "invalid"
                result = compose("exec", "-T", "gateway", "sh", "-c", command,
                                 "sh", "http://content-service:8085" + LISTENING + route,
                                 stdin=supplied + "\n", check=False,
                                 error="Không hoàn tất kiểm tra HTTP nội bộ Content",
                                 local_args=("smoke-internal", mode, route))
                statuses = re.findall(
                    r"(?m)^[ \t]*(?:wget: server returned error: )?HTTP/\S+ (\d{3})\b", result.stdout)
                require(result.returncode == 0 and statuses and set(statuses) == {expected},
                        "Content trả mã HTTP khác hợp đồng khi kiểm tra X-Service-Key")

    def exercise_in_progress(self, response):
        response.header("Cache-Control", "no-store")
        data = response.data()
        require(set(data) == {"attemptId", "status", "expiresAt", "totalQuestions", "questions"}
                and data["status"] == "IN_PROGRESS" and data["totalQuestions"] == 3,
                "Attempt đang làm trả sai DTO hoặc trạng thái")
        questions = data["questions"]
        require(isinstance(questions, list) and len(questions) == 3
                and all(isinstance(question, dict)
                        and set(question) == {"position", "prompt", "options", "startMs", "endMs"}
                        and isinstance(question["options"], dict)
                        and set(question["options"]) == {"A", "B", "C"}
                        and all(isinstance(option, str) for option in question["options"].values())
                        for question in questions),
                "Câu hỏi đang làm có trường ngoài hợp đồng hoặc sai cấu trúc")
        require(all(canary.encode() not in response.body for canary in self.exercise_canaries),
                "Attempt đang làm chứa canary giải thích")
        return response_id(data, "attemptId")

    def exercise_submit(self, path, attempt_id):
        response = self.learner_a.authorized("POST", path + "/submit", payload={
            "answers": [{"position": 1, "choice": "B"}],
        }).expect(200)
        response.header("Cache-Control", "no-store")
        data = response.data()
        require(set(data) == {"attemptId", "status", "correctCount", "totalQuestions",
                              "scorePercent", "submittedAt"}
                and data["attemptId"] == attempt_id and data["status"] == "SUBMITTED"
                and data["correctCount"] == 1 and data["totalQuestions"] == 3
                and data["scorePercent"] == 33.3,
                "Nộp bài trả sai DTO tóm tắt hoặc kết quả chấm điểm")
        return data

    def exercise_history(self, submissions):
        response = self.learner_a.authorized("GET", self.exercise_history_path).expect(200)
        response.header("Cache-Control", "no-store")
        items = response.data().get("items")
        require(isinstance(items, list) and len(items) == len(submissions)
                and all(isinstance(item, dict) and item.get("lessonId") == self.catalog_id
                        for item in items)
                and {item.get("attemptId") for item in items} == set(submissions),
                "Lịch sử không khớp các attempt đã nộp của bài CATALOG")

    def exercise_stats(self, count):
        response = self.learner_a.authorized("GET", self.exercise_stats_path).expect(200)
        response.header("Cache-Control", "no-store")
        stats = response.data()
        require_hidden(stats, {"selfReported"}, "Thống kê bài tập chứa trường selfReported")
        require(stats.get("attemptCount") == count and stats.get("lessonsPracticed") == 1
                and stats.get("averageScorePercent") == 33.3,
                "Thống kê không khớp kết quả attempt đã nộp")

    def r27(self):
        learner = self.learner_a
        exercises = f"{INTERACTION}/exercises"
        self.exercise_start_path = f"{exercises}/lessons/{self.catalog_id}/attempts"
        self.exercise_history_path = f"{exercises}/attempts?lessonId={self.catalog_id}"
        self.exercise_stats_path = f"{exercises}/stats/me"
        self.exercise_author_path = f"{self.catalog_path}/exercises"
        current = self.teacher.authorized("GET", self.exercise_author_path).expect(200).data()
        require(current.get("questions") == [], "Fixture CATALOG đã có bộ câu hỏi")

        self.exercise_canaries = [f"smoke-x19-{secrets.token_hex(16)}" for _ in range(3)]
        self.exercise_answer_texts = [f"Smoke answer {secrets.token_hex(16)}" for _ in range(3)]
        questions = [
            {"position": position, "prompt": f"Listening smoke question {position}",
             "options": {"A": "First distractor", "B": answer, "C": "Second distractor"},
             "correctChoice": "B", "explanation": canary, "startMs": 0, "endMs": 1000}
            for position, (canary, answer) in enumerate(
                zip(self.exercise_canaries, self.exercise_answer_texts), 1)
        ]
        authored = self.teacher.authorized("PUT", self.exercise_author_path, payload={
            "version": version(current), "questions": questions,
        }).expect(200)
        authored.header("Cache-Control", "no-store")
        self.exercise_version = version(authored.data())

        self.exercise_submitted_id = self.exercise_in_progress(
            learner.authorized("POST", self.exercise_start_path).expect(201))
        self.exercise_submitted_path = f"{exercises}/attempts/{self.exercise_submitted_id}"
        require(self.exercise_in_progress(learner.authorized("GET", self.exercise_submitted_path).expect(200))
                == self.exercise_submitted_id, "GET đang làm trả sai attempt")
        self.learner_b.authorized("GET", self.exercise_submitted_path).expect(404)
        self.exercise_submitted_summary = self.exercise_submit(self.exercise_submitted_path,
                                                               self.exercise_submitted_id)
        detail = learner.authorized("GET", self.exercise_submitted_path).expect(200)
        detail.header("Cache-Control", "no-store")
        self.exercise_submitted_detail = detail.data()
        grades = self.exercise_submitted_detail.get("questions")
        require(self.exercise_submitted_detail.get("attemptId") == self.exercise_submitted_id
                and self.exercise_submitted_detail.get("status") == "SUBMITTED"
                and isinstance(grades, list) and len(grades) == len(questions)
                and all(isinstance(grade, dict) and grade.get("position") == question["position"]
                        and grade.get("correctChoice") == question["correctChoice"]
                        and grade.get("explanation") == question["explanation"]
                        for grade, question in zip(grades, questions)),
                "GET đã nộp thiếu câu hỏi, đáp án hoặc giải thích theo snapshot")
        self.learner_b.authorized("GET", self.exercise_submitted_path).expect(404)
        self.exercise_history((self.exercise_submitted_id,))
        self.exercise_stats(1)

        self.exercise_pending_id = self.exercise_in_progress(
            learner.authorized("POST", self.exercise_start_path).expect(201))
        require(self.exercise_pending_id != self.exercise_submitted_id,
                "Attempt mới trùng attempt đã nộp")
        self.exercise_pending_path = f"{exercises}/attempts/{self.exercise_pending_id}"
        note = learner.authorized("POST", f"{INTERACTION}/lessons/{self.catalog_id}/notes", payload={
            "positionMs": 300, "body": "Smoke note before Listening disabled",
        }).expect(201).data()
        self.exercise_note_path = f"{INTERACTION}/notes/{response_id(note, 'noteId')}"
        self.exercise_note_version = version(note)

    def r28(self):
        cleared = self.teacher.authorized("PUT", self.exercise_author_path, payload={
            "version": self.exercise_version, "questions": [],
        }).expect(200).data()
        require(cleared.get("questions") == [], "Teacher chưa xóa hết câu hỏi")
        detail = self.learner_a.authorized("GET", self.exercise_submitted_path).expect(200).data()
        require(detail == self.exercise_submitted_detail,
                "Xóa bộ câu hỏi làm thay đổi chi tiết attempt đã nộp")
        denied = self.learner_a.authorized("POST", self.exercise_start_path).expect(404).data()
        require(denied.get("code") == "NOT_FOUND", "Start không trả NOT_FOUND khi bài hết câu hỏi")

    def r29(self):
        logs = compose("logs", "--no-color", "gateway", "content-service", "interaction-service",
                       local_args=("smoke-logs", "assertions", "gateway", "content-service", "interaction-service"))
        require(all(value not in logs for value in self.exercise_canaries + self.exercise_answer_texts)
                and not re.search(r"\b(?:correctChoice|explanation)\s*[\x22']?\s*[:=]", logs),
                "Log Gateway/Content/Interaction chứa canary, đáp án hoặc giải thích")
        tokens = (self.token, self.learner_a.token, self.learner_b.token, self.teacher.token, self.admin.token)
        cookies = [self.cookie[1], *self.lesson_cookies]
        require(all(value and value not in logs for value in (*tokens, *cookies)) and TOKEN.search(logs) is None,
                "Log Gateway/Content/Interaction chứa JWT hoặc cookie phát")

    def r30(self):
        learner = self.learner_a
        for method, path in (("POST", self.exercise_start_path),
                             ("GET", self.exercise_pending_path),
                             ("GET", self.exercise_submitted_path)):
            error = learner.authorized(method, path).expect(503).data()
            require(error.get("code") == "DEPENDENCY_UNAVAILABLE",
                    "Start hoặc GET attempt thiếu DEPENDENCY_UNAVAILABLE khi tắt Listening")

        self.exercise_submit(self.exercise_pending_path, self.exercise_pending_id)
        require(self.exercise_submit(self.exercise_submitted_path, self.exercise_submitted_id)
                == self.exercise_submitted_summary, "Nộp lại attempt đã chấm trả sai tóm tắt")
        self.exercise_history((self.exercise_submitted_id, self.exercise_pending_id))
        self.exercise_stats(2)

        progress = self.learner_b.authorized("GET", f"{INTERACTION}/progress/me").expect(200).data()
        items = progress.get("items", [])
        require(any(item.get("lessonId") == self.catalog_id and item.get("lastPositionMs") == 300
                    for item in items), "Thiếu tiến độ CATALOG đã lưu khi tắt Listening")
        self.learner_b.authorized("PUT", f"{INTERACTION}/progress/{self.catalog_id}", payload={
            "lastPositionMs": 300, "maxPositionMs": 300, "playbackRate": 1, "ended": False,
        }).expect(503)
        self.learner_b.authorized("POST", f"{INTERACTION}/lessons/{self.catalog_id}/notes", payload={
            "positionMs": 300, "body": "Smoke note after Listening disabled",
        }).expect(503)
        self.learner_b.authorized("GET", f"{INTERACTION}/lessons/{self.catalog_id}/notes").expect(503)
        # updateNote không gọi Content, chỉ kiểm tra chủ sở hữu nên vẫn trả 200 với ghi chú có sẵn.
        learner.authorized("PUT", self.exercise_note_path, payload={
            "version": self.exercise_note_version,
            "positionMs": 300, "body": "Smoke note after Listening disabled",
        }).expect(200)

    def r15(self):
        require(self.token, "Thiếu JWT từ R02 để kiểm chứng route khi tắt Listening")
        args = ("up", "-d", "--no-deps", "--force-recreate", "content-service")
        compose(*args, env={**os.environ, "LISTENING_ENABLED": "false", "LISTENING_MEDIA_SIGNING_KEY": ""},
                timeout=500 if local_stack is not None else 90, local_args=("recreate-content", "disable"))
        wait_for_gateway(QUIZZES, 200, 120)
        self.reserve(len(self.small_mp4)).expect(404)
        # R16 chỉ dùng Identity. Giữ container Content để lấy log trước khi dọn stack.

    def r16(self):
        if self.last_fixture_auth is not None:
            # 10 lượt/phút: để ít nhất một lượt hợp lệ trước khi làm đầy burst.
            time.sleep(max(0, self.last_fixture_auth + 6.1 - time.monotonic()))
        invalid = {"email": self.email, "password": "incorrect-" + secrets.token_hex(8)}
        statuses = []
        start = time.monotonic()
        for _ in range(20):
            response = request("POST", IDENTITY + "/login", payload=invalid).expect(401, 429)
            statuses.append(response.status)
            if response.status == 429:
                require(response.data().get("code") == "RATE_LIMITED", "Login HTTP 429 thiếu RATE_LIMITED")
                if statuses.count(429) == 1:
                    self.authorized("GET", IDENTITY + "/me").expect(200)
        require(401 in statuses and 429 in statuses and statuses.index(401) < statuses.index(429),
                f"Login cần 401 trước 429, nhận {statuses.count(401)} mã 401 và {statuses.count(429)} mã 429")
        require(time.monotonic() - start <= 10, "20 request login vượt cửa sổ kiểm tra 10 giây")

        password = os.environ["SMOKE_LEARNER_PASSWORD"]
        register = request("POST", IDENTITY + "/register", payload={
            "email": f"rate-limit-{secrets.token_hex(8)}@example.test",
            "displayName": "Rate Limit Smoke",
            "password": password,
        })
        require_rate_limited(register)
        credentials = {"email": self.email, "password": password}
        recovered = wait_for_login_recovery(
            lambda timeout: request("POST", IDENTITY + "/login", payload=credentials, timeout=timeout)
        )
        token = recovered.expect(200).data().get("accessToken")
        require(isinstance(token, str) and TOKEN.fullmatch(token), "Login phục hồi thiếu JWT")


CHECKS = (
    ("R01", "Flyway V4/V5, ba role và hai bảng Listening"),
    ("R02", "Đăng ký learner, JWT và RBAC qua Gateway"),
    ("R03", "Ba header bảo mật Gateway"),
    ("R04", "Gateway chặn route nội bộ"),
    ("R05", "Upload 5 MiB, READY, faststart và usage"),
    ("R06", "Media 30 MiB được nhận, quiz 26 MiB trả 413"),
    ("R07", "HTML bị từ chối, REJECTED và hoàn quota"),
    ("R08", "Cookie phát đúng thuộc tính và vắng trong body"),
    ("R09", "Stream xác thực bằng cookie, đúng header và SHA-256"),
    ("R10", "Range, suffix, 416, Range sai cú pháp và HEAD"),
    ("R11", "Xóa cookie phát với cùng Path và Max-Age=0"),
    ("R12", "Ba slot, slot thứ tư bị chặn và hoàn quota đúng một lần"),
    ("R13", "UID 10001 tạo và xóa tệp trên named volume"),
    ("R14", "Log không chứa bí mật, query string hay Cookie"),
    ("R17", "Fixture Identity, bài PRIVATE, media đang dùng và YouTube bị tắt"),
    ("R18", "Cookie PUBLISHED của bài PRIVATE, Range và SHA-256"),
    ("R19", "Tiến độ kẹp biên, ghi chú và quyền truy cập qua Interaction"),
    ("R20", "Cô lập bài PRIVATE và metadata kiểm duyệt của Admin"),
    ("R21", "CATALOG từ DRAFT đến PUBLISHED, thư viện công khai, phát và lưu tiến độ"),
    ("R22", "Takedown, thu hồi truy cập, restore và hai dòng nhật ký kiểm duyệt"),
    ("R23", "Admin usage, hạn mức ghi đè, khôi phục mặc định và dung lượng"),
    ("R24", "Xóa PRIVATE, thu hồi cookie và hoàn quota đúng một lần"),
    ("R25", "Log Gateway và Content sạch JWT, cookie, khóa, note và query media"),
    ("R26", "Gateway chặn route nội bộ; Content kiểm tra khóa dịch vụ"),
    ("R27", "Teacher soạn bài tập, Learner làm bài, xem kết quả và thống kê"),
    ("R28", "Xóa bộ câu hỏi, giữ chi tiết bài đã nộp và chặn start"),
    ("R29", "Log Gateway, Content và Interaction sạch đáp án, canary, JWT và cookie"),
    ("R15", "Tắt Listening, quiz trả 200 và upload trả 404"),
    ("R30", "Ma trận bài tập, tiến độ và ghi chú khi Content tắt Listening"),
    ("R16", "Login/register chung giới hạn 429, Identity me trả 200, login phục hồi có JWT"),
)


def run_checks(summary_path, *, local=False):
    test = ListeningSmoke()
    rows = ["| ID | Kết quả | Chi tiết |", "| --- | --- | --- |"]
    failed = False

    def record(check_id, status, description):
        nonlocal failed
        failed |= status == "FAIL"
        row = f"| {check_id} | {status} | {description} |"
        rows.append(row)
        print(row, flush=True)

    def run(checks):
        for check_id, description in checks:
            try:
                getattr(test, check_id.lower())()
            except CheckFailed as error:
                record(check_id, "FAIL", str(error))
            except Exception as error:
                # Không in exception/traceback tùy ý vì có thể chứa payload hoặc credential.
                record(check_id, "FAIL", f"Lỗi kiểm tra ({type(error).__name__})")
            else:
                record(check_id, "PASS", description)

    def write_summary(destination):
        with open(destination, "a", encoding="utf-8") as summary:
            summary.write("## Listening runtime smoke\n\n" + "\n".join(rows) + "\n")

    if local:
        try:
            # AT-X42b (R30) phải chạy khi Content vẫn tắt Listening.
            run(CHECKS[:-3])
            try:
                run(CHECKS[-3:-1])
            finally:
                try:
                    restore_listening()
                except CheckFailed as error:
                    record("R15 restore", "FAIL", str(error))
                    raise
            run(CHECKS[-1:])
        finally:
            if summary_path is not None:
                write_summary(summary_path)
    else:
        run(CHECKS)
        write_summary(os.environ["GITHUB_STEP_SUMMARY"])
    return int(failed)


def restore_listening():
    compose(local_args=("recreate-content", "restore"), timeout=500)
    wait_for_gateway(LESSONS, 200, 120)


def local_main(argv):
    global local_stack
    parser = argparse.ArgumentParser(allow_abbrev=False)
    parser.add_argument("--local", action="store_true")
    parser.add_argument("--base-url", default=LOCAL_URL)
    parser.add_argument("--summary-path", type=Path)
    parser.add_argument("--failure-logs", action="store_true")
    args = parser.parse_args(argv)
    if args.base_url != LOCAL_URL:
        parser.error("Đích cục bộ phải là http://127.0.0.1:18088")

    sys.path.insert(0, str(ROOT / "scripts/e2e"))
    from compose import Rejected, Stack, private_directory

    try:
        local_stack = Stack(private_directory(), minimal=False)
        local_stack.load()
        if args.summary_path is not None:
            destination = args.summary_path.resolve()
            require(not destination.name.lower().startswith(".env") and
                    local_stack.directory not in destination.parents and
                    not (destination.exists() and destination.stat().st_nlink > 1),
                    "Đường dẫn summary trùng vùng dữ liệu cấu hình")
            args.summary_path = destination
        os.environ.update({key: local_stack.env[key] for key in SECRET_KEYS})
        if args.failure_logs:
            return failure_logs()
        flags = json.loads(compose(local_args=("content-flags",)))
        require(flags["youtube"] == "false" and not flags["youtubeKeyPresent"],
                "Content E2E đang bật YouTube hoặc giữ khóa YouTube")
        if flags["listening"] == "false":
            restore_listening()
            print("Preflight E2E đã khôi phục Listening sau R15 dở dang.", flush=True)
        wait_for_gateway(LESSONS, 200, 120)
        compose(local_args=("media-space", "0", str(30 * 2**20)))
        return run_checks(args.summary_path, local=True)
    except CheckFailed as error:
        print(error, file=sys.stderr)
    except (Rejected, OSError, ValueError, KeyError, subprocess.SubprocessError, KeyboardInterrupt) as error:
        print(f"Smoke E2E thất bại ({type(error).__name__})", file=sys.stderr)
    return 1


def main():
    if "--local" in sys.argv[1:]:
        return local_main(sys.argv[1:])
    if os.environ.get("GITHUB_ACTIONS") != "true":
        print("Smoke test chỉ dành cho GitHub Actions.")
        return 1
    if sys.argv[1:] == ["--failure-logs"]:
        return failure_logs()
    return run_checks(None)


if __name__ == "__main__":
    sys.exit(main())
