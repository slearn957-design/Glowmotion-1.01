"""Wire the APK editor and scroll collector to the selected layer's key times."""
import re
import sys
from pathlib import Path

ui = Path(sys.argv[1]) / 'smali_classes4/com/example/ui/screens'
editor = 'Lcom/example/ui/screens/VideoEditorState;'
state = 'Lcom/example/astra/Shots$State;'
sync = 'Lcom/example/astra/KeySync;'
point = 'Lcom/example/astra/CameraKeys$Point;'
key = 'Lcom/example/ui/screens/CustomKeyframe;'
timed = 'Lcom/example/astra/Shots$Timed;'
clip = 'Lcom/example/ui/screens/TimelineClip;'
src = ui / 'VideoEditorState.smali'
text = src.read_text()


def patch(name, before, after):
    global text
    start = text.index('.method public final ' + name + '(')
    end = text.index('.end method', start)
    block = text[start:end]
    assert block.count(before) == 1, (name, before)
    text = text[:start] + block.replace(before, after) + text[end:]


for method, next_key in [('jumpToNextKeyframe', 1), ('jumpToPreviousKeyframe', 0)]:
    mark = '    move-object/from16 v0, p0'
    patch(method, mark, mark + f"""
    const/4 v1, {next_key}
    invoke-static {{v0, v1}}, {sync}->jump({state}Z)Z
    move-result v1
    if-eqz v1, :b45_legacy
    return-void
    :b45_legacy
""")

patch('hasKeyframeAt', '''    sub-float/2addr v9, p3

    invoke-static {v9}, Ljava/lang/Math;->abs(F)F

    move-result v9

    cmpg-float v9, v9, p4

    if-gtz v9, :cond_6''', f'''    invoke-static {{v9, p3}}, {sync}->sameTime(FF)Z
    move-result v9
    if-eqz v9, :cond_6''')

patch('toggleOrUpdateKeyframe', '''    sub-float v17, v17, v18

    invoke-static/range {v17 .. v17}, Ljava/lang/Math;->abs(F)F

    move-result v17

    const v18, 0x3ca3d70a    # 0.02f

    cmpg-float v17, v17, v18

    if-gtz v17, :cond_11''', f'''    invoke-static/range {{v17 .. v18}}, {sync}->sameTime(FF)Z
    move-result v17
    if-eqz v17, :cond_11''')

# Only the editor wrappers use edit view state. Export keeps the active shot.
before = 'Lcom/example/astra/Rig;->project(Ljava/lang/String;FLjava/lang/String;IFZ)F'
assert text.count(before) == 8
text = text.replace(before, before.replace('->project(', '->projectEdit('))

src.write_text(text + f"""
.method public final astraSelectedClip(){timed}
    .locals 1
    invoke-virtual {{p0}}, {editor}->getSelectedClip(){clip}
    move-result-object v0
    return-object v0
.end method

.method public final astraBelongs({point}Ljava/lang/String;Ljava/lang/String;)Z
    .locals 1
    check-cast p1, {key}
    invoke-direct {{p0, p1, p2, p3}}, {editor}->belongPredicate({key}Ljava/lang/String;Ljava/lang/String;)Z
    move-result v0
    return v0
.end method
""")

name = 'EditorTimelineSequencerKt$EditorTimelineSequencer$2$1$2'
src = ui / (name + '.smali')
text = src.read_text()
mark = f'    invoke-virtual {{v6}}, {editor}->getCurrentTimeSecs()F'
assert text.count(mark) == 1
text = text.replace(mark, f"""    iget v7, v0, Lcom/example/ui/screens/{name};->$tickWidthPx:F
    invoke-static {{v6, v2, v7}}, {sync}->scrub({state}FF)F
    move-result v2
{mark}""")
# Apply changes even when the saved key is less than 2 ms away.
text, count = re.subn(r'    const v7, 0x3b03126f    # 0\.002f', '    const/4 v7, 0x0', text)
assert count == 1
src.write_text(text)

