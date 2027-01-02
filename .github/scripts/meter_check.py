#!/usr/bin/env python3
"""Look at real screen pixels to prove that the speed meter stays visible, passes touches and resumes after screen off.

meter_check.py NEW_APK PROBE_APK OUT_DIR OLD_APK...

The newest old version goes through every way in and out of full screen first. That is only
reported, to show what the new version changes. Every old version is then updated in place to the
new one, which must show its meter without being opened and pass the same steps.
Throwaway emulator only.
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
    deadline = time.monotonic() + 12
    while time.monotonic() < deadline:
        states = re.findall(r"STATUS_HIDDEN (true|false)", adb("logcat", "-d", "-s", "NetSpeedProbe:I", "*:S").decode(errors="replace"))
        if states and states[-1] == str(full).lower():
            return
        time.sleep(0.5)
    fail(f"probe failed to enter requested system bar state full={full}")


def rotate_to(rotation):
    """The requested orientation must actually reach the screen before testing pixels."""
    assert rotation in (0, 1), "fixture supports portrait and landscape"
    # Direct WindowManager lock changes the display rather than just its Settings
    # preference. The test-only activity requests the same orientation.
    # Do not reissue the fullscreen request: rotation must preserve it.
    shell(f"am start -W -n {PROBE} --ei rotation {rotation}")
    shell(f"wm user-rotation lock {rotation}")
    deadline = time.monotonic() + 30
    good = 0
    while time.monotonic() < deadline:
        width, height, _ = screen()
        matches = width > height if rotation == 1 else height > width
        good = good + 1 if matches else 0
        if good == 2:
            print(f"ok: actual rotation {rotation}: {width}x{height}", flush=True)
            picture(f"rotation-{rotation}")
            return width, height
        time.sleep(0.7)
    print("rotation policy:", shell("wm user-rotation", check=False),
          shell("wm fixed-to-user-rotation", check=False),
          shell("wm get-ignore-orientation-request", check=False))
    print(shell("dumpsys window displays", check=False)[-3500:])
    fail(f"probe did not reach requested rotation {rotation}")


def rotated_band(rotation):
    width, height = rotate_to(rotation)
    band = find_band()
    if not (0 <= band[0] < band[2] <= width and 0 <= band[1] < band[3] <= height):
        fail(f"meter frame is outside actual rotated display {width}x{height}: {band}")
    return band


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


def window_state():
    """What Android knows about the meter's window."""
    for block in re.split(r"\n\s*Window #\d+ ", shell("dumpsys window windows")):
        if re.match(r"Window\{\w+ u0 " + re.escape(PACKAGE) + r"\}", block):
            return " ".join(re.findall(
                r"(?:mViewVisibility|mHasSurface|isVisible|isOnScreen|mPolicyVisibility\w*|mForceHide\w*|mHidden\w*|frame)=\S+",
                block))
    return "no window"


report_only = False
problems = []


def expect(step, band, wanted, seconds=12):
    if drawn(band, wanted, seconds):
        print(f"ok: {step}", flush=True)
    elif report_only:
        problems.append(step)
        inks = [look(band)[1] for _ in range(8)]
        print(f"note: NOT ok: {step}; other pixels over time {inks}; {window_state()}", flush=True)
        picture("old-" + re.sub("[^a-z0-9]+", "-", step.lower()))
    else:
        fail(step)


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


PIN = "1234"


def lock_and_unlock():
    """The real lock screen with a PIN, as on a phone in use."""
    shell("input keyevent SLEEP")
    time.sleep(4)
    shell("input keyevent WAKEUP")
    time.sleep(2)
    shell("wm dismiss-keyguard")
    time.sleep(2)
    shell(f"input text {PIN}")
    shell("input keyevent ENTER")
    time.sleep(3)


def tap_through(band, label):
    """A real touch at the visible overlay's center must reach the separate UID."""
    if report_only:
        return
    opacity = re.findall(r"OVERLAY_TOUCH_OPACITY alpha=([0-9.]+) limit=([0-9.]+)", adb("logcat", "-d", "-s", "NetSpeed-METER:D", "*:S").decode(errors="replace"))
    if not opacity:
        fail("missing actual overlay opacity validation")
    alpha, limit = map(float, opacity[-1])
    if not (0 < alpha <= limit <= 1):
        fail(f"invalid overlay opacity {alpha} / {limit}")
    print(f"Actual attached overlay opacity {alpha} <= platform limit {limit}")
    picture(label + "-before-touch")
    before = look(band)[0]
    if before is None or not (close(before, GREEN) or close(before, BLUE)):
        fail("touch fixture is not actually visible")
    def touches():
        matches = re.findall(r"TOUCH count=(\d+)", adb("logcat", "-d", "-s", "NetSpeedProbe:I", "*:S").decode(errors="replace"))
        return int(matches[-1]) if matches else 0
    # ProbeActivity preserves its counter across configuration changes.
    count = touches()
    shell(f"input tap {(band[0] + band[2]) // 2} {(band[1] + band[3]) // 2}")
    time.sleep(1)
    target = BLUE if close(before, GREEN) else GREEN
    after, ink = look(band)
    if after is None or not close(after, target) or ink < 40 or touches() != count + 1:
        fail(f"{label}: tap failed to pass through visible meter; counter {count}->{touches()}, ink={ink}")
    picture(label + "-after-touch")
    print(f"ok: {label}: actual app UID received touch with meter still visible ({count}->{touches()})")


