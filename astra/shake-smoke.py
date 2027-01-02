"""Run only on the clean Actions emulator. Drive the actual installed timeline."""
import os,re,time
os.environ['ASTRA_CAPTURE_DIR']='effects/controls'
from smoke import adb,shell,inspect,tap,load_clip,pkg
from scene_ui import W,H,box,has,click,away

def reveal(nodes,label):
    for i in range(7):
        if has(nodes,label):return nodes
        late=any(has(nodes,n) for n in ('Auto CC','Replace','Motion Track'))
        a,b=(.28,.72) if late else (.72,.28)
        shell('input','swipe',str(round(a*W)),str(round(.96*H)),str(round(b*W)),str(round(.96*H)),'600')
        nodes=inspect(label+'-scroll-'+str(i))
    raise AssertionError('Missing tool '+label)

def find(nodes,begin):
    return [n for n in nodes if n.get('content-desc','').startswith(begin)]

def interval(nodes):
    n,=find(nodes,'Shake range ')
    return list(map(int,re.findall(r'\d+',n.get('content-desc'))))

def strip(nodes,preset):
    items=find(nodes,'Shake strip '+preset+' ')
    assert items,'Missing shake strip '+preset
    return list(map(int,re.findall(r'\d+',items[0].get('content-desc'))))

def check_tools(nodes):
    for tool in ['Edit','Trim','Duplicate','Delete','Layers']:
        assert has(nodes,tool),tool
    for tool in ['Split','Adjustment','Keyframe','Crop']:
        assert not any(n.get('text')==tool and box(n)[1]>.89*H for n in nodes),tool

