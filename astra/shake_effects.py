"""Wire the shake library to the shipped editor without changing project schema or APK metadata."""
import re
import shake_controls
from filters46 import method, single, implement, start, state, holder, tc, s, o, base

presets = 'Lcom/example/astra/ShakePresets'
api = presets+';'
frame = presets+'$Frame;'
render = 'Lcom/example/astra/ShakeRender;'
shots = 'Lcom/example/astra/Shots$State;'
draw = base+'AstraShakeDraw;'
content = base+'AstraShakeContent;'
canvas = 'Landroid/graphics/Canvas;'
scope = 'Landroidx/compose/ui/graphics/drawscope/ContentDrawScope;'
modifier = 'Landroidx/compose/ui/Modifier;'
fn = 'Lkotlin/jvm/functions/Function1;'
rows = 'Ljava/util/List;'
stack = 'Lcom/example/astra/FilterStack'
unit = 'Lkotlin/Unit;'


def picker(ui):
    path = ui/'EditorToolSettingsViewsKt.smali'

    def grid(m):
        pairs = '    invoke-static {v6}, Lkotlin/collections/CollectionsKt;->listOf([Ljava/lang/Object;)Ljava/util/List;\n\n    move-result-object v6'
        m = single(m, pairs, pairs+f"""
    invoke-static {{v6}}, {api}->catalog({rows}){rows}
    move-result-object v6""")
        # Leave the existing searchable, scrolling Effects tray in place. Four
        # columns keep the new direction names legible on portrait phones.
        grid_size = '    const/4 v13, 0x6\n\n    invoke-static {v5, v13}, Lkotlin/collections/CollectionsKt;->chunked'
        m = single(m, grid_size, grid_size.replace('0x6', '0x4'))
        m = single(m, 'rsub-int/lit8 v1, v1, 0x6', 'rsub-int/lit8 v1, v1, 0x4')
        m = single(m, '    const-string v162, "Ef"', f"""    invoke-static/range {{v125 .. v125}}, {api}->badge({s}){s}
    move-result-object v162""")
        return single(m, 'const-wide/high16 v1, 0x401e000000000000L    # 7.5',
                         'const-wide/high16 v1, 0x4022000000000000L    # 9.0')

    data = method(path.read_text(), 'EffectSettingsView', grid)
    click = 'EffectSettingsView$lambda$688$lambda$687$lambda$686$lambda$685$lambda$683$lambda$679$lambda$678'
    # Route the tap through one native history action. The old click handler
    # first resets blur and shake on whichever clip is under the playhead,
    # even if the intended target is a new FX row.
    data = method(data, click, lambda m: start(m, f"""    invoke-static {{p1}}, {shake_controls.edits};->timed({s})Z
    move-result v0
    if-eqz v0, :original_effect
    invoke-virtual {{p0,p1}}, {holder}->astraPickShake({s})V
    sget-object v0, {unit}->INSTANCE:{unit}
    return-object v0
    :original_effect"""))
    path.write_text(data)

    path = ui/'EditorStateHolder.smali'
    # Don't highlight the last selected item's shake on a different, empty clip.
    fallback = f'    invoke-virtual {{v0}}, {state}->getSelectedEffectName(){s}\n\n    move-result-object v0'
    path.write_text(method(path.read_text(), 'getSelectedEffectName',
        lambda m: single(m, fallback, fallback+f"""
    invoke-static {{v0}}, {api}->legacyOnly({s}){s}
    move-result-object v0""")))


