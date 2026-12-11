import sys
sys.argv=['x']; exec(open('/root/work/gen/smooth3.py').read().split('def pens')[0])
W=540
D='/root/work/frames/drag2/'
def L(i): return fit(Image.open(f'{D}{i:03d}.png').convert('RGB').crop((0,136,1080,2340)),W)
seq=[0,1]+list(range(3,17))+[17]
fr=[L(i) for i in seq]; end=L(21)
out=[fr[0]];d=[1200]
out+=fade(fr[0],fr[1],5);d+=[40]*5
out.append(fr[1]);d.append(500)
for k in range(2,len(fr)):
    out+=fade(fr[k-1],fr[k],2);d+=[35,35]
    out.append(fr[k]);d.append(60)
d[-1]=700
out+=fade(fr[-1],end,7);d+=[45]*7
out.append(end);d.append(2200)
out+=fade(end,fr[0],8);d+=[45]*8
save(out,d,'/root/work/out3/pages-drag.gif')
print(len(out))
