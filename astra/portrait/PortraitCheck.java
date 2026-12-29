package com.example.portraitcheck;
import android.app.*;
import android.os.Bundle;
import org.json.*;
import android.content.*;
import android.graphics.*;
import android.media.*;
import android.net.Uri;
import android.os.Looper;
import java.io.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;

/** Instrument the B45 application in a clean emulator and test portrait camera cuts through its MP4 exporter. */
public class PortraitCheck extends Instrumentation {
    static File root;
    static final String exporter="com.example.utils.Media3VideoExporter";
    static final List<Object> layers=new ArrayList<>(),keys=new ArrayList<>();
    static final List<String> order=new ArrayList<>();
    static int w=720,h=1280,fps=30;
    static float duration=24;
    static Uri source;
    static Context ctx;
    static final String project="portrait-test";
    static Class<?> type(String n)throws Exception{return Class.forName(exporter+"$"+n);}
    static Object create(String n,Object...args)throws Exception{
        for(Constructor<?> c:type(n).getConstructors())if(c.getParameterCount()==args.length)return c.newInstance(args);
        throw new AssertionError(n);
    }
    // Use Kotlin's own default constructor masks so defaults match this exact APK.
    static Object defaults(String name,Object... pairs)throws Exception{
        Constructor<?> c=Arrays.stream(type(name).getConstructors()).max(Comparator.comparingInt(Constructor::getParameterCount)).get();
        Class<?>[] types=c.getParameterTypes();
        int count=types.length-3;
        if(count!=52)throw new AssertionError(name+" "+count);
        Object[] args=new Object[types.length];
        for(int i=0;i<count;i++)if(types[i].isPrimitive())args[i]=Array.get(Array.newInstance(types[i],1),0);
        int[] mask={-1,-1};
        for(int i=0;i<pairs.length;i+=2){
            int at=(int)pairs[i]-1;args[at]=pairs[i+1];mask[at/32]&=~(1<<(at%32));
        }
        args[count]=mask[0];args[count+1]=mask[1];return c.newInstance(args);
    }
    static void photo(String id,Bitmap bitmap,String kind,float start,float length,float x,float y,float scale)throws Exception{
        File file=new File(root,id+".png");
        try(FileOutputStream out=new FileOutputStream(file)){bitmap.compress(Bitmap.CompressFormat.PNG,100,out);}
        Uri uri=Uri.fromFile(file);if(source==null)source=uri;
        layers.add(defaults("LayerExportSpec",1,kind,2,id,3,uri,4,"Photo",5,start,6,length,9,x,10,y,11,scale,52,true));
        order.add(0,"clip:"+id);
    }
    static void key(String id,float time,float x,float y,float size,float rotate,float alpha)throws Exception{
        keys.add(create("KeyframePoint",time,"overlay",x,y,size,rotate,alpha,id));
    }
    static Object singleton(String cls)throws Exception{return Class.forName(cls).getField("INSTANCE").get(null);}
    static Object proxy(String cls,InvocationHandler handler)throws Exception{
        return Proxy.newProxyInstance(PortraitCheck.class.getClassLoader(),new Class<?>[]{Class.forName(cls)},handler);
    }
    static void export(String file,boolean rig)throws Exception{
        Object config=defaults("ExportConfig",1,"720P",2,""+fps,5,duration,17,(float)w,18,(float)h,19,keys,
            20,(float)w,21,(float)h,26,"9:16",32,rig,37,layers,38,Arrays.asList("overlay","main"),39,order,52,project);
        Object proj=create("CanvasProjection",(float)w,(float)h,(float)w,(float)h);
        Object meta=create("VideoMetadata",w,h,(long)(duration*1000),(float)fps,0,8000000L);
        Object instance=singleton(exporter);
        Method fn=Arrays.stream(instance.getClass().getDeclaredMethods()).filter(m->m.getName().equals("exportWithMultiLayerCompositor")).findFirst().get();
        fn.setAccessible(true);
        Object unit=singleton("kotlin.Unit"),empty=singleton("kotlin.coroutines.EmptyCoroutineContext");
        CompletableFuture<Object> result=new CompletableFuture<>();
        Object continuation=proxy("kotlin.coroutines.Continuation",(o,m,a)->{
            if(m.getName().equals("getContext"))return empty;
            if(m.getName().equals("resumeWith")){result.complete(a[0]);return unit;}
            return "Glowmotion export";
        });
        Object pause=proxy("kotlin.jvm.functions.Function1",(o,m,a)->unit);
        Object progress=proxy("kotlin.jvm.functions.Function2",(o,m,a)->unit);
        File out=new File(root,file);
        Object started=fn.invoke(instance,ctx,source,out,config,meta,proj,w,h,0f,"portrait45",null,pause,progress,continuation);
        Object status=type("CompositorOutcome").isInstance(started) ? started:result.get(13,TimeUnit.MINUTES);
        System.out.println("Glowmotion MP4 compositor result "+status+", bytes="+out.length());
        if(!"SUCCESS".equals(String.valueOf(status))||out.length()<800)throw new AssertionError(status);
    }

