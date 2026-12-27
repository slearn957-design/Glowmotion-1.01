"""Connect the Java changes to the original .29 screens, with checked edit sites."""
import re, sys
from pathlib import Path
root=Path(sys.argv[1])
app=root/'smali/com/example'
theme=root/'smali_classes3/com/example/ui/theme'
ui=root/'smali_classes4/com/example/ui/screens'
thumb=root/'smali_classes5/com/example/util'
utils=root/'smali_classes6/com/example/utils'
state='Lcom/example/ui/screens/VideoEditorState;'
preview='Lcom/example/astra/PreviewRuntime;'
manager='Lcom/example/utils/ProjectPersistenceManager;'
project='Lcom/example/astra/ProjectFiles;'
def change(path,a,b,count=1):
    s=path.read_text()
    if s.count(a)!=count: raise ValueError((path.name, str(a)[:100], s.count(a), count))
    path.write_text(s.replace(a,b))
def replace_body(path, signature, body):
    s=path.read_text()
    start=s.index('\n',s.index('.method '+signature))
    end=s.index('.end method',start)
    path.write_text(s[:start]+'\n'+body.strip('\n')+'\n'+s[end:])
def add(path,body):
    with path.open('a') as out: out.write('\n'+body.strip()+'\n')

main=app/'MainActivity.smali'
change(app/'BuildConfig.smali','com.aistudio.glowmation.vzedrf','com.aistudio.glowmation.astra7')
change(app/'BuildConfig.smali','VERSION_CODE:I = 0x1d','VERSION_CODE:I = 0x28')
change(app/'BuildConfig.smali','1.0.29','1.0.40')
change(app/'GlowmotionApplication$Companion.smali','1.0.29 (29) [debug]','1.0.40 (40) [Astra 1.4]')
supercall='invoke-super {p0, p1}, Landroidx/activity/ComponentActivity;->onCreate(Landroid/os/Bundle;)V'
change(main,supercall,supercall+'\n    invoke-static {p0}, '+preview+'->init(Landroid/content/Context;)V')
add(main,"""
.method protected onActivityResult(IILandroid/content/Intent;)V
    .locals 1
    invoke-static {p0, p1, p2, p3}, Lcom/example/astra/AstraTools;->result(Landroid/app/Activity;IILandroid/content/Intent;)Z
    move-result v0
    if-nez v0, :handled
    invoke-super {p0, p1, p2, p3}, Landroidx/activity/ComponentActivity;->onActivityResult(IILandroid/content/Intent;)V
    :handled
    return-void
.end method
""")
# Compose's standard AndroidView factory uses its default modifier and update arguments.
home=ui/'HomeScreenKt.smali'
hero='invoke-static {v1, v5, v0}, Lcom/example/ui/screens/HomeScreenKt;->HeroCard(Lkotlin/jvm/functions/Function0;Landroidx/compose/runtime/Composer;I)V'
change(home,hero,hero+'\n    invoke-static {v5}, Lcom/example/ui/screens/HomeScreenKt;->astraTools(Landroidx/compose/runtime/Composer;)V')
add(home,"""
.method private static astraTools(Landroidx/compose/runtime/Composer;)V
    .locals 6
    new-instance v0, Lcom/example/astra/AstraTools;
    invoke-direct {v0}, Lcom/example/astra/AstraTools;-><init>()V
    const/4 v1, 0x0
    const/4 v2, 0x0
    move-object v3, p0
    const/4 v4, 0x0
    const/4 v5, 0x6
    invoke-static/range {v0 .. v5}, Landroidx/compose/ui/viewinterop/AndroidView_androidKt;->AndroidView(Lkotlin/jvm/functions/Function1;Landroidx/compose/ui/Modifier;Lkotlin/jvm/functions/Function1;Landroidx/compose/runtime/Composer;II)V
    return-void
.end method
""")
# A neutral graphite workspace and warm selection colour. No tool IDs or actions change.
palette={'0b0d12':'101113','141721':'1b1d20','1e2330':'282b2f','2b3245':'393d42',
         '181524':'202226','0f1017':'17191c','f59e0b':'ffb749','fbbf24':'ffca75',
         '94a3b8':'acb3bc','0f0f0f':'121315','1e1e1e':'232528','161616':'1b1c1f',
         '181a20':'202226','1e202e':'25272b','13151c':'181a1d','161922':'1a1c1f'}
for path in [*theme.glob('*.smali'),*[ui/(n+'Kt.smali') for n in (
    'EditorBottomBar','EditorTopBar','EditorScreen','EditorTimelineSequencer','TimelineTrackViews',
    'HomeScreen','EditorToolSettingsViews','MainAppScreen','ExportStudioView','AdjustmentPanelView')]]:
    old=txt=path.read_text()
    for src,dst in palette.items():
        txt=txt.replace('0xff'+src+'L','0xff'+dst+'L')
    if old!=txt: path.write_text(txt)
change(theme/'AppThemeState.smali','.line 57\n    const/4 v0, 0x1','.line 57\n    const/4 v0, 0x0')
change(home,'Start editing with dynamic AI tools and templates to craft unique animations.',
       'Start with a photo or video. Add layers, sound and keyframes.')
