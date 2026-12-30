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
        return bounds(matrix,w,h,x,y,scale,angle,crop?l:0,crop?t:0,crop?r:100,crop?b:100,false);
    }

    public static float[] crop(Shots.State state,boolean overlay,String id,float cw,float ch,
            float w,float h,float x,float y,float scale,float angle) {
        float[] matrix=PlaneRender.selectionMatrix(state,id,x,y);
        if(matrix==null)return null;
        return bounds(matrix,w,h,x,y,scale,angle,0,0,100,100,true);
    }

    // No tappable phantom rectangle at the origin for hidden planes.
    private static float[] hidden() {
        return new float[]{10,10,-1000000,-1000000,0};
    }

    static float[] bounds(float[] m,float w,float h,float x,float y,float scale,float angle,
                          float left,float top,float right,float bottom,boolean cropTool) {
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

        // For perspective, a minimum-area rotated rectangle can suddenly
        // swap axes as the two tilts change. Its corners then extend far
        // beyond the pixels. Keep the selection on the screen extrema.
        // A pure roll and the interactive crop retain their local X axis.
        double ux=1,uy=0;
        boolean tilted=Math.abs(m[6])+Math.abs(m[7])>1e-7;
        if(n==8 && (!tilted || cropTool)){
            double ex=q[2]-q[0],ey=q[3]-q[1],length=Math.hypot(ex,ey);
            if(length<1e-7)return hidden();
            ux=ex/length;
            uy=ey/length;
        }
        double loX=Double.POSITIVE_INFINITY,loY=loX,hiX=-loX,hiY=-loX;
        double area=0;
        for(int i=0;i<n;i+=2){
            int j=(i+2)%n;
            area+=q[i]*q[j+1]-q[i+1]*q[j];
            double u=q[i]*ux+q[i+1]*uy,v=q[i+1]*ux-q[i]*uy;
            loX=Math.min(loX,u);hiX=Math.max(hiX,u);
            loY=Math.min(loY,v);hiY=Math.max(hiY,v);
        }
        double width=hiX-loX,height=hiY-loY;
        if(!Double.isFinite(area)||Math.abs(area)<1e-6||width<1e-5||height<1e-5)return hidden();
        double cx=(loX+hiX)*.5,cy=(loY+hiY)*.5;
        // Leave gesture startScale alone. Compensate for the native overlay's
        // own scale exactly once instead of scaling the media a second time.
        double safe=cropTool?Math.max(.1,Math.min(10,scale)):Math.max(.25,Math.min(4,scale));
        return new float[]{(float)(width/safe),(float)(height/safe),
            (float)(dx+cx*ux-cy*uy),(float)(dy+cx*uy+cy*ux),
            (float)Math.toDegrees(Math.atan2(uy,ux))};
    }
}