def owners(ui, util):
    for file in (ui/'TimelineClip.smali', util/'Media3VideoExporter$LayerExportSpec.smali'):
        data = file.read_text()
        for getter in ['getEffectName()'+s, 'getEffectIntensity()F', 'getStartSecs()F',
                       'getDurationSecs()F', 'getTargetLayerIds()'+rows, 'getTrackType()'+s]:
            assert '.method public final '+getter in data, (file, getter)
        file.write_text(implement(data, presets+'$Item;'))

    path = ui/'VideoEditorState.smali'
    data = implement(path.read_text(), presets+'$Editor;')
    # Use the normal clip copy so undo can restore the previous effect, including
    # a legacy Camera Shake or Optical Blur. Never mutate the original row.
    data = method(data, 'applyEffectToSelectedLayer$lambda$285', lambda m:
        single(m, '    return-object v0', f"""    invoke-static/range {{p0 .. p0}}, {api}->known({s})Z
    move-result v1
    if-eqz v1, :copy_done
    const/4 v1, 0x0
    invoke-virtual {{v0,v1}}, {tc}->setShakeEffectEnabled(Z)V
    invoke-virtual {{v0,v1}}, {tc}->setBlurEffectAmount(F)V
    invoke-virtual {{v0}}, {tc}->getTrackType(){s}
    move-result-object v1
    const-string v2, "effect"
    invoke-virtual {{v2,v1}}, {s}->equals({o})Z
    move-result v1
    if-eqz v1, :copy_done
    const-string v1, "FX: "
    move-object/from16 v2, p0
    invoke-virtual {{v1,v2}}, {s}->concat({s}){s}
    move-result-object v1
    invoke-virtual {{v0,v1}}, {tc}->setName({s})V
    :copy_done
    return-object v0"""))

    def apply(m):
        active = '    if-eqz v80, :cond_0'
        m = single(m, active, active+f"""
    invoke-static {{v1}}, {api}->known({s})Z
    move-result v3
    if-eqz v3, :keep_old_controls
    const/4 v3, 0x0
    invoke-virtual {{v0,v3}}, {state}->setShakeEffectEnabled(Z)V
    invoke-virtual {{v0,v3}}, {state}->setBlurEffectAmount(F)V
    :keep_old_controls""")
        duration = '    const/high16 v7, 0x40a00000    # 5.0f'
        return single(m, duration, duration+f"""
    move-object/from16 v10, p1
    invoke-static {{v10,v7}}, {api}->newDuration({s}F)F
    move-result v7""")

    path.write_text(method(data, 'applyEffectToSelectedLayer', apply))


def preview(ui):
    # plane_draw captured the exact media ID and editor for each graphicsLayer.
    # The inner modifier moves only content, leaving the outer 3D transform intact.
    for name, n in [('EditorCanvasViewKt',283), ('FullscreenPreviewOverlayKt',280)]:
        path = ui/(name+'.smali')
        data = path.read_text()
        prefix = f'    invoke-static/range {{v{n} .. v{n+5}}}, {base}AstraPlaneDraw;->wrap'
        anchors = list(re.finditer(re.escape(prefix)+r'(\(.*)$',data,re.M))
        assert len(anchors) == 3, name
        for anchor in reversed(anchors[1:]):  # text stays untouched
            end = data.index('\n',data.index('    move-result-object v0',data.index('->graphicsLayer(',anchor.end())))
            assert end-anchor.end() < 400
            data = data[:end]+f"""
    move-object/16 v{n+5}, v0
    invoke-static/range {{v{n} .. v{n+5}}}, {draw}->wrap{anchor[1]}
    move-result-object v0"""+data[end:]
        path.write_text(data)
    # Reuse the pinned Compose version's native canvas and inline-size accessors.
    plane = (ui/'AstraPlaneDraw.smali').read_text()
    accessor = plane[plane.index('    check-cast p1, '+scope):plane.index('    invoke-virtual {v0}, '+canvas+'->save()I')]
    assert 'move-result v4' in accessor
    (ui/'AstraShakeContent.smali').write_text(f""".class public final {content}
.super {o}
.implements Ljava/lang/Runnable;
.field private final scope:{scope}

.method public constructor <init>({scope})V
    .locals 0
    invoke-direct {{p0}}, {o}-><init>()V
    iput-object p1,p0, {content}->scope:{scope}
    return-void
.end method

.method public final run()V
    .locals 1
    iget-object v0,p0, {content}->scope:{scope}
    invoke-interface {{v0}}, {scope}->drawContent()V
    return-void
.end method
""")
    (ui/'AstraShakeDraw.smali').write_text(f""".class public final {draw}
.super {o}
.implements {fn}
.field private final frame:{frame}

.method public constructor <init>({frame})V
    .locals 0
    invoke-direct {{p0}}, {o}-><init>()V
    iput-object p1,p0, {draw}->frame:{frame}
    return-void
.end method

.method public static wrap{anchors[1][1]}
    .locals 2
    if-eqz p0, :flat
    instance-of v0, p1, {s}
    if-nez v0, :string_id
    instance-of v0,p1,{tc}
    if-eqz v0, :flat
    check-cast p1,{tc}
    invoke-virtual {{p1}}, {tc}->getId(){s}
    move-result-object p1
    :string_id
    check-cast p1, {s}
    invoke-static {{p0,p1}}, {api}->preview({shots}{s}){frame}
    move-result-object v0
    if-eqz v0, :flat
    new-instance v1, {draw}
    invoke-direct {{v1,v0}}, {draw}-><init>({frame})V
    invoke-static {{p5,v1}}, Landroidx/compose/ui/draw/DrawModifierKt;->drawWithContent({modifier}{fn}){modifier}
    move-result-object p5
    :flat
    return-object p5
.end method

.method public final invoke({o}){o}
    .locals 6
{accessor}    iget-object v1,p0, {draw}->frame:{frame}
    new-instance v2, {content}
    invoke-direct {{v2,p1}}, {content}-><init>({scope})V
    invoke-static {{v0,v3,v4,v1,v2}}, {render}->draw({canvas}FF{frame}Ljava/lang/Runnable;)V
    sget-object v0, {unit}->INSTANCE:{unit}
    return-object v0
.end method
""")