change(ui/'MainAppScreenKt.smali','"Glowmation"','"Glowmotion"')
change(ui/'EditorTopBarKt.smali','"Editing Core"','"Editor"')
# One preview policy for main, overlay and fullscreen. Keep decoder error fallback intact.
limits=utils/'PreviewResolutionHelper.smali'
replace_body(limits,'public final computePhotoPreviewMaxDim(IIZ)I',"""
    .locals 1
    invoke-static {p3}, Lcom/example/astra/PreviewRuntime;->photoSide(Z)I
    move-result v0
    return v0
""")
replace_body(limits,'public final computeVideoPreviewMaxSize(IIZ)Lkotlin/Pair;',"""
    .locals 1
    invoke-static {p3}, Lcom/example/astra/PreviewRuntime;->limits(Z)Lkotlin/Pair;
    move-result-object v0
    return-object v0
""")
change(utils/'PreviewResolutionHelper$getOrCreatePreviewProxy$2.smali','-crf 21 -g 15 -keyint_min 15','-crf 18 -g 10 -keyint_min 10',2)
# Invalidate old lower-resolution proxies when switching modes between projects.
marker='.method public final getPreviewProfile(Landroid/content/Context;)Lcom/example/utils/PreviewResolutionHelper$PreviewProfile;'
p=limits.read_text()
i=p.index('\n',p.index('    .locals ',p.index(marker)))
limits.write_text(p[:i]+'''
    invoke-static {}, Lcom/example/utils/PreviewResolutionHelper;->astraCheckMode()V
'''+p[i:])
add(limits,"""
.method private static declared-synchronized astraCheckMode()V
    .locals 2
    invoke-static {}, Lcom/example/astra/PreviewRuntime;->mode()I
    move-result v0
    sget v1, Lcom/example/utils/PreviewResolutionHelper;->astraLastMode:I
    if-eq v0, v1, :unchanged
    sput v0, Lcom/example/utils/PreviewResolutionHelper;->astraLastMode:I
    sget-object v0, Lcom/example/utils/PreviewResolutionHelper;->resolvedProxyMap:Ljava/util/concurrent/ConcurrentHashMap;
    invoke-virtual {v0}, Ljava/util/concurrent/ConcurrentHashMap;->clear()V
    :unchanged
    return-void
.end method
""")
change(limits,'# static fields','# static fields\n.field private static volatile astraLastMode:I = -0x1')
n_heights=n_steps=0
for path in [*ui.glob('EditorCanvasViewKt$*.smali'),*ui.glob('FullscreenPreviewOverlayKt$*.smali')]:
    s=path.read_text()
    if '->getFrameThumbnail(' in s:
        r=re.findall(r'const/16 (v\d+), 0x438\b',s)
        assert len(r)==1, path
        change(path,'const/16 '+r[0]+', 0x438','invoke-static {}, '+preview+'->frameHeight()I\n    move-result '+r[0])
        n_heights+=1
    if '0x101d0' in s:
        r=re.search(r'const-wide/32 (v\d+), 0x101d0',s)
        assert r and 'p0, "$state"' in s,path
        v=r.group(1)
        change(path,r.group(0),f'''invoke-virtual {{p0}}, {state}->isPlaying()Z
    move-result {v}
    invoke-static {{{v}}}, {preview}->stepUs(Z)J
    move-result-wide {v}''')
        n_steps+=1
assert (n_heights,n_steps)==(7,3),(n_heights,n_steps)
change(ui/'FullscreenPreviewOverlayKt.smali','const-wide/32 v26, 0x101d0',
    'invoke-static/range {p17 .. p17}, '+preview+'->stepUs(Z)J\n    move-result-wide v26')
# Keep the existing Kotlin coroutine and IO dispatcher. Avoid allocating a full 4K
# frame first on recent Android, and bound the cache by bytes instead of 300 images.
helper=thumb/'VideoThumbnailHelper.smali'
change(helper,'''new-instance v0, Landroid/util/LruCache;

    const/16 v1, 0x12c

    invoke-direct {v0, v1}, Landroid/util/LruCache;-><init>(I)V''',
    'invoke-static {}, '+preview+'->cache()Landroid/util/LruCache;\n    move-result-object v0')
batch='Lcom/example/util/VideoThumbnailHelper$getFrameThumbnailsBatch$2;'
replace_body(thumb/'VideoThumbnailHelper$getFrameThumbnailsBatch$2.smali','public final invokeSuspend(Ljava/lang/Object;)Ljava/lang/Object;',f'''
    .locals 6
    invoke-static {{p1}}, Lkotlin/ResultKt;->throwOnFailure(Ljava/lang/Object;)V
    iget-object v0, p0, {batch}->$context:Landroid/content/Context;
    iget-object v1, p0, {batch}->$uri:Landroid/net/Uri;
    iget-object v2, p0, {batch}->$timeUsList:Ljava/util/List;
    iget v3, p0, {batch}->$targetHeight:I
    iget-wide v4, p0, {batch}->$bucketUs:J
    invoke-static/range {{v0 .. v5}}, Lcom/example/astra/FrameLoader;->batch(Landroid/content/Context;Landroid/net/Uri;Ljava/util/List;IJ)Ljava/util/Map;
    move-result-object v0
    return-object v0
''')
# Ignore scroll echoes after a programmatic seek, zoom, or layout. An actual
# drag/fling still owns the timeline and the pre-existing overlay drag stays intact.
collector=ui/'EditorTimelineSequencerKt$EditorTimelineSequencer$2$1$2.smali'
target='invoke-virtual {v1}, '+state+'->isPlaying()Z'
change(collector,target,f'''invoke-virtual {{v1}}, {state}->getTimelineScrollState()Landroidx/compose/foundation/ScrollState;
    move-result-object v2
    invoke-virtual {{v2}}, Landroidx/compose/foundation/ScrollState;->isScrollInProgress()Z
    move-result v2
    if-eqz v2, :cond_13
    {target}''')
