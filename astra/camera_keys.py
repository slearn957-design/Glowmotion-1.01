"""Wire manual camera keys into the pinned editor without replacing its 3D rig."""
def install(ui, utils, change, add):
    state = 'Lcom/example/ui/screens/VideoEditorState;'
    custom = 'Lcom/example/ui/screens/CustomKeyframe;'
    camera = 'Lcom/example/astra/CameraKeys;'
    editor = 'Lcom/example/astra/CameraKeys$Editor;'
    point = 'Lcom/example/astra/CameraKeys$Point;'
    video = ui/'VideoEditorState.smali'
    config = 'Lcom/example/utils/Media3VideoExporter$ExportConfig;'
    track = ui/'TimelineTrackViewsKt.smali'
    canvas = ui/'EditorCanvasViewKt.smali'
    holder = ui/'EditorStateHolder.smali'
    drag = ui/'EditorCanvasViewKt$EditorCanvasView$2$3$10$1.smali'
    for path,api in [(video,editor),(ui/'CustomKeyframe.smali',point),
                     (utils/'Media3VideoExporter$KeyframePoint.smali',point)]:
        change(path, '# annotations', '.implements '+api+'\n\n# annotations')

    # Build a real CustomKeyframe so existing history, project I/O and export
    # see the same data and never mistake it for a particular media clip.
    add(video,f"""
.method public final astraCameraKey(FFFFF){point}
    .locals 15
    new-instance v0, {custom}
    move/from16 v1, p1
    const-string v2, "camera"
    move/from16 v3, p2
    move/from16 v4, p3
    move/from16 v5, p4
    move/from16 v6, p5
    const/high16 v7, 0x3f800000
    const/high16 v8, 0x3f800000
    const/4 v9, 0x0
    const/4 v10, 0x1
    const/4 v11, 0x0
    const/4 v12, 0x0
    const/4 v13, 0x0
    const/4 v14, 0x0
    invoke-direct/range {{v0 .. v14}}, {custom}-><init>(FLjava/lang/String;FFFFFFLjava/lang/String;ZZZZZ)V
    return-object v0
.end method
""")

    anchor = f'    .line 5132\n    invoke-virtual {{v0}}, {state}->getActiveTargetClip()Lcom/example/ui/screens/TimelineClip;'
    change(video,anchor,f"""    invoke-static {{v0,v1}}, {camera}->toggle({editor}Ljava/lang/String;)Z
    move-result v2
    if-eqz v2, :astraOtherTrack
    return-void
    :astraOtherTrack
{anchor}""")

    # Both quick-key state and previous/next navigation target the camera,
    # independently of the last selected Main or PIP clip.
    for line,typ,query in [(4794,'p1',f'{{p0,p3}}, {camera}->has({editor}F)Z'),
                           (5042,'p2',f'{{p1}}, {camera}->belongs({point})Z')]:
        arg = '.param p3, "effectiveClipId"    # Ljava/lang/String;' if line==5042 else '.param p4, "threshold"    # F'
        anchor=f'    {arg}\n\n    .line {line}\n'
        change(video,anchor,anchor+f"""    invoke-static {{{typ}}}, {camera}->camera(Ljava/lang/String;)Z
    move-result v0
    if-eqz v0, :astraOtherTrack
    invoke-static {query}
    move-result v0
    return v0
    :astraOtherTrack
""")
    anchor='    const-string v3, "Delete Null Camera Layer"'
    change(video,anchor,f"""    invoke-static {{v0}}, {camera}->remove({editor})Z
    move-result v3
    if-eqz v3, :astraDeleteLayer
    return-void
    :astraDeleteLayer
{anchor}""")
    for reg,following in [('v10',4198),('v9',None),('v1',5900)]:
        anchor=f'    invoke-virtual {{v0, {reg}}}, {state}->setHasNullLayer(Z)V'
        tail='' if following is None else f'\n\n    .line {following}'
        change(video,anchor+tail,anchor+f'\n    invoke-static {{v0}}, {camera}->clear({editor})V'+tail)

    for field,fn in [('PanX','panX'),('PanY','panY'),('Zoom','zoom'),('Rotation','rotation')]:
        for path,receiver,arg in [(holder,'v0','p1')]+([(drag,'p0','v0')] if field.startswith('Pan') else []):
            change(path,f'invoke-virtual {{{receiver}}}, {state}->getNullCamera{field}()F',
                   f'invoke-static {{{receiver}}}, {camera}->{fn}({editor})F')
            change(path,f'invoke-virtual {{{receiver}, {arg}}}, {state}->setNullCamera{field}(F)V',
                   f'invoke-static {{{receiver}, {arg}}}, {camera}->set{field}({editor}F)V')
        if field in ('Zoom','Rotation'):
            for path,reg in [(canvas,'p0')]+([(track,'p5')] if field=='Zoom' else []):
                change(path,f'invoke-virtual/range {{{reg} .. {reg}}}, {state}->getNullCamera{field}()F',
                       f'invoke-static/range {{{reg} .. {reg}}}, {camera}->{fn}({editor})F')

    for path,cls,getter in [(video,state,'getCustomKeyframesList'),
                            (utils/'Media3VideoExporter.smali',config,'getKeyframes')]:
        anchor = f'''    move-result v4
    invoke-virtual {{p0}}, {cls}->getHasNullLayer()Z
    move-result v5
    invoke-static/range {{v0 .. v5}}, Lcom/example/astra/Rig;->project'''
        change(path,anchor,f'''    move-result v4
    invoke-virtual {{p0}}, {cls}->{getter}()Ljava/util/List;
    move-result-object v5
    invoke-static {{v5,v1,v3,v4}}, {camera}->value(Ljava/util/List;FIF)F
    move-result v4
''' + anchor.split('\n',1)[1],8)

    # Draw markers in the existing Box after its label, using its own density
    # and timeline width. No extra track height or scrolling container.
    markers='Lcom/example/astra/CameraMarkers;'
    fn0='Lkotlin/jvm/functions/Function0;'
    fn1='Lkotlin/jvm/functions/Function1;'
    composer='Landroidx/compose/runtime/Composer;'
    row='Lcom/example/ui/screens/TimelineTrackViewsKt;'
    params=f'{editor}{fn0}F{composer}'
    anchor='    .line 6854\n    nop\n\n    .line 3301'
    change(track,anchor,f"""    move-object/from16 v76, p5
    move-object/from16 v77, p6
    move/from16 v78, p0
    move-object/from16 v79, v64
    invoke-static/range {{v76 .. v79}}, {row}->astraCameraKeys({params})V
{anchor}""")
    add(track,f"""
.method private static astraCameraKeys({params})V
    .locals 6
    new-instance v0, {markers}
    invoke-direct {{v0,p0,p1,p2}}, {markers}-><init>({editor}{fn0}F)V
    const/4 v1, 0
    invoke-virtual {{v0}}, {markers}->updater(){fn1}
    move-result-object v2
    move-object v3, p3
    const/4 v4, 0
    const/4 v5, 2
    invoke-static/range {{v0 .. v5}}, Landroidx/compose/ui/viewinterop/AndroidView_androidKt;->AndroidView({fn1}Landroidx/compose/ui/Modifier;{fn1}{composer}II)V
    return-void
.end method
""")
