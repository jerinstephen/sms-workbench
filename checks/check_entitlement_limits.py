"""Bounded entitlement throttling uses monotonic time and does not trust forwarded headers."""
import concurrent.futures
import unittest
from unittest.mock import patch
from server.play_entitlement import RateLimiter, verify


class EntitlementLimitCheck(unittest.TestCase):
    def test_per_ip_global_and_expiry(self):
        limiter = RateLimiter(per_ip=2, global_limit=3)
        self.assertTrue(limiter.allow("synthetic-a", 0))
        self.assertTrue(limiter.allow("synthetic-a", 1))
        self.assertFalse(limiter.allow("synthetic-a", 2))
        self.assertTrue(limiter.allow("synthetic-b", 3))
        self.assertFalse(limiter.allow("synthetic-c", 4))
        self.assertEqual(len(limiter.clients), 2)
        self.assertTrue(limiter.allow("synthetic-c", 60))
        self.assertEqual(limiter.clients, {"synthetic-c": 1})

    def test_concurrent_limit_is_atomic(self):
        limiter = RateLimiter(per_ip=7, global_limit=10)
        with concurrent.futures.ThreadPoolExecutor(max_workers=8) as workers:
            accepted = list(workers.map(lambda _: limiter.allow("synthetic-a", 1), range(100)))
        self.assertEqual(sum(accepted), 7)

    def test_rejection_happens_before_token_or_credentials_are_read(self):
        limiter = RateLimiter(per_ip=1)
        self.assertTrue(limiter.allow("synthetic-a", 0))
        response = []
        with patch("server.play_entitlement.LIMITER", limiter), patch("server.play_entitlement.time.monotonic", return_value=1):
            body = verify({"REMOTE_ADDR": "synthetic-a", "HTTP_X_FORWARDED_FOR": "untrusted"},
                          lambda status, headers: response.append((status, dict(headers))))
        self.assertEqual(response[0][0], "429 Too Many Requests")
        self.assertEqual(response[0][1]["Retry-After"], "60")
        self.assertEqual(response[0][1]["Cache-Control"], "no-store")
        self.assertEqual(body, [b"{}"])

    def test_delayed_request_cannot_reopen_previous_window(self):
        limiter = RateLimiter(per_ip=1)
        self.assertTrue(limiter.allow("client", 59))
        self.assertTrue(limiter.allow("client", 60))
        self.assertFalse(limiter.allow("client", 59))
        self.assertFalse(limiter.allow("client", 61))