leader=ui/'EditorTimelineSequencerKt$EditorTimelineSequencer$1$1$2.smali'
change(leader,'const/4 v8, 0x4\n\n    if-le v6, v8, :cond_5','const/4 v8, 0x0\n\n    if-le v6, v8, :cond_5')
seq=ui/'EditorTimelineSequencerKt.smali'
for register in ('v1','v13'):
    old=f'invoke-virtual {{{register}}}, {state}->getTimelineZoomScale()F\n\n    move-result v5'
    change(seq,old,f'invoke-static {{{register}}}, Lcom/example/ui/screens/EditorTimelineSequencerKt;->astraZoom({state})F\n\n    move-result v5')
add(seq,f'''
.method private static astraZoom({state})F
    .locals 2
    invoke-virtual {{p0}}, {state}->getTimelineZoomScale()F
    move-result v0
    invoke-virtual {{p0}}, {state}->getTotalProjectDuration()F
    move-result v1
    invoke-static {{v0, v1}}, {preview}->zoom(FF)F
    move-result v0
    return v0
.end method
''')
for path in [ui/'EditorScreenKt$EditorScreen$21$1$2.smali',ui/'EditorScreenKt.smali']:
    change(path,'SeekParameters;->CLOSEST_SYNC:', 'SeekParameters;->EXACT:')
# Media imports are already dispatched to IO by the app. Use independent project-local files.
i='Lcom/example/utils/ProjectPersistenceManager$importMediaToProjectStorage$2;'
replace_body(utils/'ProjectPersistenceManager$importMediaToProjectStorage$2.smali','public final invokeSuspend(Ljava/lang/Object;)Ljava/lang/Object;',f'''
    .locals 4
    invoke-static {{p1}}, Lkotlin/ResultKt;->throwOnFailure(Ljava/lang/Object;)V
    iget-object v0, p0, {i}->$context:Landroid/content/Context;
    iget-object v1, p0, {i}->$projectId:Ljava/lang/String;
    iget-object v2, p0, {i}->$sourceUri:Landroid/net/Uri;
    iget-object v3, p0, {i}->$displayName:Ljava/lang/String;
    invoke-static {{v0,v1,v2,v3}}, Lcom/example/astra/MediaImport;->copy(Landroid/content/Context;Ljava/lang/String;Landroid/net/Uri;Ljava/lang/String;)Landroid/net/Uri;
    move-result-object v0
    return-object v0
''')
persistence=utils/'ProjectPersistenceManager.smali'
replace_body(persistence,'public final writeProjectJsonString(Landroid/content/Context;Ljava/lang/String;Ljava/lang/String;)Z',f'''
    .locals 1
    invoke-direct {{p0, p1, p2}}, {manager}->projectJsonFile(Landroid/content/Context;Ljava/lang/String;)Ljava/io/File;
    move-result-object v0
    invoke-static {{v0,p3}}, {project}->save(Ljava/io/File;Ljava/lang/String;)Z
    move-result v0
    return v0
''')
print('Integrated original editor, fullscreen, 7 preview surfaces, timeline, storage and home tools.')

# A 36dp minimum used to paint short clips over the next cut. Leave the separate
# touch handles intact while sizing the body by its real duration.
track=ui/'TimelineTrackViewsKt.smali'
lines=track.read_text().splitlines(True)
sites=0
for n,line in enumerate(lines):
    if line.rstrip().endswith(', 0x24') and '"clipWidth' in ''.join(lines[n:n+48]):
        lines[n]=line.replace('0x24','0x2')
        sites+=1
assert sites==5,sites
track.write_text(''.join(lines))
# The filmstrip samples source time, while its on-screen rectangle uses project time.
clip='Lcom/example/ui/screens/TimelineClip;'
for reg,dest in (('v96','v139'),('v97','v140')):
    old=f'invoke-virtual/range {{{reg} .. {reg}}}, {clip}->getDurationSecs()F\n\n    move-result {dest}'
    change(track,old,f'invoke-static/range {{{reg} .. {reg}}}, Lcom/example/ui/screens/TimelineTrackViewsKt;->astraSourceDuration({clip})F\n\n    move-result {dest}')
add(track,f'''
.method private static astraSourceDuration({clip})F
    .locals 2
    invoke-virtual {{p0}}, {clip}->getDurationSecs()F
    move-result v0
    invoke-virtual {{p0}}, {clip}->getSpeedMultiplier()F
    move-result v1
    invoke-static {{v0, v1}}, Lcom/example/astra/PreviewPolicy;->sourceDuration(FF)F
    move-result v0
    return v0
.end method
''')

