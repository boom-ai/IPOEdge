#!/usr/bin/env python3
"""Installs the release APK on an emulator, walks the main screens and saves screenshots plus the visible text."""
import re, subprocess, sys, time, xml.etree.ElementTree as ET
from pathlib import Path
OUT = Path("smoke-out"); OUT.mkdir(exist_ok=True)
PKG = "com.boomai.ipoedge"
def adb(*a, binary=False):
    r = subprocess.run(["adb", *a], capture_output=True)
    return r.stdout if binary else r.stdout.decode(errors="replace") + r.stderr.decode(errors="replace")
def nodes():
    for _ in range(4):
        adb("shell", "uiautomator", "dump", "/sdcard/u.xml")
        x = adb("shell", "cat", "/sdcard/u.xml")
        try: return list(ET.fromstring(x[x.index("<?xml"):]).iter("node"))
        except (ValueError, ET.ParseError): time.sleep(2)
    return []
def label(n): return n.get("text") or n.get("content-desc") or ""
def shot(name):
    (OUT / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p", binary=True))
    t = [label(n) for n in nodes() if label(n)]
    (OUT / f"{name}.txt").write_text("\n".join(t)); print(f"[{name}]", " | ".join(t)[:900]); return t
def tap(text, last=False):
    m = [n for n in nodes() if label(n) == text or label(n).startswith(text)]
    if not m: print("!! not found:", text); return False
    a, b, c, d = map(int, re.findall(r"\d+", (m[-1] if last else m[0]).get("bounds")))
    adb("shell", "input", "tap", str((a + c) // 2), str((b + d) // 2)); time.sleep(3); return True
print(adb("install", "-r", sys.argv[1]))
adb("shell", "pm", "grant", PKG, "android.permission.POST_NOTIFICATIONS")
adb("shell", "wm", "size", "1080x2376"); adb("shell", "wm", "density", "480")   # 360dp wide, like a typical phone
adb("shell", "cmd", "uimode", "night", "yes"); time.sleep(3)
adb("logcat", "-c")
adb("shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"); time.sleep(20)
fail = []
home = shot("1-home")
if not any("GMP" in t for t in home) or any("Couldn't load" in t for t in home): fail.append("home has no data")
tap("GMP", last=True); g = shot("2-gmp")
if not any(t.startswith("+₹") for t in g): fail.append("GMP tab has no premiums")
tap("Conceptia") or tap("Oswal"); shot("3-detail")
for i in range(3): adb("shell", "input", "swipe", "500", "1500", "500", "500", "300"); time.sleep(1)
shot("4-detail-more")
for k in range(3):
    adb("shell", "input", "swipe", "500", "1700", "500", "500", "400"); time.sleep(1.5); shot(f"4{chr(98+k)}-detail-scroll")
for i in range(9): adb("shell", "input", "swipe", "500", "600", "500", "1500", "250")
for i in range(3): adb("shell", "input", "swipe", "500", "1500", "500", "500", "300"); time.sleep(1)

for k in range(8):
    if any(label(n) == "Full breakdown and day by day" for n in nodes()): break
    adb("shell", "input", "swipe", "500", "1500", "500", "900", "400"); time.sleep(1)
shot("4e-detail-subscription")
if tap("Full breakdown and day by day"):
    shot("5-subscription"); adb("shell", "input", "swipe", "500", "1700", "500", "500", "400"); time.sleep(1); shot("5b-subscription-scroll"); tap("Back")
else: fail.append("no link to the full subscription screen")
adb("shell", "input", "keyevent", "4"); time.sleep(2)
tap("History", last=True); time.sleep(6); h = shot("6-history")
if not any("₹" in t for t in h): fail.append("history has no data")
tap("Allotment", last=True); shot("7-allotment")
tap("My PANs", last=True); shot("8-pans")
# AAAPA0000A can never be issued (serial 0000), so nobody's data is looked up
tap("Add PAN"); shot("8b-add-pan")
edits = [n for n in nodes() if n.get("class") == "android.widget.EditText"]
a, b, c, d = map(int, re.findall(r"\d+", edits[0].get("bounds")))
adb("shell", "input", "tap", str((a + c) // 2), str((b + d) // 2)); time.sleep(2)
adb("shell", "input", "text", "Test"); adb("shell", "input", "keyevent", "61"); time.sleep(1)   # Tab: the keyboard shifts the dialog
adb("shell", "input", "text", "AAAPA0000A"); time.sleep(1)
shot("8c-typed"); tap("Save") or tap("Add")
tap("Allotment", last=True); tap("Check all PANs"); time.sleep(12); shot("8d-due-ipo")
tap("Change"); tap("Closed / allotment due only"); tap("Search IPOs"); adb("shell", "input", "text", "Anjali"); time.sleep(2)
tap("Anjali Labtech"); tap("Check all PANs"); time.sleep(12); r = shot("8e-mufg-result")
if not any("No application found" in t for t in r): fail.append("MUFG check did not return a real answer")
tap("Change"); tap("Closed / allotment due only"); tap("Search IPOs"); adb("shell", "input", "text", "Lalbaba"); time.sleep(2)
tap("Lalbaba Engineering"); tap("Check all PANs"); time.sleep(12); r = shot("8f-removed-ipo")
if not any("No longer available" in t for t in r): fail.append("old IPO is not explained")
tap("IPOs", last=True); tap("Calendar"); shot("9-calendar"); adb("shell", "input", "keyevent", "4"); time.sleep(2)
tap("Listed"); shot("10-listed")
for screen in ("GMP", "History", "Allotment", "My PANs"):
    tap(screen, last=True); tap("Back")
    if not any(t.startswith("Search IPOs") for t in map(label, nodes())): fail.append(f"back button on {screen} did not return home")
log = adb("logcat", "-d", "-v", "brief", "AndroidRuntime:E", "*:S"); (OUT / "crash.txt").write_text(log)
if "FATAL EXCEPTION" in log: fail.append("app crashed"); print(log[:3000])
(OUT / "result.txt").write_text("FAIL: " + "; ".join(fail) if fail else "PASS"); print((OUT / "result.txt").read_text())
sys.exit(1 if fail else 0)
