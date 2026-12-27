import android.content.*;
import android.graphics.*;
import android.media.*;
import android.net.Uri;
import android.os.Looper;
import java.io.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;

/** A synthetic timeline sent through the signed app's own Kotlin compositor and MP4 encoder. */
public class ExportProbe {
    static final File root=new File("/data/local/tmp/glowtest");
    static final String exporter="com.example.utils.Media3VideoExporter";
    static final List<Object> layers=new ArrayList<>(),keys=new ArrayList<>();
    static final List<String> order=new ArrayList<>();
    static int w=360,h=640,fps=120;
    static float duration=1;
    static Uri source;
    static Context ctx;
    static final String project="qa-scenes";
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
    static void init()throws Exception{
        Looper.prepareMainLooper();
        Class<?> activity=Class.forName("android.app.ActivityThread");
        Object thread=activity.getMethod("systemMain").invoke(null);
        Context base=(Context)activity.getMethod("getSystemContext").invoke(thread);
        ctx=new ContextWrapper(base){
            @Override public File getFilesDir(){return root;}
            @Override public File getCacheDir(){return root;}
            @Override public File getExternalFilesDir(String type){return root;}
            @Override public File getNoBackupFilesDir(){return root;}
            @Override public Context getApplicationContext(){return this;}
        };
        root.mkdirs();
    }
    static Object singleton(String cls)throws Exception{return Class.forName(cls).getField("INSTANCE").get(null);}
    static Object proxy(String cls,InvocationHandler handler)throws Exception{
        return Proxy.newProxyInstance(ExportProbe.class.getClassLoader(),new Class<?>[]{Class.forName(cls)},handler);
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
        Object started=fn.invoke(instance,ctx,source,out,config,meta,proj,w,h,0f,"qa43",null,pause,progress,continuation);
        Object status=type("CompositorOutcome").isInstance(started) ? started:result.get(5,TimeUnit.MINUTES);
        System.out.println("Glowmotion MP4 compositor result "+status+", bytes="+out.length());
        if(!"SUCCESS".equals(String.valueOf(status))||out.length()<800)throw new AssertionError(status);
    }
    static Bitmap card(int w,int h,int argb){
        Bitmap b=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);b.eraseColor(argb);return b;
    }
    static void run()throws Exception{
        init();
        photo("main",card(w,h,Color.BLACK),"main",0,1,0,0,1);
        photo("clipA",card(120,120,0xffff2020),"overlay",0,.75f,-75,0,.6f);
        photo("clipB",card(120,120,0xff18eaf5),"overlay",.25f,.75f,75,0,.6f);
        // Unassigned legacy keyframes must never collapse two overlays to one location.
        key(null,0,0,0,.6f,0,1);
        key(null,1,0,0,.6f,0,1);
        export("timing.mp4",false);
        MediaExtractor extractor=new MediaExtractor();
        String path=new File(root,"timing.mp4").getPath();extractor.setDataSource(path);
        extractor.selectTrack(0);int frames=0;
        do{
            long t=extractor.getSampleTime();if(t<0)break;
            if(Math.abs(t-Math.round(frames*1e6/fps))>1000)throw new AssertionError("Timestamp "+t+" at "+frames);
            frames++;
        }while(extractor.advance());
        extractor.release();
        if(frames!=120)throw new AssertionError("Expected 120 frames, received "+frames);
        MediaMetadataRetriever r=new MediaMetadataRetriever();r.setDataSource(path);
        for(int i:new int[]{0,15,29,30,45,75,89,90,105,119}){
            Bitmap b=r.getFrameAtIndex(i);int red=0,cyan=0;
            for(int y=0;y<b.getHeight();y+=3)for(int x=0;x<b.getWidth();x+=3){
                int c=b.getPixel(x,y);
                if(Color.red(c)>160&&Color.blue(c)<100)red++;
                if(Color.blue(c)>160&&Color.green(c)>140&&Color.red(c)<110)cyan++;
            }
            b.recycle();System.out.println("Frame "+i+" red="+red+" cyan="+cyan);
            if((red>6)!=(i<90)||(cyan>6)!=(i>=30))throw new AssertionError("Object timing at "+i);
        }
        r.release();System.out.println("120 samples in one second, exact PTS and both timed photo layers verified");
    }
    public static void main(String[] argv){
        try{run();System.exit(0);}catch(Throwable e){e.printStackTrace();System.exit(1);}
    }
}
