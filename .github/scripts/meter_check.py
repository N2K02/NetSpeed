#!/usr/bin/env python3
"""Look at real screen pixels to prove that the speed meter shows, hides and comes back.

meter_check.py NEW_APK PROBE_APK OUT_DIR OLD_APK...

Every old version is opened, taken through full screen (reported only, since old versions are what
they are) and updated in place to the new one, which must show its meter without being opened.
Then the new version has to pass every way in and out of full screen. Throwaway emulator only.
"""
from collections import Counter
from pathlib import Path
import re
import struct
import subprocess
import sys
import time

PACKAGE = "com.netspeed.app"
PROBE = "dev.n2k02.probe/.ProbeActivity"
GREEN, BLUE = (0, 170, 0), (0, 0, 170)
NEW, PROBE_APK, OUT, OLD = sys.argv[1], sys.argv[2], Path(sys.argv[3]), sys.argv[4:]
OUT.mkdir(parents=True, exist_ok=True)


def adb(*args, check=True, timeout=180):
    result = subprocess.run(["adb", *args], capture_output=True, timeout=timeout)
    if check and result.returncode:
        raise SystemExit(f"adb {' '.join(args)} failed: {result.stdout[-800:]!r} {result.stderr[-800:]!r}")
    return result.stdout


def shell(command, check=True):
    return adb("shell", command, check=check).decode(errors="replace")


def screen():
    data = adb("exec-out", "screencap")
    width, height = struct.unpack_from("<II", data)
    return width, height, data[len(data) - width * height * 4:]


def close(a, b):
    return all(abs(x - y) <= 12 for x, y in zip(a, b))


def meter_frame():
    """Where Android placed the meter's window: left, top, right, bottom."""
    dump = shell("dumpsys window windows")
    for block in re.split(r"\n\s*Window #\d+ ", dump):
        if re.match(r"Window\{\w+ u0 " + re.escape(PACKAGE) + r"\}", block):
            found = re.search(r"[ m][fF]rame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", block)
            if found:
                return tuple(map(int, found.groups()))
    return None


def look(band):
    """Background color under the meter and how many pixels differ from it."""
    width, height, pixels = screen()
    left, top, right, bottom = band
    seen = Counter()
    for y in range(max(0, top + 2), min(height, bottom - 1)):
        row = pixels[(y * width + max(0, left)) * 4:(y * width + min(width, right)) * 4]
        seen.update(zip(row[0::4], row[1::4], row[2::4]))
    if not seen:
        return None, 0
    color = seen.most_common(1)[0][0]
    return color, sum(n for c, n in seen.items() if not close(c, color))


def drawn(band, wanted, seconds=12):
    """True once the screen under the meter is as wanted, twice in a row."""
    good, last = 0, None
    end = time.time() + seconds
    while time.time() < end:
        color, ink = last = look(band)
        on_probe = color is not None and (close(color, GREEN) or close(color, BLUE))
        good = good + 1 if on_probe and (ink >= 40) == wanted else 0
        if good == 2:
            return True
        time.sleep(0.7)
    print(f"   last look at {band}: background {last[0]}, {last[1]} other pixels")
    return False


def probe(full):
    shell(f"am start -n {PROBE} --ez full {'true' if full else 'false'}")
    time.sleep(2)


