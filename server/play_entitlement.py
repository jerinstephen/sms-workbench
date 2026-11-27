"""Serve verify with a TLS reverse proxy and Google application-default credentials."""
import json
import os
from datetime import datetime, timezone
from urllib.parse import quote

PRODUCT = "workbench_pro"

def entitlement(data, now):
    states = {"SUBSCRIPTION_STATE_ACTIVE", "SUBSCRIPTION_STATE_IN_GRACE_PERIOD", "SUBSCRIPTION_STATE_CANCELED"}
    if data.get("subscriptionState") not in states:
        return 0
    expiry = max((datetime.fromisoformat(item["expiryTime"].replace("Z", "+00:00"))
                  for item in data.get("lineItems", []) if item.get("productId") == PRODUCT), default=now)
    return int(expiry.timestamp() * 1000) if expiry > now else 0

def verify(environ, start_response):
    try:
        if environ["REQUEST_METHOD"] != "POST":
            raise ValueError()
        size = int(environ.get("CONTENT_LENGTH") or 0)
        if not 0 < size <= 8192:
            raise ValueError()
        token = json.loads(environ["wsgi.input"].read(size))["token"]
        if not isinstance(token, str) or not token:
            raise ValueError()
        import google.auth
        from google.auth.transport.requests import AuthorizedSession
        credentials, _ = google.auth.default(scopes=["https://www.googleapis.com/auth/androidpublisher"])
        package = quote(os.environ["PLAY_PACKAGE"], safe="")
        token = quote(token, safe="")
        base = "https://androidpublisher.googleapis.com/androidpublisher/v3/applications/" + package + "/purchases/"
        with AuthorizedSession(credentials) as session:
            result = session.get(base + "subscriptionsv2/tokens/" + token, timeout=10)
            if result.status_code in (404,410):
                until = 0
            else:
                result.raise_for_status()
                data = result.json()
                until = entitlement(data, datetime.now(timezone.utc))
                if until and data.get("acknowledgementState") == "ACKNOWLEDGEMENT_STATE_PENDING":
                    session.post(base + "subscriptions/" + PRODUCT + "/tokens/" + token + ":acknowledge", json={}, timeout=10).raise_for_status()
        status, body = "200 OK", {"until":until}
    except (ValueError, KeyError, TypeError):
        status, body = "400 Bad Request", {}
    except Exception:
        status, body = "503 Service Unavailable", {}
    start_response(status,[("Content-Type","application/json"),("Cache-Control","no-store")])
    return [json.dumps(body).encode()]
