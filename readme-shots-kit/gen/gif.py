import sys,glob
from PIL import Image
src,dst,w=sys.argv[1],sys.argv[2],int(sys.argv[3]); top=int(sys.argv[4]) if len(sys.argv)>4 else 0
durs=sys.argv[5] if len(sys.argv)>5 else ''
fs=sorted(glob.glob(src+'/*.png'))
ims=[]
for f in fs:
    im=Image.open(f).convert('RGB'); im=im.crop((0,top,im.width,im.height))
    im=im.resize((w,int(im.height*w/im.width)),Image.LANCZOS); ims.append(im)
d=[int(x) for x in durs.split(',')] if durs else [450]*len(ims)
if len(d)<len(ims): d+= [d[-1]]*(len(ims)-len(d))
d[-1]=max(d[-1],2600)
pal=[im.quantize(colors=128,method=Image.MEDIANCUT,dither=Image.Dither.NONE) for im in ims]
pal[0].save(dst,save_all=True,append_images=pal[1:],duration=d,loop=0,optimize=True)
print(dst, len(ims))
