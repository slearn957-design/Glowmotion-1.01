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
change(app/'BuildConfig.smali','com.aistudio.glowmation.vzedrf','com.aistudio.glowmation.astra1')
change(app/'BuildConfig.smali','VERSION_CODE:I = 0x1d','VERSION_CODE:I = 0x22')
change(app/'BuildConfig.smali','1.0.29','1.0.34')
change(app/'GlowmotionApplication$Companion.smali','1.0.29 (29) [debug]','1.0.34 (34) [Astra 1.0]')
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
