"""Exercise the actual PIP selection and dial with generated cards. API 35 only."""
import os,subprocess,time
os.environ['ASTRA_CAPTURE_DIR']='selection'
from smoke import adb,shell,inspect,tap,load_clip,pkg,out
from scene_ui import W,H,frame,red,blue,add,toolbar,away,click,exact,has,box,blueCenter

def field(nodes,name,value):
    for attempt in range(3):
        n=next(n for n in nodes if n.get('content-desc')==name and 'EditText' in n.get('class',''))
        l,t,r,b=box(n)
        shell('input tap %d %d && input keyevent 123 67 67 67 67 67 67 67 67 67 && input text %s'%
              ((l+r)//2,(t+b)//2,value))
        nodes=inspect('entered-'+name+'-'+str(value)+'-'+str(attempt))
        text=next(n.get('text') for n in nodes if n.get('content-desc')==name and 'EditText' in n.get('class',''))
        try:
            if float(text.replace('−','-'))==float(value):return nodes
        except ValueError:pass
    raise AssertionError(('input',name,value,text))

def switch(nodes,label):
    tab=next(n for n in nodes if '•' in n.get('text','') and 'Position' in n.get('text',''))
    tap([tab],'.+')
    result=inspect(label)
    header=next(n for n in result if '•' in n.get('text','') and 'Position' in n.get('text',''))
    assert tab.get('text')!=header.get('text')
    top=box(header)[1]
    print('3D panel starts at',top,'of',H,flush=True)
    assert top>H*.52,('keyboard still covers preview',top)
    return result

def extent(points):
    if not points:return None
    x,y=zip(*points)
    return min(x),min(y),max(x),max(y)

def evidence(label):
    rgb=frame()
    # Blue is the stationary second object. The selection should be on the
    # smaller red plane on its left, never across both or over the blue.
    rows=[y for y in range(H//9,round(.55*H)) if blue(rgb(W//2,y))]
    assert len(rows)>W*.05,(label,'stationary card partially covered',len(rows))
    mid=(rows[0]+rows[-1])//2
    ink=[];handles=[]
    for y in range(mid-W//9,mid+W//9):
        for x in range(W//5,7*W//10):
            pixel=rgb(x,y)
            if red(pixel):ink.append((x,y))
            a,g,b=pixel
            if a<100 and g>133 and b>145 and g>.7*b:handles.append((x,y))
    media=extent(ink)
    marks=extent(handles)
    print('Selection pixels',label,'red',media,len(ink),'cyan',marks,len(handles),'blue centre',W//2,mid,flush=True)
    assert media and marks and len(ink)>45 and len(handles)>12,label
    l,t,r,b=media
    u,v,w,h=marks
    assert r<W*.465 and w<W*.48,(label,'wrong layer',media,marks)
    pad=max(12,W*.018)
    assert abs(l+r-u-w)<2*pad and abs(t+b-v-h)<2*pad,(label,'centre',media,marks)
    assert u<=l+pad and w>=r-pad and v<=t+pad and h>=b-pad,(label,'coverage',media,marks)
    assert w-u<r-l+W*.065 and h-v<b-t+W*.065,(label,'oversize',media,marks)
    for side in (l,r):
        assert any(abs(x-side)<=2*pad for x,y in handles),(label,'side',side)
    return media

def scrub(panel,name):
    dial=next(n for n in panel if n.get('content-desc')=='3D '+name)
    l,t,r,b=box(dial)
    x=(l+r)//2;y=(t+b)//2
    drag=subprocess.Popen(['adb','shell','input','swipe',str(x),str(y),str(x-round((r-l)*.075)),str(y),'2700'])
    time.sleep(1.75)
    try:
        assert drag.poll() is None,'missed the drag'
        evidence('dragging '+name)
    finally:
        assert drag.wait(timeout=10)==0
    result=inspect('swiped-'+name)
    value=next(n.get('text') for n in result if n.get('content-desc')==name and 'EditText' in n.get('class',''))
    assert abs(float(value.replace('−','-')))>15,(name,value)
    return result

try:
    assert shell('getprop','ro.build.version.sdk')=='35'
    for name in ('far','near'):
        adb('pull','/data/local/tmp/glowtest/'+name+'.png',str(out/(name+'.png')))
    first=load_clip(str(out/'far.png'),'CentreCard')
    blueMove=exact(click(first,'Move','stationary'),15)
    blueCenter()
    click(blueMove,'Apply','blue-saved')
    camera=click(toolbar(away('blue-clear'),'Camera'),'Camera','camera')
    assert has(camera,'Camera track')
    redMove=exact(add(away('camera-clear'),'SideCard',out/'near.png'),15)
    xyz=click(redMove,'3D Move','position')
    xyz=field(xyz,'X',-round(.56*W))
    panel=switch(xyz,'angles')
    flat=evidence('flat')
    panel=scrub(panel,'Pitch')
    pitched=evidence('pitch')
    assert pitched[3]-pitched[1]<.85*(flat[3]-flat[1]),(flat,pitched)
    panel=scrub(panel,'Yaw')
    evidence('two axes')
    panel=field(panel,'Pitch',-157.8)
    panel=field(panel,'Yaw',-23.3)
    panel=switch(panel,'rear-position')
    evidence('rear')
    move=click(panel,'Apply','rotate-saved')
    evidence('saved')
    xyz=field(click(move,'3D Move','move-again'),'X',-round(.40*W))
    xyz=switch(xyz,'translated-rotation')
    shifted=evidence('translated')
    assert shifted[0]>flat[0]+W*.015,(shifted,flat)
    move=click(xyz,'Cancel','cancel-move')
    restored=evidence('cancelled')
    assert restored[0]<shifted[0]-W*.015,(restored,shifted)
    click(move,'Apply','accept')
    evidence('timeline')
    print('Selected card, active pitch and yaw drags, rear, translation, Cancel and Apply passed.',flush=True)
finally:
    shell('am','force-stop',pkg)
