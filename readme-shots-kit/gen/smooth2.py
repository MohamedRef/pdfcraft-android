import json, math, numpy as np
from PIL import Image, ImageDraw, ImageFont
W=400
FONT=ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf',17)
def fit(im,w=W,h=None):
    im=im.convert('RGB'); r=w/im.width; im=im.resize((w,int(im.height*r)),Image.LANCZOS)
    if h: 
        c=Image.new('RGB',(w,h),(16,18,22)); c.paste(im,(0,(h-im.height)//2)); im=c
    return im
def fade(a,b,n=8):
    return [Image.blend(a,b,(i+1)/(n+1)) for i in range(n)]
def save(frames,durs,path):
    # shared palette from a few key frames for stable colours
    pal=frames[-1].quantize(colors=192,method=Image.MEDIANCUT)
    q=[f.quantize(palette=pal,dither=Image.Dither.NONE) for f in frames]
    q[0].save(path,save_all=True,append_images=q[1:],duration=durs,loop=0,optimize=False,disposal=1)

def pens():
    fr=[Image.open(f'/root/work/frames/pens2/{i:03d}.png').convert('RGB').crop((0,135,1080,2340)) for i in range(22)]
    seg={int(k):v for k,v in json.load(open('/tmp/d2.sh.json')).items()}
    top=135; out=[];d=[]
    out.append(fit(fr[0]));d.append(900)
    for k in range(1,22):
        a=np.asarray(fr[k-1]).astype(np.int16); b=np.asarray(fr[k]).astype(np.int16)
        if k in seg:
            diff=np.abs(a-b).sum(2)>30
            ys,xs=np.nonzero(diff)
            pts=np.array([p for s in seg[k] for p in s]); pts[:,1]-=top
            # order each changed pixel by its nearest path point
            order=np.zeros(len(xs))
            for i0 in range(0,len(xs),20000):
                dx=xs[i0:i0+20000,None]-pts[None,:,0]; dy=ys[i0:i0+20000,None]-pts[None,:,1]
                order[i0:i0+20000]=np.argmin(dx*dx+dy*dy,axis=1)
            steps=max(3,min(10,len(pts)//6))
            for s in range(1,steps+1):
                cut=len(pts)*s/steps
                m=order<cut
                f=a.copy(); f[ys[m],xs[m]]=b[ys[m],xs[m]]
                out.append(fit(Image.fromarray(f.astype(np.uint8))));d.append(45)
            d[-1]=160
        else:
            out.append(fit(fr[k]));d.append(500)
    d[-1]=2800
    save(out,d,'/root/work/out2/pens.gif')

def label(im,text):
    im=im.copy(); dr=ImageDraw.Draw(im)
    tw=dr.textlength(text,font=FONT); x=(im.width-tw)/2; y=im.height-40
    dr.rounded_rectangle((x-12,y-6,x+tw+12,y+26),radius=14,fill=(20,24,32))
    dr.text((x,y),text,font=FONT,fill='white'); return im

def scanner():
    H=533
    photo=fit(Image.open('/root/work/demo/meeting-photo.jpg'),W,H)
    s=[0.14151797,0.11871328,0.87041396,0.14966008,0.9082136,0.887377,0.093959,0.85337037]
    ph=Image.open('/root/work/demo/meeting-photo.jpg'); r=W/ph.width; oy=(H-int(ph.height*r))//2
    q=[(s[i]*W,s[i+1]*ph.height*r+oy) for i in range(0,8,2)]
    out=[];d=[]
    out.append(label(photo,'Photo'));d.append(1100)
    # outline drawn around the page
    per=[q[0],q[1],q[2],q[3],q[0]]
    for t in range(1,13):
        im=photo.copy(); dr=ImageDraw.Draw(im); L=t/12*4
        pts=[per[0]]
        for i in range(4):
            if L>=i+1: pts.append(per[i+1])
            elif L>i: f=L-i; pts.append((per[i][0]+(per[i+1][0]-per[i][0])*f,per[i][1]+(per[i+1][1]-per[i][1])*f))
        dr.line(pts,fill=(0,200,150),width=4)
        if t==12:
            for p in q: dr.ellipse((p[0]-7,p[1]-7,p[0]+7,p[1]+7),outline=(0,200,150),width=3,fill='white')
        out.append(label(im,'Page found by the scanner') if t==12 else im);d.append(40)
    d[-1]=1100
    looks=[('straight','Straightened'),('pro','Pro Scan'),('color','Color Boost'),('shadows','Remove Shadows'),('bw','B&W')]
    prev=out[-1]
    for n,t in looks:
        im=fit(Image.open(f'/root/work/scanout/{n}.png'),W,H)
        out+=fade(prev,im,8);d+=[45]*8
        im=label(im,t); out.append(im);d.append(1300 if n!='pro' else 1800); prev=im
    out+=fade(prev,out[0],8);d+=[45]*8
    save(out,d,'/root/work/out2/scanner.gif')

def arabic():
    fr=[fit(Image.open(f'/root/work/frames/ar2/{i:02d}.png'),W) for i in range(1,7)]
    out=[];d=[]
    for i,f in enumerate(fr):
        if i: out+=fade(fr[i-1],f,7); d+=[45]*7
        out.append(f); d.append(1400)
    out+=fade(fr[-1],fr[0],7); d+=[45]*7
    save(out,d,'/root/work/out2/arabic.gif')
import sys
for f in sys.argv[1:]: globals()[f]()
