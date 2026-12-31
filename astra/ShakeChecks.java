package com.example.astra;

import java.util.*;
import kotlin.Pair;
import static com.example.astra.ShakePresets.*;

/** JVM checks for the shared evaluator only. Draw and encode still need a device. */
public final class ShakeChecks {
    private static int checks;
    private static void require(boolean ok) {
        if (!ok) throw new AssertionError("Shake check "+checks);
        checks++;
    }

    static final class Clip extends LayerChecks.Row implements Item {
        String fx;
        float level;
        Clip(String id, String kind, String fx, float level, float start, float length) {
            super(id,kind,"None",0,start,length);
            this.fx=fx; this.level=level;
        }
        public String getEffectName(){return fx;}
        public float getEffectIntensity(){return level;}
    }

    static final class Encoded implements Item, FilterStack.Source {
        final Clip clip;
        Encoded(Clip clip){this.clip=clip;}
        public String getClipId(){return clip.id;}
        public boolean getHidden(){return clip.hidden;}
        public String getTrackType(){return clip.kind;}
        public String getAppliedFilter(){return clip.lut;}
        public float getFilterIntensity(){return clip.mix;}
        public String getEffectName(){return clip.fx;}
        public float getEffectIntensity(){return clip.level;}
        public float getStartSecs(){return clip.at;}
        public float getDurationSecs(){return clip.len;}
        public List<String> getTargetLayerIds(){return clip.targets;}
    }

    private static float[] values(Frame f) {
        if (f==null) return null;
        return new float[]{f.x,f.y,f.zoom,f.roll,f.smearX,f.smearY,f.lens,f.radial,
                           f.echo,f.glow,f.flash,f.wave,f.phase,f.tearX,f.tearY,f.tearPhase};
    }

    public static void main(String[] args) {
        List<Pair<String,String>> old = List.of(new Pair<>("Shake","Camera Shake"),
                                                 new Pair<>("Blur","Optical Blur"));
        List<Pair<String,String>> list = catalog(old);
        require(list.size()==old.size()+17 && list.subList(17,list.size()).equals(old));
        require(!known("Shake") && !known("Blur") && !known("None") && !known(null));
        List<String> order = List.of("clip:fx","clip:pip","clip:main");
        Clip clip = new Clip("main","main","None",0,0,10);
        Clip pip = new Clip("pip","overlay","None",0,0,10);
        Clip layer = new Clip("fx","effect","None",70,.1f,.6f);
        Set<String> labels = new HashSet<>(), patterns = new HashSet<>();
        for(int k=0;k<17;k++) {
            Pair<String,String> entry = list.get(k);
            String name = entry.getFirst();
            require(known(name) && labels.add(name) && !name.contains("Blur"));
            require(Integer.parseInt(badge(name))==k+1 && entry.getSecond().startsWith("Shake "+(k+1)+" "));
            require("None".equals(legacyOnly(name)));
            clip.fx=layer.fx=name;
            clip.level=0;
            require(collect(clip,List.of(),order,Set.of(),.12f)==null);
            require(collect(clip,List.of(layer),order,Set.of(),.099f)==null);
            require(collect(clip,List.of(layer),order,Set.of(),.7f)==null);
            require(collect(clip,List.of(layer),order,Set.of("effect"),.2f)==null);
            layer.hidden=true;
            require(collect(clip,List.of(layer),order,Set.of(),.25f)==null);
            layer.hidden=false;
            layer.targets=List.of("pip");
            require(collect(clip,List.of(layer),order,Set.of(),.2f)==null);
            require(collect(pip,List.of(layer),order,Set.of(),.2f)!=null);
            layer.targets=List.of();
            require(collect(pip,List.of(layer),List.of("clip:pip","clip:fx"),Set.of(),.2f)==null);
            StringBuilder shape = new StringBuilder();
            boolean moved = false;
            for(int i=0;i<120;i++) {
                float t=i/120f;
                Frame p=collect(clip,List.of(layer),order,Set.of(),t);
                Frame x=collect(new Encoded(clip),List.of(new Encoded(layer)),order,Set.of(),t);
                require(Arrays.equals(values(p),values(x)));
                require((p!=null)==(i>=12 && i<84));
                if(p==null) continue;
                for(float v:values(p)) require(Float.isFinite(v));
                moved |= Math.abs(p.x)+Math.abs(p.y)>.001f;
                shape.append(Arrays.toString(values(p)));
            }
            require(moved && patterns.add(shape.toString()));
            clip.level=70;
            Frame a=collect(clip,List.of(),order,Set.of(),.0625f);
            Frame b=collect(clip,List.of(),order,Set.of(),.0625f);
            require(a!=null && Arrays.equals(values(a),values(b)));
            require(collect(pip,List.of(),order,Set.of(),.0625f)==null);
        }
        clip.fx="Impact Left";
        Frame left=collect(clip,List.of(),order,Set.of(),.04f);
        require(left.x<0 && left.y==0 && left.smearX>0 && left.echo>0);
        require(collect(clip,List.of(),order,Set.of(),1f)==null);
        clip.fx="Impact Right";
        Frame right=collect(clip,List.of(),order,Set.of(),.04f);
        require(left.x==-right.x && left.smearX==right.smearX && left.echo==right.echo);
        clip.fx="Impact Up";
        Frame up=collect(clip,List.of(),order,Set.of(),.04f);
        require(up.y<0 && up.x==0 && up.smearY>0 && up.smearX==0);
        layer.fx="Impact Left";
        Frame both=collect(clip,List.of(layer),order,Set.of(),.14f);
        require(both.y<0 && both.x<0);
        require(newDuration("Impact Left",5)==1 && newDuration("Small Shake",5)==5);
        require(newDuration("Shake",5)==5 && legacyOnly("Shake").equals("Shake"));
        System.out.println("Shake source checks: "+checks+" passed, "+patterns.size()+" motion patterns");
    }
}
