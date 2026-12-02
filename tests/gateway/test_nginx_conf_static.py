import pathlib
import re
import unittest
from dataclasses import dataclass, field
from typing import List, Optional


REPO_ROOT = pathlib.Path(__file__).resolve().parents[2]
NGINX_CONF_PATH = REPO_ROOT / "gateway" / "nginx.conf"


@dataclass
class NginxBlock:
    name: str
    directives: List[str] = field(default_factory=list)
    children: List["NginxBlock"] = field(default_factory=list)

    def find_blocks(self, prefix: str) -> List["NginxBlock"]:
        matches: List[NginxBlock] = []
        if self.name == prefix or self.name.startswith(prefix + " "):
            matches.append(self)
        for child in self.children:
            matches.extend(child.find_blocks(prefix))
        return matches

    def find_exact_block(self, name: str) -> Optional["NginxBlock"]:
        if self.name == name:
            return self
        for child in self.children:
            found = child.find_exact_block(name)
            if found is not None:
                return found
        return None

    def has_directive(self, pattern: str) -> bool:
        regex = re.compile(pattern)
        return any(regex.search(d) for d in self.directives)


def strip_nginx_comments(text: str) -> str:
    lines = []
    for line in text.splitlines():
        in_single = False
        in_double = False
        escaped = False
        out_chars = []
        for ch in line:
            if escaped:
                out_chars.append(ch)
                escaped = False
                continue
            if ch == "\\":
                out_chars.append(ch)
                escaped = True
                continue
            if ch == "'" and not in_double:
                in_single = not in_single
                out_chars.append(ch)
            elif ch == '"' and not in_single:
                in_double = not in_double
                out_chars.append(ch)
            elif ch == "#" and not in_single and not in_double:
                break
            else:
                out_chars.append(ch)
        lines.append("".join(out_chars))
    return "\n".join(lines)


def parse_nginx_config(text: str) -> NginxBlock:
    cleaned = strip_nginx_comments(text)
    root = NginxBlock(name="root")
    stack: List[NginxBlock] = [root]
    buf: List[str] = []
    in_single = False
    in_double = False
    escaped = False

    for ch in cleaned:
        if escaped:
            buf.append(ch)
            escaped = False
            continue
        if ch == "\\":
            buf.append(ch)
            escaped = True
            continue
        if ch == "'" and not in_double:
            in_single = not in_single
            buf.append(ch)
            continue
        if ch == '"' and not in_single:
            in_double = not in_double
            buf.append(ch)
            continue

        if not in_single and not in_double:
            if ch == "{":
                header = " ".join("".join(buf).split())
                buf.clear()
                new_block = NginxBlock(name=header)
                stack[-1].children.append(new_block)
                stack.append(new_block)
                continue
            if ch == "}":
                leftover = " ".join("".join(buf).split())
                if leftover:
                    stack[-1].directives.append(leftover)
                buf.clear()
                if len(stack) > 1:
                    stack.pop()
                continue
            if ch == ";":
                directive = " ".join("".join(buf).split())
                if directive:
                    stack[-1].directives.append(directive)
                buf.clear()
                continue

        buf.append(ch)

    return root


def assert_internal_routes_blocked(root: NginxBlock) -> None:
    server = root.find_exact_block("server")
    if server is None:
        raise AssertionError("Missing server block")

    expected_internal_locations = [
        "location ^~ /ms/v1/contents/quizzes/internal/",
        "location ^~ /api/v1/memberships/internal/",
        "location ^~ /ms/v1/contents/listening/internal/",
    ]
    for loc_name in expected_internal_locations:
        loc = server.find_exact_block(loc_name)
        if loc is None:
            raise AssertionError(f"Missing internal location block: {loc_name}")
        if not loc.has_directive(r"^return 404$"):
            raise AssertionError(f"Internal location {loc_name} must return 404")
        if loc.has_directive(r"^proxy_pass\b"):
            raise AssertionError(f"Internal location {loc_name} must not proxy_pass")


def assert_security_headers(root: NginxBlock) -> None:
    server = root.find_exact_block("server")
    if server is None:
        raise AssertionError("Missing server block")

    required_headers = [
        r'^add_header X-Content-Type-Options "nosniff" always$',
        r'^add_header X-Frame-Options "DENY" always$',
        r'^add_header Referrer-Policy "strict-origin-when-cross-origin" always$',
    ]
    for pattern in required_headers:
        if not server.has_directive(pattern):
            raise AssertionError(f"Server block missing security header: {pattern}")

    # In Nginx, any location defining add_header overrides parent add_header directives.
    for loc in server.find_blocks("location"):
        if loc.has_directive(r"^add_header\b"):
            for pattern in required_headers:
                if not loc.has_directive(pattern):
                    raise AssertionError(
                        f"Location '{loc.name}' defines add_header but omits: {pattern}"
                    )