# Retain the same list, event targets and scroll state. Increase icon and label sizes.
bottom=ui/'EditorBottomBarKt.smali'
button,=[p for p in ui.glob('EditorBottomBarKt$*.smali') if 'bottom_tool_' in p.read_text()]
change(bottom,'const/16 v7, 0x32','const/16 v7, 0x38')
change(bottom,'invoke-virtual/range {v19 .. v19}, Lcom/example/ui/theme/AppThemeState;->getActiveGlowColor-0d7_KjU()J\n\n    move-result-wide v14','move-wide/from16 v14, v29')
change(bottom,'const-wide v3, 0xff282b2fL','const-wide v3, 0xff101113L')
change(bottom,'const-wide v3, 0xfff1f5f9L','const-wide v3, 0xfff8fafcL')
for before,after in [('v11, 0x2c','v11, 0x32'),('v2, 0x10','v2, 0x14'),('v6, 0xc','v6, 0x9'),('v1, 0x8','v1, 0xa')]:
    change(button,'const/16 '+before+'\n','const/16 '+after+'\n')
change(button,'->getBold()Landroidx/compose/ui/text/font/FontWeight;', '->getMedium()Landroidx/compose/ui/text/font/FontWeight;')
change(home,'const v21, 0x3e75c28f    # 0.24f','const v21, 0x3dcccccd    # 0.1f')
change(home,'const/16 v3, 0x12\n','const/16 v3, 0xc\n')
change(home,'const/16 v1, 0x26\n','const/16 v1, 0x2a\n')
change(home,'const/16 v0, 0x13\n','const/16 v0, 0x9\n',2)
for one,two,registers in [('v1','v2','v1, v2, v5, v3, v5'),('v1','v6','v1, v6, v5, v7, v5'),('v0','v1','v0, v1, v3, v2, v3')]:
    change(persistence,'invoke-static {'+registers+'}, Lkotlin/io/FilesKt;->writeText$default(Ljava/io/File;Ljava/lang/String;Ljava/nio/charset/Charset;ILjava/lang/Object;)V',
           'invoke-static {'+one+', '+two+'}, '+project+'->writeOrThrow(Ljava/io/File;Ljava/lang/String;)V')

# Astra 1.4. Cancel restores just the target clip's cutout properties, including
# the prior mask, even when the user changed tracks during a background bake.
video=ui/'VideoEditorState.smali'
obj='Ljava/lang/Object;'
studio='Lcom/example/astra/Studio;'
def splice(path,start,end,body):
    s=path.read_text()
    assert s.count(start)==1,(path,start,s.count(start))
    i=s.index(start)
    j=s.index(end,i+len(start))
    path.write_text(s[:i]+body+s[j:])

change(video,'# instance fields','# instance fields\n.field private astraBefore:'+clip)
key='.local v1, "prevCutoutEnabled":Z'
change(video,key,key+f"""
    iget-object v2, v0, {state}->toolSessionSnapshot:Lcom/example/ui/screens/EditorHistoryState;
    iget-object v13, v0, {state}->toolSessionName:Ljava/lang/String;
    invoke-static {{v4,v2,v13}}, {studio}->beforeCutout({obj}{obj}Ljava/lang/String;){obj}
    move-result-object v2
    check-cast v2, {clip}
    iput-object v2, v0, {state}->astraBefore:{clip}""")
key=':cond_2\n    if-eqz p2, :cond_3\n\n    .line '
s=video.read_text()
idx=s.index('    if-eqz p2, :cond_3',s.index('.method public final cancelCutoutBake(ZZ)V'))
video.write_text(s[:idx]+f'''    if-eqz v0, :astraDone
    iget-object v2, p0, {state}->astraBefore:{clip}
    if-eqz v2, :astraDone
    invoke-virtual {{v2}}, {clip}->getId()Ljava/lang/String;
    move-result-object v3
    invoke-virtual {{v0, v3}}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
    move-result v3
    if-eqz v3, :astraDone
    invoke-virtual {{v2}}, {clip}->getAiCutoutEnabled()Z
    move-result v3
    invoke-direct {{p0, v0, v3}}, {state}->restoreClipCutoutEnabledFlag(Ljava/lang/String;Z)V
    invoke-virtual {{p0}}, {state}->getCutoutBakeVersion()I
    move-result v3
    add-int/lit8 v3, v3, 0x1
    invoke-virtual {{p0, v3}}, {state}->setCutoutBakeVersion(I)V
    const/4 v3, 0
    iput-object v3, p0, {state}->astraBefore:{clip}
    invoke-virtual {{p0,v3}}, {state}->setCutoutPreviewMaskBitmap(Landroid/graphics/Bitmap;)V
    :astraDone
''' + s[idx:])
for source,target in [('v11','v11'),('v10','v10')]:
    key='    move-result-object '+source+'\n\n    '+('move-object v10, v11\n\n    .line 9630' if source=='v11' else 'goto :goto_2\n\n    :cond_2\n    move-object/from16 v10, v90')
    change(video,key,key.replace('\n\n','\n    invoke-direct {v0, '+target+'}, '+state+'->astraRestore('+clip+')V\n\n',1))
key='.line 2126\n    move/from16 v2, p2'
change(video,key,key+f'\n    const/4 v3, 0\n    invoke-direct {{v0,v3}}, {state}->astraRestore({clip})V')
def restore(target):
    code=''
    for prop,typ in [('Feather','F'),('ObjectAdjust','F'),('AnchorX','F'),('AnchorY','F'),('ActionMode','Ljava/lang/String;'),('TargetMode','Ljava/lang/String;'),('Engine','Ljava/lang/String;'),('CustomPoints','Ljava/util/List;')]:
        code+=f'''
    invoke-virtual {{v0}}, {clip}->getAiCutout{prop}(){typ}
    move-result{'-object' if typ!='F' else ''} v1
    invoke-virtual {{{'p0' if target==state else 'p1'},v1}}, {target}->setAiCutout{prop}({typ})V'''
    return code
