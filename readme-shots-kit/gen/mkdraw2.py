import math,subprocess,sys
out=[]; n=[0]; seg={}; import json
def cap():
    out.append(f"screencap -p /sdcard/f/{n[0]:03d}.png"); n[0]+=1
def interp(pts,step=14):
    r=[pts[0]]
    for a,b in zip(pts,pts[1:]):
        d=math.dist(a,b); k=max(1,int(d//step))
        for i in range(1,k+1): r.append((a[0]+(b[0]-a[0])*i/k,a[1]+(b[1]-a[1])*i/k))
    return r
def stroke(pts):
    pts=interp(pts)
    seg.setdefault(n[0],[]).append([list(map(float,p)) for p in pts])
    out.append(f"input stylus motionevent DOWN {int(pts[0][0])} {int(pts[0][1])}")
    for p in pts[1:]: out.append(f"input stylus motionevent MOVE {int(p[0])} {int(p[1])}")
    out.append(f"input stylus motionevent UP {int(pts[-1][0])} {int(pts[-1][1])}")
def tap(x,y): out.append(f"input tap {x} {y}"); out.append("sleep 2")
def hersh(text,x,y,s):
    r=subprocess.run(['python3','/root/work/strokes.py',text,str(x),str(y),str(s)],capture_output=True,text=True).stdout
    return [[tuple(map(int,p.split(','))) for p in l.split()] for l in r.strip().split('\n')]
out.append("mkdir -p /sdcard/f; rm -f /sdcard/f/*")
cap()
# highlighter over the "Two stages" sentence line
tap(741,1980); cap()
stroke([(92,963),(400,961),(700,964),(968,962)]); cap()
# fountain pen handwriting
tap(201,1980); cap()
for s in hersh("Key idea!",130,1310,100): stroke(s); cap()
# ballpoint: circle around "chloroplasts" and arrow to the note
tap(66,1980); cap()
cx,cy,rx,ry=268,742,78,30
circ=[(cx+rx*math.cos(t/40*2*math.pi*1.08-2.6),cy+ry*math.sin(t/40*2*math.pi*1.08-2.6)) for t in range(41)]
stroke(circ); cap()
stroke([(190,748),(110,780),(62,850),(55,1000),(62,1130),(95,1215)]); cap()
stroke([(95,1215),(98,1170)]); stroke([(95,1215),(60,1195)]); cap()
# underline "glucose" line words
stroke([(866,853),(910,855),(960,852)]); cap()
open(sys.argv[1],'w').write('\n'.join(out)+'\n'); json.dump(seg,open(sys.argv[1]+'.json','w'))
print(n[0],'frames')
