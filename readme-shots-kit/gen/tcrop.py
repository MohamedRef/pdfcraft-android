import sys
from PIL import Image
im=Image.open(sys.argv[1]).convert('RGB'); w,h=im.size
x0=0
while x0<400 and sum(im.getpixel((x0,900)))<30: x0+=1
# taskbar: scan up from bottom at x=1700 until colour changes from taskbar colour
c=im.getpixel((1700,h-5)); y1=h-5
while y1>1200 and sum(abs(a-b) for a,b in zip(im.getpixel((1700,y1)),c))<12 and sum(abs(a-b) for a,b in zip(im.getpixel((200+x0,y1)),im.getpixel((200+x0,h-5))))<12: y1-=1
out=im.crop((x0,0,w,y1+1)); out=out.resize((1280,round(out.height*1280/out.width)),Image.LANCZOS)
out.save(sys.argv[2]); print(x0,y1,out.size)
