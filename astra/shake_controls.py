"""Bind the editor action, persisted effect rows and real scrolling timeline."""
import re
from filters46 import method, single, implement, state, holder, tc, s, base

edits='Lcom/example/astra/ShakeEdits'
host=edits+'$Host;'
row=edits+'$Row;'
strip='Lcom/example/astra/ShakeStrip;'
rows='Ljava/util/List;'
function='Lkotlin/jvm/functions/Function1;'
composer='Landroidx/compose/runtime/Composer;'
tracks=base+'TimelineTrackViewsKt;'


def factory(clip):
    # Same synthetic Kotlin default constructor as the signed DEX media tests.
    # All optional values use original defaults. No media settings are copied.
    options=re.findall(r'^\.method public .*?constructor <init>\((.*?IIILkotlin/jvm/internal/DefaultConstructorMarker;)\)V$',clip,re.M)
    assert len(options)==1,len(options)
    signature=options[0]
    types=re.findall(r'\[*(?:L[^;]+;|[ZBCSIJFD])',signature)
    assert ''.join(types)==signature and types[:4]==[s]*4 and 64<len(types)-4<=96
    init=[]
    register=1
    for i,t in enumerate(types):
        if i in (0,1,3):
            init.append(f'    move-object/from16 v{register}, p{2 if i==3 else 1}')
        elif i==2:
            init.append('    const-string v3, "effect"')
        elif i in (len(types)-4,len(types)-3,len(types)-2):
            init.append(f'    const/16 v{register}, '+('-0x10' if i==len(types)-4 else '-0x1'))
        elif t in ('J','D'):
            init.append(f'    const-wide/16 v{register}, 0x0')
        else:
            init.append(f'    const/16 v{register}, 0x0')
        register+=2 if t in ('J','D') else 1
    code='\n'.join(init)
    return f"""
.method public final astraNewShake({s}{s}){row}
    .locals {register}
    new-instance v0, {tc}
{code}
    invoke-direct/range {{v0 .. v{register-1}}}, {tc}-><init>({signature})V
    return-object v0
.end method
"""


def install(ui):
    file=ui/'TimelineClip.smali'
    clip=implement(file.read_text(),row)
    file.write_text(clip)
    file=ui/'VideoEditorState.smali'
    data=implement(file.read_text(),host)
    data=method(data,'getEffectClips',lambda m:single(m,'    return-object v0',f"""    invoke-static {{p0,v0}}, {edits};->project({host}{rows}){rows}
    move-result-object v0
    return-object v0"""))
    file.write_text(data+factory(clip))

    file=ui/'EditorStateHolder.smali'
    file.write_text(file.read_text()+f"""
.method public final astraPickShake({s})V
    .locals 1
    iget-object v0, p0, {holder}->backing:{state}
    invoke-static {{v0,p1}}, {edits};->pick({host}{s})V
    return-void
.end method
""")

    file=ui/'EditorTimelineSequencerKt.smali'
    data=single(file.read_text(),f'invoke-virtual/range {{p0 .. p0}}, {state}->getOrderedLayerTokens(){rows}',
            f'invoke-static/range {{p0 .. p0}}, {edits};->ordered({host}){rows}')
    calls=re.findall(r'    invoke-static/range \{v0 \.\. v23\}, '+tracks+r'->(OverlayClipsTrackRow-[^(]+)(\(.*?\)V)$',data,re.M)
    assert len(calls)==2 and calls[0]==calls[1],calls
    name,sig=calls[0]
    assert sig.startswith('('+rows+s+s+'FZ') and sig.endswith('F'+state+'F'+composer+'III)V')
    file.write_text(data.replace(tracks+'->'+name+sig,tracks+'->astraEffectLane'+sig))
    # Original clip path for overlays and old non-shake effects. The shake
    # AndroidView receives the actual tick, track height, padding and state.
    file=ui/'TimelineTrackViewsKt.smali'
    file.write_text(file.read_text()+f"""
.method public static astraEffectLane{sig}
    .locals 6
    invoke-static/range {{p0 .. p0}}, {edits};->strip({rows})Z
    move-result v0
    if-nez v0, :shake
    invoke-static/range {{p0 .. p23}}, {tracks}->{name}{sig}
    return-void
    :shake
    new-instance v0, {strip}
    move-object/from16 v1,p0
    move/from16 v2,p3
    move/from16 v3,p17
    move-object/from16 v4,p18
    move/from16 v5,p19
    invoke-direct/range {{v0 .. v5}}, {strip}-><init>({rows}FF{host}F)V
    const/4 v1, 0
    invoke-virtual {{v0}}, {strip}->updater(){function}
    move-result-object v2
    move-object/from16 v3,p20
    const/4 v4, 0
    const/4 v5, 2
    invoke-static/range {{v0 .. v5}}, Landroidx/compose/ui/viewinterop/AndroidView_androidKt;->AndroidView({function}Landroidx/compose/ui/Modifier;{function}{composer}II)V
    return-void
.end method
""")
