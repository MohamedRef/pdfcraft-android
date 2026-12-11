import sys,re,cmarkgfm
from cmarkgfm.cmark import Options
md=open(sys.argv[1]).read()
html=cmarkgfm.github_flavored_markdown_to_html(md,options=Options.CMARK_OPT_UNSAFE)
def alert(m):
    kind=m.group(1).lower(); body=m.group(2)
    return f'<div class="markdown-alert markdown-alert-{kind}"><p class="markdown-alert-title">{kind.title()}</p>{body}</div>'
html=re.sub(r'<blockquote>\s*<p>\[!(NOTE|TIP|WARNING|IMPORTANT)\]\s*(.*?)</blockquote>',lambda m:alert(type('m',(),{'group':lambda s,i:[None,m.group(1),'<p>'+m.group(2)][i]})()),html,flags=re.S)
# heading anchors like GitHub
def slug(t):
    t=re.sub(r'<[^>]+>','',t).strip().lower(); t=re.sub(r'[^\w\- ]','',t); return t.replace(' ','-')
html=re.sub(r'<h([1-6])>(.*?)</h\1>',lambda m:f'<h{m.group(1)} id="{slug(m.group(2))}">{m.group(2)}</h{m.group(1)}>',html)
page=f'''<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>PdfCraft README preview</title>
<meta name="claude:search" content="A preview of the PdfCraft for Android GitHub README, rendered the way GitHub shows it, before it is published. It shows the project's hero, animated demos, features, comparison table, install and build steps.">
<link rel="stylesheet" href="https://cdnjs.cloudflare.com/ajax/libs/github-markdown-css/5.8.1/github-markdown.min.css">
<style>
:root{{color-scheme:light dark}}
body{{margin:0;background:light-dark(#f6f8fa,#010409)}}
.bar{{position:sticky;top:0;z-index:2;font:14px/1.4 system-ui,sans-serif;background:light-dark(#fff8c5,#3b2e00);color:light-dark(#4d2d00,#f2cc60);padding:10px 16px;text-align:center;direction:rtl}}
.frame{{max-width:1012px;margin:24px auto;background:light-dark(#fff,#0d1117);border:1px solid light-dark(#d0d7de,#30363d);border-radius:6px}}
.fh{{font:600 14px system-ui,sans-serif;padding:12px 16px;border-bottom:1px solid light-dark(#d0d7de,#30363d);color:light-dark(#1f2328,#e6edf3)}}
.markdown-body{{padding:32px clamp(16px,4vw,40px)}}
.markdown-alert{{padding:8px 16px;margin-bottom:16px;border-left:.25em solid #0969da}}
.markdown-alert-title{{font-weight:600;color:#0969da;margin-bottom:4px}}
@media(max-width:600px){{.frame{{margin:0;border-radius:0}}}}
</style></head><body>
<div class="bar">معاينة للـ README الجديد زي ما GitHub هيعرضه. لسه متنشرش على GitHub.</div>
<div class="frame"><div class="fh">README.md</div><article class="markdown-body">{html}</article></div>
</body></html>'''
m={'UI-Kotlin':'ui','min-Android':'min','target-Android':'target','license-MIT%20OR':'license2','status-stable':'status','v/release':'release','downloads/':'downloads','stars/':'stars','Android-10':'android','engine-Rust':'engine','license-MIT':'license','get-it-on-github':'gh.png','badge_obtainium':'obt.png'}
def rep(mo):
    u=mo.group(1)
    for k,v in m.items():
        if k in u: return 'src="ext/'+(v if '.' in v else v+'.svg')+'"'
    return mo.group(0)
page=re.sub(r'src="(https://[^"]*)"',rep,page)
page=page.replace('لسه متنشرش على GitHub.','لسه متنشرش على GitHub. (الشارات فوق نسخة ثابتة للمعاينة؛ على GitHub هتتحدث لوحدها.)')
open(sys.argv[2],'w').write(page)
