package com.example.astra;

import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.Picture;
import android.graphics.RenderNode;
import android.os.Build;
import java.util.*;

/**
 * Painter for non-parallel planes. Keep the native image/video/text and all
 * effects as one display list per plane. Split lists where the depths cross,
 * never the video decoder or the input layer. Each pixel sees the original
 * far-to-near alpha blend, including the area outside the nearer bitmap.
 */
public final class DepthScene {
    private static final ThreadLocal<Frame> current=new ThreadLocal<>();
    final Map<String,PlaneProjection> poses=new HashMap<>();
    private static final String TRACE="AstraDepth";
    private static boolean tracing(){return android.util.Log.isLoggable(TRACE,android.util.Log.DEBUG);}
    boolean ortho;
    private boolean tilted;

    private void add(Rig rig,int t,String id,String type,boolean enabled,boolean editing) {
        if(!("main".equals(type)||"overlay".equals(type)||"text".equals(type)))return;
        if(PlaneRender.backdrop(rig,t,id,type,enabled,editing))return;
        PlaneProjection p=rig.surface(t,id,enabled,editing);
        if(!ortho && p.edgeOn)return;
        poses.put(id,p);
        tilted|=Math.abs(p.right.z)+Math.abs(p.down.z)>1e-7;
    }
    public static DepthScene preview(Shots.State state) {
        if(state==null || state.getProjectId()==null)return null;
        state.astraObserve();
        Rig rig=Rig.load(state.getProjectId());
        synchronized(rig) {
            if(rig.planes.isEmpty() && rig.layers.isEmpty() && rig.editView==null)return null;
            DepthScene scene=new DepthScene();
            scene.ortho=rig.editView!=null && rig.orthographicEditView;
            int t=Rig.ms(state.getCurrentTimeSecs());
            FilterLayers.Editor editor=(FilterLayers.Editor)state;
            for(String token:editor.getOrderedLayerTokens()){
                if(!token.startsWith("clip:"))continue;
                PlaneRender.Preview item=state.astraVisual(token);
                if(!(item instanceof Shots.Timed))continue;
                Shots.Timed c=(Shots.Timed)item;
                if(!Shots.active(state.getCurrentTimeSecs(),c.getStartSecs(),c.getDurationSecs()))continue;
                scene.add(rig,t,item.getId(),item.getTrackType(),state.getHasNullLayer(),true);
            }
            if(tracing())android.util.Log.d(TRACE,"poses="+scene.poses.size()+" tilted="+scene.tilted);
            return scene.tilted && scene.poses.size()>1?scene:null;
        }
    }
    public void open(Canvas target,float width,float height) {
        current.set(new Frame(this,target,Math.round(width),Math.round(height)));
    }
    public static void startExport(List<?> rows,String project,float seconds,boolean enabled) {
        current.remove();
        if(rows.size()<2 || project==null)return;
        Rig rig=Rig.load(project);
        synchronized(rig) {
            if(rig.planes.isEmpty() && rig.layers.isEmpty())return;
            DepthScene scene=new DepthScene();
            int t=Rig.ms(seconds);
            for(Object row:rows){
                String id=((PlaneRender.Source)row).getClipId();
                scene.add(rig,t,id,((Shots.Source)row).getTrackType(),enabled,false);
            }
            if(scene.tilted && scene.poses.size()>1)current.set(new Frame(scene,null,0,0));
        }
    }

    public static Canvas startLayer(Canvas canvas,String id,float w,float h,float sx,float sy) {
        Frame f=current.get();
        if(f==null || id==null || !f.scene.poses.containsKey(id))return null;
        if(f.target==null){f.target=canvas; f.width=canvas.getWidth();f.height=canvas.getHeight();f.setBounds();}
        // A nested graphics layer has its own space. Never redirect an
        // unrelated draw or a child of the content currently being recorded.
        if(f.busy!=null||f.target!=canvas||f.width<=0||f.height<=0){
            if(tracing())android.util.Log.d(TRACE,"nested draw="+(f.target!=canvas));
            return null;
        }
        if(canvas.isHardwareAccelerated() && Build.VERSION.SDK_INT<29)return null;
        ListDraw draw=canvas.isHardwareAccelerated()?new Hardware():new Software();
        Canvas out=draw.record(f.width,f.height);
        if(w>0 && h>0)out.translate(Math.round((f.width-w)*.5f),Math.round((f.height-h)*.5f));
        f.busy=draw;
        f.parts.add(new Part(draw,depth(f.scene.poses.get(id),sx,sy,f.scene.ortho),f.bounds));
        return out;
    }
    public static Canvas exportTarget(Canvas target,String id,float sx,float sy) {
        Canvas out=startLayer(target,id,0,0,sx,sy);
        return out==null?target:out;
    }
    public static void endLayer() {
        Frame f=current.get();
        if(f!=null && f.busy!=null){f.busy.end();f.busy=null;}
    }
    public static void finish(boolean success) {
        Frame f=current.get();
        current.remove();
        if(f==null)return;
        if(f.busy!=null)f.busy.end();
        if(tracing())android.util.Log.d(TRACE,"captured="+f.parts.size());
        if(!success || f.parts.isEmpty())return;
        List<Part> result=new ArrayList<>();
        split(f.parts,result);
        if(tracing())android.util.Log.d(TRACE,"fragments="+result.size());
        Canvas canvas=f.target;
        for(Part part:result) {
            int count=canvas.save();
            try {
                if(part.area!=f.bounds) {
                    float cx=f.width*.5f,cy=f.height*.5f;
                    Path p=new Path();
                    p.moveTo(cx+(float)part.area[0],cy+(float)part.area[1]);
                    for(int i=2;i<part.area.length;i+=2)
                        p.lineTo(cx+(float)part.area[i],cy+(float)part.area[i+1]);
                    p.close();
                    canvas.clipPath(p);
                }
                part.draw.play(canvas);
            } finally { canvas.restoreToCount(count); }
        }
    }

