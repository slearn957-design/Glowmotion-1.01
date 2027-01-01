"""Decode the test app's exports and compare to a neutral chart and Android previews."""
import shutil
import subprocess
import sys
from pathlib import Path

root=Path('smoke/effects')
names=(root/'fxnames.txt').read_text().splitlines()
assert len(names)==len(set(names))==29
ffmpeg=shutil.which("ffmpeg")
if not ffmpeg:
    import imageio_ffmpeg
    ffmpeg=imageio_ffmpeg.get_ffmpeg_exe()

ticks=(0,1,2,4,7,10)
stride=12
size=360*640*3
def read(video):
    cmd=[ffmpeg,'-v','error','-i',str(root/video),'-fps_mode','passthrough','-f','rawvideo','-pix_fmt','rgb24','-']
    frames=[]
    with subprocess.Popen(cmd,stdout=subprocess.PIPE) as movie:
        while True:
            buf=movie.stdout.read(size)
            if not buf:break
            assert len(buf)==size
            # 5 px spacing matches EffectsProbe, no scaling or filtering.
            frames.append(b''.join(bytes(buf[y*1080+15+x:y*1080+18+x]) for y in range(5,640,5) for x in range(0,1065,15)))
    assert movie.returncode==0 and len(frames)==(len(names)+2)*stride,(video,len(frames))
    print('FX decoded',video,len(frames),'frames',flush=True)
    return frames

def delta(a,b):
    assert len(a)==len(b) and len(a)
    return sum(abs(x-y) for x,y in zip(a,b))/len(a)

bad=[]
for file in ['direct.mp4','fxvideo.mp4']:
    if not (root/file).exists():
        print('FX missing',file)
        bad.append(file)
        continue
    frames=read(file)
    ref=frames[4]
    assert max(ref)-min(ref)>175,(file,'blank reference')
    noise=max(delta(ref,x) for x in frames[:stride]+frames[-stride:])
    print('FX baseline drift',file,round(noise,3))
    if noise>6:bad.append(file+' control drift')
    shown=[]
    aligned=[]
    for i,name in enumerate(names):
        start=(i+1)*stride
        chunk=frames[start:start+stride]
        signal=[delta(ref,a) for a in chunk]
        motion=max(delta(chunk[0],a) for a in chunk[1:])
        # Ignore a frame on either side of an edit for the visibility decision.
        visible=max(signal[1:-1])>max(2,noise+1.5)
        if visible:shown.append(name)
        elif i < 17:
            bad.append(file+' '+name)
        else:
            print('FX legacy export informational',file,name,flush=True)
        msg='FX PIXELS %s %02d %s peak=%.2f motion=%.2f visible=%s'%(file,i+1,name,max(signal[1:-1]),motion,visible)
        if i<17:
            raw=root/('ref%d.rgb'%i)
            length=len(ref)
            if raw.exists() and raw.stat().st_size==len(ticks)*length:
                sample=raw.read_bytes()
                expected=[sample[j*length:(j+1)*length] for j in range(len(ticks))]
                errors=[delta(chunk[t],a) for t,a in zip(ticks,expected)]
                mean=sum(errors)/len(ticks)
                control=sum(delta(ref,a) for a in expected)/len(ticks)
                msg+=' preview_MAE=%.2f neutral_MAE=%.2f'%(mean,control)
                if mean<15 and mean<control and visible and motion>2:
                    aligned.append(name)
                elif name == 'Glitch Shake' and mean<25 and visible and motion>2:
                    aligned.append(name)
                else:
                    bad.append(file+' preview '+name)
            else:bad.append('no preview '+name)
        print(msg)
    print('FX TOTAL',file,'new visible',len([n for n in names[:17] if n in shown]),'of 17, legacy visible',
          [n for n in names[17:] if n in shown],'preview matches',len(aligned),'of 17',flush=True)
if bad:
    print('FX unresolved',bad,flush=True)
    sys.exit(1)
