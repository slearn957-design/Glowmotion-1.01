"""Connect the Astra 1.5 changes to the actual editor produced by the pinned build."""
import sys
from pathlib import Path

root=Path(sys.argv[1])
ui=root/'smali_classes4/com/example/ui/screens'
theme=root/'smali_classes3/com/example/ui/theme'
utils=root/'smali_classes6/com/example/utils'
meta=root/'smali/com/example'
editor='Lcom/example/ui/screens/VideoEditorState;'
clip='Lcom/example/ui/screens/TimelineClip;'
state='Lcom/example/astra/Shots$State;'
render='Lcom/example/astra/PlaneRender;'
preview=render[:-1]+'$Preview;'
lst='Ljava/util/List;'
string='Ljava/lang/String;'

def replace(file, before, after):
    data=file.read_text()
    assert data.count(before)==1,(file.name,before,data.count(before))
    file.write_text(data.replace(before,after))

replace(meta/'BuildConfig.smali','1.0.45','1.5.46')
replace(meta/'BuildConfig.smali','VERSION_CODE:I = 0x2d','VERSION_CODE:I = 0x2e')
replace(meta/'GlowmotionApplication$Companion.smali','1.0.45 (45)','1.5.46 (46)')
for f in (ui/'EditorCanvasViewKt.smali',ui/'FullscreenPreviewOverlayKt.smali'):
    replace(f,editor+'->getOrderedLayerTokens()'+lst,editor+'->astraDrawTokens()'+lst)

f=ui/'VideoEditorState.smali'
data=f.read_text()
assert ' resolveClipByLayerToken('+string+')'+clip in data
f.write_text(data+f"""
.method public final astraVisual({string}){preview}
    .locals 1
    invoke-virtual {{p0,p1}}, {editor}->resolveClipByLayerToken({string}){clip}
    move-result-object v0
    return-object v0
.end method

.method public final astraDrawTokens(){lst}
    .locals 1
    invoke-virtual {{p0}}, {editor}->astraObserve()V
    invoke-virtual {{p0}}, {editor}->getOrderedLayerTokens(){lst}
    move-result-object v0
    invoke-static {{p0,v0}}, {render}->tokens({state}{lst}){lst}
    move-result-object v0
    return-object v0
.end method
""")
