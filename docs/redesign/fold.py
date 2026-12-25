# The open Fold. Run by gen.py. 1968x2184 px at 420 dpi = 750x832 dp, with the crease in the middle (x = 375 dp).
# A side panel (300 dp, or a strip of 72 dp) with the list, and the live page of what is chosen. One bar at the bottom: the four pages at the left, the actions of the page at the right.
FW,FH=750,832
def H(l,r,st="",sl="",sr_=""): return f'<div style="display:flex;{st}"><div style="flex:1 1 0;min-width:0;display:flex;flex-direction:column;{sl}">{l}</div><div style="flex:1 1 0;min-width:0;display:flex;flex-direction:column;{sr_}">{r}</div></div>'
def book(l,r): return H(l,r,"flex:1;min-height:0","min-height:0;overflow:hidden","min-height:0;overflow:hidden").replace('<div style="display:flex;flex:1','<div class="scroll" style="display:flex;flex:1',1)
def fsave(n,b,dark=False,fs=1,w=FW,h=FH): save(n,b,w,h,dark,fs)
def gr(tiles,cols,pad="0 16px"): return f'<div data-g style="display:grid;grid-template-columns:repeat({cols},1fr);gap:4px;padding:{pad}">{"".join(tiles)}</div>'
def fbar(t): return H(f'<div class="bar">{ib("back")}<h1 class="g" style="padding-left:4px">{t}</h1></div>',"","flex:none")
def pic(n,pos="50% 50%",f="",z=1.0,inner=""): return img(n,h="100%",pos=pos,f=f,zoom=z,inner=inner)

# ---------- the frame
DEST=(("p","Pulisci","broom"),("s","Spazio","pie"),("c","Cestino","delete"),("o","Opzioni","settings"))
MK="<!--actions-->"   # in a detail: what follows are the actions of the page, which go into the bar
def bbar(on,acts=""): return '<div class="bt"><div class="bn">'+"".join(f'<div {T} class="{"on" if k==on else ""}"><i>{ic(i)}</i>{l}</div>' for k,l,i in DEST)+f'</div><div class="fa">{acts}</div></div><div class="gest gb"></div>'
def page(on,side,det,over=""): d,_,a=det.partition(MK); return sb()+f'<div class="fp">{side}<div class="dt">{d}</div></div>{bbar(on,a)}{over}'
def wide(on,body,over=""): b,_,a=body.partition(MK); return sb()+b+bbar(on,a)+over   # pages without a list
# the foot of the panel stays there while the list scrolls. The scan: the button is in the column of the thumbnails, so it does not move when the panel folds
def scan(a="Ultima scansione",b="oggi, 03:12",run=None): return a,b,run
def sfoot(sc,op=True,fade=""):
    a,b,run=sc
    bt=ib("refresh") if run is None else f'<div class="ib" {T}><span class="rg" style="--p:{run}%">{ic("stop")}</span></div>' if not op else ib("stop")
    if not op: return f'<div class="sf">{bt}{"" if run is None else f"<b class='b sm'>{b.replace('circa ','')}</b>"}</div>'
    return f'<div class="sf">{"" if run is None else tongue(run,"margin:8px 12px 0")}<div class="sfr">{bt}<div {T} class="g sm" style="{fade}"><div class="muted">{a}</div><div class="b" style="display:flex;align-items:center">{b}{ic("down",18,"width:18px;height:18px")}</div></div></div></div>'
def panel(r1,r2,rows,op=True,w=None,foot=""): return f'<div class="sp{"" if op else " f"}" style="{f"width:{w}px" if w else ""}"><div><div class="r1">{ib("panel")}{f"<div class=g style=padding-left:12px>{r1}</div>" if op else ""}</div>{r2}<div class="scroll">{rows}</div>{foot}</div></div>'
def prow(th,t,s,on=False,done=False,op=True,fade="",tap=True):
    b=f'<span class="dot kd {"" if op else "bdg"}">{ic("check")}</span>' if done else ""
    return f'<div {T if tap else ""} class="pr {"on" if on else ""}">{th}{f"<div class=g style=\'{fade}\'><div class=big style=line-height:2rem>{t}</div><div class=muted>{s}</div></div>" if op else ""}{b}</div>'

# ---------- Pulisci: the categories in the panel, the review of the chosen one on the right
CN=lambda t,c: f"{c[1]} {UNIT[t]} · {gb(c[2])}"
def big1(l,v): return f'<div class="muted" style="line-height:1.8rem">{l}</div><div class="num" style="font-size:2.8rem;line-height:3.2rem">{v}</div>'
def tcell(t,v): return f'<div class="r2"><div {T} class="ty"><b style="font-weight:inherit;display:flex;align-items:center;padding-left:4px">{t}{ic("down",16)}</b><span>{v}</span></div></div>'
def ictile(x,on=False): return x if on else x.replace("border-radius:14px;background:var(--card)","border-radius:14px;background:var(--raised)")
def pside(t="Foto",on=None,op=True,wait="",done=(),prog={},sub={},left=None,head=None,w=None,fade="",sc=None):
    v=sub.get(t) or gb(PT[t]); l,n=head or ((FROM[t] if left is None else FROM[t].replace("fino a","ancora")),left or gb(PT[t]))
    r2=ptabs(t,sub).replace('class="tabs ','class="tabs r2 ') if op else tcell(t,v)
    if fade: r2=r2.replace('class=""',f'class="" style="{fade}"')
    rows="".join(prow(ictile(stack(c[3],c[4],c[5],48),c[0]==on),c[0],f"{GONE[(t,c[0])][0]} nel cestino" if c[0] in done else prog.get(c[0]) or CN(t,c),c[0]==on,c[0] in done,op,fade) for c in P_[t])
    return panel(f'<div style="{fade}">{big1(l,n)}</div>',r2,wait+rows,op,w,sfoot(sc or (scan("Scansione video","oggi, 03:48") if t=="Video" else scan()),op,fade))