def picture(name):
    (OUT / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p"))


def fail(step):
    picture("failed")
    print(shell("dumpsys window windows", check=False)[:200])
    for block in re.split(r"\n\s*Window #\d+ ", shell("dumpsys window windows", check=False)):
        if PACKAGE in block[:120] or "StatusBar" in block[:120]:
            print(block[:2500])
    print(shell(f"dumpsys activity services {PACKAGE}", check=False)[:2500])
    print(adb("logcat", "-d", "-t", "250", check=False).decode(errors="replace"))
    raise SystemExit(f"FAILED: {step}")


def expect(step, band, wanted, seconds=12):
    if not drawn(band, wanted, seconds):
        fail(step)
    print(f"ok: {step}", flush=True)


def find_band():
    for _ in range(12):
        frame = meter_frame()
        if frame and frame[2] > frame[0] and frame[3] > frame[1]:
            return frame
        time.sleep(1)
    fail("the meter has no window")


def allow():
    shell(f"appops set {PACKAGE} SYSTEM_ALERT_WINDOW allow")


def open_app():
    shell(f"monkey -p {PACKAGE} -c android.intent.category.LAUNCHER 1")
    time.sleep(6)
    shell("input keyevent HOME")
    time.sleep(1)


def no_crash():
    if PACKAGE in adb("logcat", "-b", "crash", "-d", check=False).decode(errors="replace"):
        fail("NetSpeed crashed")


adb("wait-for-device")
print("Android", shell("getprop ro.build.version.release").strip(), "API", shell("getprop ro.build.version.sdk").strip())
shell("settings put secure immersive_mode_confirmations confirmed; settings put system accelerometer_rotation 0; "
      "settings put system user_rotation 0; svc power stayon false; settings put system screen_off_timeout 1800000; "
      "locksettings set-disabled true", check=False)
adb("install", "--no-streaming", "-r", PROBE_APK)
adb("logcat", "-b", "all", "-c", check=False)

for apk in OLD:
    name = Path(apk).stem
    adb("uninstall", PACKAGE, check=False)
    adb("install", "--no-streaming", apk)
    allow()
    open_app()
    probe(full=False)
    band = find_band()
    before = drawn(band, True)
    probe(full=True)
    hidden = drawn(band, False)
    probe(full=False)
    after = drawn(band, True)
    print(f"note: {name}: shows {before}, hides in full screen {hidden}, comes back {after}", flush=True)
    picture(f"{name}-after-full-screen")
    adb("install", "--no-streaming", "-r", NEW)
    time.sleep(3)
    probe(full=False)
    expect(f"updating {name} brings the meter back by itself", find_band(), True, 25)

if not OLD:
    adb("install", "--no-streaming", NEW)
    allow()
    open_app()
    probe(full=False)
band = find_band()
expect("the meter shows over a normal app", band, True)
picture("normal")

for round_number in (1, 2, 3):
    probe(full=True)
    expect(f"round {round_number}: hidden in full screen", band, False)
    if round_number == 1:
        picture("full-screen")
        shell(f"input tap {(band[0] + band[2]) // 2} {(band[1] + band[3]) // 2}")
        time.sleep(1)
        if not close(look(band)[0] or GREEN, BLUE):
            fail("a tap where the hidden meter is reaches the full-screen app")
        print("ok: a tap where the hidden meter is reaches the full-screen app")
    probe(full=False)
    expect(f"round {round_number}: back after full screen", band, True)

probe(full=True)
expect("hidden before going Home", band, False)
shell("input keyevent HOME")
time.sleep(2)
probe(full=False)
expect("back after leaving full screen with Home", band, True)

probe(full=True)
expect("hidden before the screen turns off", band, False)
shell("input keyevent SLEEP")
time.sleep(4)
shell("input keyevent WAKEUP; wm dismiss-keyguard")
time.sleep(2)
expect("still hidden in full screen after the screen was off", band, False)
probe(full=False)
expect("back after full screen and screen off", band, True)

shell("input keyevent SLEEP")
time.sleep(4)
shell("input keyevent WAKEUP; wm dismiss-keyguard")
probe(full=False)
expect("back after the screen was off", band, True)

probe(full=True)
shell("settings put system user_rotation 1")
time.sleep(3)
shell("settings put system user_rotation 0")
time.sleep(3)
probe(full=False)
expect("back after a full-screen video was turned sideways", band, True, 20)
no_crash()

pid = shell(f"pidof {PACKAGE}").strip()
adb("root", check=False)
time.sleep(3)
adb("wait-for-device")
shell(f"kill -9 {pid}")
time.sleep(2)
expect("back after Android ended the app", band, True, 60)
if shell(f"pidof {PACKAGE}").strip() == pid:
    fail("the app was not restarted")
no_crash()
print("Meter check passed")
