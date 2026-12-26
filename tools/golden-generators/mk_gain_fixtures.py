import subprocess, struct, os, itertools
def ff(out, *args):
    subprocess.run(["ffmpeg","-hide_banner","-loglevel","error","-y","-f","lavfi","-i","sine=frequency=440:duration=1",*args,out],check=True)
vals = ["-6.50 dB","+3.2 dB","-6.5","0.5","abc","","-6.5 DB"," -6.5 dB","-6.50  dB","1e1 dB","Infinity dB","-3 dB extra","0","-0.0 dB","12.5dB","  "]
# --- ffmpeg-native containers
for i,v in enumerate(vals):
    for ext,codec in [("mp3",["-c:a","libmp3lame","-id3v2_version","3"]),("mp3",["-c:a","libmp3lame","-id3v2_version","4"]),("flac",["-c:a","flac"]),("ogg",["-c:a","libvorbis"]),("opus",["-c:a","libopus"])]:
        tag=("v4" if "4" in codec else "v3") if ext=="mp3" else ""
        ff(f"f{i}_{ext}{tag}.{ext}", *codec, "-metadata", f"REPLAYGAIN_TRACK_GAIN={v}")
# lowercase key + album-only + both
ff("k_lower.flac","-c:a","flac","-metadata","replaygain_track_gain=-1.5 dB")
ff("k_album.flac","-c:a","flac","-metadata","REPLAYGAIN_ALBUM_GAIN=-1.5 dB")
ff("k_none.mp3","-c:a","libmp3lame")
# --- bare mp3 audio (no tags) for hand-built wrappers
ff("_bare.mp3","-c:a","libmp3lame","-map_metadata","-1","-write_id3v2","0","-write_xing","0","-id3v2_version","3")
bare=open("_bare.mp3","rb").read()
if bare[:3]==b"ID3":
    n=((bare[6]&0x7f)<<21)|((bare[7]&0x7f)<<14)|((bare[8]&0x7f)<<7)|(bare[9]&0x7f); bare=bare[10+n:]
def ss(n): return bytes([(n>>21)&0x7f,(n>>14)&0x7f,(n>>7)&0x7f,n&0x7f])
def enc_text(enc,s):
    if enc==0: return s.encode("latin-1")
    if enc==1: return b"\xff\xfe"+s.encode("utf-16-le")
    if enc==2: return s.encode("utf-16-be")
    return s.encode("utf-8")
def term(enc): return b"\0\0" if enc in(1,2) else b"\0"
def txxx(enc,desc,val): return bytes([enc])+enc_text(enc,desc)+term(enc)+enc_text(enc,val)
def unsync(b):
    o=bytearray()
    for i,x in enumerate(b):
        o.append(x)
        if x==0xff and (i+1==len(b) or b[i+1]>=0xe0 or b[i+1]==0): o.append(0)
    return bytes(o)
def frame(ver,fid,payload,flags=0):
    if ver==2: return fid.encode()+len(payload).to_bytes(3,"big")+payload
    sz=ss(len(payload)) if ver==4 else struct.pack(">I",len(payload))
    return fid.encode()+sz+struct.pack(">H",flags)+payload
def tag(ver,frames,flags=0,pad=0,ext=b""):
    body=ext+b"".join(frames)+b"\0"*pad
    if flags&0x80 and ver<4: body=unsync(body)
    return b"ID3"+bytes([ver,0,flags])+ss(len(body))+body
n=0
def put(name,data):
    open(name,"wb").write(data)
for ver in (2,3,4):
    fid="TXX" if ver==2 else "TXXX"
    for enc in (0,1,2,3):
        if ver<4 and enc>=2 and ver==2: pass
        for v in ("-6.50 dB","+2 dB","0.7"):
            put(f"h_id3v2{ver}_e{enc}_{v.replace(' ','_').replace('+','p')}.mp3", tag(ver,[frame(ver,"TIT2" if ver>2 else "TT2",bytes([0])+b"T"),frame(ver,fid,txxx(enc,"REPLAYGAIN_TRACK_GAIN",v))])+bare)
    # extras
    put(f"h_id3v2{ver}_lowerkey.mp3", tag(ver,[frame(ver,fid,txxx(0,"replaygain_track_gain","-2 dB"))])+bare)
    put(f"h_id3v2{ver}_dup.mp3", tag(ver,[frame(ver,fid,txxx(0,"REPLAYGAIN_TRACK_GAIN","-1 dB")),frame(ver,fid,txxx(0,"REPLAYGAIN_TRACK_GAIN","-9 dB"))])+bare)
    put(f"h_id3v2{ver}_other.mp3", tag(ver,[frame(ver,fid,txxx(0,"REPLAYGAIN_ALBUM_GAIN","-1 dB")),frame(ver,fid,txxx(0,"FOO","-9 dB"))])+bare)
    put(f"h_id3v2{ver}_pad.mp3", tag(ver,[frame(ver,fid,txxx(0,"REPLAYGAIN_TRACK_GAIN","-4 dB"))],pad=64)+bare)
    put(f"h_id3v2{ver}_unsync.mp3", tag(ver,[frame(ver,fid,txxx(0,"REPLAYGAIN_TRACK_GAIN","-4 dB")),frame(ver,"APIC" if ver>2 else "PIC",b"\0"+b"\xff\xfb\xff\x00"*10)],flags=0x80)+bare)
    put(f"h_id3v2{ver}_after_other.mp3", tag(ver,[frame(ver,"APIC" if ver>2 else "PIC",b"\0"*500),frame(ver,fid,txxx(0,"REPLAYGAIN_TRACK_GAIN","-5 dB"))])+bare)
    put(f"h_id3v2{ver}_nullval.mp3", tag(ver,[frame(ver,fid,bytes([0])+b"REPLAYGAIN_TRACK_GAIN\0-3 dB\0")])+bare)
    put(f"h_id3v2{ver}_noterm.mp3", tag(ver,[frame(ver,fid,bytes([0])+b"REPLAYGAIN_TRACK_GAIN")])+bare)