def dhead(t,s,p=None,menu=True): return f'<div class="bar"><div class="g"><h1>{t}</h1><div class="muted sm">{s}</div></div>{ib("info")}{ib("sort") if menu else ""}</div>'+(lp(p,"margin:4px 16px 12px") if p is not None else "")
# the actions: the same place on every page, with the panel open or folded
def fa(a,b="Salta"): return MK+btn(DOT+a,m=True)+btn(b,"out sk")
KEEPA='color:var(--keep);padding-right:0'
def fgr(t,l,cols,ar="1",act="Tieni tutte"):
    ts=[tile(n,{"b":"b","t":"r"}.get(m,"k"),tl=BEST if m=="b" else (HRT if m=="h" else ""),bl=fx.replace(" · ","<br>"),f=fl,pos=pos,zoom=z,ar=ar) for n,pos,z,fl,fx,m in l]
    return f'<div style="padding-bottom:8px"><div style="display:flex;align-items:center;min-height:48px;padding:0 16px"><span class="g b">{t}</span>{txt(act,KEEPA)}</div>{gr(ts,cols)}</div>'
def dsim(op=True): return dhead("Copie simili","Pagina 1 di 7 · 217 copie",14)+f'<div class="scroll">{"".join(fgr(t,l,2 if len(l)==2 else 3,"4/3" if len(l)==2 and not op else "1") for t,l,_ in G)}</div>'+fa("Cestina 31, tieni 15")
SIDE=dict(t="Foto")
fsave("34-fold-pulisci",page("p",pside(on="Copie simili"),dsim()))
fsave("90-fold-elenco-ridotto",page("p",pside(on="Copie simili",op=False),dsim(False)))
B48=B+B2[:3]+[(a,1,p) for a,m,p in B2[3:]]+[("cat",1,"70% 20%"),("pasta",1,"30% 70%"),("notes",1,"50% 50%"),("board",1,"50% 40%"),("flow",1,"70% 60%"),("fount",1,"60% 80%")]
assert len(B48)==48 and sum(1 for x in B48 if x[1]==1)==45
def gt(l,k0=0): return [tile(a,"t" if m==1 else "k",tl=HRT if m==2 else "",f="blur(1px)" if a=="pasta" else "blur(3px)",pos=p,zoom=1.1+.12*((k+k0)%4)) for k,(a,m,p) in enumerate(l)]
HT="Il soggetto non è a fuoco. Vanno via quelle con il cestino, restano quelle con la spunta."
def hh(t): return f'<div class="muted" style="padding:0 16px 10px">{t}</div>' if t else ""   # the first item of the grid, so it scrolls away with it
def dsf(l=B48,cols=3,hint=HT,k0=0,act="Cestina 45, tieni 3",pg=1,snack=""): return dhead("Sfocate",f"Pagina {pg} di 3 · 128 foto",33*pg+(pg>1))+f'<div class="scroll">{hh(hint)}{gr(gt(l,k0)[:cols*7],cols)}</div>'+snack+fa(act)
fsave("112-fold-sfocate",page("p",pside(on="Sfocate"),dsf()))
fsave("91-fold-sfocate-ridotto",page("p",pside(on="Sfocate",op=False),dsf(cols=4)))
fsave("113-fold-transizione",page("p",pside(on="Sfocate",w=186,fade="opacity:.4"),dsf(cols=4)))
fsave("122-fold-annulla",page("p",pside(on="Sfocate",op=False,sub={"Foto":gb(PT["Foto"]-SF_P[0])}),dsf(B2+B48[21:],4,"",0,"Cestina 43, tieni 5",2,snk(f"45 foto nel cestino, {SF_P[0]} MB","Annulla"))))
fsave("87-fold-testo15-pulisci",page("p",pside(on="Sfocate"),dsf()),fs=1.5)
fsave("92-fold-testo15-ridotto",page("p",pside(on="Sfocate",op=False),dsf(cols=4)),True,1.5)
fsave("88-fold-orizzontale",page("p",pside(on="Sfocate"),dsf(cols=3)),w=FH,h=FW); fsave("93-fold-orizzontale-ridotto",page("p",pside(on="Sfocate",op=False),dsf(cols=5)),w=FH,h=FW)
# one finished, one half done, a third one open
def dshot(op=True,pg="Pagina 1 di 5 · 236 foto",p=20,hint=""): return dhead("Screenshot",pg,p)+f'<div class="scroll">{hh(hint)}{gr([tile(f"chat{k+3}","k" if k==4 else "t") for k in range(21 if op else 28)],3 if op else 4)}</div>'+fa("Cestina 47, tieni 1")
LEFT1=PT["Foto"]-cat("Foto","Copie simili")[2]-SF_P[0]; SFL=cat("Foto","Sfocate")[2]-SF_P[0]
assert (gb(LEFT1),SFL)==("1,6 GB",334)
PR={"Sfocate":f"Pagina 2 di 3 · {SFL} MB"}
fsave("115-fold-elenco-in-corso",page("p",pside(on="Screenshot",done=("Copie simili",),prog=PR,left=gb(LEFT1),sub={"Foto":gb(LEFT1)}),dshot()))
RUNF=scan("Analisi, fase 3 di 5","circa 11 min",42)
fsave("89-fold-scansione-in-corso",page("p",pside(on="Screenshot",sc=RUNF),dshot()),True)
# videos
def vg(t,l,cols=2): return fgr(t,[(n,p,z,f,d,m) for n,m,d,f,p,z in l],cols,"4/3","Tieni tutti")
def vt_(d,s): return d+" · "+s
VT=[("3 riprese",[("fount","b",vt_("0:31","62 MB"),"","50% 50%",1.0),("fount","t",vt_("0:28","48 MB"),"","50% 50%",1.05),("fount","t",vt_("0:30","51 MB"),"brightness(.93)","52% 50%",1.1)]),
("2 riprese",[("park","b",vt_("0:26","58 MB"),"","50% 50%",1.0),("park","t",vt_("0:19","44 MB"),"saturate(.8)","50% 50%",1.06)]),
("3 riprese",[("cat","b",vt_("0:35","70 MB"),"","50% 40%",1.0),("cat","t",vt_("0:24","52 MB"),"","50% 40%",1.05),("cat","t",vt_("0:22","47 MB"),"brightness(1.1)","52% 40%",1.1)])]
assert 24-15==9 and GONE[("Video","Riprese dello stesso momento")][0]==15
fsave("86-fold-pulisci-video",page("p",pside("Video",on="Riprese dello stesso momento",wait=WAIT.replace("0 16px","0 12px")),dhead("Riprese dello stesso momento","24 video in 9 gruppi · 1,1 GB")+f'<div class="scroll">{"".join(vg(t,l,min(len(l),3)) for t,l in VT)}</div>'+fa("Cestina 15, tieni 9")),True)
VR="".join(prow(ictile(stack("ic:video","",s=48)),c[0],"Non ancora cercate" if c[0]!="Inoltrati" else "Non ancora cercati",tap=False) for c in P_["Video"])
fsave("116-fold-video-da-scansionare",page("p",panel('<div class="muted" style="line-height:1.8rem">Quanto puoi liberare dai video</div><div class="big">Si vede dopo la scansione</div>',ptabs("Video",NOTV).replace('class="tabs ','class="tabs r2 '),VR,foot=sfoot(scan("Scansione video","mai fatta"))),novideo())) 
def trow(t,s): return prow(f'<div style="width:48px;height:48px;border-radius:14px;background:var(--raised);display:grid;place-items:center;flex:none">{ic({"Foto":"photo","Video":"video","Audio":"note","File":"doc"}[t])}</div>',f'{t}, {gb(PT[t])}',s)
OTS={"Video":"80 video in 4 categorie","Audio":"56 audio in 2 categorie","File":"26 file in 3 categorie"}
assert [sum(c[1] for c in P_[t]) for t in TY[1:]]==[80,56,26]
fsave("105-fold-niente-da-pulire",page("p",panel('<div class="muted" style="line-height:1.8rem">Foto</div><div class="big">Niente da pulire</div>',ptabs("Foto",{"Foto":DONEQ_}).replace('class="tabs ','class="tabs r2 '),'<div class="muted" style="padding:6px 12px 4px">Resta da controllare</div>'+"".join(trow(t,s) for t,s in OTS.items()),foot=sfoot(scan())),empty(LOGO,E17[0],E17[1],two2(btn("Vedi cosa occupa di più","out",s=True)),True)))
# the type menu of the strip
fsave("114-fold-menu-tipo",page("p",pside(on="Copie simili",op=False),dsim(False),over=f'<div class="menu" style="left:12px;right:auto;top:160px;width:260px">{"".join(radio2(t,gb(PT[t]),t=="Foto") for t in TY)}<div style="height:1px;background:var(--line);margin:6px 0"></div><div class="mi" {T}>{ic("clock")}<span class="g">Scansione</span><span class="muted">oggi, 03:12</span>{ic("right",20,"color:var(--muted);margin-left:-6px")}</div></div>'))
# audio in the panel
fsave("121-fold-audio",page("p",pside("Audio",on="Audio brevi"),dhead("Audio brevi","Pagina 1 di 2 · 52 audio",50,False)+f'<div class="scroll">{hh("Durano pochi secondi. Vanno via quelli con il cestino, restano quelli con la spunta.")}{"".join(lrow("pause" if n==AB[1][0] else "dead" if "wma" in n else "play",n,s,z,play=True,mark=m or "b") for n,s,z,m in AB)}</div>'+player(AB[1][0],"0:01","0:03",38)+fa("Cestina 47, tieni 3")))

