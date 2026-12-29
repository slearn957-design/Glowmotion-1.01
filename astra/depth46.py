"""Capture only display lists. Each original video surface stays attached once."""
from pathlib import Path
import re

def install(root):
    ui=root/'smali_classes4/com/example/ui/screens'
    util=root/'smali_classes6/com/example/utils'
    scene='Lcom/example/astra/DepthScene;'
    hook='Lcom/example/ui/screens/AstraPass;'
    state='Lcom/example/astra/Shots$State;'
    clip='Lcom/example/ui/screens/TimelineClip;'
    obj='Ljava/lang/Object;'
    string='Ljava/lang/String;'
    mod='Landroidx/compose/ui/Modifier;'
    fn='Lkotlin/jvm/functions/Function1;'
    gfx='Landroidx/compose/ui/graphics/'
    ctx=gfx+'drawscope/DrawContext;'
    scope=gfx+'drawscope/ContentDrawScope;'
    canvas='Landroid/graphics/Canvas;'
    wrap='Landroidx/compose/ui/draw/DrawModifierKt;->drawWithContent('+mod+fn+')'+mod
    (ui/'AstraPass.smali').write_text(f"""
.class public final {hook}
.super {obj}
.implements {fn}
.field private final root:{state}
.field private final id:{string}
.field private final sx:F
.field private final sy:F

.method private constructor <init>({state}{string}FF)V
    .locals 0
    invoke-direct {{p0}}, Ljava/lang/Object;-><init>()V
    iput-object p1,p0,{hook}->root:{state}
    iput-object p2,p0,{hook}->id:{string}
    iput p3,p0,{hook}->sx:F
    iput p4,p0,{hook}->sy:F
    return-void
.end method

.method public static group({state}{mod}){mod}
    .locals 4
    if-eqz p0, :done
    move-object v1,p0
    new-instance v0,{hook}
    const/4 v2,0
    const/4 v3,0
    invoke-direct {{v0,v1,v2,v3,v3}}, {hook}-><init>({state}{string}FF)V
    invoke-static {{p1,v0}}, {wrap}
    move-result-object p1
    :done
    return-object p1
.end method

.method public static child({state}{obj}{obj}FF{mod}){mod}
    .locals 3
    if-eqz p1, :done
    instance-of v0,p1,{clip}
    if-eqz v0, :id
    check-cast p1,{clip}
    invoke-virtual {{p1}}, {clip}->getId(){string}
    move-result-object p1
    :id
    check-cast p1,{string}
    new-instance v0,{hook}
    const/4 v1,0
    invoke-direct {{v0,v1,p1,p3,p4}}, {hook}-><init>({state}{string}FF)V
    invoke-static {{p5,v0}}, {wrap}
    move-result-object p5
    :done
    return-object p5
.end method

.method public final invoke({obj}){obj}
    .locals 11
    check-cast p1,{scope}
    invoke-interface {{p1}}, {scope}->getDrawContext(){ctx}
    move-result-object v6
    invoke-interface {{v6}}, {ctx}->getCanvas(){gfx}Canvas;
    move-result-object v7
    invoke-static {{v7}}, {gfx}AndroidCanvas_androidKt;->getNativeCanvas({gfx}Canvas;){canvas}
    move-result-object v0
    invoke-interface {{p1}}, {scope}->getSize-NH-jbRc()J
    move-result-wide v9
    invoke-static {{v9,v10}}, Landroidx/compose/ui/geometry/Size;->getWidth-impl(J)F
    move-result v2
    invoke-static {{v9,v10}}, Landroidx/compose/ui/geometry/Size;->getHeight-impl(J)F
    move-result v3
    iget-object v8,p0,{hook}->root:{state}
    if-eqz v8,:child
    invoke-static {{v8}}, {scene}->preview({state}){scene}
    move-result-object v8
    if-eqz v8,:direct
    invoke-virtual {{v8,v0,v2,v3}}, {scene}->open({canvas}FF)V
    :root_start
    invoke-interface {{p1}}, {scope}->drawContent()V
    :root_done
    .catchall {{:root_start .. :root_done}} :root_error
    const/4 v0,1
    invoke-static {{v0}}, {scene}->finish(Z)V
    goto :done
    :root_error
    move-exception v1
    const/4 v0,0
    invoke-static {{v0}}, {scene}->finish(Z)V
    throw v1

    :child
    iget-object v1,p0,{hook}->id:{string}
    iget v4,p0,{hook}->sx:F
    iget v5,p0,{hook}->sy:F
    invoke-static/range {{v0 .. v5}}, {scene}->startLayer({canvas}{string}FFFF){canvas}
    move-result-object v8
    if-eqz v8,:direct
    invoke-static {{v8}}, {gfx}AndroidCanvas_androidKt;->Canvas({canvas}){gfx}Canvas;
    move-result-object v1
    invoke-interface {{v6,v1}}, {ctx}->setCanvas({gfx}Canvas;)V
    :plane_start
    invoke-interface {{p1}}, {scope}->drawContent()V
    :plane_done
    .catchall {{:plane_start .. :plane_done}} :plane_error
    invoke-interface {{v6,v7}}, {ctx}->setCanvas({gfx}Canvas;)V
    invoke-static {{}}, {scene}->endLayer()V
    goto :done
    :plane_error
    move-exception v2
    invoke-interface {{v6,v7}}, {ctx}->setCanvas({gfx}Canvas;)V
    invoke-static {{}}, {scene}->endLayer()V
    throw v2
    :direct
    invoke-interface {{p1}}, {scope}->drawContent()V
    :done
    sget-object v0,Lkotlin/Unit;->INSTANCE:Lkotlin/Unit;
    return-object v0
.end method
""")
    # Capture before offset() creates its isolated placement layer. The existing
    # modifier inside it still supplies transforms, alpha, grading and clipping.
    for name,base,registers,anchor in [
        ('EditorCanvasViewKt',283,'v1,v12','    invoke-direct/range {v0 .. v11}, Lcom/example/ui/screens/EditorCanvasViewKt$$ExternalSyntheticLambda13;-><init>'),
        ('FullscreenPreviewOverlayKt',280,'v4,v0','    move-object/from16 v113, v0\n\n    move-object v0, v6')]:
        f=ui/(name+'.smali')
        s=f.read_text()
        assert s.count(anchor)==1,(name,anchor)
        if base==283:
            i=s.index('    move-object/from16 v73, v12',s.rindex('    move-result-object v12',0,s.index(anchor)))
            # p0 is the editor, v1 is still in use for the lambda.
            s=s[:i]+f"""    move-object/16 v73,p0
    move-object/16 v74,v12
    invoke-static/range {{v73 .. v74}}, {hook}->group({state}{mod}){mod}
    move-result-object v12
"""+s[i:]
        else:
            s=s.replace(anchor,f"""    invoke-static {{{registers}}}, {hook}->group({state}{mod}){mod}
    move-result-object v0
"""+anchor)
        calls=list(re.finditer('    invoke-static/range .*?AstraPlaneDraw;->wrap\\(',s))
        assert len(calls)==3
        for m in reversed(calls):
            i=s.rindex('}, Landroidx/compose/foundation/layout/OffsetKt;->offset(',0,m.start())
            i=s.rindex('    invoke-static {',0,i)
            reg=s[i+19:].split(',')[0].strip('{ ')
            assert re.fullmatch('v[0-9]+',reg),reg
            s=s[:i]+f"""    move-object/16 v{base+5},{reg}
    invoke-static/range {{v{base} .. v{base+5}}}, {hook}->child({state}{obj}{obj}FF{mod}){mod}
    move-result-object {reg}
"""+s[i:]
        f.write_text(s)
    f=util/'Media3VideoExporter.smali'
    s=f.read_text()
    start=s.index('.method public final renderMultiLayerFrameBitmap(')
    stop=s.index('.end method',start)
    block=s[start:stop]
    exp='Lcom/example/utils/Media3VideoExporter;'
    assert block.count('->astraBegin(')==2 and block.count('    :cond_4f\n')==1
    block=re.sub(r'(    invoke-static/range .*?->astraBegin\(.*?\))V\n',r'\1'+canvas+'\n    move-result-object v2\n',block)
    restore='    invoke-virtual {v2}, '+canvas+'->restore()V'
    assert block.count(restore)==2
    block=block.replace(restore,restore+f"""
    invoke-static {{}}, {scene}->endLayer()V
    move-object/from16 v2,v65""")
    block=block.replace('    :cond_4f\n',f"""    :cond_4f
    const/4 v0,1
    invoke-static {{v0}}, {scene}->finish(Z)V
""")
    s=s[:start]+block+s[stop:]
    start=s.index('.method private static astraBegin(')
    stop=s.index('.end method',start)
    block=s[start:stop].replace('FF)V\n    .locals','FF)'+canvas+'\n    .locals')
    pos=block.index('    invoke-static/range {v0 .. v6}')
    block=block[:pos]+f"""    invoke-static {{v0,v3,v5,v6}}, {scene}->exportTarget({canvas}{string}FF){canvas}
    move-result-object v0
"""+block[pos:].replace('    return-void','    return-object v0')
    s=s[:start]+block+s[stop:]
    start=s.index('.method private static astraOrder(')
    i=s.index('    const/4 v2,0',start)
    s=s[:i]+f"""    invoke-static {{p0,v0,p2,v1}}, {scene}->startExport(Ljava/util/List;{string}FZ)V
"""+s[i:]
    f.write_text(s)
