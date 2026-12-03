"""Run every legacy Java fixture and Python audit from any working directory."""
import os
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]


def run(command):
    subprocess.run(command, cwd=ROOT, env={**os.environ, "PYTHONDONTWRITEBYTECODE": "1", "PYTHONPATH": str(ROOT)}, check=True)


def main():
    sources = sorted((ROOT / "checks").glob("*.java"))
    output = ROOT / "build" / "java-checks"
    output.mkdir(parents=True, exist_ok=True)
    run(["javac", "-encoding", "UTF-8", "-d", str(output), "-sourcepath", str(ROOT / "app/src/main/java"), *map(str, sources)])
    for source in sources:
        run(["java", "-ea", "-cp", str(output), "app.smsworkbench." + source.stem])
    run([sys.executable, "-m", "unittest", "discover", "-s", "checks", "-p", "check_*.py"])


if __name__ == "__main__":
    main()
