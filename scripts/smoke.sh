#!/usr/bin/env bash
# Behaviour check for the custom home screen, run against the real Fire TV over adb.
# This is the "still works" baseline for refactoring: run it before and after every change.
#   scripts/smoke.sh            home screen checks (expects the launcher installed; scripts/launcher.sh first if needed)
#   scripts/smoke.sh games      open and start every game from the Games screen, check nothing crashes
#   scripts/smoke.sh all        both
#
# Home is injected into the remote's own input device (sendevent), so it takes the same path as a real
# press, including the helper's /dev/input watcher. The home screen's cursor/section comes from the
# app's adb-only STATE broadcast (uiautomator is unreliable here: Alexa's invisible overlay windows
# make it return "null root node").
# Not covered: controller buttons (adb key events skip the accessibility filter).
source "$(dirname "$0")/env.sh"
exec python3 -I - "$@" <<'PY'
import re, subprocess, sys, time

def sh(cmd):
    return subprocess.run(["adb", "shell", cmd], capture_output=True, text=True).stdout

def key(*names, wait=1.2):
    for n in names:
        sh(f"input keyevent {n}")
        time.sleep(0.35)
    time.sleep(wait)

def remote_device():
    dev = re.search(r'add device \d+: (\S+)\s+name:\s+"Amazon Fire TV Remote"', sh("getevent -p"))
    return dev.group(1) if dev else None

def wait_for_remote():
    """The remote's input device only exists while it's awake (Bluetooth). A synthetic HOME key can't stand in:
    the helper watches the device, so the Home checks would fail for the wrong reason."""
    if remote_device():
        return
    print("Remote is asleep: press any button on the Fire TV remote to wake it (waiting up to 2 min)...", flush=True)
    for _ in range(240):
        if remote_device():
            time.sleep(2); return
        time.sleep(0.5)
    print("Remote never connected; can't test the Home button."); sys.exit(2)

def remote_home():
    """Press Home the way the physical remote does (sendevent into its input device)."""
    d = remote_device()
    if not d:
        wait_for_remote(); d = remote_device()
    sh(f"sendevent {d} 1 172 1; sendevent {d} 0 0 0; sleep 0.1; sendevent {d} 1 172 0; sendevent {d} 0 0 0")

def resumed():
    # the global "ResumedActivity:" line (per-stack mResumedActivity lines include background stacks)
    m = re.search(r"^\s*ResumedActivity: ActivityRecord\{\S+ \S+ (\S+)", sh("dumpsys activity activities"), re.M)
    return m.group(1) if m else "?"

def wait_resumed(pred, timeout):
    t0 = time.time()
    while time.time() - t0 < timeout:
        a = resumed()
        if pred(a):
            return a, time.time() - t0
        time.sleep(0.25)
    return resumed(), None

def state():
    out = sh("am broadcast -a com.firestick.home.STATE -n com.firestick.home/.AdbControlReceiver")
    m = re.search(r'data="([^"]*)"', out)
    return dict(kv.split("=", 1) for kv in m.group(1).split()) if m and "=" in m.group(1) else {}

HOME = "com.firestick.home/.MainActivity"

def wait_focus(tag, timeout=4.0):
    """Wait until our home screen is in front with the cursor on [tag]."""
    t0 = time.time()
    while time.time() - t0 < timeout:
        if resumed() == HOME and state().get("focus") == tag: return True
        time.sleep(0.3)
    return False
results = []
def check(name, ok, detail=""):
    results.append(bool(ok))
    print(("PASS " if ok else "FAIL ") + name + (f"  ({detail})" if detail else ""))

def expect(name, **want):
    s = state()
    check(name, all(s.get(k) == v for k, v in want.items()), " ".join(f"{k}={s.get(k)}" for k in want))
    return s

