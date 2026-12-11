import sys
from pypdf import PdfReader, PdfWriter
from pypdf.generic import (DictionaryObject, NameObject, ArrayObject, FloatObject, NumberObject,
    TextStringObject, BooleanObject, DecodedStreamObject)
from pypdf.annotations import Highlight, Rectangle, Ellipse, FreeText, Line, Text, Polygon
w=PdfWriter(clone_from='showcase.pdf')
w.append('form.pdf')
P=11
def A(**k): return DictionaryObject({NameObject('/'+a): b for a,b in k.items()})
def arr(*v): return ArrayObject([FloatObject(x) for x in v])
def S(s): return TextStringObject(s)
def u2y(u): return 792-u*0.24
def quad(x0,x1,base,h=11):
    y0=base-2.5; y1=y0+h
    return arr(x0,y1,x1,y1,x0,y0,x1,y0), arr(x0,y0,x1,y1)
def markup(sub,x0u,x1u,bu,col,title='PdfCraft Reviewer'):
    q,r=quad(x0u*0.24,x1u*0.24,u2y(bu))
    a=A(Type=NameObject('/Annot'),Subtype=NameObject(sub),Rect=r,QuadPoints=q,C=arr(*col),T=S(title),
        M=S("D:20261011100000Z"),CA=FloatObject(0.6 if sub=='/Highlight' else 1))
    w.add_annotation(P,a)
markup('/Highlight',255,845,906,(1,0.85,0.2))
markup('/Underline',255,932,984,(0.1,0.4,0.9))
markup('/StrikeOut',255,759,1062,(0.85,0.1,0.1))
markup('/Squiggly',578,999,1181,(0.9,0.2,0.4))
# review canvas shapes
def shape(sub,rect,col,**k):
    a=A(Type=NameObject('/Annot'),Subtype=NameObject(sub),Rect=arr(*rect),C=arr(*col),T=S('Layout Editor'),
        BS=A(W=NumberObject(2)),**k); w.add_annotation(P,a)
shape('/Square',(345,430,420,480),(0.1,0.6,0.5),IC=arr(0.8,0.95,0.9))
shape('/Circle',(440,430,520,485),(0.9,0.5,0.1),IC=arr(1,0.9,0.75))
ink=[]
import math
for i in range(40):
    x=350+i*4.2; y=360+8*math.sin(i/2.2); ink+= [x,y]
shape('/Ink',(345,345,525,375),(0.85,0.2,0.2),InkList=ArrayObject([arr(*ink)]))
shape('/Line',(345,395,525,415),(0.2,0.2,0.4),L=arr(350,400,520,410),LE=ArrayObject([NameObject('/None'),NameObject('/OpenArrow')]))
shape('/Polygon',(350,500,410,560),(0.2,0.4,0.8),Vertices=arr(380,558,408,543,408,515,380,500,352,515,352,543),IC=arr(0.8,0.88,1))
shape('/FreeText',(345,580,525,610),(1,0.97,0.8),Contents=S('FreeText: typed straight onto the page.'),DA=S('/Helv 9 Tf 0 0 1 rg'))
# sticky note with replies
note=A(Type=NameObject('/Annot'),Subtype=NameObject('/Text'),Rect=arr(540,600,560,620),C=arr(1,0.8,0.2),
    T=S('PdfCraft Reviewer'),Contents=S('Sticky notes hold threaded discussions. This one has two replies.'),
    Name=NameObject('/Comment'),M=S("D:20261011100000Z"),NM=S('note-1'))
ref=w.add_annotation(P,note)
for who,txt in [('Layout Editor','Agreed - and the appearance stream draws the icon, so every viewer shows the same thing.'),
                ('PdfCraft Reviewer','Good. Keeping it.')]:
    rep=A(Type=NameObject('/Annot'),Subtype=NameObject('/Text'),Rect=arr(540,600,560,620),T=S(who),Contents=S(txt),
        IRT=ref.indirect_reference if hasattr(ref,'indirect_reference') and ref.indirect_reference else ref,
        F=NumberObject(32),M=S("D:20261011110000Z"))
    w.add_annotation(P,rep)
# form on the last page
FP=len(w.pages)-1; page=w.pages[FP]
fields=ArrayObject()
def field(name,ft,rect,**k):
    f=A(Type=NameObject('/Annot'),Subtype=NameObject('/Widget'),FT=NameObject(ft),T=S(name),Rect=arr(*rect),F=NumberObject(4),**k)
    ref=w._add_object(f); page.setdefault(NameObject('/Annots'),ArrayObject()).append(ref); fields.append(ref)
def box(left,top,wd,ht): return (left,792-top-ht,left+wd,792-top)
field('name','/Tx',box(61,180,230,20),DA=S('/Helv 10 Tf 0 g'),V=S('Ada Typesetter'))
field('email','/Tx',box(311,180,240,20),DA=S('/Helv 10 Tf 0 g'),V=S('ada@example.com'))
field('date','/Tx',box(61,222,230,20),DA=S('/Helv 10 Tf 0 g'),V=S('2026-09-30'))
field('amount','/Tx',box(311,222,240,20),DA=S('/Helv 10 Tf 0 g'),V=S('$1,234.50'))
field('comments','/Tx',box(61,264,490,50),DA=S('/Helv 9 Tf 0 g'),Ff=NumberObject(4096),V=S('PdfCraft renders this field from its own appearance stream.'))
for i,top in enumerate((352,370,388)):
    on = i<2
    field(f'pref{i}','/Btn',box(63,top,11,11),V=NameObject('/Yes' if on else '/Off'),AS=NameObject('/Yes' if on else '/Off'),
          MK=A(CA=S('4')),DA=S('/ZaDb 0 Tf 0 g'))
field('signature','/Sig',box(61,432,260,60))
w._root_object[NameObject('/AcroForm')]=A(Fields=fields,NeedAppearances=BooleanObject(True),
    DA=S('/Helv 0 Tf 0 g'),DR=A(Font=A(Helv=A(Type=NameObject('/Font'),Subtype=NameObject('/Type1'),BaseFont=NameObject('/Helvetica')),
    ZaDb=A(Type=NameObject('/Font'),Subtype=NameObject('/Type1'),BaseFont=NameObject('/ZapfDingbats')))))
w.write('showcase-full.pdf'); print('ok', len(w.pages))
