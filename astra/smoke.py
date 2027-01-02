"""Fresh emulator only. Check Astra without touching an existing project."""
import hashlib, os, re, time, subprocess, pathlib, xml.etree.ElementTree as ET
pkg="com.aistudio.glowmation.astra8"
out=pathlib.Path("smoke") / os.environ.get("ASTRA_CAPTURE_DIR", "")

out.mkdir(exist_ok=True, parents=True)

def adb(*args, check=True):
    return subprocess.run(["adb",*args],stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=120,check=check).stdout

def shell(*args): return adb("shell",*args).decode().strip()
def inspect(name):
    # uiautomator waits for idle. Do not read the previous tap's tree if
    # the phone changes window during a dump or the keyboard is animating.
    for delay in (.52,.9,1.4):
        time.sleep(delay)
        raw=adb('shell','rm -f /sdcard/tree.xml && uiautomator dump /sdcard/tree.xml >/dev/null && cat /sdcard/tree.xml',check=False)
        xml=raw.decode(errors='replace').strip()
        if '<hierarchy' not in xml or '</hierarchy>' not in xml:continue
        xml=xml[xml.index('<hierarchy'):xml.rindex('</hierarchy>')+len('</hierarchy>')]
        try:
            nodes=list(ET.fromstring(xml).iter("node"))
        except ET.ParseError:
            continue
        if any(n.get("text") or n.get("content-desc") for n in nodes):break
    else:raise AssertionError('No fresh accessibility tree for '+name)
    (out/(name+".xml")).write_text(xml)
    # Wait for the current accessibility state before capturing the pixels.
    # Deferred video redraws can otherwise show the previous slider value.
    (out/(name+".png")).write_bytes(adb("exec-out","screencap","-p"))
    print(name, [n.get('text') or n.get('content-desc') for n in nodes if n.get('text') or n.get('content-desc')][:40],flush=True)
    if any((node.get('text') or '').lower() == 'got it' and node.get('package') in ('android','com.android.systemui') for node in nodes):
        tap(nodes, "^Got it$")
        return inspect(name+"-app")
    # Resolve only the launcher's own hung process on the disposable emulator.
    # Never dismiss or mask a crash of Astra or DocumentsUI.
    if any("Pixel Launcher isn't responding" in n.get("text","") for n in nodes) and any(
        n.get("text")=="Close app" for n in nodes) and shell("getprop","ro.kernel.qemu")=="1":
        tap(nodes,"^Close app$")
        return inspect(name+"-launcher")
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