def home_checks():
    helper = sh("pidof fshome_daemon").strip()
    print(f"helper (instant Home): {'running pid ' + helper if helper else 'NOT running'}")

    # 1. Home screen opens on the slideshow with the cursor on Home.
    sh(f"am start -n {HOME} >/dev/null"); remote_home(); time.sleep(2.5)
    check("home screen in front", resumed() == HOME, resumed())
    s = expect("cursor starts on Home, slideshow showing", focus="bar:home", section="slideshow")

    # 2. Pinned apps in the bar, apps in the grid.
    check("4 pinned apps in the bar", s.get("pinned") == "4", s.get("pinned"))
    check("All apps lists the apps", int(s.get("apps", 0)) >= 12, s.get("apps"))

    # 3. Down -> All apps page (fades), first tile focused.
    key("DPAD_DOWN")
    expect("Down shows All apps, first app focused", section="apps", focus="app:netflix", fading="false")

    # 4. Up from the top row -> back to the slideshow, cursor on Home.
    key("DPAD_UP")
    expect("Up returns to slideshow + Home", section="slideshow", focus="bar:home", fading="false")

    # 5. Back from All apps -> slideshow, cursor on Home.
    key("DPAD_DOWN", "DPAD_RIGHT", "BACK")
    expect("Back returns to slideshow + Home", section="slideshow", focus="bar:home")

    # 6. Right moves along the bar into the pinned apps.
    key("DPAD_RIGHT", "DPAD_RIGHT", "DPAD_RIGHT", "DPAD_RIGHT", wait=0.6)
    expect("Right x4 reaches the first pinned app", focus="pin:netflix", section="slideshow")
    key("BACK", wait=0.8)

    # 7. Menu opens our settings; Back returns.
    key("MENU", wait=2)
    check("Menu opens Settings", resumed().endswith(".SettingsActivity"), resumed())
    key("BACK", wait=1.5)
    check("Back from Settings to home", resumed() == HOME, resumed())

    # 8. Home from another app comes back to our screen (instant with the helper, ~5 s without).
    sh("am start -a android.settings.SETTINGS >/dev/null"); time.sleep(3)
    remote_home()
    a, dt = wait_resumed(lambda a: a == HOME, 8)
    limit = 2.5 if helper else 7.5
    check(f"Home from another app -> our home (< {limit}s)", dt is not None and dt < limit,
          f"{dt:.1f}s" if dt is not None else a)
    time.sleep(1.5)  # the helper re-opens our home ~0.65 s after Home (which resets the cursor); let it settle
    expect("cursor on Home after returning", focus="bar:home", section="slideshow")

    # 9. Fire TV Home button opens Amazon's home and stays there; Home brings ours back.
    key("DPAD_RIGHT", "DPAD_RIGHT", "DPAD_RIGHT", wait=0.5)
    expect("Right x3 reaches the Fire TV Home button", focus="bar:firehome")
    key("DPAD_CENTER", wait=0)
    a, dt = wait_resumed(lambda a: a.startswith("com.amazon.tv.launcher/"), 5)
    check("Fire TV Home opens Amazon's home", dt is not None, a)
    time.sleep(4)
    check("Amazon's home stays (no redirect)", resumed().startswith("com.amazon.tv.launcher/"), resumed())
    remote_home()
    a, dt = wait_resumed(lambda a: a == HOME, 8)
    check("Home from Amazon's home -> our home", dt is not None, f"{dt:.1f}s" if dt is not None else a)
    time.sleep(1.5)
    expect("cursor back on Home", focus="bar:home", section="slideshow")


def game_checks():
    """Open every game from the Games screen, start it, and check it's still running (no crash)."""
    import os
    src = open(os.path.join(os.environ["FS_ROOT"], "launcher/app/src/main/java/com/firestick/home/GamesActivity.kt")).read()
    games = re.findall(r'Game\("([^"]+)", "[^"]*", [^,]+, (\w+)::class\.java\)', src)
    print(f"{len(games)} games listed")
    sh("logcat -b crash -c")
    for i, (name, cls) in enumerate(games):
        # Never press select blind: on the wrong screen it could unpin or reorder apps in Settings.
        remote_home()
        if not wait_focus("bar:home"):
            check(f"{name}: back on the home screen", False, str(state())); continue
        key("DPAD_RIGHT", wait=0.4)
        if not wait_focus("bar:games"):
            check(f"{name}: cursor on Games", False, str(state())); continue
        key("DPAD_CENTER", wait=2)
        if not resumed().endswith(".GamesActivity"):
            check(f"{name}: Games screen opens", False, resumed()); continue
        for _ in range(i // 4): key("DPAD_DOWN", wait=0.25)
        for _ in range(i % 4): key("DPAD_RIGHT", wait=0.25)
        key("DPAD_CENTER", wait=2.2)
        want = f"com.firestick.home/.{cls}"
        opened = resumed() == want
        key("DPAD_CENTER", wait=2.5)   # A: start the game
        check(f"{name}: opens and starts", opened and resumed() == want, resumed())
    crashes = sh("logcat -b crash -d")
    check("no crashes while playing", "com.firestick.home" not in crashes, crashes.strip()[:200])
    remote_home()

mode = sys.argv[1] if len(sys.argv) > 1 else "home"
wait_for_remote()
if mode in ("home", "all"): home_checks()
if mode in ("games", "all"): game_checks()

failed = results.count(False)
print(f"\n{len(results) - failed}/{len(results)} passed")
sys.exit(1 if failed else 0)
PY
