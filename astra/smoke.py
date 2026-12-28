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
    # Pixel launcher watchdog can reappear between two taps while Astra stays
    # alive. Dismiss only its non-destructive Wait action and re-read the tree.
    if any((node.get('text') or '').strip() == 'Wait' for node in nodes) and not any(node.get('package') == pkg for node in nodes):
        tap(nodes, "^Wait$")
        return inspect(name+"-waited")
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
    # The compact B45 row is allowed to land exactly on the 45% touch-target
    # boundary; reject only a genuinely narrower control.
    assert right - x >= width * .45, f"Z slider too narrow: {right - x} on {width}"
    return [slider]


def load_clip(source="astra/tall-test.mp4", title="AstraPreview"):
    photo=source.endswith(".png")
    path=f"/sdcard/Download/{title}"+(".png" if photo else ".mp4")
    print(adb("push",source,path))
    shell("am","broadcast","-a","android.intent.action.MEDIA_SCANNER_SCAN_FILE","-d","file://"+path)
    time.sleep(2)
    tap(editor,"^Add Media$|^Add Video$")
    sheet=inspect("sheet")
    media_label="^Photo / Image$" if photo else "^Primary Video$"
    if not any(re.search(media_label,n.get("text","")) or re.search(media_label,n.get("content-desc","")) for n in sheet):
        tap(sheet,"^Add Media$|^Add Video$")
        sheet=inspect("sheet-retry")
    tap(sheet,media_label)
    for attempt in range(5):
        picker=inspect("picker" if attempt==0 else "picker-retry-"+str(attempt))
        if any(title in str(n.attrib) or "documentsui" in n.get("package","") for n in picker):
            break
    if not any(title in str(n.attrib) for n in picker):
        tap(picker,"Show roots|Open navigation drawer|Show storage")
        tap(inspect("roots"),"Downloads")
        picker=inspect("download")
    tap(picker,"^"+re.escape(title))
    time.sleep(9)
    loaded=inspect("loaded")
    assert any(n.get("package")==pkg for n in loaded)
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
    # Android 15 Pixel 6 images can briefly surface the launcher watchdog over
    # the newly started activity. Dismiss only that transient dialog and wait
    # for Astra's own accessibility tree; do not weaken any later assertions.
    for _ in range(4):
        if any(n.get("package")==pkg for n in home) or any("Preview" in (n.get("text","")+n.get("content-desc","")) for n in home):
            break
        if any((n.get("text") or "").strip() in ("Wait","Close app") for n in home):
            try: tap(home,"^Wait$")
            except AssertionError: pass
        time.sleep(2)
        home=inspect("home-ready-"+str(_))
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
    # Pixel 6 emulator on API 35 reports 4 uint32s then RGBA8888 pixels.
    # Verify the actual editor and empty preview, avoiding controls and text.
    if os.environ.get("ASTRA_SUITE") in ("camera","photo"):
        import struct
        shot=adb("exec-out","screencap")
        w,h,fmt,_=struct.unpack_from("<4I",shot)
        assert len(shot)==16+w*h*4 and fmt in (1,2,5),(w,h,fmt,len(shot))
        tone=0 if os.environ["ASTRA_SUITE"]=="camera" else 255
        for x in (w//32,w//3):
            ix=16+4*(w*(3*h//10)+x)
            rgb=list(shot[ix:ix+3])
            assert rgb==[tone]*3, (x,rgb,tone)
        print("Both editor and preview surfaces have RGB",rgb,flush=True)
    assert any('export' in (n.get('text','')+n.get('content-desc','')).lower() for n in editor)
    print("Android 15 editor opened in a fresh project.", flush=True)
finally:
    logs=adb("logcat","-d","-b","crash",check=False).decode(errors="replace")
    print(logs[-3400:])
    (out/"crash.log").write_text(logs)
)
    sheet=inspect("sheet")
    media_label="^Photo / Image$" if photo else "^Primary Video$"
    # A watchdog dismissal may return the editor tree after the first tap.
    # Re-open the picker once instead of treating that transient tree as a
    # missing media action.
    if not any(re.search(media_label,n.get("text","")) or re.search(media_label,n.get("content-desc","")) for n in sheet):
        tap(sheet,'^Add Media$|^Add Video
        picker=inspect("picker" if attempt==0 else "picker-retry-"+str(attempt))
        if any(title in str(n.attrib) or "documentsui" in n.get("package","") for n in picker):
            break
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
    # Android 15 Pixel 6 images can briefly surface the launcher watchdog over
    # the newly started activity. Dismiss only that transient dialog and wait
    # for Astra's own accessibility tree; do not weaken any later assertions.
    for _ in range(4):
        if any(n.get("package")==pkg for n in home) or any("Preview" in (n.get("text","")+n.get("content-desc","")) for n in home):
            break
        if any((n.get("text") or "").strip() in ("Wait","Close app") for n in home):
            try: tap(home,"^Wait$")
            except AssertionError: pass
        time.sleep(2)
        home=inspect("home-ready-"+str(_))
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
    # Pixel 6 emulator on API 35 reports 4 uint32s then RGBA8888 pixels.
    # Verify the actual editor and empty preview, avoiding controls and text.
    if os.environ.get("ASTRA_SUITE") in ("camera","photo"):
        import struct
        shot=adb("exec-out","screencap")
        w,h,fmt,_=struct.unpack_from("<4I",shot)
        assert len(shot)==16+w*h*4 and fmt in (1,2,5),(w,h,fmt,len(shot))
        tone=0 if os.environ["ASTRA_SUITE"]=="camera" else 255
        for x in (w//32,w//3):
            ix=16+4*(w*(3*h//10)+x)
            rgb=list(shot[ix:ix+3])
            assert rgb==[tone]*3, (x,rgb,tone)
        print("Both editor and preview surfaces have RGB",rgb,flush=True)
    assert any('export' in (n.get('text','')+n.get('content-desc','')).lower() for n in editor)
    print("Android 15 editor opened in a fresh project.", flush=True)
finally:
    logs=adb("logcat","-d","-b","crash",check=False).decode(errors="replace")
    print(logs[-3400:])
    (out/"crash.log").write_text(logs)
)
        sheet=inspect("sheet-retry")
    tap(sheet,media_label)
    for attempt in range(5):
        picker=inspect("picker" if attempt==0 else "picker-retry-"+str(attempt))
        if any(title in str(n.attrib) or "documentsui" in n.get("package","") for n in picker):
            break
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
    # Android 15 Pixel 6 images can briefly surface the launcher watchdog over
    # the newly started activity. Dismiss only that transient dialog and wait
    # for Astra's own accessibility tree; do not weaken any later assertions.
    for _ in range(4):
        if any(n.get("package")==pkg for n in home) or any("Preview" in (n.get("text","")+n.get("content-desc","")) for n in home):
            break
        if any((n.get("text") or "").strip() in ("Wait","Close app") for n in home):
            try: tap(home,"^Wait$")
            except AssertionError: pass
        time.sleep(2)
        home=inspect("home-ready-"+str(_))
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
    # Pixel 6 emulator on API 35 reports 4 uint32s then RGBA8888 pixels.
    # Verify the actual editor and empty preview, avoiding controls and text.
    if os.environ.get("ASTRA_SUITE") in ("camera","photo"):
        import struct
        shot=adb("exec-out","screencap")
        w,h,fmt,_=struct.unpack_from("<4I",shot)
        assert len(shot)==16+w*h*4 and fmt in (1,2,5),(w,h,fmt,len(shot))
        tone=0 if os.environ["ASTRA_SUITE"]=="camera" else 255
        for x in (w//32,w//3):
            ix=16+4*(w*(3*h//10)+x)
            rgb=list(shot[ix:ix+3])
            assert rgb==[tone]*3, (x,rgb,tone)
        print("Both editor and preview surfaces have RGB",rgb,flush=True)
    assert any('export' in (n.get('text','')+n.get('content-desc','')).lower() for n in editor)
    print("Android 15 editor opened in a fresh project.", flush=True)
finally:
    logs=adb("logcat","-d","-b","crash",check=False).decode(errors="replace")
    print(logs[-3400:])
    (out/"crash.log").write_text(logs)
