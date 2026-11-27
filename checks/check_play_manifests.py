"""Audit the permission surface of the built Android variants."""
import pathlib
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
    for provider, resource in [("SpendingWidget", "spending_widget_info"),
                               ("DailySpendingWidget", "daily_spending_widget_info"),
                               ("CreditCardWidget", "credit_card_widget_info")]:
        widgets = [node for node in manifest.findall("./application/receiver")
                   if node.get(ANDROID + "name") == "app.smsworkbench." + provider]
        assert len(widgets) == 1 and widgets[0].get(ANDROID + "exported") == "false", path
        assert widgets[0].find("intent-filter/action").get(ANDROID + "name") == (
            "android.appwidget.action.APPWIDGET_UPDATE"), path
        assert widgets[0].find("meta-data").get(ANDROID + "resource") == "@xml/" + resource, path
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
