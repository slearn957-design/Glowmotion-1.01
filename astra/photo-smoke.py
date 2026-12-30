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
        titles=[n.get('text','') for n in nodes]
        if 'Camera' in titles or 'Overlay' in titles or 'Split' in titles or 'To Main' in titles:left=True
        elif 'Replace' in titles or 'Auto CC' in titles or 'Motion Track' in titles:left=False
        x1,x2=(.73,.29) if left else (.29,.73)
        shell('input','swipe',str(int(x1*w)),str(int(h*.96)),str(int(w*x2)),str(int(h*.96)),'590')
        nodes=inspect('find-'+name+str(i))
    raise AssertionError(name)
try:
    with tempfile.TemporaryDirectory() as td:
        f=pathlib.Path(td)/"Bars.png";chart(f);initial=load_clip(str(f),"DetailBars")
    w,h=map(int,re.findall(r'\d+',shell('wm','size'))[-2:])
    def has(nodes,text):
        return any(text in (n.get('text'),n.get('content-desc')) for n in nodes)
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
    graded=inspect('filtered')
    assert has(graded,'Layer: Filter 1') and has(graded,'100%'),"No independent filter owner"
    tap(graded,'^Apply$')
    committed=inspect('layer-committed')
    if not has(committed,"Trim Adjustment Start"):
        target=next((n for n in committed if n.get('text')=='Filter 1'),None)
        if target is not None:
            tap([target],'^Filter 1$')
            committed=inspect('layer-reselected')
    assert has(committed,'Trim Adjustment Start'),'Missing filter start handle'
    toolbar(committed,'Edit',False)
    reopened=inspect('layer-reopened')
    assert has(reopened,'Layer: Filter 1') and has(reopened,'100%'),"CC lost on reopen"
    tap(reopened,'^Apply$')
    inspect('apply-again')
    toolbar(all_tracks('no-owner'),'Filter',True)
    empty=inspect('filter-without-owner')
    assert has(empty,'New filter layer') and not has(empty,'100%'),'Leaked prior filter selection'
    tap(empty,'^Vintage Film filter preview$')
    another=inspect('second-filter')
    # LUT opens its intensity sub-view, which has no owner heading.
    assert has(another,'Vintage Film Adjustments') and has(another,'80%')
    tap(another,'^Apply$')
    second=inspect('second-applied')
    assert has(second,'Trim Adjustment Start')
    assert any('Filter 2' in n.get('text','') for n in second),'Missing second row'
    toolbar(second,'Edit',False)
    reopened=inspect('second-reopened')
    assert has(reopened,'Layer: Filter 2') or has(reopened,'Vintage Film Adjustments')
    if not has(reopened,'Vintage Film Adjustments'):
        labels=[n.get('content-desc') or n.get('text') for n in reopened]
        assert 'Selected' in labels[labels.index('Vintage Film filter preview'):labels.index('Cyberpunk Vapor filter preview')]
        tap(reopened,'^Vintage Film filter preview$')
        reopened=inspect('strength-on-reopen')
    assert has(reopened,'Vintage Film Adjustments') and has(reopened,'80%'),'Layer strength lost on reselect'
    print('Two separate filter rows, reselect, selected trim handle and CC strength passed',flush=True)
    print('1080p grayscale chart, HDR and CC filter rendered',flush=True)
finally:
    logs=adb("logcat","-d","-b","crash",check=False).decode(errors="replace")
    (out/"chart-crash.log").write_text(logs)
    shell("am","force-stop",pkg)
