#!/usr/bin/env python3
"""Pins Livery's sample widget on a connected Wear emulator or watch and says how far it got.

    ./gradlew :livery-wear-smoke:assembleDebug
    scripts/wear-smoke.py livery-wear-widgets/smoke/build/outputs/apk/debug/livery-wear-smoke-debug.apk --out build/wear-smoke

Each step is its own result, so a widget the system lists but never draws is a failure to draw:

  discovery       the system knows the provider, before the app has ever run
  pin             the watch adds it
  first-content   the template's avatars are on screen, with the time they took
  accessibility   the rows' words are in the accessibility tree
  tap             a tap on the widget reaches the app

result.json has them with what they ran on (OS, ABI, renderer, screen, font scale, locale). Exit 0
when they all pass, 1 when one fails, and 3 when it wasn't pinned or drawn on a renderer older than
widgets need, which is the image's fault and proves nothing about Livery. Screenshots and
the log's timeline are kept in --out whenever the result isn't a pass (always with --keep).
"""
import argparse
import json
import os
import pathlib
import re
import struct
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PACKAGE = "ee.schimke.livery.widgets.wear.smoke"
COMPONENT = f"{PACKAGE}/.RowsWidgetService"
RENDERER = "com.google.android.wearable.protolayout.renderer"
# https://developer.android.com/training/wearables/widgets/get_started
RENDERER_NEEDED = (1, 6, 1)
WORDS = ("First", "Second")
WAIT = float(os.environ.get("SMOKE_WAIT", "1"))
PASS, FAIL, ENVIRONMENT = 0, 1, 3


class Device:
    def __init__(self, serial=None):
        self.adb = ["adb"] + (["-s", serial] if serial else [])

    def raw(self, *args, timeout=60):
        return subprocess.run([*self.adb, *args], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=timeout)

    def shell(self, command, timeout=60):
        return self.raw("shell", command, timeout=timeout).stdout.decode(errors="replace").strip()

    def screen(self):
        """(width, height, RGBA rows), read from screencap's raw form so no image library is needed."""
        raw = subprocess.run([*self.adb, "exec-out", "screencap"], stdout=subprocess.PIPE, timeout=60).stdout
        width, height = struct.unpack("<II", raw[:8])
        return width, height, raw[len(raw) - width * height * 4:]


def version(text):
    found = re.search(r"\d+(?:\.\d+)+", text or "")
    return tuple(int(p) for p in found.group().split(".")) if found else None


def environment(device):
    prop = lambda name: device.shell(f"getprop {name}")
    package = device.shell(f"dumpsys package {RENDERER}")
    renderer = re.search(r"versionName=(\S+)", package)
    return {
        "build": prop("ro.build.fingerprint"),
        "api": prop("ro.build.version.sdk"),
        "abi": prop("ro.product.cpu.abi"),
        "renderer": {"package": RENDERER, "version": renderer.group(1) if renderer else None},
        "screen": device.shell("wm size").split(": ")[-1],
        "density": device.shell("wm density").split(": ")[-1],
        "fontScale": device.shell("settings get system font_scale"),
        "locale": prop("persist.sys.locale") or prop("ro.product.locale"),
    }


def avatars(screen):
    """How many pixels are the sample's pure red: only its avatars, which a loading or error card has none of."""
    _, _, pixels = screen
    return sum(1 for i in range(0, len(pixels), 4) if pixels[i] > 230 and pixels[i + 1] < 40 and pixels[i + 2] < 40)


def until(seconds, look, pause=1.0):
    """[look]'s first true answer within [seconds], and how long it took. SMOKE_WAIT=0 looks once, for the test."""
    seconds *= WAIT
    start = time.monotonic()
    while True:
        found = look()
        took = time.monotonic() - start
        if found or took > seconds:
            return found, round(took, 1)
        time.sleep(pause)


def nodes(device):
    device.shell("uiautomator dump /sdcard/livery-smoke.xml")
    text = device.shell("cat /sdcard/livery-smoke.xml")
    try:
        return text, list(ET.fromstring(text[text.index("<?xml"):].encode()).iter("node"))
    except (ValueError, ET.ParseError):
        return text, []


