"""Only reusable, public stills. No device input or personal media."""
import hashlib, urllib.request, urllib.parse, time, pathlib
# Wikimedia Commons originals, CC0 or public domain.
files = {
 "flag":"Us flag in the wind.jpg",
 "house":"White house, night view.jpg",
 "portico":"White House.jpg",
 "ink":"Pen-writing.jpg",
 "pen":"Bouder Fountain pen.jpg",
 "clock":"Hand watch clock face.jpg",
 "gears":"Elgin watch back opened.jpg",
 "sky":"Milad tower in iran.jpg",
 "tricolor":"National Flag of Iran.jpg",
 "plant":"Perrynuclearpowerplant.jpg",
 "grid":"Electric transmission power tower.jpg",
 "coast":"Mutrah Fort, Corniche.jpg",
 "room":"Empty Chairs.jpg"
}
for key, name in files.items():
    file=name.replace(" ","_")
    path=hashlib.md5(file.encode(),usedforsecurity=False).hexdigest()
    url="https://upload.wikimedia.org/wikipedia/commons/"+path[:1]+"/"+path[:2]+"/"+urllib.parse.quote(file,safe="(),")
    try:
        req=urllib.request.Request(url,headers={"User-Agent":"AstraPhotoRegression/1.0 (https://github.com/slearn957-design/Glowmotion-1.01)"})
        with urllib.request.urlopen(req,timeout=16) as r:
            b=r.read(26*1024*1024)
        assert b[:2]==b'\xff\xd8' and len(b)<26*1024*1024
        pathlib.Path("out/assets/"+key+".jpg").write_bytes(b)
        print(key,len(b),flush=True)
    except Exception as e:
        print(key,str(e),flush=True)
    time.sleep(.55)
