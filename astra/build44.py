"""B44: bridge the existing diamond, Move and the editor's own undo stack."""
import sys
from pathlib import Path

root = Path(sys.argv[1])
ui = root / "smali_classes4/com/example/ui/screens"
meta = root / "smali/com/example"
def once(src, old, new, n=1):
    assert src.count(old) == n, (old, src.count(old))
    return src.replace(old, new)

p = meta / "BuildConfig.smali"
s = once(p.read_text(), "1.0.43", "1.0.44")
p.write_text(once(s,"VERSION_CODE:I = 0x2b","VERSION_CODE:I = 0x2c"))
p = meta / "GlowmotionApplication$Companion.smali"
p.write_text(once(p.read_text(),"1.0.43 (43)","1.0.44 (44)"))

editor = 'Lcom/example/ui/screens/VideoEditorState;'
history = 'Lcom/example/ui/screens/EditorHistoryState;'
state = 'Lcom/example/astra/Shots$State;'
sync = 'Lcom/example/astra/KeySync;'
entry = 'Lcom/example/astra/KeySync$Entry;'
change = 'Lcom/example/astra/KeySync$Change;'
depth = 'Lcom/example/astra/DepthRow;'

# Only in-memory native history entries carry an optional delta. Project
# serialization, copy constructor and existing history capacity are unchanged.
p = ui / 'EditorHistoryState.smali'
mark = '.source "EditorScreen.kt"'
s = once(p.read_text(),mark,mark+'\n.implements '+entry)
s = once(s,'# instance fields','# instance fields\n.field private astraKeyChange:'+change)
p.write_text(s+f"""
.method public final keyChange(){change}
    .locals 1
    iget-object v0, p0, {history}->astraKeyChange:{change}
    return-object v0
.end method

.method public final setKeyChange({change})V
    .locals 0
    iput-object p1, p0, {history}->astraKeyChange:{change}
    return-void
.end method
""")

p = ui / 'VideoEditorState.smali'
s = p.read_text()
def patch(method, old, new):
    global s
    a = s.index('.method public final '+method+'(')
    b = s.index('.end method',a)
    s = s[:a]+once(s[a:b],old,new)+s[b:]

# Subscribe the composable to changes even when time and track type stay put.
mark = '    .line 4794'
patch('hasKeyframeAt',mark,f"""    invoke-virtual {{p0}}, {editor}->astraObserve()V
    invoke-static {{p0, p1, p3}}, {sync}->shot({state}Ljava/lang/String;F)I
    move-result v0
    if-ltz v0, :b44_normal
    return v0
    :b44_normal
"""+mark)
mark = '    :goto_1\n'
patch('hasKeyframeAt',mark,mark+f"""    invoke-static {{p0, v1, p3}}, {sync}->depth({state}Ljava/lang/String;F)Z
    move-result v2
    if-eqz v2, :b44_native
    return v2
    :b44_native
""")
# B43 already dispatches camera and null taps through Shots.command("Key").
# A media Z key can be standalone, or share an XY removal and its history.
mark = '    const-string v1, "Add Keyframe"'
patch('toggleOrUpdateKeyframe',mark,f"""    const/4 v1, 0x0
    invoke-static {{v0, v14, v1}}, {sync}->removeDepth({state}Ljava/lang/String;Z)Z
    move-result v1
    if-eqz v1, :b44_add
    return-void
    :b44_add
"""+mark)
mark = '    .line 5251'
patch('toggleOrUpdateKeyframe',mark,f"""    const/4 v1, 0x1
    invoke-static {{v0, v14, v1}}, {sync}->removeDepth({state}Ljava/lang/String;Z)Z
"""+mark)

# Commit the depth delta on the actual labelled snapshot, after copy$default.
patch('commitToolSession','    invoke-static/range {p0 .. p0}, '+depth+'->commit(Ljava/lang/Object;)V','')
mark = '    :goto_0\n'
patch('commitToolSession',mark,mark+f"""    invoke-static {{v0, v2}}, {depth}->commit(Ljava/lang/Object;{entry})V
""")
mark = '    :cond_2\n'
patch('commitToolSession',mark,mark+f"""    const/4 v2, 0x0
    invoke-static {{v0, v2}}, {depth}->commit(Ljava/lang/Object;{entry})V
""")
for method in ['performUndo','performRedo']:
    mark = '    invoke-virtual {p0, v1}, '+editor+'->applyState('+history+')V'
    patch(method,mark,f"""    invoke-static {{p0, v1, v0}}, {sync}->restore({state}{entry}{entry})Z
    move-result v2
    if-nez v2, :b44_done
{mark}
    :b44_done""")
p.write_text(s)
