package com.example.astra;

import java.io.*;
import java.nio.file.*;
import java.util.Arrays;

public class Checks {
    static int tests=0;
    private static void check(boolean value) {
        if(!value)throw new AssertionError("Check "+(tests+1)+" failed");
        ++tests;
    }
    public static void main(String[] args) throws Exception {
        // A screen recording at 9:20 cannot reuse a 9:16 selection rectangle.
        CanvasGeometry.layout("tall",324,720);
        CanvasGeometry.layout("wide",520,292.45f);
        check(CanvasGeometry.height("tall",576)==720);
        check(CanvasGeometry.width("tall",324)==324);
        check(CanvasGeometry.height("wide",900)==292);
        check(CanvasGeometry.width("other",140)==140);
        for(float zoom:new float[]{.5f,1f,1.34f,2f,3f})
            for(float pct:new float[]{0,.13f,.84f,1}) {
                float handle=570+(pct-.5f)*CanvasGeometry.height("tall",576)*zoom;
                float clip=570+(pct*720-360)*zoom;
                check(Math.abs(handle-clip)<.01f);
            }
        CanvasGeometry.layout("tall",900,700);
        check(CanvasGeometry.height("tall",10)==700);
        CanvasGeometry.reset();
        check(CanvasGeometry.height("tall",200)==200);

        check(PreviewPolicy.level(0,true)==1);
        check(PreviewPolicy.level(2,true)==2);
        check(PreviewPolicy.level(0,false)==0);
        check(PreviewPolicy.level(-1,false)==1);
        check(PreviewPolicy.longSide(0)==2560 && PreviewPolicy.shortSide(0)==1440);
        check(PreviewPolicy.longSide(1)==1920 && PreviewPolicy.shortSide(1)==1080);
        check(PreviewPolicy.longSide(2)==1280 && PreviewPolicy.shortSide(2)==720);
        check(PreviewPolicy.cacheKiB(64L<<20)==8192);
        check(PreviewPolicy.cacheKiB(2048L<<20)==49152);
        check(PreviewPolicy.sampleTime(99100,1)==99100);
        check(PreviewPolicy.sampleTime(99100,16000)==96000);
        check(PreviewPolicy.sampleTime(99100,100000)==0);
        check(Arrays.equals(PreviewPolicy.fit(4000,1000,2560,1440),new int[]{2560,640}));
        check(Arrays.equals(PreviewPolicy.fit(2160,3840,2560,2560),new int[]{1440,2560}));
        check(Arrays.equals(PreviewPolicy.fit(192,108,2560,2560),new int[]{192,108}));
        check(PreviewPolicy.zoom(1.5f,15,3)==1.5f);
        for(float seconds:new float[]{180f,600f,3600f,14400f})
            for(float density:new float[]{1f,2.625f,4f}) {
                float scale=PreviewPolicy.zoom(3.5f,seconds,density);
                check(scale>0 && (seconds+20f)*110f*scale*density<220001);
            }
        check(PreviewPolicy.sourceDuration(12,0.5f)==6f);
        check(PreviewPolicy.sourceDuration(12,2f)==24f);
        check(PreviewPolicy.sourceDuration(1,Float.NaN)==1f);
        File directory=Files.createTempDirectory("astra-files").toFile();
        File target=new File(directory,"project.json");
        check(ProjectFiles.save(target,"old"));
        check(!ProjectFiles.save(target,""));
        try { ProjectFiles.commit(new ByteArrayInputStream(new byte[]{1}),target,80L);throw new AssertionError(); }
        catch(EOFException expected){ check(Files.readString(target.toPath()).equals("old")); }
        try { ProjectFiles.commit(new InputStream(){public int read()throws IOException{throw new IOException("provider");}},target,-1L);throw new AssertionError(); }
        catch(IOException expected){ check(Files.readString(target.toPath()).equals("old")); }
        check(directory.list().length==1);
        check(ProjectFiles.save(target,"new") && Files.readString(target.toPath()).equals("new"));
        check(ProjectFiles.mediaName("../abc /film.mp4").indexOf('/')<0);
        String name=ProjectFiles.mediaName("a".repeat(500)+".mp4");
        check(name.endsWith(".mp4") && name.length()<=128);
        target.delete();directory.delete();
        System.out.println("Astra checks passed: "+tests);
    }
}
