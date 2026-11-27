"""Exercise background import and package replacement on the disposable CI emulator."""
import subprocess
import time
from xml.etree import ElementTree

PKG = "app.smsworkbench.reports"
APK = "app/build/outputs/apk/sideload/debug/app-sideload-debug.apk"

def adb(*args, check=True):
    return subprocess.run(["adb", *args], text=True, capture_output=True, check=check).stdout

def sync_state():
    raw = adb("shell", "run-as", PKG, "cat", "shared_prefs/phone_sms.xml", check=False)
    return {n.get("name"): n.get("value") for n in ElementTree.fromstring(raw)} if raw.strip().startswith("<?xml") else {}

def wait_for(predicate):
    until = time.monotonic() + 100
    while time.monotonic() < until:
        if predicate(sync_state()):
            return
        time.sleep(1)
    raise AssertionError("Background sync did not reach the expected checkpoint")

for permission in ["READ_SMS", "POST_NOTIFICATIONS"]:
    adb("shell", "pm", "grant", PKG, "android.permission." + permission)
adb("emu", "sms", "send", "5550100", "Background import test")
adb("shell", "am", "start", "-W", "-n", PKG + "/app.smsworkbench.MainActivity")
adb("shell", "input", "keyevent", "KEYCODE_HOME")
wait_for(lambda state: int(state.get("last_provider_id", -1)) >= 0 and "synced_version" in state)
assert "channel=sms_sync" in adb("shell", "dumpsys", "notification", "--noredact")
baseline = int(sync_state()["sync_completed"])
adb("install", "-r", APK)
wait_for(lambda state: int(state.get("sync_completed", 0)) > baseline)
print("Background import, completion notification and package replacement passed")