def drag(nodes,edge,dx,name):
    node,=find(nodes,'Shake range ')
    l,t,r,b=box(node)
    start,end,low,high=interval(nodes)
    d=int(re.findall(r'\d+',shell('wm','density'))[-1])/160
    width=(r-l-48*d)/(high-low)
    scale=lambda ms:l+24*d+(ms-low)*width
    x=scale(start)-8*d if edge==1 else scale(end)+8*d if edge==2 else scale((start+end)/2)
    y=str((t+b)//2)
    shell('input','swipe',str(round(x)),y,str(round(x+width*dx)),y,'480')
    result=inspect(name)
    a,z,_,_=interval(result)
    print('Drag',edge,start,end,'to',a,z)
    assert abs((a-start if edge!=2 else z-end)-dx)<160
    if edge==1:assert z==end
    elif edge==2:assert a==start
    else:assert z-a==end-start
    return result

def device_size():
    size=adb("exec-out","screencap","-p")
    import struct
    return struct.unpack_from('>II',size,16)

def lane_move(nodes,where,by,previous,title):
    # The synthetic clip opens at 100% horizontal zoom. The scroll origin
    # follows the playhead, with a ruler tick every 110dp.
    v,=find(nodes,'Shake strip Zoom Bounce ')
    _,t,_,b=box(v)
    width=110*int(re.findall(r'\d+',shell('wm','density'))[-1])/160
    x=W/2+width*where
    shell('input','swipe',str(round(x)),str((t+b)//2),str(round(x+by*width)),str((t+b)//2),'520')
    result=inspect(title)
    begin,end=strip(result,'Zoom Bounce')
    a,z=previous
    print('Lane change',title,(a,z),(begin,end),flush=True)
    if title=='move-strip':assert begin>a+100 and end-begin==z-a
    if title=='trim-left':assert begin>a+60 and end==z
    if title=='trim-right':assert end>z+80 and begin==a
    return result

def reopen(nodes):
    empty=away('shake-save')
    tap(empty,'^Back$')
    home=inspect('back-home')
    if not has(home,'RECENT PROJECTS') and has(home,'Save'):
        home=click(home,'Save','saved')
    assert has(home,'RECENT PROJECTS')
    time.sleep(2)
    shell('am','force-stop',pkg)
    shell('am','start','-W','-n',pkg+'/com.example.MainActivity')
    time.sleep(4)
    home=inspect('cold-home')
    tap(home,'^Untitled Project$')
    time.sleep(5)
    opened=inspect('cold-project')
    for name in ['Zoom Bounce','Vertical Glow']:
        assert strip(nodes,name)==strip(opened,name),name+' after process restart'
    print('SHAKE COLD REOPEN OK')

def layout(test):
    # Reopen a saved project on emulator-only screen configurations.
    shell('am','force-stop',pkg)
    shell('cmd','uimode','night','yes' if test!='landscape' else 'no')
    shell('wm','density','320')
    shell('wm','size','720x1280' if test!='landscape' else '1560x800')
    time.sleep(2)
    shell('am','start','-W','-n',pkg+'/com.example.MainActivity')
    time.sleep(4)
    home=inspect(test+'-home')
    tap(home,'^Untitled Project$')
    time.sleep(5)
    project=inspect(test+'-open')
    w,h=device_size()
    print('Layout',test,'actual pixels',w,h)
    assert (w>h)==(test=='landscape')
    # The scroll origin after reload can be zero, use the visible main
    # preview to return to the selected media's Effects picker.
    shell('input','tap',str(w//2),str(int(h*.27)))
    nodes=inspect(test+'-selected')
    for i in range(8):
        if has(nodes,'Effects'):break
        late=any(has(nodes,n) for n in ('Auto CC','Replace','Motion Track'))
        left,right=(.28,.72) if late else (.72,.28)
        shell('input','swipe',str(round(left*w)),str(round(.94*h)),str(round(right*w)),str(round(.94*h)),'600')
        nodes=inspect(test+'-swipe-'+str(i))
    grid=click(nodes,'Effects',test+'-grid')
    page=click(grid,'Vertical Glow',test)
    assert has(page,'Apply') and has(page,'Cancel')
    node,=find(page,'Shake range ')
    l,t,r,b=box(node)
    assert 0<=l<r<=w and 0<t<b<=h and r-l>=w*.35
    click(page,'Cancel',test+'-closed')
    print('SHAKE LAYOUT OK',test,w,h,box(node))

def run():
    assert shell('getprop','ro.build.version.sdk')=='35'
    clip=load_clip('smoke/effects/fxinput.mp4','ShakeChart')
    grid=click(reveal(clip,'Effects'),'Effects','selected-grid')
    page=click(grid,'Vertical Glow','time')
    assert has(page,'Apply') and has(page,'Cancel') and interval(page)[1]-interval(page)[0]==1000
    for text,ms in [('0.5 s',500),('1 s',1000),('5 s',5000),('2 s',2000)]:
        page=click(page,text,'quick-'+str(ms))
        s,e,_,_=interval(page)
        assert e-s==ms
    page=drag(page,0,1800,'move')
    page=drag(page,1,400,'left')
    page=drag(page,2,500,'right')
    a,b,_,_=interval(page)
    saved=click(page,'Apply','attached')
    check_tools(saved)
    assert strip(saved,'Vertical Glow')==[a,b]
    edit=click(saved,'Edit','edit')
    edit=click(edit,'0.5 s','draft')
    saved=click(edit,'Cancel','cancel')
    assert strip(saved,'Vertical Glow')==[a,b]
    trim=click(saved,'Trim','trim')
    trim=click(trim,'1 s','short')
    saved=click(trim,'Apply','trimmed')
    assert strip(saved,'Vertical Glow')==[a,a+1000]
    duplicated=click(saved,'Duplicate','copies')
    assert len(find(duplicated,'Shake strip Vertical Glow '))==2
    deleted=click(duplicated,'Delete','deleted')
    assert len(find(deleted,'Shake strip Vertical Glow '))==1
    grid=click(reveal(deleted,'Effects'),'Effects','unselected-grid')
    single=click(grid,'Zoom Bounce','standalone')
    check_tools(single)
    assert strip(single,'Zoom Bounce')==[a,a+1000]
    picker=click(single,'Layers','targets')
    assert has(picker,'All visible')
    cleared=click(picker,'Clear','cleared')
    assert any(n.get('enabled')=='false' and n.get('text')=='Apply' for n in cleared)
    picker=click(cleared,'All visible','restored')
    saved=click(picker,'Apply','assigned')
    check_tools(saved)
    assert len(find(saved,'Shake strip '))==2
    assert shell('pidof',pkg)
    previous=strip(saved,'Zoom Bounce')
    saved=lane_move(saved,.5,.28,previous,'move-strip')
    moved=strip(saved,'Zoom Bounce')
    shift=(moved[0]-previous[0])/1000
    saved=lane_move(saved,shift,.14,moved,'trim-left')
    saved=lane_move(saved,shift+1,.20,strip(saved,'Zoom Bounce'),'trim-right')
    reopen(saved)
    layout("small")
    layout("landscape")
    print('SHAKE UI OK selected + standalone, durations, placement, edge drags, cancellation and all five actions',flush=True)
try:run()
finally:
    shell("wm","size","reset")
    shell("wm","density","reset")
    shell("cmd","uimode","night","no")
    print(adb('logcat','-d','-b','crash',check=False).decode(errors='replace')[-3400:])
    shell('am','force-stop',pkg)
