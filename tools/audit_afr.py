"""Verify the isolated debug APK on E2TV (5570). Uses FFmpeg test patterns, no network/video account."""
import math
from pathlib import Path
import re
import shutil
import subprocess
import time


ADB = shutil.which("adb") or str(Path.home() / "AppData/Local/Android/Sdk/platform-tools/adb.exe")
APP = "ru.e2tv.audit"


def adb(*args, data=None):
    p = subprocess.run([ADB, "-s", "emulator-5570", *args], input=data, capture_output=True, timeout=30)
    if p.returncode:
        raise RuntimeError(p.stderr.decode(errors="replace") or p.stdout.decode(errors="replace"))
    return p.stdout.decode(errors="replace").strip()


def play(rate, expected):
    # Feed the decoder an ordinary MPEG-TS, without an HLS master or a declared frame rate.
    clip = subprocess.check_output([
        "ffmpeg", "-v", "error", "-f", "lavfi", "-i", f"testsrc2=size=256x144:rate={rate}",
        "-t", "8", "-an", "-c:v", "libx264", "-threads", "2", "-preset", "ultrafast",
        "-pix_fmt", "yuv420p", "-f", "mpegts", "pipe:1"
    ], timeout=30)
    adb("shell", "am", "force-stop", APP)
    adb("exec-in", "run-as", APP, "sh", "-c", "mkdir -p files && cat > files/cadence.ts", data=clip)
    size = adb("shell", "run-as", APP, "stat", "-c", "%s", "files/cadence.ts")
    if int(size) != len(clip):
        raise RuntimeError("Incomplete MPEG-TS fixture")
    adb("shell", "am", "start", "-W", "-n", APP + "/ru.e2tv.MainActivity", "--es", "audit", "afr-local")
    pid = adb("shell", "pidof", APP)
    if not pid:
        raise RuntimeError("Isolated app failed to start")
    for _ in range(35):
        log = adb("logcat", "-d", "--pid=" + pid, "-v", "raw", "-s", "LocalRateAudit:I")
        if "FAIL" in log:
            raise RuntimeError(log)
        match = re.search(r"PASS metadata=([-\d.]+) previous=(\S+) measured=([\d.]+)", log)
        if match:
            print(rate, log, flush=True)
            if float(match[1]) > 0 or not math.isclose(float(match[3]), expected, abs_tol=.001):
                raise RuntimeError("Expected missing metadata and matching PTS result")
            return
        time.sleep(.5)
    raise RuntimeError(f"No decoder result for {rate}")


if __name__ == "__main__":
    if adb("emu", "avd", "name").splitlines()[0] != "E2TV":
        raise RuntimeError("Use the E2TV emulator only")
    if not adb("shell", "pm", "path", APP).startswith("package:"):
        raise RuntimeError("Install :app:assembleDebug -PisolatedAudit first")
    try:
        for rate, expected in [("24", 24), ("60", 60), ("60000/1001", 60000/1001), ("25", 25)]:
            play(rate, expected)
    finally:
        adb("shell", "am", "force-stop", APP)
        adb("shell", "run-as", APP, "rm", "-f", "files/cadence.ts")
