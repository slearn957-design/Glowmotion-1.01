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

replace(meta/'BuildConfig.smali','1.0.45','1.5.48')
replace(meta/'BuildConfig.smali','VERSION_CODE:I = 0x2d','VERSION_CODE:I = 0x30')
replace(meta/'GlowmotionApplication$Companion.smali','1.0.45 (45)','1.5.48 (48)')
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

# Preserve the user's height toggle. All rows, including the 3D rows,
# start in the compact position and can be enlarged with the same button.
anchor="    .line 3856\n    invoke-static {v14, v6, v7, v6},"
replace(f,anchor,"""    .line 3856
    const/high16 v4, 0x3f000000
    invoke-static {v4}, Ljava/lang/Float;->valueOf(F)Ljava/lang/Float;
    move-result-object v4
    invoke-static {v4, v6, v7, v6},""")

# Remove both theme selectors from TopBar while retaining the middle account
# control. Keep the compose groups balanced and all other buttons intact.
import re
bar=ui/'MainAppScreenKt.smali'
s=bar.read_text()
a=s.index('.method public static final TopBar(')
b=s.index('.end method',a)
part=s[a:b]
surfaces=list(re.finditer(r'^    invoke-static/range .*?SurfaceKt;->Surface-T9BRK9s\(.*$',part,re.M))
assert len(surfaces)==3,len(surfaces)
for i in (2,0):
    m=surfaces[i]
    part=part[:m.start()]+'    nop'+part[m.end():]
bar.write_text(s[:a]+part+s[b:])
me=ui/'MeScreenKt.smali'
s=me.read_text()
a=s.rindex('    const/4 v2, 0x4',0,s.index('"Theme & Style"'))
b=s.index('->listOf([Ljava/lang/Object;)',a)
part=s[a:b].replace('const/4 v2, 0x4','const/4 v2, 0x3',1)
# Keep the compiler's register assignments for later rows.
for i,idx in enumerate(('v2','v20','v19','v2')):
    line=f'    aput-object v{61+i}, v48, {idx}'
    assert part.count(line)==1
    part=part.replace(line,'    nop' if not i else
        f'    const/4 v2, 0x{i-1}\n    aput-object v{61+i}, v48, v2')
me.write_text(s[:a]+part+s[b:])
# Change UI accents only, never the colours in the media or LUTs.
for path in [theme/'ColorKt.smali',theme/'ThemeConfigKt.smali',bar,me]+[
        ui/(name+'.smali') for name in ['HomeScreenKt','EditorBottomBarKt',
            'EditorTimelineSequencerKt','TimelineTrackViewsKt','EditorToolSettingsViewsKt']]:
    if not path.exists(): continue
    s=path.read_text()
    s=re.sub(r'0xff(?:ffb749|ffca75|f59e0b|fbbf24|ffd700|facc15|ffbe5d)L','0xff20e0feL',s)
    path.write_text(s)

# Cutout hints, tool outlines and track badges are UI. Leave the
# separately drawn Sunset colour swatch (0xfffbbf24) unchanged.
for name,original in [('EditorCanvasViewKt','0xfffacc15L'),('EditorScreenKt','0xffffd700L')]:
    path=ui/(name+'.smali')
    s=path.read_text()
    assert original in s
    path.write_text(s.replace(original,'0xff20e0feL'))

import filters46
filters46.install(root)

# The 175dp lane well cut through the last visible strips. The outer
# Column gives remaining height to the aspect-constrained preview.
replace(ui/'EditorTimelineSequencerKt.smali','    const/16 v3, 0xaf',
    f"""    invoke-virtual {{v1}}, {editor}->astraObserve()V
    invoke-static {{v1}}, Lcom/example/astra/Shots;->timelineHeight({state})F
    move-result v3
    float-to-int v3, v3""")

import depth46
depth46.install(root)

import selection47
selection47.install(root)

import shake_effects
shake_effects.install(root)
