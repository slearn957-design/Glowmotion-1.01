"""Check the pixels of the actual canvas diamond, not a test-only flag."""
import re,struct
from smoke import adb, shell, inspect

def diamond(nodes, minus):
    def center(prefix):
        n=next(n for n in nodes if n.get('content-desc','').startswith(prefix))
        x,y,r,b=map(int,re.findall(r'\d+',n.get('bounds')))
        return (x+r)//2,(y+b)//2
    x1,y1=center('Previous Point / Keyframe')
    x2,y2=center('Next Point / Keyframe')
    x,y=(x1+x2)//2,(y1+y2)//2
    step=round((x2-x1)*.046)
    data=adb("exec-out","screencap")
    w,h,fmt,_=struct.unpack_from('<4I',data)
    assert len(data)==16+4*w*h and fmt in (1,2,5)
    def white(dx,dy):
        i=16+4*((y+dy)*w+x+dx)
        return min(data[i:i+3])>235
    cross=all(white(k,0) for k in (-step,0,step))
    vertical=all(white(0,k) for k in (-step,step))
    assert cross and vertical!=minus, ('wrong canvas sign',x,y,minus,cross,vertical)
    print('Verified canvas', 'minus' if minus else 'plus',x,y,flush=True)
    return str(x),str(y)

def quick(nodes, minus, name):
    shell('input','tap',*diamond(nodes,minus))
    after=inspect(name)
    diamond(after,not minus)
    return after