    @Override public void onCreate(Bundle b){ super.onCreate(b); start(); }
    @Override public void onStart(){
        Bundle out=new Bundle();
        try {
            ctx=getTargetContext();
            root=ctx.getExternalFilesDir(null);
            if(root==null)throw new IOException("No external storage");
            Activity main=startActivitySync(new Intent().setClassName(ctx.getPackageName(),"com.example.MainActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            if (main==null || !ctx.getPackageName().equals("com.aistudio.glowmation.astra8"))throw new AssertionError();
            int code=ctx.getPackageManager().getPackageInfo(ctx.getPackageName(),0).versionCode;
            if(code!=45)throw new AssertionError(code);
            report("Android "+android.os.Build.VERSION.SDK_INT+" app "+main.getComponentName()+" v"+code);
            compose();
            export("portrait.mp4",true);
            MediaExtractor e=new MediaExtractor();
            e.setDataSource(new File(root,"portrait.mp4").getPath());
            e.selectTrack(0);
            int count=0;long end=0;
            while(e.getSampleTime()>=0){count++;end=Math.max(end,e.getSampleTime());if(!e.advance())break;}
            e.release();
            if(Math.abs(count-duration*fps)>1||end<23900000L)throw new AssertionError(count+" frames");
            out.putString("stream","PORTRAIT_PASS "+count+" frames; "+end+" us\n");
            finish(Activity.RESULT_OK,out);
        }catch(Throwable t){
            String diag=android.util.Log.getStackTraceString(t);
            android.util.Log.e("PortraitCheck",diag);
            out.putString("stream","Test failure "+diag.substring(0,Math.min(diag.length(),2500))+"\n");
            finish(Activity.RESULT_CANCELED,out);
        }
    }
    void report(String s){Bundle b=new Bundle();b.putString("stream",s+"\n");sendStatus(1,b);}
    // Camera and parent animation are read by the app from its native project rig.
    static final JSONArray controls=new JSONArray().put(true), rigData=new JSONArray().put(controls);
    static JSONArray k(int ms,double x,double y,double z,double pitch,double yaw,double roll)throws Exception{
        return new JSONArray().put(ms).put(false).put(x).put(y).put(z).put(pitch).put(yaw).put(roll);
    }
    static void track(boolean camera,int idx,int start,int end,JSONArray ks,String... ids) throws Exception{
        controls.put(new JSONArray().put(camera).put(idx).put(start).put(end).put(100).put(ks).put(new JSONArray(Arrays.asList(ids))));
    }
    static void plane(String id,float time,double z)throws Exception{
        rigData.put(new JSONArray().put(id).put(Math.round(time*1000)).put(false)
                    .put(0).put(0).put(z).put(0).put(0).put(0));
    }
    final Map<String,Uri> photos=new HashMap<>();
    final Map<String,Float> ratios=new HashMap<>();
    void readPhotos()throws Exception{
        for(String item:getContext().getAssets().list("")){
            if(!item.endsWith(".jpg")&&!item.endsWith(".png"))continue;
            String name=item.substring(0,item.length()-4);
            File saved=new File(root,item);
            try(InputStream in=getContext().getAssets().open(item);FileOutputStream dst=new FileOutputStream(saved)){
                byte[] buf=new byte[8192];for(int n;(n=in.read(buf))!=-1;)dst.write(buf,0,n);
            }
            BitmapFactory.Options opt=new BitmapFactory.Options();opt.inJustDecodeBounds=true;
            BitmapFactory.decodeFile(saved.getPath(),opt);
            if(opt.outWidth<=0||opt.outHeight<=0)continue;
            // Bound the decoded source budget on the emulator before timeline import.
            final int maxEdge=2100;
            if(Math.max(opt.outWidth,opt.outHeight)>maxEdge){
                Bitmap decoded=ImageDecoder.decodeBitmap(ImageDecoder.createSource(saved),(dec,info,src)->{
                    int x=info.getSize().getWidth(), y=info.getSize().getHeight();
                    float ratio=(float)maxEdge/Math.max(x,y);
                    dec.setTargetSize(Math.round(x*ratio),Math.round(y*ratio));
                    dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                });
                saved=new File(root,"import-"+item);
                try(FileOutputStream stream=new FileOutputStream(saved)){decoded.compress(Bitmap.CompressFormat.JPEG,97,stream);}
                opt.outWidth=decoded.getWidth();opt.outHeight=decoded.getHeight();decoded.recycle();
            }
            ratios.put(name,(float)opt.outWidth/opt.outHeight);
            photos.put(name,Uri.fromFile(saved));
            report(name+" "+opt.outWidth+" x "+opt.outHeight);
        }
        if(photos.size()<6)throw new AssertionError("Insufficient source images: "+photos.size());
    }
    String available(String options){
        for(String id:options.split(" "))if(photos.containsKey(id))return id;
        throw new AssertionError(options);
    }
    void layer(String id,String asset,float start,float end,float z)throws Exception{
        layers.add(defaults("LayerExportSpec",1,"overlay",2,id,3,photos.get(asset),4,"Photo",5,start,6,end-start,52,true));
        order.add(0,"clip:"+id);
        plane(id,start,z);
    }
    float fill(String name){return Math.max(1f,ratios.get(name)*h/w)/.55f;}
    // Each shot holds a foreground and background at separate depths. Native
    // layer curves and parent movement overlap during the short dissolves.
    void shot(int idx,String id,String option,float start,float end,float a,float b,float x0,float x1,float y0,float y1,int dir)throws Exception{
        String n=available(option);
        float begin=Math.max(0,start-.27f),stop=Math.min(duration,end+.11f);
        float base=fill(n);
        layer(id,n,begin,stop,0);
        float scale0=Math.min(9.8f,base*a),scale1=Math.min(9.8f,base*b);
        float r=dir*2.3f;
        key(id,begin,x0-dir*34,y0,Math.min(9.98f,scale0*1.12f),r*1.9f,idx==1?1:0);
        key(id,start+.08f,x0,y0,scale0,r,1);
        key(id,start+(end-start)*.52f,(x0+x1)*.5f,(y0+y1)*.5f,(scale0+scale1)*.5f,0,1);
        key(id,end-.2f,x1,y1,scale1,-r*.6f,1);
        key(id,stop,x1+dir*35,y1-24,Math.min(9.99f,scale1*1.08f),-r,1);
        int from=Math.round(start*1000), to=Math.round(end*1000);
        track(true,idx,from,to,new JSONArray()
            .put(k(from,-dir*18,10,-4.73,0,-dir*.45,0))
            .put(k(from+Math.min(430,(to-from)/3),-dir*10,6,-4.95,0,0,0))
            .put(k(to-200,dir*15,-12,-4.49,.18,dir*.5,.5*dir))
            .put(k(to,dir*24,-15,-4.29,.26,dir*.7,.8*dir)));
        track(false,idx,from,to,new JSONArray().put(k(from,0,0,0,0,dir*1.9,-dir*.45))
                .put(k(to,0,0,0,0,-dir*2.6,dir*.55)),"astra.camera:"+idx);
    }
    void detail(int idx,String n,String names,float start,float end,int dir,float width,float ypos)throws Exception{
        String asset=available(names);
        layer(n,asset,start,end,-.6f);
        float sc=width/(.55f*w);
        key(n,start,dir*132,ypos+198,sc*.85f,-dir*11,0);
        key(n,start+.34f,dir*21,ypos+24,sc*.94f,-dir*4.8f,.95f);
        key(n,end-.34f,-dir*14,ypos-9,sc,-dir*2,1);
        key(n,end,-dir*140,ypos-150,sc*1.11f,dir*2.5f,0);
        int s=Math.round(start*1000),e=Math.round(end*1000);
        track(false,idx+40,s,e,new JSONArray().put(k(s,0,35,0,0,dir*6,0)).put(k(e,0,-20,-.29,0,dir*-6,0)),n);
    }
    // Still graphic assets only. Position, timing, motion and compositing
    // are handled by Glowmotion's own tracks and MP4 pipeline.
    void keep(String id,Bitmap bitmap)throws Exception{
        File file=new File(root,"art-"+id+".png");
        try(FileOutputStream out=new FileOutputStream(file)){bitmap.compress(Bitmap.CompressFormat.PNG,100,out);}
        photos.put(id,Uri.fromFile(file));
        ratios.put(id,(float)bitmap.getWidth()/bitmap.getHeight());
        bitmap.recycle();
    }
    Paint solid(int color){
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setColor(color);return p;
    }
    Paint shaded(Shader shader){Paint p=solid(0xffffffff);p.setShader(shader);return p;}
    Paint grad(float x1,float y1,float x2,float y2,int... t){
        return shaded(new LinearGradient(x1,y1,x2,y2,t,null,Shader.TileMode.CLAMP));
    }
    void tri(Canvas c,Paint p,float... xy){
        Path a=new Path();a.moveTo(xy[0],xy[1]);for(int j=2;j<xy.length;j+=2)a.lineTo(xy[j],xy[j+1]);
        a.close();c.drawPath(a,p);
    }
    void envelope()throws Exception{
        Bitmap pic=Bitmap.createBitmap(1100,766,Bitmap.Config.ARGB_8888);Canvas c=new Canvas(pic);
        Paint paper=grad(91,81,946,649,0xfff0e4cb,0xffe5d1ae,0xffbca484);
        paper.setShadowLayer(31,4,32,0xbc010812);
        c.drawRoundRect(70,65,1030,665,9,9,paper);
        tri(c,grad(70,205,1030,555,0xffbca88b,0xfff6e4c6,0xffbaa37c),70,65,540,390,70,665);
        tri(c,grad(1029,270,652,598,0xffc6ad8c,0xffebdbbc,0xffa78860),1030,65,554,390,1030,665);
        Paint flap=grad(185,435,915,678,0xfffff3d9,0xffebd9b5,0xffc2a782);
        flap.setShadowLayer(8,0,-3,0x730e0d0a);
        tri(c,flap,70,665,498,345,599,345,1030,665);
        flap=grad(400,65,602,431,0xfff9edd2,0xffe8d6b4,0xfff7e8ca);
        flap.setShadowLayer(13,1,9,0x9d3a2105);
        tri(c,flap,71,66,1029,66,564,421,536,421);
        c.drawLine(72,65,1028,65,solid(0xfffcf0d7));
        Random gen=new Random(71);
        Paint fibre=solid(0x1d6c4632);fibre.setStrokeWidth(1.45f);
        for(int j=0;j<43000;j++)c.drawPoint(71+gen.nextInt(958),66+gen.nextInt(598),fibre);
        c.translate(550,390);
        Paint wax=grad(-45,-95,42,90,0xfffc7650,0xffb8271d,0xff7e1015,0xff4c0009);
        wax.setShadowLayer(11,2,8,0xb3280c04);
        Path seal=new Path();
        for(int n=0;n<=144;n++){
            double a=n*Math.PI/72, r=82+2*Math.cos(7*a)+3*Math.sin(4*a)+2*Math.cos(11*a);
            float x=(float)(Math.cos(a)*r),y=(float)(Math.sin(a)*r);
            if(n==0)seal.moveTo(x,y);else seal.lineTo(x,y);
        }
        seal.close();c.drawPath(seal,wax);
        c.drawCircle(0,0,69,grad(-28,-65,30,76,0xff650413,0xffa61519,0xffec6342));
        c.drawCircle(0,0,64,grad(-36,-75,25,60,0xffe76344,0xffbb1d17,0xff80070f));
        Paint ring=solid(0xff661014);ring.setStyle(Paint.Style.STROKE);ring.setStrokeWidth(3);
        c.drawCircle(0,0,55,ring);
        for(int j=0;j<12;j++){c.rotate(30);c.drawCircle(0,-46,2.25f,solid(0xfff9996f));}
        Path star=new Path();star.moveTo(0,-38);
        for(int j=1;j<10;j++){double a=j*Math.PI/5, r=j%2==1?16:38;star.lineTo((float)(r*Math.sin(a)),(float)(-r*Math.cos(a)));}
        star.close();c.drawPath(star,grad(-10,-38,7,33,0xffffbc8b,0xffe76449,0xff6d090c));
        keep("seal",pic);
    }
    void dial(boolean hand)throws Exception{
        Bitmap b=Bitmap.createBitmap(840,840,Bitmap.Config.ARGB_8888);Canvas c=new Canvas(b);
        c.translate(420,420);
        if(hand){
            Paint p=solid(0xffff5231);p.setShadowLayer(14,0,2,0x99fb2800);
            tri(c,p,-8,75,8,75,2,-321,-2,-321);
            c.drawCircle(0,0,24,grad(-19,-19,16,20,0xffffdfa2,0xffb87b30));
            c.drawCircle(0,0,12,solid(0xff1e1411));keep("hand",b);
        }else{
            Paint p=grad(-320,-320,230,320,0xffaa6525,0xffffebbc,0xffa56530,0xff7e4619,0xffffdc8a);
            p.setShadowLayer(18,0,17,0xa4000000);c.drawCircle(0,0,370,p);
            c.drawCircle(0,0,363,solid(0xff221914));
            c.drawCircle(0,0,355,shaded(new RadialGradient(-70,-174,510,0xff233846,0xff040c15,Shader.TileMode.CLAMP)));
            Paint thin=solid(0x95deb983);thin.setStyle(Paint.Style.STROKE);thin.setStrokeWidth(1.7f);
            c.drawCircle(0,0,346,thin);c.drawCircle(0,0,237,thin);c.drawCircle(0,0,243,thin);
            for(int j=0;j<60;j++){
                boolean major=j%5==0;
                Paint bar=solid(major?0xffffdda3:0xbbfcedda);bar.setStrokeWidth(major?10:4);
                c.drawLine(0,-333,0,major?-272:-306,bar);
                if(major)c.drawCircle(0,-259,4,bar);
                c.rotate(6);
            }
            Paint h=solid(0xffffdb99);h.setStrokeWidth(16);h.setStrokeCap(Paint.Cap.ROUND);
            c.drawLine(0,0,-114,-83,h);h.setStrokeWidth(9);c.drawLine(0,0,145,-136,h);
            keep("dial",b);
        }
    }
    void optics()throws Exception{
        Bitmap v=Bitmap.createBitmap(720,1280,Bitmap.Config.ARGB_8888);Canvas c=new Canvas(v);
        c.drawPaint(shaded(new RadialGradient(360,562,660,new int[]{0x11112434,0x33112434,0xa204121e,0xf0020a13},
                new float[]{0,.4f,.8f,1},Shader.TileMode.CLAMP)));
        c.drawPaint(grad(0,0,0,1280,0x24042034,0x0007252c,0x19000c12));
        keep("lens",v);
        Bitmap l=Bitmap.createBitmap(720,1280,Bitmap.Config.ARGB_8888);Canvas f=new Canvas(l);
        f.drawPaint(shaded(new RadialGradient(143,442,495,new int[]{0xaaffdeb3,0x6cff8533,0x33ff5118,0x00f85918},null,Shader.TileMode.CLAMP)));
        keep("warm",l);
        Bitmap s=Bitmap.createBitmap(720,1280,Bitmap.Config.ARGB_8888);Canvas d=new Canvas(s);
        Random g=new Random(105);
        for(int j=0;j<235;j++){
            float x=g.nextInt(720),y=g.nextInt(1280),r=g.nextFloat()*2+.45f;
            Paint q=solid(0xffffebc5);q.setAlpha(g.nextInt(136)+35);
            if(j%9==0){q.setShadowLayer(13,0,1,0x9cfa9e38);r+=1;}
            d.drawCircle(x,y,r,q);
        }
        keep("dust",s);
    }
    void pulse(String id,float at,int dir)throws Exception{
        layer(id,"warm",at-.4f,at+.34f,-.3f);
        key(id,at-.4f,-dir*363,89,2.85f,0,0);
        key(id,at-.09f,dir*85,-31,3.05f,0,.78f);
        key(id,at+.34f,dir*510,-180,3.22f,0,0);
    }
    void compose()throws Exception{
        readPhotos();
        envelope();dial(true);dial(false);optics();
        Bitmap base=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        base.eraseColor(0xff05090f);
        photo("main",base,"main",0,duration,0,0,2);
        shot(1,"a","flag portico",0,2.55f,1.32f,1.13f,174,68,31,-10,1);
        shot(2,"b","portico flag",2.55f,4.5f,1.14f,1.23f,-34,28,-35,-45,-1);
        shot(3,"c","pen ink",4.5f,6.7f,1.11f,1.32f,29,-26,-5,-57,1);
        shot(4,"d","sky tricolor coast",6.7f,8.56f,1.19f,1.12f,24,-45,34,14,-1);
        shot(5,"e","gears clock pen",8.56f,10.9f,1.28f,1.1f,-128,45,0,-5,1);
        shot(6,"f","grid sky",10.9f,12.96f,1.24f,1.16f,72,-68,28,6,-1);
        shot(7,"g","tricolor sky",12.96f,15.12f,1.10f,1.18f,-46,25,0,21,1);
        shot(8,"h","coast sky",15.12f,18.45f,1.16f,1.31f,64,-99,0,-54,-1);
        shot(9,"i","sky coast",18.45f,20.9f,1.28f,1.13f,24,-15,20,8,1);
        shot(10,"j","portico flag",20.9f,24,1.28f,1.13f,-55,20,30,-21,-1);
        layer("lens","lens",0,24,0);
        key("lens",0,0,0,2.28f,0,1);key("lens",24,0,0,2.28f,0,1);
        detail(1,"dispatch","seal",.17f,2.66f,1,551,168);
        detail(2,"letter","seal",6.24f,8.48f,-1,516,181);
        for(String name:new String[]{"dial","hand"}){
            layer(name,name,8.34f,11.06f,-.38f);
            boolean sweep="hand".equals(name);
            key(name,8.34f,-18,44,2.35f,-33,0);
            key(name,8.68f,-8,11,1.41f,0,1);
            key(name,9.43f,2,3,1.46f,sweep?125:0,1);
            key(name,10.20f,7,-12,1.49f,sweep?257:0,1);
            key(name,10.72f,13,-34,1.55f,sweep?350:0,1);
            key(name,11.06f,19,-57,2.2f,sweep?399:26,0);
        }
        detail(3,"return","seal",18.88f,23.42f,1,537,197);
        layer("dust","dust",0,24,-.22f);
        for(int i=0;i<9;i++)key("dust",3*i,(i%2==0?-57:54),183-i*45,2.77f,i*3,.64f);
        pulse("a1",2.55f,1);pulse("a2",6.7f,1);pulse("a3",8.56f,1);
        pulse("a4",10.9f,1);pulse("a5",15.12f,1);pulse("a6",20.9f,1);
        photo("fade",base,"overlay",23.34f,.66f,0,0,3);
        key("fade",23.34f,0,0,3,0,0);key("fade",24,0,0,3,0,1);
        base.recycle();
        Class<?> rc=Class.forName("com.example.astra.Rig");
        Method load=rc.getDeclaredMethod("load",String.class);load.setAccessible(true);
        Method read=rc.getDeclaredMethod("read",JSONArray.class);read.setAccessible(true);
        Object rig=load.invoke(null,project);read.invoke(rig,rigData);
        Method save=rc.getDeclaredMethod("save",String.class);save.setAccessible(true);save.invoke(rig,project);
        report("Camera and Null tracks "+(controls.length()-1)+", layers "+layers.size()+" keys "+keys.size());
    }
}
