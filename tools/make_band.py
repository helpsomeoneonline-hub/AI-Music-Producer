"""Builds app/src/main/assets/band.bin from the Fluid R3 GM recordings (CC BY 3.0), via github.com/gleitz and paulrosen midi-js-soundfonts.
Mono 32 kHz, 4-bit IMA ADPCM. Layout: "BND1", count(u16), then per sound: name length(u8), name, midi(u8), samples(u32), bytes."""
import subprocess,struct,sys,urllib.request,concurrent.futures as cf,numpy as np
U='https://raw.githubusercontent.com/%s/midi-js-soundfonts/gh-pages/FluidR3_GM/%s-mp3/%s.mp3'
N=['C','Db','D','Eb','E','F','Gb','G','Ab','A','Bb','B']
nm=lambda m:N[m%12]+str(m//12-1)
SET=[('steelpan','steel_drums',range(54,91,3),1.6),('piano','acoustic_grand_piano',range(48,88,3),2.4),('guitar','acoustic_guitar_nylon',range(45,85,3),2.0),
 ('flute','flute',range(60,94,3),2.4),('violin','violin',range(55,89,3),2.4),('trumpet','trumpet',range(54,85,3),2.2),('sax','tenor_sax',range(48,82,3),2.2),('marimba','marimba',range(54,91,3),1.0),
 ('epiano','electric_piano_1',range(48,80,4),2.4),('strings','string_ensemble_1',range(48,80,4),2.8),('organ','drawbar_organ',range(48,80,4),1.2),('bass','electric_bass_finger',range(28,54,3),1.8)]
KIT=[36,37,38,39,42,46,49,54,56,63,64,70]
JOBS=[(a,b,m,s,'gleitz') for a,b,r,s in SET for m in r]+[('kit','percussion',m,2.0 if m==49 else .6,'paulrosen') for m in KIT]
R=32000
def get(j):
    a,b,m,secs,who=j
    for k in range(4):
        try: d=urllib.request.urlopen(U%(who,b,nm(m)),timeout=30).read();break
        except Exception as e: err=e
    else: raise SystemExit(f'{a} {m} {err}')
    x=np.frombuffer(subprocess.run(['ffmpeg','-v','error','-i','-','-ac','1','-ar',str(R),'-f','s16le','-'],input=d,capture_output=True).stdout,'<i2')/32768
    p=abs(x).max(); i=int(np.argmax(abs(x)>p*.03)); x=x[max(0,i-32):][:int(secs*R)].copy()
    f=min(len(x)//4,int(.25*R)); x[-f:]*=np.linspace(1,0,f); return a,m,x
IDX=[-1,-1,-1,-1,2,4,6,8]*2
ST=[7,8,9,10,11,12,13,14,16,17,19,21,23,25,28,31,34,37,41,45,50,55,60,66,73,80,88,97,107,118,130,143,157,173,190,209,230,253,279,307,337,371,408,449,494,544,598,658,724,796,876,963,1060,1166,1282,1411,1552,1707,1878,2066,2272,2499,2749,3024,3327,3660,4026,4428,4871,5358,5894,6484,7132,7845,8630,9493,10442,11487,12635,13899,15289,16818,18500,20350,22385,24623,27086,29794,32767]
def adpcm(x):
    s=(np.clip(x,-1,1)*32000).astype(int); p=0;k=0;o=bytearray();h=0
    for n,v in enumerate(s):
        st=ST[k];d=int(v)-p;c=0
        if d<0:c=8;d=-d
        q=st>>3
        if d>=st:c|=4;d-=st;q+=st
        if d>=st>>1:c|=2;d-=st>>1;q+=st>>1
        if d>=st>>2:c|=1;q+=st>>2
        p=max(-32768,min(32767,p-q if c&8 else p+q));k=max(0,min(88,k+IDX[c]))
        if n&1:o.append(h|c<<4)
        else:h=c
    if len(s)&1:o.append(h)
    return bytes(o)
got=list(cf.ThreadPoolExecutor(8).map(get,JOBS)); loud={}
for a,m,x in got: loud.setdefault(a,[]).append(np.sqrt((x[:R//2]**2).mean()))
out=b'BND1'+struct.pack('<H',len(got))
for a,m,x in got:
    # Even out notes within an instrument, but leave the drum kit's own balance alone.
    r=np.sqrt((x[:R//2]**2).mean()); g=min(.9/abs(x).max(),(.14/r) if a!='kit' else .8/max(abs(y).max() for b,_,y in got if b=='kit'))
    out+=bytes([len(a)])+a.encode()+bytes([m])+struct.pack('<I',len(x))+adpcm(x*g)
open(sys.argv[1],'wb').write(out); print(len(got),'sounds',len(out),'bytes'); print({a:round(len([1 for g in got if g[0]==a])) for a in loud}); print([(a,m,round(len(x)/R,2)) for a,m,x in got][::9])
