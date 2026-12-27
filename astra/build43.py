"""Extend the B42 editor, preserving the texture, colour and detail passes verbatim."""
import sys,re
from pathlib import Path
root=Path(sys.argv[1])
ui=root/'smali_classes4/com/example/ui/screens'
utils=root/'smali_classes6/com/example/utils'
theme=root/'smali_classes3/com/example/ui/theme'
meta=root/'smali/com/example'
def replace(path,before,after,n=1):
    s=path.read_text()
    assert s.count(before)==n,(path.name,before,s.count(before))
    path.write_text(s.replace(before,after))
bc=meta/'BuildConfig.smali'
replace(bc,'astra7','astra8')
replace(bc,'1.0.42','1.0.43')
replace(bc,'VERSION_CODE:I = 0x2a','VERSION_CODE:I = 0x2b')
replace(meta/'GlowmotionApplication$Companion.smali','1.0.42 (42)','1.0.43 (43)')
shots='Lcom/example/astra/Shots;'
editor='Lcom/example/astra/CameraKeys$Editor;'
state='Lcom/example/ui/screens/VideoEditorState;'
st=ui/'VideoEditorState.smali'
replace(st,'.implements '+editor,'.implements '+editor+'\n.implements Lcom/example/astra/Shots$State;')
replace(ui/'TimelineClip.smali','.source "TimelineClip.kt"','.source "TimelineClip.kt"\n.implements Lcom/example/astra/Shots$Timed;')
s=st.read_text()
a=s.index('.method public final getTotalProjectDuration()F')
b=s.index('.end method',a)
m=s[a:b]
m=m.replace('.locals 11','.locals 11\n    invoke-virtual {p0}, '+state+'->astraObserve()V')
m,n=re.subn(r'    return (v\d+)',lambda q:'    invoke-static {p0, '+q[1]+'}, Lcom/example/astra/Rig;->duration('+editor+'F)F\n    move-result '+q[1]+'\n'+q[0],m)
assert n==4
st.write_text(s[:a]+m+s[b:])
bar=ui/'EditorBottomBarKt.smali'
pos='    .local v2, "showingToolsList'
replace(bar,pos,'    invoke-static {v2,v1}, '+shots+'->tools(Ljava/util/List;'+editor+')Ljava/util/List;\n    move-result-object v2\n'+pos)
cb='EditorBottomBarKt$EditorBottomBar$1$1$1$2$1$1'
click=ui/(cb+'.smali')
pos='.method public final invoke()V\n    .locals 15'
replace(click,pos,pos+f"""
    iget-object v0, p0, Lcom/example/ui/screens/{cb};->$state:{state}
    iget-object v1, p0, Lcom/example/ui/screens/{cb};->$toolName:Ljava/lang/String;
    invoke-static {{v0,v1}}, {shots}->action({editor}Ljava/lang/String;)Z
    move-result v0
    if-eqz v0, :ordinary_clip
    return-void
    :ordinary_clip""")
# Filter the final list, after both selected-clip insertion and legacy empty-list fallback.
for name in ('EditorCanvasViewKt','FullscreenPreviewOverlayKt'):
    f=ui/(name+'.smali')
    s=f.read_text()
    a=s.index('->getActiveOverlayClip()')
    b=s.index('    check-cast v0, Ljava/lang/Iterable;',a)
    assert b-a<860
    s=s[:b]+f"""    check-cast v0, Ljava/util/List;
    invoke-static {{v0,v1}}, {shots}->visible(Ljava/util/List;{editor})Ljava/util/List;
    move-result-object v0
"""+s[b:]
    f.write_text(s)
# The requested sample rate must agree at decode prep, PTS scheduling and codec configuration.
mp4=utils/'Media3VideoExporter$exportWithMultiLayerCompositor$3.smali'
webm=utils/'Media3VideoExporter$exportWebmAlphaVideo$2.smali'
exp=utils/'Media3VideoExporter.smali'
for f,n,reg in ((mp4,2,'v2'),(webm,1,'v12')):
    replace(f,'0x42700000    # 60.0f','0x42f00000    # 120.0f',n)
    replace(f,'const/16 '+reg+', 0x3c','const/16 '+reg+', 0x78')
