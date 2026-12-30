"""Exercise the real picker, two PIP tracks and Move on a disposable API 35 phone."""
import os,time,subprocess,tempfile,pathlib
os.environ["ASTRA_CAPTURE_DIR"]="overlap"
from smoke import adb,shell,inspect,tap,pkg,load_clip

from scene_ui import (W,H,has,click,away,toolbar,add,frame,blue,red,rail,
                      absolute,blueCenter,exact,turn)

def center(expect,label):
    pixels=frame()
    sample=[pixels(W//2+dx,mid+dy) for dx,dy in ((0,0),(6,0),(-6,0),(0,6),(0,-6))]
    print(label,'five central pixels',sample,flush=True)
    assert all(expect(p) for p in sample),(label,sample)

try:
    with tempfile.TemporaryDirectory() as temp:
        paths={}
        for name in ["near","far"]:
            paths[name]=pathlib.Path(temp)/(name+".png")
            adb("pull","/data/local/tmp/glowtest/"+name+".png",str(paths[name]))
        loaded=load_clip(str(paths["far"]),"BlueSquare")
        first=exact(click(loaded,'Move','blue-move'),15)
        moveMid=blueCenter()
        normal=click(first,'Apply','fixed')
        allrows=toolbar(away('layers'),'Camera')
        cam=click(allrows,'Camera','camera')
        assert has(cam,'Camera track')
        mid=blueCenter()
        center(blue,'fixed row alone')
        second=add(away('add-red'),'RedSquare',paths['near'])
        canvasMid=mid
        mid=moveMid
        center(red,'new row at zero')
        second=absolute(second,1,'behind')
        center(blue,'Z=20 behind Z=15')
        second=exact(second,5.44)
        center(red,'positive')
        x,r,y=rail(second)
        drag=subprocess.Popen(["adb","shell","input","swipe",str(r-2),str(y),str(x+2),str(y),"2100"])
        time.sleep(1.1)
        center(red,'during gesture')
        assert drag.wait(timeout=8)==0
        second=inspect("nearest")
        assert has(second,'-4.50') or has(second,'−4.50')
        center(red,'nearest')
        for pos in (-.68,3.27):
            second=exact(second,pos)
            center(red,'reversing')
        result=click(second,'Apply','applied')
        mid=canvasMid
        center(red,'saved')
        unselected=away('saved-unselected')
        center(red,'unselected')
        print("Signed editor two PIP photos and live Z gesture passed",flush=True)
        # Re-select the large foreground photo in the canvas. A second pass
        # verifies an actual intersection in the hardware-rendered editor.
        shell('input','tap',str(W//2),str(mid))
        selected=inspect('reselected')
        if not has(selected,'Move') or not has(selected,'Trim Overlay Start'):
            raise AssertionError('Unable to reselect PIP from the canvas')
        moved=click(selected,'Move','move-saved')
        assert has(moved,'3.27'),'Tap selected the occluded photo'
        moved=exact(moved,15)
        mid=moveMid
        shell("setprop","log.tag.AstraDepth","DEBUG")
        angle=turn(moved,45)
        pixels=frame()
        spread=[x for x in range(int(.40*W),int(.60*W)) if blue(pixels(x,mid)) or red(pixels(x,mid))]
        assert len(spread)>=12
        diff=max(3,(spread[-1]-spread[0])//5)
        left,right=pixels(W//2-diff,mid),pixels(W//2+diff,mid)
        print('Live tilted overlap left and right',left,right,flush=True)
        inline=blue(left) and red(right)
        print("Tilted row sample classes", "".join("r" if red(pixels(x,mid)) else "b" if blue(pixels(x,mid)) else "." for x in range(W//4,W*3//4,8)),flush=True)
        saved=click(angle,'Apply','angle-final')
        tap(saved,'^Fullscreen Toggle Button$')
        fullscreen=inspect('full')
        pixels=frame()
        # Fullscreen has a header and a transport/timeline dock. Search
        # for the bounds of the synthetic cards within the content, instead
        # of assuming that the phone midpoint equals the viewport centre.
        bars=[n.get('bounds') for n in fullscreen if n.get('content-desc')=='Fullscreen Overlay Photo']
        rows=[y for y in range(H//7,round(H*.78),2)
              if any(blue(pixels(W//2+delta,y)) or red(pixels(W//2+delta,y)) for delta in (-5,5))]
        print('Fullscreen overlay bounds and painted rows',bars,len(rows),rows[:1],rows[-1:],flush=True)
        assert len(rows)>12,'Missing fullscreen images'
        cy=(rows[0]+rows[-1])//2
        width=[x for x in range(W//4,W*3//4) if blue(pixels(x,cy)) or red(pixels(x,cy))]
        assert len(width)>20 and abs((width[0]+width[-1])//2-W//2)<W*.025,width[::16]
        off=max(4,(width[-1]-width[0])//5)
        fullleft,fullright=pixels(W//2-off,cy),pixels(W//2+off,cy)
        print("Fullscreen tilted left and right",fullleft,fullright,flush=True)
        for dy in [-4,0,4]:
            assert blue(pixels(W//2-off,cy+dy)) and red(pixels(W//2+off,cy+dy)),(dy,fullleft,fullright)
        assert inline and blue(fullleft) and red(fullright),(left,right,fullleft,fullright)
        print('Real Move and fullscreen show opposite sides of two intersecting PIPs',flush=True)
finally:
    entries=shell('logcat','-d','-s','AstraDepth:D').splitlines()
    print("Depth passes",sorted(set(line.split("AstraDepth: ")[-1] for line in entries if "AstraDepth:" in line))[-12:],flush=True)
    shell('setprop','log.tag.AstraDepth','WARN')
    shell('am','force-stop',pkg)
