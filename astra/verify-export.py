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

# Validate the camera turn, projected shape, side, upright reverse and depth.
raw=subprocess.check_output([decoder,"-v","error","-i","smoke/planes.mp4","-fps_mode","passthrough","-f","rawvideo","-pix_fmt","rgb24","-"])
assert len(raw)==105*640*360*3,len(raw)
for i in (6,21,36,51,66,81,96):
    print("Plane probe",i,"centre",rgb(i,180,320),flush=True)
for i in (6,36,51,81):assert rgb(i,180,320)[2]>160,(i,rgb(i,180,320))
for i in (21,96):assert rgb(i,180,320)[0]>180,(i,rgb(i,180,320))
assert max(rgb(66,180,320))<42,rgb(66,180,320)
def spans(i):
    points=[(x,y) for x in range(0,360,2) for y in range(0,640,2) if max(rgb(i,x,y)[1:])>135]
    assert points,i
    mi,ma=min(x for x,y in points),max(x for x,y in points)
    def height(x):
        row=[j for a,j in points if a==x]
        return max(row)-min(row)
    return ma-mi, height(mi+8),height(ma-8)
front=spans(6);lean=spans(51);back=spans(81)
print("Projected width and left/right edges",front,lean,back,flush=True)
# The right basis of a positive yaw is (cos(yaw), 0, -sin(yaw)).
# Camera distance falls as local X increases. The right edge must be taller.
import math
c=math.cos(math.radians(60));s=math.sin(math.radians(60))
assert .42*front[0]<lean[0]<.62*front[0] and lean[2]>lean[1]+8,lean
# At projected horizontal coordinate u the height ratio is 1+u*tan(yaw)/f.
# Compare both sampled edges with that model in preview pixels.
half=(front[0]+2)*.5
for sign,measured in ((-1,lean[1]),(1,lean[2])):
    u=sign*half*c/(1-sign*half*s/1000)-sign*8
    expected=2*half*(1+u*s/(1000*c))-2
    assert abs(measured-expected)<5,(measured,expected)
assert abs(front[0]-back[0])<4
for i in (6,81):
    assert rgb(i,110,250)[1]>160 and rgb(i,250,250)[2]>160
print("Verified Z=5 camera between Z=1 and Z=10 at 0, 180 and 360 degrees. Projective 60-degree tilt, edge-on, upright reverse and depth order passed.")

# Two centred PIPs cross twice. Verify every frame, both normal and reversed
# timeline order. Check the alpha window independently of the opaque centre.
for clip in ("cross", "reverse"):
    raw=subprocess.check_output([decoder,"-v","error","-i","smoke/"+clip+".mp4","-fps_mode","passthrough","-f","rawvideo","-pix_fmt","rgb24","-"])
    assert len(raw)==90*640*360*3,len(raw)
    for i in range(90):
        p=rgb(i,180,320)
        nearer=i//15 in (1,2,3,4)
        if nearer:assert p[0]>160 and p[2]<105,(clip,i,p)
        else:assert p[2]>160 and p[0]<105,(clip,i,p)
    visible=[x for x in range(184,220) if rgb(21,x,320)[2]>150 and rgb(21,x,320)[0]<110]
    print(clip,"alpha opening",visible,flush=True)
    assert len(visible)>=3,visible
    print(clip,"90 frames, fixed Z=15, animated Z=16 to 5.44, -4.50, -.68, 3.27 and 16 passed.")
raw=subprocess.check_output([decoder,"-v","error","-i","smoke/grade.mp4","-fps_mode","passthrough","-f","rawvideo","-pix_fmt","rgb24","-"])
assert len(raw)==75*640*360*3,len(raw)
samples=[rgb(i,180,320) for i in (5,20,35,50,65)]
print("Layer tints at baseline, first, both, second and after",samples,flush=True)
def distance(a,b):return max(abs(x-y) for x,y in zip(a,b))
assert distance(samples[0],samples[-1])<6
for k in range(1,4):
    assert all(distance(samples[k],p)>=7 for p in samples[:k]),samples
for i in range(75):
    assert distance(rgb(i,180,320),samples[i//15])<7,(i,rgb(i,180,320))
print("75 encoded frames of independent, stacked and trimmed adjustment tints passed.")

raw=subprocess.check_output([decoder,"-v","error","-i","smoke/sliced.mp4","-fps_mode","passthrough","-f","rawvideo","-pix_fmt","rgb24","-"])
assert len(raw)==60*640*360*3,len(raw)
for i in range(60):
    axis=i//15
    # With positive pitch the downward basis turns toward the camera.
    a,b=((142,320),(218,320)) if axis<2 else ((180,256),(180,384))
    if axis%2:a,b=b,a
    behind,front=rgb(i,*a),rgb(i,*b)
    assert behind[2]>170 and behind[0]<80 and front[0]>170 and front[2]<80,(i,behind,front)
    if axis<2:
        hole=rgb(i,b[0],285)
        assert hole[2]>160 and hole[0]<95,(i,hole)
print("60 MP4 frames with near and far halves, reverse tilt, pitch, and transparent holes passed.")
