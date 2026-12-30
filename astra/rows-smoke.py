"""Portrait density and reachability on a fresh, emulator-only project."""
import os,re,time,statistics
mixed=os.environ.get('ASTRA_PALETTE')=='light'
os.environ["ASTRA_CAPTURE_DIR"]="rows-light" if mixed else "rows-dark"
from smoke import adb,shell,inspect,tap,pkg,editor,load_clip
from scene_ui import W,H,box,click,away,toolbar,exact,has

def tracks(nodes):
    rects=[]
    for n in nodes:
        label=n.get("content-desc","")
        if not re.fullmatch(r"(?:Null|Camera)( \d+)? track",label):continue
        x,y,r,b=map(int,re.findall(r"-?\d+",n.get("bounds","")))
        if b>y and r>x:rects.append((y,b,x,r,label))
    return sorted(rects)

def button(nodes,text):
    tap(nodes,"^"+re.escape(text)+"$")

def check(nodes):
    rows=tracks(nodes)
    print("Vertical extents of visible rows",[(a,b,t) for a,b,x,y,t in rows],flush=True)
    assert rows,"No visible Null rows"
    # UIAutomator can expose scrolled AndroidView children under a Compose
    # toolbar. Only count rows above the first visible action.
    top=min(int(re.findall(r'\d+',n.get('bounds'))[1]) for n in nodes
            if (n.get('text') or n.get('content-desc')) in ('Trim','Move','View','Layers'))
    print("Toolbar starts at",top,flush=True)
    height=statistics.median(b-a for a,b,*rest in rows)
    full=[item for item in rows if item[1]-item[0]>=height-1 and item[1]<=top]
    print("Fully visible and reachable 3D rows",len(full),"of",11 if mixed else 12,"at height",height,flush=True)
    assert len(full)>=10,(len(full),height)
    for upper,index in [(True,0),(False,-1)]:
        a,b,x,r,name=full[index]
        shell("input","tap",str(x+(r-x)*2//5),str((a+b)//2))
        selected=inspect("selected-"+str(index))
        button(selected,"Move")
        panel=inspect("edit-"+str(index))
        title=name.removesuffix(" track")
        assert any(n.get("text")==title for n in panel),title
        button(panel,"+ Key")
        keyed=inspect("key-"+str(index))
        assert any(n.get("text")=="− Key" for n in keyed)
        button(keyed,"Apply")
        inspect("saved-"+str(index))
    if mixed:
        view=away("mixed-deselect")
        assert has(view,"Main Video Preview Frame")
        preview=next(n for n in view if n.get('content-desc')=='Main Video Preview Frame')
        l,t,r,b=box(preview)
        assert t<b<full[0][0]
        shell("input","tap",str((l+r)//2),str((t+b)//2))
        video=inspect("video-selected")
        for label in ("Trim Video Start","Trim Video End"):
            edge=next(n for n in video if n.get('content-desc')==label)
            x,y,r,b=box(edge)
            assert 0<=x<r<=W and full[-1][1]<=y<b<=top,(label,x,y,r,b,top)
        assert [(a,b) for a,b,*_ in tracks(video)]==[(a,b) for a,b,*_ in rows],"Timeline scrolled"
        move=click(video,'Move','clip-edit')
        saved=click(exact(move,.5),'Apply','video-depth')
        assert has(saved,'Trim Video Start')
        assert has(click(saved,'Move','verify-video-depth'),'0.50')
        print("Light phone, Camera, Nulls and video visible together",len(full)+1,"of 12 at",W,H,flush=True)
    print("Edited both ends without scrolling",flush=True)

try:
    assert shell("getprop","ro.kernel.qemu")=="1" or shell("getprop","ro.boot.qemu")=="1"
    assert not any(n.get("content-desc")=="Theme Studio" for n in editor)
    if mixed:
        load_clip("smoke/neutral.mp4","RowCheck")
        ready=toolbar(away('video-unselected'),'Camera')
        selected=click(ready,'Camera','first-shot')
        for i in range(10):
            ready=toolbar(away('empty-'+str(i)),'Null')
            selected=click(ready,'Null','mixed-'+str(i))
            assert has(selected,'Move')
    for i in range(0 if mixed else 12):
        if i:
            button(selected,"Add Media")
            sheet=inspect("picker-"+str(i))
            button(sheet,"3D layers")
            editor=inspect("choose-"+str(i))
        button(editor,"Null")
        selected=inspect("null-"+str(i+1))
        assert any(n.get("text")=="Move" for n in selected)
    check(selected)
finally:
    shell("am","force-stop",pkg)