# Align visible app metadata with the packaged manifest.
meta = Path(sys.argv[1]) / "smali/com/example"
for file, before, after in (
    ("BuildConfig.smali", "1.0.44", "1.0.45"),
    ("BuildConfig.smali", "VERSION_CODE:I = 0x2c", "VERSION_CODE:I = 0x2d"),
    ("GlowmotionApplication$Companion.smali", "1.0.44 (44)", "1.0.45 (45)"),
):
    src = meta / file
    text = src.read_text()
    assert text.count(before) == 1
    src.write_text(text.replace(before, after))

# Keep native media diamonds on the time axis, including a clip's first
# pixel, and use the same identity rule as the official add/remove button.
src = ui / 'TimelineTrackViewsKt.smali'
text = src.read_text()
start = text.index('.method static final TimelineKeyframesStripCanvas$lambda$34$lambda$33(')
end = text.index('.end method', start)
block = text[start:end]
first = block.index('    add-float v4, v16, v5', block.index('    mul-float v3, v35, v12'))
last = block.index('    .line 541', first)
block = block[:first] + block[last:]
first = block.index('    sub-float/2addr v4, v14')
last = block.index('    const/4 v5, 0x0', first)
block = block[:first] + f'''    invoke-static {{v4, v14}}, {sync}->sameTime(FF)Z
    move-result v4

''' + block[last:]
assert block.count('    if-gez v4, :cond_2') == 1
block = block.replace('    if-gez v4, :cond_2', '    if-eqz v4, :cond_2')
src.write_text(text[:start] + block + text[end:])

# Create ruler-only diamonds for 3D media properties. These synthetic markers
# are never read by native pose evaluation or written into project data.
src = ui / 'VideoEditorState.smali'
with src.open('a') as stream:
    stream.write(f"""
.method public final astraMarker(FLjava/lang/String;Ljava/lang/String;){point}
    .locals 15
    new-instance v0, {key}
    move/from16 v1, p1
    move-object/from16 v2, p2
    const/4 v3, 0x0
    const/4 v4, 0x0
    const/high16 v5, 0x3f800000
    const/4 v6, 0x0
    const/high16 v7, 0x3f800000
    const/high16 v8, 0x3f800000
    move-object/from16 v9, p3
    const/4 v10, 0x1
    const/4 v11, 0x0
    const/4 v12, 0x0
    const/4 v13, 0x0
    const/4 v14, 0x0
    invoke-direct/range {{v0 .. v14}}, {key}-><init>(FLjava/lang/String;FFFFFFLjava/lang/String;ZZZZZ)V
    return-object v0
.end method
""")

src = ui / 'EditorTimelineSequencerKt.smali'
text = src.read_text()
for line, track in ((1144, 'Main'), (1272, 'Overlay'), (1315, 'Text')):
    before = f'    .line {line}\n    invoke-virtual {{v13}}, {editor}->getCustomKeyframesList()Ljava/util/List;'
    assert text.count(before) == 1, line
    text = text.replace(before, before.replace('getCustomKeyframesList','astra'+track+'Markers'))
src.write_text(text)

src = ui / 'VideoEditorState.smali'
with src.open('a') as stream:
    for track in ('Main', 'Overlay', 'Text'):
        stream.write(f"""
.method public final astra{track}Markers()Ljava/util/List;
    .locals 2
    invoke-virtual {{p0}}, {editor}->astraObserve()V
    invoke-virtual {{p0}}, {editor}->get{track}Clips()Ljava/util/List;
    move-result-object v0
    const-string v1, "{track.lower()}"
    invoke-static {{p0, v0, v1}}, {sync}->timelineKeys({state}Ljava/util/List;Ljava/lang/String;)Ljava/util/List;
    move-result-object v0
    return-object v0
.end method
""")
