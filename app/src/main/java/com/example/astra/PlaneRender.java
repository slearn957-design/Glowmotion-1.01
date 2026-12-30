package com.example.astra;

import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.IdentityHashMap;

/** One immutable snapshot per layer. Android's draw scope and the MP4 compositor use
 * the same local-to-camera transform, without changing the project or media keys. */
public final class PlaneRender {
    private final PlaneProjection plane;
    private FilterStack filters;
    private final boolean ortho;
    private final float sx,sy;
    private final float offsetX,offsetY;

    private PlaneRender(PlaneProjection plane, boolean ortho, float x, float y, float sx, float sy) {
        this.plane=plane;
        this.ortho=ortho;
        this.sx=sx;
        this.sy=sy;
        this.offsetX=x*sx;
        this.offsetY=y*sy;
    }

    // Keep the flat B44 canvas path for projects without a camera or tilted media.
    static boolean needed(PlaneProjection p,boolean ortho) {
        // The legacy TransformValues path clamps camZoom to 0.1..10.
        // A dolly closer or farther than that needs the homogeneous matrix.
        return ortho || p.center.z<p.focal/10 || p.center.z>p.focal*10
            || p.focal!=ScenePose.FOCAL_LENGTH || p.back || p.edgeOn || p.center.z < ScenePose.NEAR
            || Math.abs(p.right.z)>1e-7 || Math.abs(p.down.z)>1e-7
            || Math.abs(p.right.y)>1e-7 || p.right.x<0 || p.down.y<0;
    }

    private static PlaneRender make(String project, float seconds, String id, boolean enabled,
                                    boolean editing,float x,float y,float sx,float sy) {
        if (project==null || id==null || !(sx>0 && sy>0)) return null;
        Rig rig=Rig.load(project);
        synchronized(rig) {
            if (!enabled && !(editing && rig.editView!=null) && !rig.planes.containsKey(id))return null;
            PlaneProjection p=rig.surface(Rig.ms(seconds),id,enabled,editing);
            boolean orthographic=editing && rig.editView!=null && rig.orthographicEditView;
            return needed(p,orthographic)?new PlaneRender(p,orthographic,x,y,sx,sy):null;
        }
    }

    public static PlaneRender preview(Shots.State state,String clip,float x,float y,float sx,float sy) {
        if(state==null)return null;
        PlaneRender r=make(state.getProjectId(),state.getCurrentTimeSecs(),clip,state.getHasNullLayer(),true,x,y,sx,sy);
        FilterStack stack=FilterStack.preview(state,clip);
        if(stack==null)return r;
        if(r==null)r=new PlaneRender(null,false,0,0,1,1);
        r.filters=stack;
        return r;
    }

    public void afterPreview(FilterStack.Painter painter,Canvas target,float width,float height){
        if(filters!=null)filters.apply(painter,target,width,height);
    }

    public static void begin(Canvas target,String project,float time,String clip,boolean enabled,float sx,float sy) {
        PlaneRender r=make(project,time,clip,enabled,false,0,0,sx,sy);
        target.save();
        if(r!=null) r.concat(target,target.getWidth(),target.getHeight());
    }

    // Use the very same snapshot and local-to-camera mapping for the
    // editor controls. Do not open a paint/filter pass for the selection.
    static float[] selectionMatrix(Shots.State state,String id,float x,float y) {
        if(state==null)return null;
        state.astraObserve();
        PlaneRender r=make(state.getProjectId(),state.getCurrentTimeSecs(),id,
            state.getHasNullLayer(),true,x,y,1,1);
        if(r==null)return null;
        return r.matrix();
    }

    private float[] matrix() {
        return matrix(plane,ortho,sx,sy);
    }

    static float[] matrix(PlaneProjection p,boolean ortho,float sx,float sy) {
        float[] h=p.matrix(ortho?1:p.focal,sx,sy);
        if(ortho) {h[6]=0;h[7]=0;h[8]=1;}
        // Input pixels are already in output units. Normalize them before the
        // homogeneous divide. Keep the viewport origin independent of output size.
        for(int i=0;i<9;i+=3) {h[i]/=sx;h[i+1]/=sy;}
        return h;
    }

