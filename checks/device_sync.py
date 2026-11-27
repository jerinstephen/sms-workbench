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
    print("Sync state", sync_state(), flush=True)
    print(adb("shell","cmd","jobscheduler","get-job-state",PKG,"31982",check=False),flush=True)
    print(adb("logcat","-d","-b","crash")[-4000:],flush=True)
    raise AssertionError("Background sync did not reach the expected checkpoint")

adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
adb("shell", "wm", "dismiss-keyguard")
for permission in ["READ_SMS", "POST_NOTIFICATIONS"]:
    adb("shell", "pm", "grant", PKG, "android.permission." + permission)
adb("shell","content","insert","--uri","content://sms/inbox","--bind","address:s:5550100","--bind","body:s:BackgroundImportTest","--bind","type:i:1","--bind","date:l:1780000000000")
adb("shell", "am", "start", "-W", "-n", PKG + "/app.smsworkbench.MainActivity")
time.sleep(2)
adb("shell", "input", "keyevent", "KEYCODE_HOME")
adb("shell","cmd","jobscheduler","run","-f",PKG,"31982",check=False)
wait_for(lambda state: int(state.get("last_provider_id", -1)) >= 0 and "synced_version" in state)
assert "sms_sync" in adb("shell", "dumpsys", "notification", "--noredact")
baseline = int(sync_state()["sync_completed"])
adb("install", "-r", APK)
wait_for(lambda state: int(state.get("sync_completed", 0)) > baseline)
print("Background import, completion notification and package replacement passed")
