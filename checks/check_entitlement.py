import unittest
from datetime import datetime, timezone
from server.play_entitlement import entitlement

class EntitlementTest(unittest.TestCase):
    def test_subscription_states(self):
        now = datetime(2026, 1, 1, tzinfo=timezone.utc)
        item = {"productId": "workbench_pro", "expiryTime": "2026-02-01T00:00:00Z"}
        for state in ("ACTIVE","IN_GRACE_PERIOD","CANCELED","PENDING","EXPIRED","ON_HOLD"):
            with self.subTest(state=state):
                data = {"lineItems": [item], "subscriptionState": "SUBSCRIPTION_STATE_" + state}
                self.assertEqual(entitlement(data, now)>0, state in ("ACTIVE","IN_GRACE_PERIOD","CANCELED"))
                self.assertEqual(entitlement(data, now.replace(month=3)), 0)
