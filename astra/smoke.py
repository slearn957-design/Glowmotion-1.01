"""Fresh emulator only. Check Astra without touching an existing project."""
import hashlib, os, re, time, subprocess, pathlib, xml.etree.ElementTree as ET
pkg="com.aistudio.glowmation.astra8"
out=pathlib.Path("smoke") / os.environ.get("ASTRA_CAPTURE_DIR", "")

out.mkdir(exist_ok=True, parents=True)

def adb(*args, check=True):
    return subprocess.run(["adb",*args],stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=120,check=check).stdout

def shell(*args): return adb("shell",*args).decode().strip()
def inspect(name):
    time.sleep(1.25)
    shell("uiautomator","dump","/sdcard/tree.xml")
    xml=shell("cat","/sdcard/tree.xml")
    (out/(name+".xml")).write_text(xml)
    # Wait for the current accessibility state before capturing the pixels.
    # Deferred video redraws can otherwise show the previous slider value.
    nodes=list(ET.fromstring(xml).iter("node"))
    (out/(name+".png")).write_bytes(adb("exec-out","screencap","-p"))
    print(name, [n.get('text') or n.get('content-desc') for n in nodes if n.get('text') or n.get('content-desc')][:40],flush=True)
    if any((node.get('text') or '').lower() == 'got it' and node.get('package') in ('android','com.android.systemui') for node in nodes):
        tap(nodes, "^Got it$")
        return inspect(name+"-app")
    assert shell("pidof",pkg), "Glowmotion stopped"
    return nodes

def tap(nodes, label):
    for n in nodes:
        if any(re.search(label,n.get(key,""),re.I) for key in ("text","content-desc")):
            x,y,x1,y1=map(int,re.findall(r'\d+',n.get('bounds')))
            shell("input","tap",str((x+x1)//2),str((y+y1)//2))
            return
    raise AssertionError("Control missing: "+label)

def depth_slider(nodes):
    # Ignore the identically named label and check the actual touch target.
    slider = next(n for n in nodes if n.get('content-desc') == 'Z Position')
    x, _, right, _ = map(int, re.findall(r'\d+', slider.get('bounds')))
    width = int(re.findall(r'\d+', shell('wm', 'size'))[-2])
    assert right - x > width * .45, f"Z slider too narrow: {right - x} on {width}"
    return [slider]


def load_clip(source="astra/tall-test.mp4", title="AstraPreview"):
    photo=source.endswith(".png")
    path=f"/sdcard/Download/{title}"+(".png" if photo else ".mp4")
    print(adb("push",source,path))
    shell("am","broadcast","-a","android.intent.action.MEDIA_SCANNER_SCAN_FILE","-d","file://"+path)
    time.sleep(2)
    tap(editor,'^Add Media$|^Add Video$')
    tap(inspect("sheet"),"^Photo / Image$" if photo else "^Primary Video$")
    picker=inspect("picker")
    if not any(title in str(n.attrib) for n in picker):
        tap(picker,"Show roots|Open navigation drawer|Show storage")
        tap(inspect("roots"),"Downloads")
        picker=inspect("download")
    tap(picker,"^"+re.escape(title))
    time.sleep(9)
    loaded=inspect("loaded")
    assert any(n.get('package')==pkg for n in loaded)
    assert not any(n.get("text")=="Add a video to start editing" for n in loaded)
    return loaded

print("Device ABIs",shell("getprop","ro.product.cpu.abilist"),flush=True)
apk = pathlib.Path("out/Glowmotion Astra 1.4.apk")
# All suites share a disposable emulator. Only skip repeat installs if its
# installed base APK matches this exact signed artifact.
base = adb("shell", "pm", "path", pkg, check=False).decode().strip().removeprefix("package:")
reuse = (base.startswith("/data/app/") and base.endswith("/base.apk") and
         shell("sha256sum", base).split()[0] == hashlib.sha256(apk.read_bytes()).hexdigest())
if not reuse:
    install = adb("install", "-r", str(apk), check=False).decode()
    print(install, flush=True)
    assert "Success" in install
else:
    shell("am", "force-stop", pkg)
shell("settings","put","secure","immersive_mode_confirmations","confirmed")
adb("logcat","-c")
try:
    print(shell("am","start","-W","-n",pkg+"/com.example.MainActivity"))
    time.sleep(4)
    home=inspect("home")
    if not reuse and os.environ.get("ASTRA_SUITE","camera")=="camera":
        tap(home,"Preview.*Detail|Preview.*Balanced")
        tap(inspect("modes"),"Smooth")
        home=inspect("smooth")
        tap(home,"Preview.*Smooth")
        tap(inspect("choices"),"Detail")
        tap(inspect("detail"),"Video to GIF")
        inspect("gif")
        shell("input","keyevent","4")
        home = inspect("back")
    tap(home,"^Create Project$|^Create New Project$")
    tap(inspect("new"),"^Create$")
    time.sleep(3)
    editor=inspect("editor")
    assert any('export' in (n.get('text','')+n.get('content-desc','')).lower() for n in editor)
    print("Android 15 editor opened in a fresh project.", flush=True)
finally:
    logs=adb("logcat","-d","-b","crash",check=False).decode(errors="replace")
    print(logs[-3400:])
    (out/"crash.log").write_text(logs)
