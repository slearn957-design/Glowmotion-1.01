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
            if(!item.endsWith(".jpg"))continue;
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
        key(id,begin,x0-dir*34,y0,Math.min(9.98f,scale0*1.12f),r*1.9f,0);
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
    void compose()throws Exception{
        readPhotos();
        Bitmap base=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        base.eraseColor(0xff05090f);
        photo("main",base,"main",0,duration,0,0,2);
        shot(1,"a","flag house portico",0,2.55f,1.34f,1.13f,-38,45,35,-10,1);
        shot(2,"b","house portico flag",2.55f,4.5f,1.21f,1.38f,-80,20,12,6,-1);
        shot(3,"c","ink pen clock",4.5f,6.7f,1.17f,1.4f,-15,-115,12,0,1);
        shot(4,"d","sky tricolor coast",6.7f,8.56f,1.25f,1.13f,24,-45,22,-28,-1);
        shot(5,"e","gears clock pen",8.56f,10.9f,1.28f,1.1f,-128,45,0,-5,1);
        shot(6,"f","grid plant sky",10.9f,12.96f,1.24f,1.16f,72,-68,28,6,-1);
        shot(7,"g","tricolor sky flag",12.96f,15.12f,1.11f,1.28f,-118,25,0,22,1);
        shot(8,"h","coast sky room",15.12f,18.2f,1.16f,1.29f,94,-158,0,5,-1);
        shot(9,"i","room coast sky",18.2f,21.3f,1.28f,1.11f,24,-15,-28,8,1);
        shot(10,"j","portico house flag",21.3f,24,1.1f,1.32f,-12,68,-25,7,-1);
        detail(1,"letter","pen ink clock",5.88f,8.44f,1,437,244);
        detail(2,"time","clock gears pen",8.71f,10.84f,-1,447,-45);
        detail(3,"one","flag house portico",18.57f,21.35f,1,371,-190);
        detail(4,"two","tricolor sky flag",18.82f,21.41f,-1,370,131);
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