    public void concat(Canvas target,float width,float height) {
        if(filters!=null)target.saveLayer(null,null);
        if(plane==null)return;
        final PlaneProjection p=plane;
        final float cx=width*.5f-offsetX, cy=height*.5f-offsetY;
        if(!ortho && p.center.z<ScenePose.NEAR && Math.abs(p.right.z)+Math.abs(p.down.z)<1e-7) {
            target.clipRect(0,0,0,0);
            return;
        }
        if(ortho ? Math.abs(p.right.x*p.down.y-p.right.y*p.down.x)<1e-7 : p.edgeOn) {
            target.clipRect(0,0,0,0);
            return;
        }
        float[] h=matrix();
        Matrix m=new Matrix();
        m.setValues(h);
        m.preTranslate(-cx,-cy);
        m.postTranslate(cx,cy);
        if(!ortho) {
            // Clip in destination coordinates. The third row of H^-1 is
            // reciprocal camera-space depth. This keeps even a sliver of a
            // plane crossing the near clip and never projects its hidden half.
            Matrix inv=new Matrix();
            if(!m.invert(inv)){target.clipRect(0,0,0,0);return;}
            float[] q=new float[9];inv.getValues(q);
            float extent=4*(Math.abs(cx)+Math.abs(cy)+width+height+target.getWidth()+target.getHeight()+1);
            float[] a={cx-extent,cy-extent,cx+extent,cy-extent,cx+extent,cy+extent,cx-extent,cy+extent};
            int n=4;
            for(int j=0;j<2;j++){
                double sign=j==0?1:-1, bias=j==0?0:1/ScenePose.NEAR;
                float[] out=new float[16];int k=0;
                for(int i=0;i<n;i++){
                    int prev=2*((i+n-1)%n);
                    float x0=a[prev],y0=a[prev+1],x1=a[2*i],y1=a[2*i+1];
                    double u=sign*(x0*q[6]+y0*q[7]+q[8])+bias;
                    double v=sign*(x1*q[6]+y1*q[7]+q[8])+bias;
                    if((u>=0)!=(v>=0)){
                        float t=(float)(u/(u-v));
                        out[k++]=x0+t*(x1-x0);out[k++]=y0+t*(y1-y0);
                    }
                    if(v>=0){out[k++]=x1;out[k++]=y1;}
                }
                n=k/2;
                if(n<3){target.clipRect(0,0,0,0);return;}
                a=out;
            }
            Path bounds=new Path();bounds.moveTo(a[0],a[1]);
            for(int i=1;i<n;i++)bounds.lineTo(a[2*i],a[2*i+1]);
            bounds.close();
            target.clipPath(bounds);
        }
        target.concat(m);
    }

    public interface Source { String getClipId(); }
    public interface Preview { String getId(); String getTrackType(); }

    // This is the outer Compose iteration, before Kotlin's reversed(). Changing
    // only the overlay lookup list cannot change which siblings are drawn last.
    public static List<String> tokens(Shots.State state, List<String> rows) {
        if (rows.size() < 2 || state.getProjectId()==null) return rows;
        Rig r=Rig.load(state.getProjectId());
        synchronized(r) {
            if (r.planes.isEmpty() && r.layers.isEmpty() && r.editView==null) return rows;
            int t=Rig.ms(state.getCurrentTimeSecs());
            boolean enabled=state.getHasNullLayer();
            List<String> media=new ArrayList<>();
            List<Integer> slots=new ArrayList<>();
            java.util.HashMap<String,Double> z=new java.util.HashMap<>();
            for (int i=0; i<rows.size(); i++) {
                String token=rows.get(i);
                if (!token.startsWith("clip:")) continue;
                Preview clip=state.astraVisual(token);
                if (clip==null) continue;
                String kind=clip.getTrackType();
                if (!("overlay".equals(kind)||"main".equals(kind)||"text".equals(kind))) continue;
                slots.add(i);
                media.add(token);
                z.put(token,depth(r,t,clip.getId(),kind,enabled,true));
            }
            media.sort((a,b)->Double.compare(z.get(a),z.get(b)));
            List<String> result=new ArrayList<>(rows);
            for(int i=0;i<slots.size();i++) result.set(slots.get(i),media.get(i));
            return result;
        }
    }

    static boolean backdrop(Rig r,int t,String id,String kind,boolean enabled,boolean editing) {
        // The default camera also sees the main at Z=0. Switching an
        // identity camera on or off must never flip a real 3D crossing.
        // Retain the legacy backdrop only in an entirely flat project.
        if(!"main".equals(kind) || (enabled && r.cameraAt(t)!=null)
            || (editing && r.editView!=null))return false;
        for(Rig.Track track:r.planes.values())if(!track.isEmpty())return false;
        if(enabled)for(Rig.Layer layer:r.layers)
            if(!layer.camera && layer.active(t) && !layer.track.isEmpty() && !layer.members.isEmpty())return false;
        return true;
    }
    private static double depth(Rig r,int t,String id,String kind,boolean enabled,boolean editing) {
        if(backdrop(r,t,id,kind,enabled,editing))return Double.POSITIVE_INFINITY;
        // sin(360°) leaves a tiny residual. Round below one millionth of
        // a canvas pixel so coplanar siblings retain timeline order after a
        // full turn. Quantized keys keep the sort comparator transitive.
        double z=r.surface(t,id,enabled,editing).center.z;
        return Math.rint(z*1e6)/1e6 + 0d;
    }
    public static List<?> order(List<?> rows,String project,float seconds,boolean enabled,boolean editing) {
        if(rows.size()<2 || project==null)return rows;
        Rig rig=Rig.load(project);
        synchronized(rig){
            if(rig.planes.isEmpty() && rig.layers.isEmpty())return rows;
            int t=Rig.ms(seconds);
            IdentityHashMap<Object,Double> depths=new IdentityHashMap<>();
            // Preserve normal timeline order at equal depths.
            for(Object value:rows) {
                String id=editing?((Preview)value).getId():((Source)value).getClipId();
                String kind=editing?((Preview)value).getTrackType():((Shots.Source)value).getTrackType();
                double z=depth(rig,t,id,kind,enabled,editing);
                depths.put(value,z);
            }
            List<Object> result=new ArrayList<>(rows);
            result.sort((a,b)->Double.compare(depths.get(b),depths.get(a)));
            return result;
        }
    }
}