def assert_rate_limit_shared_auth(root: NginxBlock) -> None:
    http = root.find_exact_block("http")
    if http is None:
        raise AssertionError("Missing http block")

    if not http.has_directive(
        r"^limit_req_zone \$binary_remote_addr zone=auth_rate:10m rate=10r/m$"
    ):
        raise AssertionError("Missing shared auth_rate limit_req_zone (10r/m)")

    server = http.find_exact_block("server")
    if server is None:
        raise AssertionError("Missing server block")

    for route in (
        "location = /ms/v1/identity/login",
        "location = /ms/v1/identity/register",
    ):
        loc = server.find_exact_block(route)
        if loc is None:
            raise AssertionError(f"Missing auth route: {route}")
        if not loc.has_directive(r"^limit_req zone=auth_rate burst=5 nodelay$"):
            raise AssertionError(f"{route} must use shared auth_rate burst=5 nodelay")
        if not loc.has_directive(r"^limit_req_status 429$"):
            raise AssertionError(f"{route} must set limit_req_status 429")
        if not loc.has_directive(r"^error_page 429 = @rate_limited$"):
            raise AssertionError(f"{route} must route 429 to @rate_limited")

    rate_limited = server.find_exact_block("location @rate_limited")
    if rate_limited is None:
        raise AssertionError("Missing @rate_limited named location")
    if not rate_limited.has_directive(r"^default_type application/json$"):
        raise AssertionError("@rate_limited must return application/json")
    if not rate_limited.has_directive(r'^return 429 .*RATE_LIMITED'):
        raise AssertionError("@rate_limited must return 429 JSON with RATE_LIMITED")


def assert_body_size_and_media_limits(root: NginxBlock) -> None:
    http = root.find_exact_block("http")
    if http is None:
        raise AssertionError("Missing http block")

    if not http.has_directive(
        r"^limit_conn_zone \$binary_remote_addr zone=listening_media_conn:10m$"
    ):
        raise AssertionError("Missing listening_media_conn limit_conn_zone")

    if not http.has_directive(
        r"""^log_format listening_media '\$remote_addr \[\$time_local\] "\$request_method \$uri" \$status \$body_bytes_sent'$"""
    ):
        raise AssertionError("Missing or mismatched log_format listening_media")

    server = http.find_exact_block("server")
    if server is None:
        raise AssertionError("Missing server block")

    if not server.has_directive(r"^client_max_body_size 25m$"):
        raise AssertionError("Server block must set client_max_body_size 25m")

    media_loc = server.find_exact_block("location ^~ /ms/v1/contents/listening/media/")
    if media_loc is None:
        raise AssertionError("Missing listening media location block")
    if not media_loc.has_directive(r"^client_max_body_size 210m$"):
        raise AssertionError("Media location must set client_max_body_size 210m")
    if not media_loc.has_directive(r"^limit_conn listening_media_conn 8$"):
        raise AssertionError("Media location must set limit_conn listening_media_conn 8")
    if not media_loc.has_directive(r"^limit_conn_status 429$"):
        raise AssertionError("Media location must set limit_conn_status 429")
    if not media_loc.has_directive(r"^access_log /dev/stdout listening_media$"):
        raise AssertionError("Media location must log with listening_media format")


def assert_no_x_service_key_exposure(root: NginxBlock) -> None:
    def walk(block: NginxBlock) -> None:
        for d in block.directives:
            if re.search(r"X-Service-Key", d, re.IGNORECASE):
                raise AssertionError(
                    f"Gateway must not inject or expose X-Service-Key: {d}"
                )
        for child in block.children:
            walk(child)

    walk(root)


class GatewayNginxStaticTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.raw_conf = NGINX_CONF_PATH.read_text(encoding="utf-8")
        cls.parsed = parse_nginx_config(cls.raw_conf)

    def test_internal_routes_return_404_at_gateway(self) -> None:
        assert_internal_routes_blocked(self.parsed)

    def test_security_headers_on_server_and_override_locations(self) -> None:
        assert_security_headers(self.parsed)

    def test_rate_limit_shared_auth_zone_and_429_json(self) -> None:
        assert_rate_limit_shared_auth(self.parsed)

    def test_body_size_limit_conn_and_log_format(self) -> None:
        assert_body_size_and_media_limits(self.parsed)

    def test_x_service_key_not_exposed_in_gateway(self) -> None:
        assert_no_x_service_key_exposure(self.parsed)

    def test_negative_mutations_fail_assertions(self) -> None:
        mutated_internal = self.raw_conf.replace(
            "location ^~ /ms/v1/contents/listening/internal/ {\n            return 404;\n        }",
            "location ^~ /ms/v1/contents/listening/internal/ {\n            proxy_pass http://content-service:8085;\n        }",
        )
        with self.assertRaises(AssertionError):
            assert_internal_routes_blocked(parse_nginx_config(mutated_internal))

        mutated_header = self.raw_conf.replace(
            'add_header X-Frame-Options "DENY" always;',
            "",
        )
        with self.assertRaises(AssertionError):
            assert_security_headers(parse_nginx_config(mutated_header))

        mutated_rate = self.raw_conf.replace(
            "limit_req zone=auth_rate burst=5 nodelay;",
            "limit_req zone=other_rate burst=5 nodelay;",
            1,
        )
        with self.assertRaises(AssertionError):
            assert_rate_limit_shared_auth(parse_nginx_config(mutated_rate))

        mutated_conn = self.raw_conf.replace(
            "limit_conn listening_media_conn 8;",
            "limit_conn listening_media_conn 4;",
        )
        with self.assertRaises(AssertionError):
            assert_body_size_and_media_limits(parse_nginx_config(mutated_conn))

        mutated_key = self.raw_conf.replace(
            "proxy_set_header Host $host;",
            "proxy_set_header X-Service-Key secret;",
        )
        with self.assertRaises(AssertionError):
            assert_no_x_service_key_exposure(parse_nginx_config(mutated_key))


if __name__ == "__main__":
    unittest.main()
