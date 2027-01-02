"""Compact visual evidence. Only synthetic fixture screens from this emulator."""
import base64,shutil,subprocess
from pathlib import Path
exe=shutil.which('ffmpeg')
if not exe:
    from imageio_ffmpeg import get_ffmpeg_exe
    exe=get_ffmpeg_exe()
root=Path('smoke/effects/controls')
for name in ('time','attached','standalone','targets','small','landscape','dark'):
    f=root/(name+'.png')
    if not f.exists():continue
    data=subprocess.check_output([exe,'-v','error','-i',str(f),'-vf','scale=400:820:force_original_aspect_ratio=decrease','-q:v','4','-frames:v','1','-f','image2pipe','-vcodec','mjpeg','-'])
    encoded=base64.b64encode(data).decode()
    for i in range(0,len(encoded),2048):
        print('SYNTHETIC_CAPTURE',name,i,encoded[i:i+2048])
