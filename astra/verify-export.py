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

active_view=raw
raw=subprocess.check_output([decoder,"-v","error","-i","smoke/default-view.mp4","-fps_mode","passthrough","-f","rawvideo","-pix_fmt","rgb24","-"])
assert len(raw)==len(active_view)
for i in range(60):
    for x,y in ((142,320),(218,320),(180,256),(180,384),(142,285),(218,285)):
        offset=((i*640+y)*360+x)*3
        assert distance(rgb(i,x,y),active_view[offset:offset+3])<20,("default camera",i,x,y,rgb(i,x,y))
del active_view
print("60 intersecting main and PIP frames agree with and without an identity camera.")

def decode(movie,n):
    data=subprocess.check_output([decoder,"-v","error","-i","smoke/"+movie+".mp4","-fps_mode","passthrough","-f","rawvideo","-pix_fmt","rgb24","-"])
    assert len(data)==n*640*360*3,(movie,len(data))
    return data

# Compare each decoded sample to a single isolated tint, including the
# 0.7 second cut where a float sum used to show both LUTs on one frame.
raw=decode("cut-grades",120)
for i in range(120):
    actual=rgb(i,180,320)
    expected=samples[1 if 12<=i<84 else 3 if 84<=i<108 else 0]
    if i in (11,12,83,84,85,107,108):print("Filter cut",i,actual,expected)
    assert distance(actual,expected)<7,("cut-grades",i,actual,expected)
print("All 120 samples at adjacent filter boundaries have one active grade or neutral.")
raw=decode("directions",84)
colours=[(22,96,251),(32,239,52),(240,39,24),(245,208,0),(22,96,251),(233,30,238),(18,234,229)]
for i in range(84):
    p=rgb(i,180,320)
    if i%12==5:print("Look",i//12,p,flush=True)
    assert distance(p,colours[i//12])<34,(i,p)
print("Camera at Z=5, yaw 0, 90, 180, 270, 360, then pitch +90 and -90 passed.")
raw=decode("group",48)
for i in range(48):
    a,b=[((80,320),(280,320)),((180,220),(180,420)),((280,320),(80,320)),((80,320),(280,320))][i//12]
    p,q=rgb(i,*a),rgb(i,*b)
    if i%12==5:print("Group",i//12,p,q,flush=True)
    assert distance(p,colours[2])<35 and distance(q,colours[0])<35,(i,p,q)
print("Null roll, two members and parent spacing, camera orbit to 180 and back to 360 passed.")

raw=decode("timing",120)
source_centres=[rgb(i,180,320) for i in range(120)]
del raw
for name in ("video-main","video-pip"):
    raw=decode(name,24)
    for i in range(24):
        p,q=rgb(i,180,320),rgb(i,180,150)
        front=6<=i<18
        yellow=front if name=="video-main" else not front
        if i in (3,9,15,21):print(name,i,p,q,flush=True)
        if yellow:
            assert distance(p,(255,197,16))<40,(name,i,p)
        else:
            # The source has a clip boundary at 0.25 and 0.75 s. A decoder
            # may choose either adjacent source timestamp at the boundary.
            delta=min(distance(p,t) for t in source_centres[max(0,i*5-1):i*5+2])
            assert delta<55,(name,i,p,delta)
        if name=="video-main" and i not in (5,6,17,18):
            expected=(32,240,48) if front else (145,32,216)
            assert distance(q,expected)<42,(name,i,q)
        if name=="video-pip" and 8<=i<16:
            # PIP bounds use 55% of the short canvas side, then perspective
            # magnifies by 5/(5-1). The green source marker is at y=150.
            marker=round(320+(150-320)*.55*5/4)
            r=rgb(i,180,marker)
            assert distance(r,(32,240,48))<42,(name,i,r)
            assert max(rgb(i,180,108))<45,(name,i,"wrong PIP scale",rgb(i,180,108))
            assert distance(rgb(i,24,320),(255,197,16))<40,(name,i,"uncovered main")
    print(name,"decoded video on the front and back of the photo passed.")

# Compare all output frames to an explicit order of owner grades. Check the
# actual edges of 8 px stripes, not just a single averaged colour swatch.
raw=decode("owners",48)
with open('smoke/tints.txt') as src:
    refs=[tuple(map(int,line.split())) for line in src]
assert len(refs)==48 and len(set(refs))==6,sorted(set(refs))
def luma(i,x):
    r,g,b=rgb(i,x,320)
    return .2126*r+.7152*g+.0722*b
worst=0
for i,ref in enumerate(refs):
    actual=rgb(i,180,320)
    if i in (2,10,21,27,36,45):print('Owners',i,'reference',ref,'decoded',actual,flush=True)
    assert distance(ref,actual)<10,('owners',i,ref,actual)
    for x in range(32,112,8):
        a,b=luma(i,x-4),luma(i,x+4)
        assert abs(a-b)>95,('lost stripes',i,x,a,b)
        spread=max(abs(luma(i,x-2)-a),abs(luma(i,x+1)-b))/abs(a-b)
        worst=max(spread,worst)
        assert spread<.18,('soft edge',i,x,spread)
print("Two video clips with distinct LUTs, two overlapping layers and sharp edges passed on 48 frames.",round(worst,3))
