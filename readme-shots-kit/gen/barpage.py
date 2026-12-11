import re,os
L=os.path.expanduser('~/work/luc/package/icons/')
def luc(n):
    s=open(L+n+'.svg').read()
    return ''.join(re.findall(r'<(?:path|rect|circle|line|polyline|polygon)[^>]*/>',s))
def P(*ds): return ''.join(f'<path d="{d}"/>' for d in ds)
PAGE="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"; FOLD="M14 2v6h6"
MORE=P("M4 3h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z","M15 3h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1h-5a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z","M4 14h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1v-5a1 1 0 0 1 1-1z","M17.5 14v7","M14 17.5h7")
names=['Edit PDF','Comment','Highlight','Draw','Fill & Sign','Export']
sub=[0,1,1,0,1,0]
A=[luc(n) for n in ['file-pen-line','message-square-text','highlighter','pen-line','signature','file-output']]
B=[luc(n) for n in ['file-type','message-square-more','baseline','pencil-line','clipboard-pen-line','share']]
# C: own drawings in the app's line style (standing pens like the new Draw bar)
C=[
 P("M11 22H6a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h8l6 6v4",FOLD,"M8 11h6","M11 11v6","M15.5 15h3","M17 15v7","M15.5 22h3"),
 P("M15 18h-5l-4 3v-3H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v9z","M15 18v-2a2 2 0 0 1 2-2h4","M7 8h10","M7 11.5h6"),
 P("M6 10V6.5L11 4v6","M5.5 10h6v9a2 2 0 0 1-2 2h-2a2 2 0 0 1-2-2z","M5.5 13.5h6","M15 8h6","M15 20h6")+'<rect x="14.5" y="11.5" width="7" height="5" rx="1"/>',
 P("M6 10l2.5-7 2.5 7","M5.5 10h6v9a2 2 0 0 1-2 2h-2a2 2 0 0 1-2-2z","M5.5 13.5h6","M14.5 17c1.2-2.5 2.5-2.5 3.2 0s2 2.5 3.3 0"),
 '<rect x="3" y="3" width="5" height="5" rx="1"/>'+P("M4.4 5.6l1 1 1.4-2","M11 5.5h10","M3 21h18","M3.5 17.5c1.5-3.5 3-5.5 4-4.5s-1.5 5 0 5 2.5-3.5 3.5-2.5.5 2.5 2 2 2-1.5 3-1.5"),
 P("M20 13v7a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h6","M11 13 21 3","M15 3h6v6"),
]
def svg(body,c,sz=26): return f'<svg viewBox="0 0 24 24" width="{sz}" height="{sz}" fill="none" stroke="{c}" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">{body}</svg>'
def bar(icons,dark):
    bg,fg,lab=('#1E1E1E','#E3E3E3','#C8C8C8') if dark else ('#FFFFFF','#2B2B2B','#3A3A3A')
    cells=''
    for i,(ic,n) in enumerate(zip(icons+[MORE],names+['More tools'])):
        mark=f'<span class=mk style="border-color:transparent transparent {fg} transparent"></span>' if i<6 and sub[i] else ''
        cells+=f'<div class=c><div class=i>{svg(ic,fg)}{mark}</div><div class=l style="color:{lab}">{n}</div></div>'
    return f'<div class=bar style="background:{bg}"><div class=h style="background:{"#555" if dark else "#CCC"}"></div><div class=row>{cells}</div></div>'
def big(icons,c): return ''.join(f'<div class=bg><div>{svg(ic,c,56)}</div><small>{n}</small></div>' for ic,n in zip(icons,names))
sets=[('A','Now (in the app today)',A),('B','B. Other Lucide icons (same library as the rest of the app)',B),('C','C. Our own drawings in the app\'s line style: Draw and Highlight are standing pens like the new Draw bar',C)]
h='''<!doctype html><html><head><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1"><title>Bottom bar icons</title><style>
body{margin:0;background:#8a8a8a;font-family:Roboto,'Noto Sans Arabic',system-ui,sans-serif;color:#111}
.wrap{max-width:960px;margin:auto;padding:16px}.card{background:#f4f4f4;border-radius:16px;padding:16px;margin-bottom:18px}
h2{margin:0 0 4px;font-size:18px}p{margin:0 0 12px;color:#444;font-size:14px}
.bars{display:flex;gap:14px;flex-wrap:wrap}.bar{width:420px;border-radius:14px;padding:6px 4px 12px;box-shadow:0 1px 3px #0003}
.h{width:36px;height:4px;border-radius:2px;margin:2px auto 10px}.row{display:flex;justify-content:space-around}
.c{display:flex;flex-direction:column;align-items:center;width:58px}.i{position:relative;height:28px}.l{font-size:11px;margin-top:5px;white-space:nowrap}
.mk{position:absolute;right:-4px;bottom:0;border-style:solid;border-width:0 0 6px 6px}
.bigs{display:flex;gap:10px;flex-wrap:wrap;margin-top:14px}.bg{background:#fff;border-radius:12px;padding:12px;text-align:center;width:112px}.bg small{display:block;font-size:12px;color:#555;margin-top:4px}
.top{background:#fff;border-radius:16px;padding:14px 16px;margin-bottom:18px;direction:rtl;font-size:15px}
</style></head><body><div class=wrap><div class=top>الست أيقونات اللي في الشريط تحت الصفحة: الحالية (A) وتصميمين جداد (B و C). أيقونة More tools هي الجديدة في الكل. فاتح وداكن.</div>'''
for k,t,ic in sets:
    h+=f'<div class=card><h2>{t}</h2><div class=bars>{bar(ic,False)}{bar(ic,True)}</div><div class=bigs>{big(ic,"#147AF3")}</div></div>'
