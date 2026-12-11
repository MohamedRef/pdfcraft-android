import sys
from PIL import Image
im=Image.open(sys.argv[1]).convert('RGB'); w,h=im.size
top=0
while top<300 and all(sum(im.getpixel((x,top)))<30 for x in (10,540,1070)): top+=1
im.crop((0,top,w,h)).save(sys.argv[2]); print(top, im.crop((0,top,w,h)).size)
