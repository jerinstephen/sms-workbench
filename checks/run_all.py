"""Run every standalone Java regression suite and Python check from the repo root."""
import os
from pathlib import Path
import subprocess
import sys


def run(*args):
    subprocess.run(args, check=True)


if __name__ == "__main__":
    os.chdir(Path(__file__).resolve().parents[1])
    out = Path("build/checks")
    out.mkdir(parents=True, exist_ok=True)
    suites = sorted(Path("checks").glob("*Check.java"))
    run("javac", "-encoding", "UTF-8", "-d", str(out), "-sourcepath",
        "app/src/main/java", *(str(p) for p in suites))
    for suite in suites:
        run("java", "-ea", "-cp", str(out), "app.smsworkbench." + suite.stem)
    run(sys.executable, "-m", "unittest", "discover", "-s", "checks", "-p", "check_*.py", "-v")
