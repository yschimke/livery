#!/usr/bin/env python3
"""scripts/wear-smoke.py against a pretend adb: what it calls a pass, a failure and a device's fault."""
import json
import os
import pathlib
import subprocess
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parents[2]

ADB = r'''#!/usr/bin/env python3
import os, struct, sys
args = sys.argv[1:]
line = " ".join(args)
has = lambda name: name in os.environ["CAN"].split(",")
out = sys.stdout.buffer
# "cover": something slides over the widget once it has been drawn and kept, until the next KEYCODE_HOME.
cover = os.environ["TAPPED"] + "-cover"
covered = lambda: os.path.exists(cover) and open(cover).read() == "on"
if args[0] == "install": out.write(b"Success\n")
elif args[0] == "exec-out" and "-p" in args:
    out.write(b"PNG")
    if has("cover") and not os.path.exists(cover): open(cover, "w").write("on")
elif "KEYCODE_HOME" in line:
    if covered(): open(cover, "w").write("off")
elif "cat /sdcard" in line and covered(): out.write(b'<?xml version="1.0"?><hierarchy><node text="100%" content-desc="" bounds="[0,0][40,40]"/></hierarchy>')
elif args[0] == "exec-out":
    pixel = b"\xff\x00\x00\xff" if has("draw") and not covered() else b"\x20\x20\x20\xff"
    out.write(struct.pack("<IIII", 40, 40, 1, 1) + pixel * 1600)
elif "query-services" in line and has("list"): out.write(b"ee.schimke.livery.widgets.wear.smoke/.RowsWidgetService\n")
elif "add-tile" in line: out.write(b'Broadcast completed: result=1, data="Index=[4]"\n' if has("pin") else b"Requested tile provider does not exist.\n")
elif "show-tile" in line and "--ei index 4" not in line: sys.exit("wrong index")
elif "dumpsys package" in line: out.write(f"    versionName={os.environ['RENDERER']}\n".encode())
elif "cat /sdcard" in line: out.write(b'<?xml version="1.0"?><hierarchy><node text="First" content-desc="" bounds="[10,20][30,40]"/><node text="Second" content-desc="" bounds="[10,50][30,60]"/></hierarchy>')
elif "logcat -d -s" in line and has("tap") and os.path.exists(os.environ["TAPPED"]): out.write(b"I LiverySmoke: tap open\n")
elif "input tap 20 30" in line: open(os.environ["TAPPED"], "w").close()
'''


def smoke(can, renderer="1.6.1.87", wait="0"):
    with tempfile.TemporaryDirectory() as temp:
        temp = pathlib.Path(temp)
        adb = temp / "adb"
        adb.write_text(ADB)
        adb.chmod(0o755)
        env = {**os.environ, "PATH": f"{temp}:{os.environ['PATH']}", "CAN": can, "RENDERER": renderer, "TAPPED": str(temp / "tapped"), "SMOKE_WAIT": wait}
        code = subprocess.run([sys.executable, ROOT / "scripts/wear-smoke.py", "app.apk", "--out", temp / "out"], env=env, stdout=subprocess.PIPE).returncode
        result = json.loads((temp / "out/result.json").read_text())
        return code, result["outcome"], [(s["step"], s["result"]) for s in result["steps"]], sorted(f.name for f in (temp / "out").iterdir())


code, outcome, steps, kept = smoke("list,pin,draw,tap")
assert (code, outcome) == (0, "pass"), (code, outcome, steps)
assert [s for s, _ in steps] == ["discovery", "pin", "first-content", "accessibility", "tap"], steps
assert kept == ["result.json"], kept

# Listed and pinned, and nothing drawn: a failure, with its evidence.
code, outcome, steps, kept = smoke("list,pin")
assert (code, outcome) == (1, "fail") and steps[-1] == ("first-content", "fail"), (code, steps)
assert {"end.png", "first-content.png", "timeline.log"} <= set(kept), kept

# The same on an image whose renderer is too old for widgets says so, and is no pass.
assert smoke("list,pin", "1.5.0.1.730435378")[:2] == (3, "environment")
assert smoke("list", "1.5.0.1")[:2] == (3, "environment")
# An old renderer excuses nothing it managed anyway.
assert smoke("list,pin,draw,tap", "1.5.0.1")[:2] == (0, "pass")
assert smoke("list,pin,draw")[2][-1] == ("tap", "fail")
# Nor does it excuse what doesn't depend on it.
assert smoke("list,pin,draw", "1.5.0.1")[:2] == (1, "fail")
assert smoke("", "1.5.0.1")[:2] == (1, "fail")
assert smoke("")[2] == [("discovery", "fail")]
# Covered after it was drawn, as by a first boot's charging screen: it is brought back, not failed.
assert smoke("list,pin,draw,tap,cover", wait="0.2")[:2] == (0, "pass")
print("ok")
