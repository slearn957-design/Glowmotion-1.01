"""Check the exact interfaces in the assembled app, not the old Kotlin sources."""
import re
import sys
from pathlib import Path
root = Path(sys.argv[1])
ui = root/'smali_classes4/com/example/ui/screens'
state=(ui/'VideoEditorState.smali').read_text()
clip=(ui/'TimelineClip.smali').read_text()
timeline=(ui/'EditorTimelineSequencerKt.smali').read_text()
screen=(ui/'EditorScreenKt.smali').read_text()
for data, required in [(state,['setEffectClips','getEffectClips','setActiveEffectAdjustment','setActiveToolSetting',
        'setMainClips','setOverlayClips','getOrderedLayerTokens','getSelectedClipId','getSelectedTrackType']),
        (clip,['setEffectName','setEffectIntensity','setTargetLayerIds','setLaneIndex','getLaneIndex','getUri',
               'getTextContent','setTextContent','getSourceOffsetSecs','getSpeedMultiplier','setMediaType'])]:
    for name in required:
        assert '.method public final '+name+'(' in data, name
print('Shake ABI: editor setters, targeting, timing and clip metadata available')
for line in timeline.splitlines():
    if '->OverlayClipsTrackRow-' in line or '->getOrderedLayerTokens(' in line:
        print('Row binding:',line.strip().replace('Lcom/example/ui/screens/', '').replace('Lkotlin/jvm/functions/',''))
for name in ['getEffectClips','getMainClips','getOverlayClips']:
    start=state.index('.method public final '+name+'(')
    print('State accessor:',name,re.findall(r'\.locals \d+|return-object v\d+',state[start:state.index('.end method',start)]))
p=screen.index('    :cond_177\n')
q=screen.index('    :cond_17e\n',p)
print('Export target binding:',screen[p:q].count('->getTargetLayerIds()'))
print('Export adjustment mask:',re.findall(r'const[^\n]*? v19[67], [^\n]+',screen[p:q]))
