"""Portrait density and reachability on a fresh, emulator-only project."""
import os,re,time,statistics
os.environ["ASTRA_CAPTURE_DIR"]="rows"
from smoke import adb,shell,inspect,tap,pkg,editor

def tracks(nodes):
    rects=[]
    for n in nodes:
        label=n.get("content-desc","")
        if not re.fullmatch(r"Null( \d+)? track",label):continue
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
    print("Fully visible and reachable rows",len(full),"of 12 at height",height,flush=True)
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
    print("Edited both ends without scrolling",flush=True)

try:
    assert shell("getprop","ro.kernel.qemu")=="1" or shell("getprop","ro.boot.qemu")=="1"
    assert not any(n.get("content-desc")=="Theme Studio" for n in editor)
    for i in range(12):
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