def use_everything(band):
    probe(full=False)
    expect("shows over a normal app", band, True)
    for number in (1, 2, 3):
        probe(full=True)
        band = find_band()
        expect(f"round {number}: visible in full screen", band, True)
        if number == 1:
            tap_through(band, "portrait-fullscreen")
        probe(full=False)
        band = find_band()
        expect(f"round {number}: back after full screen", band, True)

    probe(full=True)
    expect("visible before going Home", band, True)
    shell("input keyevent HOME")
    time.sleep(2)
    probe(full=False)
    expect("back after leaving full screen with Home", band, True)

    probe(full=True)
    expect("visible before rotation", band, True)
    landscape = rotated_band(1)
    expect("visible while a full-screen video is sideways", landscape, True)
    tap_through(landscape, "landscape-fullscreen")
    band = rotated_band(0)
    expect("visible after a full-screen video was turned sideways", band, True)
    probe(full=False)
    expect("back after a full-screen video was turned sideways", band, True)

    def screen_markers():
        return re.findall(r"SCREEN_(OFF|ON) samples=(\d+)", adb("logcat", "-d", "-s", "NetSpeed-METER:D", "*:S").decode(errors="replace"))

    markers_before = len(screen_markers()) if not report_only else 0
    shell("input keyevent SLEEP")
    time.sleep(4)
    dark = screen_markers()[markers_before:] if not report_only else []
    shell("input keyevent WAKEUP; wm dismiss-keyguard")
    probe(full=False)
    if not report_only:
        woke = screen_markers()[markers_before:]
        assert dark and dark[-1][0] == "OFF", f"Missing screen-off sample marker: {dark}"
        assert woke and woke[-1] == ("ON", dark[-1][1]), f"Measurement advanced while dark: {dark}, {woke}"
        print(f"Meter callbacks while screen off: 0 (samples={dark[-1][1]})")
    expect("back after the screen was off", band, True)

    probe(full=True)
    shell("input keyevent SLEEP")
    time.sleep(4)
    shell("input keyevent WAKEUP; wm dismiss-keyguard")
    time.sleep(2)
    expect("visible in full screen after the screen was off", band, True)
    probe(full=False)
    expect("back after full screen and screen off", band, True)

    shell(f"locksettings set-disabled false; locksettings set-pin {PIN}")
    lock_and_unlock()
    probe(full=False)
    expect("back after the lock screen", band, True)
    probe(full=True)
    lock_and_unlock()
    expect("visible in full screen after the lock screen", band, True)
    probe(full=False)
    expect("back after full screen and the lock screen", band, True)
    probe(full=True)
    lock_and_unlock()
    shell("input keyevent HOME")
    time.sleep(1)
    probe(full=False)
    expect("back after full screen, the lock screen and Home", band, True)
    shell(f"locksettings clear --old {PIN}; locksettings set-disabled true")

    probe(full=True)
    pid = shell(f"pidof {PACKAGE}").strip()
    shell(f"kill -9 {pid}")
    time.sleep(8)
    probe(full=False)
    expect("back after Android ended the app in full screen", band, True, 40)
    if shell(f"pidof {PACKAGE}", check=False).strip() in ("", pid):
        fail("the app was not restarted")
    no_crash()


subprocess.check_call([sys.executable, str(Path(__file__).with_name("test_meter_fixture.py"))])
adb("wait-for-device")
print("Android", shell("getprop ro.build.version.release").strip(), "API", shell("getprop ro.build.version.sdk").strip())
adb("root", check=False)
time.sleep(3)
adb("wait-for-device")
shell("settings put secure immersive_mode_confirmations confirmed; settings put system accelerometer_rotation 0; "
      "settings put system user_rotation 0; settings put system screen_off_timeout 1800000; "
      "locksettings set-disabled true", check=False)
# This is a disposable emulator. Ensure its display honors the rotation lock
# instead of a platform/device posture default. The app's request agrees with it.
shell("wm set-ignore-orientation-request false")
shell("wm fixed-to-user-rotation enabled")
shell("wm user-rotation lock 0")
adb("install", "--no-streaming", "-r", PROBE_APK)
adb("logcat", "-b", "all", "-c", check=False)

for number, apk in enumerate(sorted(OLD, reverse=True)):
    name = Path(apk).stem
    adb("uninstall", PACKAGE, check=False)
    adb("install", "--no-streaming", apk)
    allow()
    open_app()
    probe(full=False)
    if number == 0:
        print(f"note: {name}, reported only")
        report_only = True
        use_everything(find_band())
        report_only = False
        print(f"note: {name} has {len(problems)} problems: {problems}")
    adb("install", "--no-streaming", "-r", NEW)
    time.sleep(3)
    probe(full=False)
    expect(f"updating {name} brings the meter back by itself", find_band(), True, 25)

if not OLD:
    adb("install", "--no-streaming", NEW)
    allow()
    open_app()
    probe(full=False)
print("note: the new version, every step has to pass")
use_everything(find_band())
picture("end")
# The existing probe is a separate throwaway-signed APK. Verify both kernels
# against the minified target, including the long screen-off model with synthetic
# durations rather than changing the emulator clock or waiting for a real stretch.
native_results = shell("am instrument -w -r dev.n2k02.probe/.NativeProbe")
print(native_results)
if ("NATIVE_METER_ASSERTIONS_PASSED" not in native_results or "MANUAL_UPDATER_ASSERTIONS_PASSED" not in native_results
        or "INSTRUMENTATION_CODE: -1" not in native_results):
    fail("minified native meter probe failed")
print("Meter check passed")
