"""Open each main finance destination on a narrow emulator at large font scale."""
import re, subprocess, time, xml.etree.ElementTree as ET

def adb(*args):
    return subprocess.check_output(["adb", *args], text=True)

def tree():
    for attempt in range(3):
        try:
            adb("shell","uiautomator","dump","/sdcard/workbench-ui.xml")
            return ET.fromstring(adb("exec-out","cat","/sdcard/workbench-ui.xml"))
        except (subprocess.CalledProcessError, ET.ParseError):
            if attempt == 2:
                raise
            time.sleep(1)

def wait_for(label):
    for _ in range(15):
        view = tree()
        if any(n.get("text")=="Quickstep isn't responding" for n in view.iter("node")):
            close=next(n for n in view.iter("node") if n.get("resource-id")=="android:id/aerr_close")
            x1,y1,x2,y2=map(int,re.findall(r"\d+",close.get("bounds")))
            adb("shell","input","tap",str((x1+x2)//2),str((y1+y2)//2))
            continue
        if any(n.get("text")==label for n in view.iter("node")):
            return view
        time.sleep(1)
    print(adb("logcat","-d","-b","crash"),flush=True)
    print(ET.tostring(view, encoding="unicode")[:12000],flush=True)
    raise AssertionError("Screen did not display " + label)

def scroll_to(label):
    for _ in range(20):
        view = tree()
        if any(n.get("text") == label for n in view.iter("node")):
            return view
        scroller = next(n for n in view.iter("node") if n.get("scrollable") == "true")
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", scroller.get("bounds")))
        x = str((x1 + x2) // 2)
        height = y2 - y1
        adb("shell", "input", "swipe", x, str(y2 - height // 8), x, str(y1 + height // 8), "450")
    return wait_for(label)

adb("shell","wm","size","640x1280")
adb("shell","wm","density","320")
adb("shell","settings","put","system","font_scale","1.50")
pkg = "app.smsworkbench.reports"
adb("shell","input","keyevent","KEYCODE_WAKEUP")
adb("shell","wm","dismiss-keyguard")
time.sleep(3)
for dest, heading in (("Analytics", "Insights"), ("Accounts", "Accounts"), ("Trips", "Trips"),
                      ("Activity", "Activity"), ("Plan", "Plan")):
    # Independent cold starts avoid a previous screen's guarded save/import blocking Trips.
    adb("shell","am","start","-S","-W","-n",pkg+"/app.smsworkbench.MainActivity","--es","app.smsworkbench.tab",dest)
    view=wait_for(heading)
    assert "FATAL EXCEPTION" not in adb("logcat","-d","-b","crash"),dest
    print("Opened",dest,"at 320dp, 150% text")

adb("shell", "am", "force-stop", pkg)
adb("shell","am","start","-W","-n",pkg+"/app.smsworkbench.MainActivity","--es","app.smsworkbench.tab","Settings")
support = scroll_to("Buy Me a Coffee")
assert any(n.get("text")=="Buy Me a Coffee" and n.get("enabled")=="true" for n in support.iter("node"))
print("Optional support is available in Settings with PIN disabled")
support = scroll_to("UPI Support")
upi = next(n for n in support.iter("node") if n.get("text") == "UPI Support")
x1, y1, x2, y2 = map(int, re.findall(r"\d+", upi.get("bounds")))
adb("shell", "input", "tap", str((x1+x2)//2), str((y1+y2)//2))
dialog = wait_for("Support Via UPI")
assert any("stephen.bj@ybl" in n.get("text", "") for n in dialog.iter("node"))

def open_home():
    adb("shell", "am", "force-stop", pkg)
    adb("shell", "am", "start", "-W", "-n", pkg+"/app.smsworkbench.MainActivity")
    wait_for("Today")
    # Home may show account setup instead of a balance before the first bank alert.
    for _ in range(15):
        balance = tree()
        if any(n.get("text") and (n.get("resource-id") == pkg + ":id/today_balance_text"
               or n.get("text") == "No Balance SMS Yet · Tap to View Accounts") for n in balance.iter("node")):
            break
        time.sleep(1)
    else:
        raise AssertionError("Today did not render its balance")
    adb("shell", "input", "swipe", "320", "900", "320", "380", "450")
    return tree()

def has_support_card(view):
    return any(n.get("text") == "Support SMS Workbench" for n in view.iter("node"))

adb("shell", "settings", "put", "system", "font_scale", "1.0")
assert not has_support_card(open_home()), "First Home visit should start the grace period"
adb("shell", "am", "force-stop", pkg)
subprocess.run(
    ["adb", "shell", f"run-as {pkg} sh -c 'mkdir -p shared_prefs && cat > shared_prefs/support_reminders.xml'"],
    input='<map><long name="eligible_at" value="1" /></map>', text=True, check=True,
)
open_home()
reminder = scroll_to("Maybe Later")
later = next(n for n in reminder.iter("node") if n.get("text") == "Maybe Later")
x1, y1, x2, y2 = map(int, re.findall(r"\d+", later.get("bounds")))
adb("shell", "input", "tap", str((x1+x2)//2), str((y1+y2)//2))
assert not has_support_card(tree()), "Dismissing should hide the support card"
assert not has_support_card(open_home()), "Dismissal should survive an app restart"
print("Support reminder honors the grace period and persists dismissal")
