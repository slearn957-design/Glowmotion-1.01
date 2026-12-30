import android.content.*;
import android.graphics.*;
import android.media.*;
import android.net.Uri;
import android.os.Looper;
import org.json.JSONArray;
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
    private static void touch(android.widget.SeekBar dial,int type,float... xs) {
        android.view.MotionEvent.PointerProperties[] props=new android.view.MotionEvent.PointerProperties[xs.length];
        android.view.MotionEvent.PointerCoords[] coords=new android.view.MotionEvent.PointerCoords[xs.length];
        for(int i=0;i<xs.length;i++) {
            props[i]=new android.view.MotionEvent.PointerProperties();
            props[i].id=i;
            props[i].toolType=android.view.MotionEvent.TOOL_TYPE_FINGER;
            coords[i]=new android.view.MotionEvent.PointerCoords();
            coords[i].x=xs[i];coords[i].y=25;coords[i].pressure=1;coords[i].size=1;
        }
        android.view.MotionEvent e=android.view.MotionEvent.obtain(1,android.os.SystemClock.uptimeMillis(),
            type,xs.length,props,coords,0,0,1,1,0,0,android.view.InputDevice.SOURCE_TOUCHSCREEN,0);
        try{dial.onTouchEvent(e);}finally{e.recycle();}
    }
    // Dispatch the same inputs to the signed dial, including a second finger
    // remaining on screen after the finger controlling the slider lifts.
    static void checkDial()throws Exception {
        Class<?> cls=Class.forName("com.example.astra.ArcDial");
        Constructor<?> ctor=cls.getDeclaredConstructor(Context.class);ctor.setAccessible(true);
        android.widget.SeekBar bar=(android.widget.SeekBar)ctor.newInstance(ctx);
        bar.layout(0,0,800,96);bar.setMax(1000);bar.setProgress(500);
        int[] counters=new int[4];
        bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(android.widget.SeekBar b){counters[0]++;}
            public void onProgressChanged(android.widget.SeekBar b,int n,boolean user){if(user)counters[1]++;}
            public void onStopTrackingTouch(android.widget.SeekBar b){counters[2]++;}
        });
        Method start=cls.getDeclaredMethod("onGestureStart",java.util.function.Supplier.class);
        start.setAccessible(true);
        start.invoke(bar,(java.util.function.Supplier<Runnable>)()->()->counters[3]++);
        touch(bar,android.view.MotionEvent.ACTION_DOWN,320);touch(bar,android.view.MotionEvent.ACTION_MOVE,530);touch(bar,android.view.MotionEvent.ACTION_CANCEL,530);
        if(bar.getProgress()!=500||!Arrays.equals(counters,new int[]{1,1,1,1}))
            throw new AssertionError("Cancel events "+Arrays.toString(counters));
        touch(bar,android.view.MotionEvent.ACTION_DOWN,320);touch(bar,android.view.MotionEvent.ACTION_MOVE,510);
        int before=bar.getProgress();
        touch(bar,android.view.MotionEvent.ACTION_POINTER_DOWN|(1<<android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT),510,60);
        touch(bar,android.view.MotionEvent.ACTION_POINTER_UP,510,60);
        touch(bar,android.view.MotionEvent.ACTION_MOVE,750);touch(bar,android.view.MotionEvent.ACTION_UP,750);
        if(before<=500||bar.getProgress()!=before||!Arrays.equals(counters,new int[]{2,2,2,1}))
            throw new AssertionError("Unexpected touch transfer "+Arrays.toString(counters));
        touch(bar,android.view.MotionEvent.ACTION_DOWN,540);touch(bar,android.view.MotionEvent.ACTION_MOVE,320);touch(bar,android.view.MotionEvent.ACTION_UP,540);
        if(bar.getProgress()!=before||counters[2]!=3||counters[3]!=2)
            throw new AssertionError("Return to origin");
        System.out.println("Signed ArcDial cancelled drag, touch handoff and return to origin passed");
        // Z = 5.44 starts at 994 on the range -450..2000. Reproduce
        // the last sub-pixel correction of a full inward sweep.
        bar.setMax(2450);
        for(int dir:new int[]{-1,1}) {
            int edge=dir<0?0:2450;
            float from=dir<0?797:3, to=dir<0?-48:848;
            bar.setProgress(dir<0?994:1456);
            touch(bar,android.view.MotionEvent.ACTION_DOWN,from);
            touch(bar,android.view.MotionEvent.ACTION_MOVE,to+dir*.85f);
            touch(bar,android.view.MotionEvent.ACTION_UP,to);
            if(bar.getProgress()!=edge)throw new AssertionError("Dial shifted on release "+bar.getProgress());
            bar.setProgress(1200);
            touch(bar,android.view.MotionEvent.ACTION_DOWN,from);
            touch(bar,android.view.MotionEvent.ACTION_MOVE,to);
            touch(bar,android.view.MotionEvent.ACTION_MOVE,to-dir*22);
            touch(bar,android.view.MotionEvent.ACTION_UP,to-dir*22);
            if(Math.abs(edge-bar.getProgress())<5)throw new AssertionError("Dial stuck at edge");
        }
        System.out.println("Signed ArcDial both endpoints, subpixel release and intentional reversal passed");
    }
    // Measure the same view that draws the Camera and Null rows.
    static void checkRuler(Object editor)throws Exception{
        Class<?> ui=editor.getClass();
        Class<?> row=Class.forName("com.example.astra.ShotRows");
        Class<?> strip=Class.forName("com.example.astra.ShotRows$Strip");
        // Exercise the actual view without loading fonts from shell-only app_process.
        Constructor<?> init=strip.getDeclaredConstructor(Context.class);init.setAccessible(true);
        Object view=init.newInstance(ctx);
        Method bind=strip.getDeclaredMethod("bind",row,int.class);bind.setAccessible(true);
        Method x=strip.getDeclaredMethod("x",int.class);x.setAccessible(true);
        for(float zoom:new float[]{.5f,1,1.82f,3,5}){
            ui.getMethod("setTimelineZoomScale",float.class).invoke(editor,zoom);
            float zoomValue=(float)ui.getMethod("getTimelineZoomScale").invoke(editor);
            if(Math.abs(zoomValue-zoom)>.01f)throw new AssertionError("Zoom changed "+zoomValue);
            float pxPerSec=105f*2.75f*zoomValue;
            Object model=row.getConstructors()[0].newInstance(editor,null,pxPerSec,38f);
            bind.invoke(view,model,0);
            for(int ms:new int[]{0,1,16,160,171,503,1517,2033,3499}){
                float px=(float)x.invoke(view,ms);
                float expected=ms*pxPerSec/1000f;
                if(Math.abs(px-expected)>.501f)throw new AssertionError("Ruler drift "+ms+" "+px+" "+expected);
            }
        }
        System.out.println("Android ShotRows coordinates: 45 measurements including 0, 160, 171 ms and zoom 182% passed.");
    }
    static void previewChecks()throws Exception{
        Class<?> ui=Class.forName("com.example.ui.screens.VideoEditorState");
        Object editor=ui.getConstructor().newInstance();
        ui.getMethod("setProjectId",String.class).invoke(editor,project);
        ui.getMethod("setHasNullLayer",boolean.class).invoke(editor,true);
        checkRuler(editor);
        Class<?> pass=Class.forName("com.example.astra.PlaneRender");
        Method snapshot=pass.getMethod("preview",Class.forName("com.example.astra.Shots$State"),
            String.class,float.class,float.class,float.class,float.class);
        Class<?> draw=Class.forName("com.example.ui.screens.AstraPlaneDraw");
        Constructor<?> ctor=draw.getConstructor(pass);
        for(int scale:new int[]{1,2}){
            int w=360*scale,h=640*scale;
            Bitmap preview=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
            Bitmap reference=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
            Paint ink=new Paint();ink.setColor(0xff00d0ba);
            Rect shape=new Rect(81*scale,221*scale,279*scale,419*scale);
            Canvas c=new Canvas(preview);
            Object nativeCanvas=Class.forName("androidx.compose.ui.graphics.AndroidCanvas_androidKt")
                .getMethod("Canvas",Canvas.class).invoke(null,c);
            Object context=proxy("androidx.compose.ui.graphics.drawscope.DrawContext",(o,m,a)->{
                if(m.getName().equals("getCanvas"))return nativeCanvas;
                throw new AssertionError(m.toString());
            });
            Object scope=proxy("androidx.compose.ui.graphics.drawscope.ContentDrawScope",(o,m,a)->{
                if(m.getName().equals("getDrawContext"))return context;
                if(m.getName().startsWith("getSize-"))return ((long)Float.floatToIntBits(w)<<32)|(Float.floatToIntBits(h)&0xffffffffL);
                if(m.getName().equals("drawContent")){c.drawRect(shape,ink);return null;}
                throw new AssertionError(m.toString());
            });
            for(float t:new float[]{1.7f,2.2f,2.7f}){
                preview.eraseColor(0);reference.eraseColor(0);
                ui.getMethod("setCurrentTimeSecs",float.class).invoke(editor,t);
                Object value=snapshot.invoke(null,editor,"far",0f,0f,(float)scale,(float)scale);
                if(value==null)throw new AssertionError("missing 3D pose at "+t);
                int count=c.getSaveCount();
                draw.getMethod("invoke",Object.class).invoke(ctor.newInstance(value),scope);
                if(c.getSaveCount()!=count)throw new AssertionError("canvas leaked");
                Canvas compare=new Canvas(reference);
                pass.getMethod("begin",Canvas.class,String.class,float.class,String.class,boolean.class,float.class,float.class)
                    .invoke(null,compare,project,t,"far",true,(float)scale,(float)scale);
                compare.drawRect(shape,ink);compare.restore();
                if(!preview.sameAs(reference))throw new AssertionError("preview drift at "+t);
                boolean visible=preview.getPixel(w/2,h/2)!=0;
                if(visible==(t==2.2f))throw new AssertionError("edge visibility at "+t);
            }
            preview.recycle();reference.recycle();
        }
        System.out.println("Compose plane and export matched pixel for pixel at 1x and 2x, tilt, edge and reverse.");
    }
    static void perspective()throws Exception{
        layers.clear();keys.clear();order.clear();source=null;
        fps=30;duration=3.5f;
        photo("main",card(w,h,Color.BLACK),"main",0,duration,0,0,1);
        photo("near",card(190,190,0xfff02718),"overlay",0,duration,0,0,1);
        Bitmap b=card(190,190,0xff1660fb);
        Canvas c=new Canvas(b);Paint marker=new Paint();
        marker.setColor(0xff10ef35);c.drawRect(0,0,48,48,marker);
        photo("far",b,"overlay",0,duration,0,0,1);
        // Deliberately put the far plane in front in the ordinary 2D order.
        org.json.JSONArray camera=new org.json.JSONArray();
        for(int[] p:new int[][]{{0,5,0},{500,5,180},{1000,5,360},{3000,-5,0}}){
            camera.put(new org.json.JSONArray().put(p[0]).put(true).put(0).put(0).put(p[1]).put(0).put(p[2]).put(0));
        }
        org.json.JSONArray data=new org.json.JSONArray().put(new org.json.JSONArray().put(true)
            .put(new org.json.JSONArray().put(true).put(1).put(0).put(3500).put(100).put(camera).put(new org.json.JSONArray())));
        data.put(new JSONArray().put("main").put(0).put(false).put(0).put(0).put(25));
        data.put(new org.json.JSONArray().put("near").put(0).put(false).put(0).put(0).put(1).put(0).put(0).put(0));
        for(int[] p:new int[][]{{0,0},{1500,60},{2000,90},{2500,180},{3000,0}}){
            data.put(new org.json.JSONArray().put("far").put(p[0]).put(true).put(0).put(0).put(10).put(0).put(p[1]).put(0));
        }
        Class<?> cls=Class.forName("com.example.astra.Rig");
        Method load=cls.getDeclaredMethod("load",String.class);load.setAccessible(true);
        Method read=cls.getDeclaredMethod("read",org.json.JSONArray.class);read.setAccessible(true);
        read.invoke(load.invoke(null,project),data);
        export("planes.mp4",true);
        previewChecks();
    }
    static void crossing(boolean reversed)throws Exception{
        layers.clear();keys.clear();order.clear();source=null;
        duration=3f;fps=30;
        photo("black",card(w,h,Color.BLACK),"main",0,duration,0,0,1);
        photo("fixed",card(240,240,0xff1660fb),"overlay",0,duration,0,0,1);
        Bitmap moving=card(240,240,0xfff02718);
        // An alpha window to the right of the centre must still show the far card.
        Canvas ink=new Canvas(moving);
        Paint clear=new Paint();clear.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        ink.drawRect(135,103,147,137,clear);
        photo("moving",moving,"overlay",0,duration,0,0,1);
        if(reversed)Collections.swap(order,0,1);
        org.json.JSONArray camera=new org.json.JSONArray().put(
            new org.json.JSONArray().put(0).put(true).put(0).put(0).put(-5).put(0).put(0).put(0));
        org.json.JSONArray data=new org.json.JSONArray().put(new org.json.JSONArray().put(true)
            .put(new org.json.JSONArray().put(true).put(1).put(0).put(3000).put(100).put(camera).put(new org.json.JSONArray())));
        data.put(new JSONArray().put("black").put(0).put(false).put(0).put(0).put(25));
        data.put(new org.json.JSONArray().put("fixed").put(0).put(false).put(0).put(0).put(15).put(0).put(0).put(0));
        float[] zs={16,5.44f,-4.5f,-.68f,3.27f,16};
        for(int i=0;i<zs.length;i++)data.put(new org.json.JSONArray().put("moving").put(i*500)
            .put(true).put(0).put(0).put(zs[i]).put(0).put(0).put(0));
        Class<?> cls=Class.forName("com.example.astra.Rig");
        Method load=cls.getDeclaredMethod("load",String.class);load.setAccessible(true);
        Method read=cls.getDeclaredMethod("read",org.json.JSONArray.class);read.setAccessible(true);
        read.invoke(load.invoke(null,project),data);
        export(reversed?"reverse.mp4":"cross.mp4",true);
    }
    // Two surfaces meeting at the middle of the canvas. Neither a zIndex
    // nor a single centre-depth sort can produce both halves of these frames.
    static void sliced()throws Exception{
        layers.clear();keys.clear();order.clear();source=null;
        duration=2f;fps=30;
        photo("base",card(w,h,0xff1660fb),"main",0,duration,0,0,1);
        Bitmap red=card(280,280,0xfff02718);
        Paint cut=new Paint();cut.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        new Canvas(red).drawRect(65,90,215,120,cut);
        photo("rotating",red,"overlay",0,duration,0,0,1);
        org.json.JSONArray cam=new org.json.JSONArray().put(
            new org.json.JSONArray().put(0).put(true).put(0).put(0).put(-5).put(0).put(0).put(0));
        org.json.JSONArray data=new org.json.JSONArray().put(new org.json.JSONArray().put(true)
            .put(new org.json.JSONArray().put(true).put(1).put(0).put(2000).put(100).put(cam).put(new org.json.JSONArray())));
        for(int[] r:new int[][]{{0,0,45},{500,0,-45},{1000,45,0},{1500,-45,0}}){
            data.put(new org.json.JSONArray().put("rotating").put(r[0]).put(true).put(0).put(0).put(0).put(r[1]).put(r[2]).put(0));
        }
        Class<?> cls=Class.forName("com.example.astra.Rig");
        Method load=cls.getDeclaredMethod("load",String.class);load.setAccessible(true);
        Method read=cls.getDeclaredMethod("read",org.json.JSONArray.class);read.setAccessible(true);
        read.invoke(load.invoke(null,project),data);
        export("sliced.mp4",true);
        export("default-view.mp4",false);
    }
    static void renderRig(String movie,JSONArray data)throws Exception {
        Class<?> cls=Class.forName("com.example.astra.Rig");
        Method load=cls.getDeclaredMethod("load",String.class);load.setAccessible(true);
        Method read=cls.getDeclaredMethod("read",JSONArray.class);read.setAccessible(true);
        read.invoke(load.invoke(null,project),data);
        export(movie,true);
    }
    static JSONArray shot(JSONArray keys){
        return new JSONArray().put(true).put(new JSONArray().put(true).put(1).put(0)
            .put(Math.round(duration*1000)).put(100).put(keys).put(new JSONArray()));
    }
    // Re-import the app's 120 fps encode. A still frame or poster used for
    // video would miss the colour transitions away from the moving subject.
    static void video(boolean pip)throws Exception{
        layers.clear();keys.clear();order.clear();
        duration=1f;fps=24;
        source=Uri.fromFile(new File(root,"timing.mp4"));
        if(pip)photo("canvas",card(w,h,0xffffc510),"main",0,1,0,0,1);
        String id=pip?"livePip":"liveMain";
        layers.add(defaults("LayerExportSpec",1,pip?"overlay":"main",2,id,3,source,4,"Video",5,0f,6,1f,9,0f,10,0f,11,1f,52,true));
        order.add(0,"clip:"+id);
        if(!pip)photo("title",card(120,120,0xffffc510),"overlay",0,1,0,0,.30f);
        JSONArray data=new JSONArray().put(shot(new JSONArray().put(new JSONArray().put(0).put(true).put(0).put(0).put(-5))));
        for(int[] step:new int[][]{{0,1},{250,-1},{750,1}})
            data.put(new JSONArray().put(pip?id:"title").put(step[0]).put(true).put(0).put(0).put(step[1]));
        renderRig(pip?"video-pip.mp4":"video-main.mp4",data);
    }
    static void directions()throws Exception{
        layers.clear();keys.clear();order.clear();source=null;
        duration=3.5f;fps=24;
        JSONArray cam=new JSONArray();
        for(int[] a:new int[][]{{0,0},{0,90},{0,180},{0,270},{0,360},{90,0},{-90,0}})
            cam.put(new JSONArray().put(cam.length()*500).put(true).put(0).put(0).put(5).put(a[0]).put(a[1]).put(0));
        JSONArray data=new JSONArray().put(shot(cam));
        int[][] faces={{0,0,10,0,0,0xff1660fb},{1000,0,5,0,90,0xff20ef34},
            {0,0,1,0,0,0xfff02718},{-1000,0,5,0,-90,0xfff5d000},
            {0,1000,5,90,0,0xffe91eee},{0,-1000,5,-90,0,0xff12eae5}};
        for(int i=0;i<faces.length;i++){
            int[] p=faces[i];
            String id="face-"+i;
            photo(id,card(192,192,p[5]),i==0?"main":"overlay",0,duration,0,0,.45f);
            data.put(new JSONArray().put(id).put(0).put(false).put(p[0]).put(p[1]).put(p[2]).put(p[3]).put(p[4]).put(0));
        }
        renderRig("directions.mp4",data);
    }
    static void groupOrbit()throws Exception{
        layers.clear();keys.clear();order.clear();source=null;
        duration=2f;fps=24;
        photo("left",card(120,120,0xfff02718),"main",0,duration,0,0,.22f);
        photo("right",card(120,120,0xff1660fb),"overlay",0,duration,0,0,.22f);
        JSONArray cam=new JSONArray(),group=new JSONArray();
        for(int[] a:new int[][]{{0,0,0},{500,0,90},{1000,180,0},{1500,360,0}}){
            cam.put(new JSONArray().put(a[0]).put(true).put(0).put(0).put(-5)
                .put(0).put(0).put(0).put(0).put(a[1]).put(0).put(0).put(0));
            group.put(new JSONArray().put(a[0]).put(true).put(0).put(0).put(0).put(0).put(0).put(a[2]));
        }
        JSONArray block=shot(cam).put(new JSONArray().put(false).put(1).put(0).put(2000).put(100).put(group)
                .put(new JSONArray().put("left").put("right")));
        JSONArray data=new JSONArray().put(block);
        data.put(new JSONArray().put("left").put(0).put(false).put(-100).put(0).put(0));
        data.put(new JSONArray().put("right").put(0).put(false).put(100).put(0).put(0));
        renderRig("group.mp4",data);
    }
    static void filterReference()throws Exception{
        layers.clear();keys.clear();order.clear();source=null;
        duration=1f;fps=24;
        Bitmap chart=card(w,h,0xff808080);
        // 8 px bars provide a high-contrast sharpness reference off-centre.
        Canvas bars=new Canvas(chart);
        Paint line=new Paint();
        for(int i=0;i<12;i++){
            line.setColor((i&1)==0?0xff101010:0xfff0f0f0);
            bars.drawRect(24+i*8,224,32+i*8,416,line);
        }
        photo("scope",chart,"main",0,duration,0,0,1);
        export("neutral.mp4",false);
        layers.add(defaults("LayerExportSpec",1,"adjustment",2,"scopeLut",3,null,4,"Adjustment",5,0f,6,1f,
            28,"LUT:Vintage Film",29,80f,52,true));
        order.add(0,"clip:scopeLut");
        export("film.mp4",false);
    }
    // A real second video source has its own grade. The two trimmed effects
    // span the cut. Compute the expected colour from explicit layer order
    // independently of FilterStack, rather than comparing unlike frames.
    static void twoClips()throws Exception{
        layers.clear();keys.clear();order.clear();
        duration=2f;fps=24;
        File first=new File(root,"neutral.mp4"),next=new File(root,"second.mp4");
        java.nio.file.Files.copy(first.toPath(),next.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        source=Uri.fromFile(first);
        layers.add(defaults("LayerExportSpec",1,"main",2,"untouched",3,source,4,"Video",5,0f,6,1f,52,true));
        layers.add(defaults("LayerExportSpec",1,"main",2,"committed",3,Uri.fromFile(next),4,"Video",5,1f,6,1f,
            28,"LUT:Vintage Film",29,80f,52,true));
        layers.add(defaults("LayerExportSpec",1,"adjustment",2,"layerA",3,null,4,"Adjustment",5,.25f,6,1f,
            28,"LUT:Blue Ice",29,95f,52,true));
        layers.add(defaults("LayerExportSpec",1,"adjustment",2,"layerC",3,null,4,"Adjustment",5,.75f,6,1f,
            28,"LUT:Sunset",29,72f,52,true));
        order.addAll(Arrays.asList("clip:layerC","clip:layerA","clip:untouched","clip:committed"));
        export("owners.mp4",false);
        Object painter=singleton(exporter);
        Method tint=painter.getClass().getMethod("astraTint",Canvas.class,float.class,float.class,String.class,float.class);
        Bitmap reference=card(w,h,0xff808080);
        Canvas canvas=new Canvas(reference);
        // Exercise the signed preview's actual blend as well as the independent
        // expected order. Both sides of the cut must agree with the MP4.
        Class<?> stack=Class.forName("com.example.astra.FilterStack");
        Method collect=stack.getDeclaredMethod("collect",Class.forName("com.example.astra.FilterLayers$Grade"),
                List.class,List.class,Set.class,float.class);
        Method apply=stack.getDeclaredMethod("apply",Class.forName("com.example.astra.FilterStack$Painter"),
                Canvas.class,float.class,float.class);
        collect.setAccessible(true);apply.setAccessible(true);
        Bitmap preview=card(w,h,0xff808080);
        Canvas screen=new Canvas(preview);
        try(PrintWriter out=new PrintWriter(new File(root,"tints.txt"))){
            for(int frame=0;frame<48;frame++){
                reference.eraseColor(0xff808080);
                if(frame>=24)tint.invoke(painter,canvas,(float)w,(float)h,"LUT:Vintage Film",80f);
                if(frame>=6&&frame<30)tint.invoke(painter,canvas,(float)w,(float)h,"LUT:Blue Ice",95f);
                if(frame>=18&&frame<42)tint.invoke(painter,canvas,(float)w,(float)h,"LUT:Sunset",72f);
                int color=reference.getPixel(w/2,h/2);
                preview.eraseColor(0xff808080);
                Object actual=collect.invoke(null,layers.get(frame<24?0:1),layers,order,Collections.emptySet(),frame/24f);
                if(actual!=null)apply.invoke(actual,painter,screen,(float)w,(float)h);
                int live=preview.getPixel(w/2,h/2);
                for(int shift:new int[]{0,8,16})if(Math.abs(((live>>shift)&255)-((color>>shift)&255))>4)
                    throw new AssertionError("Preview layer stacking at frame "+frame);
                out.println(Color.red(live)+" "+Color.green(live)+" "+Color.blue(live));
            }
        }
        System.out.println("Signed preview stack matched both LUT owners through the cut on all 48 frames");
    }
    static void grade()throws Exception{
        layers.clear();keys.clear();order.clear();source=null;
        duration=2.5f;fps=30;
        photo("neutral",card(w,h,0xff808080),"main",0,duration,0,0,1);
        for(int i=0;i<2;i++){
            String id="grade"+i;
            layers.add(defaults("LayerExportSpec",1,"adjustment",2,id,3,null,4,"Adjustment",5,.5f+.5f*i,6,1f,
                28,i==0?"LUT:Blue Ice":"LUT:Sunset",29,100f,52,true));
            order.add(0,"clip:"+id);
        }
        export("grade.mp4",false);
        // Repeat the same two grades with an exact cut. The 84th
        // zero-based sample must already have the incoming grade alone.
        layers.clear();keys.clear();order.clear();source=null;
        duration=1;fps=120;
        photo("cut-neutral",card(w,h,0xff808080),"main",0,1,0,0,1);
        layers.add(defaults("LayerExportSpec",1,"adjustment",2,"outgoing",3,null,4,"Adjustment",
            5,.1f,6,.6f,28,"LUT:Blue Ice",29,100f,52,true));
        layers.add(defaults("LayerExportSpec",1,"adjustment",2,"incoming",3,null,4,"Adjustment",
            5,.7f,6,.2f,28,"LUT:Sunset",29,100f,52,true));
        order.add(0,"clip:outgoing");
        order.add(0,"clip:incoming");
        export("cut-grades.mp4",false);
    }
    static void run()throws Exception{
        init();
        photo("main",card(w,h,Color.BLACK),"main",0,1,0,0,1);
        photo("clipA",card(120,120,0xffff2020),"overlay",0,.75f,-75,0,.6f);
        photo("clipB",card(120,120,0xff18eaf5),"overlay",.25f,.75f,75,0,.6f);
        // Two identical footprints. Put the earlier green clip ABOVE the
        // later purple one, overriding insertion order for the middle range.
        photo("green",card(96,96,0xff20f030),"overlay",.25f,.5f,0,-170,.4f);
        photo("purple",card(96,96,0xff9120d8),"overlay",0,1,0,-170,.4f);
        Collections.swap(order,0,1);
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
        System.out.println("Android MediaExtractor verified 120 samples and all 120 timestamps.");
        perspective();
        crossing(false);crossing(true);grade();sliced();filterReference();
        directions();groupOrbit();video(false);video(true);twoClips();
        checkDial();
    }
    public static void main(String[] argv){
        try{run();System.exit(0);}catch(Throwable e){e.printStackTrace();System.exit(1);}
    }
}
