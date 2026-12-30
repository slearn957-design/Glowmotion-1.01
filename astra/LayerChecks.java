package com.example.astra;

import java.util.*;

public class LayerChecks {
    static int count;

    static void ok(boolean b) {
        if (!b) throw new AssertionError("Layer/detail check " + count);
        count++;
    }

    static void near(float a, float b) {
        ok(Math.abs(a - b) < .001f);
    }

    static float scale(float at) {
        return Rig.project("layer-test", at, "main", 2, 1, true);
    }

    static class Row implements FilterLayers.Clip, PlaneRender.Preview, PlaneRender.Source, Shots.Source {
        final String id,kind;
        String lut;
        float mix,at,len;
        boolean hidden;
        Object params;
        List<String> targets=List.of();
        Row(String id,String kind,String lut,float mix,float at,float len) {
            this.id=id;this.kind=kind;this.lut=lut;this.mix=mix;this.at=at;this.len=len;
        }
        public String getAppliedFilter(){return lut;}
        public float getFilterIntensity(){return mix;}
        public String getId(){return id;}
        public String getClipId(){return id;}
        public String getTrackType(){return kind;}
        public String getName(){return "Filter "+id;}
        public Object astraGrade(){return params;}
        public Row astraCopyGrade(String name,float strength,Object data){
            Row row=new Row(id,kind,name,strength,at,len);
            row.params=data;row.hidden=hidden;row.targets=targets;
            return row;
        }
        public boolean isHidden(){return hidden;}
        public List<String> getTargetLayerIds(){return targets;}
        public float getStartSecs(){return at;}
        public float getDurationSecs(){return len;}
        public void setStartSecs(float a){at=a;}
        public void setDurationSecs(float d){len=d;}
    }

    private static void filters(){
        Row a=new Row("a","main","None",0,0,1);
        Row b=new Row("b","main","LUT:Vintage Film",80,1,1);
        Row blue=new Row("blue","adjustment","LUT:Blue Ice",95,.25f,1);
        Row sunset=new Row("sun","adjustment","LUT:Sunset",72,.75f,1);
        List<Row> rows=Arrays.asList(sunset,blue);
        List<String> order=Arrays.asList("clip:sun","clip:blue","clip:a","clip:b");
        for(int n=0;n<240;n++){
            Row owner=n<120?a:b;
            FilterStack stack=FilterStack.collect(owner,rows,order,Set.of(),n/120f);
            List<String> want=new ArrayList<>();
            if(n>=120)want.add(b.lut);
            if(n>=30 && n<150)want.add(blue.lut);
            if(n>=90 && n<210)want.add(sunset.lut);
            ok((stack==null?0:stack.size())==want.size());
            for(int i=0;i<want.size();i++)ok(want.get(i).equals(stack.at(i)));
        }
        // Abutting ranges cannot grade a frame twice, in particular
        // at 700 ms (frame 84 at 120 fps). Do not round a frame time up.
        Row outgoing=new Row("blue","adjustment","LUT:Blue Ice",95,.100f,.600f);
        Row incoming=new Row("sun","adjustment","LUT:Sunset",72,.700f,1);
        for(int rate:new int[]{10,20,30,60,120}){
            int split=rate*7/10;
            for(int offset=-1;offset<=1;offset++){
                float time=(split+offset)/(float)rate;
                FilterStack stack=FilterStack.collect(a,List.of(outgoing,incoming),order,Set.of(),time);
                ok(stack!=null&&stack.size()==1);
                ok(stack.at(0).equals(offset<0?outgoing.lut:incoming.lut));
            }
        }
        ok(Shots.active(2/120f,0,.017f));
        ok(!Shots.active(.017f,0,.017f));
        ok(Shots.active(3/120f,1/120f,3/120f));
        ok(!Shots.active(4/120f,1/120f,3/120f));
        ok(!Shots.active(.700f,.100f,.600f));
        sunset.targets=List.of("b");
        ok(FilterStack.collect(a,rows,order,Set.of(),.8f).size()==1);
        ok(FilterStack.collect(b,rows,order,Set.of(),1f).size()==3);
        blue.hidden=true;
        ok(FilterStack.collect(a,rows,order,Set.of(),.8f)==null);
        ok(FilterStack.collect(b,rows,order,Set.of("adjustment"),1f).size()==1);
        blue.hidden=false;
        Row[] current={b};
        FilterLayers.Editor e=(FilterLayers.Editor)java.lang.reflect.Proxy.newProxyInstance(
            LayerChecks.class.getClassLoader(),new Class<?>[]{FilterLayers.Editor.class},(who,method,args)->{
            switch(method.getName()){
                case "hashCode":return System.identityHashCode(who);
                case "equals":return who==args[0];
                case "astraOwner":return current[0];
                case "getSelectedFilterName":return current[0].lut;
                case "getFilterIntensity":return current[0].mix;
                default:throw new AssertionError(method);
            }
        });
        Object original=b.params=new Object();
        FilterLayers.begin(e);
        b.lut="LUT:Tokyo Neon"; b.mix=44; b.params=new Object(); b.at=1.1f;
        FilterLayers.begin(e);
        List<FilterLayers.Clip> live=Arrays.asList(a,b);
        List<FilterLayers.Clip> saved=FilterLayers.committed(e,live);
        ok(saved.get(0)==a && saved.get(1)!=b && saved.get(1).astraGrade()==original);
        ok(FilterLayers.committed(e,List.of(blue)).get(0)==blue);
        near(saved.get(1).getStartSecs(),1.1f);
        ok(saved.get(1).getAppliedFilter().equals("LUT:Vintage Film"));
        near(saved.get(1).getFilterIntensity(),80);
        ok(FilterLayers.savedName(e).equals("LUT:Vintage Film"));
        near(FilterLayers.savedMix(e),80);
        ok(FilterLayers.name(e).equals("LUT:Tokyo Neon"));
        FilterLayers.end(e);
        ok(FilterLayers.committed(e,live)==live);
        near(FilterLayers.savedMix(e),44);
        for(int i=0;i<100;i++){
            Row next=new Row("t"+i,"adjustment","LUT:Blue Ice",75,0,2);
            List<Row> growing=new ArrayList<>(rows);
            growing.add(next);
            rows=growing;
        }
        ok(FilterStack.collect(b,rows,order,Set.of(),1.1f).size()==103);
        System.out.println("Two 120fps owner timelines, overlapping grades, hidden and targeted rows, live autosave and 102 layers passed");
    }

