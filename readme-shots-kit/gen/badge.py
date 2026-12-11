import sys
def w(t): return int(len(t)*6.6+10)
def badge(l,r,c,out):
    a,b=w(l),w(r)
    s=f'''<svg xmlns="http://www.w3.org/2000/svg" width="{a+b}" height="20"><linearGradient id="g" x2="0" y2="100%"><stop offset="0" stop-color="#bbb" stop-opacity=".1"/><stop offset="1" stop-opacity=".1"/></linearGradient><clipPath id="r"><rect width="{a+b}" height="20" rx="3"/></clipPath><g clip-path="url(#r)"><rect width="{a}" height="20" fill="#555"/><rect x="{a}" width="{b}" height="20" fill="{c}"/><rect width="{a+b}" height="20" fill="url(#g)"/></g><g fill="#fff" text-anchor="middle" font-family="Verdana,Geneva,DejaVu Sans,sans-serif" font-size="11"><text x="{a/2}" y="14">{l}</text><text x="{a+b/2}" y="14">{r}</text></g></svg>'''
    open(out,'w').write(s)
d=sys.argv[1]
badge('UI','Kotlin · Jetpack Compose','#007ec6',d+'/ui.svg')
badge('min','Android 10 (API 29)','#007ec6',d+'/min.svg')
badge('target','Android 16 (API 36)','#007ec6',d+'/target.svg')
badge('license','MIT OR Apache-2.0','#007ec6',d+'/license2.svg')
badge('status','stable','#9cf',d+'/status.svg')
