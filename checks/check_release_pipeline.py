"""Exercise unsigned packaging without credentials or any real signing material."""
import hashlib
import json
import os
from pathlib import Path
import re
import tempfile
import unittest
from unittest.mock import patch

from package_release import package, version_metadata
from release_candidates import select_candidates


class ReleasePipelineCheck(unittest.TestCase):
    def test_reconciliation_cursor_and_draft_promotion(self):
        pulls = [{"number": n, "merged_at": f"2026-01-{n:02d}T00:00:00Z",
                  "merge_commit_sha": f"{n:040x}", "base": {"ref": "main"}} for n in range(1, 8)]
        pulls[-1]["base"]["ref"] = "experiment"
        # PR 5 was published last. The cursor follows its actual merge time.
        releases = [{"tag_name": f"merge-pr-{n}", "draft": False, "published_at": date}
                    for n, date in [(4, "2026-02-01"), (5, "2026-02-02")]]
        names = ["metadata.json", "SHA256SUMS", "release-notes.md", "v-sideload-UNSIGNED.apk",
                 "v-manual-UNSIGNED.aab", "v-bank-sms-UNSIGNED.aab"]
        releases.append({"tag_name": "merge-pr-2", "draft": True, "target_commitish": f"{2:040x}",
                         "assets": [{"name": name, "state": "uploaded"} for name in names]})
        releases.append({"tag_name": "merge-pr-3", "draft": True, "target_commitish": f"{3:040x}", "assets": []})
        def numbers(**options):
            return [row["number"] for row in select_candidates(releases, pulls, **options)]
        self.assertEqual(numbers(), [3, 6])
        self.assertEqual(numbers(can_sign=True), [2, 3, 6])
        self.assertEqual(numbers(event_pr=1), [1])
        self.assertEqual(numbers(event_pr=4, can_sign=True), [])
        self.assertEqual(numbers(event_pr=7, can_sign=True), [])

    def test_unsigned_candidates_are_explicit_and_include_exact_provenance(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "app").mkdir()
            (root / "app/build.gradle").write_text("versionName '0.29.36'\nversionCode 102\n")
            for path in ("apk/sideload/release/app-unsigned.apk", "bundle/playRelease/app.aab", "bundle/playManualRelease/app.aab"):
                target = root / "app/build/outputs" / path
                target.parent.mkdir(parents=True)
                target.write_bytes(b"synthetic non-installable candidate")
            out = root / "dist"
            with patch.dict(os.environ, {}, clear=True), patch("package_release.subprocess.check_output", return_value="a" * 40):
                metadata = package(root, out)
            self.assertFalse(metadata["signed"])
            self.assertEqual(metadata["version"], "0.29.36")
            self.assertEqual(metadata["version_code"], 102)
            self.assertEqual(metadata["commit"], "a" * 40)
            self.assertEqual([p.name for p in out.glob("*.apk")], ["SMS-Workbench-0.29.36-sideload-UNSIGNED.apk"])
            for line in (out / "SHA256SUMS").read_text().splitlines():
                digest, name = line.split("  ")
                self.assertEqual(hashlib.sha256((out / name).read_bytes()).hexdigest(), digest)
            self.assertIn("UNSIGNED DRAFT", (out / "release-notes.md").read_text())

    def test_workflows_share_checks_and_pin_actions(self):
        for path in ("android.yml", "merge-release.yml"):
            workflow = Path(".github/workflows", path).read_text()
            self.assertIn("python3 checks/run_all.py", workflow)
            self.assertIn("gradle-version: '9.6.0'", workflow)
            for ref in re.findall(r"uses:\s*(\S+)", workflow):
                self.assertRegex(ref, r"@[0-9a-f]{40}$")
        release = Path(".github/workflows/merge-release.yml").read_text()
        self.assertNotIn("pulls/31", release)
        self.assertIn('if [[ "$(jq -r .signed metadata.json)" == true ]]', release)
        self.assertLess(release.index("gh release delete-asset"), release.index("--draft=false"))