# end of a category and of a type, inside the detail
FF=f'<div style="height:48px;flex:none;display:flex;align-items:center;justify-content:flex-end;gap:8px;padding:0 16px" class="muted sm">{ic("delete",18)}Tutto resta nel cestino fino al 23 gennaio</div>'
def dend(h,n,s,mid,undo,nx): return f'<div class="bar"><h1 class="g">{h}</h1></div><div class="scroll pad" style="display:flex;flex-direction:column"><div class="num" style="font-size:5rem;line-height:5.2rem;margin:4px 0 4px -2px">{n}</div><p class="big" style="font-weight:400">{s}</p>{mid}<div style="display:flex">{btn(ic("undo",20)+undo,"out",s=True)}</div>{nx}</div>{FF}'
LEFT2=PT["Foto"]-cat("Foto","Copie simili")[2]-cat("Foto","Sfocate")[2]; assert LEFT2==1280
fsave("58-fold-fine-categoria",page("p",pside(on="Sfocate",done=("Copie simili","Sfocate"),left=gb(LEFT2),sub={"Foto":gb(LEFT2)}),dend("Hai finito con Sfocate",gb(490),"nel cestino, con 117 foto. Ne hai tenute 11.",gone(SF,117,"blur(1.6px)",2),"Annulla e rimetti le 117 foto",nextc(cat("Foto","Screenshot"),"Vai a Screenshot"))))
def torow(t): return f'<div {T} style="display:flex;align-items:center;gap:14px;min-height:64px;padding:8px 0">{itile({"Video":"video","Audio":"note","File":"doc"}[t])}<div class="g"><div class="big">{t}</div><div class="muted">{OTS[t]}</div></div><b class="big">{gb(PT[t])}</b>{ic("right",22,"color:var(--muted)")}</div>'
OTH=f'<div class="card" style="margin-top:auto;padding:14px 16px 6px;--raised:var(--line)"><div class="muted">Restano, se vuoi</div>{torow("Video")}{torow("Audio")}{torow("File")}</div>'
fsave("96-fold-fine-foto",page("p",pside(done=tuple(c[0] for c in P_["Foto"]),sub={"Foto":DONEQ_},head=("Dalle foto, nel cestino",gb(ALL_MB))),dend("Hai finito con le foto",gb(ALL_MB),f"nel cestino, con {N15} foto.",'<div style="height:16px"></div>',U15,OTH)),True)

