"""Open an encoded synthetic clip as Primary Video and move a still through it.
The video was made in this APK. Read the actual Android surface at playback."""
import os,pathlib,time
os.environ["ASTRA_CAPTURE_DIR"]="movie"
from smoke import adb,shell,inspect,tap,pkg,load_clip,out
from scene_ui import W,H,has,click,away,toolbar,add,frame,blue,red,blueCenter,exact

try:
    root=pathlib.Path('smoke')
    card=out/'still.png'
    adb('pull','/data/local/tmp/glowtest/near.png',str(card))
    loaded=load_clip(str(root/'cross.mp4'),'AstraMovingCard')
    assert has(loaded,'Move')
    camera=click(toolbar(away('all'),'Camera'),'Camera','camera')
    assert has(camera,'Camera track')
    canvas=blueCenter()
    moved=add(away('add-overlay'),'NearStill',card)
    # The built-in Camera starts at Z=-5. The untouched main must be at
    # Z=0. Positive Z hides the PIP. Negative Z brings it back.
    moved=exact(moved,1)
    mid=blueCenter()
    def check(y,predicate,what):
        read=frame()
        p=[read(W//2+dx,y) for dx in (-3,0,3)]
        assert all(predicate(c) for c in p),(what,p)
        print(what,"passed",flush=True)
    check(mid,blue,'Video in front')
    moved=exact(moved,-1)
    check(mid,red,'Still in front')
    moved=exact(moved,1)
    check(mid,blue,'Video back in front')
    click(moved,'Apply','saved')
    play=away('play')
    check(canvas,blue,'Unselected composite')
    tap(play,'^Play Control$')
    # Decode continuous display changes independently of accessibility dumps.
    # Keep the samples in the runner workspace only.
    start=time.monotonic()
    seen=['blue']
    while time.monotonic()-start<5:
        read=frame()
        pixel=read(W//2,canvas)
        color='blue' if blue(pixel) else 'red' if red(pixel) else None
        if color and color!=seen[-1]:
            seen.append(color)
            if seen==['blue','red','blue']:break
    assert seen==['blue','red','blue'],seen
    assert shell('pidof',pkg)
    print('Real playback and two live main/PIP crossings agreed with the synthetic MP4.',flush=True)
finally:
    shell('am','force-stop',pkg)