    static void cancelledDrags() {
        Rig rig=Rig.load("cancelled-dial");
        Runnable empty=rig.restorePlanePoint("unkeyed",33);
        ok(!rig.planes.containsKey("unkeyed"));
        rig.plane("unkeyed").put(33,new Rig.Key(new float[]{0,0,0},false));
        empty.run();
        ok(!rig.planes.containsKey("unkeyed"));
        Runnable second=rig.restorePlanePoint("parallel",33);
        rig.plane("parallel").put(33,new Rig.Key(new float[]{0,0,0},false));
        rig.plane("parallel").put(66,new Rig.Key(new float[]{0,0,1},false));
        second.run();
        ok(!rig.plane("parallel").containsKey(33)&&rig.plane("parallel").containsKey(66));
        Rig.Layer camera=rig.addLayer(true,0);
        Rig.Layer group=rig.addLayer(false,0);
        for(Rig.Track track:List.of(camera.track,group.track,rig.plane("image"))) {
            float[] a=new float[Rig.AXES];
            a[2]=-1.655f;
            a[4]=32.54321f;
            a[Rig.LENS]=.231234f;
            Rig.Key original=new Rig.Key(a,true);
            track.put(160,original);
            track.put(171,new Rig.Key(new float[]{0,0,1,45,90,0},false));
            float[] interpolated=track.pose(165);
            Runnable undo=track.restorePoint(rig,165);
            for(int step=0;step<25;step++)track.put(165,new Rig.Key(new float[]{step},false));
            ok(track.containsKey(165));
            undo.run();
            ok(!track.containsKey(165));
            ok(Arrays.equals(interpolated,track.pose(165)));
            Runnable restore=track.restorePoint(rig,160);
            track.put(160,new Rig.Key(new float[]{5,8,0},false));
            Rig.Key adjacent=new Rig.Key(new float[]{40,0,0},false);
            track.put(171,adjacent);
            restore.run();
            ok(track.get(160)==original && track.get(160).jump);
            ok(Arrays.equals(a,track.get(160).p));
            ok(track.get(171)==adjacent);
        }
        System.out.println("Cancelled Camera, Null and image dials preserve fractional keys, interpolation and cuts");
    }
    private static void selection() {
        Rig rig=Rig.load("selection");
        Shots.State editor=(Shots.State)java.lang.reflect.Proxy.newProxyInstance(
                Shots.State.class.getClassLoader(),new Class[]{Shots.State.class},(s,method,args)->{
            switch(method.getName()){
                case "getProjectId": return "selection";
                case "getHasNullLayer": return true;
                case "getCurrentTimeSecs": return 0f;
                case "astraObserve": return null;
                default:throw new AssertionError(method);
            }
        });
        rig.addLayer(true,0);
        ok(SelectionBox.handles(editor,"flat",450,800,180,180,74,4,1,0,0,0,100,100,false)==null);
        int checks=0;
        for(float pitch:new float[]{-41.4f,-92.6f,-157.8f,75.9f,59.2f,44.4f,105.7f})
        for(float yaw:new float[]{0,-23.3f,-107.1f})
        for(boolean cropped:new boolean[]{true,false}) {
            rig.plane("left").put(0,new Rig.Key(new float[]{-672,0,15,pitch,yaw,0},false));
            float[] box=SelectionBox.handles(editor,"left",450,800,180,180,74,4,1,0,10,20,80,90,cropped);
            ok(box!=null && box[2]<-100 && box[2]>-220 && box[0]<90 && box[1]<90);
            // Check each projected source corner independently against the
            // rotated handle frame. All four sides must touch the convex hull.
            PlaneProjection p=rig.surface(0,"left",true,true);
            double a=Math.toRadians(box[4]),co=Math.cos(a),si=Math.sin(a);
            double[] gaps={100,100,100,100};
            for(double u:cropped?new double[]{-72,54}:new double[]{-90,90})
            for(double v:cropped?new double[]{-54,72}:new double[]{-90,90}){
                double x=74+u,y=4+v,z=p.center.z+x*p.right.z+y*p.down.z;
                double px=p.focal*(p.center.x+x*p.right.x+y*p.down.x)/z-box[2];
                double py=p.focal*(p.center.y+x*p.right.y+y*p.down.y)/z-box[3];
                double sx=px*co+py*si,sy=py*co-px*si;
                double[] d={box[0]/2+sx,box[0]/2-sx,box[1]/2+sy,box[1]/2-sy};
                for(int i=0;i<4;i++)gaps[i]=Math.min(gaps[i],d[i]);
            }
            for(double gap:gaps)ok(Math.abs(gap)<.001);
            ok(SelectionBox.handles(editor,"flat",450,800,180,180,74,4,1,0,0,0,100,100,false)==null);
            checks++;
        }
        // Two simultaneous dial drags on a 1080x2400 portrait canvas.
        rig.plane("left").put(0,new Rig.Key(new float[]{-605,0,15,-55.9f,-55.9f,0},false));
        float[] skew=SelectionBox.handles(editor,"left",727,1292,400,400,0,0,1,0,0,0,100,100,false);
        near(skew[4],0);
        ok(skew[0]>120 && skew[0]<134 && skew[1]>52 && skew[1]<63);
        rig.plane("left").put(0,new Rig.Key(new float[]{0,0,0,0,0,37},false));
        float[] roll=SelectionBox.handles(editor,"left",727,1292,400,200,0,0,1,0,0,0,100,100,false);
        near(roll[4],37);
        near(roll[0],400);
        near(roll[1],200);
        rig.plane("left").put(0,new Rig.Key(new float[]{0,0,-6,0,0,0},false));
        ok(SelectionBox.crop(editor,true,"left",450,800,180,180,0,0,1,0)[2]<-10000);
        rig.plane("left").put(0,new Rig.Key(new float[]{0,0,0,90,0,0},false));
        ok(SelectionBox.handles(editor,"left",450,800,180,180,0,0,1,0,0,0,100,100,false)[2]<-10000);
        rig.plane("left").put(0,new Rig.Key(new float[]{0,0,-4.9f,70,0,0},false));
        for(float v:SelectionBox.crop(editor,true,"left",450,800,180,180,0,0,1,0))ok(Float.isFinite(v));
        System.out.println(checks+" projected selection frames, crop, clip isolation and near clipping passed");
    }
    public static void main(String[] args) {
        selection();
        cancelledDrags();
        filters();
        // Older projects use the sentinel end "until the project ends".
        // Duplicate extends the project, so the first owner must stop at
        // the previous duration instead of following the new tail.
        for(boolean camera:new boolean[]{true,false}){
            Rig open=new Rig();
            Rig.Layer first=open.addLayer(camera,250);
            if(!camera)ok(open.assign(first,"card",true));
            first.track.put(250,new Rig.Key(new float[]{5,2,1},false));
            ok(open.duplicateLayer(0,1250)==1);
            Rig.Layer copy=open.layers.get(1);
            if(first.active(copy.start))throw new AssertionError("Two active owners at duplicate boundary: "+first.label());
            ok(first.active(1249)&&copy.active(1250)&&!copy.active(2250));
            ok(copy.track.containsKey(1250));
            ok(!open.trim(first,250,1251,2250));
            if(camera)ok(open.cameraAt(1250)==copy);
            else {
                ok(open.parentAt(1249,"card")==first.track);
                ok(open.parentAt(1250,"card")==copy.track);
            }
        }
        Rig ties=Rig.load("coplanar");
        Rig.Layer spin=ties.addLayer(true,0);
        Row leftCard=new Row("left","overlay","None",0,0,2);
        Row rightCard=new Row("right","overlay","None",0,0,2);
        ties.plane("left").put(0,new Rig.Key(new float[]{-1000,0,0},false));
        ties.plane("right").put(0,new Rig.Key(new float[]{1000,0,0},false));
        for(float angle:new float[]{0,180,360,-360}){
            spin.track.put(0,new Rig.Key(new float[]{0,0,-5,0,angle},false));
            for(List<Row> order:List.of(List.of(leftCard,rightCard), List.of(rightCard,leftCard)))
                for(boolean view:new boolean[]{true,false})
                    ok(PlaneRender.order(order,"coplanar",0,true,view).equals(order));
        }
        Rig solo=Rig.load("solo");
        ok(PlaneRender.backdrop(solo,0,"main","main",false,true));
        Rig.Track obj=solo.plane("plane");
        obj.put(0,new Rig.Key(new float[]{100,-60,5},false));
        ok(!PlaneRender.backdrop(solo,0,"main","main",false,true));
        for(boolean on:new boolean[]{false,true}){
            float x=Rig.projectPreview("solo",0,"plane",0,0,on);
            float y=Rig.projectLayer("solo",0,"plane",1,0,on);
            float scale=Rig.projectLayer("solo",0,"plane",2,1,on);
            near(x*scale,50);
            near(y*scale,-30);
        }
        Rig.Layer dolly=solo.addLayer(true,0);
        for(float z:new float[]{-30,4.55f,4.9f,5,5.5f}){
            dolly.track.put(0,new Rig.Key(new float[]{0,0,z},false));
            PlaneProjection pose=solo.surface(0,"plane",true,false);
            ok(PlaneRender.needed(pose,false)==(z>4.5f));
        }
        dolly.track.put(0,new Rig.Key(new float[]{0,0,-30},false));
        obj.put(0,new Rig.Key(new float[]{0,0,30},false));
        ok(PlaneRender.needed(solo.surface(0,"plane",true,false),false));
        solo.editView(0f,90,true);
        ok(solo.deleteLayer(0)&&solo.editView==null&&!solo.orthographicEditView);
        Rig r = Rig.load("layer-test");
        ok(r.layers.isEmpty());
        ok(r.addLayerAt(true,0,4000)==0);
        Rig.Layer one=r.layers.get(0);
        ok(r.addLayerAt(true,500,4000)==-1);
        ok(r.trim(one,0,1000,4000));
        ok(r.addLayerAt(true,1000,4000)==1);
        Rig.Layer two=r.layers.get(1);
        ok(!r.trim(two,999,3000,4000));
        ok(r.trim(two,1000,2000,4000));
        one.track.put(0,new Rig.Key(new float[]{0,0,-2.5f},false));
        near(scale(.999f),2);near(scale(1),1);near(scale(2),1);
        two.track.put(1000,new Rig.Key(new float[]{40,0,-4.5f},false));
        two.track.put(2000,new Rig.Key(new float[]{0,0,-3.5f},false));
        near(scale(1.5f),1.25f);
        int cut=r.splitLayer(1,1500,4000);
        ok(cut==2);near(scale(1.499f),1.2496f);near(scale(1.5f),1.25f);
        ok(!r.trim(two,1000,1600,4000));
        int dup=r.duplicateLayer(cut,4000);
        ok(dup==3 && r.layers.get(dup).start==2000 && r.layers.get(dup).end==2500);
        ok(r.layers.get(dup).track.containsKey(2000));near(scale(2),1.25f);
        ok(r.deleteLayer(dup));ok(r.deleteLayer(cut));
        Rig.Layer n1=r.addLayer(false,0),n2=r.addLayer(false,0);
        ok(r.assign(n1,"first",true));ok(r.assign(n1,"second",true));
        ok(!r.assign(n2,"second",true));ok(r.assign(n2,"third",true));
        n1.track.put(0,new Rig.Key(new float[]{14,0,1},false));
        n2.track.put(0,new Rig.Key(new float[]{29,0,0},false));
        near(Rig.project("layer-test",2,"second",0,0,true),14);
        near(Rig.project("layer-test",2,"third",0,0,true),29);
        near(Rig.project("layer-test",2,"first",2,1,true),5f/6);
        near(Rig.project("layer-test",2,"outside",0,0,true),0);
        ok(r.deleteLayer(2));ok(r.assign(n2,"first",true));
        Rig scene=Rig.load("uturn");
        Rig.Layer camera=scene.addLayer(true,0);
        scene.plane("front").put(0,new Rig.Key(new float[]{0,0,10},false));
        scene.plane("rear").put(0,new Rig.Key(new float[]{0,0,1},false));
        camera.track.put(0,new Rig.Key(new float[]{0,0,5},false));
        camera.track.put(1000,new Rig.Key(new float[]{0,0,5,0,180},false));
        camera.track.put(2000,new Rig.Key(new float[]{0,0,5,0,360},false));
        near(Rig.project("uturn",0,"front",2,1,true),1);
        near(Rig.project("uturn",0,"rear",0,0,true),1000000);
        near(Rig.project("uturn",1,"rear",2,1,true),1.25f);
        near(Rig.project("uturn",1,"front",0,0,true),1000000);
        near(Rig.project("uturn",2,"front",0,0,true),0);
        ok(!Shots.active(.999f,1,1));ok(Shots.active(1,1,1));ok(!Shots.active(2,1,1));

        Rig orbit=Rig.load("orbit");
        Rig.Layer orbitCamera=orbit.addLayer(true,0), pivot=orbit.addLayer(false,0);
        Rig.Layer competitor=orbit.addLayer(false,0);
        ok(orbit.assign(pivot,orbitCamera.cameraMember(),true));
        ok(!orbit.assign(competitor,orbitCamera.cameraMember(),true));
        ok(orbit.assign(pivot,"left",true));
        ok(orbit.assign(pivot,"right",true));
        orbit.plane("left").put(0,new Rig.Key(new float[]{-10,0,0},false));
        orbit.plane("right").put(0,new Rig.Key(new float[]{10,0,0},false));
        pivot.track.put(0,new Rig.Key(new float[]{0,0,0,0,0},false));
        pivot.track.put(1000,new Rig.Key(new float[]{0,0,0,0,180},false));
        pivot.track.put(2000,new Rig.Key(new float[]{0,0,0,0,360},false));
        ScenePose half=orbit.cameraPose(1000,orbitCamera);
        near((float)half.origin.z,1000);near((float)half.forward.z,-1);
        ScenePose quarter=orbit.cameraPose(500,orbitCamera);
        near((float)quarter.origin.x,-1000);near((float)quarter.forward.x,1);
        near((float)orbit.cameraPose(2000,orbitCamera).origin.z,-1000);
        ScenePose group=ScenePose.from(pivot.track.pose(500));
        ScenePose left=group.child(ScenePose.from(orbit.plane("left").pose(500)));
        ScenePose right=group.child(ScenePose.from(orbit.plane("right").pose(500)));
        near((float)left.origin.minus(right.origin).z,20);
        near((float)left.forward.x,1);near((float)right.forward.x,1);
        ok(orbit.splitLayer(0,1500,3000)==1);
        Rig.Layer split=orbit.layers.get(1);
        ok(pivot.members.contains(split.cameraMember()));
        ok(orbit.deleteLayer(1) && !pivot.members.contains(split.cameraMember()));
        ok(new Rig.Key(new float[]{0,0,0,2,3},false).p[5]==0);

        scene.editView(0f,180,true);
        near(Rig.projectEdit("uturn",0,"front",2,1,true),1);
        near(Rig.projectEdit("uturn",0,"rear",0,0,true),0);
        near(Rig.project("uturn",0,"rear",0,0,true),1000000);
        scene.editView(null,0,false);
        near(Rig.projectEdit("uturn",0,"rear",0,0,true),1000000);

        ScenePose straight=ScenePose.from(new float[]{0,0,-5,0,0,0});
        PlaneProjection face=new PlaneProjection(
            ScenePose.from(new float[]{0,0,0,0,45,0}),straight);
        float[] m=face.matrix(ScenePose.FOCAL_LENGTH,1,1);
        near((m[0]*200 + m[2])/(m[6]*200+m[8]),164.71567f);
        near((-m[0]*200 + m[2])/(-m[6]*200+m[8]),-123.89934f);
        float leftHeight=m[4]*100/(-m[6]*200+m[8]);
        float rightHeight=m[4]*100/(m[6]*200+m[8]);
        ok(rightHeight>leftHeight);
        ok(face.visibleSource(200,100).size()==4);
        PlaneProjection edge=new PlaneProjection(
            ScenePose.from(new float[]{0,0,0,0,90,0}),straight);
        ok(edge.edgeOn && edge.visibleSource(200,100).isEmpty());
        PlaneProjection behind=new PlaneProjection(
            ScenePose.from(new float[]{0,0,0,0,180,0}),straight);
        ok(behind.back && !behind.edgeOn);
        near(behind.roll(),0);
        ok(behind.right.x>.99 && behind.down.y>.99);
        PlaneProjection crossing=new PlaneProjection(
            ScenePose.from(new float[]{0,0,-4.5f,0,45,0}),straight);
        List<double[]> visible=crossing.visibleSource(300,100);
        ok(visible.size()==4);
        for(double[] q:visible) {
            double depth=crossing.center.z+crossing.right.z*q[0]+crossing.down.z*q[1];
            ok(depth>=ScenePose.NEAR-1e-8);
        }
        PlaneProjection hidden=new PlaneProjection(
            ScenePose.from(new float[]{0,0,-6,0,0,0}),straight);
        ok(hidden.visibleSource(200,100).isEmpty());

        Rig.Track turntable=new Rig.Track();
        turntable.put(0,new Rig.Key(new float[]{60,-120,-3,0,0,0,0,0,60,-120,2},false));
        turntable.put(4000,new Rig.Key(new float[]{60,-120,-3,0,0,0,0,360,60,-120,2},false));
        ScenePose.Point target=new ScenePose.Point(60,-120,400);
        for(int ms=0;ms<=4000;ms+=10) {
            ScenePose eye=ScenePose.camera(turntable.pose(ms));
            ScenePose.Point cameraPoint=eye.local(target);
            near((float)cameraPoint.x,0);
            near((float)cameraPoint.y,0);
            near((float)cameraPoint.z,1000);
            near((float)eye.forward.dot(eye.right),0);
        }
        float[] travelling={0,0,-5,0,90,0};
        ScenePose.travel(travelling,200,0,450);
        near(travelling[0],450);
        near(travelling[2],-6);
        float[] tilted={0,0,-5,90,0,0};
        ScenePose.travel(tilted,0,0,450);
        near(tilted[1],450);
        near(tilted[2],-5);
        ok(new Rig.Key(tilted,false).p.length==Rig.AXES);

        Rig lens=Rig.load("zoom-keys");
        lens.addLayerAt(true,0,3000);
        float[] end=KeySync.DEFAULT_CAMERA.clone();
        end[Rig.LENS]=2;
        lens.layers.get(0).track.put(0,new Rig.Key(new float[]{0,0,-5,0,0,0},false));
        lens.layers.get(0).track.put(1000,new Rig.Key(end,false));
        for(int i=0;i<=2;i++){
            PlaneProjection p=lens.surface(i*500,"image",true,false);
            near((float)p.focal,1000*(1<<i));
            near((float)p.center.z,1000);
            near(Rig.project("zoom-keys",i*.5f,"image",2,1,true),1<<i);
        }

        // Check the entire clipped ordering against independent ray-plane
        // intersections. Multiple crossing planes need more than two passes.
        for(boolean ortho:new boolean[]{false,true}) {
            List<DepthScene.Part> input=new ArrayList<>(),parts=new ArrayList<>();
            List<PlaneProjection> poses=new ArrayList<>();
            for(float[] data:new float[][]{{0,0,0,0,45,0},{0,0,0,0,-45,0},
                    {0,0,0,45,0,0},{0,0,.05f,0,0,0},{0,0,.05f,0,0,0}}) {
                PlaneProjection p=new PlaneProjection(ScenePose.from(data),ScenePose.from(KeySync.DEFAULT_CAMERA));
                poses.add(p);
                input.add(new DepthScene.Part(null,DepthScene.depth(p,1,1,ortho),
                    new double[]{-180,-320,180,-320,180,320,-180,320}));
            }
            DepthScene.split(input,parts);
            for(double y=-120.41;y<128;y+=7)for(double x=-149.23;x<152;x+=7){
                int seen=0,mask=0,prior=-1;
                double last=Double.MAX_VALUE;
                for(DepthScene.Part part:parts){
                    boolean inside=true;
                    for(int k=0;k<part.area.length;k+=2) {
                        int n=(k+2)%part.area.length;
                        if((part.area[n]-part.area[k])*(y-part.area[k+1]) <
                            (part.area[n+1]-part.area[k+1])*(x-part.area[k])){inside=false;break;}
                    }
                    if(!inside)continue;
                    int idx=0;
                    while(input.get(idx).q!=part.q)idx++;
                    ok((mask & (1<<idx))==0);
                    mask|=1<<idx;seen++;
                    double delta=idx==0?-x:idx==1?x:idx==2?-y:0;
                    double distance=idx>=3?1010:(ortho?1000+delta:1000/(1-delta/1000));
                    ok(distance<last||distance==last&&idx>prior);
                    last=distance;prior=idx;
                }
                ok(seen==poses.size());
            }
        }

        // DetailPass high-res decode & zero-halo edge invariants
        ok(DetailPass.decodeCeiling(1600) >= 1920);
        ok(DetailPass.decodeCeiling(2160) >= 3840);
        int[] pixels = new int[71 * 59];
        for (int y = 0; y < 59; y++)
            for (int x = 0; x < 71; x++)
                pixels[y * 71 + x] = x < 23 ? 0xff202020 : x < 49 ? 0xffefefef : 0xff606060;
        int[] ref = pixels.clone();
        DetailPass.apply(pixels, 71, 59, 1.45f, 1.55f, .95f, 1);
        for (int i = 0; i < pixels.length; i++) ok(pixels[i] == ref[i]);
        Random random = new Random(97);
        for (int i = 0; i < ref.length; i++) ref[i] = random.nextInt();
        pixels = ref.clone();
        DetailPass.apply(pixels, 71, 59, 0, 0, 0, 0);
        ok(Arrays.equals(pixels, ref));
        DetailPass.apply(pixels, 71, 59, 1, .7f, .35f, 0);
        ok(!Arrays.equals(pixels, ref));
        for (int i = 0; i < pixels.length; i++) ok((pixels[i] >>> 24) == (ref[i] >>> 24));
        System.out.println("Astra 1.5 orbit, local travel, cuts, nonoverlap, exclusive Null, camera U-turn, and zero-halo DetailPass checks passed: " + count);
    }
}
