"""Press the visible Effects tiles in the real Android editor on a synthetic video."""
import os
import re
import time
from pathlib import Path
os.environ['ASTRA_CAPTURE_DIR']='effects/ui'
from smoke import shell,inspect,tap,load_clip,pkg
from scene_ui import W,H,box,has,click,frame

root=Path('smoke/effects')
names=(root/'fxnames.txt').read_text().splitlines()
def reveal(nodes):
    for i in range(5):
        if has(nodes,'Effects'):return nodes
        late=any(has(nodes,n) for n in ('Auto CC','Replace','Motion Track'))
        a,b=(.28,.72) if late else (.72,.28)
        shell('input','swipe',str(round(a*W)),str(round(.96*H)),str(round(b*W)),str(round(.96*H)),'600')
        nodes=inspect('toolbar-'+str(i))
    raise AssertionError('Effects missing on selected clip')

def pixels():
    rgb=frame()
    # Sample inside the portrait canvas, away from the header, handles and timeline.
    return [v for x in range(round(W*.41),round(W*.59),6)
            for y in range(round(H*.19),round(H*.35),7) for v in rgb(x,y)]

def delta(a,b):
    return round(sum(abs(x-y) for x,y in zip(a,b))/len(a),2)

def tiles(nodes):
    return {n.get('text'):box(n) for n in nodes if n.get('text') in names and box(n)[1]>H*.44
            and box(n)[3]-box(n)[1]>=12}

def scroll(nodes):
    lower=[box(n) for n in nodes if n.get('scrollable')=='true' and box(n)[1]>.44*H]
    if lower:
        x,y,r,b=max(lower,key=lambda p:(p[3]-p[1])*(p[2]-p[0]))
    else:
        rect=list(tiles(nodes).values())
        if not rect:raise AssertionError('No accessible tile or grid')
        x,y,r,b=0,min(q[1] for q in rect)-H*.035,W,max(q[3] for q in rect)
    shell('input','swipe',str(int((x+r)*.5)),str(round(b-.08*(b-y))),
          str(int((x+r)*.5)),str(round(y+.26*(b-y))),'550')

clip=load_clip(str(root/'fxinput.mp4'),'MotionChart')
grid=click(reveal(clip),'Effects','effects-menu')
if has(grid,'Back to Effects'):grid=click(grid,'Back to Effects','to-grid')
# Android 15 can return one or two transitional black frames immediately after the
# effects sheet opens. Settle and retry before declaring the preview empty.
baseline=[]
for attempt in range(8):
    baseline=pixels()
    if max(baseline)-min(baseline)>145:
        break
    time.sleep(.75)
assert max(baseline)-min(baseline)>145,'Empty preview'
seen=set()
tested={}
scrolls=0
while len(tested)<len(names) and scrolls<96:
    page=tiles(grid)
    seen.update(page)
    visible=[k for k in names if k in page and k not in tested]
    if not visible:
        scroll(grid)
        scrolls+=1
        nxt=inspect('grid-'+str(scrolls))
        if page==tiles(nxt):break
        grid=nxt
        continue
    name=visible[0]
    position=names.index(name)+1
    print('FX UI tap',position,name,page[name],flush=True)
    tap(grid,'^'+re.escape(name)+'$')
    panel=inspect('panel-'+str(position))
    if position<=18:
        # The 17 authored styles and Camera Shake now have a timed editor.
        # The Cancel button must return to the grid without committing a strip.
        assert has(panel,'Cancel') and has(panel,'Apply'),name
        assert all(has(panel,label) for label in ('0.5 s','1 s','2 s','5 s')),name
        timed=[n for n in panel if n.get('content-desc','').startswith('Shake range ')]
        assert len(timed)==1,name
        present=any(n.get('text','').startswith('Start ') and 'End ' in n.get('text','') for n in panel)
        assert present,name
        tested[name]=present
        print('FX timed panel',name,timed[0].get('content-desc'),'paused pixel delta',delta(baseline,pixels()),flush=True)
        grid=click(panel,'Cancel','return-'+str(position))
        assert not any(n.get('content-desc','').startswith('Shake strip ') for n in grid)
        assert shell('pidof',pkg)
        continue
    if not has(panel,'Back to Effects') and name in tiles(panel):
        # Retry a partially clipped label only if the grid is still open.
        l,t,r,b=tiles(panel)[name]
        shell('input','tap',str((l+r)//2),str((t+b)//2))
        panel=inspect('panel-retry-'+str(position))
    if not has(panel,'Back to Effects'):
        print('FX UI no adjustment',name,flush=True)
        tested[name]=False
        if not tiles(panel):break
        grid=panel
        continue
    present=any(has(panel,c) for c in ['Effect Intensity','Blurness','Shake Intensity'])
    tested[name]=present
    grid=click(panel,'Back to Effects','return-'+str(position))
    print('FX UI result',position,name,'adjustment',present,'paused pixel delta',delta(baseline,pixels()),flush=True)
    assert shell('pidof',pkg)
print('FX UI summary',len(seen),'visible',sum(tested.values()),'adjustable',
      [n for n in names if not tested.get(n)],flush=True)
assert sum(tested.values())==len(names)