def export(ui, util):
    path = ui/'EditorScreenKt.smali'
    data = path.read_text()
    # A clip with no local effect previously inherited the UI's last selection.
    # Retain compatibility for legacy effects but keep new shakes owner-specific.
    fallback = f'    invoke-virtual {{v1}}, {state}->getSelectedEffectName(){s}\n\n    move-result-object v0'
    data = single(data, fallback, fallback+f"""
    invoke-static {{v0}}, {api}->legacyOnly({s}){s}
    move-result-object v0""")
    # The editor originally omitted FX rows from the compositor snapshot.
    # Reuse the timed, targeted adjustment constructor with the actual track type.
    a = data.index('    :cond_177\n')
    b = data.index('    :cond_17e\n', a)
    block = single(data[a:b], f'invoke-virtual {{v1}}, {state}->getAdjustmentClips(){rows}',
                   f'invoke-static {{v1}}, {api}->exportRows({presets}$Editor;){rows}')
    for out, clip in [(2,15), (15,7), (144,7)]:
        block = single(block, f'    const-string v{out}, "adjustment"', f"""    invoke-virtual {{v{clip}}}, {tc}->getTrackType(){s}
    move-result-object v{out}""")
    # Clear default bits 29/30 for effectName and effectIntensity.
    block = single(block, 'const v196, -0x1800003c', 'const v196, -0x7800003c')
    for out, getter, suffix in [(173, 'getEffectName()'+s, '-object'), (174, 'getEffectIntensity()F', '')]:
        block = single(block, f'    const/16 v{out}, 0x0', f"""    invoke-virtual {{v7}}, {tc}->{getter}
    move-result{suffix} v{out}""")
    path.write_text(data[:a]+block+data[b:])

    path = util/'Media3VideoExporter.smali'
    data = path.read_text()
    prepare = f'    invoke-static/range {{v66 .. v68}}, {stack};->prepare({stack}$Config;F{stack}$Source;)V'
    data = single(data, prepare, prepare+'\n'+prepare.replace(stack+';->',render+'->'))
    clear = f'    invoke-static {{}}, {render}->clear()V'
    done = f'    invoke-static {{}}, {stack};->clear()V'
    data = single(data, done, done+'\n'+clear)
    error = '    :catchall_3\n    move-exception v0'
    data = method(data, 'renderMultiLayerFrameBitmap',
                  lambda m: single(m, error, error+'\n'+clear))
    # p3/p4 are the display rectangle before scale, rotation or projection.
    # The original shader, alpha and image fit matrix go through unchanged.
    bitmap = 'Landroid/graphics/Bitmap;Landroid/graphics/Matrix;Landroid/graphics/Paint;'
    call = f'    invoke-virtual {{v15, v7, v8, v9}}, {canvas}->drawBitmap({bitmap})V'
    data = method(data, 'drawLayerBitmapToCanvas', lambda m: single(m, call, f"""    move-object v0,v15
    move-object v1,v7
    move-object v2,v8
    move-object v3,v9
    move/from16 v4,p3
    move/from16 v5,p4
    invoke-static/range {{v0 .. v5}}, {render}->bitmap({canvas}{bitmap}FF)V"""))
    path.write_text(data)


def install(root):
    ui = root/'smali_classes4/com/example/ui/screens'
    util = root/'smali_classes6/com/example/utils'
    picker(ui)
    owners(ui,util)
    preview(ui)
    export(ui,util)
    shake_controls.install(ui)
