#!/usr/bin/env python3
"""Install the current stable APK, update it in place to this commit's R8 release build, and use it.

Everything runs on a throwaway emulator. Both APKs carry the same throwaway test key, so the
update keeps the app's data like a real one. The check fails when the app crashes, stops
responding, closes, or does not show a page that the settings file names.
"""
from reliability import baseline, ui_variant, quit_app
import json
import collections
import shlex
import struct
import os
from pathlib import Path
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

CONFIG = json.loads(Path(sys.argv[1]).read_text())
OLD_APK, NEW_APK = sys.argv[2], sys.argv[3]
OUT = Path(sys.argv[4])
OUT.mkdir(parents=True, exist_ok=True)
PACKAGE = CONFIG["package"]


def adb(*args, check=True, binary=False, timeout=120):
    result = subprocess.run(["adb", *args], capture_output=True, timeout=timeout)
    if check and result.returncode:
        raise SystemExit(f"adb {' '.join(args)} failed: {result.stdout[-800:]!r} {result.stderr[-800:]!r}")
    return result.stdout if binary else result.stdout.decode(errors="replace")


def shell(command, check=True, **kw):
    return adb("shell", command, check=check, **kw)


def running():
    return bool(shell(f"pidof {PACKAGE}", check=False).strip())


def assert_healthy(step):
    crashes = adb("logcat", "-b", "crash", "-d", check=False)
    system = adb("logcat", "-b", "system", "-d", check=False)
    if PACKAGE in crashes or f"ANR in {PACKAGE}" in system:
        print(crashes[-6000:])
        raise SystemExit(f"{step}: the app crashed or stopped responding")
    if not running():
        raise SystemExit(f"{step}: the app is not running")
    print(f"ok: {step}")