replace(exp,'const/16 v0, 0x3c\n','const/16 v0, 0x78\n')
s=exp.read_text()
a=s.index('visibleActiveLayers$1')
b=s.index(':goto_2',a)
part=s[a:b]
assert 'const v3, 0x3ca3d70a' in part and 'if-gtz v2, :cond_2' in part
part=part.replace('const v3, 0x3ca3d70a    # 0.02f','const/4 v3, 0x0').replace('if-gtz v2, :cond_2','if-gez v2, :cond_2')
exp.write_text(s[:a]+part+s[b:])
# System appearance wins on every activity creation, including a UI-mode change.
f=theme/'AppThemeState.smali'
s=f.read_text()
a=s.index('.method public final getThemeMode()')
b=s.index('.end method',a)
j='Lcom/example/ui/theme/AppThemeMode;'
s=s[:a]+f""".method public final getThemeMode(){j}
    .locals 1
    invoke-static {{}}, {shots}->dark()Z
    move-result v0
    if-eqz v0, :light
    sget-object v0, {j}->GOLDEN:{j}
    return-object v0
    :light
    sget-object v0, {j}->WHITE:{j}
    return-object v0
"""+s[b:]
f.write_text(s)
for path in [theme/'ColorKt.smali',theme/'ThemeConfigKt.smali']:
    s=path.read_text()
    for rgb in ('101113','1b1d20','282b2f'):s=s.replace('0xff'+rgb+'L','0xff000000L')
    for rgb in ('f8fafc','f1f5f9'):s=s.replace('0xff'+rgb+'L','0xffffffffL')
    path.write_text(s)
for name in ('EditorBottomBar','EditorTopBar','EditorScreen','EditorTimelineSequencer','TimelineTrackViews','HomeScreen','EditorToolSettingsViews','MainAppScreen','ExportStudioView','AdjustmentPanelView'):
    path=ui/(name+'Kt.smali')
    s=path.read_text()
    s=re.sub(r'    const-wide (v\d+), 0xff(101113|1b1d20|202226|17191c|121315|1b1c1f|181a1d|1a1c1f|26263a|232528|25272b)L',lambda m:'    invoke-static {}, '+shots+'->surface()J\n    move-result-wide '+m[1],s)
    path.write_text(s)
print('B43 editor, time bounds, system palette and MP4/WebM rates integrated')
# The ruler's scissors, trash and key buttons must resolve the selected shot
# before the older callbacks attempt to use the last selected media.
s=st.read_text()
for fn,action in (('performDelete','Delete'),('performSplit','Split'),('toggleOrUpdateKeyframe','Key')):
    a=s.index('.method public final '+fn+'(')
    b=s.index('    move-object/from16 v0, p0',a)
    assert b<s.index('.end method',a)
    s=s[:b]+f"""    move-object/from16 v0, p0
    const-string v1, "{action}"
    invoke-static {{v0,v1}}, {shots}->command({editor}Ljava/lang/String;)Z
    move-result v1
    if-eqz v1, :standard_action
    return-void
    :standard_action
"""+s[b:]
st.write_text(s)
# Only the actual selected overlay may read transient gesture state. Reusing it
# for the first visible overlay moves that overlay on top of the previous one.
screen=ui/'EditorScreenKt.smali'
s=screen.read_text()
a=s.index('    :cond_14e\n    invoke-virtual {v1}, '+state+'->getActiveOverlayClip()')
b=s.index('    :goto_fa\n',a)
screen.write_text(s[:a]+'    :cond_14e\n    move-object/from16 v0, v33\n'+s[b:])
# Old unscoped keyframes only have a unique target on a single-clip track.
spec=utils/'Media3VideoExporter$LayerExportSpec.smali'
replace(spec,'.super Ljava/lang/Object;','.super Ljava/lang/Object;\n.implements Lcom/example/astra/Shots$Source;')
s=exp.read_text()
a=s.index('.method public final evaluateLayerTransformAtTime')
b=s.index('    if-eqz v12, :cond_2',a)
assert b<s.index('.end method',a)
s=s[:b]+s[b:].replace('    if-eqz v12, :cond_2',"""    if-nez v12, :key_has_id
    invoke-virtual {v2}, Lcom/example/utils/Media3VideoExporter$ExportConfig;->getLayers()Ljava/util/List;
    move-result-object v12
    invoke-static {v1,v12}, Lcom/example/astra/Shots;->unbound(Lcom/example/astra/Shots$Source;Ljava/util/List;)Z
    move-result v12
    if-nez v12, :cond_2
    goto :cond_1
    :key_has_id""",1)
exp.write_text(s)
# Editor and home may initialize their theme state separately. Resolve both
# from the current Activity configuration (night mode follows Android).
s=st.read_text()
a=s.index('.method public final isDarkTheme()Z')
b=s.index('.end method',a)
s=s[:a]+""".method public final isDarkTheme()Z
    .locals 1
    invoke-static {}, Lcom/example/astra/Shots;->dark()Z
    move-result v0
    return v0
"""+s[b:]
# Text also uses per-object depth/parent and the same camera at preview/export.
tv='Lcom/example/ui/screens/TransformValues;'
tc='Lcom/example/ui/screens/TimelineClip;'
a=s.index('.method public final computeTextTransforms(')
b=s.index('.end method',a)
part,n=re.subn(r'    return-object (v\d+)',lambda m:f"""    invoke-static {{p0,p1,{m[1]}}}, {state}->astraTextPose({state}{tc}{tv}){tv}
    move-result-object {m[1]}
    return-object {m[1]}""",s[a:b])
