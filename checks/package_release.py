"""Package release candidates; sign only with complete CI credentials, never print secrets."""
import base64
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile


def version_metadata(root=Path(".")):
    gradle = (root / "app/build.gradle").read_text(encoding="utf-8")
    return {"version": re.search(r"versionName\s+'([^']+)'", gradle)[1],
            "version_code": int(re.search(r"versionCode\s+(\d+)", gradle)[1])}


def package(root=Path("."), destination=Path("dist")):
    metadata = version_metadata(root)
    metadata["commit"] = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=root, text=True).strip()
    keys = ("RELEASE_KEYSTORE_BASE64", "RELEASE_STORE_PASSWORD", "RELEASE_KEY_ALIAS", "RELEASE_KEY_PASSWORD")
    signed = all(os.environ.get(key) for key in keys)
    metadata["signed"] = signed
    destination.mkdir(parents=True, exist_ok=True)
    # Do not mix stale assets into a new release.
    if any(destination.iterdir()):
        raise ValueError("Release destination must be empty")
    [unsigned] = (root / "app/build/outputs/apk/sideload/release").glob("*unsigned.apk")
    version = metadata["version"]
    if signed:
        sdk = Path(os.environ["ANDROID_HOME"])
        signer = sdk / "build-tools/36.0.0" / ("apksigner.bat" if os.name == "nt" else "apksigner")
        with tempfile.TemporaryDirectory(prefix="workbench-sign-") as temp:
            keystore = Path(temp) / "release.jks"
            keystore.write_bytes(base64.b64decode(os.environ[keys[0]], validate=True))
            keystore.chmod(0o600)
            apk = destination / f"SMS-Workbench-{version}-sideload.apk"
            subprocess.run([str(signer), "sign", "--v4-signing-enabled", "false",
                            "--ks", str(keystore), "--ks-key-alias", os.environ[keys[2]],
                            "--ks-pass", "env:RELEASE_STORE_PASSWORD", "--key-pass", "env:RELEASE_KEY_PASSWORD",
                            "--out", str(apk), str(unsigned)], check=True)
            subprocess.run([str(signer), "verify", "--print-certs", str(apk)], check=True)
    else:
        shutil.copyfile(unsigned, destination / f"SMS-Workbench-{version}-sideload-UNSIGNED.apk")
    for flavor, label in (("playRelease", "bank-sms"), ("playManualRelease", "manual")):
        [bundle] = (root / "app/build/outputs/bundle" / flavor).glob("*.aab")
        shutil.copyfile(bundle, destination / f"SMS-Workbench-{version}-{label}-UNSIGNED.aab")
    (destination / "metadata.json").write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8")
    notes = (f"SMS Workbench {version} (version code {metadata['version_code']}).\n\n"
             f"Exact source commit: {metadata['commit']}.\n\n" +
             ("Sideload APK signed and verified with apksigner. Store bundles require Play release signing."
              if signed else "UNSIGNED DRAFT: signing secrets are absent or incomplete. No signed installable APK is published. Original signing identity has not been verified."))
    (destination / "release-notes.md").write_text(notes + "\n", encoding="utf-8")
    (destination / "SHA256SUMS").write_text("".join(
        f"{hashlib.sha256(p.read_bytes()).hexdigest()}  {p.name}\n"
        for p in sorted(destination.iterdir()) if p.is_file()), encoding="utf-8")
    if output := os.environ.get("GITHUB_OUTPUT"):
        with open(output, "a", encoding="utf-8") as stream:
            stream.write(f"version={version}\nsigned={str(signed).lower()}\n")
    return metadata


if __name__ == "__main__":
    package()
