"""A lossless chart with high-contrast edges and fine detail. No user media."""
import os,re,zlib,struct,tempfile,pathlib,time
os.environ['ASTRA_CAPTURE_DIR']='chart'
from smoke import load_clip,inspect,tap,shell,adb,pkg,out
def chunk(tag,data):
    return struct.pack('>I',len(data))+tag+data+struct.pack('>I',zlib.crc32(tag+data))
def chart(path):
    w,h=1080,1920
    rows=[]
    for y in range(h):
        cell=(3,6,12,48)[y//480]
        row=bytes([40 if (x//cell)%2==0 else 210 for x in range(360)])
        row+=bytes([50]*180+[196]*180)
        row+=bytes([65 if (y//cell)%2==0 else 181]*360)
        rows.append(b'\0'+row)
    path.write_bytes(b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('>IIBBBBB',w,h,8,0,0,0,0))
        +chunk(b'IDAT',zlib.compress(b''.join(rows)))+chunk(b'IEND',b''))
def toolbar(nodes,name,left):
    for i in range(6):
        if any(n.get('text')==name for n in nodes):
            tap(nodes,'^'+name+'$')
            return
        x1,x2=(.73,.29) if left else (.29,.73)
        shell('input','swipe',str(int(x1*w)),str(int(h*.96)),str(int(w*x2)),str(int(h*.96)),'590')
        nodes=inspect('find-'+name+str(i))
    raise AssertionError(name)
try:
    with tempfile.TemporaryDirectory() as td:
        f=pathlib.Path(td)/"Bars.png";chart(f);initial=load_clip(str(f),"DetailBars")
    w,h=map(int,re.findall(r'\d+',shell('wm','size'))[-2:])
    def all_tracks(name):
        shell('input','tap',str(int(w*.1)),str(int(h*.32)))
        return inspect(name)
    toolbar(all_tracks('baseline'),'Adjustment',True)
    edits=inspect('edits')
    tap(edits,'^HDR$')
    time.sleep(2)
    detail=inspect('hdr-detail')
    tap(detail,'^Discard Adjustments$')
    time.sleep(1)
    toolbar(all_tracks('discarded'),'Filter',False)
    looks=inspect('looks')
    tap(looks,'^DARK$|^ROS. HDR$')
    time.sleep(2)
    inspect('filtered')
    print('1080p grayscale chart, HDR and CC filter rendered',flush=True)
finally:
    logs=adb("logcat","-d","-b","crash",check=False).decode(errors="replace")
    (out/"chart-crash.log").write_text(logs)
    shell("am","force-stop",pkg)
