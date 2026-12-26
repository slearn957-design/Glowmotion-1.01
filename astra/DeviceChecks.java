import java.lang.reflect.*;
import java.util.*;

/** Runs against the signed DEX in a clean emulator process. No user media. */
public class DeviceChecks {
    static Object call(Object obj,String name,Object... args)throws Exception {
        for(Method m:obj.getClass().getMethods())
            if(m.getName().equals(name)&&m.getParameterCount()==args.length)return m.invoke(obj,args);
        throw new NoSuchMethodException(name);
    }
    static void close(float actual,float expected) {
        if(Math.abs(actual-expected)>.1f)throw new AssertionError(actual+" differs from "+expected);
    }
    static Object clip(boolean enabled)throws Exception{
        Constructor<?> ctor=Arrays.stream(Class.forName("com.example.ui.screens.TimelineClip").getConstructors())
            .max(Comparator.comparingInt(Constructor::getParameterCount)).get();
        Class<?>[] types=ctor.getParameterTypes();Object[] args=new Object[types.length];
        for(int i=0;i<types.length;i++)if(types[i].isPrimitive())args[i]=Array.get(Array.newInstance(types[i],1),0);
        args[0]="clip1";args[1]="src";args[2]="main";args[3]="sample";
        args[args.length-4]=-16;args[args.length-3]=-1;args[args.length-2]=-1;
        Object clip=ctor.newInstance(args);
        call(clip,"setAiCutoutEnabled",enabled);return clip;
    }
    public static void main(String[] args)throws Exception{
        Class.forName("android.os.Looper").getMethod("prepareMainLooper").invoke(null);
        String ui="com.example.ui.screens.";
        for(String screen:new String[]{"EditorCanvasViewKt","ExportStudioViewKt","EditorToolSettingsViewsKt","VideoEditorState","EditorCanvasViewKt$EditorCanvasView$2$3$5$1$1","VideoEditorState$triggerMotionTracking$1$3$1"})
            Class.forName(ui+screen,false,DeviceChecks.class.getClassLoader()).getDeclaredMethods();
        Class.forName("com.example.utils.Media3VideoExporter",false,DeviceChecks.class.getClassLoader()).getDeclaredMethods();
        Object s=Class.forName(ui+"VideoEditorState").getConstructor().newInstance();
        call(s,"setSelectedTrackType","main");call(s,"setSelectedClipId","clip1");
        for(boolean previous:new boolean[]{false,true}){
            Object before=clip(previous);call(before,"setAiCutoutFeather",4f);
            Object now=clip(true);call(now,"setAiCutoutFeather",12f);
            Field f=s.getClass().getDeclaredField("astraBefore");f.setAccessible(true);f.set(s,before);
            call(s,"setMainClips",Collections.singletonList(now));
            call(s,"setCutoutBaking",true);call(s,"setActiveCutoutBakeClipId","clip1");
            call(s,"setAiCutoutEnabled",true);call(s,"cancelCutoutBake",true,false);
            Object restored=((List<?>)call(s,"getMainClips")).get(0);
            if((boolean)call(restored,"getAiCutoutEnabled")!=previous || (boolean)call(s,"getAiCutoutEnabled")!=previous)
                throw new AssertionError("stale cutout");
            close((float)call(restored,"getAiCutoutFeather"),4f);
        }
        System.out.println("Cutout cancellation and previous mask restoration passed");
        call(s,"setMotionTrackAnchorX",.8f);call(s,"setMotionTrackAnchorY",.25f);
        call(s,"setMotionTrackBiasX",0f);call(s,"setMotionTrackBiasY",0f);
        float[] xy=(float[])Class.forName("com.example.astra.Studio").getMethod("aim",Object.class,float.class,float.class).invoke(null,s,500f,800f);
        close(xy[0],150);close(xy[1],-200);
        System.out.println("Aim mapping passed");
        Class<?> rig=Class.forName("com.example.astra.Rig");
        Method load=rig.getDeclaredMethod("load",String.class);load.setAccessible(true);
        call(s,"setProjectId","test");call(s,"setHasNullLayer",true);
        Object project=load.invoke(null,"test");
        Field field=rig.getDeclaredField("tracks");field.setAccessible(true);
        Map[] track=(Map[])field.get(project);
        Constructor<?> key=Class.forName("com.example.astra.Rig$Key").getDeclaredConstructors()[0];key.setAccessible(true);
        track[0].put(0,key.newInstance(new float[4],false));
        track[0].put(1000,key.newInstance(new float[]{0,0,500,0},false));
        track[0].put(2000,key.newInstance(new float[]{0,0,0,0},true));
        track[1].put(0,key.newInstance(new float[]{10,0,0,0},false));
        for(float[] tc:new float[][]{{.5f,4f/3},{1f,2},{1.99f,2},{2f,1}}){
            call(s,"setCurrentTimeSecs",tc[0]);
            Object t=call(s,"computeMainTransforms","clip1");
            close((float)call(t,"getScale"),tc[1]);close((float)call(t,"getX"),-10*tc[1]);
        }
        System.out.println("Camera depth, Null parent, interpolation and jump checks passed");
    }
}
