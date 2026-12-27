package com.example.astra;
import java.util.*;

public class LayerChecks {
    static int count;
    static void ok(boolean b){if(!b)throw new AssertionError("Layer/detail check "+count);count++;}
    static void near(float a,float b){ok(Math.abs(a-b)<.001f);}
    static float scale(float at){return Rig.project("layer-test",at,"main",2,1,true);}
    public static void main(String[] args){
        Rig r=Rig.load("layer-test");
        Rig.Layer one=r.layers.get(0),parent=r.layers.get(1);
        one.track.put(0,new Rig.Key(new float[]{0,0,500},false));
        Rig.Layer two=r.addLayer(true,1000);
        ok(two.trim(1000,2000,4000));ok(!two.trim(500,500,4000));
        ok(!two.trim(-1,1200,4000));ok(!two.trim(500,4200,4000));
        near(scale(.999f),2);near(scale(1),1);near(scale(2),2);
        two.crop=150;near(scale(1.5f),1.5f);
        two.track.put(1000,new Rig.Key(new float[]{40,0,100},false));
        two.track.put(2000,new Rig.Key(new float[]{0,0,300},false));
        near(scale(1.5f),1.875f);near(scale(2),2);
        ok(one.trim(0,3000,4000));near(scale(3.02f),1);
        parent.track.put(100,new Rig.Key(new float[]{10,0,0},false));
        Rig.Layer next=r.addLayer(false,1500);
        next.track.put(1500,new Rig.Key(new float[]{25,0,0},false));
        next.trim(1500,1800,4000);
        near(Rig.project("layer-test",1.499f,"main",0,0,true),-30.04f);
        near(Rig.project("layer-test",1.5f,"main",0,0,true),-55);
        near(Rig.project("layer-test",1.8f,"main",0,0,true),-18);
        List<Rig.Layer> snap=r.snapshot();int nc=r.nextCam,nn=r.nextNull;
        for(int i=0;i<40;i++)r.addLayer(i%2==0,10*i);
        ok(r.layers.size()==44);r.restore(snap,nc,nn);ok(r.layers.size()==4);
        near(scale(1.5f),1.875f);
        r.layers.remove(2);near(scale(1.5f),2);
        ok(DetailPass.decodeCeiling(1600)>=1920);
        ok(DetailPass.decodeCeiling(2160)>=3840);
        int[] pixels=new int[71*59];
        for(int y=0;y<59;y++)for(int x=0;x<71;x++)pixels[y*71+x]=x<23?0xff202020:x<49?0xffefefef:0xff606060;
        int[] ref=pixels.clone();
        DetailPass.apply(pixels,71,59,1.45f,1.55f,.95f,1);
        for(int i=0;i<pixels.length;i++)ok(pixels[i]==ref[i]);
        Random random=new Random(97);for(int i=0;i<ref.length;i++)ref[i]=random.nextInt();
        pixels=ref.clone();DetailPass.apply(pixels,71,59,0,0,0,0);ok(Arrays.equals(pixels,ref));
        DetailPass.apply(pixels,71,59,1,.7f,.35f,0);
        ok(!Arrays.equals(pixels,ref));
        for(int i=0;i<pixels.length;i++)ok((pixels[i]>>>24)==(ref[i]>>>24));
        System.out.println("Layer cut, independent Null, crop, trim and edge checks passed: "+count);
    }
}
