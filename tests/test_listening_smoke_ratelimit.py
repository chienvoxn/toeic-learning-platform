import io
import unittest
from unittest.mock import Mock, patch

import listening_runtime_smoke as smoke


def response(status, body):
    raw_response = io.BytesIO(body)
    raw_response.status = status
    raw_response.headers = {}
    return smoke.Response("POST", smoke.IDENTITY + "/login", raw_response)


def throttled():
    return response(429, b'{"code":"RATE_LIMITED","message":"Too many requests","details":null}')


class RateLimitRecoveryTest(unittest.TestCase):
    def setUp(self):
        self.now = 0
        self.sleep = Mock(side_effect=self.advance)
        clock = patch.object(smoke, "time", Mock(monotonic=lambda: self.now, sleep=self.sleep))
        clock.start()
        self.addCleanup(clock.stop)

    def advance(self, seconds):
        self.now += seconds

    def test_retries_429_until_first_non_429(self):
        recovered = response(200, b'{}')
        probe = Mock(side_effect=[throttled(), throttled(), recovered])

        self.assertIs(smoke.wait_for_login_recovery(probe), recovered)
        self.assertEqual(probe.call_count, 3)
        self.assertEqual(self.sleep.call_args_list, [unittest.mock.call(10)] * 2)

    def test_persistent_429_stops_at_deadline(self):
        probe = Mock(return_value=throttled())

        with self.assertRaisesRegex(smoke.CheckFailed, "13s"):
            smoke.wait_for_login_recovery(probe, seconds=13)

        self.assertEqual(probe.call_args_list, [unittest.mock.call(10), unittest.mock.call(3)])
        self.assertEqual(self.sleep.call_args_list, [unittest.mock.call(10), unittest.mock.call(3)])
        self.assertEqual(self.now, 13)

    def test_unexpected_429_body_fails_without_retry(self):
        for body in (b"not JSON", b"{}", b'{"code":"RATE_LIMITED","message":"wrong"}'):
            with self.subTest(body=body):
                probe = Mock(return_value=response(429, body))
                with self.assertRaises(smoke.CheckFailed):
                    smoke.wait_for_login_recovery(probe)
                probe.assert_called_once_with(10)
        self.sleep.assert_not_called()

    def test_non_429_error_is_returned_without_retry(self):
        error = response(503, b'{}')
        probe = Mock(return_value=error)

        self.assertIs(smoke.wait_for_login_recovery(probe), error)
        probe.assert_called_once_with(10)
        self.sleep.assert_not_called()

    def test_response_after_deadline_is_rejected(self):
        def late_probe(timeout):
            self.advance(timeout + 1)
            return response(200, b'{}')

        with self.assertRaisesRegex(smoke.CheckFailed, "3s"):
            smoke.wait_for_login_recovery(late_probe, seconds=3)
        self.sleep.assert_not_called()


if __name__ == "__main__":
    unittest.main()
