"""Exercise deployment branches offline using an isolated PATH and a TEST-NET address."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

MOCK = r'''#!/usr/bin/env python3
import json, pathlib, sys
p = pathlib.Path(__file__).parent / "state"
s = json.loads(p.read_text())
cmd = sys.argv[1:]
target = "192.0.2.10:5555"
s["log"].append(cmd)
if cmd == ["connect",target]:
    pass
elif cmd == ["devices","-l"]:
    print(target, s["status"])
else:
    assert cmd[:2] == ["-s",target]
    cmd = cmd[2:]
    if cmd[0] == "install":
        s["installed"] = True
    elif cmd == ["uninstall","com.braviafamily.tv"]:
        s["installed"] = False
    else:
        assert cmd[0] == "shell"
        cmd = cmd[1:]
        if cmd == ["getprop","ro.build.fingerprint"]:
            print(s["fingerprint"])
        elif cmd == ["getprop","ro.product.manufacturer"]:
            print("Sony")
        elif cmd == ["getprop","ro.product.model"]:
            print("BRAVIA-DEMO-12")
        elif cmd[0] in ("getprop","dumpsys","df","wm"):
            print("snapshot")
        elif cmd == ["am","get-current-user"]:
            print(0)
        elif cmd[:3] == ["cmd","package","resolve-activity"]:
            print(s["home"])
        elif cmd[:3] == ["cmd","package","set-home-activity"]:
            s["home"] = cmd[-1]
        elif cmd[:3] == ["pm","list","packages"]:
            print("package:org.example.launcher")
            if s["installed"]: print("package:com.braviafamily.tv")
        elif cmd[:2] == ["pm","path"] and s["installed"]:
            print("package:family.apk")
        elif cmd[:3] == ["settings","--user","0"]:
            key = cmd[5]
            if key == "android_id": print(s.get("test_id", "123456789abcdef0"))
            elif cmd[3] == "get": print(s.get(key,"null"))
            elif cmd[3] == "delete": s.pop(key,None)
            elif cmd[3] == "put": s[key] = cmd[6]
            else: raise RuntimeError(cmd)
        else: raise RuntimeError(cmd)
p.write_text(json.dumps(s))
'''

with tempfile.TemporaryDirectory() as temp:
    root = Path(temp)
    scripts = root / "scripts"
    shutil.copytree(Path(__file__).resolve().parent, scripts)
    apk = root / "app/build/outputs/apk/release/app-release.apk"
    apk.parent.mkdir(parents=True)
    apk.write_text("mock")
    stub = root / "adb"
    stub.write_text(MOCK)
    stub.chmod(0o700)
    # No real adb on the subprocess search path, even if the stub is missing.
    env = dict(os.environ, PATH=temp + ":/usr/bin:/bin", SONY_TV_IP="192.0.2.10", SONY_TV_PORT="5555")
    state = root / "state"
    def read():
        return json.loads(state.read_text())
    def run(number, *args, success=True):
        result = subprocess.run(["/bin/bash", str(next(scripts.glob(f"0{number}_*.sh"))), *args],
                                env=env, text=True, capture_output=True, timeout=20)
        assert (result.returncode == 0) == success, (result.stdout, result.stderr)
        return result.stdout.strip()
    original = dict(home="org.example.launcher/com.stock.Home", installed=False,
                    fingerprint="Sony/BRAVIA-DEMO-12/release-keys",
                    status="unauthorized", log=[])
    state.write_text(json.dumps(original))
    for bad in ("", "invalid.example", "../invalid", "192.0.2.1:5555"):
        env["SONY_TV_IP"] = bad
        run(1,success=False)
    env["SONY_TV_IP"] = "192.0.2.10"
    for n in (2,3,4):
        run(n)
        run(n,"--unexpected",success=False)
    assert read()["log"] == []
    run(1, success=False)
    assert len(read()["log"]) == 2
    original["status"] = "device"
    state.write_text(json.dumps(original))
    run(2,"--apply",success=False)
    assert not read()["installed"]
    reviewed = run(1)
    run(1,"--approve",reviewed)
    run(1,"--approve",reviewed,success=False)
    for changed in (dict(fingerprint="new-firmware"), dict(test_id="1122334455667788")):
        state.write_text(json.dumps({**original,**changed}))
        run(2,"--apply",success=False)
        assert not read()["installed"]
    for prior in ({},dict(accessibility_enabled="1",enabled_accessibility_services="org.example/.Other")):
        state.write_text(json.dumps({**original,**prior}))
        run(2,"--apply")
        active = read()
        assert active["home"].startswith("com.braviafamily.tv/")
        assert active["enabled_accessibility_services"].endswith("RemoteShortcutAccessibilityService")
        if prior: assert active["enabled_accessibility_services"].startswith("org.example/.Other:")
        run(2,"--apply",success=False)
        run(3,"--apply")
        assert all("disable-user" not in cmd for cmd in read()["log"])
        before = read()
        state.write_text(json.dumps({**before,"enabled_accessibility_services":"org.example/.Changed"}))
        run(4,"--apply",success=False)
        assert read()["home"] == before["home"]
        state.write_text(json.dumps(before))
        run(4,"--apply","--remove-app")
        restored = read()
        restored["log"] = []
        assert restored == {**original,**prior}, restored
    state.write_text(json.dumps(original))
    run(2,"--apply")
    run(4,"--apply")
    assert read()["installed"] and read()["home"] == original["home"]
    print("Passed offline checks for targeting, dry runs, firmware and device identity, journal safety, conflicts and restores.")
