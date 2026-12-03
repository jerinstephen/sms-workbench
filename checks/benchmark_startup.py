"""Debug startup benchmark runner for SMS Workbench.

Usage:
    python checks/benchmark_startup.py [--no-install] [--counts 1000,10000,100000]
"""

import argparse
import os
import re
import subprocess
import time

ADB = os.environ.get(
    "ADB_PATH",
    r"C:\Users\jerin S benedict\AppData\Local\Android\Sdk\platform-tools\adb.exe",
)
PKG = "app.smsworkbench.reports"
ACTIVITY = f"{PKG}/app.smsworkbench.MainActivity"
SEED_RECEIVER = f"{PKG}/app.smsworkbench.PerfBenchmarkReceiver"
APK_PATH = os.path.join("app", "build", "outputs", "apk", "sideload", "debug", "app-sideload-debug.apk")
ADB_SERIAL: str | None = None


def run_adb(*args: str, check: bool = True) -> str:
    cmd = [ADB]
    if ADB_SERIAL:
        cmd.extend(["-s", ADB_SERIAL])
    cmd.extend(args)
    res = subprocess.run(cmd, capture_output=True, text=True, check=check)
    return res.stdout


def wait_for_log(pattern: str, timeout_s: float = 90.0) -> str:
    deadline = time.time() + timeout_s
    regex = re.compile(pattern)
    while time.time() < deadline:
        out = run_adb("logcat", "-d", "-s", "SmsWorkbenchPerf:I", check=False)
        for line in out.splitlines():
            if regex.search(line):
                return line
        time.sleep(0.5)
    raise TimeoutError(f"Timed out waiting for log matching: {pattern}")


def parse_am_start(output: str) -> dict[str, int]:
    metrics = {}
    for key in ("TotalTime", "WaitTime"):
        m = re.search(rf"{key}:\s*(\d+)", output)
        if m:
            metrics[key] = int(m.group(1))
    return metrics


def read_meminfo_kb() -> int:
    out = run_adb("shell", "dumpsys", "meminfo", PKG, check=False)
    for line in out.splitlines():
        m = re.search(r"TOTAL PSS:\s*(\d+)", line)
        if m:
            return int(m.group(1))
        m2 = re.search(r"TOTAL\s+(\d+)\s+\d+", line)
        if m2:
            return int(m2.group(1))
    return -1


def extract_kv(line: str) -> dict[str, str]:
    return dict(re.findall(r"([a-zA-Z0-9_]+)=([^\s]+)", line))


def benchmark_count(count: int, release_apk: str | None = None) -> dict[str, str]:
    if release_apk:
        run_adb("install", "-r", "-d", APK_PATH)
    run_adb("logcat", "-c")
    run_adb(
        "shell", "am", "broadcast", "-f", "0x20",
        "-a", "app.smsworkbench.PERF_SEED",
        "-n", SEED_RECEIVER,
        "--ei", "count", str(count),
        "--ez", "clear", "true",
    )
    wait_for_log(rf"perf_seed count={count}\b", timeout_s=180.0)
    if release_apk:
        run_adb("install", "-r", release_apk)
        time.sleep(1.5)

    run_adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    run_adb("shell", "am", "force-stop", PKG)
    time.sleep(1.0)
    run_adb("logcat", "-G", "4M", check=False)
    run_adb("logcat", "-c")

    cold_out = run_adb("shell", "am", "start", "-W", "-n", ACTIVITY)
    cold_am = parse_am_start(cold_out)

    timeline_line = wait_for_log(r"startup_timeline ", timeout_s=120.0)
    log_all = run_adb("logcat", "-d", "-s", "SmsWorkbenchPerf:I")

    read_line = next((l for l in log_all.splitlines() if "startup_read=" in l), "")
    phases_line = next((l for l in log_all.splitlines() if "phases_ms " in l), "")

    tl = extract_kv(timeline_line)
    rd = extract_kv(read_line)
    ph = extract_kv(phases_line)
    mem_kb = read_meminfo_kb()

    # Repeat launch (warm/hot)
    run_adb("shell", "input", "keyevent", "KEYCODE_HOME")
    time.sleep(1.0)
    repeat_out = run_adb("shell", "am", "start", "-W", "-n", ACTIVITY)
    repeat_am = parse_am_start(repeat_out)

    return {
        "count": str(count),
        "am_cold_ms": str(cold_am.get("TotalTime", -1)),
        "first_frame_ms": tl.get("process_to_first_frame_ms", "-"),
        "ff_to_home_ms": tl.get("first_frame_to_home_ms", "-"),
        "process_to_home_ms": tl.get("process_to_home_ms", "-"),
        "store_read_ms": rd.get("startup_read", "-"),
        "inbox_data_ms": rd.get("inbox_data", "-"),
        "phases": (
            f"filter={ph.get('filter', '-')}, totals={ph.get('totals', '-')}, "
            f"analytics={ph.get('analytics', '-')}, balances={ph.get('balances', '-')}, "
            f"payday={ph.get('payday', '-')}, cards={ph.get('cards', '-')}"
        ),
        "pss_mb": f"{mem_kb / 1024.0:.1f}" if mem_kb >= 0 else "-",
        "repeat_ms": str(repeat_am.get("TotalTime", -1)),
    }


def main():
    global ADB_SERIAL
    parser = argparse.ArgumentParser()
    parser.add_argument("--no-install", action="store_true")
    parser.add_argument("--counts", default="1000,10000,100000")
    parser.add_argument("--serial", default=None)
    parser.add_argument("--release-apk", default=None)
    args = parser.parse_args()
    ADB_SERIAL = args.serial

    if not args.no_install and not args.release_apk:
        run_adb("install", "-r", "-d", APK_PATH)

    model = run_adb("shell", "getprop", "ro.product.model").strip()
    sdk = run_adb("shell", "getprop", "ro.build.version.release").strip()
    variant = "sideloadRelease (R8)" if args.release_apk else "sideloadDebug"
    print(f"Device: {model} (Android {sdk}) · Variant: {variant}")

    counts = [int(c.strip()) for c in args.counts.split(",") if c.strip()]
    rows = [benchmark_count(c, args.release_apk) for c in counts]

    print("\n| Messages | `am start -W` Cold (ms) | Process -> First Frame (ms) | First Frame -> Home (ms) | Process -> Home (ms) | `WorkbenchStore.read()` | `InboxData` Total | Peak PSS (MB) | Repeat Launch (ms) |")
    print("|---:|---:|---:|---:|---:|---:|---:|---:|---:|")
    for r in rows:
        print(
            f"| {r['count']} | {r['am_cold_ms']} | {r['first_frame_ms']} | {r['ff_to_home_ms']} | "
            f"{r['process_to_home_ms']} | {r['store_read_ms']} | {r['inbox_data_ms']} | {r['pss_mb']} | {r['repeat_ms']} |"
        )
    print("\nPhases breakdown:")
    for r in rows:
        print(f"- **{r['count']}**: {r['phases']}")


if __name__ == "__main__":
    main()