# ---------- full size: one half of the switch under each thumb
def half2(st,mk=""):
    k,c=st=="k",st=="c"
    a=lambda on,col,t,i: f'<div style="display:flex;padding:4px 16px 6px"><div {T} class="btn" style="flex:1;{col if on else "background:#23282b;color:#fff"}">{ic(i) if on else ""}{t}</div></div>'
    return a(k,"background:#1e4a42;color:#cdf1e8","Tieni","check"),a(c,"background:#7a2723;color:#ffdad6","Cestina","delete")
CAPL='<div class="sm muted" style="padding:0 16px 4px">Il segno si applica quando confermi la pagina</div>'
def ffull(): 
    a,b=half2("c")
    return f'<div class="black dark">{sb()}{H(f"<div class=bar>{ib("close")}<div class=\'g big\' style=padding-left:4px>2 di 48</div></div>",f"<div class=bar style=justify-content:flex-end>{HOFF}{ib("share")}{ib("more")}</div>","flex:none")}<div class="scroll" style="display:flex;justify-content:center">{img("fount",h="100%",w="100%",f="blur(3.2px)",r=0)}</div>'+H(f'<div style="padding:10px 16px 6px"><div class="big">Sfocata, il soggetto non è a fuoco</div><div class="muted">Camera · 4,1 MB · 12 MP</div></div>',f'<div style="padding-top:4px">{strip(B[:6],1)}</div>',"flex:none")+H(a,b,"flex:none")+H(CAPL,"","flex:none")+GEST+'</div>'
fsave("94-fold-schermo-intero",ffull(),True)
# copies: the best on the left, the copy on the right, the same zoom
def fhalf(n,z,f,why,facts,st,heart,ph):
    k,c=st=="k",st=="c"
    sw=f'<div style="display:flex;gap:4px;margin:4px 16px 6px;padding:4px;border-radius:32px;background:#23282b"><div {T} class="btn s" style="flex:1 1 0;{"background:#1e4a42;color:#cdf1e8" if k else "color:#fff"}">{ic("check",20) if k else ""}Tieni</div><div {T} class="btn s" style="flex:1 1 0;{"background:#7a2723;color:#ffdad6" if c else "color:#fff"}">{ic("delete",20) if c else ""}Cestina</div></div>'
    return img(n,h=f"{ph}px",f=f,zoom=z,r=0)+f'<div style="padding:8px 4px 0 16px;display:flex;align-items:center"><div class="g"><div class="big">{why}</div><div class="muted">{facts}</div></div>{heart}{ib("more")}</div>{sw}'
