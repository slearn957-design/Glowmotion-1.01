"""Common gestures and pixel readback in the API 35 editor."""
import re,struct,time
from smoke import adb,shell,inspect,tap,depth_slider,choose_media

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
    choose_media(picker,name)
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
    return len(p)>=3 and p[2]>170 and p[0]<80 and p[1]<150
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
    # A launcher dialog can take the tap before the numeric editor opens.
    # Retry only if Move is still showing the original numeric control.
    if not any('EditText' in node.get('class','') for node in popup) and has(popup,'Z Position'):
        old=next(node for node in popup if node.get('text')==n.get('text'))
        tap([old],'.+')
        popup=inspect('reopen-input-'+str(value))
    for attempt in range(3):
        field=next(n for n in popup if 'EditText' in n.get('class',''))
        x,y,r,b=box(field)
        # Send a single uninterrupted edit, then read the EditText back.
        # The emulator can surface the launcher watchdog between commands.
        shell('input tap %d %d && input keyevent 123 67 67 67 67 67 67 67 67 && input text %s' %
              ((x+r)//2,(y+b)//2,float(value)))
        popup=inspect('typed-'+str(value)+'-'+str(attempt))
        actual=next(n.get('text','') for n in popup if 'EditText' in n.get('class',''))
        try:
            if float(actual.replace('−','-'))==float(value):break
        except ValueError:pass
    else:raise AssertionError(('Keyboard input',value,actual))
    tap(popup,'^Apply$')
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
