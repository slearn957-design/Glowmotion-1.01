"""Use the installed editor's clip copies, history, adjustment lanes and project JSON."""
import re
from pathlib import Path

base='Lcom/example/ui/screens/'
state=base+'VideoEditorState;'
holder=base+'EditorStateHolder;'
tc=base+'TimelineClip;'
s='Ljava/lang/String;'
o='Ljava/lang/Object;'
params='Lcom/example/utils/ColorAdjustParams;'
owner='Lcom/example/astra/FilterLayers$Clip;'
editor='Lcom/example/astra/FilterLayers$Editor;'
api='Lcom/example/astra/FilterLayers;'

def method(data,name,fn):
    i=data.index(' '+name+'(')
    a=data.rindex('.method ',0,i)
    b=data.index('.end method',i)
    return data[:a]+fn(data[a:b])+data[b:]

def single(data,old,new):
    assert data.count(old)==1,(old,data.count(old))
    return data.replace(old,new)

def implement(data,kind):
    return single(data,'.super Ljava/lang/Object;', '.super Ljava/lang/Object;\n.implements '+kind)

def start(data,code):
    a=data.index('\n',data.index('    .locals '))
    return data[:a]+'\n'+code+data[a:]

def install(root):
    ui=root/'smali_classes4/com/example/ui/screens'
    file=ui/'TimelineClip.smali'
    data=implement(file.read_text(),owner)
    file.write_text(data+f"""
.method public final astraGrade(){o}
    .locals 1
    invoke-virtual {{p0}}, {tc}->getColorAdjust(){params}
    move-result-object v0
    return-object v0
.end method
.method public final astraCopyGrade({s}F{o}){owner}
    .locals 1
    invoke-static {{p1,p2,p0}}, {holder}->onSelectedFilterNameChange$lambda$179$lambda$178({s}F{tc}){tc}
    move-result-object v0
    check-cast p3, {params}
    invoke-virtual {{v0,p3}}, {tc}->setColorAdjust({params})V
    return-object v0
.end method
""")
    file=ui/'VideoEditorState.smali'
    data=implement(file.read_text(),editor)
    # Keep the timeline visible on a filter row tap. Edit explicitly starts
    # its picker, and addFilterLayerClip starts one for a newly created row.
    # Leave the ordinary Adjustment row path and selection setup untouched.
    data=method(data,'selectClip',lambda m:single(m,
        '    move-object v1, v3\n\n    goto :goto_2\n\n    :cond_4\n    const-string v1, "Adjustment"',
        '    goto :cond_5\n\n    :cond_4\n    const-string v1, "Adjustment"'))
    data=method(data,'setSelectedClipId',lambda m:start(m,f"""    invoke-virtual {{p0}}, {state}->getSelectedClipId(){s}
    move-result-object v0
    invoke-static {{v0,p1}}, Ljava/util/Objects;->equals({o}{o})Z
    move-result v0
    if-nez v0, :keep_filter_owner
    invoke-static {{p0}}, {api}->end({editor})V
    :keep_filter_owner"""))
    for action in ['commitToolSession','discardToolSession','clearToolSession','applyState','setActiveToolSetting']:
        data=method(data,action,lambda m:start(m,f'    invoke-static/range {{p0 .. p0}}, {api}->end({editor})V'))
    # Look selection is in the clip. The backing property is only a UI cache.
    for action in ['setActiveAdjustLookIntensityValue','selectAdjustmentLook','clearActiveLookFilter']:
        reg='v0' if action=='clearActiveLookFilter' else 'p0'
        data=method(data,action,lambda m:single(m,f'invoke-virtual {{{reg}}}, {state}->getActiveAdjustLookId(){s}',f'invoke-static {{{reg}}}, {api}->look({editor}){s}'))
    data=data.replace(r"\' \u2014 pick a CC glow!",r"\'")
    file.write_text(data+f"""
.method public final astraOwner(){owner}
    .locals 1
    invoke-virtual {{p0}}, {state}->getSelectedClip(){tc}
    move-result-object v0
    return-object v0
.end method
.method public final astraNewFilter(){owner}
    .locals 1
    const/4 v0, 0x0
    invoke-virtual {{p0,v0}}, {state}->addFilterLayerClip({s}){tc}
    move-result-object v0
    return-object v0
.end method
""")
    file=ui/'EditorStateHolder.smali'
    data=file.read_text()
    backing=f'    iget-object v0, p0, {holder}->backing:{state}'
    for getter,fn,kind in [('getSelectedFilterName','name',s),('getFilterIntensity','mix','F'),
                            ('getActiveAdjustLookId','look',s),('getActiveAdjustLookIntensity','lookMix','F')]:
        suffix='-object' if kind==s else ''
        data=method(data,getter,lambda m:m.split('\n')[0]+f"""
    .locals 1
{backing}
    invoke-static {{v0}}, {api}->{fn}({editor}){kind}
    move-result{suffix} v0
    return{suffix} v0
""")
    data=method(data,'onAddFilterLayer$lambda$241',lambda m:m.split('\n')[0]+f"""
    .locals 1
{backing}
    invoke-static {{v0}}, {api}->add({editor}){owner}
    sget-object v0, Lkotlin/Unit;->INSTANCE:Lkotlin/Unit;
    return-object v0
""")
    for fn in ('onFilterIntensityChange$lambda$181','onSelectedFilterNameChange$lambda$179',
               'onClearFilterLook$lambda$236','onSelectFilterLook$lambda$235','onAdjustLookIntensityChange$lambda$237'):
        data=method(data,fn,lambda m:start(m,backing+f'\n    invoke-static {{v0}}, {api}->begin({editor})V'))
    done='    sget-object v0, Lkotlin/Unit;->INSTANCE:Lkotlin/Unit;'
    data=method(data,'onClearFilterLook$lambda$236',lambda m:single(m,done,
        backing+f'\n    invoke-static {{v0}}, {api}->forgetLook({editor})V\n'+done))
    for fn in ('onSelectFilterLook$lambda$235','onAdjustLookIntensityChange$lambda$237'):
        data=method(data,fn,lambda m:single(re.sub(r'\.locals [12]\n','.locals 3\n',m),done,backing+f"""
    invoke-virtual {{v0}}, {state}->getActiveAdjustLookId(){s}
    move-result-object v1
    invoke-virtual {{v0}}, {state}->getActiveAdjustLookIntensity()F
    move-result v2
    invoke-static {{v0,v1,v2}}, {api}->recordLook({editor}{s}F)V
"""+done))
    file.write_text(data+f"""
.method public final astraFilterTarget(){tc}
    .locals 1
{backing}
    invoke-virtual {{v0}}, {state}->getSelectedClip(){tc}
    move-result-object v0
    return-object v0
.end method
""")
    file=ui/'EditorToolSettingsViewsKt.smali'
    data=single(file.read_text(),'const-string v136, "Filter Layer"','const-string v136, "+ Add as layer"')
    # A filter with no owner will create a new row. The original label
    # incorrectly used whichever main or PIP clip was under the playhead.
    data=single(data,f'{holder}->getActiveAdjustTargetClip(){tc}',f'{holder}->astraFilterTarget(){tc}')
    data=single(data,'const-string v11, "Master Filter"','const-string v11, "New filter layer"')
    file.write_text(data)

    # Never replace the main clip's explicit Default with the last UI selection.
    file=ui/'EditorScreenKt.smali'
    data=file.read_text()
    a=data.index('    :goto_f1\n',data.index('    :cond_142\n'))
    b=data.index('    move/from16 v172, v0',a)
    assert data[a:b].count('->getSelectedFilterName(')==1
    data=data[:a]+f"""    :goto_f1
    invoke-virtual/range {{v17 .. v17}}, {tc}->getAppliedFilter(){s}
    move-result-object v171
    invoke-virtual/range {{v17 .. v17}}, {tc}->getFilterIntensity()F
    move-result v0
"""+data[b:]
    file.write_text(data)

    # LayerExportSpec fields 28/29 are optional in the original adjustment
    # constructor. Pass the actual saved values and clear the two default bits.
    a=data.index('    const-string v144, "adjustment"')
    b=data.index('    invoke-direct/range {v143 .. v198}',a)
    part=single(data[a:b],'const/16 v196, -0x3c','const v196, -0x1800003c')
    for n,get,typ,suffix in [(171,'AppliedFilter',s,'-object'),(172,'FilterIntensity','F','')]:
        part=single(part,f'    const/16 v{n}, 0x0',f"""    invoke-virtual {{v7}}, {tc}->get{get}(){typ}
    move-result{suffix} v{n}""")
    file.write_text(data[:a]+part+data[b:])

    # Replace the old selected-main-only tint. The plane modifier now tints
    # main and PIP alike, whether or not the selected row represents media.
    for name,before,after in [('EditorCanvasViewKt','    :goto_4\n','    :goto_5\n'),
                             ('FullscreenPreviewOverlayKt','    :goto_0\n','    :goto_1\n')]:
        path=ui/(name+'.smali')
        data=path.read_text()
        i=data.index('->getSelectedFilterName()')
        a=data.index(before,i)+len(before)
        b=data.index(after,a)
        assert '->getFilterIntensity()' in data[a:b]
        data=data[:a]+'    const-string v2, "None"\n'+data[a:]
        path.write_text(data)

    xp='Lcom/example/utils/Media3VideoExporter'
    canvas='Landroid/graphics/Canvas;'
    stack='Lcom/example/astra/FilterStack'
    painter=stack+'$Painter;'
    util=root/'smali_classes6/com/example/utils'
    # The JSON writer snapshots the three lists before serialization. Keep
    # unconfirmed picker changes out of both the lists and legacy UI fields.
    path=util/'ProjectPersistenceManager.smali'
    def protect(m):
        rows='Ljava/util/List;'
        for getter,reg in [('Main',7),('Overlay',8),('Adjustment',12)]:
            read=f'    invoke-virtual {{v1}}, {state}->get{getter}Clips(){rows}\n\n    move-result-object v{reg}'
            m=single(m,read,read+f"""
    invoke-static {{v1,v{reg}}}, {api}->committed({editor}{rows}){rows}
    move-result-object v{reg}""")
        for getter,func,kind in [('SelectedFilterName','savedName',s),('FilterIntensity','savedMix','F')]:
            m=single(m,f'invoke-virtual/range {{p1 .. p1}}, {state}->get{getter}(){kind}',
                     f'invoke-static/range {{p1 .. p1}}, {api}->{func}({editor}){kind}')
        return m
    path.write_text(method(path.read_text(),'buildProjectJsonString',protect))

    for kind,iface in [('LayerExportSpec','Source'),('ExportConfig','Config')]:
        path=util/('Media3VideoExporter$'+kind+'.smali')
        path.write_text(implement(path.read_text(),stack+'$'+iface+';'))

    path=ui/'AstraPlaneDraw.smali'
    data=path.read_text()
    done='    invoke-interface {p1}, Landroidx/compose/ui/graphics/drawscope/ContentDrawScope;->drawContent()V'
    path.write_text(single(data,done,done+f"""
    sget-object v2, {xp};->INSTANCE:{xp};
    invoke-virtual {{v1,v2,v0,v3,v4}}, Lcom/example/astra/PlaneRender;->afterPreview({painter}{canvas}FF)V"""))

    path=util/'Media3VideoExporter.smali'
    data=implement(path.read_text(),painter)
    draw='    invoke-virtual/range {v1 .. v28}, '+xp+';->drawLayerBitmapToCanvas('
    p=data.index(draw,data.index('.method public final renderMultiLayerFrameBitmap('))
    q=data.index('\n',p)
    assert '->astraBegin(' in data[p-380:p]
    data=data[:p]+f"""    invoke-static/range {{v66 .. v68}}, {stack};->prepare({stack}$Config;F{stack}$Source;)V
"""+data[p:q]+f"""
    invoke-static {{}}, {stack};->clear()V"""+data[q:]
    def bitmap(m):
        draw='    invoke-virtual {v15, v7, v8, v9}, '+canvas+'->drawBitmap('
        m=single(m,draw,f'    invoke-static {{v15}}, {stack};->beforeBitmap({canvas})V\n'+draw)
        call='    invoke-direct/range {v0 .. v6}, '+xp+';->drawLayerFilterAndEffectOverlays('
        return single(m,call,f"""    invoke-static {{v0,v1,v2,v3}}, {stack};->afterBitmap({painter}{canvas}FF)Z
    move-result v7
    if-eqz v7, :standard_tint
    const-string v4, "None"
    :standard_tint
"""+call)
    data=method(data,'drawLayerBitmapToCanvas',bitmap)
    path.write_text(data+f"""
.method public final astraTint({canvas}FF{s}F)V
    .locals 7
    move-object v0,p0
    move-object v1,p1
    move v2,p2
    move v3,p3
    move-object v4,p4
    move v5,p5
    const-string v6,"None"
    invoke-direct/range {{v0 .. v6}}, {xp};->drawLayerFilterAndEffectOverlays({canvas}FF{s}F{s})V
    return-void
.end method
""")
