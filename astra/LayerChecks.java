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

    public static void main(String[] args) {
        Rig solo=Rig.load("solo");
        Rig.Track obj=solo.plane("plane");
        obj.put(0,new Rig.Key(new float[]{100,-60,5},false));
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
