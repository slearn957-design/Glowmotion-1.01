"""Add the moving image first. Check visibility with the back image selected,
at a nonzero edit time and when scrubbing saved 3D keys. Synthetic images only.
"""
import os,pathlib,subprocess,time,re
os.environ['ASTRA_CAPTURE_DIR']='reverse'
from smoke import adb,shell,inspect,tap,load_clip,pkg,out
from scene_ui import W,H,frame,red,blue,add,toolbar,away,click,exact,has,box,rail,absolute
from key_ui import diamond

def middle():
    read=frame()
    rows=[y for y in range(H//9,round(H*.57)) if red(read(W//2,y))]
    assert len(rows)>20,('Red card height',len(rows))
    return (rows[-1]+rows[0])//2

def sample(mid,label,window=False):
    read=frame()
    assert all(red(read(W//2+dx,mid)) for dx in (-3,0,3)),(label,'centre',read(W//2,mid))
    if window:
        line=[x for x in range(W//4,W*3//4) if red(read(x,mid))]
        assert len(line)>20
        size=line[-1]-line[0]+1
        # Slot was cut at x=135..147 in a 240 px image. Verify both
        # sides stay opaque and only the slot reveals the blue surface.
        values=[read(W//2+round(size*dx/240),mid) for dx in (8,19,21,23,33)]
        assert red(values[0]) and red(values[4]) and all(blue(p) for p in values[1:4]),(label,values)
    print(label,'opaque centre and alpha checks passed' if window else 'opaque centre passed',flush=True)

def go(nodes,seconds):
    cam=click(nodes,'Camera track','camera-row')
    panel=click(cam,'Move','camera-position')
    tap(panel,r'^\d+\.\d+s$')
    prompt=inspect('time')
    field=next(n for n in prompt if "EditText" in n.get("class",""))
    tap([field],'.+')
    shell('input keyevent 123 67 67 67 67 67 67 67 67 && input text %.3f'%seconds)
    tap(inspect('seek-entry'),'^Seek$')
    seek=inspect('seek')
    assert has(seek,'%.3fs'%seconds)
    click(seek,'Apply','time-applied')
    return away('clear-camera')

def handle(nodes):
    return box(next(n for n in nodes if n.get("content-desc")=="Trim Overlay Start"))[1]

try:
    files=[]
    for name in ('moving','fixed'):
        image=out/(name+'.png')
        adb('pull','/data/local/tmp/glowtest/'+name+'.png',str(image))
        files.append(image)
    loaded=load_clip(str(files[0]),'WindowCard')
    raised=exact(click(loaded,'Move','first-move'),5.44)
    moveY=middle()
    click(raised,'Apply','near-applied')
    cam=click(toolbar(away('first-deselected'),'Camera'),'Camera','add-camera')
    assert has(cam,'Camera track')
    picker=away('camera-deselected')
    canvasY=middle()
    second=add(picker,'SolidBlue',files[1])
    far=exact(second,15)
    sample(moveY,'blue selected behind red',True)
    saved=click(far,'Apply','far-applied')
    secondY=handle(saved)
    at=go(saved,.10)
    assert has(at,'00:00.10')
    sample(canvasY,'neither selected at 100ms',True)
    shell('input','tap',str(W//2),str(canvasY))
    selected=inspect('front-selected')
    firstY=handle(selected)
    assert firstY!=secondY,('Same PIP selected after changing visible depth',firstY,secondY)
    print("Timeline positions of red and blue",firstY,secondY,flush=True)
    moved=click(selected,'Move','red-reopened')
    assert has(moved,'5.44'),'Tap picked the occluded plane'
    sample(moveY,'red selected',True)
    left,right,y=rail(moved)
    drag=subprocess.Popen(['adb','shell','input','swipe',str(right-3),str(y),str(max(1,left-48)),str(y),'2200'])
    time.sleep(1.4)
    sample(moveY,'live inward crossing')
    assert drag.wait(timeout=8)==0
    moved=inspect('near-clip')
    assert has(moved,'-4.50') or has(moved,'−4.50')
    sample(moveY,'nearest point')
    for z in (-.68,3.27):
        moved=exact(moved,z)
        sample(moveY,'return %.2f'%z)
    moved=absolute(moved,1,'beyond')
    assert blue(frame()(W//2,moveY)),'Z=20 did not reveal the fixed layer'
    last=click(moved,'Apply','key-retained')
    diamond(last,True)
    tap(last,'^Previous Point / Keyframe')
    earlier=inspect('first-key')
    assert has(earlier,'00:00.00')
    sample(canvasY,'seek to first key',True)
    tap(earlier,'^Next Point / Keyframe')
    later=inspect('next-key')
    assert has(later,'00:00.10')
    assert blue(frame()(W//2,canvasY))
    print('Reversed insertion order, 100ms Move, alpha, both selections and seek passed',flush=True)
finally:
    shell('am','force-stop',pkg)
