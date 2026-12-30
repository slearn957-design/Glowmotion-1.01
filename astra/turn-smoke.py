"""Point the live camera at six synthetic walls. Read the actual phone pixels
at the centre of the canvas and compare them to the signed MP4 encode.
"""
import os,pathlib,re,shutil,subprocess
os.environ['ASTRA_CAPTURE_DIR']='turn'
from smoke import adb,shell,inspect,tap,load_clip,pkg,out
from scene_ui import W,H,frame,red,blue,add,toolbar,away,click,exact,has,box
from key_ui import diamond

def field(nodes,name,value):
    for retry in range(3):
        n=next(n for n in nodes if 'EditText' in n.get('class','')
               and (not name or n.get('content-desc')==name))
        x,y,r,b=box(n)
        shell('input tap %d %d && input keyevent 123 67 67 67 67 67 67 67 67 67 && input text %s'%
              ((x+r)//2,(y+b)//2,value))
        nodes=inspect('field-'+name+'-'+str(value)+'-'+str(retry))
        result=next(n.get('text','') for n in nodes if 'EditText' in n.get('class','')
                    and (not name or n.get('content-desc')==name))
        try:
            if float(result.replace('−','-'))==float(value):return nodes
        except ValueError:pass
    raise AssertionError(('Input',name,result,value))

def axis(panel,name,value):
    label=next(n for n in panel if re.fullmatch(name+r' +[-−]?[0-9.]+°?',n.get('text','')))
    tap([label],'.+')
    editor=field(inspect('numeric-'+name),'',value)
    result=click(editor,'Apply',name+str(value))
    assert has(result,'− Key')
    label=next(n.get('text') for n in result if re.fullmatch(name+r' +[-−]?[0-9.]+°?',n.get('text','')))
    assert float(label.split()[-1].replace('−','-').strip('°'))==value,label
    return result

def wall(index):
    path=out/('wall%d.png'%index)
    adb('pull','/data/local/tmp/glowtest/face-%d.png'%index,str(path))
    return path

def side(node,name,index,offset,angle,sign=1):
    tools=exact(add(node,name,wall(index)),5)
    xyz=click(tools,'3D Move',name+'-xyz')
    xyz=field(xyz,offset,sign*1000)
    tap(xyz,'^Position.*Rotation$')
    angles=field(inspect(name+'-angles'),angle,sign*90)
    tools=click(angles,'Apply',name+'-confirmed')
    click(tools,'Apply',name+'-keyed')
    return away(name+'-complete')

def check(index):
    pixels=frame()
    expected=frames[index]
    for dx,dy in ((-7,0),(7,0),(0,-7),(0,7),(0,0)):
        actual=pixels(W//2+dx,mid+dy)
        assert max(abs(a-b) for a,b in zip(expected,actual))<36,(index,expected,actual,mid)
    print("Editor turn, direction",index,"matched encoded RGB",expected,flush=True)

try:
    decoder=shutil.which('ffmpeg')
    if not decoder:
        import imageio_ffmpeg
        decoder=imageio_ffmpeg.get_ffmpeg_exe()
    raw=subprocess.check_output([decoder,'-v','error','-i','smoke/directions.mp4',
        '-fps_mode','passthrough','-f','rawvideo','-pix_fmt','rgb24','-'])
    frames=[]
    for i in range(7):
        start=((12*i+5)*360*640+320*360+180)*3
        frames.append(tuple(raw[start:start+3]))
    assert len(raw)==84*360*640*3
    del raw
    first=load_clip(str(wall(0)),'ViewFront')
    click(exact(click(first,'Move','front'),10),'Apply','front-placed')
    behind=exact(add(away('front-ready'),'ViewRear',wall(2)),1)
    click(behind,'Apply','rear-placed')
    ready=side(away('rear-ready'),'ViewRight',1,'X','Yaw')
    ready=side(ready,'ViewDown',4,'Y','Pitch')
    ready=side(ready,'ViewLeft',3,'X','Yaw',-1)
    ready=side(ready,'ViewUp',5,'Y','Pitch',-1)
    camera=click(toolbar(ready,'Camera'),'Camera','camera')
    move=click(camera,'Move','camera-move')
    move=axis(move,'Z',5)
    pixels=frame()
    rows=[y for y in range(H//9,round(.58*H)) if blue(pixels(W//2,y))]
    assert len(rows)>30,('Camera cannot see Z=10 from Z=5',len(rows))
    mid=(rows[0]+rows[-1])//2
    check(0)
    # Orbit around the blue wall at Z=10 from Z=5. The eye moves behind
    # the wall and sees its back. Turning in place instead must see red.
    pivot=axis(click(move,'Pivot','orbit-pivot'),'Pivot Z',10)
    orbit=axis(click(pivot,'Orbit','orbit'),'Orbit pan',180)
    check(0)
    straight=axis(orbit,'Orbit pan',0)
    panel=click(straight,'Turn','rotation')
    for yaw,index in [(90,1),(180,2),(270,3),(360,4)]:
        panel=axis(panel,'Yaw',yaw)
        check(index)
    panel=axis(panel,'Pitch',-90)
    check(6)
    panel=axis(panel,'Pitch',90)
    check(5)
    applied=click(panel,'Apply','live-commit')
    diamond(applied,True)
    check(5)
    undone=click(applied,'Undo','restore')
    diamond(undone,False)
    check(2)
    redone=click(undone,'Redo','saved')
    diamond(redone,True)
    check(5)
    print('Object XYZ, orbit, yaw, pitch, six directions, key, undo and redo passed.',flush=True)
    # A Null rotating the six surfaces around Z swaps the top and bottom
    # walls. The camera remains outside the group and is still looking down.
    blank=away('no-shot')
    group=click(toolbar(blank,'Null'),'Null','add-parent')
    members=click(group,'Layers','walls')
    linked=[n for n in members if re.match(r'^Overlay \d+ ',n.get('text',''))]
    assert len(linked)==6,len(linked)
    for n in linked:
        assert n.get('enabled')=='true' and n.get('checked')=='false'
        tap([n],'^Overlay ')
    group=click(members,'Apply','linked')
    check(5)
    null=click(group,'Move','parent-move')
    rolled=axis(click(null,'Position','group-angles'),'Roll',180)
    check(6)
    done=click(rolled,'Apply','rolled')
    diamond(done,True)
    check(6)
    original=click(done,'Undo','undo-roll')
    check(5)
    click(original,'Redo','redo-roll')
    check(6)
    print('Null rotation swapped the visible surfaces under an independent camera, including undo/redo.',flush=True)
finally:
    shell('am','force-stop',pkg)