def screenshot(name):
    (OUT / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p", binary=True))


def nodes():
    for _ in range(4):
        shell("uiautomator dump /sdcard/ui.xml", check=False)
        text = shell("cat /sdcard/ui.xml", check=False)
        try:
            return list(ET.fromstring(text[text.index("<"):]).iter("node"))
        except (ValueError, ET.ParseError):
            time.sleep(2)
    return []


def center(node):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
    return (x1 + x2) // 2, (y1 + y2) // 2


def find(label):
    seen = nodes()
    # On a slow runner the emulator's own launcher may stop responding, and its dialog covers the
    # app. Close it and look again. A freeze of this app still fails: assert_healthy reads the log.
    blocked = next((n for n in seen if (n.get("text") or "").endswith("isn't responding")), None)
    if blocked is not None:
        print(f"note: closing '{blocked.get('text')}'")
        for button in seen:
            if button.get("text") == "Close app":
                shell("input tap {} {}".format(*center(button)))
        time.sleep(3)
        launch()
        return None
    matches = [n for n in seen if label in (n.get("text"), n.get("content-desc"))]
    # The bottom bar and the header can share a word; the last match is the one in the bar.
    return matches[-1] if matches else None


def wait_for(label, scroll=False):
    for attempt in range(8):
        node = find(label)
        if node is not None:
            return node
        if scroll and attempt >= 1:
            shell("input swipe 160 460 160 260 300")
        time.sleep(1.5)
    screenshot("missing")
    seen = sorted({n.get("text") for n in nodes() if n.get("text")})
    raise SystemExit(f"'{label}' is not on the screen. Visible: {seen}")


def wait_for_match(pattern):
    """Real numbers, not only the labels around them."""
    for _ in range(12):
        texts = [n.get("text") or "" for n in nodes()]
        found = [t for t in texts if re.fullmatch(pattern, t)]
        if found:
            print(f"ok: shows {found}")
            return
        time.sleep(3)
    screenshot("missing")
    raise SystemExit(f"nothing on the screen matches {pattern!r}. Visible: {sorted(set(texts))}")


def tap(label):
    shell("input tap {} {}".format(*center(wait_for(label, scroll=True))))
    time.sleep(2)


def launch():
    shell(f"monkey -p {PACKAGE} -c android.intent.category.LAUNCHER 1")
    time.sleep(8)


def install(apk, *flags):
    adb("install", "--no-streaming", *flags, apk, timeout=300)


def assert_vibrates(label):
    """A tap reaches the phone's vibrator, through the shared theme."""
    def seen():
        return shell("dumpsys vibrator_manager", check=False).count(PACKAGE)
    before = seen()
    tap(label)
    if seen() <= before:
        print(shell("dumpsys vibrator_manager", check=False)[:6000])
        raise SystemExit(f"tapping '{label}' did not vibrate")
    print(f"ok: tapping '{label}' vibrates")


def service_running(name):
    return f".{name}" in shell(f"dumpsys activity services {PACKAGE}/.{name}", check=False)


def expect_service(name, wanted, step):
    for _ in range(10):
        if service_running(name) == wanted:
            print(f"ok: {step}")
            return
        time.sleep(1)
    print(shell(f"dumpsys activity services {PACKAGE}", check=False)[:4000])
    print(adb("logcat", "-d", "-t", "200", check=False))
    raise SystemExit(f"{step}: the service is {'not ' if wanted else 'still '}running")


def expect_passive_arne():
    """The real minified app must both produce a passive estimate and load shared JNI."""
    for _ in range(12):
        logs = adb("logcat", "-d", "-s", "NetworkCore-ARNE:D", check=False)
        pacing = adb("logcat", "-d", "-s", "NetSpeed-METER:D", check=False)
        if ("event=passive_backend native_symbol=ready" in logs
                and "event=passive_meter source=android_total_counters estimate=true state=" in logs
                and "PACING_ENGINE rust" in pacing and "TICK_ENGINE rust" in pacing and "DISPLAY_ENGINE rust" in pacing and "GRAPH_ENGINE rust" in pacing):
            print("ok: actual passive ARNE sample, Rust adaptive pacing, native display plan and native graph in minified app")
            return
        time.sleep(1)
    raise SystemExit("minified app did not emit passive ARNE reading/native readiness")


def guard_marker(marker, timeout=30):
    end = time.monotonic()+timeout
    while time.monotonic()<end:
        if marker in adb("logcat", "-d", "-s", "NetSpeed-UPDATE-GUARD:D", "*:S", check=False):
            print("ok: actual production guard " + marker)
            return
        time.sleep(1)
    raise SystemExit("Missing actual production guard " + marker)


def assert_neutral_updater_panel():
    titles={"Check for updates","Checking for updates","You're up to date","New update available",
            "Downloading update","Ready to install","Installation permission needed","Update needs attention"}
    def visible_titles():
        return [n for n in nodes() if n.get("text","") in titles]
    candidates=visible_titles()
    # The Experimental switch may have scrolled the status card out of view.
    # Bring the original card back into the viewport, never accept a global fill.
    for _ in range(3):
        if candidates: break
        frame=adb("exec-out","screencap",binary=True)
        width,height=struct.unpack_from("<II",frame)
        adb("shell","input","swipe",str(width//2),str(height//3),
            str(width//2),str(height*3//4),"300")
        time.sleep(1)
        candidates=visible_titles()
    data=adb("exec-out","screencap",binary=True);w,h=struct.unpack_from("<II",data);raw=data[-w*h*4:]
    for node in candidates:
        a,b,c,d=map(int,re.findall(r"\d+",node.get("bounds","")))
        if not (0<=a<c<=w and 0<=b<d<=h): continue
        count=sum(raw[(y*w+x)*4:(y*w+x)*4+3]==bytes((37,37,37))
                  for y in range(b,d) for x in range(a,c))
        if count >= (c-a)*(d-b)*.20:
            print(f"Actual updater panel neutral #252525: {node.get('text')} {count} pixels")
            return
    raise SystemExit("Actual dark updater status panel is not the neutral host raised surface")


def system_palettes():
    original = shell("settings get secure theme_customization_overlay_packages").strip()
    tap("Settings")
    wait_for("Network refresh")
    def platform(role,mode):
        value=shell(f"cmd overlay lookup android android:color/system_{role}_{mode}").strip()
        match=re.fullmatch(r"(?:@[0-9]{1,10} -> )?(?:#|0x)([0-9a-fA-F]{6}|[0-9a-fA-F]{8})",value)
        if not match: raise SystemExit(f"Unresolved Android palette role {role}: {value}")
        rgb=match.group(1)
        if len(rgb)==8 and rgb[:2].lower()!="ff": raise SystemExit(f"Nonopaque Android role {value}")
        return tuple(bytes.fromhex(rgb[-6:]))
    def capture(mode, seed, previous, name):
        payload=json.dumps({"android.theme.customization.system_palette":seed,"android.theme.customization.theme_style":"TONAL_SPOT"})
        shell("settings put secure theme_customization_overlay_packages "+shlex.quote(payload))
        time.sleep(5)
        end=time.monotonic()+45
        while time.monotonic()<end:
            primary,selected=platform("primary",mode),platform("secondary_container",mode)
            if previous is None or (primary!=previous[0] and selected!=previous[1]):
                data=adb("exec-out","screencap",binary=True)
                w,h=struct.unpack_from("<II",data);raw=data[-w*h*4:]
                colors=collections.Counter(zip(raw[0::4],raw[1::4],raw[2::4]))
                if colors[primary]>=20 and colors[selected]>=50 and (mode!="dark" or colors[(16,16,16)]>=w*h*.02):
                    screenshot(name)
                    print(f"Actual signed NetSpeed {mode} primary={primary} selected={selected}")
                    return primary,selected
            time.sleep(1)
        raise SystemExit(f"Actual NetSpeed UI did not adapt to {mode} seed {seed}")
    try:
        shell("cmd uimode night yes")
        a=capture("dark","006E3C",None,"system-dark-a")
        capture("dark","B3261E",a,"system-dark-b")
        shell("cmd uimode night no")
        b=capture("light","B3261E",None,"system-light-b")
        capture("light","006E3C",b,"system-light-a")
        wait_for("Network refresh")
        tap("Home")
        wait_for("Download")
    finally:
        if original=="null": shell("settings delete secure theme_customization_overlay_packages")
        else: shell("settings put secure theme_customization_overlay_packages "+shlex.quote(original))
        shell("cmd uimode night no")
        time.sleep(2)


def check_tile(tile):
    """Off and on from Quick Settings, also when Android has ended the app in between."""
    def click():
        shell("cmd statusbar expand-settings")
        time.sleep(2)
        shell(f"cmd statusbar click-tile {tile['component']}")
        time.sleep(2)
        screenshot("80-tile")
        shell("cmd statusbar collapse")
        time.sleep(1)
    shell("input keyevent HOME")
    shell(f"cmd statusbar add-tile {tile['component']}")
    time.sleep(3)
    expect_service(tile["service"], True, "running before the tile is used")
    click()
    expect_service(tile["service"], False, "the tile turns it off")
    guard_marker("END foreground-service active=0 idle=true")
    shell(f"am kill {PACKAGE}")
    time.sleep(3)
    click()
    expect_service(tile["service"], True, "the tile turns it on again")
    guard_marker("BEGIN service-start")
    guard_marker("BEGIN foreground-service")
    guard_marker("END service-start pending=0")
    time.sleep(3)
    expect_service(tile["service"], True, "it stays on")
    assert_healthy("tile")


subprocess.check_call([sys.executable, ".github/scripts/test_reliability.py"])
adb("wait-for-device")
shell("settings put global window_animation_scale 0; settings put global transition_animation_scale 0")
adb("logcat", "-c", check=False)

if OLD_APK != "-":
    install(OLD_APK)
    for command in CONFIG.get("setup", []):
        shell(command, check=False)
    launch()
    assert_healthy("current stable starts")
    screenshot("00-stable")
    baseline(PACKAGE, PACKAGE + "/.MainActivity", OUT / "stable")
    install(NEW_APK, "-r")
else:
    install(NEW_APK)
for command in CONFIG.get("setup", []):
    shell(command, check=False)

adb("logcat", "-c", check=False)
launch()
assert_healthy("release build starts after the update")
screenshot("01-start")
baseline(PACKAGE, PACKAGE + "/.MainActivity", OUT)

if "touch" in CONFIG:
    assert_vibrates(CONFIG["touch"])
if "tile" in CONFIG:
    check_tile(CONFIG["tile"])
    launch()

for number, path in enumerate(CONFIG["pages"], start=2):
    for label in path["tap"]:
        tap(label)
    for label in path.get("expect", []):
        wait_for(label, scroll=True)
    if "someMatch" in path:
        wait_for_match(path["someMatch"])
    if path["name"] == "Home":
        expect_passive_arne()
    if path["name"] == "Updates":
        def experimental_switch():
            for node in nodes():
                if node.get("package") != PACKAGE or node.get("checkable") != "true":
                    continue
                if any("Experimental updates" in (child.get("text") or child.get("content-desc") or "")
                       for child in node.iter("node")):
                    return node
            return None

        wait_for("Experimental updates", scroll=True)
        switch = experimental_switch()
        if switch is None:
            screenshot("updater-missing-switch")
            raise SystemExit("Experimental updates has no accessible switch")
        previous_checked = switch.get("checked")
        if previous_checked not in ("false", "true"):
            raise SystemExit("Experimental update switch has no readable state")
        shell("input tap {} {}".format(*center(switch)))
        time.sleep(2)
        actual = experimental_switch()
        if actual is None or actual.get("checked") == previous_checked:
            screenshot("updater-toggle-failed")
            raise SystemExit("Experimental update switch did not change")
        # The installed stable's default is false. Should this test ever inherit
        # true, re-enable it to exercise the real list endpoint.
        if actual.get("checked") == "false":
            shell("input tap {} {}".format(*center(actual)))
            time.sleep(2)
            actual = experimental_switch()
            if actual is None or actual.get("checked") != "true":
                screenshot("updater-toggle-failed")
                raise SystemExit("Experimental update switch did not enable")

        screenshot("updater-enabled")
        for _ in range(30):
            if "Rust metadata array scan active" in adb("logcat", "-d", "-s", "N2K02Updater:I", check=False):
                print("ok: shared updater Rust metadata array scanner active in signed app")
                break
            # Only a positively observed upstream rate limit is separated from
            # native packaging failures (the signed Meter check also directly
            # exercises object/array/malformed JNI). Never accept parser errors,
            # generic missing logs, an unresponsive switch or guessed network issues.
            visible = [n.get("text", "") for n in nodes()]
            if any("GitHub is limiting update checks from this network (HTTP " in label for label in visible):
                screenshot("updater-rate-limited")
                print("note: GitHub explicitly rate-limited the signed app's real update check; separate native probe required")
                break
            time.sleep(3)
        else:
            screenshot("updater-marker-missing")
            print("Updater page labels:", [n.get("text", "") for n in nodes() if n.get("text")])
            print(adb("logcat", "-d", "-s", "N2K02Updater:I", check=False)[-4000:])
            raise SystemExit("signed app manual experimental update check did not emit the Rust metadata scanner marker")
        actual = experimental_switch()
        if actual is None:
            raise SystemExit("Experimental update switch disappeared")
        if actual.get("checked") != previous_checked:
            shell("input tap {} {}".format(*center(actual)))
            time.sleep(2)
        restored = experimental_switch()
        if restored is None or restored.get("checked") != previous_checked:
            screenshot("updater-restore-failed")
            raise SystemExit("Experimental update switch did not restore its original state")
        shell("cmd uimode night yes")
        time.sleep(4)
        wait_for("Experimental updates", scroll=True)
        screenshot("updater-dark")
        assert_neutral_updater_panel()
        shell("cmd uimode night no")
        time.sleep(4)

    screenshot(f"{number:02d}-{re.sub('[^a-z0-9]+', '-', path['name'].lower())}")
    assert_healthy(path["name"])
    for _ in range(path.get("back", 0)):
        shell("input keyevent BACK")
        time.sleep(1.5)

tap("Settings")
wait_for("Network")
wait_for("Network refresh")
ui_variant(PACKAGE, OUT, "Quit", additional_labels=("Network refresh", "Overlay position"),
    screenshot_name="settings-grouped-dark-large-font")

# Settings and its subpages have already been exercised. Revisit the real Home
# graph/rate dashboard to verify rather than only photograph the Settings page.
tap("Home")
wait_for("Download")
wait_for("Upload")
wait_for("Recent peak", scroll=True)
shell("settings put system accelerometer_rotation 0; settings put system user_rotation 1")
time.sleep(5)
assert_healthy("rotation")
screenshot("90-landscape")
shell("settings put system user_rotation 0")
shell("cmd uimode night yes")
time.sleep(4)
assert_healthy("dark theme")
screenshot("91-dark")
shell("input keyevent HOME")
time.sleep(2)
launch()
assert_healthy("return to the app")
ui_variant(PACKAGE, OUT, "Quit", additional_labels=("Download", "Upload"))
system_palettes()
quit_app(PACKAGE, OUT, services=("SpeedService",), jobs=("PowerRecoveryJobService",))
print("Release smoke test passed")