def choose_media(picker,title):
    # DocumentsUI can expose only the preview icon of a partially visible
    # row. Select the filename, never the preview icon. Scrolling to the
    # name also handles a long Downloads list across independent suites.
    exact='^'+re.escape(title)+r'(?:[.](?:png|mp4))?$'
    def find(nodes):
        return next((n for n in nodes if re.match(exact,n.get("text",""),re.I)),None)
    if find(picker) is None and not any('Files in Downloads'==n.get("text") for n in picker) and not any(
        title in str(n.attrib) for n in picker):
        tap(picker,"Show roots|Open navigation drawer|Show storage")
        tap(inspect("roots-"+title),"^Downloads$")
        picker=inspect("download-"+title)
    for i in range(8):
        node=find(picker)
        if node is not None:
            tap([node],exact)
            return
        if i==0 and any(n.get("content-desc")=="List view" for n in picker):
            tap(picker,"^List view$")
        else:
            w,h=map(int,re.findall(r'\d+',shell('wm','size'))[-2:])
            up=i==1 and not any(title in str(n.attrib) for n in picker)
            y1,y2=(.36,.84) if up else (.84,.42)
            shell('input','swipe',str(w//2),str(round(h*y1)),str(w//2),str(round(h*y2)),'520')
        picker=inspect("scroll-"+title+str(i))
    raise AssertionError("Missing filename "+title)

def load_clip(source="astra/tall-test.mp4", title="AstraPreview"):
    photo=source.endswith(".png")
    path=f"/sdcard/Download/{title}"+(".png" if photo else ".mp4")
    print(adb("push",source,path))
    shell("am","broadcast","-a","android.intent.action.MEDIA_SCANNER_SCAN_FILE","-d","file://"+path)
    time.sleep(2)
    menu="^Photo / Image$" if photo else "^Primary Video$"
    nodes=editor
    for retry in range(4):
        # The launcher watchdog can absorb a tap before the media sheet opens.
        # Only repeat if the editor is still presenting its original Add action.
        if any(n.get("package")==pkg and any(re.search("^Add Media$|^Add Video$",n.get(k,""),re.I)
                   for k in ("text","content-desc")) for n in nodes):
            tap(nodes,"^Add Media$|^Add Video$")
        nodes=inspect("sheet" if retry==0 else "sheet-retry-"+str(retry))
        if any(any(re.search(menu,n.get(k,""),re.I) for k in ("text","content-desc")) for n in nodes):
            break
    tap(nodes,menu)
    for attempt in range(5):
        picker=inspect("picker" if attempt==0 else "picker-retry-"+str(attempt))
        if any(n.get("package")==pkg and re.search(menu,n.get("text",""),re.I) for n in picker):
            tap(picker,menu)
            continue
        if any(title in str(n.attrib) or re.search("Show roots|Open navigation drawer|Show storage|Files in Downloads",n.get("content-desc","")+" "+n.get("text",""),re.I) for n in picker):
            break
    choose_media(picker,title)
    time.sleep(9)
    loaded=inspect("loaded")
    assert any(n.get('package')==pkg for n in loaded)
    assert not any(n.get("text")=="Add a video to start editing" for n in loaded)
    return loaded

print("Device ABIs",shell("getprop","ro.product.cpu.abilist"),flush=True)
apk = pathlib.Path("out/Glowmotion Astra 1.5.apk")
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
    # Start a clean task even if a previous suite stopped in DocumentsUI.
    print(shell("am","start","-W","-f","0x10008000","-n",pkg+"/com.example.MainActivity"))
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
    # Pixel Launcher can absorb either tap on a cold boot. Retry only
    # while the original home page or the untouched aspect sheet is visible.
    # Never repeat Create after reaching the editor.
    def creating(nodes):
        # Recent project cards also show the aspect ratio on the home page.
        labels={n.get(k) for n in nodes for k in ("text","content-desc") if n.get("package")==pkg}
        return {"9:16","Create","Cancel","16:9"}<=labels
    def opened(nodes):
        return any("export" in (n.get("text","")+n.get("content-desc","")).lower() for n in nodes)
    editor=home
    for attempt in range(3):
        if not creating(editor):
            tap(editor,"^Create Project$|^Create New Project$")
            editor=inspect("new"+str(attempt))
        if creating(editor):
            tap(editor,"^Create$")
            time.sleep(3)
            editor=inspect("editor"+str(attempt))
        if opened(editor):break
    assert opened(editor),"New project editor did not open"
    # Pixel 6 emulator on API 35 reports 4 uint32s then RGBA8888 pixels.
    # Verify the actual editor and empty preview, avoiding controls and text.
    if os.environ.get("ASTRA_SUITE") in ("camera","photo","rows"):
        import struct
        # An adb reconnection can cut the raw RGBA stream mid-row.
        # Retake the entire frame. Never compare partial or stale bytes.
        for capture in range(4):
            shot=adb("exec-out","screencap",check=False)
            if len(shot)>=16:
                w,h,fmt,_=struct.unpack_from("<4I",shot)
                if w>0 and h>0 and len(shot)==16+w*h*4:break
            time.sleep(1)
        else:raise AssertionError(("Incomplete device screenshot",len(shot)))
        assert len(shot)==16+w*h*4 and fmt in (1,2,5),(w,h,fmt,len(shot))
        tone=0 if os.environ["ASTRA_SUITE"] in ("camera","rows") and os.environ.get("ASTRA_PALETTE")!="light" else 255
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
