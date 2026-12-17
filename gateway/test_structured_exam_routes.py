"""Check the structured internal routes against a running Nginx Gateway."""

import os
import unittest
from urllib.error import HTTPError
from urllib.request import Request, urlopen


class StructuredExamGatewayTest(unittest.TestCase):
    def test_gateway_blocks_snapshot_and_media_even_with_service_header(self):
        base = os.getenv("GATEWAY_URL", "http://127.0.0.1:8088").rstrip("/")
        fixture_id = "00000000-0000-4000-8000-000000000001"
        routes = (
            f"exam-sets/{fixture_id}/snapshot",
            f"exam-media/{fixture_id}",
        )
        for route in routes:
            for method in ("GET", "HEAD"):
                with self.subTest(route=route, method=method):
                    request = Request(
                        f"{base}/ms/v1/contents/quizzes/internal/{route}",
                        method=method,
                        headers={"X-Service-Key": "gateway-test-fixture"},
                    )
                    with self.assertRaises(HTTPError) as response:
                        urlopen(request, timeout=5)
                    self.assertEqual(response.exception.code, 404)


if __name__ == "__main__":
    unittest.main()
