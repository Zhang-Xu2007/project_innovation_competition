"""Public-domain excerpts, local synthetic rendering. No third-party audio."""
from pathlib import Path
import math,array,wave
out=Path(__file__).parent/'src/main/res/raw'
rate=22050
def render(name,events,beat,timbre):
    length=2+max(t+d for t,d,k in events)*beat
    data=[0.0]*int(rate*length)
    for start,duration,key in events:
        pos=round(start*beat*rate)
        w=math.tau*440*2**((key-69)/12)/rate
        for j in range(int(rate*(duration*beat+.8))):
            t=j/rate
            env=min(1,t/.012)*math.exp(-t*1.6-9*max(0,t-duration*beat))
            data[pos+j]+=env*(math.sin(w*j)+timbre*math.sin(2*w*j)+.09*math.sin(3*w*j))
    scale=26000/max(map(abs,data))
    with wave.open(str(out/('bgm_'+name+'.wav')),'wb') as fp:
        fp.setparams((1,2,rate,0,'NONE',''))
        fp.writeframes(array.array('h',(int(x*scale) for x in data)).tobytes())
# Bach, WTC I, BWV 846, opening 8 bars (1801 edition tradition).
events=[]
for bar,(a,b,c,d,e) in enumerate([(48,52,55,60,64),(48,50,57,62,65),(47,50,55,62,65),(48,52,55,60,64),(48,52,57,64,69),(48,50,54,57,62),(47,50,55,62,67),(47,48,52,55,60)]):
    for j,k in enumerate([a,b,c,d,e,c,d,e]*2):
        events.append((16*bar+j,[8,7,1,1,1,1,1,1][j%8],k))
render("bach",events,.158,.23)
# Beethoven Symphony 9, finale, first two phrases of the Joy theme, transposed to C (1826).
events=[]
for i,line in enumerate(["EEFGGFEDCCDEEDD","EEFGGFEDCCDEDCC"]):
    cursor=i*16
    for k,d in zip(line,[1]*12+[1.5,.5,2]):
        events.append((cursor,d,dict(C=60,D=62,E=64,F=65,G=67)[k]))
        cursor+=d
render("joy",events,.56,.14)
# Traditional French round Frère Jacques, 19th century melody, single voice.
events=[]
cursor=0
for phrase in [[(60,1),(62,1),(64,1),(60,1)],[(64,1),(65,1),(67,2)],[(67,.5),(69,.5),(67,.5),(65,.5),(64,1),(60,1)],[(60,1),(55,1),(60,2)]]:
    for k,d in phrase*2:
        events.append((cursor,d,k));cursor+=d
render("round",events,.51,.34)
