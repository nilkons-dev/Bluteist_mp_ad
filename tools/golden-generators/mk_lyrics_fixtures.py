# Hand-built USLT / APE lyrics fixtures (run inside native/tests/fixtures/lyrics). ffmpeg only writes FLAC/Ogg/MP4 lyrics.
import subprocess, struct
subprocess.run(["ffmpeg","-hide_banner","-loglevel","error","-y","-f","lavfi","-i","sine=duration=1","-c:a","libmp3lame","-map_metadata","-1","-write_id3v2","0","-write_xing","0","_bare.mp3"],check=True)
bare=open("_bare.mp3","rb").read()
def ss(n): return bytes([(n>>21)&0x7f,(n>>14)&0x7f,(n>>7)&0x7f,n&0x7f])
def enc_text(e,s):
    return {0:lambda:s.encode("latin-1"),1:lambda:b"\xff\xfe"+s.encode("utf-16-le"),2:lambda:s.encode("utf-16-be"),3:lambda:s.encode("utf-8")}[e]()
def term(e): return b"\0\0" if e in(1,2) else b"\0"
def uslt(e,desc,txt,lang=b"eng"): return bytes([e])+lang+enc_text(e,desc)+term(e)+enc_text(e,txt)
def frame(ver,fid,p,fl=0):
    sz=ss(len(p)) if ver==4 else struct.pack(">I",len(p))
    return fid.encode()+sz+struct.pack(">H",fl)+p
def tag(ver,frames): b=b"".join(frames); return b"ID3"+bytes([ver,0,0])+ss(len(b))+b
L="[00:01.00] Hello <00:01.20>world\n[00:05.5]  second  [00:06.00] x\nno stamp\n[01:02.345]third"
P="plain one\nplain two"
for ver in (3,4):
    for e in ((0,1,3) if ver==3 else (0,1,2,3)):
        for n,t in (("lrc",L),("plain",P)):
            open(f"u_v{ver}_e{e}_{n}.mp3","wb").write(tag(ver,[frame(ver,"USLT",uslt(e,"",t))])+bare)
    open(f"u_v{ver}_desc.mp3","wb").write(tag(ver,[frame(ver,"USLT",uslt(0,"d",P)),frame(ver,"USLT",uslt(0,"",L))])+bare)
    open(f"u_v{ver}_two.mp3","wb").write(tag(ver,[frame(ver,"USLT",uslt(0,"a","[00:01.00]a")),frame(ver,"USLT",uslt(3,"b","[00:02.00]b"))])+bare)
    open(f"u_v{ver}_noterm.mp3","wb").write(tag(ver,[frame(ver,"USLT",bytes([0])+b"eng"+b"desc")])+bare)
def ape(items):
    its=b"".join(struct.pack("<II",len(v),fl)+k.encode()+b"\0"+v for k,v,fl in items)
    return its+b"APETAGEX"+struct.pack("<IIII",2000,len(its)+32,len(items),0)+b"\0"*8
open("p_ape_lrc.mp3","wb").write(bare+ape([("Lyrics",L.encode(),0)]))
open("p_ape_lower.mp3","wb").write(bare+ape([("lyrics",L.encode(),0)]))
open("p_ape_plain.mp3","wb").write(bare+ape([("Lyrics",P.encode(),0)]))
import os; os.remove("_bare.mp3")
