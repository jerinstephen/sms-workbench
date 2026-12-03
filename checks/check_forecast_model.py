"""The model endpoint must serve the app's canonical shipped parameters."""
from http.server import ThreadingHTTPServer
import os
from pathlib import Path
import threading
import unittest
from unittest.mock import patch
from urllib.request import urlopen

from server.report_server import Handler


class ForecastModelCheck(unittest.TestCase):
    def test_canonical_model_endpoint(self):
        with patch.dict(os.environ, {}, clear=True):
            with ThreadingHTTPServer(("127.0.0.1", 0), Handler) as server:
                thread = threading.Thread(target=server.serve_forever)
                thread.start()
                try:
                    with urlopen(f"http://127.0.0.1:{server.server_port}/models/weekday-spending.swbm") as response:
                        self.assertEqual(response.read(), Path("app/src/main/res/raw/weekday_spending.swbm").read_bytes())
                finally:
                    server.shutdown()
                    thread.join()
