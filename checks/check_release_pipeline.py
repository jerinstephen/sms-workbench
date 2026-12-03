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


class ReleasePipelineCheck(unittest.TestCase):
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
