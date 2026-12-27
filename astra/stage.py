"""Use the user's .29 app classes. Never replace its UI with the older .17 screens."""
from hashlib import sha256
from pathlib import Path
import sys, zipfile, struct

BASE = "bf200efd89ae0fddddd560a6572dba73afc51a398b8ab7af7e4b5cfd8305ff10"
ASTRA13 = "771ce0e557bccc3029b1bca80e9e3a809c93bc67a42c510c1e753d2599be4ec4"
PREVIOUS = "com.aistudio.glowmation.astra4"
OLD = "com.aistudio.glowmation.vzedrf"
NEW = "com.aistudio.glowmation.astra7"
PARTS = {"classes.dex":"classes7.dex", **{f"classes{i}.dex":f"classes{i}.dex" for i in range(3,7)}}

def exact(data, src, dst, count):
    if len(src) != len(dst) or data.count(src) != count:
        raise ValueError(f"Unexpected resource pattern for {src!r}")
    return data.replace(src, dst)

def manifest(buf, previous=False):
    # Same-length UTF-16 values keep every string-pool offset intact.
    def u(s): return s.encode('utf-16le')
    if previous:
        buf = exact(buf,u(PREVIOUS),u(NEW),4)
        buf = exact(buf,u("1.0.37"),u("1.0.40"),1)
        return exact(buf,struct.pack('<HBBI',8,0,16,37),struct.pack('<HBBI',8,0,16,40),1)
    buf = exact(buf,u(OLD),u(NEW),4)
    buf = exact(buf,u("1.0.29"),u("1.0.40"),1)
    # The pinned manifest maps binary XML string 7 to android:debuggable.
    # Disable debugger attachment in the distributed standalone build.
    flag = struct.pack("<IIHBBI",7,0xffffffff,8,0,0x12,0xffffffff)
    buf = exact(buf,flag,flag[:-4]+bytes(4),1)
    return exact(buf,struct.pack('<HBBI',8,0,16,29),struct.pack('<HBBI',8,0,16,40),1)

def prepare(source, directory):
    expected = ASTRA13 if source.name == 'astra-1.3.apk' else BASE
    if sha256(source.read_bytes()).hexdigest() != expected:
        raise ValueError("Unexpected input digest for pinned editor APK")
    with zipfile.ZipFile(source) as base, zipfile.ZipFile(directory/'editor.apk','w') as dest:
        for entry in ('AndroidManifest.xml','resources.arsc'):
            dest.writestr(entry,base.read(entry))
        for part, original in PARTS.items():
            dest.writestr(part,base.read(original))

def package(source,directory):
    with zipfile.ZipFile(source) as base, zipfile.ZipFile(directory/'rebuilt.apk') as code, zipfile.ZipFile(directory/'unsigned.apk','w',compresslevel=6) as out:
        changes = {name:code.read(part) for part,name in PARTS.items()}
        previous = source.name == 'astra-1.3.apk'
        changes['AndroidManifest.xml']=manifest(base.read('AndroidManifest.xml'), previous)
        resources = exact(base.read('resources.arsc'),(PREVIOUS if previous else OLD).encode('utf-16le'),NEW.encode('utf-16le'),1)
        changes['resources.arsc'] = resources if previous else exact(resources,b'Glowmation',b'Glowmotion',1)
        changes['assets/starter_video.mp4']=(Path(__file__).resolve().parent.parent/'app/src/main/assets/starter_video.mp4').read_bytes()
        for info in base.infolist():
            name = info.filename
            if previous and name in ('classes11.dex', 'assets/astra_portrait.jpg'):
                continue  # replaced by this build below
            if name.startswith("META-INF/") and name.upper().endswith((".SF",".MF",".RSA",".EC",".DSA")): continue
            payload = changes[name] if name in changes else base.read(info)
            out.writestr(name,payload,compress_type=info.compress_type)
        portrait=Path(__file__).resolve().parent.parent/'app/src/main/assets/astra_portrait.jpg'
        out.writestr('assets/astra_portrait.jpg',portrait.read_bytes(),compress_type=zipfile.ZIP_STORED)
        out.writestr('classes11.dex',(directory/'java/classes.dex').read_bytes(),compress_type=zipfile.ZIP_DEFLATED)

if __name__ == '__main__':
    {"prepare":prepare,"package":package}[sys.argv[1]](Path(sys.argv[2]), Path(sys.argv[3]))
