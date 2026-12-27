package com.example.astra;
import java.util.*;
import static com.example.astra.CameraKeys.*;

public final class CameraChecks implements Editor {
    private static final class K implements Point {
        float t,x,y,z,r;
        String type;
        K(String type,float t,float x,float y,float z,float r) {
            this.type=type; this.t=t; this.x=x; this.y=y; this.z=z; this.r=r;
        }
        public String getTarget(){return type;}
        public float getTimeSecs(){return t;}
        public float getPosX(){return x;}
        public float getPosY(){return y;}
        public float getScale(){return z;}
        public float getRotation(){return r;}
    }
    float t, x, y, z=1, r;
    String selected="null_layer";
    boolean active=true;
    List<Point> list=Collections.emptyList();
    List<Point> undo;
    public List<Point> getCustomKeyframesList(){return list;}
    public void setCustomKeyframesList(List<Point> next){list=next;}
    public Point astraCameraKey(float t,float x,float y,float z,float r){return new K("camera",t,x,y,z,r);}
    public String getSelectedTrackType(){return selected;}
    public boolean getHasNullLayer(){return active;}
    public void setPlaying(boolean playing){}
    public float getCurrentTimeSecs(){return t;}
    public void setCurrentTimeSecs(float t){this.t=t;}
    public float getNullCameraPanX(){return x;}
    public float getNullCameraPanY(){return y;}
    public float getNullCameraZoom(){return z;}
    public float getNullCameraRotation(){return r;}
    public void setNullCameraPanX(float x){this.x=x;}
    public void setNullCameraPanY(float y){this.y=y;}
    public void setNullCameraZoom(float z){this.z=z;}
    public void setNullCameraRotation(float r){this.r=r;}
    public void saveHistorySnapshot(String action){undo=list;}
    public void notify(String message){}
    static int checked;
    static void check(boolean b){if(!b) throw new AssertionError("Test "+checked);checked++;}
    static void close(float a,float b){check(Math.abs(a-b)<.0002f);}
    public static void main(String[] args) {
        CameraChecks s=new CameraChecks();
        Point media=new K("main",.5f,42,5,3,90);
        s.list=List.of(media);
        setPanX(s,10);setPanY(s,-10);setRotation(s,-45);
        check(s.list.size()==1);
        check(toggle(s,"null_layer"));
        check(has(s,0));check(!has(s,.06f));
        check(s.list.size()==2 && s.list.get(1)==media);
        s.t=2;
        setPanX(s,110);setPanY(s,10);setZoom(s,3);setRotation(s,45);
        check(s.list.size()==3 && s.list.get(1)==media);
        for(int i=0;i<=200;i++){
            s.t=i/100f;
            close(panX(s),10+50*s.t);close(panY(s),-10+10*s.t);
            close(zoom(s),1+s.t);close(rotation(s),-45+45*s.t);
        }
        // The export list can be in a different order.
        List<Point> export=Arrays.asList(s.list.get(2),media,s.list.get(0));
        close(value(export,-1,0,0),10);
        close(value(export,1,2,0),2);
        close(value(export,4,3,0),45);
        s.t=1;setZoom(s,4);
        check(s.list.size()==4);
        close(panX(s),60);close(panY(s),0);close(rotation(s),0);
        s.t=1.03f;setPanY(s,17);
        check(s.list.size()==4);
        s.t=1;close(panY(s),17);close(zoom(s),4);
        check(toggle(s,"camera"));check(s.active && !has(s,1));
        check(s.undo.size()==4);
        close(zoom(s),2);check(!remove(s));
        clear(s);
        check(s.list.size()==1 && s.list.get(0)==media);
        s.selected="main";check(!toggle(s,"main"));check(s.list.get(0)==media);
        s.active=false;check(toggle(s,"camera"));check(s.list.size()==1);
        System.out.println("Manual camera checks passed: "+checked);
    }
}