ext3=struct.pack(">I",6)+b"\0\0"+struct.pack(">I",0)
put("h_id3v23_ext.mp3", tag(3,[frame(3,"TXXX",txxx(0,"REPLAYGAIN_TRACK_GAIN","-8 dB"))],flags=0x40,ext=ext3)+bare)
ext4=ss(6)+b"\x01\x00"
put("h_id3v24_ext.mp3", tag(4,[frame(4,"TXXX",txxx(0,"REPLAYGAIN_TRACK_GAIN","-8 dB"))],flags=0x40,ext=ext4)+bare)
# --- APEv2 footer
def ape(items, header=False):
    its=b""
    for k,v,fl in items:
        its+=struct.pack("<II",len(v),fl)+k.encode()+b"\0"+v
    size=len(its)+32
    foot=b"APETAGEX"+struct.pack("<IIII",2000,size,len(items),0x80000000 if header else 0)+b"\0"*8
    return its+foot
for v in ("-6.5 dB","+1.25 dB","0.25"):
    put(f"a_ape_{v.replace(' ','_').replace('+','p')}.mp3", bare+ape([("TITLE",b"x",0),("REPLAYGAIN_TRACK_GAIN",v.encode(),0)]))
put("a_ape_lower.mp3", bare+ape([("replaygain_track_gain",b"-3 dB",0)]))
put("a_ape_binary.mp3", bare+ape([("REPLAYGAIN_TRACK_GAIN",b"-3 dB",2)]))
id3v1=b"TAG"+b"\0"*125
put("a_ape_v1.mp3", bare+ape([("REPLAYGAIN_TRACK_GAIN",b"-7 dB",0)])+id3v1)
put("a_ape_and_id3.mp3", tag(3,[frame(3,"TXXX",txxx(0,"REPLAYGAIN_TRACK_GAIN","-1 dB"))])+bare+ape([("REPLAYGAIN_TRACK_GAIN",b"-9 dB",0)]))
put("a_id3v1_only.mp3", bare+id3v1)
# --- MP4
ff("_m.m4a","-c:a","aac","-map_metadata","-1","-fflags","+bitexact","-flags:a","+bitexact")
m=open("_m.m4a","rb").read()
def boxes(d):
    p=0;o=[]
    while p+8<=len(d):
        s=struct.unpack(">I",d[p:p+4])[0]; t=d[p+4:p+8]; o.append((t,p,s)); p+=s
    return o
def bx(t,b): return struct.pack(">I",8+len(b))+t+b
def item(mean,name,val,ty=1):
    return bx(b"----", bx(b"mean",b"\0\0\0\0"+mean.encode())+bx(b"name",b"\0\0\0\0"+name.encode())+bx(b"data",bytes([0,0,0,ty])+b"\0\0\0\0"+val))
def with_ilst(items, wrap="udta"):
    ilst=bx(b"ilst",b"".join(items)); meta=bx(b"meta",b"\0\0\0\0"+bx(b"hdlr",b"\0"*8+b"mdir"+b"\0"*13)+ilst)
    return bx(b"udta",meta) if wrap=="udta" else meta
tb=boxes(m); mo=[b for b in tb if b[0]==b"moov"][0]
assert mo[1]+mo[2]==len(m) or True
def mk(name,items,wrap="udta"):
    add=with_ilst(items,wrap)
    new_moov=struct.pack(">I",mo[2]+len(add))+m[mo[1]+4:mo[1]+mo[2]]+add
    put(name,m[:mo[1]]+new_moov+m[mo[1]+mo[2]:])
# moov must be last for offsets to stay valid; check
print("moov last:", mo[1]+mo[2]==len(m), [b[0] for b in tb])
for i,v in enumerate(["-6.50 dB","+3.2 dB","0.5","-6.5","abc"]):
    mk(f"m_rg{i}.m4a",[item("com.apple.iTunes","replaygain_track_gain",v.encode())])
mk("m_upper.m4a",[item("com.apple.iTunes","REPLAYGAIN_TRACK_GAIN",b"-2 dB")])
mk("m_meta_in_moov.m4a",[item("com.apple.iTunes","replaygain_track_gain",b"-2 dB")],wrap="meta")
mk("m_other_mean.m4a",[item("org.foo","replaygain_track_gain",b"-2 dB")])
mk("m_album.m4a",[item("com.apple.iTunes","replaygain_album_gain",b"-2 dB")])
mk("m_dup.m4a",[item("com.apple.iTunes","replaygain_track_gain",b"-1 dB"),item("com.apple.iTunes","replaygain_track_gain",b"-8 dB")])
mk("m_type0.m4a",[item("com.apple.iTunes","replaygain_track_gain",b"-2 dB",0)])
# FLAC + ID3 prefix, other junk
ff("_f.flac","-c:a","flac","-metadata","REPLAYGAIN_TRACK_GAIN=-5 dB")
put("x_id3_flac.flac", tag(3,[frame(3,"TXXX",txxx(0,"REPLAYGAIN_TRACK_GAIN","-1 dB"))])+open("_f.flac","rb").read())
put("x_empty.mp3", b"")
put("x_garbage.mp3", bytes(range(256))*10)
put("x_truncated_id3.mp3", tag(3,[frame(3,"TXXX",txxx(0,"REPLAYGAIN_TRACK_GAIN","-1 dB"))])[:30])
for f in ("_bare.mp3","_m.m4a","_f.flac"): os.remove(f)
print(len(os.listdir(".")))