    static final class Frame {
        Canvas target;
        int width,height;
        final DepthScene scene;
        final List<Part> parts=new ArrayList<>();
        final double[] bounds;
        ListDraw busy;
        Frame(DepthScene scene,Canvas canvas,int width,int height) {
            this.scene=scene;this.target=canvas;this.width=width;this.height=height;
            // Replace the export bounds as soon as the frame size is available.
            bounds=new double[8];setBounds();
        }
        void setBounds(){
            double x=width*.5,y=height*.5;
            bounds[0]=bounds[6]=-x;bounds[2]=bounds[4]=x;
            bounds[1]=bounds[3]=-y;bounds[5]=bounds[7]=y;
        }
    }
    interface ListDraw {
        Canvas record(int w,int h);
        void end();
        void play(Canvas target);
    }
    static final class Hardware implements ListDraw {
        final RenderNode node=new RenderNode("Astra plane");
        public Canvas record(int w,int h){node.setPosition(0,0,w,h);return node.beginRecording(w,h);}
        public void end(){node.endRecording();}
        public void play(Canvas c){c.drawRenderNode(node);}
    }
    static final class Software implements ListDraw {
        final Picture picture=new Picture();
        public Canvas record(int w,int h){return picture.beginRecording(w,h);}
        public void end(){picture.endRecording();}
        public void play(Canvas c){c.drawPicture(picture);}
    }

    // n · (z * cameraRay) = n · center. The nearer plane has the
    // higher reciprocal depth. For orthographic views compare negative Z.
    static double[] depth(PlaneProjection p,float sx,float sy,boolean ortho) {
        ScenePose.Point r=p.right,d=p.down;
        ScenePose.Point n=new ScenePose.Point(r.y*d.z-r.z*d.y,r.z*d.x-r.x*d.z,r.x*d.y-r.y*d.x);
        double h=n.dot(p.center);
        if(ortho)return Math.abs(n.z)<1e-9?new double[]{0,0,0}:
            new double[]{n.x/(n.z*sx),n.y/(n.z*sy),-h/n.z};
        return new double[]{n.x/(h*p.focal*sx),n.y/(h*p.focal*sy),n.z/h};
    }
    static final class Part {
        final ListDraw draw;
        final double[] q,area;
        Part(ListDraw draw,double[] q,double[] area){this.draw=draw;this.q=q;this.area=area;}
        double at(double x,double y){return q[0]*x+q[1]*y+q[2];}
        Part clip(double x,double y,double c) {
            int len=area.length;
            double[] out=new double[len+2];
            int k=0;
            for(int i=0;i<len;i+=2) {
                int j=i==0?len-2:i-2;
                double a=x*area[j]+y*area[j+1]+c,b=x*area[i]+y*area[i+1]+c;
                if(a<0&&b>0 || a>0&&b<0){
                    double t=a/(a-b);
                    out[k++]=area[j]+t*(area[i]-area[j]);
                    out[k++]=area[j+1]+t*(area[i+1]-area[j+1]);
                }
                if(b>=0){out[k++]=area[i];out[k++]=area[i+1];}
            }
            return k<6?null:new Part(draw,q,Arrays.copyOf(out,k));
        }
    }
    static void split(List<Part> input,List<Part> output) {
        if(input.size()<2){output.addAll(input);return;}
        int mid=input.size()/2;
        Part pivot=input.get(mid);
        List<Part> far=new ArrayList<>(),near=new ArrayList<>();
        for(int i=0;i<input.size();i++) {
            if(i==mid)continue;
            Part p=input.get(i);
            double x=p.q[0]-pivot.q[0],y=p.q[1]-pivot.q[1],z=p.q[2]-pivot.q[2];
            double min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY;
            for(int j=0;j<p.area.length;j+=2){
                double delta=x*p.area[j]+y*p.area[j+1]+z;
                min=Math.min(min,delta);max=Math.max(max,delta);
            }
            if(min>=-1e-12 && max<=1e-12)(i<mid?far:near).add(p);
            else if(max<=1e-12)far.add(p);
            else if(min>=-1e-12)near.add(p);
            else {
                Part f=p.clip(-x,-y,-z),n=p.clip(x,y,z);
                if(f!=null)far.add(f);
                if(n!=null)near.add(n);
            }
        }
        split(far,output);output.add(pivot);split(near,output);
    }
}