add(video,f"""
.method private final astraRestore({clip})V
    .locals 3
    iget-object v0, p0, {state}->astraBefore:{clip}
    if-eqz v0, :done
    if-eqz p1, :selected
    invoke-virtual {{p1}}, {clip}->getId()Ljava/lang/String;
    move-result-object v1
    invoke-virtual {{v0}}, {clip}->getId()Ljava/lang/String;
    move-result-object v2
    invoke-virtual {{v1,v2}}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
    move-result v1
    if-eqz v1, :done
    {restore(clip)}
    return-void
    :selected
    {restore(state)}
    :done
    return-void
.end method
""")

# Detail uses the original stream first. Preserve forced recovery on codec errors.
proxy=ui/'EditorScreenKt$EditorScreen$schedulePreviewProxyIfNeeded$1.smali'
key='move-result v3\n\n    if-eqz v3, :cond_2\n\n    move v3, v2'
change(proxy,key,key.replace('    move v3, v2',f'''    invoke-static {{}}, {preview}->mode()I
    move-result v3
    if-eqz v3, :cond_2
    move v3, v2'''))
screen=ui/'EditorScreenKt.smali'
key='invoke-virtual {v5, v6, v7}, Landroidx/media3/exoplayer/trackselection/DefaultTrackSelector$Parameters$Builder;->setMaxVideoSize'
if key not in screen.read_text():
    key=next(line.strip() for line in screen.read_text().splitlines() if '->setMaxVideoSize(II)' in line)
change(screen,key,f'''invoke-static {{}}, {preview}->mode()I
    move-result v7
    if-nez v7, :astraCapped
    const v6, 0x7fffffff
    :astraCapped
    move v7, v6
    {key}''')

# Drag in the measured viewport, then use the existing inverse layer transform.
gesture,=[x for x in ui.glob('EditorCanvasViewKt$*.smali') if '->setTrackTargetX' in x.read_text()]
change(gesture,'add-float v4, v4, v22\n\n    move/from16 v22, v5','move v4, v14\n    move v1, v10\n\n    move/from16 v22, v5')
change(gesture,'add-float/2addr v4, v5\n\n    neg-float v5, v2','move v4, v0\n    move v2, v13\n\n    neg-float v5, v2')
live=ui/'VideoEditorState$triggerMotionTracking$1$3$1.smali'
key='invoke-virtual {v4, v3}, '+state+'->setTrackingLossDetected(Z)V'
liveclass='Lcom/example/ui/screens/'+live.stem+';'
change(live,key,key+f'''
    iget v3, v0, {liveclass}->$targetX:F
    invoke-virtual {{v4, v3}}, {state}->setMotionTrackAnchorX(F)V
    iget v3, v0, {liveclass}->$targetY:F
    invoke-virtual {{v4, v3}}, {state}->setMotionTrackAnchorY(F)V''')
canvas=ui/'EditorCanvasViewKt.smali'
key=':goto_5b\n    nop\n\n    .line 3953'
change(canvas,key,f''':goto_5b
    move/from16 v4, v85
    move/from16 v5, v27
    invoke-static {{v1,v4,v5}}, {studio}->aim({obj}FF)[F
    move-result-object v4
    const/4 v5, 0
    aget v2, v4, v5
    const/4 v5, 1
    aget v3, v4, v5

    .line 3953''')


# Render a compact native view bound to the original Compose state delegates.
export=ui/'ExportStudioViewKt.smali'
composer='Landroidx/compose/runtime/Composer;'
holder='Lcom/example/ui/screens/EditorStateHolder;'
def view_body():
    return '''
    const/4 v1, 0x0
    const/4 v2, 0x0
    const/4 v4, 0x0
    const/4 v5, 0x6
    invoke-static/range {v0 .. v5}, Landroidx/compose/ui/viewinterop/AndroidView_androidKt;->AndroidView(Lkotlin/jvm/functions/Function1;Landroidx/compose/ui/Modifier;Lkotlin/jvm/functions/Function1;Landroidx/compose/runtime/Composer;II)V
    return-void
.end method'''
add(export,f'''
.method private static astraMenu({obj*6}{composer})V
    .locals 8
    new-instance v0, {studio}
    move-object v1, p0
    move-object v2, p1
    move-object v3, p2
    move-object v4, p3
    move-object v5, p4
    move-object v6, p5
    invoke-direct/range {{v0 .. v6}}, {studio}-><init>({obj*6})V
    move-object v3, p6
    {view_body()}''')
# The remaining buttons (including pause and resume) keep their existing delegates.
splice(export,'    .line 726\n    move-object/from16 v118, v41','    .line 932\n    .end local v9',f'''
    move-object/from16 v118, v41
    move-object/from16 v41, p67
    move-object/from16 v42, p72
    move-object/from16 v43, p73
    move-object/from16 v44, p65
    move-object/from16 v45, p74
    move-object/from16 v46, p75
    move-object/from16 v47, p89
    invoke-static/range {{v41 .. v47}}, Lcom/example/ui/screens/ExportStudioViewKt;->astraMenu({obj*6}{composer})V
    const-string v2, "CC(remember):ExportStudioView.kt#9igjgp"
    move-object/from16 v3, p89
    move-object/from16 v5, p65
    move-object/from16 v40, v113
    const/16 v68, 0x0
    move-object/from16 v71, v13
''')
runexport=ui/'ExportStudioViewKt$ExportStudioView$startOrResumeExport$1.smali'
key=':cond_5\n    iget-object v3, v1, Lcom/example/ui/screens/'+runexport.stem+';->$exportedResult$delegate:'
change(runexport,key,f''':cond_5
    iget-object v3, v1, Lcom/example/ui/screens/{runexport.stem};->$exportFormatType$delegate:Landroidx/compose/runtime/MutableState;
    invoke-static {{v3,v2}}, {studio}->afterExport({obj}{obj})V
    '''+key.split('\n    ')[1])

