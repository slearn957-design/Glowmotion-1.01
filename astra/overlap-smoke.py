"""Exercise the real picker, two PIP tracks and Move on a disposable API 35 phone."""
import os,re,struct,time,subprocess,tempfile,pathlib
os.environ["ASTRA_CAPTURE_DIR"]="overlap"
from smoke import adb,shell,inspect,tap,editor,pkg,out,load_clip,depth_slider

W,H=map(int,re.findall(r'\d+',shell('wm','size'))[-2:])
def has(nodes,label):
    return any(label in (n.get('text'),n.get('content-desc')) for n in nodes)
def click(nodes,label,step):
    tap(nodes,'^'+re.escape(label)+'$')
    return inspect(step)
def away(step):
    shell("input","tap",str(W//18),str(H//4))
    return inspect(step)
def box(n):
    return list(map(int,re.findall(r'\d+',n.get('bounds'))))
def toolbar(nodes,label):
    for attempt in range(4):
        if has(nodes,label):return nodes
        # Use the bottom tool bounds even if a partially scrolled row is restored.
        bar=next(n for n in nodes if n.get('text') and box(n)[1]>H*.89)
        _,a,_,b=box(bar)
        y=str((a+b)//2)
        shell('input','swipe',str(W//8),y,str(W*7//8),y,'400')
        nodes=inspect('start-'+str(attempt))
    raise AssertionError('missing tool '+label)

def add(nodes,name,src):
    dest='/sdcard/Download/'+name+'.png'
    adb("push",str(src),dest)
    shell("am","broadcast","-a","android.intent.action.MEDIA_SCANNER_SCAN_FILE","-d","file://"+dest)
    time.sleep(1)
    picker=click(toolbar(nodes,'Overlay'),'Overlay','chooser-'+name)
    if not any(name in str(n.attrib) for n in picker):
        tap(picker,'Show roots|Open navigation drawer|Show storage')
        tap(inspect('roots-'+name),'Downloads')
        picker=inspect('files-'+name)
    tap(picker,'^'+name)
    time.sleep(3)
    nodes=inspect('import-'+name)
    assert has(nodes,'Move'),'PIP not selected'
    return click(nodes,'Move','move-'+name)

def frame():
    raw=adb("exec-out","screencap")
    w,h,fmt,_=struct.unpack_from("<4I",raw)
    assert (w,h)==(W,H) and fmt in (1,2,5)
    def rgb(x,y):
        off=16+4*(w*y+x)
        p=raw[off:off+3]
        return tuple(p[::-1] if fmt==5 else p)
    return rgb
def blue(p):
    return p[2]>170 and p[0]<80 and p[1]<150
def red(p):
    return p[0]>160 and p[1]<110 and p[2]<110

def rail(nodes):
    x,y,r,b=box(depth_slider(nodes)[0])
    return x,r,(b+y)//2
def absolute(nodes,pos,label):
    x,r,y=rail(nodes)
    shell("input","tap",str(max(x+1,min(r-1,round(x+(r-x)*pos)))),str(y))
    return inspect(label)
def blueCenter():
    pixel=frame()
    column=[y for y in range(H//9,round(H*.57)) if blue(pixel(W//2,y))]
    assert len(column)>12,('blue missing',len(column))
    return (column[0]+column[-1])//2
def exact(nodes,value):
    n=next(n for n in nodes if re.fullmatch(r'[-−]?[0-9]+[.][0-9]{2}',n.get('text','')))
    tap([n],'.+')
    popup=inspect('input-'+str(value))
    field=next(n for n in popup if 'EditText' in n.get('class',''))
    tap([field],'.+')
    shell('input','keyevent','123')
    for i in field.get('text'):shell('input','keyevent','67')
    shell('input','text',str(value))
    tap(inspect('typed-'+str(value)),'^Apply$')
    result=inspect('exact-'+str(value))
    assert has(result,'%.2f'%value),value
    return result
def turn(nodes,yaw):
    panel=click(nodes,'3D Move','object-panel')
    tap(panel,'^Position.*Rotation$')
    controls=inspect('object-axes')
    boxYaw=next(n for n in controls if n.get('content-desc')=='Yaw')
    tap([boxYaw],'^Yaw$')
    shell('input','keyevent','123')
    for _ in boxYaw.get('text'):shell('input','keyevent','67')
    shell('input','text',str(yaw))
    preview=inspect('angle')
    assert any(n.get('text')==str(yaw) for n in preview)
    tap(preview,'^Apply$')
    return inspect('angle-saved')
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
        angle=turn(moved,45)
        pixels=frame()
        spread=[x for x in range(int(.40*W),int(.60*W)) if blue(pixels(x,mid)) or red(pixels(x,mid))]
        assert len(spread)>=12
        diff=max(3,(spread[-1]-spread[0])//5)
        left,right=pixels(W//2-diff,mid),pixels(W//2+diff,mid)
        print('Live tilted overlap left and right',left,right,flush=True)
        assert blue(left) and red(right),(left,right)
        saved=click(angle,'Apply','angle-final')
        tap(saved,'^Fullscreen Toggle Button$')
        fullscreen=inspect('full')
        pixels=frame()
        assert blue(pixels(W//2-diff,H//2)) and red(pixels(W//2+diff,H//2))
        print('Real Move and fullscreen show opposite sides of two intersecting PIPs',flush=True)
finally:
    shell('am','force-stop',pkg)