def fcmp(ph=468): return f'<div class="black dark">{sb()}{H(f"<div class=bar>{ib("close")}<div class=g style=padding-left:4px><div class=big>Gruppo di 3</div><div class=\'muted sm\'>Copia 1 di 2</div></div></div>",f"<div class=bar><div class=\'g muted sm\' style=padding-left:16px>Lo zoom è lo stesso sulle due foto</div></div>","flex:none")}{H(fhalf("coast",None,"","Migliore","12 MP · 4,1 MB · Camera","k",HOUT,ph),fhalf("coast",1.0,"saturate(.85) blur(1.3px)","Copia 1 di 2","2 MP · 380 kB · WhatsApp Images","c",HOFF,ph),"flex:none;gap:4px")}<div style="flex:1"></div>{H(strip(CS,1,blur=""),f"<div style=\'display:flex;padding:2px 16px\'>{btn("Gruppo successivo"+ic("right",22),"out",s=True,st="flex:1")}</div>","flex:none;align-items:center")}{CAPL}{GEST}</div>'
fsave("35-fold-confronto",fcmp(),True); fsave("95-fold-orizzontale-confronto",fcmp(386),True,w=FH,h=FW)

# ---------- Spazio: no list, so no panel. Grids use the whole width
FSTO=f'<div style="display:flex;align-items:center;min-height:48px;padding:0 4px 0 16px;flex:none"><div class="g muted sm">{ibk(f"{USED} GB usati su {TOTAL}.")} {ibk(f"App e sistema {SYSTEM} GB.")}</div>{txt(ic("folder",20)+"Cartelle")}</div>'
def fsh(on): return FSTO+ubar(on)+tabs(on,[(n,f"{v} GB") for n,v in TYPES])
def ftile(k,sel=0): n,a,b,x=F[k%len(F)]; return tile(n,"s" if k<sel else "",tl=(HRT if x=="h" else "")+({"k":'<span class="lab">Tenuta</span>',"c":'<span class="lab">Compressa</span>'}.get(x,"")),bl=f'<b class="b" style="font-size:1.4rem">{a}</b>',pos=f"{30+13*(k%4)}% 50%",zoom=1+.08*(k%3))
fsave("97-fold-spazio",wide("s",fsh("Foto")+lhead("Tutte","Dalla più grande")+f'<div class="scroll">{gr([ftile(k) for k in range(16)],4)}</div>'))
V2X=V+[("coast","450 MB","0:49",""),("coffee","430 MB","0:47",""),("cat","420 MB","0:45",""),("board","410 MB","0:44","")]
assert len(V2X)==16; VPG=-(-COUNT["Video"]//16)   # pages of 16, as in "Largest videos" today
def ftwo(c,cs,t,ts,a="keepc",i="compress"):
    p=lambda k,i,t,s: f'<div {T} class="btn {k}">{ic(i,22)}<span style="text-align:left">{t}<small>{s}</small></span></div>'
    return MK+p("m "+a,i,c,cs)+p("redc wd","delete",t,ts)
def fsel(): return wide("s",sbar("3 video",gb(PICK_NOW))+f'<div class="scroll">{gr([vt(v,k<3) for k,v in enumerate(V2X)],4)}{PAGER.replace(f"di {PAGES}",f"di {VPG}")}</div>'+ftwo("Comprimi 2 di 3",f"risparmi circa {gb(PICK_C_NOW-PICK_AFTER)}","Cestina 3",gb(PICK_NOW)))
fsave("36-fold-spazio-selezione",fsel(),True); fsave("135-fold-testo15-selezione",fsel(),fs=1.5)
AF=[("pause" if k==3 else "dead" if k==2 else "play",a[0].replace("-20261011-","…").replace("-20260918-","…"),a[1],a[2]) for k,a in enumerate(AU+AU2)]+[("play",a.replace("-WA","…").replace("2026","26"),b,c) for a,b,c in VN[:1]]
def fplay(n,a,b,p): return f'<div class="card" style="flex:none;margin:8px 16px">{H(f'<div style="display:flex;align-items:center;padding:8px 8px 8px 4px">{ib("pause")}<div class="g"><div class="b">{n}</div><div class="sm muted">{a} di {b}</div></div></div>',f'<div style="display:flex;align-items:center;padding:8px 8px 8px 16px"><div class="g" {T} style="height:48px;display:flex;align-items:center;position:relative"><div style="height:4px;border-radius:2px;background:var(--outline);width:100%"></div><div style="position:absolute;left:0;height:4px;border-radius:2px;background:var(--text);width:{p}%"></div><div style="position:absolute;left:{p}%;width:16px;height:16px;border-radius:8px;background:var(--text);margin-left:-8px"></div></div><span style="width:12px"></span>{txt("1,5x")}{ib("close")}</div>')}</div>'
fsave("98-fold-spazio-audio",wide("s",fsh("Audio")+lhead("Tutti","Dal più grande","sort")+f'<div class="scroll"><div style="display:grid;grid-template-columns:1fr 1fr">{"".join(lrow(*a,play=True) for a in AF)}</div></div>'+fplay("Lezione 14 ottobre.m4a","18:02","1:04:12",28)))
# files: here "Organizza Download" fits beside the filter, so it needs no row of its own
FF2=FI+[("doc","Tesi, bozza 4.docx","Documents · Documento","48 MB"),("zip","Font.zip","Download · Archivio","41 MB"),("apk","editor-foto.apk","Download · APK","38 MB"),("doc","Contratto casa.pdf","Documents · Documento","35 MB")]
def ffile(n): return wide("s",fsh("File")+lhead("Tutti","Dal più grande",x=txt(ic("move",20)+"Organizza Download"))+f'<div class="scroll"><div style="display:grid;grid-template-columns:1fr 1fr">{"".join(lrow(*a) for a in FF2[:n])}</div></div>')
fsave("129-fold-spazio-file",ffile(14)); fsave("132-fold-testo15-spazio-file",ffile(10),True,1.5)
# ---------- compression: before and after, side by side
def side(n,lab,f="",h=300,play=False): return f'<div style="position:relative">{img(n,h=f"{h}px",r=0,f=f,zoom=1.12,pos="50% 45%",inner=f"<span class=lab style=bottom:auto;top:8px;left:16px;max-width:80%>{lab}</span>")}{f"<div {T} style=\'position:absolute;right:12px;bottom:8px;width:48px;height:48px;border-radius:24px;background:rgba(10,12,14,.76);color:#fff;display:grid;place-items:center\'>{ic("pause")}</div>" if play else ""}</div>'
def fcomp(t,a,b,l,r,n): return wide("s",fbar(t).replace(ib("back"),ib("close"))+H(a,b,"flex:none;gap:4px")+book(l,r)+MK+btn(f"Comprimi {n}",m=True)+btn("Programma","out wd"))
fsave("99-fold-comprimi-foto",fcomp("Comprimi 3 foto",side("books","Originale<br>24 MB · 200 MP",h=330),side("books","Compressa<br>8 MB · 50 MP","contrast(.99)",h=330),
 thumbs(["books","desk","pasta"],"Lo zoom è lo stesso sulle due foto.")+seg(["Alta qualità","Bilanciato","Più piccolo"],"Bilanciato","margin:10px 16px 4px")+saving("49 MB","17 MB","Risparmi circa 32 MB. Fino a 50 MP."),
 loss("",["La data, il luogo, i dati della fotocamera e le informazioni sulla modalità di scatto restano. La copia compressa perde anche:","• Il Ripristina originale di Samsung Gallery, per 1 foto","• Le modifiche e le didascalie salvate da altre app, in 1 foto"],"Tornano solo ripristinando l'originale dal cestino, entro 30 giorni."),"3 foto"))
fsave("100-fold-comprimi-video",fcomp("Comprimi 2 video",side("park","Originale<br>2,9 GB · 2160p · 60 fps",h=250),side("park","Compresso<br>circa 0,6 GB · 1080p · 60 fps","contrast(.99)",h=250,play=True),
 thumbs(["park","coast"],"Tre secondi di ogni video, prima e dopo.")+saving(gb(PICK_C_NOW),"0,9 GB",f"Risparmi circa {gb(PICK_C_NOW-PICK_AFTER)}. È una stima.")+capr("Risoluzione, al massimo",["Originale","1440p","1080p","720p"],"1080p")+capr("Fotogrammi, al massimo",["30 fps","60 fps"],"60 fps"),
 f'<div style="margin:12px 16px 0" class="note"><div class="big">1 video resta com\'è</div><p style="margin-top:4px">Quello da 1,6 GB è HDR10 o HDR10+, e perderebbe l\'HDR.</p></div>'+loss("",["La data, il luogo e la rotazione restano. I dati di Samsung su come è stato registrato il video no.","1 video in slow motion perde la modifica dello slow motion di Samsung."],"Torna solo ripristinando l'originale dal cestino, entro 30 giorni."),"2 video"),True)
# ---------- Cartelle: the list is short and every icon is the same folder, so this panel does not fold
fsave("101-fold-cartelle",page("s",f'<div class="sp"><div><div class="r1">{ib("back")}<div class="g" style="padding-left:12px"><h1>Cartelle</h1><div class="muted sm">{sum(GBF.values())} GB in tutto</div></div></div>'+"".join(frow(*f,on=f[0]=="WhatsApp").replace("<div data-t ",f"<div data-t class='pr {"on" if f[0]=="WhatsApp" else ""}' ",1).replace("gap:14px;min-height:56px;padding:6px 16px;","gap:25px;padding:6px 12px 6px 19px;",1) for f in FOLDERS)+'</div></div>',f'<div style="height:8px;flex:none"></div>{tmap(488,True)}'+FC.replace("margin:10px 16px 8px","margin:12px 16px 0")))
# ---------- Cestino: the days in the panel, the open day on the right
DAYS=[("Oggi",S_N,S_MB,30,"coast","fount"),("18 dicembre",64,410,24,"flow","meme"),("Originali, 2 dic",12,118,8,"desk","books")]
I["empty"]="M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6v12zm2.46-7.12l1.41-1.41L12 12.59l2.12-2.12 1.41 1.41L13.41 14l2.12 2.12-1.41 1.41L12 15.41l-2.12 2.12-1.41-1.41L10.59 14l-2.13-2.12zM15.5 4l-1-1h-5l-1 1H5v2h14V4z"
def efoot(op,off=False): return f'<div class="sf" style="color:var(--redtext)"><div style="{"opacity:.38" if off else ""}">{f"<div class=sfr {T}><div class=ib>{ic('empty')}</div><div class='g b'>Svuota il cestino</div></div>" if op else ib("empty")}</div></div>'   # off while files are selected: "Elimina 3" is another thing
def dside(on,op=True,off=False):
    r2='<div class="r2 muted" style="line-height:1.8rem">I primi 12 file si eliminano il 1º gennaio.</div>' if op else f'<div class="r2" style="justify-content:center"><b class="b">{gb(T_MB)}</b></div>'
    th=lambda d,a,b: stack(a,b,s=48) if op else img(a,w="48px",inner=f'<span class="lab" style="left:3px;right:3px;bottom:3px;max-width:none;padding:1px 0;text-align:center">{d} g</span>')
    return panel(big1("Occupa ancora",gb(T_MB)),r2,"".join(prow(th(d,a,b),t,f"{n} file · {gb(m)}<br>{d} giorni rimasti",t==on,op=op) for t,n,m,d,a,b in DAYS),op,foot=efoot(op,off))
fsave("37-fold-cestino",page("c",dside("Oggi",off=True),sbar("3 file","95 MB").replace('class="bar"','class="bar" style="padding-left:4px"')+DT+f'<div style="height:12px;flex:none"></div><div class="scroll">{tgrid(3).replace("<div style","<div data-g style",1)}</div>'+MK+btn(ic("undo",22)+"Ripristina 3","pri wr")+btn("Elimina 3","out wd",st="color:var(--redtext)")),True)
T18=[("Tutto",64),("Foto",41),("Sticker",17),("Audio",3),("File",3)]; assert sum(x for _,x in T18[1:])==64==TRASH_OLD[0][1]
D18F=[("flow","2,1 MB"),("meme","1,2 MB"),("notes","2,4 MB"),("board","2,0 MB"),("chat5","1,1 MB"),("pasta","3,4 MB"),("coffee","3,1 MB"),("chat9","0,9 MB"),("park","2,8 MB"),("cat","4,4 MB"),("chat2","1,3 MB"),("desk","3,6 MB"),("rain","2,2 MB"),("chat7","1,0 MB"),("books","2,9 MB"),("alley","4,0 MB")]
fsave("119-fold-cestino-ridotto",page("c",dside("18 dicembre",False),f'<div class="bar"><div class="g"><h1>18 dicembre</h1><div class="muted sm">64 file, 410 MB. 24 giorni rimasti</div></div>{ib("more")}</div>{tabs("Foto",T18)}<div style="height:12px;flex:none"></div><div class="scroll">{gr([tile(a,bl=s) for a,s in D18F],4)}</div>'+MK+btn(ic("undo",22)+"Ripristina 41","pri w1")))
fsave("127-fold-cestino-vuoto",page("c","",empty(ic("delete",40),"Il cestino è vuoto","Quello che cestini resta qui per 30 giorni, poi si elimina da solo.")))
# ---------- Opzioni: the entries in the panel, their page on the right
OPT=[("Suggerimenti",[("tune","Soglie di rilevamento","Sensibilità equilibrata"),("block","Cartelle escluse","Pictures/Memes e un'altra"),("folder","Cartelle nascoste delle app","4 nascoste")]),
("Scansione e cestino",[("clock","Scansione giornaliera","Tra le ore 02:00 e le 06:00"),("refresh","Stato della scansione","Nessun errore"),("delete","Durata nel cestino","30 giorni")]),
("Archiviazione",[("check","Spazio liberato","41 GB in totale"),("move","Organizza Download","Nelle cartelle giuste"),("save","Dati di Anteater","Analisi e file indicizzati")]),
("App",[("lang","Lingua","Italiano"),("vib","Feedback tattile","Attivo"),("doc","Rapporto diagnostico","Lo leggi prima di condividerlo"),("info","Informazioni","Versione 5.1.0, privacy, licenze")])]
assert sum(len(l) for _,l in OPT)==13
def oside(on,op=True):
    o=""
    for k,(g,l) in enumerate(OPT):
        o+=(f'<div class="b muted" style="padding:{4 if k==0 else 14}px 16px 4px">{g}</div>' if op else ('<div style="height:1px;background:var(--line);margin:6px 12px"></div>' if k else ""))+"".join(prow(f'<div class="io">{ic(i)}</div>',t,s,t==on,op=op).replace('class="pr','style="min-height:56px;padding-top:4px;padding-bottom:4px" class="pr') for i,t,s in l)
    return panel('<h1>Opzioni</h1>',"",o,op)
def slid(n,p,c): return f'<div style="padding:8px 16px 0"><div class="big">{n}</div><div class="sl" {T}><i style="width:{p}%"></i><u></u><b></b></div><div class="muted">{c} immagini da controllare</div></div>'
def soglie(): return f'<div class="bar"><h1 class="g">Soglie di rilevamento</h1></div><div class="scroll"><p class="muted" style="padding:0 16px 12px">Sposta a sinistra per vedere più immagini, video o audio, a destra per vederne meno.</p><div class="b pad" style="padding-top:4px">Sensibilità</div><div class="chips">{"".join(f"<div {T} class=\'cw {o}\'><span class=chip>{ic("check",18) if o else ""}{x}</span></div>" for x,o in (("Prudente",""),("Equilibrata","on"),("Aggressiva","")))}</div><div class="muted pad" style="padding-top:2px">Equilibrata: le soglie predefinite.</div><div class="b pad" style="padding-top:18px">Foto</div>{slid("Copie simili",46,217)}{slid("Raffiche",46,64)}{slid("Sfocate",35,128)}{slid("Troppo scure o troppo chiare",35,31)}{slid("Screenshot",46,236)}</div>'
fsave("102-fold-opzioni",page("o",oside("Soglie di rilevamento"),soglie()),True)
fsave("120-fold-opzioni-ridotto",page("o",oside("Scansione giornaliera",False),'<div class="bar"><h1 class="g">Scansione giornaliera</h1></div>'+nightly()))
# ---------- scan sheet: one kind of scan on each side
def fs2(x): return x.replace("margin:0 16px 8px","margin:0 16px 8px;flex:1;display:flex;flex-direction:column").replace("gap:8px;margin-top:12px","gap:8px;margin-top:auto;padding-top:12px")
def fsheet(v): return f'<div class="scrim"></div><div class="sheet"><div class="han"></div><div class="h1" style="padding:4px 16px 12px">Scansione</div>{H(fs2(S_F).replace("margin:0 16px 8px","margin:0 4px 8px 16px"),fs2(v).replace("margin:0 16px 8px","margin:0 16px 8px 4px"),"align-items:stretch")}{DAILY}<div style="height:8px"></div>{GEST}</div>'
fsave("103-fold-scansione",page("p",pside(on="Copie simili"),dsim(),over=fsheet(S_VP)))
fsave("104-fold-prima-apertura",sb()+book(f'<div class="pad" style="padding-top:0;margin:auto 0">{hero(16)}<h1 style="font-size:3rem;line-height:3.5rem;margin:30px 0 10px">Anteater ha bisogno dell\'accesso a tutti i file</h1><p class="muted" style="font-size:1.6rem;line-height:2.4rem">Molte immagini si trovano in cartelle che la galleria non mostra, come le foto ricevute su WhatsApp. Per trovarle, Anteater legge ogni cartella del telefono.</p></div>',f'<div class="pad" style="padding-top:0;margin:auto 0">{why("lock","Niente esce dal telefono","Foto e file si analizzano qui.")}{why("delete","Decidi tu cosa cestinare","Quello che cestini resta recuperabile per 30 giorni.")}{why("clock","Poi parte la prima scansione","Circa 15–20 minuti per 10.000 immagini. Intanto puoi uscire dall\'app. Poi si aggiorna ogni notte, se vuoi.")}</div><div style="display:flex;padding:8px 16px">{btn("Consenti l\'accesso",st="flex:1")}</div>')+GEST)
# ---------- closed, open, closed again in the middle of a page: same page, same marks, the row at the top stays at the top
def cgrid(l,k0,a): return sb()+rbar("Sfocate","Pagina 1 di 3 · 128 foto",33)+f'<div class="scroll">{gr(gt(l,k0)[:21],3)}</div>'+acts(a)
save("106-passaggio-chiuso",cgrid(B48[12:],12,"Cestina 45, tieni 3"),411,960)
KEEP=16; assert B48[KEEP][1]==1
CH=[(a,0 if k==KEEP else m,p) for k,(a,m,p) in enumerate(B48)]
fsave("107-passaggio-aperto",page("p",pside(on="Sfocate"),dsf(CH[12:],3,"",12,"Cestina 44, tieni 4")))
save("118-passaggio-richiuso",cgrid(CH[12:],12,"Cestina 44, tieni 4"),411,960)
# the cover screen, 1080x2520 px at 420 dpi = 411x960 dp
for n,b,d in (("108-chiuso-pulisci",home(),False),("109-chiuso-copie",simili(),False),("110-chiuso-schermo-intero",full(big("fount","blur(3.2px)"),"2 di 48","Camera · 4,1 MB · 12 MP","Sfocata, il soggetto non è a fuoco","c",strip(B[:8],1),HOFF),True),("111-chiuso-spazio",ssel(),True)): save(n,b,411,960,d)
# ---------- the scan with the panel folded, the first scan, an undo while an audio plays
fsave("133-fold-scansione-ridotto",page("p",pside(on="Screenshot",op=False,sc=RUNF),dshot(False)))
R1="".join(prow(stack(*cat("Foto",n)[3:6],48),n,f"{c} · {z}",n=="Screenshot") for n,c,z in FIRST)+'<div class="muted" style="padding:12px 16px">Le copie arrivano alla fine. L\'elenco cresce mentre la scansione va avanti.</div>'
fsave("134-fold-prima-scansione",page("p",panel(big1("Foto trovate finora","663 MB"),ptabs("Foto",{"Foto":"663 MB","Audio":"…","File":"140 MB",**NOTV}).replace('class="tabs ','class="tabs r2 '),R1,foot=sfoot(scan("Analisi, fase 3 di 5","circa 14 min",30))),dshot(pg="Pagina 1 di 4 · 148 foto",p=25,hint="Schermate del telefono. Vanno via quelle con il cestino, restano quelle con la spunta.")))
fsave("136-fold-audio-annulla",page("p",pside("Audio",on="Audio brevi",prog={"Audio brevi":"Pagina 2 di 2 · 3 MB"}),dhead("Audio brevi","Pagina 2 di 2 · 52 audio",100,False)+f'<div class="scroll">{"".join(lrow("pause" if k else "play",n,s,z,play=True,mark=m or "b") for k,(n,s,z,m) in enumerate(P2))}</div>'+snk("47 audio nel cestino, 18 MB","Annulla")+player(P2[1][0],"0:01","0:04",25)+fa("Cestina 1, tieni 1")))
