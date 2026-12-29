"""Verify the isolated debug APK on E2TV (5570). Uses FFmpeg test patterns, no network/video account."""
import math
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import time


ADB = shutil.which("adb") or str(Path.home() / "AppData/Local/Android/Sdk/platform-tools/adb.exe")
APP = "ru.e2tv.audit"


def adb(*args):
    p = subprocess.run([ADB, "-s", "emulator-5570", *args], capture_output=True, timeout=30)
    if p.returncode:
        raise RuntimeError(p.stderr.decode(errors="replace") or p.stdout.decode(errors="replace"))
    return p.stdout.decode(errors="replace").strip()


def fixture(name, data):
    # On Windows adb's stdin may truncate binary packets. Use the sync protocol.
    dest = f"/sdcard/Android/data/{APP}/files/{name}"
    with tempfile.TemporaryDirectory() as tmp:
        local = Path(tmp) / name
        local.write_bytes(data)
        adb("push", str(local), dest)
    try:
        adb("shell", "run-as", APP, "mkdir", "-p", "files")
        adb("shell", "run-as", APP, "cp", dest, "files/" + name)
        size = int(adb("shell", "run-as", APP, "stat", "-c", "%s", "files/" + name))
        if size != len(data):
            raise RuntimeError(f"Incomplete {name} fixture ({size} of {len(data)} bytes)")
    finally:
        adb("shell", "rm", "-f", dest)


def play(rate, expected):
    # Feed the decoder an ordinary MPEG-TS, without an HLS master or a declared frame rate.
    clip = subprocess.check_output([
        "ffmpeg", "-v", "error", "-f", "lavfi", "-i", f"testsrc2=size=256x144:rate={rate}",
        "-t", "8", "-an", "-c:v", "libx264", "-threads", "2", "-preset", "ultrafast",
        "-pix_fmt", "yuv420p", "-f", "mpegts", "pipe:1"
    ], timeout=30)
    adb("shell", "am", "force-stop", APP)
    fixture("cadence.ts", clip)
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
            # This AVD has a single 60 Hz mode. Check actual readback, not just a request.
            if expected >= 59:
                status = adb("logcat", "-d", "--pid=" + pid, "-v", "raw", "-s", "E2TV:I")
                if "AFR Android CONFIRMED:" not in status:
                    raise RuntimeError("Android did not confirm the matching mode")
            return
        time.sleep(.5)
    raise RuntimeError(f"No decoder result for {rate}")


def motion():
    # One seekable recording and the same content as an open-ended HLS archive.
    with tempfile.TemporaryDirectory() as tmp:
        mp4 = Path(tmp) / "motion.mp4"
        subprocess.run(["ffmpeg", "-v", "error", "-f", "lavfi", "-i", "testsrc2=size=256x144:rate=25",
                        "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo", "-t", "30",
                        "-c:v", "libx264", "-threads", "2", "-preset", "ultrafast", "-g", "25",
                        "-c:a", "aac", "-movflags", "+faststart", str(mp4)], check=True, timeout=30)
        ts = subprocess.check_output(["ffmpeg", "-v", "error", "-i", str(mp4), "-c", "copy",
                                      "-f", "mpegts", "pipe:1"], timeout=30)
        playlist = b"#EXTM3U\n#EXT-X-TARGETDURATION:30\n#EXT-X-MEDIA-SEQUENCE:0\n#EXTINF:30,\nmotion.ts\n"
        for name, blob in [("motion.mp4", mp4.read_bytes()), ("motion.ts", ts), ("motion.m3u8", playlist)]:
            fixture(name, blob)
    adb("shell", "am", "start", "-W", "-n", APP + "/ru.e2tv.MainActivity", "--es", "audit", "afr-motion")
    pid = adb("shell", "pidof", APP)
    for _ in range(160):
        log = adb("logcat", "-d", "--pid=" + pid, "-v", "raw", "-s", "MotionAudit:I")
        if "FAIL" in log:
            raise RuntimeError(log)
        if "PASS" in log:
            diagnostics = adb("logcat", "-d", "--pid=" + pid, "-v", "raw", "-s", "E2TV:I")
            for expected in ["AudioTrack=", "туннель после выбора: запрос=true, дорожки Media3=", "AFR Android:"]:
                if expected not in diagnostics:
                    raise RuntimeError(f"No playback diagnostic for {expected}")
            print(log, flush=True)
            return
        time.sleep(.5)
    raise RuntimeError("No motion test result")


if __name__ == "__main__":
    if adb("emu", "avd", "name").splitlines()[0] != "E2TV":
        raise RuntimeError("Use the E2TV emulator only")
    if not adb("shell", "pm", "path", APP).startswith("package:"):
        raise RuntimeError("Install :app:assembleDebug -PisolatedAudit first")
    try:
        for rate, expected in [("24", 24), ("60", 60), ("60000/1001", 60000/1001), ("25", 25)]:
            play(rate, expected)
        adb("shell", "am", "force-stop", APP)
        motion()
    finally:
        adb("shell", "am", "force-stop", APP)
        adb("shell", "run-as", APP, "rm", "-f", "files/cadence.ts",
            "files/motion.mp4", "files/motion.ts", "files/motion.m3u8")
