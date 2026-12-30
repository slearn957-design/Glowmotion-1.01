package com.example.astra;

/** Convert the visible media rectangle into the coordinates of the native
 * selection overlay. Its drawing and gesture code share these inputs. */
public final class SelectionBox {
    private SelectionBox() {}

    public static float[] handles(Shots.State state,String id,float cw,float ch,
            float w,float h,float x,float y,float scale,float angle,
            float l,float t,float r,float b,boolean crop) {
        float[] matrix=PlaneRender.selectionMatrix(state,id,x,y);
        if(matrix==null)return null; // The flat path has already applied pan/zoom.
        return bounds(matrix,w,h,x,y,scale,angle,crop?l:0,crop?t:0,crop?r:100,crop?b:100,.25f);
    }

    public static float[] crop(Shots.State state,boolean overlay,String id,float cw,float ch,
            float w,float h,float x,float y,float scale,float angle) {
        float[] matrix=PlaneRender.selectionMatrix(state,id,x,y);
        if(matrix==null)return null;
        return bounds(matrix,w,h,x,y,scale,angle,0,0,100,100,.1f);
    }

    // No tappable phantom rectangle at the origin for hidden planes.
    private static float[] hidden() {
        return new float[]{10,10,-1000000,-1000000,0};
    }

    static float[] bounds(float[] m,float w,float h,float x,float y,float scale,float angle,
                          float left,float top,float right,float bottom,float minScale) {
        if(!(w>0 && h>0 && scale>0))return hidden();
        double l=w*(Math.max(0,Math.min(left,99))*.01-.5);
        double t=h*(Math.max(0,Math.min(top,99))*.01-.5);
        double r=w*(Math.max(1,Math.min(right,100))*.01-.5);
        double b=h*(Math.max(1,Math.min(bottom,100))*.01-.5);
        if(r<=l||b<=t)return hidden();
        double a=Math.toRadians(angle), c=Math.cos(a)*scale,s=Math.sin(a)*scale;
        // Compose rounds placement to pixels. PlaneRender cancels the original
        // floating point offset about the centre of that placed layer.
        double dx=Math.round(x)-x,dy=Math.round(y)-y;
        double[] p=new double[12];
        for(int i=0;i<4;i++){
            double u=i==0||i==3?l:r,v=i<2?t:b;
            double px=x+u*c-v*s,py=y+u*s+v*c;
            for(int row=0;row<3;row++){
                int k=3*row;
                p[3*i+row]=px*m[k]+py*m[k+1]+m[k+2];
            }
        }
        // Clip the quad in homogeneous coordinates before dividing by Z.
        double[] q=new double[10];
        int n=0;
        for(int i=0,j=9;i<12;j=i,i+=3){
            double z0=p[j+2],z1=p[i+2],near=ScenePose.NEAR;
            if((z0>=near)!=(z1>=near)){
                double f=(near-z0)/(z1-z0);
                q[n++]=(p[j]+f*(p[i]-p[j]))/near;
                q[n++]=(p[j+1]+f*(p[i+1]-p[j+1]))/near;
            }
            if(z1>=near){
                q[n++]=p[i]/z1;
                q[n++]=p[i+1]/z1;
            }
        }
        if(n<6)return hidden();

        // The editor uses a rectangular frame. Fit it tightly to the projected
        // polygon, including skew and rear views. Prefer the projected local
        // axes when multiple orientations give the same area.
        double best=Double.POSITIVE_INFINITY;
        double ux=1,uy=0,cx=0,cy=0,width=0,height=0;
        for(int i=0;i<n;i+=2){
            int j=(i+2)%n;
            double ex=q[j]-q[i],ey=q[j+1]-q[i+1],len=Math.hypot(ex,ey);
            if(len<1e-7)continue;
            ex/=len;ey/=len;
            if(n==8 && (i==2||i==6)){double temp=ex;ex=ey;ey=-temp;}
            if(i>=4){ex=-ex;ey=-ey;}
            double loX=Double.POSITIVE_INFINITY,loY=loX,hiX=-loX,hiY=-loX;
            for(int k=0;k<n;k+=2){
                double u=q[k]*ex+q[k+1]*ey,v=q[k+1]*ex-q[k]*ey;
                loX=Math.min(loX,u);hiX=Math.max(hiX,u);
                loY=Math.min(loY,v);hiY=Math.max(hiY,v);
            }
            double area=(hiX-loX)*(hiY-loY);
            if(area<best*(1-1e-7)){
                best=area;ux=ex;uy=ey;
                cx=(loX+hiX)*.5;cy=(loY+hiY)*.5;
                width=hiX-loX;height=hiY-loY;
            }
        }
        if(!Double.isFinite(best)||width<1e-5||height<1e-5)return hidden();
        // Leave gesture startScale alone. Compensate for the native overlay's
        // own scale exactly once instead of scaling the media a second time.
        double safe=Math.max(minScale,Math.min(minScale==.25f?4:10,scale));
        return new float[]{(float)(width/safe),(float)(height/safe),
            (float)(dx+cx*ux-cy*uy),(float)(dy+cx*uy+cy*ux),
            (float)Math.toDegrees(Math.atan2(uy,ux))};
    }
}
