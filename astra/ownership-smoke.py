"""Test the real filter picker on the emulator, including process death.

All sources come from the signed editor's MP4 probe. No external footage.
"""
import os,re,shutil,subprocess,statistics,time
os.environ['ASTRA_CAPTURE_DIR']='ownership'
from smoke import adb,shell,inspect,tap,pkg,load_clip
from scene_ui import W,H,has,click,away,frame,box

def sample():
    rgb=frame()
    samples=[rgb(W//2+x,round(H*.28)+y) for x in (-18,0,18) for y in (-18,0,18)]
    return tuple(statistics.median(c) for c in zip(*samples))
def delta(a,b):return max(abs(x-y) for x,y in zip(a,b))

def encoded(name):
    decoder=shutil.which("ffmpeg")
    if not decoder:
        import imageio_ffmpeg
        decoder=imageio_ffmpeg.get_ffmpeg_exe()
    raw=subprocess.check_output([decoder,"-v","error","-i","smoke/"+name+".mp4",
        "-frames:v","1","-f","rawvideo","-pix_fmt","rgb24","-"])
    assert len(raw)==360*640*3
    pos=(320*360+180)*3
    return tuple(raw[pos:pos+3])
def controls(nodes,kind):
    handles=[]
    for end in ('Start','End'):
        label='Trim '+kind+' '+end
        handle=next((n for n in nodes if n.get('content-desc')==label),None)
        assert handle is not None,label
        l,t,r,b=box(handle)
        assert r>l and l>=0 and r<=W and t<b and t>H*.42 and b<H*.95,(label,l,t,r,b)
        handles.append(((l+r)//2,(t+b)//2))
    assert handles[1][0]>handles[0][0],handles
    print(kind,'two visible edge handles',flush=True)
    return tuple((a+b)//2 for a,b in zip(*handles))
def reveal(nodes,label):
    for i in range(5):
        if has(nodes,label):return nodes
        texts=[n.get('text','') for n in nodes]
        late='Auto CC' in texts or 'Replace' in texts or 'Motion Track' in texts
        a,b=(.26,.70) if late else (.70,.26)
        shell('input','swipe',str(int(a*W)),str(int(.96*H)),str(int(b*W)),str(int(.96*H)),'640')
        nodes=inspect('find-'+label+'-'+str(i))
    raise AssertionError('Unavailable action '+label)
def select_filter(nodes,label):
    tap(nodes,'^Filter 1( |$)')
    result=inspect(label)
    controls(result,'Adjustment')
    assert has(result,'Edit') and has(result,'+ Filter') and has(result,'Trim')
    return result
def main_picker(nodes):
    tray=click(reveal(nodes,'Filter'),'Filter','selected-video')
    assert any('Clip: ' in n.get('text','') for n in tray)
    assert has(tray,'+ Add as layer')
    labels=[n.get('content-desc') or n.get('text') for n in tray]
    # Flat accessibility list is ordered preview, selected icon, label.
    i=labels.index('None filter preview')
    k=labels.index('Tokyo Neon filter preview')
    assert 'Selected' in labels[i:k], 'Default not selected on the video'
    return tray
def expect_apply_lut(nodes):
    if has(nodes,'Back to Filters'):
        assert has(nodes,'Vintage Film Adjustments') and has(nodes,'80%')
    else:
        assert any('Layer: Filter 1'==n.get('text','') for n in nodes),'Wrong filter layer'
        labels=[n.get('content-desc') or n.get('text') for n in nodes]
        i=labels.index('Vintage Film filter preview')
        k=labels.index('Cyberpunk Vapor filter preview')
        assert 'Selected' in labels[i:k], 'Lost layer LUT'
    tap(nodes,'^Apply$')
    return inspect('saved-grade')

def confirm_export(nodes,expected):
    """Use the actual export dialog after a cold-open and inspect MediaStore."""
    def movies():
        items=shell("find /sdcard/Movies/Glowmation -type f -iname '*.mp4' 2>/dev/null || true")
        return set(items.splitlines())
    existing=movies()
    tap(nodes,'^EXPORT$|^Export icon$')
    choose=inspect('export-dialog')
    tap(choose,r"^Quality |^1080[Pp]\s*▾")
    tap(inspect('resolution-list'),r'^360[Pp]$')
    form=inspect('output-360')
    tap(form,r"^FPS |^60\s*▾")
    tap(inspect('set-rate'),'^120$')
    high=inspect('set-high')
    assert has(high,'120fps')
    buttons=[n for n in high if n.get('text','').lower()=='export' and box(n)[1]>.45*H]
    assert buttons,'Missing export action on phone'
    tap([max(buttons,key=lambda n:box(n)[1])],'^Export$')
    started=inspect('export-confirmation')
    if any(n.get('text','').casefold()=='export now' for n in started):
        tap(started,'^Export Now$')
    output=None
    for retry in range(45):
        time.sleep(2)
        files=movies()-existing
        if files:
            assert len(files)==1
            output=files.pop()
            break
        if retry in (3,18,41):
            state=inspect('encoding-'+str(retry))
            assert not has(state,'Export Failed') and not has(state,'EXPORT FAILED')
    assert output,'No output in Movies/Glowmation'
    time.sleep(2)
    inspect('finished')
    name='smoke/confirmed.mp4'
    adb('pull',output,name)
    decoder=shutil.which('ffmpeg')
    if not decoder:
        import imageio_ffmpeg
        decoder=imageio_ffmpeg.get_ffmpeg_exe()
    clip=subprocess.run([decoder,'-hide_banner','-i',name,'-vf',
        'crop=6:6:iw/2-3:ih/2-3,showinfo','-fps_mode','passthrough','-f','rawvideo',
        '-pix_fmt','rgb24','-'],check=True,capture_output=True)
    times=list(map(float,re.findall(r'\bpts_time:\s*([0-9.e+-]+)',clip.stderr.decode(errors='replace'))))
    print('Real Export button decoded frames and last PTS',len(times),times[-1:],flush=True)
    assert len(clip.stdout)==120*6*6*3 and len(times)==120,(len(clip.stdout),len(times))
    for i,t in enumerate(times):
        assert abs(t-times[0]-i/120)<.0011,(i,t)
        index=i*108
        color=tuple(clip.stdout[index:index+3])
        assert delta(expected,color)<11,('Lost or doubled grade on UI export',i,expected,color)
    print('Android 15 Export button, 120 frame timestamps and reopened grade against preview passed.',flush=True)

try:
    baseline=encoded("neutral")
    expected=encoded("film")
    assert delta(baseline,expected)>=5,('Missing encoded filter',baseline,expected)
    clip=load_clip('smoke/neutral.mp4','ScopeNeutral')
    controls(clip,'Video')
    first=sample()
    assert delta(baseline,first)<10,('Unfiltered source changed',first,baseline)
    tray=main_picker(clip)
    value=click(tray,'Vintage Film filter preview','video-tentative')
    # The emulator's launcher watchdog can consume the first tap.
    # Only replay the action if that specific interruption was observed
    # and the unchanged picker is still showing, never on a changed LUT.
    if (not has(value,'80%') and has(value,'Vintage Film filter preview')
            and (out/'video-tentative-waited.xml').exists()
            and "Pixel Launcher" in (out/'video-tentative.xml').read_text()):
        value=click(value,'Vintage Film filter preview','retry-after-launcher')
    assert has(value,'Vintage Film Adjustments') and has(value,'80%')
    tentative=sample()
    tray=click(value,'Back to Filters','picker-returned')
    layer=click(tray,'+ Add as layer','transferred')
    selected=expect_apply_lut(layer)
    controls(selected,'Adjustment')
    applied=sample()
    print("Neutral, temporary, applied and encoded RGB",first,tentative,applied,expected,flush=True)
    assert delta(first,applied)>=5,'No visual filter'
    assert delta(applied,tentative)<5 and delta(applied,expected)<10,'Filter lost or doubled'
    unselected=away('no-selection')
    assert not has(unselected,'Trim Adjustment Start')
    selected=select_filter(unselected,'tap-row')
    opened=click(selected,'Edit','reopened-owner')
    selected=expect_apply_lut(opened)
    # A tap on the actual video reopens that owner's picker.
    shell('input','tap',str(W//2),str(int(.28*H)))
    video=inspect('selected-main')
    controls(video,'Video')
    picker=main_picker(video)
    assert delta(sample(),applied)<5
    tap(picker,'^Apply$')
    inspect('clip-default-confirmed')
    print("Add as layer restored clip Default and retained the layer colour exactly once.",flush=True)
    unselected=away('save-ready')
    tap(unselected,'^Back$')
    home=inspect('after-back')
    if not has(home,'RECENT PROJECTS') and has(home,'Save'):
        home=click(home,'Save','after-save')
    assert has(home,'RECENT PROJECTS')
    time.sleep(2)
    shell('am','force-stop',pkg)
    shell('am','start','-W','-n',pkg+'/com.example.MainActivity')
    time.sleep(4)
    home=inspect('cold-home')
    tap(home,'^Untitled Project$')
    time.sleep(5)
    reloaded=inspect('cold-project')
    assert any('Filter 1' in n.get('text','') for n in reloaded),'Filter absent after cold loading'
    assert delta(sample(),applied)<5,'Colour changed after cold loading'
    row=select_filter(away('cold-unselected'),'cold-filter')
    committed=expect_apply_lut(click(row,'Edit','cold-picker'))
    print("Cold start, project reopen, visual grade, adjustment handles and picker passed.",flush=True)
    confirm_export(committed,applied)
finally:
    shell('am','force-stop',pkg)
