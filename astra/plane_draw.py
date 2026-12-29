"""Connect the pinned editor, fullscreen and compositor to the same plane painter."""
import re,sys
from pathlib import Path
root=Path(sys.argv[1])
ui=root/'smali_classes4/com/example/ui/screens'
utils=root/'smali_classes6/com/example/utils'
exp='Lcom/example/utils/Media3VideoExporter'
config=exp+'$ExportConfig;'
layer=exp+'$LayerExportSpec;'
canvas='Landroid/graphics/Canvas;'
editor='Lcom/example/ui/screens/VideoEditorState;'
clip='Lcom/example/ui/screens/TimelineClip;'
tv='Lcom/example/ui/screens/TransformValues;'
state='Lcom/example/astra/Shots$State;'
project='Lcom/example/astra/PlaneRender;'
helper='Lcom/example/ui/screens/AstraPlaneDraw;'
modifier='Landroidx/compose/ui/Modifier;'
fn='Lkotlin/jvm/functions/Function1;'
scope='Landroidx/compose/ui/graphics/drawscope/ContentDrawScope;'
draw='Landroidx/compose/ui/graphics/drawscope/DrawContext;'
graphics='Landroidx/compose/ui/graphics/'
st='Ljava/lang/String;'
list_='Ljava/util/List;'

f=ui/'VideoEditorState.smali'
src=f.read_text()
assert src.count('->projectEdit(')==8
f.write_text(src.replace('->projectEdit(','->projectPreview('))

for f,kind in [(ui/'TimelineClip.smali','Preview'),(utils/'Media3VideoExporter$LayerExportSpec.smali','Source')]:
    src=f.read_text()
    assert src.count('.super Ljava/lang/Object;')==1
    f.write_text(src.replace('.super Ljava/lang/Object;', '.super Ljava/lang/Object;\n.implements '+project[:-1]+'$'+kind+';'))

# An outer draw modifier projects the content as a plane. Keep all inner native
# modifiers (crop, mask, opacity, blending, selection, touch and colour) intact.
(ui/'AstraPlaneDraw.smali').write_text(f"""
.class public final {helper}
.super Ljava/lang/Object;
.implements {fn}
.field private final value:{project}

.method public constructor <init>({project})V
    .locals 0
    invoke-direct {{p0}}, Ljava/lang/Object;-><init>()V
    iput-object p1, p0, {helper}->value:{project}
    return-void
.end method

.method public static wrap({state}Ljava/lang/Object;{tv}FF{modifier}){modifier}
    .locals 6
    if-eqz p0, :flat
    if-eqz p1, :flat
    if-eqz p2, :flat
    move-object v0, p0
    instance-of v1, p1, {clip}
    if-eqz v1, :string
    check-cast p1, {clip}
    invoke-virtual {{p1}}, {clip}->getId(){st}
    move-result-object v1
    goto :position
    :string
    check-cast p1, {st}
    move-object v1, p1
    :position
    invoke-virtual {{p2}}, {tv}->getX()F
    move-result v2
    invoke-virtual {{p2}}, {tv}->getY()F
    move-result v3
    move v4,p3
    move v5,p4
    invoke-static/range {{v0 .. v5}}, {project}->preview({state}{st}FFFF){project}
    move-result-object v0
    if-eqz v0, :flat
    new-instance v1, {helper}
    invoke-direct {{v1,v0}}, {helper}-><init>({project})V
    invoke-static {{p5,v1}}, Landroidx/compose/ui/draw/DrawModifierKt;->drawWithContent({modifier}{fn}){modifier}
    move-result-object p5
    :flat
    return-object p5
.end method

.method public final invoke(Ljava/lang/Object;)Ljava/lang/Object;
    .locals 6
    check-cast p1, {scope}
    invoke-interface {{p1}}, {scope}->getDrawContext(){draw}
    move-result-object v0
    invoke-interface {{v0}}, {draw}->getCanvas(){graphics}Canvas;
    move-result-object v0
    invoke-static {{v0}}, {graphics}AndroidCanvas_androidKt;->getNativeCanvas({graphics}Canvas;){canvas}
    move-result-object v0
    invoke-interface {{p1}}, {scope}->getSize-NH-jbRc()J
    move-result-wide v1
    invoke-static {{v1,v2}}, Landroidx/compose/ui/geometry/Size;->getWidth-impl(J)F
    move-result v3
    invoke-static {{v1,v2}}, Landroidx/compose/ui/geometry/Size;->getHeight-impl(J)F
    move-result v4
    invoke-virtual {{v0}}, {canvas}->save()I
    move-result v5
    :start
    iget-object v1,p0,{helper}->value:{project}
    invoke-virtual {{v1,v0,v3,v4}}, {project}->concat({canvas}FF)V
    invoke-interface {{p1}}, {scope}->drawContent()V
    :finish
    .catchall {{:start .. :finish}} :failed
    invoke-virtual {{v0,v5}}, {canvas}->restoreToCount(I)V
    sget-object v0, Lkotlin/Unit;->INSTANCE:Lkotlin/Unit;
    return-object v0
    :failed
    move-exception v1
    invoke-virtual {{v0,v5}}, {canvas}->restoreToCount(I)V
    throw v1
.end method
""")
for name,header,n in [('EditorCanvasViewKt','EditorCanvasView$lambda$424$lambda$423$lambda$297(',283),
                      ('FullscreenPreviewOverlayKt','FullscreenPreviewOverlay$lambda$165$lambda$164$lambda$159$lambda$158$lambda$157(',280)]:
    f=ui/(name+'.smali')
    s=f.read_text()
    start=s.index('    .locals '+str(n),s.index(' '+header))
    end=s.index('.end method',start)
    block=s[start:end]
    block=block.replace('    .locals '+str(n),f'''    .locals {n+6}
    const/4 v0,0
    move-object/16 v{n}, v0
    move-object/16 v{n+1}, v0
    move-object/16 v{n+2}, v0
    const/high16 v0,0x3f800000
    move/16 v{n+3},v0
    move/16 v{n+4},v0''',1)
    for kind,(x,y) in zip(('Text','Main','Overlay'),(('v6','v9'),('v5','v6'),('v10','v2'))):
        pos=block.index('->compute'+kind+'Transforms(')
        a=block.rindex('    invoke-virtual ',0,pos)
        b=block.index('\n',block.index('    move-result-object ',pos))
        part=block[a:b]
        who,cid=re.search(r'\{(v\d+), (v\d+)\}',part).groups()
        tr=part.split('move-result-object ')[-1].strip()
        block=block[:a]+f'''    move-object/16 v{n}, {who}
    move-object/16 v{n+1}, {cid}
{part}
    move-object/16 v{n+2}, {tr}'''+block[b:]
        p=block.index('->graphicsLayer('+modifier+fn+')',pos)
        j=block.rindex('    invoke-static ',0,p)
        mod=re.search(r'\{(v\d+),',block[j:p])[1]
        block=block[:j]+f'''    move-object/16 v{n+5}, {mod}
    invoke-static/range {{v{n} .. v{n+5}}}, {helper}->wrap({state}Ljava/lang/Object;{tv}FF{modifier}){modifier}
    move-result-object {mod}
'''+block[j:]
        if n==280:
            k=block.rindex('-><init>('+tv+'FF)V',pos,j)
            k=block.rindex('    invoke-interface ',pos,block.rindex('->changed(F)Z',pos,k))
            assert ', '+y+'}' in block[k:k+90],block[k:k+120]
            block=block[:k]+f'''    move/16 v{n+3}, {x}
    move/16 v{n+4}, {y}
'''+block[k:]
    f.write_text(s[:start]+block+s[end:])

