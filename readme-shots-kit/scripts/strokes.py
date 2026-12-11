# usage: strokes.py "text" x0 y0 scale  -> prints strokes as lines "x,y x,y ..."
import sys
from HersheyFonts import HersheyFonts
f=HersheyFonts(); f.load_default_font('cursive'); f.normalize_rendering(int(float(sys.argv[4])))
segs=list(f.lines_for_text(sys.argv[1]))
x0,y0=float(sys.argv[2]),float(sys.argv[3])
strokes=[]
for (a,b) in segs:
    if strokes and strokes[-1][-1]==a: strokes[-1].append(b)
    else: strokes.append([a,b])
for s in strokes:
    print(' '.join(f"{int(x0+p[0])},{int(y0-p[1])}" for p in s))