class Smoke:
    def __init__(self, device, apk, out, kind):
        self.device, self.apk, self.out, self.kind = device, apk, out, kind
        self.steps = []

    def step(self, name, passed, detail):
        self.steps.append({"step": name, "result": "pass" if passed else "fail", "detail": detail})
        print(f"{'pass' if passed else 'FAIL'}  {name}: {detail}", flush=True)
        return passed

    def run(self):
        d = self.device
        env = environment(d)
        print(json.dumps(env, indent=2), flush=True)
        renderer = version(env["renderer"]["version"])
        d.shell("logcat -c")
        d.shell(f"pm uninstall {PACKAGE}")
        installed = d.raw("install", "-r", "-t", str(self.apk), timeout=180).stdout.decode(errors="replace")
        if "Success" not in installed:
            self.step("install", False, installed.strip()[-300:])
            return env, FAIL
        self.checks()
        failed = {s["step"] for s in self.steps if s["result"] == "fail"}
        if not failed:
            return env, PASS
        # An old renderer can't pin or draw a widget; it explains nothing else that fails.
        if failed <= {"pin", "first-content"} and (renderer is None or renderer[:3] < RENDERER_NEEDED):
            have = env["renderer"]["version"] or "none"
            print(f"environment: the renderer is {have}, and widgets need {'.'.join(map(str, RENDERER_NEEDED))}: this image can't show one", flush=True)
            return env, ENVIRONMENT
        return env, FAIL

    def checks(self):
        d = self.device
        found, took = until(30, lambda: PACKAGE in d.shell("cmd package query-services --brief -a androidx.wear.tiles.action.BIND_TILE_PROVIDER"))
        if not self.step("discovery", found, f"listed after {took} s" if found else "the provider isn't listed"):
            return

        surface = "am broadcast -a com.google.android.wearable.app.DEBUG_SURFACE"
        added = ""

        def add():
            nonlocal added
            added = d.shell(f"{surface} --es operation add-tile --ecn component {COMPONENT} --ei type {self.kind}")
            return re.search(r"Index=\[(\d+)\]", added)

        # A watch that has only just booted refuses until its surfaces are up.
        index, took = until(90, add, pause=5)
        if not self.step("pin", index, f"index {index.group(1)} after {took} s" if index else added[-300:]):
            return
        show = f"am broadcast -a com.google.android.wearable.app.DEBUG_SYSUI --es operation show-tile --ei index {index.group(1)}"
        shown = ""

        def front():
            # The broadcast says it worked even when something else, such as a first boot's charging
            # screen, is on top: go home and ask again.
            nonlocal shown
            d.shell("input keyevent KEYCODE_WAKEUP; input keyevent KEYCODE_HOME")
            time.sleep(0 if WAIT == 0 else 1)
            shown = d.shell(show)

        def look():
            for _ in range(8):
                if avatars(d.screen()) > 200:
                    return True
                time.sleep(0 if WAIT == 0 else 1)
            front()
            return False

        front()
        seen, took = until(90, look, pause=0)
        self.keep("first-content")
        if not self.step("first-content", seen, f"the rows are drawn after {took} s" if seen else f"nothing of the template in {took} s: {shown[-200:]}"):
            return

        tree = []

        def read():
            nonlocal tree
            text, tree = nodes(d)
            (self.out / "accessibility.xml").write_text(text)
            said = " ".join(f"{n.get('text')} {n.get('content-desc')}" for n in tree)
            if all(w in said for w in WORDS):
                return True
            # The charging screen can also slide over a widget that was already drawn.
            if avatars(d.screen()) <= 200:
                front()
                until(10, lambda: avatars(d.screen()) > 200)
            return False

        read_out, _ = until(20, read, pause=2)
        self.step("accessibility", read_out, f"{' and '.join(WORDS)} are read out" if read_out else f"not all of {WORDS} in {len(tree)} nodes")

        row = next((n for n in tree if WORDS[0] in f"{n.get('text')} {n.get('content-desc')}"), None)
        bounds = [int(v) for v in re.findall(r"-?\d+", row.get("bounds"))] if row is not None else None
        width, height, _ = d.screen()
        x, y = ((bounds[0] + bounds[2]) // 2, (bounds[1] + bounds[3]) // 2) if bounds else (width // 2, height // 2)
        d.shell(f"input tap {x} {y}")
        tapped, took = until(20, lambda: "tap open" in d.shell("logcat -d -s LiverySmoke"))
        self.step("tap", tapped, f"the app got it after {took} s" if tapped else f"no tap reached the app from {x},{y}")

    def keep(self, name):
        shot = subprocess.run([*self.device.adb, "exec-out", "screencap", "-p"], stdout=subprocess.PIPE, timeout=60).stdout
        (self.out / f"{name}.png").write_bytes(shot)


def main():
    args = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    args.add_argument("apk", type=pathlib.Path)
    args.add_argument("--out", type=pathlib.Path, default=pathlib.Path("build/wear-smoke"))
    args.add_argument("--serial", help="the device, as adb devices lists it, when there are several")
    args.add_argument("--type", type=int, default=1, help="the container to ask for: 1 large (default), 2 small, 0 the compatibility tile")
    args.add_argument("--keep", action="store_true", help="keep the evidence of a pass too")
    a = args.parse_args()
    a.out.mkdir(parents=True, exist_ok=True)
    smoke = Smoke(Device(a.serial), a.apk, a.out, a.type)
    env, code = {}, FAIL
    try:
        env, code = smoke.run()
    except (subprocess.TimeoutExpired, struct.error) as e:
        smoke.step("device", False, f"{type(e).__name__}: {e}")
    outcome = {PASS: "pass", FAIL: "fail", ENVIRONMENT: "environment"}[code]
    (a.out / "result.json").write_text(json.dumps({"outcome": outcome, "environment": env, "steps": smoke.steps}, indent=2) + "\n")
    if code == PASS and not a.keep:
        for f in ("first-content.png", "accessibility.xml"):
            (a.out / f).unlink(missing_ok=True)
    else:
        smoke.keep("end")
        (a.out / "timeline.log").write_text(smoke.device.shell("logcat -d -v threadtime", timeout=120) + "\n")
    print(f"outcome: {outcome}")
    return code


if __name__ == "__main__":
    sys.exit(main())