f=utils/'Media3VideoExporter.smali'
s=f.read_text()
for axis in ('PanX','PanY','Zoom','Rotation'):
    start=s.index(' astralayer'+axis+'(')
    end=s.index('.end method',start)
    assert s[start:end].count('->project(')==1
    s=s[:start]+s[start:end].replace('->project(','->projectLayer(')+s[end:]
a=s.index('    .locals 65',s.index(' renderMultiLayerFrameBitmap('))
b=s.index('.end method',a)
block=s[a:b].replace('    .locals 65','    .locals 71',1)
# Apply stable far-to-near ordering after the timeline's own ordering.
p=block.rindex('    move-result-object v35',0,block.index('->evaluateLayerTransformAtTime('))
i=block.rindex('    invoke-interface ',0,p)
assert '{v2}, Ljava/lang/Iterable;->iterator()' in block[i:p]
block=block[:i]+f'''    move-object/16 v65,v2
    move-object/16 v66,p5
    move/16 v67,p3
    invoke-static/range {{v65 .. v67}}, {exp};->astraOrder(Ljava/lang/Iterable;{config}F){list_}
    move-result-object v2
'''+block[i:]
for kind,cid,kx,ky in [('TextLayer','v3','v7','v8'),('LayerBitmap','v10','v9','v10')]:
    p=block.index('->draw'+kind+'ToCanvas(')
    i=block.rindex('    invoke-direct/range' if kind=='TextLayer' else '    invoke-virtual/range',0,p)
    j=block.index('\n',p)
    assert '{v1 .. v' in block[i:p]
    block=block[:i]+f'''    move-object/16 v65,v2
    move-object/16 v66,p5
    move/16 v67,p3
    move/16 v69,{kx}
    move/16 v70,{ky}
    invoke-static/range {{v65 .. v70}}, {exp};->astraBegin({canvas}{config}F{layer}FF)V
'''+block[i:j]+f'''
    invoke-virtual {{v2}}, {canvas}->restore()V'''+block[j:]
    k=block.rindex('    invoke-virtual ',0,block.rindex('->evaluateLayerTransformAtTime(',0,i))
    assert ', '+cid+', v11, v9}' in block[k:k+100]
    block=block[:k]+f'    move-object/16 v68,{cid}\n'+block[k:]
f.write_text(s[:a]+block+s[b:]+f"""
.method private static astraBegin({canvas}{config}F{layer}FF)V
    .locals 7
    move-object v0,p0
    invoke-virtual {{p1}}, {config}->getProjectId(){st}
    move-result-object v1
    move v2,p2
    invoke-virtual {{p3}}, {layer}->getClipId(){st}
    move-result-object v3
    invoke-virtual {{p1}}, {config}->getHasNullLayer()Z
    move-result v4
    move v5,p4
    move v6,p5
    invoke-static/range {{v0 .. v6}}, {project}->begin({canvas}{st}F{st}ZFF)V
    return-void
.end method

.method private static astraOrder(Ljava/lang/Iterable;{config}F){list_}
    .locals 3
    check-cast p0,{list_}
    invoke-virtual {{p1}}, {config}->getProjectId(){st}
    move-result-object v0
    invoke-virtual {{p1}}, {config}->getHasNullLayer()Z
    move-result v1
    const/4 v2,0
    invoke-static {{p0,v0,p2,v1,v2}}, {project}->order({list_}{st}FZZ){list_}
    move-result-object v0
    return-object v0
.end method
""")
print('Camera planes connected to preview, fullscreen, text and bitmap compositors')
