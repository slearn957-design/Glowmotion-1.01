"""Reject truncated packages, missing app classes, missing media or altered native dependencies."""
import re, sys, zipfile, struct, os
from pathlib import Path
from stage import PARTS
def class_names(buf):
    def integer(offset): return struct.unpack_from('<I',buf,offset)[0]
    def string(i):
        pos=integer(integer(60)+4*i)
        while buf[pos]&128: pos+=1
        return buf[pos+1:buf.index(b'\0',pos+1)]
    return {string(integer(integer(68)+integer(off)*4))
            for off in range(integer(100),integer(100)+integer(96)*32,32)}
with zipfile.ZipFile(sys.argv[1]) as original, zipfile.ZipFile(sys.argv[2]) as built:
    recovered = 'classes11.dex' in original.namelist()
    assert built.testzip() is None
    assert len(built.namelist())==len(set(built.namelist()))
    for path in original.namelist():
        if path in PARTS.values():
            before,after=original.read(path),built.read(path)
            expected=class_names(before)
            if path=='classes4.dex':
                expected.add(b'Lcom/example/ui/screens/AstraPlaneDraw;')
                expected.add(b'Lcom/example/ui/screens/AstraPass;')
                expected.add(b'Lcom/example/ui/screens/AstraShakeDraw;')
                expected.add(b'Lcom/example/ui/screens/AstraShakeContent;')
                runtime=class_names(built.read('classes11.dex'))
                exporter=built.read('classes6.dex')
                for cls in (b'ShakePresets', b'ShakeRender', b'ShakePresets$Item', b'ShakeEdits', b'ShakeStrip', b'ShakeDock'):
                    assert b'Lcom/example/astra/'+cls+b';' in runtime
                assert b'Lcom/example/astra/ShakeRender;' in exporter
                assert b'Lcom/example/astra/ShakePresets$Item;' in exporter
                assert b'Lcom/example/astra/ShakePresets;' in after
                assert b'Lcom/example/astra/PlaneRender;' in class_names(built.read('classes11.dex'))
                assert b'astraBegin' in built.read('classes6.dex')
                assert all(key in after for key in (b'astraPickShake',b'astraNewShake',b'astraEffectLane',b'Lcom/example/astra/ShakeEdits;'))
                assert b'projectPreview' in after
                assert all(key in after for key in (b'astraPipBox',b'astraMainBox',b'astraCropBox',b'Lcom/example/astra/SelectionBox;'))
            assert expected==class_names(after),path
            if path=='classes4.dex':
                for marker in [b'quick_keyframe_button',b'export_button',b'back_button',b'export_pause_button',b'resume_checkpoint_button',b'export_format_webm_alpha']:
                    assert marker in before or (recovered and marker in original.read("classes11.dex")),marker
                    assert marker in after or marker in built.read("classes11.dex"),marker
                assert b'Canvas preview' in built.read('classes11.dex')
        elif recovered and path in ('classes11.dex', 'assets/astra_portrait.jpg'):
            continue
        elif path not in ['AndroidManifest.xml','resources.arsc','assets/starter_video.mp4'] and not path.startswith('META-INF/'):
            assert original.read(path)==built.read(path),path
    assert built.read('assets/astra_portrait.jpg')==(Path(__file__).resolve().parent.parent/'app/src/main/assets/astra_portrait.jpg').read_bytes()
    assert built.read('assets/astra_portrait.jpg').startswith(bytes.fromhex('ffd8ff'))
    assert b'astraBox' in built.read('classes4.dex')
    assert b'Lcom/example/astra/FilterSamples;' in built.read('classes6.dex')
    assert b'moov' in built.read('assets/starter_video.mp4')[:1024]
    assert b'Lcom/example/astra/AstraTools;' in class_names(built.read('classes11.dex'))
    print('All five app class inventories, untouched code, model assets, native libraries, control markers and ZIP integrity passed.')
