package com.example.astra;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFmpegKitConfig;
import com.arthenica.ffmpegkit.ReturnCode;
import java.io.*;
import java.util.concurrent.atomic.AtomicBoolean;
import kotlin.jvm.functions.Function1;

/** Two extra home actions. All original Compose callbacks stay in the host. */
public final class AstraTools implements Function1<Context, View> {
    private static final int PICK=0x51a1, SAVE=0x51a2;
    private static final String[] MODES={"Detail","Balanced","Smooth"};
    private static final AtomicBoolean BUSY=new AtomicBoolean();
    private static final int[] LENGTHS={3,5,10,15};
    private static int dp(Context c, int size) {
        return Math.round(c.getResources().getDisplayMetrics().density*size);
    }
    private static Activity activity(Context c) {
        while(c instanceof ContextWrapper) {
            if (c instanceof Activity) return (Activity)c;
            c=((ContextWrapper)c).getBaseContext();
        }
        return null;
    }
    private static TextView action(Context c,String text,boolean accent) {
        TextView button = new TextView(c);
        button.setText(text);
        button.setTextSize(13);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setGravity(Gravity.CENTER);
        button.setTextColor(accent?Shots.accent():Shots.ink());
        button.setMinHeight(dp(c,46));
        button.setPadding(dp(c,8),dp(c,8),dp(c,8),dp(c,8));
        button.setFocusable(true);
        button.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        button.setAccessibilityDelegate(new View.AccessibilityDelegate(){
            @Override public void onInitializeAccessibilityNodeInfo(View v, android.view.accessibility.AccessibilityNodeInfo info){
                super.onInitializeAccessibilityNodeInfo(v,info);
                info.setClassName(Button.class.getName());
            }
        });
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(c,9));
        shape.setColor(Shots.background());
        shape.setStroke(dp(c,1),accent?Shots.accent():Shots.blue());
        button.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x30ffffff),shape,null));
        return button;
    }
    private static String qualityLabel() { return "Preview  ·  "+MODES[PreviewRuntime.mode()]; }
    @Override public View invoke(Context context) {
        Activity a=activity(context);
        LinearLayout row=new LinearLayout(context);
        if(a==null) return row;
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0,dp(a,10),0,0);
        row.setMinimumHeight(dp(a,56));
        row.setLayoutParams(new ViewGroup.LayoutParams(-1,-2));
        TextView preview=action(a,qualityLabel(),true);
        TextView gif=action(a,"Video to GIF",false);
        row.addView(preview,new LinearLayout.LayoutParams(0,dp(a,46),1.15f));
        row.addView(new Space(context),new LinearLayout.LayoutParams(dp(a,8),1));
        row.addView(gif,new LinearLayout.LayoutParams(0,dp(a,46),1f));
        preview.setOnClickListener(v -> {
            String[] items={"Detail  ·  Up to 1440p","Balanced  ·  Up to 1080p","Smooth  ·  Up to 720p"};
            new AlertDialog.Builder(a).setTitle("Canvas preview")
                .setSingleChoiceItems(items,PreviewRuntime.mode(),(dialog,which)->{
                    PreviewRuntime.select(a,which);
                    preview.setText(qualityLabel());
                    dialog.dismiss();
                    say(a, "Preview set to "+MODES[PreviewRuntime.mode()]+". Export quality is unchanged.");
                }).setNegativeButton(android.R.string.cancel,null).show();
        });
        gif.setOnClickListener(v -> {
            if(BUSY.get()) {say(a,"Finishing the previous GIF");return;}
            new AlertDialog.Builder(a).setTitle("Loop from the start of a video")
                .setItems(new String[]{"3 seconds","5 seconds","10 seconds","15 seconds"},(dialog,which)->{
                    a.getSharedPreferences("astra",0).edit().putInt("gif_seconds",LENGTHS[which]).apply();
                    try {
                        a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE).setType("video/*"),PICK);
                    } catch(ActivityNotFoundException missing) {say(a,"No video picker installed");}
                }).setNegativeButton(android.R.string.cancel,null).show();
        });
        return row;
    }

    private static void say(Context context,String msg) {
        Toast.makeText(context.getApplicationContext(),msg,Toast.LENGTH_SHORT).show();
    }
    private static File output(Context c) { return new File(c.getCacheDir(),"astra-loop.gif"); }
    private static boolean alive(Activity a){return !a.isFinishing() && !a.isDestroyed();}
    static void render(Activity a,Uri video,boolean full) {
        if(!BUSY.compareAndSet(false,true)) return;
        int seconds=a.getSharedPreferences("astra",0).getInt("gif_seconds",5);
        AlertDialog progress=new AlertDialog.Builder(a).setTitle("Making GIF")
            .setMessage(full?"Converting the edit at 12 fps…":"Rendering up to "+seconds+" seconds at 12 fps…").setCancelable(false).show();
        new Thread(()->{
            File out=output(a);
            boolean success=false;
            try {
                String path="file".equals(video.getScheme())?video.getPath():FFmpegKitConfig.getSafParameterForRead(a,video);
                String filter="fps=12,scale=540:540:force_original_aspect_ratio=decrease:flags=lanczos,split[a][b];[a]palettegen=max_colors=192[p];[b][p]paletteuse=dither=bayer";
                String[] args={"-y","-v","error","-t",Integer.toString(seconds),"-i",path,"-an","-filter_complex_threads","1","-filter_complex",filter,"-loop","0",out.getPath()};
                if(full) {
                    // Per-frame palettes bound memory on long compositions.
                    String local=filter.replace("max_colors=192","max_colors=192:stats_mode=single").replace("paletteuse=dither","paletteuse=new=1:dither");
                    args=new String[]{"-y","-v","error","-i",path,"-an","-filter_complex_threads","1","-filter_complex",local,"-loop","0",out.getPath()};
                }
                success=ReturnCode.isSuccess(FFmpegKit.executeWithArguments(args).getReturnCode()) && out.length()>12;
            } catch(RuntimeException | LinkageError failure) {
                android.util.Log.w("Glowmotion","GIF conversion failed",failure);
            } finally {
                final boolean made=success;
                a.runOnUiThread(()->{
                    BUSY.set(false);
                    if(!alive(a)){out.delete();return;}
                    progress.dismiss();
                    if(!made){out.delete();say(a,"Could not convert this video");return;}
                    try {
                        a.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE).setType("image/gif")
                            .putExtra(Intent.EXTRA_TITLE,"Glowmotion-"+System.currentTimeMillis()+".gif"),SAVE);
                    } catch(ActivityNotFoundException missing){out.delete();say(a,"No file picker installed");}
                });
            }
        },"Astra-GIF").start();
    }

    public static boolean result(Activity a,int request,int result,Intent data) {
        if(request!=PICK && request!=SAVE) return false;
        Uri uri=(data==null||result!=Activity.RESULT_OK)?null:data.getData();
        if(uri==null) {if(request==SAVE) output(a).delete();return true;}
        if(request==PICK) {render(a,uri,false);return true;}
        if(!BUSY.compareAndSet(false,true)) return true;
        new Thread(()->{
            boolean saved=false;
            try(InputStream in=new FileInputStream(output(a));
                OutputStream out=a.getContentResolver().openOutputStream(uri,"w")) {
                if(out==null) throw new IOException("Destination unavailable");
                byte[] buffer=new byte[65536];
                for(int n;(n=in.read(buffer))!=-1;) out.write(buffer,0,n);
                out.flush();
                saved=true;
            } catch(IOException | RuntimeException failure) {saved=false;}
            finally {output(a).delete();BUSY.set(false);}
            String msg=saved?"GIF saved":"Could not save GIF";
            a.runOnUiThread(()->say(a,msg));
        },"Astra-Save").start();
        return true;
    }
}
