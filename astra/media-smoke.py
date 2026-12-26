"""Use a disposable emulator, with only the generated test clip on disk."""
import re,sys,time,pathlib,subprocess
from smoke import adb, shell, inspect, tap, editor, pkg, out

def load_clip():
    path="/sdcard/Download/AstraPreview.mp4"
    print(adb("push","app/src/main/assets/starter_video.mp4",path))
    shell("am","broadcast","-a","android.intent.action.MEDIA_SCANNER_SCAN_FILE","-d","file://"+path)
    time.sleep(2)
    tap(editor,'^Add Media$|^Add Video$')
    tap(inspect("sheet"),"^Primary Video$")
    picker=inspect("picker")
    if not any('AstraPreview' in str(n.attrib) for n in picker):
        tap(picker,"Show roots|Open navigation drawer|Show storage")
        tap(inspect("roots"),"Downloads")
        picker=inspect("download")
    tap(picker,"^AstraPreview")
    time.sleep(9)
    loaded=inspect("loaded")
    assert any(n.get('package')==pkg for n in loaded)
    assert not any(n.get("text")=="Add a video to start editing" for n in loaded)
    return loaded

def seek(nodes):
    w,h=map(int,re.findall(r'\d+',shell("wm","size"))[-2:])
    play=next(n for n in nodes if "Play Control" in str(n.attrib))
    x,y,x2,y2=map(int,re.findall(r'\d+',play.get("bounds")))
    track_y=min(h-220,y2+int(w*0.099))
    shell("input","swipe",str(int(w*.84)),str(track_y),str(int(w*.22)),str(track_y),"750")
    settled=inspect("scrubbed")
    tap(settled,"Play Control")
    time.sleep(.7)
    shell("input","tap",str((x+x2)//2),str((y+y2)//2))
    paused=inspect("paused")
    assert shell("pidof",pkg)
    assert any(n.get("package")==pkg for n in paused)
    assert (out/"scrubbed.png").read_bytes()!=(out/"paused.png").read_bytes()
    print("Video import, timeline gesture, playback and pause exercised.")

try:
    loaded=load_clip()
    seek(loaded)
    tap(inspect("for-export"),"^EXPORT$|Export icon")
    form=inspect("form")
    tap(form,r"^FPS 60|^60\s*▾")
    tap(inspect("fps-options"),"^24$")
    selected=inspect("fps-chosen")
    assert any("24" in n.get("text","") and "▾" in n.get("text","") for n in selected)
    tap(selected,r"^Format MP4|^MP4\s*▾")
    tap(inspect("format-options"),"^Current frame")
    png=inspect("png-settings")
    assert any("Current frame" in n.get("text","") for n in png)
    assert not any(n.get("text")=="FPS" for n in png)
    print("FPS 24 selection and PNG format switch passed.")
finally:
    logs=adb("logcat","-d","-b","crash",check=False).decode(errors="replace")
    print(logs[-2600:])
    (out/"media-crash.log").write_text(logs)
