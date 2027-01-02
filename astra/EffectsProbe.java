import android.graphics.*;
import android.net.Uri;
import java.io.*;
import java.lang.reflect.*;
import java.util.*;

/** Run via app_process on the test emulator. No app state, assets or media from a user. */
public final class EffectsProbe extends ExportProbe {
    static final String UI="com.example.ui.screens.", FX="com.example.astra.ShakePresets";
    static final String[] NAMES={
        "Vertical Glow","Zoom Bounce","Glitch Ripple","Radial Flash","Diagonal","Side Sweep",
        "Glow Wave","Ghost Zoom","Vertical Roll","Rapid Glitch","Lens Shake","Small Shake",
        "Glitch Shake","Twitch Shake","Impact Up","Impact Left","Impact Right",
        "Shake","Blur","Cold Blue","RGB Glitch","Edge Flash","Glow","Vignette","Retro CRT",
        "Film Grain","Zoom Blur","Invert","Mirror"
    };
    static final int NEW=17;
    static final int[] TICKS={0,1,2,4,7,10};
    static int errors;
    static Class<?> state,holder,draw;
    static Method click,level,preview,rows,save,load;
    static Object pm;
    static Bitmap test;
    static Object call(Object o,String m,Object... a)throws Exception{return DeviceChecks.call(o,m,a);}
    static void check(boolean v,String what){if(!v)throw new AssertionError(what);}
    static Method find(Class<?> c,String prefix,int count){
        for(Method m:c.getDeclaredMethods())if(m.getName().equals(prefix)&&m.getParameterCount()==count){
            m.setAccessible(true);return m;
        }
        throw new AssertionError(prefix);
    }
    interface Test{void run()throws Exception;}
    static void attempt(String id,Test action){
        try{action.run();}
        catch(Throwable ex){
            while(ex.getCause()!=null)ex=ex.getCause();
            System.out.println("FX FAIL "+id+" "+ex);
            if(errors++<3)ex.printStackTrace();
        }
    }
    static void bind()throws Exception{
        state=Class.forName(UI+"VideoEditorState");
        holder=Class.forName(UI+"EditorStateHolder");
        draw=Class.forName(UI+"AstraShakeDraw");
        click=find(Class.forName(UI+"EditorToolSettingsViewsKt"),"EffectSettingsView$lambda$688$lambda$687$lambda$686$lambda$685$lambda$683$lambda$679$lambda$678",2);
        level=find(holder,"onEffectIntensityChange$lambda$186",2);
        preview=find(Class.forName(FX),"preview",2);rows=find(Class.forName(FX),"exportRows",1);
        pm=singleton("com.example.utils.ProjectPersistenceManager");
        save=find(pm.getClass(),"serializeClips",1);load=find(pm.getClass(),"deserializeClips",3);
    }
    static Object editor(String kind,boolean selected)throws Exception{
        Object e=state.getConstructor().newInstance();
        call(e,"setProjectId","fx-fixture");
        Object clip=DeviceChecks.media("card",kind,false);
        call(clip,"setDurationSecs",8f);
        call(e,kind.equals("overlay")?"setOverlayClips":"setMainClips",List.of(clip));
        if(selected){call(e,"setSelectedTrackType",kind);call(e,"setSelectedClipId","card");}
        return e;
    }
    static void snapshot(Object active,String name,float intensity)throws Exception{
        Object saved=save.invoke(pm,List.of(active));
        List<?> loaded=(List<?>)load.invoke(pm,null,new org.json.JSONArray(saved.toString()),new ArrayList<>());
        check(loaded.size()==1,"row count after reload");
        for(String key:new String[]{"getEffectName","getEffectIntensity","getId","getTrackType","getDurationSecs"})
            check(Objects.equals(call(active,key),call(loaded.get(0),key)),"reload "+name+" "+key+" -> "+call(loaded.get(0),key));
        check(name.equals(call(active,"getEffectName")),"name "+call(active,"getEffectName"));
        check(Math.abs((float)call(active,"getEffectIntensity")-intensity)<.01,"intensity");
    }
    static Method bridge(String name,int argc)throws Exception{
        return find(Class.forName("com.example.astra.ShakeEdits"),name,argc);
    }
    static void timed(int i,String kind,boolean separate)throws Exception{
        String name=NAMES[i];
        Object e=editor(kind,!separate),h=holder.getConstructor(state).newInstance(e);
        String getter=kind.equals("main")?"getMainClips":"getOverlayClips";
        Object source=((List<?>)call(e,getter)).get(0);
        call(source,"setCropLeft",17f);
        call(source,"setScale",1.4f);
        call(e,"setCurrentTimeSecs",1.75f);
        if(separate)click.invoke(null,h,name);
        else{
            // app_process has no Activity. Exercise the same draft and Apply
            // calls here and the real button in the installed app UI suite.
            Object draft=bridge("create",2).invoke(null,e,name);
            check(draft!=null&&((List<?>)call(e,"getEffectClips")).isEmpty(),"uncommitted row");
            bridge("commit",4).invoke(null,e,draft,"Add",false);
        }
        Object row=call(e,"getSelectedClip");
        check(row!=null&&name.equals(call(row,"getEffectName"))&&"effect".equals(call(row,"getTrackType")),"shake clip");
        check((float)call(row,"getStartSecs")==1.75f&&(float)call(row,"getDurationSecs")==1f,"time default");
        check(List.of("clip:card").equals(call(row,"getTargetLayerIds")),"target IDs");
        check(((List<?>)rows.invoke(null,e)).contains(row),"exported FX");
        check(preview.invoke(null,e,"card")!=null,"live preview");
        call(e,"setCurrentTimeSecs",2.75f);
        check(preview.invoke(null,e,"card")==null,"exact end");
        call(e,"setCurrentTimeSecs",1.74f);
        check(preview.invoke(null,e,"card")==null,"before");
        call(e,"setCurrentTimeSecs",1.75f);
        Object draft=bridge("copy",1).invoke(null,row);
        call(draft,"setEffectIntensity",0f);
        Method stage=Arrays.stream(Class.forName("com.example.astra.ShakeEdits").getDeclaredMethods())
            .filter(m->m.getName().equals("preview")&&m.getParameterTypes()[1].getSimpleName().equals("Row")).findFirst().get();
        stage.setAccessible(true);
        stage.invoke(null,e,draft);check(preview.invoke(null,e,"card")==null,"draft zero");
        stage.invoke(null,e,null);check(preview.invoke(null,e,"card")!=null,"cancel draft");
        call(draft,"setEffectIntensity",37f);
        bridge("commit",4).invoke(null,e,draft,"Edit",false);
        check((float)call(row,"getEffectIntensity")==70f,"history alias");
        snapshot(draft,name,37f);
        call(e,"performUndo");check((float)call(((List<?>)call(e,"getEffectClips")).get(0),"getEffectIntensity")==70f,"undo intensity");
        call(e,"performRedo");
        Object edited=((List<?>)call(e,"getEffectClips")).get(0);
        check((float)call(edited,"getEffectIntensity")==37f,"redo intensity");
        check((float)call(source,"getCropLeft")==17f&&(float)call(source,"getScale")==1.4f&&"None".equals(call(source,"getEffectName")),"source changed");
        Object saved=save.invoke(pm,List.of(edited));
        List<?> loaded=(List<?>)load.invoke(pm,null,new org.json.JSONArray(saved.toString()),new ArrayList<>());
        check(loaded.size()==1&&call(edited,"getTextContent").equals(call(loaded.get(0),"getTextContent")),"restore link");
        check(List.of("clip:card").equals(call(loaded.get(0),"getTargetLayerIds")),"restore targets");
        call(e,"setEffectClips",loaded);
        Object moved=DeviceChecks.media("card",kind,false);
        call(moved,"setStartSecs",2f);call(moved,"setDurationSecs",7f);
        call(e,kind.equals("main")?"setMainClips":"setOverlayClips",List.of(moved));
        Object projected=((List<?>)call(e,"getEffectClips")).get(0);
        check((float)call(projected,"getStartSecs")== (separate?1.75f:3.75f),"follow move");
        bridge("action",3).invoke(null,e,projected,"Duplicate");
        List<?> copies=(List<?>)call(e,"getEffectClips");
        check(copies.size()==2&&!call(copies.get(0),"getId").equals(call(copies.get(1),"getId")),"duplicate");
        bridge("action",3).invoke(null,e,copies.get(1),"Delete");
        check(((List<?>)call(e,"getEffectClips")).size()==1,"delete duplicate");
        call(e,kind.equals("main")?"setMainClips":"setOverlayClips",List.of(DeviceChecks.media("other",kind,false)));
        check(preview.invoke(null,e,"other")==null,"retarget after deletion");
    }
    static void apply(int i,String kind,boolean separate)throws Exception{
        String name=NAMES[i];
        if(i<=NEW){timed(i,kind,separate);return;}
        Object e=editor(kind,!separate),hld=holder.getConstructor(state).newInstance(e);
        String getter=kind.equals("main")?"getMainClips":"getOverlayClips";
        Object orig=((List<?>)call(e,getter)).get(0);
        Object old=call(orig,"getEffectName");
        click.invoke(null,hld,name);
        Object owner=call(e,"getSelectedClip");
        check(owner!=null&&name.equals(call(owner,"getEffectName")),"picker did not set "+name);
        check((separate?"effect":kind).equals(call(owner,"getTrackType")),"wrong owner");
        if(separate){
            check(Objects.equals(old,call(((List<?>)call(e,getter)).get(0),"getEffectName")),"leaked into video");
            check(((List<?>)call(e,"getEffectClips")).size()==1,"duplicate layer");
            check(((List<?>)rows.invoke(null,e)).contains(owner),"missing from export snapshot");
        }

        level.invoke(null,hld,37f);
        snapshot(call(e,"getSelectedClip"),name,37f);
    }
    static void targetsAndEdges()throws Exception {
        Object e=editor("main",false);
        Object first=DeviceChecks.media("first","overlay",false);
        Object second=DeviceChecks.media("second","overlay",false);
        Object hidden=DeviceChecks.media("hidden","overlay",false);
        call(hidden,"setHidden",true);
        call(e,"setOverlayClips",List.of(first,second,hidden));
        call(e,"setCurrentTimeSecs",1.1f);
        Object row=bridge("create",2).invoke(null,e,"Vertical Glow");
        check(List.of("clip:card","clip:first","clip:second").equals(call(row,"getTargetLayerIds")),"initially all visible");
        bridge("commit",4).invoke(null,e,row,"Add",false);
        for(String id:List.of("card","first","second"))check(preview.invoke(null,e,id)!=null,"visible "+id);
        check(preview.invoke(null,e,"hidden")==null,"hidden affected");
        Object changed=bridge("copy",1).invoke(null,row);
        bridge("target",2).invoke(null,changed,List.of("clip:first","clip:second"));
        bridge("commit",4).invoke(null,e,changed,"Layers",false);
        check(preview.invoke(null,e,"card")==null,"unrelated media affected");
        call(e,"setOverlayClips",List.of(second,first));
        check(preview.invoke(null,e,"second")!=null&&preview.invoke(null,e,"first")!=null,"reorder");
        String token="clip:"+call(changed,"getId");
        List<?> order=(List<?>)bridge("ordered",1).invoke(null,e);
        check(order.get(order.size()-1).equals(token),"standalone visual order");
        bridge("action",3).invoke(null,e,changed,"Duplicate");
        List<?> duplicated=(List<?>)call(e,"getEffectClips");
        Object original=duplicated.get(0),copy=duplicated.get(1);
        check(!call(original,"getId").equals(call(copy,"getId")),"duplicate ID");
        Object single=bridge("copy",1).invoke(null,copy);
        bridge("target",2).invoke(null,single,List.of("clip:second"));
        bridge("commit",4).invoke(null,e,single,"Layers",false);
        check(((List<?>)call(original,"getTargetLayerIds")).size()==2,"duplicate alias");
        check(!draw(preview.invoke(null,e,"first"),test).sameAs(draw(preview.invoke(null,e,"second"),test)),"overlap lost");
        Object saved=save.invoke(pm,call(e,"getEffectClips"));
        List<?> loaded=(List<?>)load.invoke(pm,null,new org.json.JSONArray(saved.toString()),new ArrayList<>());
        call(e,"setEffectClips",loaded);
        call(e,"setOverlayClips",List.of(DeviceChecks.media("other","overlay",false)));
        check(preview.invoke(null,e,"other")==null && preview.invoke(null,e,"card")==null,"orphan leakage");
        check(((List<?>)call(e,"getEffectClips")).size()==2,"orphan standalone lost");
        e=editor("main",true);
        Object owner=((List<?>)call(e,"getMainClips")).get(0);
        call(owner,"setDurationSecs",.499f);
        check(bridge("create",2).invoke(null,e,"Impact Left")==null,"too short");
        call(owner,"setDurationSecs",.5f);
        call(e,"setCurrentTimeSecs",.5f);
        row=bridge("create",2).invoke(null,e,"Impact Left");
        check((float)call(row,"getStartSecs")==0f&&(float)call(row,"getDurationSecs")==.5f,"edge");
        call(owner,"setDurationSecs",8f);
        call(e,"setCurrentTimeSecs",1f);
        row=bridge("create",2).invoke(null,e,"Small Shake");
        bridge("commit",4).invoke(null,e,row,"Add",false);
        order=(List<?>)bridge("ordered",1).invoke(null,e);
        check(order.indexOf("clip:"+call(row,"getId"))==order.indexOf("clip:card")+1,"strip must be immediately below owner");
        Object trimmed=DeviceChecks.media("card","main",false);
        call(trimmed,"setSourceOffsetSecs",1.25f);call(trimmed,"setStartSecs",1.25f);call(trimmed,"setDurationSecs",5f);
        call(e,"setMainClips",List.of(trimmed));
        Object shortRow=((List<?>)call(e,"getEffectClips")).get(0);
        check((float)call(shortRow,"getStartSecs")==1.25f&&(float)call(shortRow,"getDurationSecs")==.75f,"trim follow");
        call(e,"setMainClips",List.of());
        check(((List<?>)call(e,"getEffectClips")).isEmpty(),"attached strip after delete");
        System.out.println("FX TARGETS PASS hidden, multiple, one, order, duplicate isolation, overlap, reload, delete, clip edges, source trim");
    }
    static Bitmap chart(){
        Bitmap b=card(w,h,0xff3c4968);
        Canvas c=new Canvas(b);Paint p=new Paint();
        int[] colors={0xff173759,0xffcf4160,0xff18c9ae,0xffeff2ed,0xff122332,0xff49a9e1,0xffe99c37};
        for(int y=0;y<h;y+=32)for(int x=0;x<w;x+=24){
            p.setColor(colors[((x/24)*3+(y/32)*4+(y/32)*(x/24))%colors.length]);
            c.drawRect(x,y,x+24,y+32,p);
        }
        p.setColor(Color.WHITE);c.drawCircle(w*.35f,h*.40f,68,p);
        p.setColor(0xff2b224d);c.drawCircle(w*.35f,h*.40f,49,p);
        for(int j=0;j<40;j++){
            p.setColor((j%2==0)?Color.BLACK:Color.WHITE);
            c.drawRect(100+4*j,375,104+4*j,500,p);
        }
        return b;
    }
    static Bitmap draw(Object frame,Bitmap image)throws Exception{
        Bitmap b=card(w,h,Color.TRANSPARENT);
        Canvas c=new Canvas(b);
        Object nativeCanvas=Class.forName("androidx.compose.ui.graphics.AndroidCanvas_androidKt")
            .getMethod("Canvas",Canvas.class).invoke(null,c);
        Object context=proxy("androidx.compose.ui.graphics.drawscope.DrawContext",(o,m,a)->{
            if(m.getName().equals("getCanvas"))return nativeCanvas;
            throw new AssertionError(m.toString());
        });
        Object scope=proxy("androidx.compose.ui.graphics.drawscope.ContentDrawScope",(o,m,a)->{
            if(m.getName().equals("getDrawContext"))return context;
            if(m.getName().startsWith("getSize-"))return ((long)Float.floatToIntBits(w)<<32)|(Float.floatToIntBits(h)&0xffffffffL);
            if(m.getName().equals("drawContent")){c.drawBitmap(image,0,0,null);return null;}
            throw new AssertionError(m.toString());
        });
        int count=c.getSaveCount();
        draw.getMethod("invoke",Object.class).invoke(draw.getConstructor(frame.getClass()).newInstance(frame),scope);
        check(c.getSaveCount()==count,"leaked canvas");
        return b;
    }
    static void samples(int i)throws Exception{
        Object main=editor("main",true),fx=editor("main",false);
        call(main,"applyEffectToSelectedLayer",NAMES[i]);
        call(fx,"applyEffectToSelectedLayer",NAMES[i]);
        Bitmap cut=card(w,h,0);
        new Canvas(cut).drawCircle(w*.5f,h*.5f,60,new Paint());
        boolean dynamic=false;
        Bitmap first=null;
        try(DataOutputStream out=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(new File(root,"ref"+i+".rgb"))))){
            for(int tick:TICKS){
                float t=tick/(float)fps;
                call(main,"setCurrentTimeSecs",t);call(fx,"setCurrentTimeSecs",t);
                Object f=preview.invoke(null,main,"card");
                check(f!=null,"main frame");
                Bitmap a=draw(f,test),b=draw(preview.invoke(null,fx,"card"),test);
                check(a.sameAs(b),"clip/FX mismatch at "+t);
                if(first==null)first=a;else dynamic|=!first.sameAs(a);
                int[] pixels=new int[w*h];a.getPixels(pixels,0,w,0,0,w,h);
                for(int y=5;y<h;y+=5)for(int x=5;x<w;x+=5){
                    int argb=pixels[y*w+x];
                    out.write(argb>>16);out.write(argb>>8);out.write(argb);
                }
                if(tick==1){
                    Bitmap alpha=draw(f,cut);
                    for(int x:new int[]{0,w-1})for(int y:new int[]{0,h-1})
                        check(Color.alpha(alpha.getPixel(x,y))==0,"covered transparent corner");
                    alpha.recycle();
                }
                if(a!=first)a.recycle();
                b.recycle();
            }
        }
        check(dynamic,"no movement");
        cut.recycle();first.recycle();
    }
    static void reset(){layers.clear();keys.clear();order.clear();source=null;}
    static void exportDirect()throws Exception{
        reset();
        source=Uri.fromFile(new File(root,"card.png"));
        for(int j=0;j<NAMES.length+2;j++){
            String id="item"+j,name=(j==0||j>NAMES.length)?"None":NAMES[j-1];
            layers.add(defaults("LayerExportSpec",1,"main",2,id,3,source,4,"Photo",5,j*.5f,6,.5f,11,1f,30,name,31,70f,52,true));
            order.add(0,"clip:"+id);
        }
        export("direct.mp4",false);
    }
    static void exportFX()throws Exception{
        reset();
        source=Uri.fromFile(new File(root,"fxinput.mp4"));
        layers.add(defaults("LayerExportSpec",1,"main",2,"card",3,source,4,"Video",5,0f,6,duration,11,1f,52,true));
        order.add("clip:card");
        Object ed=editor("main",false);
        List<Object> list=new ArrayList<>();
        for(int i=0;i<NAMES.length;i++){
            Object row=DeviceChecks.media("row"+i,"effect",false);
            call(row,"setEffectName",NAMES[i]);call(row,"setEffectIntensity",70f);
            call(row,"setStartSecs",(1+i)*.5f);call(row,"setDurationSecs",.5f);list.add(row);
        }
        call(ed,"setEffectClips",list);
        List<?> exported=(List<?>)rows.invoke(null,ed);
        check(exported.size()==NAMES.length,"omitted effect rows");
        System.out.println("FX snapshot rows "+exported.size()+" of "+list.size());
        for(Object row:exported){
            String id=(String)call(row,"getId");
            layers.add(defaults("LayerExportSpec",1,"effect",2,id,3,null,4,"Effect",5,call(row,"getStartSecs"),
                6,.5f,30,call(row,"getEffectName"),31,call(row,"getEffectIntensity"),51,List.of("card"),52,true));
            order.add(0,"clip:"+id);
        }
        export("fxvideo.mp4",false);
    }
    static void batch(String group,int count,java.util.function.IntConsumer op){
        int start=errors;
        for(int i=0;i<count;i++)op.accept(i);
        System.out.println("FX CHECK "+group+" "+(count-errors+start)+"/"+count);
    }
    public static void main(String[] args){
        try{
            init();bind();fps=24;duration=(NAMES.length+2)*.5f;test=chart();
            try(PrintWriter names=new PrintWriter(new File(root,"fxnames.txt"))){
                for(String n:NAMES)names.println(n);
            }
            attempt("targets + edges",EffectsProbe::targetsAndEdges);
            batch("clip picker, strength and JSON",NAMES.length,i->attempt("clip "+NAMES[i],()->apply(i,"main",false)));
            batch("PIP picker, strength and JSON",NAMES.length,i->attempt("overlay "+NAMES[i],()->apply(i,"overlay",false)));
            batch("FX picker, strength and JSON",NAMES.length,i->attempt("layer "+NAMES[i],()->apply(i,"main",true)));
            batch("Compose pixels, movement, alpha",NEW,i->attempt("draw "+NAMES[i],()->samples(i)));
            reset();photo("card",test,"main",0,duration,0,0,1);
            attempt("create video",()->export("fxinput.mp4",false));
            attempt("direct MP4",EffectsProbe::exportDirect);
            attempt("video + rows MP4",EffectsProbe::exportFX);
            System.out.println("FX device probe errors "+errors);
            System.exit(errors==0?0:1);
        }catch(Throwable ex){ex.printStackTrace();System.exit(1);}
    }
}