# Use camera tracks only at projection time. Editing a camera never rewrites media keys.
settings=ui/'EditorToolSettingsViewsKt.smali'
key='    .line 5809\n    move-object/from16 v13, v34'
change(settings,key,key+f'''
    move-object/from16 v14, p0
    invoke-static {{v14, v13}}, Lcom/example/ui/screens/EditorToolSettingsViewsKt;->astraRig({holder}{composer})V''')
add(settings,f'''
.method private static astraRig({holder}{composer})V
    .locals 6
    invoke-static {{p0}}, {holder}->access$getBacking$p({holder}){state}
    move-result-object v1
    new-instance v0, {studio}
    invoke-direct {{v0,v1}}, {studio}-><init>({obj})V
    move-object v3, p1
    {view_body()}''')
change(settings,'Controls global coordinate space for all linked layers simultaneously.','Edit camera depth, jumps and the parent Null at the playhead.')
change(settings,'Master 3D Camera / Null Layer','Camera & Null')
config='Lcom/example/utils/Media3VideoExporter$ExportConfig;'
layer='Lcom/example/utils/Media3VideoExporter$LayerExportSpec;'
engine=utils/'Media3VideoExporter.smali'
rig='Lcom/example/astra/Rig;'
for path,method,scope,reg in [(video,'computeMainTransforms','main','v0'),(video,'computeOverlayTransforms','overlay','v0'),(engine,'evaluateLayerTransformAtTime','layer','v2'),(engine,'evaluateTransformAtTime','single','v1')]:
    txt=path.read_text()
    a=txt.index('.method public final '+method+'(')
    b=txt.index('.end method',a)
    part=txt[a:b]
    cls=state if path==video else config
    owner='Lcom/example/'+('ui/screens/VideoEditorState;' if path==video else 'utils/Media3VideoExporter;')
    if path==video:
        gate=f'invoke-static/range {{p0 .. p1}}, {owner}->astra{scope}Enabled({state}Ljava/lang/String;)Z'
        gate_signature=state+'Ljava/lang/String;'
        clip_arg='move-object v1, p1'
    elif scope=='layer':
        gate=f'move-object/from16 v18, {reg}\n    move-object/from16 v19, p1\n    invoke-static/range {{v18 .. v19}}, {owner}->astra{scope}Enabled({config}{layer})Z'
        gate_signature=config+layer
        clip_arg=f'invoke-virtual {{p1}}, {layer}->getClipId()Ljava/lang/String;\n    move-result-object v1'
    else:
        gate=f'invoke-static {{{reg}}}, {owner}->astra{scope}Enabled({config})Z'
        gate_signature=config
        clip_arg=f'invoke-virtual {{p0}}, {config}->getTargetClipId()Ljava/lang/String;\n    move-result-object v1'
    gate_call=f'invoke-virtual {{{reg}}}, {cls}->getHasNullLayer()Z'
    assert part.count(gate_call)==(4 if path==video else 1),method
    part=part.replace(gate_call,gate)
    add(path,f''' 
.method private static astra{scope}Enabled({gate_signature})Z
    .locals 2
    invoke-virtual {{p0}}, {cls}->getHasNullLayer()Z
    move-result v0
    if-nez v0, :result
    invoke-virtual {{p0}}, {cls}->getProjectId()Ljava/lang/String;
    move-result-object v0
    {clip_arg}
    invoke-static {{v0,v1}}, {rig}->hasPlane(Ljava/lang/String;Ljava/lang/String;)Z
    move-result v0
    :result
    return v0
.end method''')
    for idx,prop in enumerate(['PanX','PanY','Zoom','Rotation']):
        cls=state if path==video else config
        call=f'invoke-virtual {{{reg}}}, {cls}->getNullCamera{prop}()F'
        assert part.count(call)==1
        owner='Lcom/example/'+('ui/screens/VideoEditorState;' if path==video else 'utils/Media3VideoExporter;')
        if path==video:
            site=f'invoke-static/range {{p0 .. p1}}, {owner}->astra{scope}{prop}({state}Ljava/lang/String;)F'
            signature=state+'Ljava/lang/String;'
            args=f'''invoke-virtual {{p0}}, {state}->getCurrentTimeSecs()F
    move-result v1
    move-object v2, p1'''
        else:
            signature=config+'F'+layer
            site=f'''move-object/from16 v18, {reg}
    move/from16 v19, p3
    '''+('move-object/from16 v20, p1' if scope=='layer' else 'const/16 v20, 0')+f'''
    invoke-static/range {{v18 .. v20}}, {owner}->astra{scope}{prop}({signature})F'''
            args='move v1, p1\n    '+(f'invoke-virtual {{p2}}, {layer}->getClipId()Ljava/lang/String;\n    move-result-object v2' if scope=='layer' else f'invoke-virtual {{p0}}, {config}->getTargetClipId()Ljava/lang/String;\n    move-result-object v2')
        part=part.replace(call,site)
        add(path,f'''
.method private static astra{scope}{prop}({signature})F
    .locals 6
    invoke-virtual {{p0}}, {cls}->getProjectId()Ljava/lang/String;
    move-result-object v0
    {args}
    const/4 v3, {idx}
    invoke-virtual {{p0}}, {cls}->getNullCamera{prop}()F
    move-result v4
    invoke-virtual {{p0}}, {cls}->getHasNullLayer()Z
    move-result v5
    invoke-static/range {{v0 .. v5}}, {rig}->project(Ljava/lang/String;FLjava/lang/String;IFZ)F
    move-result v0
    return v0
.end method''')
    path.write_text(txt[:a]+part+path.read_text()[b:])
