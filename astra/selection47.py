"""Project native selection and crop controls before Compose remembers their bounds."""
from pathlib import Path
import re

EDITOR='Lcom/example/ui/screens/VideoEditorState;'
STATE='Lcom/example/astra/Shots$State;'
OWNER='Lcom/example/ui/screens/EditorCanvasViewKt;'
BOX='Lcom/example/astra/SelectionBox;'
ID='Ljava/lang/String;'

def install(root):
    path=Path(root)/'smali_classes4/com/example/ui/screens/EditorCanvasViewKt.smali'
    source=path.read_text()
    for crop in (False,True):
        name='LayerCropInteractiveOverlay--9UV06g' if crop else 'LayerCornerZoomOverlay-IMdS06A'
        header='.method public static final '+name
        assert source.count(header)==1
        begin=source.index(header)
        desc=source[begin+len(header):source.index('\n',begin)]
        # Look up the measured media size before projection. Re-reading it
        # after projecting, including on Compose restart, loses the new box.
        i=source.index('    move-object/from16 v0, p2\n',begin)
        j=source.index('    move/16 p6, v2\n',i)+len('    move/16 p6, v2\n')
        lookup=source[i:j]
        assert lookup.count('CanvasGeometry;->')==2 and len(lookup)<520
        source=source[:i]+source[j:]
        old=OWNER+'->'+name+desc
        if crop:
            assert desc.startswith('('+EDITOR+'Z'+ID+'F'*8+'J')
            call='    invoke-static/range {v1 .. v19}, '+old
            assert source.count(call)==3 and source[:begin].count(call)==2
            source=source.replace(call,call.replace(name,'astraCropBox'),2)
            source+=bridge('astraCropBox'+desc,old,lookup,None)
        else:
            assert desc.startswith('(ZZ'+ID+'F'*12+'ZJ')
            # Pass the actual editor in place of the constant PIP/main flag.
            # Each bridge restores the flag before forwarding the original
            # arguments, including pointer callbacks, masks and composer.
            newdesc='(Z'+EDITOR+desc[3:]
            for flag,tool in [(1,'astraPipBox'),(0,'astraMainBox')]:
                pattern=r'    const/16 v27, 0x'+str(flag)+r'\n(?=.{0,360}?    invoke-static/range \{v26 \.\. v56\}, '+re.escape(old)+r')'
                matches=list(re.finditer(pattern,source,re.S))
                assert len(matches)==1,tool
                i,j=matches[0].span()
                k=source.index(old,j)
                source=source[:i]+'    move-object/16 v27,p0\n'+source[j:k]+OWNER+'->'+tool+newdesc+source[k+len(old):]
                source+=bridge(tool+newdesc,old,lookup,flag)
    path.write_text(source)

def bridge(signature,old,lookup,flag):
    if flag is None:
        project=f'{{p0 .. p10}}, {BOX}->crop({STATE}Z{ID}FFFFFFFF)[F'
        restore=''
        crop=''
        last=18
    else:
        project=f'{{p1 .. p15}}, {BOX}->handles({STATE}{ID}FFFFFFFFFFFFZ)[F'
        restore=f'    const/4 v0,{flag}\n    move/16 p1,v0\n'
        # Bounds include the selected crop. Do not crop the frame twice.
        crop="""    const/4 v1,0
    move/16 p11,v1
    move/16 p12,v1
    const/high16 v1,0x42c80000
    move/16 p13,v1
    move/16 p14,v1
"""
        last=30
    projected=''.join(f"""    const/4 v1,{index}
    aget v2,v0,v1
    move/16 p{slot},v2
""" for index,slot in enumerate([5,6,7,8,10]))
    return f"""
.method private static {signature}
    .locals 3
{lookup}
    invoke-static/range {project}
    move-result-object v0
    if-eqz v0,:native_box
{projected}{crop}    :native_box
{restore}    invoke-static/range {{p0 .. p{last}}}, {old}
    return-void
.end method
"""
