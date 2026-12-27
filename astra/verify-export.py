"""Inspect decoded samples only. The signed Android app created the entire MP4."""
import shutil, subprocess
decoder=shutil.which("ffmpeg")
if not decoder:
    import imageio_ffmpeg
    decoder=imageio_ffmpeg.get_ffmpeg_exe()
raw=subprocess.check_output([decoder,"-v","error","-i","smoke/timing.mp4","-fps_mode","passthrough","-f","rawvideo","-pix_fmt","rgb24","-"])
assert len(raw)==120*640*360*3,len(raw)
def rgb(i,x,y):
    k=((i*640+y)*360+x)*3
    return tuple(raw[k:k+3])
for i in range(120):
    a,b,stack=rgb(i,105,320),rgb(i,255,320),rgb(i,180,150)
    if i in (0,29,30,45,89,90,119):
        print("Frame",i,"left",a,"right",b,"top",stack,flush=True)
    assert (a[0]>160 and a[2]<100) if i<90 else max(a)<45,(i,a)
    assert (b[1]>140 and b[2]>160 and b[0]<110) if i>=30 else max(b)<45,(i,b)
    assert (stack[1]>160 and stack[2]<110) if 30<=i<90 else (stack[2]>140 and stack[1]<110),(i,stack)
print("120 frames verified. Timed objects, gaps, and overlapping layer order passed.")