assert n==3
s=s[:a]+part+s[b:]
s+=f"""
.method private static astraTextPose({state}{tc}{tv}){tv}
    .locals 8
    invoke-virtual {{p0}}, {state}->astraObserve()V
    invoke-virtual {{p0}}, {state}->getHasNullLayer()Z
    move-result v0
    if-nez v0, :transform
    return-object p2
    :transform
    invoke-virtual {{p1}}, {tc}->getId()Ljava/lang/String;
    move-result-object v0
    invoke-static {{p0,v0}}, {state}->astramainZoom({state}Ljava/lang/String;)F
    move-result v1
"""
for idx,(prop,offset) in enumerate([('X','PanX'),('Y','PanY'),('Scale',''),('Rotation','Rotation'),('Opacity','')],3):
    s+=f"""    invoke-virtual {{p2}}, {tv}->get{prop}()F
    move-result v{idx}
"""
    if offset:
        s+=f"""    invoke-static {{p0,v0}}, {state}->astramain{offset}({state}Ljava/lang/String;)F
    move-result v2
    add-float/2addr v{idx}, v2
"""
    if idx<6:s+=f'    mul-float/2addr v{idx}, v1\n'
s+=f"""    new-instance v2, {tv}
    invoke-direct/range {{v2 .. v7}}, {tv}-><init>(FFFFF)V
    return-object v2
.end method
"""
st.write_text(s)
s=exp.read_text()
a=s.index('    if-eqz v0, :cond_6',s.index('->astralayerEnabled('))
b=s.index('    :cond_5\n',a)
assert '"text"' in s[a:b]
exp.write_text(s[:a]+'    if-eqz v0, :cond_6\n'+s[b:])
# Keep the existing toolbar layout and accessibility labels, with distinct icons.
s=bar.read_text()
i=s.index('    const-string v0, "toolName"',s.index('.method public static final getBottomToolIcon('))
icons=''
for label,icon in [('Camera','Videocam'),('Null','CenterFocusStrong')]:
    icons+=f"""    const-string v0, "{label}"
    invoke-virtual {{v0,p0}}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
    move-result v1
    if-eqz v1, :skip_{icon}
    sget-object v0, Landroidx/compose/material/icons/Icons;->INSTANCE:Landroidx/compose/material/icons/Icons;
    invoke-virtual {{v0}}, Landroidx/compose/material/icons/Icons;->getDefault()Landroidx/compose/material/icons/Icons$Filled;
    move-result-object v0
    invoke-static {{v0}}, Landroidx/compose/material/icons/filled/{icon}Kt;->get{icon}(Landroidx/compose/material/icons/Icons$Filled;)Landroidx/compose/ui/graphics/vector/ImageVector;
    move-result-object v0
    return-object v0
    :skip_{icon}
"""
bar.write_text(s[:i]+icons+s[i:])

# Some editor surfaces use local literals instead of ThemeConfig.
# Keep neutral controls, outlines and media colours distinct from the background.
for name in ("EditorScreen","EditorBottomBar","EditorToolSettingsViews","AdjustmentPanelView",
             "EditorTimelineSequencer","EditorCanvasView","FullscreenPreviewOverlay"):
    path=ui/(name+"Kt.smali")
    s=path.read_text().replace("0xfff8fafcL","0xffffffffL")
    if name=="EditorScreen":s=s.replace("0xff0c0e15L","0xff000000L")
    if name=="EditorCanvasView":
        s=s.replace("0xff0d0d0dL","0xff000000L").replace("0xffe2e8f0L","0xffffffffL")
    if name=="EditorTimelineSequencer":
        s=s.replace("0xff282b2fL","0xff000000L").replace("0xfff1f5f9L","0xffffffffL")
        s=s.replace("0xffe2e8f0L","0xffffffffL")
    path.write_text(s)
# A LazyRow restores the previous leading item's key (Trim) after deletion.
# Only reset on transitions in/out of Camera and Null, leaving media tools alone.
s=st.read_text()
i=s.index('.method public final setSelectedTrackType(')
i=s.index('    iget-object',i)
s=s[:i]+f"""    invoke-static {{p0, p1}}, {shots}->resetToolbar({editor}Ljava/lang/String;)V

"""+s[i:]
st.write_text(s)
# The Add Media sheet must not select the retired combined controller.
f=ui/'ComposableSingletons$EditorDialogsKt.smali'
replace(f,'"3D Camera / Null Layer"','"3D layers"')
replace(f,'"Master camera controller for pan, zoom & 3D tilt"','"Choose a Camera or a Null"')
s=screen.read_text()
i=s.index('.method static final EditorScreen$lambda$250$lambda$249(')
a=s.index('    .line 2765',i)
b=s.index('    sget-object v0, Lkotlin/Unit;',a)
assert '"3D Camera / Null Layer active"' in s[a:b]
screen.write_text(s[:a]+f"""    invoke-static {{p0}}, {shots}->choose({editor})V
"""+s[b:])
