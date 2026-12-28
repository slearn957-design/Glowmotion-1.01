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
