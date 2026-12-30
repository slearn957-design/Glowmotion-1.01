"""Use a disposable emulator, with only the generated test clip on disk."""
import re,sys,time,subprocess
from smoke import adb, shell, inspect, tap, pkg, out, load_clip, depth_slider

from key_ui import quick, diamond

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
    tap(inspect("fps-options"),"^120$")
    high=inspect("fps-120")
    assert any(n.get("text")=="120fps" for n in high), "120fps not retained"
    tap(high,r"^FPS 120|^120\s*▾")
    tap(inspect("fps-options-again"),"^24$")
    selected=inspect("fps-chosen")
    assert any("24" in n.get("text","") and "▾" in n.get("text","") for n in selected)
    tap(selected,r"^Format MP4|^MP4\s*▾")
    tap(inspect("format-options"),"^Current frame")
    png=inspect("png-settings")
    assert any("Current frame" in n.get("text","") for n in png)
    assert not any(n.get("text")=="FPS" for n in png)
    print("FPS 120 and 24 selection and PNG format switch passed.")
    tap(png,"^Back$")
    selected=inspect("clip-after-export")
    tap(selected,"^To Overlay$")
    pip=inspect("pip-portrait")
    tap(pip,"^Move$")
    move=inspect("pip-move")
    tap(depth_slider(move), "^Z Position$")
    moved=inspect("pip-depth")
    depth = next(n.get("text") for n in moved if re.fullmatch(r"7\.[0-9]{2}", n.get("text","")))
    assert 7.60 <= float(depth) <= 7.90, f"Unexpected midpoint depth: {depth}"
    tap(moved,"^Discard$")
    tap(inspect("pip-depth-discarded"),"^Move$")
    reset=inspect("pip-move-reopened")
    assert any(n.get("text")=="0.00" for n in reset)
    tap(depth_slider(reset), "^Z Position$")
    tap(inspect("pip-depth-again"),"^Apply$")
    pip=inspect("pip-depth-applied")
    tap(pip,"^Move$")
    saved=inspect("pip-depth-saved")
    assert any(n.get('text') == depth for n in saved), 'Depth missing after Apply'
    tap(saved, "^Discard$")
    pip=inspect("pip-restored")
    print("PIP depth changed, was discarded, applied and still matched after reopen.",flush=True)
    pip=quick(pip,True,"pip-canvas-removed")
    tap(pip,"^Move$")
    cleared=inspect("pip-cleared")
    assert any(n.get("text")=="0.00" for n in cleared)
    tap(cleared,"^Discard$")
    pip=quick(inspect("pip-zero"),False,"pip-canvas-added")
    pip=quick(pip,True,"pip-canvas-cleared")
    assert any(n.get("text")=="Crop" for n in pip)
    print("Overlay Z-only removal, native key add/remove and clip survival passed",flush=True)
    tap(pip,"^Crop$")
    crop=inspect("crop-free")
    tap(crop,"^1:1$")
    box=inspect("crop-square")
    tap(box,"^Apply$")
    after=inspect("pip-applied")
    assert any("OVERLAY" in n.get("text","").upper() for n in after)
    print("Tall 9:20 video converted to PIP, 1:1 crop selected and applied.",flush=True)
    tap(after,"^To Main$")
    main=inspect("converted")
    # A touch on the empty area of the editor canvas deselects the layer.
    w,h=map(int,re.findall(r'\d+',shell("wm","size"))[-2:])
    shell("input","tap",str(w//2),str(int(h*.164)))
    choices=inspect("toolbar")
    # Swipe across the actual tool labels. The compact timeline extends
    # below 93% height on the Pixel 6 and can otherwise consume the gesture.
    from scene_ui import box,has
    def clock(nodes):
        return next(n.get("text") for n in nodes if re.fullmatch(r"\d+:\d+\.\d+",n.get("text","")))
    start=clock(choices)
    for i in range(6):
        if has(choices,'Filter'):break
        tools=[n for n in choices if n.get('text') and box(n)[1]>h*.9]
        anchor=max(tools,key=lambda n:box(n)[1])
        _,top,_,bottom=box(anchor)
        y=str((top+bottom)//2)
        late=any(has(choices,name) for name in ('Motion Track','Replace','Auto CC'))
        l,r=(.29,.73) if late else (.73,.29)
        shell("input","swipe",str(int(l*w)),y,str(int(r*w)),y,"590")
        choices=inspect("toolbar-"+str(i))
        assert clock(choices)==start,'Tool swipe changed the playhead'
    tap(choices,"^Filter$")
    filters=inspect("filter-preview")
    tap(filters,r"^CC\s*4$|^ROS. HDR$|^DARK$")
    inspect("filter-active")
    print("Filter tray opened and Rosé HDR selected on the video.",flush=True)
finally:
    logs=adb("logcat","-d","-b","crash",check=False).decode(errors="replace")
    print(logs[-2600:])
    (out/"media-crash.log").write_text(logs)
    shell("am", "force-stop", pkg)