change(main,supercall,supercall+'\n    invoke-static {p0}, '+studio+'->init(Landroid/app/Activity;)V')


# A snapshot revision invalidates a paused canvas as the camera sliders move.
mi='Landroidx/compose/runtime/MutableIntState;'
change(video,'# instance fields','# instance fields\n.field private astraRevision:'+mi)
add(video,f'''
.method public final astraRefresh()V
    .locals 2
    iget-object v0, p0, {state}->astraRevision:{mi}
    if-eqz v0, :done
    invoke-interface {{v0}}, {mi}->getIntValue()I
    move-result v1
    add-int/lit8 v1, v1, 1
    invoke-interface {{v0,v1}}, {mi}->setIntValue(I)V
    :done
    return-void
.end method
.method private final astraObserve()V
    .locals 1
    iget-object v0, p0, {state}->astraRevision:{mi}
    if-nez v0, :ready
    const/4 v0, 0
    invoke-static {{v0}}, Landroidx/compose/runtime/SnapshotIntStateKt;->mutableIntStateOf(I){mi}
    move-result-object v0
    iput-object v0, p0, {state}->astraRevision:{mi}
    :ready
    invoke-interface {{v0}}, {mi}->getIntValue()I
    return-void
.end method
''')
for scope in ('main','overlay'):
    k=f'.method private static astra{scope}Enabled({state}Ljava/lang/String;)Z\n    .locals 2'
    change(video,k,k+f'\n    invoke-direct {{p0}}, {state}->astraObserve()V')


# Only a paused canvas can put a source still above the live player.
for branch,marker in [('ce','0x6293136d'),('165','-0x13d9ed2c')]:
    old=f'if-nez v0, :cond_{branch}\n\n    const v0, {marker}'
    change(canvas,old,f"""invoke-virtual/range {{p0 .. p0}}, {state}->isPlaying()Z
    move-result v0
    if-nez v0, :cond_{branch}
    const v0, {marker}""")


# Record the actual untransformed pixel box used by the media. During a
# Compose recomposition the metadata cache may already have been evicted,
# while the layer still has its remembered aspect. Never size its handles
# from a second, independently resolved 9:16 fallback.
geo='Lcom/example/astra/CanvasGeometry;'
clip='Lcom/example/ui/screens/TimelineClip;'
owner='Lcom/example/ui/screens/EditorCanvasViewKt;'
change(canvas,'.locals 280\n','.locals 283\n')
for marker,c,w,h in [(r'.local v37, "ovBoxHpx\\166":F',16,36,37),
                     (r'.local v47, "boxHpx\\26":F',9,37,47)]:
    change(canvas,marker,marker+f'''
    move-object/16 v280, v{c}
    move/16 v281, v{w}
    move/16 v282, v{h}
    invoke-static/range {{v280 .. v282}}, {owner}->astraBox({clip}FF)V''')
add(canvas,f'''
.method private static astraBox({clip}FF)V
    .locals 1
    invoke-virtual {{p0}}, {clip}->getId()Ljava/lang/String;
    move-result-object v0
    invoke-static {{v0,p1,p2}}, {geo}->layout(Ljava/lang/String;FF)V
    return-void
.end method''')
for name in ('LayerCornerZoomOverlay-IMdS06A','LayerCropInteractiveOverlay--9UV06g'):
    src=canvas.read_text()
    a=src.index('.method public static final '+name+'(')
    b=src.index('.end method',a)
    code=src[a:b]
    for p,label in [(2,'clipId'),(5,'layerWidthPx'),(6,'layerHeightPx')]:
        assert f'.param p{p}, "{label}"' in code
    loc=code.index('.end annotation\n')+len('.end annotation\n')
    change(canvas,code,code[:loc]+f'''
    move-object/from16 v0, p2
    move/from16 v1, p5
    invoke-static {{v0,v1}}, {geo}->width(Ljava/lang/String;F)F
    move-result v1
    move/from16 v2, p6
    invoke-static {{v0,v2}}, {geo}->height(Ljava/lang/String;F)F
    move-result v2
    move/16 p5, v1
    move/16 p6, v2
'''+code[loc:])
change(main,supercall,supercall+'\n    invoke-static {}, '+geo+'->reset()V')

