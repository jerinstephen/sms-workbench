"""Audit the permission surface of the built Android variants."""
import pathlib
import json
import xml.etree.ElementTree as ET

ANDROID = "{http://schemas.android.com/apk/res/android}"
RESTRICTED = {"READ_SMS", "RECEIVE_SMS", "READ_CONTACTS", "ACCESS_COARSE_LOCATION", "ACCESS_BACKGROUND_LOCATION"}
BANK_SMS = {"READ_SMS", "RECEIVE_SMS"}


def check(path, expected, target, app_id):
    manifest = ET.parse(path).getroot()
    permissions = {
        value.removeprefix("android.permission.")
        for child in manifest
        if child.tag.startswith("uses-permission")
        for value in [child.get(ANDROID + "name", "")]
    }
    assert permissions & RESTRICTED == expected, (path, permissions)
    assert manifest.get("package") == app_id, (path, manifest.get("package"))
    sdk = manifest.find("uses-sdk")
    assert sdk.get(ANDROID + "minSdkVersion") == "26", path
    assert sdk.get(ANDROID + "targetSdkVersion") == target, path
    names = {node.get(ANDROID + "name") for node in manifest.findall("./application/receiver")}
    assert ("app.smsworkbench.FinanceAlerts" in names) == bool(expected & BANK_SMS), path
    contract = json.loads(pathlib.Path("checks/manifest_contract.json").read_text())
    variant = path.parts[path.parts.index("merged_manifests") + 1]
    exported = sorted(node.tag + ":" + node.get(ANDROID + "name")
                      for node in manifest.find("application") if node.get(ANDROID + "exported") == "true")
    assert exported == contract["exports"][variant], (path, "Exported component drift", exported)
    actual_widgets = {}
    for node in manifest.findall("./application/receiver"):
        for meta in node.findall("meta-data"):
            if meta.get(ANDROID + "name") == "android.appwidget.provider":
                name = node.get(ANDROID + "name")
                assert node.get(ANDROID + "exported") == "false", (path, name)
                assert node.find("intent-filter/action").get(ANDROID + "name") == "android.appwidget.action.APPWIDGET_UPDATE", (path, name)
                actual_widgets[name] = meta.get(ANDROID + "resource")
    assert actual_widgets == contract["widgets"], (path, "Shipped widget identity/resource drift", actual_widgets)
    print(f"Verified {path}")


if __name__ == "__main__":
    root = pathlib.Path("app/build/intermediates/merged_manifests")
    for name, expected, target, app_id in [
        ("playRelease", BANK_SMS, "36", "app.smsworkbench.reports.play"),
        ("playManualRelease", set(), "36", "app.smsworkbench.reports.play"),
        ("sideloadRelease", RESTRICTED, "35", "app.smsworkbench.reports"),
    ]:
        [manifest] = root.glob(f"{name}/**/AndroidManifest.xml")
        check(manifest, expected, target, app_id)
