"""Fresh emulator only. Check Astra without touching an existing project."""
import re, time, subprocess, pathlib, xml.etree.ElementTree as ET
pkg="com.aistudio.glowmation.astra2"
out=pathlib.Path("smoke")
out.mkdir(exist_ok=True)

def adb(*args, check=True):
    return subprocess.run(["adb",*args],stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=120,check=check).stdout

def shell(*args): return adb("shell",*args).decode().strip()
def inspect(name):
    time.sleep(1.7)
    (out/(name+".png")).write_bytes(adb("exec-out","screencap","-p"))
    shell("uiautomator","dump","/sdcard/tree.xml")
    xml=shell("cat","/sdcard/tree.xml")
    (out/(name+".xml")).write_text(xml)
    nodes=list(ET.fromstring(xml).iter("node"))
    print(name, [n.get('text') or n.get('content-desc') for n in nodes if n.get('text') or n.get('content-desc')][:40],flush=True)
    if any((node.get('text') or '').lower() == 'got it' and node.get('package') in ('android','com.android.systemui') for node in nodes):
        tap(nodes, "^Got it$")
        return inspect(name+"-app")
    assert shell("pidof",pkg), "Glowmotion stopped"
    return nodes

def tap(nodes, label):
    for n in nodes:
        if re.search(label,n.get("text","") or n.get("content-desc",""),re.I):
            x,y,x1,y1=map(int,re.findall(r'\d+',n.get('bounds')))
            shell("input","tap",str((x+x1)//2),str((y+y1)//2))
            return
    raise AssertionError("Control missing: "+label)

print("Device ABIs",shell("getprop","ro.product.cpu.abilist"),flush=True)
install=adb("install","-r","out/Glowmotion Astra 1.1.apk",check=False).decode()
print(install,flush=True)
assert "Success" in install
shell("settings","put","secure","immersive_mode_confirmations","confirmed")
adb("logcat","-c")
try:
    print(shell("am","start","-W","-n",pkg+"/com.example.MainActivity"))
    time.sleep(4)
    home=inspect("home")
    tap(home,"Preview.*Detail|Preview.*Balanced")
    tap(inspect("modes"),"Smooth")
    home=inspect("smooth")
    tap(home,"Preview.*Smooth")
    tap(inspect("choices"),"Detail")
    tap(inspect("detail"),"Video to GIF")
    inspect("gif")
    shell("input","keyevent","4")
    tap(inspect("back"),"^Create Project$|^Create New Project$")
    tap(inspect("new"),"^Create$")
    time.sleep(3)
    editor=inspect("editor")
    assert any('export' in (n.get('text','')+n.get('content-desc','')).lower() for n in editor)
    tap(editor,"^Export$|^Export Video$|^Export Button$")
    export=inspect("export")
    if any("Format " in n.get("content-desc","") for n in export):
        tap(export,"^FPS ")
        rates=inspect("rates")
        tap(rates,"^24$")
        tap(inspect("fps-selected"),"^Format ")
        tap(inspect("formats"),"^Current frame")
        assert not any(n.get("text")=="FPS" for n in inspect("frame"))
    print("Android 15 start, preview selector, GIF chooser and editor entry passed.")
finally:
    logs=adb("logcat","-d","-b","crash",check=False).decode(errors="replace")
    print(logs[-3400:])
    (out/"crash.log").write_text(logs)
