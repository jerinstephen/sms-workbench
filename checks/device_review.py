"""Debug-only lifecycle checks on an isolated emulator; inserts synthetic SMS, never deletes SMS."""
import argparse
import subprocess
import time


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    options = parser.parse_args()
    prefix = [options.adb, "-s", options.serial]
    pkg = "app.smsworkbench.reports"

    def adb(*args):
        return subprocess.check_output([*prefix, *args], text=True, encoding="utf-8", errors="replace")

    if not adb("shell", "getprop", "ro.product.model").strip().startswith("sdk_gphone"):
        raise RuntimeError("Use only an isolated synthetic Android emulator")

    def wait_for(marker, seconds=90):
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline:
            logs = adb("logcat", "-d", "-s", "SmsWorkbenchReview:*")
            if "FAIL" in logs:
                raise AssertionError(logs)
            if marker in logs:
                print(marker, flush=True)
                return
            time.sleep(0.25)
        raise AssertionError("Timed out waiting for " + marker)

    def broadcast(receiver, flag=None):
        adb("logcat", "-c")
        args = ["shell", "am", "broadcast", "--include-stopped-packages", "-n", pkg + "/app.smsworkbench." + receiver]
        if flag:
            args += ["--ez", flag, "true"]
        adb(*args)

    # Stopped packages cannot auto-import receipt while the synthetic boundary fixture is staged.
    adb("shell", "am", "force-stop", pkg)
    adb("shell", "pm", "grant", pkg, "android.permission.READ_SMS")
    before = len(adb("shell", "content", "query", "--uri", "content://sms", "--projection", "_id").splitlines())
    reference = str(time.time_ns())[-12:]
    adb("emu", "sms", "send", "HDFCBK", f"INR 777.45 debited from a/c XX1234 via UPI to Fictional Cafe Ref {reference}")
    deadline = time.monotonic() + 30
    while len(adb("shell", "content", "query", "--uri", "content://sms", "--projection", "_id").splitlines()) <= before:
        if time.monotonic() > deadline:
            raise AssertionError("Synthetic SMS was not readable through provider")
        time.sleep(0.25)
    print("Synthetic SMS readable through provider", flush=True)
    broadcast("ReviewRegressionReceiver", "pause_before_write")
    wait_for("READY process-death boundary")
    adb("shell", "am", "force-stop", pkg)
    broadcast("ReviewRegressionReceiver", "schedule_job")
    wait_for("READY scheduled SMS job")
    adb("shell", "am", "set-standby-bucket", pkg, "active")
    adb("shell", "cmd", "jobscheduler", "run", "-f", pkg, "31982")
    wait_for("PASS SmsSyncJob completed sync", 180)
    adb("logcat", "-c")
    adb("shell", "am", "broadcast", "--include-stopped-packages", "-n", pkg + "/app.smsworkbench.ReviewRegressionReceiver",
        "--ez", "sync", "true", "--ez", "expect_unchanged", "true", "--ez", "verify_provider", "true")
    wait_for("PASS incremental SMS sync checkpoint=")
    broadcast("ReviewRegressionReceiver", "migrate_checkpoint")
    wait_for("PASS idempotent legacy checkpoint migration with no new SMS")
    broadcast("PinRegressionReceiver")
    wait_for("PASS PIN removal, legacy hash, crypto error and persisted throttle; restart test ready")
    adb("shell", "am", "force-stop", pkg)
    broadcast("PinRegressionReceiver", "after_restart")
    wait_for("PASS persisted PIN throttle after process restart")
    print("Device review passed: " + options.serial + ", API " + adb("shell", "getprop", "ro.build.version.sdk").strip(), flush=True)


if __name__ == "__main__":
    main()