# Choose a reference before the original filter pass. No effect on project media.
for kind,base,ctx,instance,key in [('CcPreset',0,2,'p0',3),('LutFilter',1,3,'v0',4)]:
    klass=f'FilterPreviewThumbnails$get{kind}Thumbnail$4'
    path=utils/(klass+'.smali')
    anchor=f'''invoke-static {{v{base}, v{ctx}}}, Lcom/example/utils/FilterPreviewThumbnails;->access$loadBaseThumbnail(Lcom/example/utils/FilterPreviewThumbnails;Landroid/content/Context;)Landroid/graphics/Bitmap;

    move-result-object v{base}'''
    change(path,anchor,anchor+f'''
    iget-object v{key}, {instance}, Lcom/example/utils/{klass};->$key:Ljava/lang/String;
    invoke-static {{v{base},v{ctx},v{key}}}, Lcom/example/astra/FilterSamples;->pick(Landroid/graphics/Bitmap;Landroid/content/Context;Ljava/lang/String;)Landroid/graphics/Bitmap;
    move-result-object v{base}''')

# Presets adjust tone and local contrast. Spatial Blur, Glow and RGB shift
# are opt-in controls, so a preset alone cannot add a halo to text.
import struct
looks=utils/'AdjustmentLookPreset.smali'
txt=looks.read_text()
sites=list(re.finditer(r'    invoke-direct/range \{v(\d+) \.\. v\d+\}, Lcom/example/utils/ColorAdjustParams;-><init>\(F{21}L',txt))
assert len(sites)==9
# sharpen, clarity, HDR, bloom, RGB split, radius
values=[(30,9,32,9,0,14),(27,8,30,12,10,15),(26,9,27,9,8,14),
        (34,12,39,13,0,18),(20,3,16,19,0,22),(34,10,38,8,0,12),
        (36,14,42,10,0,16),(20,4,18,20,0,24)]
for i in reversed(range(8)):
    pos=sites[i].start()
    assert f'"CC{i+1}"' in txt[pos:sites[i+1].start()]
    base=int(sites[i][1])
    ops=[]
    for offset,val in zip((8,9,12,13,14,15,20),values[i][:3]+(0,0,0,values[i][5])):
        bits=struct.unpack('<I',struct.pack('<f',val))[0]
        ops.append(f'    const v{base+offset}, 0x{bits:x}')
    txt=txt[:pos]+'\n'.join(ops)+'\n'+txt[pos:]
looks.write_text(txt)
print("Applied shared layer geometry, portrait samples and eight CC looks.")

# Place the depth slider inside Move, before its existing controls.
depth='Lcom/example/astra/DepthRow;'
move_group='    const v5, 0x19d42da7\n\n    invoke-interface {v9, v5}, Landroidx/compose/runtime/Composer;->startReplaceGroup(I)V'
change(settings,move_group,move_group+f'''
    move-object/from16 v5, p0
    invoke-static {{v5,v9}}, Lcom/example/ui/screens/EditorToolSettingsViewsKt;->astraDepth({holder}{composer})V''')
add(settings,f'''
.method private static astraDepth({holder}{composer})V
    .locals 7
    invoke-static {{p0}}, {holder}->access$getBacking$p({holder}){state}
    move-result-object v6
    new-instance v0, {depth}
    invoke-direct {{v0,v6}}, {depth}-><init>(Ljava/lang/Object;)V
    const/4 v1, 0
    invoke-virtual {{v0}}, {depth}->updater()Lkotlin/jvm/functions/Function1;
    move-result-object v2
    move-object v3, p1
    const/4 v4, 0
    const/4 v5, 2
    invoke-static/range {{v0 .. v5}}, Landroidx/compose/ui/viewinterop/AndroidView_androidKt;->AndroidView(Lkotlin/jvm/functions/Function1;Landroidx/compose/ui/Modifier;Lkotlin/jvm/functions/Function1;Landroidx/compose/runtime/Composer;II)V
    return-void
.end method''')

# A playing TextureView already has a decoded frame. No need to start a
# simultaneous frame retriever just because playback began before the
# first paused bitmap was ready.
for suffix in ('7$3$2$2$1$1','8$7$3$2$2$1$1'):
    path=ui/f'EditorCanvasViewKt$EditorCanvasView$2$3$3$1${suffix}.smali'
    src=path.read_text()
    match=re.search(r'    invoke-static \{p2\}, Lcom/example/ui/screens/EditorCanvasViewKt;->access\$[^\n]+Bitmap;\n\n    move-result-object v0\n\n    if-eqz v0, :cond_0\n',src)
    assert match,path
    change(path,match.group(0),'')

# A player already asked to play may still be buffering. Treat that as
# pending playback and preserve the existing seeks for real position jumps.
transport=ui/'EditorScreenKt$EditorScreen$19$1$2.smali'
change(transport,'invoke-interface {v8}, Landroidx/media3/exoplayer/ExoPlayer;->isPlaying()Z',
       'invoke-interface {v8}, Landroidx/media3/exoplayer/ExoPlayer;->getPlayWhenReady()Z',2)

# Move depth participates in the existing drawer Apply / Discard transaction.
for signature,local_count,action in (
    ('commitToolSession(Ljava/lang/String;)V',120,'commit'),
    ('discardToolSession()V',18,'discard'),
    ('clearToolSession()V',1,'discard'),
):
    start=f'.method public final {signature}\n    .locals {local_count}\n'
    change(video,start,start+f'    invoke-static/range {{p0 .. p0}}, {depth}->{action}(Ljava/lang/Object;)V\n')

import camera_keys
camera_keys.install(ui, utils, change, add)
import live_preview
live_preview.install(ui, change)

import layer_rows
layer_rows.install(ui, change, add)

import detail
detail.install(utils, ui, change)
