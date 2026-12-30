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
        if(!Float.isFinite(actual)||Math.abs(actual-expected)>.1f)throw new AssertionError(actual+" differs from "+expected);
    }
    static Object clip(boolean enabled)throws Exception{
        return media("clip1","main",enabled);
    }
    static Object media(String id,String type,boolean enabled)throws Exception {
        Constructor<?> ctor=Arrays.stream(Class.forName("com.example.ui.screens.TimelineClip").getConstructors())
            .max(Comparator.comparingInt(Constructor::getParameterCount)).get();
        Class<?>[] types=ctor.getParameterTypes();Object[] args=new Object[types.length];
        for(int i=0;i<types.length;i++)if(types[i].isPrimitive())args[i]=Array.get(Array.newInstance(types[i],1),0);
        args[0]=id;args[1]="src";args[2]=type;args[3]="sample";
        args[args.length-4]=-16;args[args.length-3]=-1;args[args.length-2]=-1;
        Object clip=ctor.newInstance(args);
        call(clip,"setAiCutoutEnabled",enabled);return clip;
    }
    static void filters(Class<?> state)throws Exception {
        Class<?> api=Class.forName("com.example.astra.FilterLayers");
        Class<?> editor=Class.forName("com.example.astra.FilterLayers$Editor");
        Method begin=api.getMethod("begin",editor),add=api.getMethod("add",editor);
        Object e=state.getConstructor().newInstance();
        call(e,"setProjectId","filters-test");
        Object a=media("one","main",false),b=media("two","main",false);
        call(a,"setDurationSecs",6f);call(b,"setDurationSecs",6f);call(b,"setStartSecs",6f);
        call(e,"setMainClips",Arrays.asList(a,b));
        call(e,"setSelectedTrackType","main");call(e,"setSelectedClipId","one");
        begin.invoke(null,e);
        call(e,"applyFilterToSelectedLayer","LUT:Tokyo Neon");
        Object layer=add.invoke(null,e);
        if(!"LUT:Tokyo Neon".equals(call(layer,"getAppliedFilter")))throw new AssertionError("LUT transfer");
        call(e,"setSelectedTrackType","main");call(e,"setSelectedClipId","one");
        if(!"None".equals(api.getMethod("name",editor).invoke(null,e)))throw new AssertionError("Default leaked");
        begin.invoke(null,e);
        call(e,"applyFilterToSelectedLayer","LUT:Vintage Film");
        call(e,"clearToolSession");
        call(e,"setSelectedTrackType","main");call(e,"setSelectedClipId","two");
        if(!"None".equals(api.getMethod("name",editor).invoke(null,e)))throw new AssertionError("Second clip changed");
        begin.invoke(null,e);
        call(e,"applyFilterToSelectedLayer","LUT:Sunset");
        call(e,"clearToolSession");
        if(!"LUT:Sunset".equals(api.getMethod("name",editor).invoke(null,e)))throw new AssertionError("B lost its own LUT");
        call(e,"setSelectedTrackType",(Object)null);call(e,"setSelectedClipId",(Object)null);
        begin.invoke(null,e);
        call(e,"applyFilterToSelectedLayer","LUT:Blue Ice");
        call(e,"clearToolSession");
        List<?> adjustments=(List<?>)call(e,"getAdjustmentClips");
        if(adjustments.size()!=2)throw new AssertionError("Second adjustment row");
        if(!"LUT:Tokyo Neon".equals(call(adjustments.get(0),"getAppliedFilter"))||
           !"LUT:Blue Ice".equals(call(adjustments.get(1),"getAppliedFilter")))throw new AssertionError("Cross-row write");
        call(adjustments.get(1),"setFilterIntensity",37f);
        String id=(String)call(adjustments.get(1),"getId");
        float oldStart=(float)call(adjustments.get(1),"getStartSecs");
        Method trim=api.getMethod("trim",editor,String.class,int.class,int.class);
        if(!(boolean)trim.invoke(null,e,id,1000,3000))throw new AssertionError("Filter trim");
        if((boolean)trim.invoke(null,e,id,2000,2000))throw new AssertionError("Empty trim");
        call(e,"performUndo");
        close((float)call(((List<?>)call(e,"getAdjustmentClips")).get(1),"getStartSecs"),oldStart);
        call(e,"performRedo");
        adjustments=(List<?>)call(e,"getAdjustmentClips");
        close((float)call(adjustments.get(1),"getStartSecs"),1f);
        close((float)call(adjustments.get(1),"getDurationSecs"),2f);
        if(!(boolean)call(e,"deleteClipById",id))throw new AssertionError("Filter delete");
        List<?> afterDelete=(List<?>)call(e,"getAdjustmentClips");
        if(afterDelete.size()!=1||!"LUT:Tokyo Neon".equals(call(afterDelete.get(0),"getAppliedFilter")))
            throw new AssertionError("Filter deletion touched wrong owner");
        call(e,"performUndo");
        adjustments=(List<?>)call(e,"getAdjustmentClips");
        if(adjustments.size()!=2||!id.equals(call(adjustments.get(1),"getId")))throw new AssertionError("Restore filter");
        close((float)call(adjustments.get(1),"getFilterIntensity"),37f);
        System.out.println("Filter trim, undo/redo, delete and restore passed");
        List<Object> originals=new ArrayList<>((List<?>)call(e,"getMainClips"));
        originals.addAll(adjustments);
        Class<?> pm=Class.forName("com.example.utils.ProjectPersistenceManager");
        Object manager=pm.getField("INSTANCE").get(null);
        Method serialize=pm.getDeclaredMethod("serializeClips",List.class);
        Method deserialize=pm.getDeclaredMethod("deserializeClips",Class.forName("android.content.Context"),
                            Class.forName("org.json.JSONArray"),List.class);
        serialize.setAccessible(true);deserialize.setAccessible(true);
        Object saved=serialize.invoke(manager,originals);
        Object parsed=saved.getClass().getConstructor(String.class).newInstance(saved.toString());
        List<?> reloaded=(List<?>)deserialize.invoke(manager,null,parsed,new ArrayList<>());
        if(reloaded.size()!=4)throw new AssertionError("Saved filter rows "+reloaded.size());
        for(int i=0;i<4;i++) {
            Object original=originals.get(i),loaded=reloaded.get(i);
            for(String getter:new String[]{"getId","getAppliedFilter","getFilterIntensity","getStartSecs","getDurationSecs"})
                if(!Objects.equals(call(original,getter),call(loaded,getter)))throw new AssertionError("Filter JSON "+i+" "+getter);
        }
        if(!"LUT:Vintage Film".equals(call(reloaded.get(0),"getAppliedFilter")))throw new AssertionError("Clip LUT");
        if(!"LUT:Sunset".equals(call(reloaded.get(1),"getAppliedFilter")))throw new AssertionError("Second clip LUT");
        // A preview transfer must keep an existing committed grade as well as
        // the never-edited default of the other case.
        call(e,"setSelectedTrackType","main");call(e,"setSelectedClipId","two");
        begin.invoke(null,e);
        call(e,"applyFilterToSelectedLayer","LUT:Tokyo Neon");
        // Deliberately save in the middle of a live preview. A process death
        // here must retain the two different committed choices on disk.
        String json=(String)call(manager,"buildProjectJsonString",e);
        Object project=Class.forName("org.json.JSONObject").getConstructor(String.class).newInstance(json);
        Object mains=call(project,"getJSONArray","mainClips");
        Object second=call(mains,"getJSONObject",1);
        if(!"LUT:Sunset".equals(call(second,"getString","appliedFilter")))throw new AssertionError("Preview reached disk");
        if(!"LUT:Tokyo Neon".equals(api.getMethod("name",editor).invoke(null,e)))throw new AssertionError("Autosave changed live picker");
        Object extra=add.invoke(null,e);
        if(!"LUT:Tokyo Neon".equals(call(extra,"getAppliedFilter")))throw new AssertionError("Transferred preview");
        if(!"LUT:Sunset".equals(call(((List<?>)call(e,"getMainClips")).get(1),"getAppliedFilter")))
            throw new AssertionError("Overwrote B's committed filter");
        json=(String)call(manager,"buildProjectJsonString",e);
        project=Class.forName("org.json.JSONObject").getConstructor(String.class).newInstance(json);
        Object savedRows=call(project,"getJSONArray","adjustmentClips");
        if(!"LUT:Tokyo Neon".equals(call(call(savedRows,"getJSONObject",2),"getString","appliedFilter")))
            throw new AssertionError("Transferred grade not committed");
        System.out.println("Live picker, autosave, transfer and committed project JSON passed");
        call(e,"clearToolSession");
        call(e,"setActiveToolSetting",(Object)null);
        call(e,"selectClip","main","one");
        call(e,"selectClip","adjustment",call(extra,"getId"));
        if(call(e,"getActiveToolSetting")!=null ||
           !call(extra,"getId").equals(call(call(e,"getSelectedClip"),"getId")))
            throw new AssertionError("Filter selection hid the timeline or selected the wrong owner");
        Set<Object> ids=new HashSet<>();
        for(int i=0;i<13;i++){
            Object row=add.invoke(null,e);
            if(!ids.add(call(row,"getId")))throw new AssertionError("Reused filter owner");
        }
        if(((List<?>)call(e,"getAdjustmentClips")).size()!=16)throw new AssertionError("Filter layer limit");
        System.out.println("Both independent clip LUTs, default, new row without selection, JSON reload and 16 filter owners passed");
    }
    public static void main(String[] args)throws Exception{
        Class.forName("android.os.Looper").getMethod("prepareMainLooper").invoke(null);
        Class<?> samples=Class.forName("com.example.astra.FilterSamples");
        Method portrait=samples.getMethod("usePortrait",String.class);
        Class<?> preset=Class.forName("com.example.utils.AdjustmentLookPreset");
        int portraitCount=0;
        for(int i=1;i<=8;i++){
            Object look=preset.getField("CC"+i).get(null);
            String key="cc:"+call(look,"getId");
            if((boolean)portrait.invoke(null,key)) portraitCount++;
            Object params=call(look,"getBaseParams");
            close((float)call(params,"getBlur"),0);
            float bloom=(float)call(params,"getBloom");
            if(bloom!=0)throw new AssertionError(key+" bloom "+bloom);
            if((float)call(params,"getRgbShift")!=0) throw new AssertionError(key);
            System.out.println(key+" bloom="+bloom+" radius="+call(params,"getGlowRadius"));
        }
        if(portraitCount!=4 || !(boolean)portrait.invoke(null,"lut:tokyo neon") ||
           (boolean)portrait.invoke(null,"lut:vintage film")) throw new AssertionError("Sample mapping");
        System.out.println("CC bloom and split limits, portrait and landscape routing passed");
        String ui="com.example.ui.screens.";
        for(String screen:new String[]{"EditorCanvasViewKt","ExportStudioViewKt","EditorToolSettingsViewsKt","VideoEditorState","EditorCanvasViewKt$EditorCanvasView$2$3$5$1$1","VideoEditorState$triggerMotionTracking$1$3$1"})
            Class.forName(ui+screen,false,DeviceChecks.class.getClassLoader()).getDeclaredMethods();
        Class.forName("com.example.utils.Media3VideoExporter",false,DeviceChecks.class.getClassLoader()).getDeclaredMethods();
        Object s=Class.forName(ui+"VideoEditorState").getConstructor().newInstance();
        call(s,"setSelectedTrackType","main");call(s,"setSelectedClipId","clip1");
        for(boolean previous:new boolean[]{false,true}){
            Object before=clip(previous);call(before,"setAiCutoutFeather",4f);
            Object now=clip(true);call(now,"setAiCutoutFeather",12f);
            call(s,"setMainClips",Collections.singletonList(before));
            Object snapshot=call(s,"captureCurrentState","before");
            Object old=Class.forName("com.example.astra.Studio").getMethod("beforeCutout",Object.class,Object.class,String.class).invoke(null,now,snapshot,"Cutout");
            close((float)call(old,"getAiCutoutFeather"),4f);
            Field f=s.getClass().getDeclaredField("astraBefore");f.setAccessible(true);f.set(s,old);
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
        Class<?> result=Class.forName("com.example.utils.MediaPipeMotionTracker$TrackingResult");
        Constructor<?> create=result.getConstructor(int.class,float.class,long.class,float.class,float.class,float.class,boolean.class,boolean.class,boolean.class,String.class);
        Object first=create.newInstance(0,0f,0L,.1f,.25f,.99f,true,false,false,"first");
        Object last=create.newInstance(30,1f,1000L,.9f,.75f,.99f,true,false,false,"last");
        call(s,"setLastTrackingResults",Arrays.asList(first,last));call(s,"setTrackingLocked",true);
        Method aim=Class.forName("com.example.astra.Studio").getMethod("aim",Object.class,float.class,float.class);
        for(float t:new float[]{0,.25f,.5f,.75f,1}){
            call(s,"setCurrentTimeSecs",t);
            float[] aimPos=(float[])aim.invoke(null,s,500f,800f);
            close(aimPos[0],400*t-200);close(aimPos[1],400*t-200);
        }
        call(s,"setTrackingProcessing",true);
        float[] active=(float[])aim.invoke(null,s,500f,800f);
        close(active[0],150); close(active[1],-200);
        call(s,"setTrackingProcessing",false);call(s,"setTrackingLocked",false);
        System.out.println("Time-varying aim and live tracking priority passed");
        Class<?> rig=Class.forName("com.example.astra.Rig");
        Method load=rig.getDeclaredMethod("load",String.class);load.setAccessible(true);
        call(s,"setProjectId","test");call(s,"setHasNullLayer",true);
        Object project=load.invoke(null,"test");
        Field field=rig.getDeclaredField("tracks");field.setAccessible(true);
        Map[] track=(Map[])field.get(project);
        Constructor<?> key=Class.forName("com.example.astra.Rig$Key").getDeclaredConstructors()[0];key.setAccessible(true);
        Method add=rig.getDeclaredMethod("addLayerAt",boolean.class,int.class,int.class);add.setAccessible(true);
        if((int)add.invoke(project,true,0,3000)!=0)throw new AssertionError("Unexpected automatic tracks");
        if((int)add.invoke(project,true,1000,3000)!=-1)throw new AssertionError("Camera overlap");
        add.invoke(project,false,0,3000);
        Field list=rig.getDeclaredField("layers");list.setAccessible(true);
        List<?> layers=(List<?>)list.get(project);
        Class<?> shot=layers.get(0).getClass();
        Method assign=rig.getDeclaredMethod("assign",shot,String.class,boolean.class);assign.setAccessible(true);
        assign.invoke(project,layers.get(1),"clip1",true);
        track[0].put(0,key.newInstance(new float[]{0,0,-5,0},false));
        track[0].put(1000,key.newInstance(new float[]{0,0,-2.5f,0},false));
        track[0].put(2000,key.newInstance(new float[]{0,0,-5,0},true));
        track[1].put(0,key.newInstance(new float[]{10,0,0,0},false));
        for(float[] tc:new float[][]{{.5f,4f/3},{1f,2},{1.99f,2},{2f,1}}){
            call(s,"setCurrentTimeSecs",tc[0]);
            Object t=call(s,"computeMainTransforms","clip1");
            close((float)call(t,"getScale"),tc[1]);close((float)call(t,"getX"),10*tc[1]);
        }
        call(s,"setCurrentTimeSecs",1f);
        Object tx=clip(false);
        Object textPose=call(s,"computeTextTransforms",tx);
        close((float)call(textPose,"getX"),((float)call(tx,"getPosX")+10f)*2);
        close((float)call(textPose,"getScale"),(float)call(tx,"getScale")*2);
        System.out.println("Grouped text follows the camera and selected parent");
        Method plane=rig.getDeclaredMethod("plane",String.class);plane.setAccessible(true);
        Map depth=(Map)plane.invoke(project,"clip1");
        depth.put(0,key.newInstance(new float[]{0,0,1.25f,0,0},false));
        call(s,"setHasNullLayer",false);call(s,"setCurrentTimeSecs",0f);
        close((float)call(call(s,"computeMainTransforms","clip1"),"getScale"),.8f);
        close((float)call(call(s,"computeMainTransforms","another"),"getScale"),1f);
        Map plain=(Map)plane.invoke(project,"unparented");
        plain.put(0,key.newInstance(new float[]{100,-60,5},false));
        for(boolean on:new boolean[]{false,true}){
            call(s,"setHasNullLayer",on);
            Object pose=call(s,"computeMainTransforms","unparented");
            close((float)call(pose,"getX"),50);
            close((float)call(pose,"getY"),-30);
            close((float)call(pose,"getScale"),.5f);
        }
        call(s,"setHasNullLayer",false);
        System.out.println("Object X and Y projected once with and without the default camera");
        Method trim=rig.getDeclaredMethod("trim",shot,int.class,int.class,int.class);trim.setAccessible(true);
        trim.invoke(project,layers.get(0),0,1700,3000);
        add.invoke(project,true,1700,3000);add.invoke(project,false,750,3000);
        if((boolean)assign.invoke(project,layers.get(3),"clip1",true))throw new AssertionError("Double parent");
        Method encode=rig.getDeclaredMethod("encode");encode.setAccessible(true);Object json=encode.invoke(project);
        Object other=load.invoke(null,"reopened");
        Method read=rig.getDeclaredMethod("read",json.getClass());read.setAccessible(true);
        read.invoke(other,json);
        if(((List<?>)list.get(other)).size()!=4)throw new AssertionError("Missing shot rows");
        Method projection=rig.getMethod("project",String.class,float.class,String.class,int.class,float.class,boolean.class);
        close((float)projection.invoke(null,"reopened",1f,"other",2,1f,true),2f);
        close((float)projection.invoke(null,"reopened",1.7f,"other",2,1f,true),1f);
        close((float)projection.invoke(null,"reopened",1.7f,"clip1",0,0f,true),10f);
        System.out.println("Camera cuts, exclusive grouped transforms, depth, jump and reopen passed");
        // Legacy six-axis arrays, without a layer block. Include just one
        // camera and one photo. A second save must not create an empty Null.
        Object legacy=load.invoke(null,"legacy-test");
        Object oldKeys=json.getClass().getConstructor(String.class).newInstance(
            "[[0,0,false,0,0,-2.5,0,0,0],[\"card\",0,false,10,0,0,0,0,0]]");
        read.invoke(legacy,oldKeys);
        if(((List<?>)list.get(legacy)).size()!=1)throw new AssertionError("Unexpected legacy layer count");
        close((float)projection.invoke(null,"legacy-test",0f,"card",2,1f,true),2f);
        Method duplicate=rig.getDeclaredMethod("duplicateLayer",int.class,int.class);
        duplicate.setAccessible(true);
        if((int)duplicate.invoke(legacy,0,1250)!=1)throw new AssertionError("Legacy camera duplicate");
        Object savedLegacy=load.invoke(null,"saved-legacy-test");
        read.invoke(savedLegacy,encode.invoke(legacy));
        if(((List<?>)list.get(savedLegacy)).size()!=2)throw new AssertionError("Legacy duplicate disappeared");
        for(float when:new float[]{0,1.249f,1.250f,2.499f}){
            close((float)projection.invoke(null,"saved-legacy-test",when,"card",2,1f,true),2f);
            close((float)projection.invoke(null,"saved-legacy-test",when,"card",0,0f,true),10f);
        }
        System.out.println("Six-axis project and open-ended camera duplication survived a second load");
        // Guard against falling through to the media delete callback.
        Object sheet=Class.forName(ui+"VideoEditorState").getConstructor().newInstance();
        call(sheet,"setProjectId","commands");
        call(sheet,"setMainClips",Collections.singletonList(clip(false)));
        call(sheet,"setSelectedTrackType","main");call(sheet,"setSelectedClipId","clip1");
        Class<?> tools=Class.forName("com.example.astra.Shots");
        Method dispatch=tools.getMethod("action",Class.forName("com.example.astra.CameraKeys$Editor"),String.class);
        dispatch.invoke(null,sheet,"Camera");
        if(call(sheet,"getSelectedClipId")!=null)throw new AssertionError("Media still selected");
        call(sheet,"setCurrentTimeSecs",.5f);
        call(sheet,"performSplit");
        if(((List<?>)list.get(load.invoke(null,"commands"))).size()!=2)throw new AssertionError("Scissors");
        call(sheet,"performDelete");
        if(((List<?>)call(sheet,"getMainClips")).size()!=1||((List<?>)list.get(load.invoke(null,"commands"))).size()!=1)
            throw new AssertionError("Media affected by camera delete");
        Object editedRig=load.invoke(null,"commands");
        call(sheet,"performUndo");
        if(((List<?>)list.get(editedRig)).size()!=2 || !"astra.camera".equals(call(sheet,"getSelectedTrackType")))
            throw new AssertionError("Undo camera deletion");
        call(sheet,"performUndo");
        if(((List<?>)list.get(editedRig)).size()!=1)throw new AssertionError("Undo split");
        call(sheet,"performUndo");
        if(!((List<?>)list.get(editedRig)).isEmpty() || (boolean)call(sheet,"getHasNullLayer"))
            throw new AssertionError("Undo first camera");
        call(sheet,"performRedo");call(sheet,"performRedo");call(sheet,"performRedo");
        if(((List<?>)list.get(editedRig)).size()!=1 || ((List<?>)call(sheet,"getMainClips")).size()!=1)
            throw new AssertionError("Media affected by shot history");
        System.out.println("Ruler add, split, delete and 3 undos/redos preserve media");
        // Exercise the actual player state and compiled calls in the signed DEX.
        Object camera=Class.forName(ui+"VideoEditorState").getConstructor().newInstance();
        call(camera,"setProjectId","manual-keys");
        call(camera,"setMainClips",Collections.singletonList(clip(false)));
        call(camera,"setHasNullLayer",true);
        call(camera,"setSelectedTrackType","null_layer");
        call(camera,"setCurrentTimeSecs",0f);
        call(camera,"toggleOrUpdateKeyframe","null_layer",null);
        if(!(boolean)call(camera,"hasKeyframeAt","camera",null,0f,.02f))throw new AssertionError("First camera key");
        call(camera,"setCurrentTimeSecs",2f);
        Class<?> keys=Class.forName("com.example.astra.CameraKeys");
        Class<?> editor=Class.forName("com.example.astra.CameraKeys$Editor");
        keys.getMethod("setZoom",editor,float.class).invoke(null,camera,2f);
        keys.getMethod("setPanX",editor,float.class).invoke(null,camera,80f);
        if(((List<?>)call(camera,"getCustomKeyframesList")).size()!=2)throw new AssertionError("Duplicate camera key");
        call(camera,"setCurrentTimeSecs",1f);
        Object mid=call(camera,"computeMainTransforms","clip1");
        close((float)call(mid,"getScale"),1.5f);
        close((float)call(mid,"getX"),60f);
        call(camera,"setCurrentTimeSecs",2f);
        call(camera,"toggleOrUpdateKeyframe","camera",null);
        if(((List<?>)call(camera,"getCustomKeyframesList")).size()!=1 || !(boolean)call(camera,"getHasNullLayer"))
            throw new AssertionError("Removing key changed the camera layer");
        System.out.println("Manual camera add, auto-keyed pan and zoom, interpolation and toggle passed");

        Object navigation=Class.forName(ui+"VideoEditorState").getConstructor().newInstance();
        call(navigation,"setProjectId","selected-3d-navigation");
        dispatch.invoke(null,navigation,"Camera");
        call(navigation,"toggleOrUpdateKeyframe","astra.camera",null);
        dispatch.invoke(null,navigation,"Null");
        call(navigation,"toggleOrUpdateKeyframe","astra.null",null);
        call(navigation,"setCurrentTimeSecs",.171f);
        call(navigation,"toggleOrUpdateKeyframe","astra.null",null);
        call(navigation,"setCurrentTimeSecs",.160f);
        if ((boolean)call(navigation,"hasKeyframeAt","astra.null",null,.160f,.02f)) {
            throw new AssertionError("An adjacent key changed the indicator");
        }
        call(navigation,"jumpToNextKeyframe");
        if (Math.abs((float)call(navigation,"getCurrentTimeSecs")-.171f)>.0005f
                || !(boolean)call(navigation,"hasKeyframeAt","astra.null",null,.171f,.02f)) {
            throw new AssertionError("Selected Null skipped the 0.171s key");
        }
        call(navigation,"jumpToPreviousKeyframe");
        if ((float)call(navigation,"getCurrentTimeSecs")!=0f) {
            throw new AssertionError("Selected Null skipped its first key");
        }
        call(navigation,"toggleOrUpdateKeyframe","astra.null",null);
        if ((boolean)call(navigation,"hasKeyframeAt","astra.null",null,0f,.02f)) {
            throw new AssertionError("Null key removal did not clear the indicator");
        }
        Object navRig=load.invoke(null,"selected-3d-navigation");
        Field selected=rig.getDeclaredField("selectedIndex");
        selected.setAccessible(true);
        selected.setInt(navRig,0);
        call(navigation,"setSelectedTrackType","astra.camera");
        if (!(boolean)call(navigation,"hasKeyframeAt","astra.camera",null,0f,.02f)) {
            throw new AssertionError("Removing a Null key affected Camera");
        }
        System.out.println("Signed Android selected Null navigation, first keys and isolated removal passed.");

        String eyeId="camera-turn-at-five";
        Object eye=load.invoke(null,eyeId);
        add.invoke(eye,true,0,3000);
        Map[] eyeTracks=(Map[])field.get(eye);
        eyeTracks[0].put(0,key.newInstance(new float[]{0,0,5,0,0},false));
        eyeTracks[0].put(1000,key.newInstance(new float[]{0,0,5,0,180},false));
        eyeTracks[0].put(2000,key.newInstance(new float[]{0,0,5,0,360},false));
        ((Map)plane.invoke(eye,"far")).put(0,key.newInstance(new float[]{0,0,10},false));
        ((Map)plane.invoke(eye,"near")).put(0,key.newInstance(new float[]{0,0,1},false));
        close((float)projection.invoke(null,eyeId,0f,"far",2,1f,true),1);
        close((float)projection.invoke(null,eyeId,0f,"near",0,0f,true),1000000);
        close((float)projection.invoke(null,eyeId,1f,"near",2,1f,true),1.25f);
        close((float)projection.invoke(null,eyeId,1f,"far",0,0f,true),1000000);
        close((float)projection.invoke(null,eyeId,2f,"far",2,1f,true),1);
        Object scene=s.getClass().getConstructor().newInstance();
        String depthProject="scene-pair";
        call(scene,"setProjectId",depthProject);
        Object testRig=load.invoke(null,depthProject);
        add.invoke(testRig,true,0,3000);
        call(scene,"setHasNullLayer",true);
        Map front=(Map)plane.invoke(testRig,"a"), moving=(Map)plane.invoke(testRig,"b");
        front.put(0,key.newInstance(new float[]{0,0,15},false));
        for(boolean primary:new boolean[]{false,true}) {
            Object a=media("a",primary?"main":"overlay",false);
            Object b=media("b","overlay",false);
            for(Object item:new Object[]{a,b})call(item,"setDurationSecs",4f);
            call(scene,"setMainClips",primary?Collections.singletonList(a):Collections.emptyList());
            for(boolean reversed:new boolean[]{false,true}) {
                call(scene,"setOverlayClips",primary?Collections.singletonList(b):
                    (reversed?Arrays.asList(b,a):Arrays.asList(a,b)));
                call(scene,"setLayerOrder",reversed?Arrays.asList("clip:b","clip:a"):Arrays.asList("clip:a","clip:b"));
                call(scene,"setHasCustomPerLayerOrder",true);
                for(String activeOwner:new String[]{"a","b"}) {
                    call(scene,"setSelectedTrackType",primary&&"a".equals(activeOwner)?"main":"overlay");
                    call(scene,"setSelectedClipId",activeOwner);
                    for(float z:new float[]{16,5.44f,-4.50f,-.68f,3.27f,18,0}) {
                        moving.put(0,key.newInstance(new float[]{0,0,z},false));
                        List<?> draw=(List<?>)call(scene,"astraDrawTokens");
                        int ai=draw.indexOf("clip:a"),bi=draw.indexOf("clip:b");
                        if(ai<0||bi<0||(bi<ai)!=(z<15))throw new AssertionError("Z="+z+" "+draw);
                    }
                }
            }
        }
        // Main's default position has no key. It must still be occludable at
        // Z=0 with a Camera, even when the PIP is the only layer ever edited.
        front.clear();
        for(boolean useCamera:new boolean[]{true,false})for(float z:new float[]{-1,1,-1,1}) {
            call(scene,"setHasNullLayer",useCamera);
            moving.put(0,key.newInstance(new float[]{0,0,z},false));
            List<?> draw=(List<?>)call(scene,"astraDrawTokens");
            int ai=draw.indexOf("clip:a"),bi=draw.indexOf("clip:b");
            if(ai<0||bi<0||(bi<ai)!=(z<0))throw new AssertionError("Default main depth "+z+" "+draw);
        }
        System.out.println("Unedited main at Z=0 swaps with a moving PIP with and without a camera.");
        filters(s.getClass());
        System.out.println("56 draws: main/PIP and PIP/PIP, both track orders and selections, reversed Z");
        System.out.println("Signed Android camera Z=5 turns past Z=1 and Z=10 at 0°, 180° and 360°.");

    }
}