h+='</div></body></html>'
open('/mnt/project-files/icons-redesign/bar-icons/index.html','w').write(h)
# before -> after page, same layout as all-tools/page.html
ar=['تحرير PDF','تعليق','تمييز','رسم','تعبئة وتوقيع','تصدير']
def panel(dark):
    bg,fg,sub,ln,acc=('#1E1E1E','#E6E6E6','#9A9A9A','#333','#5AA2FF') if dark else ('#FFFFFF','#222222','#6B6B6B','#ECECEC','#147AF3')
    d='rtl' if dark else 'ltr'; arr='←' if dark else '→'
    head=('قبل ← بعد (داكن، عربي)' if dark else 'Before → after (light, English)')
    cols=f'<div class=r style="border-color:{ln};font-size:12px;color:{sub}"><div class=lab></div><div class=ic>{"قبل" if dark else "Before"}</div><div class=ar></div><div class=ic>B</div><div class=ic>C</div></div>'
    rows=''
    for i in range(6):
        lab=ar[i] if dark else names[i]
        rows+=f'<div class=r style="border-color:{ln}"><div class=lab>{lab}<br><small style="color:{sub}">Bottom bar</small></div><div class=ic style="opacity:.45">{svg(A[i],fg,30)}</div><div class=ar style="color:{sub}">{arr}</div><div class=ic>{svg(B[i],acc,30)}</div><div class=ic>{svg(C[i],acc,30)}</div></div>'
    return f'<div class=p dir="{d}" style="background:{bg};color:{fg}"><h3>{head}</h3>{cols}{rows}</div>'
h2='''<!doctype html><html><head><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1"><title>Bottom bar icons: before and after</title><style>body{margin:0;display:flex;flex-wrap:wrap;align-items:flex-start;gap:16px;padding:16px;background:#888;font-family:Roboto,'Noto Sans Arabic',sans-serif}.p{width:430px;max-width:100%;box-sizing:border-box;padding:12px 18px;border-radius:14px}.r{display:flex;align-items:center;gap:12px;padding:9px 0;border-bottom:1px solid}.lab{flex:1;font-size:15px}.lab small{font-size:11px}.ic{width:40px;display:flex;justify-content:center}.ar{width:16px;text-align:center}h3{margin:6px 0 10px;font-size:16px}.note{width:100%;max-width:892px;background:#fff;border-radius:14px;padding:12px 18px;direction:rtl;font-size:15px;box-sizing:border-box}</style></head><body>
<div class=note>قبل = الأيقونة الحالية في الشريط. B = أيقونات Lucide تانية (نفس مكتبة باقي التطبيق). C = رسمنا إحنا بخط التطبيق، والرسم والتمييز أقلام واقفة زي شريط الرسم الجديد.</div>'''+panel(False)+panel(True)+'<div style="width:100%"></div>'
for k,t,ic in sets[1:]:
    h2+=f'<div class=note style="direction:ltr">{t}<div class=bars style="margin-top:10px">{bar(ic,False)}{bar(ic,True)}</div></div>'
h2=h2.replace('</style>','.bars{display:flex;gap:14px;flex-wrap:wrap}.bar{width:420px;border-radius:14px;padding:6px 4px 12px;box-shadow:0 1px 3px #0003}.h{width:36px;height:4px;border-radius:2px;margin:2px auto 10px}.row{display:flex;justify-content:space-around}.c{display:flex;flex-direction:column;align-items:center;width:58px}.i{position:relative;height:28px}.l{font-size:11px;margin-top:5px;white-space:nowrap}.mk{position:absolute;right:-4px;bottom:0;border-style:solid;border-width:0 0 6px 6px}</style>')
h2+='</body></html>'
open('/mnt/project-files/icons-redesign/bar-icons/index.html','w').write(h2)
