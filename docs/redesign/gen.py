import os,re
from parts import *
from data import *
bad=[r for r in check_numbers() if r[3]!="ok"]
assert not bad,bad
I.update(move="M20 6h-8l-2-2H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2zm-6 12v-3h-4v-4h4V8l5 5-5 5z",
refresh="M17.65 6.35C16.2 4.9 14.21 4 12 4c-4.42 0-7.99 3.58-7.99 8s3.57 8 7.99 8c3.73 0 6.84-2.55 7.73-6h-2.08c-.82 2.33-3.04 4-5.65 4-3.31 0-6-2.69-6-6s2.69-6 6-6c1.66 0 3.14.69 4.22 1.78L13 11h7V4l-2.35 2.35z",
stop="M7 7h10v10H7z M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm0 18.2c-4.53 0-8.2-3.67-8.2-8.2S7.47 3.8 12 3.8s8.2 3.67 8.2 8.2-3.67 8.2-8.2 8.2z",
pause="M6 19h4V5H6v14zm8-14v14h4V5h-4z",warn="M1 21h22L12 2 1 21zm12-3h-2v-2h2v2zm0-4h-2v-4h2v4z",note="M12 3v10.55c-.59-.34-1.27-.55-2-.55-2.21 0-4 1.79-4 4s1.79 4 4 4 4-1.79 4-4V7h4V3h-6z",
filter="M10 18h4v-2h-4v2zM3 6v2h18V6H3zm3 7h12v-2H6v2z",
zip="M20.54 5.23l-1.39-1.68C18.88 3.21 18.47 3 18 3H6c-.47 0-.88.21-1.16.55L3.46 5.23C3.17 5.57 3 6.02 3 6.5V19c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2V6.5c0-.48-.17-.93-.46-1.27zM12 17.5L6.5 12H10v-2h4v2h3.5L12 17.5zM5.12 5l.81-1h12l.94 1H5.12z",
lock="M18 8h-1V6c0-2.76-2.24-5-5-5S7 3.24 7 6v2H6c-1.1 0-2 .9-2 2v10c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V10c0-1.1-.9-2-2-2zM9 6c0-1.66 1.34-3 3-3s3 1.34 3 3v2H9V6zm9 14H6V10h12v10z",
flip="M10 3H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h5v2h2V1h-2v2zm0 15H5l5-6v6zm9-15h-5v2h5v13l-5-6v9h5c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2z",
save="M17 3H5c-1.11 0-2 .9-2 2v14c0 1.1.89 2 2 2h14c1.1 0 2-.9 2-2V7l-4-4zm-5 16c-1.66 0-3-1.34-3-3s1.34-3 3-3 3 1.34 3 3-1.34 3-3 3zm3-10H5V5h10v4z")
I.update(info="M11 7h2v2h-2zM11 11h2v6h-2zM12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zM12 20c-4.41 0-8-3.59-8-8s3.59-8 8-8 8 3.59 8 8-3.59 8-8 8z",panel="M5 4h14c1.1 0 2 .9 2 2v12c0 1.1-.9 2-2 2H5c-1.1 0-2-.9-2-2V6c0-1.1.9-2 2-2zM10 6v12h9V6z",photo="M21 19V5c0-1.1-.9-2-2-2H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2zM8.5 13.5l2.5 3.01L14.5 12l4.5 6H5l3.5-4.5z",heart2="M12 1L3 5v6c0 5.55 3.84 10.74 9 12 5.16-1.26 9-6.45 9-12V5l-9-4zm-2 16l-4-4 1.41-1.41L10 14.17l6.59-6.59L18 9l-8 8z")
SIZES={}
def save(n,body,w=412,h=915,dark=False,fs=1):
    n="v6-"+n; SIZES[n]=(w,h)
    body=re.sub(r'(\d) (GB|MB|kB|MP|fps)\b','\\1\u00a0\\2',body)
    open(f"{M}/screens/{n}.html","w").write(f'<!doctype html><html lang="it" class="{"dark" if dark else ""}{" lg" if fs>1 else ""}" style="--fs:{fs}"><meta charset="utf-8"><title>{n}</title><link rel="stylesheet" href="v6.css"><body style="width:{w}px;height:{h}px">{body}<script src="../audit.js"></script></body></html>')
# pieces. data-t marks what the finger can touch.
T="data-t"
def ib(i,st="",s=24): return f'<div class="ib" {T} style="{st}">{ic(i,s)}</div>'
def btn(t,c="pri",m=False,s=False,st="",sub=""): return f'<div {T} class="btn {c}{" m" if m else ""}{" s" if s else ""}" style="{st}">{t}{f"<small>{sub}</small>" if sub else ""}</div>'
def txt(t,st=""): return f'<div {T} class="txt" style="{st}">{t}</div>'
DOT=f'<span class="dot">{ic("delete")}</span>'
GEST='<div class="gest"></div>'
def sb(c="",cam=True): return f'<div class="sb {"" if cam else "nc"}" style="{c}">10:24<span>{ic("wifi")}{ic("signal")}{ic("batt")}</span></div>'
def nav(on): return '<div class="nav">'+''.join(f'<div {T} class="{"on" if k==on else ""}"><i>{ic(i)}</i>{l}</div>' for k,l,i in (("p","Pulisci","broom"),("s","Spazio","pie"),("c","Cestino","delete")))+'</div>'+GEST
def tongue(p,st="",c=""): return f'<div class="tg {c}" style="{st}"><i style="width:{p}%"></i><b></b></div>'
def lp(p,st=""): return f'<div class="lp" style="{st}"><i style="width:{p}%"></i><b></b></div>'
def img(n,ar="1",cls="",inner="",f="",pos="50% 50%",zoom=None,w="100%",r=12,h=None,t=False):
    s=im(n,None,None,cls,inner,f,pos,zoom,r)
    return s.replace('style="',f'{T if t else ""} style="width:{w};'+(f"height:{h};" if h else f"aspect-ratio:{ar};"),1)
EX=f'<span class="ex" {T}><b>{ic("full")}</b></span>'
BD=f'<span class="dot bd">{ic("delete")}</span>'; KEEPD=f'<span class="dot kd">{ic("check")}</span>'; KD=KEEPD.replace("dot kd","dot kd bd"); CK=f'<span class="ck">{ic("check")}</span>'
HRT=f'<span class="lab hrt">{ic("heart")}</span>'
def tags(*a): return '<span class="tags">'+''.join(a)+'</span>'
BEST=f'<span class="lab best r">{ic("check")}Migliore</span>'
def tile(n,mark="",tl="",bl="",ar="1",f="",pos="50% 50%",zoom=None,ex=True,r=12):
    return img(n,ar,{"t":"dim","r":"ring","o":"old","s":"sel","b":"best"}.get(mark,""),(BD if mark in("t","r","o") else CK if mark=="s" else KD if mark=="k" else "")+(tags(tl) if tl else "")+(f'<span class="lab">{bl}</span>' if bl else "")+(EX if ex else ""),f,pos,zoom,r=r,t=True)
def stack(a,b,f="",s=54):
    if a.startswith("ic:"): return f'<div style="width:{s}px;height:{s}px;border-radius:14px;background:var(--card);display:grid;place-items:center;flex:none;color:var(--muted)">{ic(a[3:],26)}</div>'
    k=f"{s-7}px"
    return f'<div style="width:{s}px;height:{s}px;position:relative;flex:none"><div style="position:absolute;right:0;top:0;opacity:.55">{img(b,f=f,r=12,w=k)}</div><div style="position:absolute;left:-2px;bottom:-2px;border:2px solid var(--bg);border-radius:14px">{img(a,f=f,r=12,w=k)}</div></div>'
def crow(c,u="foto",on=False,size=None,count=None):
    return f'<div class="row" {T} style="{"background:var(--raised);--bg:var(--raised);" if on else ""}">{stack(c[3],c[4],c[5])}<div class="g"><div class="big">{c[0]}</div><div class="muted">{count or f"{c[1]} {u}"}</div></div><div class="big" style="white-space:nowrap">{size or gb(c[2])}</div></div>'


# ---------- Pulisci
ICON='<img src="../img/icon.png" width="32" height="32" style="border-radius:9px;flex:none">'
def homebar(a="Ultima scansione",b="oggi, 03:12",run=None):
    return f'<div class="bar h" {"" if run is None else ""}>{ICON}<div {T} class="g" style="min-height:48px;padding:4px 0 4px 12px;display:flex;align-items:center"><div class="g sm"><div class="muted">{a}</div><div class="b" style="display:flex;align-items:center">{b}{ic("down",20)}</div></div></div>{ib("refresh" if run is None else "stop")}{ib("settings")}</div>'+("" if run is None else tongue(run,"margin:-3px 16px 6px"))
def total(l,v,b,c="pri"): return f'<div class="pad" style="padding:8px 16px 14px;display:flex;flex-wrap:wrap;align-items:flex-end;gap:10px 16px;flex:none"><div style="flex:1 0 auto"><div class="muted">{l}</div><div class="num" style="font-size:5rem;line-height:5.2rem;margin-left:-2px">{v}</div></div>{f'<div {T} class="btn {c}" style="flex:0 1 auto;padding:8px 18px 8px 26px">{b}{ic("right",22)}</div>' if b else ""}</div>'
def tabs(on,l): return '<div class="tabs">'+''.join(f'<div {T} class="{"on" if n==on else ""}"><b style="font-weight:inherit">{n}</b><span>{s}</span></div>' for n,s in l)+'</div>'
FROM={"Foto":"Dalle foto puoi liberare fino a","Video":"Dai video puoi liberare fino a","Audio":"Dagli audio puoi liberare fino a","File":"Dai file puoi liberare fino a"}
DONEQ_=ic("check")+"a posto"
def ptabs(on,sub={},cls=""): return tabs(on,[(t,sub.get(t) or gb(PT[t])) for t in TY]).replace('class="tabs"',f'class="tabs {cls}"')
def hb(t,**k): return homebar("Ultima scansione dei video","oggi, 03:48",**k) if t=="Video" else homebar(**k)
def plist(t,done=()): return "".join(crow(c,UNIT[t]) for c in P_[t] if (t,c[0]) not in done)
def home(bar=None,t="Foto"): return sb()+(bar or hb(t))+ptabs(t)+f'<div class="scroll">{total(FROM[t],gb(PT[t]),"Inizia")}{plist(t)}</div>'+nav("p")
RUN=homebar("Analisi delle immagini (3 di 5)",f"4.320 di {PHOTOS}, circa 11 min",42)
save("03-pulisci",home()); save("04-pulisci-scansione",home(RUN),dark=True)
save("76-pulisci-file",home(t="File"),dark=True); save("80-pulisci-audio",home(t="Audio"))
save("38-piccolo-pulisci",home(),360,640); save("42-testo15-pulisci",home(),fs=1.5)

def why(i,t,s): return f'<div style="display:flex;gap:16px;padding:12px 0">{ic(i,24,"margin-top:2px;color:var(--muted)")}<div class="g"><div class="big">{t}</div><div class="muted">{s}</div></div></div>'
def hero(p): return f'<div style="display:flex;align-items:center;margin-right:-16px"><img src="../img/icon.png" width="104" height="104" style="border-radius:29px;flex:none"><div style="flex:1;margin-left:-3px">{tongue(p,c="xl")}</div></div>'
save("01-prima-apertura",sb()+f'''<div class="scroll pad" style="padding-top:64px">{hero(16)}<h1 style="font-size:3rem;line-height:3.5rem;margin:30px 0 10px">Anteater ha bisogno dell'accesso a tutti i file</h1>
<p class="muted" style="font-size:1.6rem;line-height:2.4rem;margin-bottom:16px">Molte immagini si trovano in cartelle che la galleria non mostra, come le foto ricevute su WhatsApp. Per trovarle, Anteater legge ogni cartella del telefono.</p>
{why("lock","Niente esce dal telefono","Foto e file si analizzano qui.")}{why("delete","Decidi tu cosa cestinare","Quello che cestini resta recuperabile per 30 giorni.")}{why("clock","Poi parte la prima scansione","Circa 15–20 minuti per 10.000 immagini. Intanto puoi uscire dall'app. Poi si aggiorna ogni notte, se vuoi.")}</div>
<div class="acts">{btn("Consenti l'accesso",m=True)}</div>{GEST}''')
FIRST=[("Screenshot","148 foto","301 MB"),("Sfocate","62 foto","248 MB"),("Inoltrate","95 foto","71 MB"),("Troppo scure o troppo chiare","18 foto","43 MB")]
NOTV={"Video":"da scansionare"}
WAITING=12   # new videos since the last video scan
WAIT=f'<div {T} class="muted" style="display:flex;align-items:center;gap:8px;min-height:48px;padding:0 16px">{ic("clock",20)}<span class="g">{WAITING} video non ancora analizzati</span>{ic("right",20)}</div>'
assert 301+248+71+43==663
save("02-prima-scansione",sb()+homebar("Analisi delle immagini (3 di 5)",f"3.110 di {PHOTOS}, circa 14 min",30)+ptabs("Foto",{"Foto":"663 MB","Audio":"…","File":"140 MB",**NOTV})+f'<div class="scroll">{total("Foto trovate finora","663 MB","Inizia")}{"".join(crow(cat("Foto",n),size=s,count=c) for n,c,s in FIRST)}<div class="card" style="margin:14px 16px;padding:16px"><div class="big">Le copie arrivano alla fine</div><div class="muted">L\'elenco cresce mentre la scansione va avanti. Puoi iniziare ora, o tornare quando ha finito.</div></div></div>'+nav("p"),dark=True)

def ibk(t): return f'<span style="display:inline-block">{t}</span>'
def itile(i): return f'<div style="width:40px;height:40px;border-radius:12px;background:var(--raised);display:grid;place-items:center;flex:none">{ic(i,22)}</div>'
def sblk(i,t,s,*b,mid=""): return f'<div class="card" style="margin:0 16px 8px;padding:14px 16px"><div style="display:flex;align-items:center;gap:12px">{itile(i)}<div class="g"><div class="big">{t}</div><div class="muted">{s}</div></div></div>{mid}<div style="display:flex;flex-wrap:wrap;gap:8px;margin-top:12px">{"".join(b)}</div></div>'
def sbt(t,c="out",g=1): return btn(t,c,s=True,st=f"flex:{g} 1 auto")
def split(t,s,sw=True): return f'<div style="display:flex;align-items:center;min-height:64px"><div {T} class="g" style="padding:8px 0 8px 16px;min-height:64px"><div class="big">{t}</div><div class="muted">{s}</div></div>{ic("right",22,"color:var(--muted);margin-left:8px")}<div style="width:1px;height:32px;background:var(--line);margin:0 4px 0 10px"></div><div {T} class="swt" style="margin-right:8px"><span class="sw{"" if sw else " off"}"></span></div></div>'
DAILY=f'<div class="card" style="margin:0 16px;overflow:hidden">{split("Scansione giornaliera","Tra le ore 02:00 e le 06:00, "+ibk("durante la ricarica"))}</div>'
SHEET=lambda t,b:f'<div class="scrim"></div><div class="sheet"><div class="han"></div><div class="h1" style="padding:4px 16px 12px">{t}</div>{b}{DAILY}<div style="height:8px"></div>{GEST}</div>'
S_F=sblk("photo","Foto, audio e file","Ultima scansione: oggi, 03:12",sbt("Scansiona ora","pri"),sbt("Programma"))
S_V=sblk("video","Video","Ultima scansione: oggi, 03:48. "+ibk("È più lenta."),sbt("Scansiona i video"),sbt("Programma"))
S_VP=sblk("video","Video","Ultima scansione: oggi, 03:48. "+ibk("È più lenta."),sbt("Scansiona i video"),sbt("Annulla"),mid=f'<div class="b" style="display:flex;gap:10px;align-items:center;margin-top:12px">{ic("clock",20)}<span class="g">Programmata dopo le ore 23:00, {ibk("durante la ricarica")}</span></div>')
save("05-scansione-pannello",home()+SHEET("Scansione",S_F+S_V)); save("63-scansione-programmata",home()+SHEET("Scansione",S_F+S_VP)); save("69-piccolo-scansione",home()+SHEET("Scansione",S_F+S_VP),360,640)
save("49-scansione-in-corso",home(RUN)+SHEET("Scansione in corso",sblk("photo","Foto, audio e file","Analisi delle immagini, fase 3 di 5",sbt("Interrompi la scansione"),mid=f'''{lp(42,"margin:14px 0 10px")}<div>4.320 di {PHOTOS}, circa 11 min per questa fase.</div>
<div style="display:flex;gap:10px;margin-top:10px">{ic("warn",20,"color:var(--muted)")}<span class="g">Il telefono è caldo, quindi la scansione è più lenta.</span></div>''')+'<p class="muted" style="padding:4px 16px 14px">Puoi uscire dall\'app o controllare quello che ha già trovato. I video si scansionano a parte, quando questa finisce.</p>'),dark=True)
save("75-pulisci-video",home(t="Video").replace(plist("Video"),WAIT+plist("Video")))
SUBL={t:gb(PLEFT[t]) for t in TY}
TRL=f'<div {T} class="card" style="margin:0 16px 8px;padding:10px 8px 10px 16px;min-height:56px;display:flex;align-items:center;gap:14px;flex:none">{ic("delete",24,"color:var(--muted)")}<div class="g"><b class="b">{gb(T_MB)} nel cestino.</b> <span class="muted">I file di oggi si eliminano il 23 gennaio.</span></div>{ic("right",24,"color:var(--muted)")}</div>'
save("16-pulisci-dopo",sb()+homebar()+ptabs("Foto",SUBL)+f'<div class="scroll">{total("Dalle foto puoi liberare ancora",gb(PLEFT["Foto"]),"Continua")}{TRL}{plist("Foto",SESSION)}</div>'+nav("p"))
PILL=f'<div {T} style="min-height:48px;border-radius:24px;background:var(--card);display:flex;align-items:center;gap:8px;padding:6px 12px 6px 20px;font-weight:500;flex:none"><span class="num" style="font-size:1.8rem;color:var(--keep)">41 GB</span>liberati finora{ic("right",22,"color:var(--muted)")}</div>'
def empty(pic,h,t,extra="",badge=False,pill=True): return f'<div class="scroll pad" style="display:flex;flex-direction:column;justify-content:center;align-items:center;text-align:center;padding-bottom:40px"><div style="width:96px;height:96px;border-radius:48px;background:var(--card);display:grid;place-items:center;color:var(--muted);position:relative;margin-bottom:24px;flex:none">{pic}{f'<span class="dot kd" style="position:absolute;right:-1px;bottom:-1px;width:32px;height:32px;border-radius:16px;box-shadow:0 0 0 3px var(--bg)">{ic("check",20)}</span>' if badge else ""}</div><h1 style="font-size:2.8rem;line-height:3.4rem">{h}</h1><p class="muted" style="font-size:1.6rem;line-height:2.4rem;margin:8px 0 20px;max-width:340px">{t}</p>{PILL if pill else ""}{extra}</div>'
LOGO='<img src="../img/icon.png" width="56" height="56" style="border-radius:16px">'
def two2(*b): return '<div style="display:flex;flex-direction:column;align-items:center;gap:4px;margin-top:12px">'+"".join(b)+'</div>'
E17=("Niente da pulire tra le foto","Hai controllato tutte quelle trovate. Le foto nuove si analizzano ogni notte, durante la ricarica.",two2(btn(f"Passa ai video, {gb(PT['Video'])}","out",s=True),txt("Vedi cosa occupa di più")),True)
save("17-niente-da-pulire",sb()+homebar()+ptabs("Foto",{"Foto":DONEQ_})+empty(LOGO,*E17)+nav("p"),dark=True)
ALLOK={t:DONEQ_ for t in TY}
save("78-tutto-a-posto",sb()+homebar()+ptabs("Foto",ALLOK)+empty(LOGO,"Niente da pulire","Hai controllato foto, video, audio e file. Quello che arriva si analizza ogni notte, durante la ricarica.",two2(btn("Vedi cosa occupa di più","out",s=True)),True)+nav("p"))
def novideo(): return empty(ic("video",40),"I video non sono ancora stati scansionati","Hanno una scansione a parte, più lenta di quella delle foto. Puoi avviarla ora o programmarla per stanotte. Poi si aggiorna ogni notte.",f'<div style="display:flex;flex-wrap:wrap;justify-content:center;gap:8px">{btn("Scansiona i video","pri",s=True)}{btn("Programma","out",s=True)}</div>',pill=False)
save("77-video-da-scansionare",sb()+homebar("Scansione dei video","mai fatta")+ptabs("Video",NOTV)+novideo()+nav("p"))

def snk(t,*a): return f'<div class="snk"><span style="flex:1 1 150px;padding:8px 0">{t}</span><span style="display:flex;flex-wrap:wrap;margin-left:auto">{"".join(txt(x,"font-weight:700" if k==0 else "font-weight:400") for k,x in enumerate(a))}{ib("close","",20)}</span></div>'
# ---------- review
def rbar(t,s,p=None,menu=True,info=True): return f'<div class="bar">{ib("back")}<div class="g" style="padding-left:4px"><h1>{t}</h1><div class="muted sm">{s}</div></div>{ib("info") if info else ""}{ib("sort") if menu else ""}</div>'+(lp(p,"margin:4px 16px 10px") if p is not None else "")

def acts(a,b="Salta"): return f'<div class="acts">{btn(DOT+a,m=True)}{btn(b,"out")}</div>'+GEST
def group(t,l,cols=3,kept=False,W=8):
    o=''
    for k,x in enumerate(l):
        n,pos,z,fl,facts,mark=x
        o+=tile(n,"b" if mark=="b" else "" if kept else "r" if mark=="t" else "k" if mark=="h" else mark,tl=BEST if mark=="b" else (HRT if mark=="h" else ""),bl=facts.replace(" · ","<br>"),f=fl,pos=pos,zoom=z)
    act="Segna le copie" if kept else "Tieni tutte"
    return f'<div style="padding:0 16px 6px"><div style="display:flex;align-items:center;min-height:48px"><span class="g b">{t}</span>{txt(act,"color:var(--keep);padding-right:0")}</div><div style="display:grid;grid-template-columns:repeat({cols},1fr);gap:4px">{o}</div></div>'
G=[("3 foto simili",[("coast","50% 60%",1.0,"","12 MP · 4,1 MB","b"),("coast","50% 60%",1.04,"saturate(.85)","2 MP · 380 kB","t"),("coast","48% 60%",1.09,"contrast(.9)","3 MP · 610 kB","t")],3),
("2 foto simili",[("coffee","50% 50%",1.0,"","12 MP · 3,8 MB","b"),("coffee","54% 50%",1.1,"brightness(1.08)","12 MP · 3,1 MB","t")],2),
("5 foto simili",[("rain","50% 50%",1.0,"","50 MP · 11 MB","b"),("rain","50% 50%",1.05,"","12 MP · 4,0 MB","t"),("rain","54% 50%",1.03,"brightness(.9)","12 MP · 3,9 MB","t"),("rain","46% 50%",1.06,"saturate(.6)","12 MP · 3,7 MB","h"),("rain","50% 50%",1.02,"","2 MP · 410 kB","t")],3),
("2 foto simili",[("books","50% 50%",1.0,"","12 MP · 2,9 MB","b"),("books","52% 50%",1.08,"","2 MP · 290 kB","t")],2)]
def simili(mx=3): return sb()+rbar("Copie simili","Pagina 1 di 7 · 217 copie",14)+f'<div class="scroll">{"".join(group(t,l,min(c,mx)) for t,l,c in G)}</div>'+acts("Cestina 31, tieni 15")
save("06-copie-simili",simili()); save("39-piccolo-copie",simili(),360,640); save("43-testo15-copie",simili(2),fs=1.5)
def dur(t): return f'<span class="lab r">{ic("play")}{t}</span>'
def vgroup(t,l): return f'<div style="padding:0 16px 6px"><div style="display:flex;align-items:center;min-height:48px"><span class="g b">{t}</span>{txt("Tieni tutti","color:var(--keep);padding-right:0")}</div><div style="display:grid;grid-template-columns:1fr 1fr;gap:4px">{"".join(tile(n,"r" if m=="t" else m or "k",tl=(BEST if m=="b" else "")+dur(d)+(HRT if h else ""),bl=s,f=f,pos=p,zoom=z,ar="4/3") for n,m,d,s,h,f,p,z in l)}</div></div>'
# 6 candidates: 5 marked (one favourite, marked by hand), 1 kept
VG=[vgroup("3 video simili",[("park","b","0:48","210 MB",0,"","50% 50%",1.0),("park","t","0:48","86 MB",0,"saturate(.8)","50% 50%",1.03),("park","t","0:46","198 MB",0,"brightness(.92)","52% 50%",1.08)]),
vgroup("2 video simili",[("cat","b","1:10","302 MB",0,"","50% 40%",1.0),("cat","t","1:10","120 MB",1,"","50% 40%",1.04)]),
vgroup("4 video simili",[("fount","b","0:31","134 MB",0,"","50% 50%",1.0),("fount","t","0:31","58 MB",0,"","50% 50%",1.04),("fount","t","0:30","118 MB",0,"","52% 50%",1.08),("fount","","0:12","70 MB",0,"","48% 50%",1.1)])]
assert 86+198+120+58+118==580 and 580+70==650
vid=sb()+rbar("Copie simili","6 copie in 3 gruppi · 650 MB")+f'<div class="scroll">{"".join(VG)}</div>'+acts("Cestina 5, tieni 4")
save("07-copie-simili-video",vid)
save("08-preferito-conferma",vid+f'''<div class="scrim"></div><div class="dlg" style="top:270px"><div style="display:grid;place-items:center;margin-bottom:12px;color:var(--redtext)">{ic("heart")}</div><div class="h1">Spostare 5 video nel cestino?</div><p class="muted" style="margin:12px 0">In tutto 580 MB. Puoi ripristinare i file dal cestino per 30 giorni.</p><p class="b">1 di questi è tra i preferiti della galleria. Spostarlo comunque nel cestino?</p><div style="display:flex;flex-wrap:wrap;justify-content:flex-end;margin:14px -12px 0">{txt("Annulla")}{txt("Sposta comunque nel cestino","color:var(--redtext)")}</div></div>''')

B=[("cat",1,"50% 30%"),("fount",1,"50% 50%"),("pasta",0,"50% 50%"),("alley",1,"50% 40%"),("coast",1,"50% 60%"),("coffee",1,"50% 50%"),("rain",0,"40% 50%"),("books",1,"50% 50%"),("park",1,"50% 50%"),("desk",1,"50% 40%"),("fount",1,"20% 80%"),("cat",1,"40% 60%"),("alley",1,"80% 70%"),("flow",2,"30% 70%"),("park",1,"30% 30%"),("coffee",1,"70% 60%"),("rain",1,"70% 50%"),("coast",1,"20% 40%"),("books",1,"70% 50%"),("desk",1,"20% 80%"),("alley",1,"20% 20%")]
def grid(l,cols=3,pad=16,mk="t"): return f'<div style="display:grid;grid-template-columns:repeat({cols},1fr);gap:4px;padding:0 {pad}px">'+''.join(tile(a,mk if m==1 else "" if mk=="o" else "k",tl=HRT if m==2 else "",f="blur(1px)" if a in("pasta",) else "blur(2.6px)",pos=p,zoom=1.1+.12*(k%4)) for k,(a,m,p) in enumerate(l))+'</div>'
HINT='<div class="muted" style="padding:2px 16px 10px;flex:none">Il soggetto non è a fuoco. Vanno via quelle con il cestino, restano quelle con la spunta.</div>'
def sfoc(mk="t"): return sb()+rbar("Sfocate","Pagina 1 di 3 · 128 foto",33)+f'<div class="scroll">{HINT}{grid(B,mk=mk)}</div>'+acts("Cestina 45, tieni 3")


B2=[("desk",1,"60% 60%"),("rain",1,"20% 70%"),("coast",1,"70% 30%"),("cat",1,"60% 50%"),("books",0,"30% 60%"),("fount",1,"70% 40%"),("alley",1,"50% 80%"),("coffee",1,"30% 30%"),("park",1,"60% 70%"),("flow",1,"50% 30%"),("desk",1,"30% 20%"),("coast",1,"40% 80%"),("rain",2,"60% 30%"),("cat",1,"20% 40%"),("fount",1,"40% 20%"),("books",1,"50% 80%"),("alley",1,"30% 50%"),("park",1,"20% 60%"),("coffee",1,"50% 70%"),("desk",1,"70% 70%"),("rain",1,"50% 20%")]
save("65-annulla-tra-pagine",sb()+rbar("Sfocate","Pagina 2 di 3 · 128 foto",67)+f'<div class="scroll">{grid(B2)}</div>'+snk(f"45 foto nel cestino, {SF_P[0]} MB","Annulla")+acts("Cestina 43, tieni 5"))
save("09-griglia",sfoc()); save("40-piccolo-griglia",sfoc(),360,640); save("44-testo15-griglia",sfoc(),fs=1.5)
save("47-piccolo-testo15-copie",simili(2),360,640,fs=1.5)
save("48-piccolo-testo15-pulisci",home(),360,640,fs=1.5)
# full size
def strip(l,cur,s=52,blur="blur(1.4px)"):
    o=''
    for k,(a,m,p) in enumerate(l):
        o+=f'<div {T} style="padding:2px 0;flex:none"><div style="border-radius:11px;padding:3px;border:2px solid {"#fff" if k==cur else "transparent"}">'+img(a,w=f"{s-4}px",f=blur,pos=p,r=7,inner=(f'<span class="dot" style="position:absolute;right:2px;top:2px;width:18px;height:18px">{ic("delete",12)}</span>' if m==1 else f'<span class="dot" style="position:absolute;right:2px;top:2px;width:18px;height:18px;background:#cfe8e1;color:#06382f">{ic("check",12)}</span>'))+'</div></div>'
    return f'<div class="strip" style="display:flex;padding:0 10px;overflow:hidden;flex:none">{o}</div>'
def toggle(state):
    k,c=state=="k",state=="c"
    s="flex:1 1 0;min-height:60px;border-radius:30px;"
    return f'''<div style="display:flex;gap:4px;margin:6px 16px 8px;padding:4px;border-radius:34px;background:#23282b;flex:none"><div {T} class="btn" style="{s}{"background:#1e4a42;color:#cdf1e8" if k else "color:#fff"}">{ic("check") if k else ""}Tieni</div><div {T} class="btn" style="{s}{"background:#7a2723;color:#ffdad6" if c else "color:#fff"}">{ic("delete") if c else ""}Cestina</div></div>'''
CAP='<div class="sm muted" style="text-align:center;padding:0 16px 6px;flex:none">Il segno si applica quando confermi la pagina</div>'
def full(pic,pos,facts,why,st,strp,heart,extra="",top=None,off=""):
    return f'''<div class="black dark">{sb()}<div class="bar">{ib("close")}<div class="g big" style="padding-left:4px">{top or pos}</div>{heart}{ib("share")}{ib("more")}</div><div class="scroll" style="display:flex;align-items:center;position:relative">{pic}{extra}</div>
<div style="padding:10px 16px 8px;flex:none"><div class="big">{why}</div><div class="muted">{facts}</div></div><div style="flex:none;{off}">{strp}{toggle(st)}</div>{CAP}{GEST}</div>'''
def big(n,f="",pos="50% 50%",z=None,ar="3/4",inner=""): return img(n,ar,f=f,pos=pos,zoom=z,r=0,inner=inner)
HOFF=ib("hearto","opacity:.45"); HON=f'<div class="ib" {T} style="color:#ff8a85">{ic("heart")}</div>'; HOUT=ib("hearto")
save("10-schermo-intero",full(big("fount","blur(3.2px)"),"2 di 48","Camera · 4,1 MB · 12 MP","Sfocata, il soggetto non è a fuoco","c",strip(B[:8],1),HOFF),dark=True)
def mi(i,t,end=""): return f'<div class="mi" {T}>{ic(i,24,"color:var(--muted)")}<div class="g">{t}</div>{end}</div>'
save("11-schermo-intero-menu",full(big("flow","blur(1.6px)"),"14 di 48","Camera · 3,2 MB · 12 MP · Preferita","Sfocata, il soggetto non è a fuoco","k",strip(B[10:18],3),HON)+f'<div class="menu" style="top:96px;color:var(--text)">{mi("info","Dettagli del file")}{mi("block","Non suggerire mai questa cartella né le sue sottocartelle")}{mi("delete","Sposta nel cestino dopo la condivisione","<span class=\'sw off\'></span>")}</div>',dark=True)
CS=[("coast",3,"50% 60%"),("coast",1,"50% 60%"),("coast",1,"48% 60%")]
def flip(held):
    p=f'<div {T} class="btn s" style="position:absolute;z-index:3;left:50%;bottom:14px;transform:translateX(-50%);white-space:nowrap;{"background:#cfe8e1;color:#06382f" if held else "background:rgba(10,12,14,.78);color:#fff"}">{ic("flip",20)}{"Stai vedendo la migliore" if held else "Vedi la migliore"}</div>'
    if held: return full(big("coast",inner=p),"","Camera · 4,1 MB · 12 MP","Copia migliore: le altre le assomigliano","c",strip(CS,0,blur=""),HOFF,"","Migliore",off="opacity:.38")
    return full(big("coast","saturate(.85) blur(1.3px)",z=1.0,inner=p),"","WhatsApp Images · 380 kB · 2 MP","Sembra una copia di quella migliore","c",strip(CS,1,blur=""),HOFF,"","Copia 1 di 2")
save("12-confronto-copia",flip(False),dark=True); save("13-confronto-migliore",flip(True),dark=True)

# end of a category, end of the session
def nextc(c,lab,h="Prossima",u="foto"): return f'<div class="card" style="padding:16px;margin-top:auto"><div class="muted" style="margin-bottom:10px">{h}</div><div style="display:flex;align-items:center;gap:16px;--bg:var(--card)">{stack(c[3],c[4],c[5],54)}<div class="g"><div class="big">{c[0]}</div><div class="muted">{c[1]} {u}</div></div><div class="big">{gb(c[2])}</div></div><div {T} class="btn pri" style="margin-top:16px">{lab}{ic("right",22)}</div></div>'
def gone(l,n,f="",rows=2): k=4*rows; return f'<div style="display:grid;grid-template-columns:repeat(4,1fr);gap:4px;margin:16px 0 12px">'+''.join(img(a,f=f,pos=p,zoom=1.1) for a,p in l[:k-1])+img(l[k-1][0],f=(f+" brightness(.4)").strip(),pos=l[k-1][1],zoom=1.1,inner=f'<span class="big" style="position:absolute;inset:0;display:grid;place-items:center;color:#fff">+{n-k+1}</span>')+'</div>'
FOOT=f'<div class="foot muted sm">{ic("delete",18)}Tutto resta nel cestino fino al 23 gennaio</div>'
def rbody(v,s,th,undo,nx): return f'<div class="scroll pad" style="display:flex;flex-direction:column"><div class="num" style="font-size:5rem;line-height:5.2rem;margin:4px 0 4px -2px">{v}</div><p class="big" style="font-weight:400">{s}</p>{th}<div style="display:flex">{btn(ic("undo",20)+undo,"out",s=True)}</div>{nx}</div>{FOOT}'
def result(h,sub,*a): return sb()+f'<div class="bar">{ib("back")}<div class="g" style="padding-left:4px"><h1>{h}</h1>{f"<div class=\'muted sm\'>{sub}</div>" if sub else ""}</div></div>'+rbody(*a)+GEST
SF=[(a,p) for a,m,p in B if m==1]; SIM=[("coast","50% 60%"),("coffee","54% 50%"),("rain","50% 50%"),("books","52% 50%"),("coast","30% 60%"),("rain","20% 50%"),("coffee","20% 50%"),("coast","0 0"),("rain","80% 50%"),("books","20% 50%"),("coffee","80% 50%"),("coast","90% 50%")]
def end14(rows=3): return rbody(gb(490),"nel cestino, con 117 foto. Ne hai tenute 11.",gone(SF,117,"blur(1.6px)",rows),"Annulla e rimetti le 117 foto",nextc(cat("Foto","Screenshot"),"Vai a Screenshot"))
H14='<div class="bar">'+ib("back")+'<h1 class="g" style="padding-left:4px">Hai finito con Sfocate</h1></div>'
save("14-fine-categoria",sb()+H14+end14()+GEST); save("61-piccolo-fine-categoria",sb()+H14+end14(1)+GEST,360,640)
N15=f"{ALL_N:,}".replace(",",".")
def sumrows(): return f'<div style="margin:12px 0 16px;border-top:1px solid var(--line)">'+''.join(f'<div style="display:flex;gap:10px;padding:8px 0;border-bottom:1px solid var(--line)"><span class="g">{n}</span><span class="muted">{k} foto</span><b class="b" style="width:6.6rem;text-align:right">{gb(m)}</b></div>' for n,k,m in SUMMARY)+'</div>'
END15=("Hai finito con le foto","",gb(ALL_MB),f"nel cestino, con {N15} foto.")
U15="Annulla Sticker di WhatsApp, 400 foto"
def E15(t): return f'<div style="display:flex;flex-wrap:wrap;gap:8px;margin-top:16px">{btn("Torna a Pulisci",st="flex:1 1 auto")}{btn(t,"out",st="flex:1 1 auto")}</div>'
save("15-fine-foto",result(*END15,sumrows(),U15,E15(f"Passa ai video, {gb(PT['Video'])}")),dark=True)
save("126-fine-foto-senza-video",result(*END15,sumrows(),U15,E15(f"Passa ai file, {gb(PT['File'])}")))   # videos never scanned: the heaviest type that is ready


# ---------- Spazio
def types(on): return '<div class="types">'+''.join(f'<div {T} class="{"on" if n==on else ""}" style="flex:{v} 1 0">{n}<span>{v} GB</span></div>' for n,v in TYPES)+'</div>'
TOP=f'<div class="bar h"><h1 class="g">Spazio</h1>{txt(ic("folder",20)+"Cartelle")}{ib("settings")}</div>'
STO=f'<div class="muted sm pad" style="flex:none;padding-bottom:8px">{ibk(f"{USED} GB usati su {TOTAL}.")} {ibk(f"App e sistema {SYSTEM} GB.")}</div>'
def ubar(on): return '<div class="sbar">'+''.join(f'<i class="{"on" if n==on else ""}" style="flex:{v}"></i>' for n,v in TYPES)+f'<i class="sys" style="flex:{SYSTEM}"></i><i class="free" style="flex:{FREE}"></i></div>'
def shead(on,extra="",bar=None): return bar if bar else TOP+STO+ubar(on)+tabs(on,[(n,f"{v} GB") for n,v in TYPES])+extra
def sblocks(on): return TOP+STO+types(on)
def lhead(c,t="",i=None,on=False,w="",x=""): return f'<div style="display:flex;align-items:center;min-height:56px;padding:4px 4px 4px 16px;gap:12px;flex:none"><div {T} class="cw{" on" if on else ""}"><span class="chip" style="padding-right:8px">{c}{ic("down",20)}</span></div><span class="g muted fit" style="{w}">{t}</span><div style="display:flex;flex:none">{x}{ib(i) if i else ""}{ib("more")}</div></div>'
V=[("park","2,9 GB","6:12",""),("coast","1,8 GB","3:51",""),("fount","1,6 GB","3:24",""),("rain","1,2 GB","2:40","h"),("alley","960 MB","2:02","c"),("cat","870 MB","1:51",""),("!","640 MB","",""),("books","610 MB","1:18",""),("desk","540 MB","1:04",""),("pasta","520 MB","0:58","c"),("flow","480 MB","0:55",""),("notes","470 MB","0:52","")]
def noread(t="",ar="4/3",s=24): return f'<div class="im nr" {T} style="aspect-ratio:{ar}"><div>{ic("warn",s,"margin:0 auto 2px")}Non leggibile</div>{t}</div>'
def vt(v,sel):
    b=f'<b class="big" style="line-height:2rem">{v[1]}</b>'
    if v[0]=="!": return noread(tags(f'<span class="lab r">{ic("play")}</span>')+f'<span class="lab">{b}</span>'+EX)
    return tile(v[0],"s" if sel else "",tl=dur(v[2])+(HRT if v[3]=="h" else "")+('<span class="lab">Compresso</span>' if v[3]=="c" else ""),bl=b,ar="4/3")
def vgrid(n,sel=0,cols=2,l=None): return f'<div style="display:grid;grid-template-columns:repeat({cols},1fr);gap:4px;padding:0 16px">{"".join(vt(v,k<sel) for k,v in enumerate((l or V)[:n]))}</div>'
SVH=lhead("Tutti","Dal più grande")
save("18-spazio-video",sb()+shead("Video")+SVH+f'<div class="scroll">{vgrid(8)}</div>'+nav("s"),dark=True)
def sbar(n,s): return f'<div class="bar">{ib("close")}<div class="g big" style="padding-left:4px">{n} · {s}</div>{ib("more")}</div>'
def two(c,cs,t,ts): return f'<div class="acts" style="background:var(--card);border-radius:24px 24px 0 0;padding:12px 16px 4px;margin-bottom:-1px"><div {T} class="btn keepc" style="padding:8px 14px">{ic("compress",22)}<span style="text-align:left">{c}<small>{cs}</small></span></div><div {T} class="btn redc" style="padding:8px 14px">{ic("delete",22)}<span style="text-align:left">{t}<small>{ts}</small></span></div></div><div class="gest" style="background:var(--card)"></div>'
def keeptrash(n,z): return f'<div class="acts" style="background:var(--card);border-radius:24px 24px 0 0;padding:12px 16px 4px;margin-bottom:-1px"><div {T} class="btn out ko" style="padding:8px 14px">Tieni {n}</div><div {T} class="btn redc" style="padding:8px 14px">{ic("delete",22)}<span style="text-align:left">Cestina {n}<small>{z}</small></span></div></div><div class="gest" style="background:var(--card)"></div>'
def ssel(): return sb()+shead("Video",bar=sbar("3 video",gb(PICK_NOW)))+f'<div class="scroll">{vgrid(12,3)}</div>'+two("Comprimi 2 di 3",f"risparmi circa {gb(PICK_C_NOW-PICK_AFTER)}","Cestina 3",gb(PICK_NOW))
save("19-spazio-selezione",ssel(),dark=True); save("59-piccolo-testo15-spazio",sb()+shead("Video")+SVH+f'<div class="scroll">{vgrid(6)}</div>'+nav("s"),360,640,dark=True,fs=1.5); save("41-piccolo-spazio",ssel(),360,640,dark=True); save("45-testo15-spazio",ssel(),dark=True,fs=1.5)
F=[("books","24 MB","8 MB",""),("desk","15 MB","5 MB",""),("rain","14 MB","","m"),("pasta","10 MB","4 MB",""),("coast","9,8 MB","3 MB","h"),("cat","9,1 MB","","c"),("alley","8,7 MB","3 MB",""),("park","8,2 MB","3 MB",""),("coffee","7,9 MB","","k"),("fount","7,4 MB","3 MB",""),("flow","7,1 MB","2 MB",""),("notes","6,8 MB","2 MB",""),("board","6,6 MB","2 MB",""),("rain","6,1 MB","2 MB",""),("cat","6,0 MB","2 MB","")]
FEXT={"c":"già compressa","k":"","m":"","h":"","":""}
def fgrid(sel=0,cols=3): return f'<div style="display:grid;grid-template-columns:repeat({cols},1fr);gap:4px;padding:0 16px">'+''.join(tile(n,"s" if k<sel else "",tl=(HRT if x=="h" else "")+({"k":'<span class="lab">Tenuta</span>',"c":'<span class="lab">Compressa</span>'}.get(x,"")),bl=f'<b class="b" style="font-size:1.4rem">{a}</b>',pos=f"{30+13*(k%4)}% 50%",zoom=1+.08*(k%3)) for k,(n,a,b,x) in enumerate(F))+'</div>'
def radio(t,on=False): return f'<div class="mi" {T}><span style="width:20px;height:20px;border-radius:10px;border:2px solid var(--{"text" if on else "outline"});display:grid;place-items:center;flex:none;margin:0 2px">{"<i style=width:10px;height:10px;border-radius:5px;background:var(--text)></i>" if on else ""}</span>{t}</div>'
def fsp(m): return sb()+shead("Foto")+lhead("Tutte","Dalla più grande")+f'<div class="scroll">{fgrid()}</div>'+nav("s")+m
save("20-spazio-foto-filtro",fsp(f'<div class="menu" style="top:238px;right:auto;left:16px;width:230px">{radio("Tutte",True)}{radio("Da rivedere")}{radio("Comprimibili")}</div>'))
save("50-spazio-selezione-menu",ssel()+f'<div class="menu" style="top:96px">{mi("check","Seleziona tutta la pagina")}{mi("heart2","Segna come tenuti")}{mi("info","Cosa si può comprimere")}</div>',dark=True)
save("62-spazio-menu",sb()+shead("Video")+SVH+f'<div class="scroll">{vgrid(8)}</div>'+nav("s")+f'<div class="menu" style="top:238px;right:8px;width:270px">{mi("check","Seleziona tutta la pagina")}{mi("info","Cosa si può comprimere")}</div>',dark=True)
F48=[("coast","3,9 MB"),("alley","3,9 MB"),("desk","3,8 MB"),("books","3,8 MB"),("park","3,8 MB"),("coffee","3,8 MB"),("rain","3,7 MB"),("cat","3,7 MB"),("board","3,7 MB"),("fount","3,7 MB"),("pasta","3,6 MB"),("notes","3,6 MB")]
PAGER=f'<div style="display:flex;align-items:center;justify-content:center;gap:8px;min-height:64px">{ib("right","opacity:.4;transform:scaleX(-1)")}<span class="b" style="min-width:140px;text-align:center">Pagina 1 di {PAGES}</span>{ib("right")}</div>'
save("51-spazio-fine-pagina",sb()+shead("Foto")+lhead("Tutte","Dalla più grande")+f'<div class="scroll" style="display:flex;flex-direction:column;justify-content:flex-end"><div style="display:grid;grid-template-columns:repeat(3,1fr);gap:4px;padding:0 16px">{"".join(tile(a,bl=f"<b class=b style=font-size:1.4rem>{s}</b>",pos=f"{35+9*(k%4)}% 50%") for k,(a,s) in enumerate(F48))}</div>{PAGER}</div>'+nav("s"))
def job(t,s,p,b,i): return f'<div class="card" style="margin:8px 16px 0;padding:6px 4px 8px 16px;flex:none"><div style="display:flex;align-items:center"><div {T} class="g" style="min-height:48px;padding:4px 0"><div class="b" style="display:flex;align-items:center">{t}{ic("right",20,"color:var(--muted)")}</div><div class="muted sm">{s}</div></div>{ib(i)}</div>{lp(p,"margin:2px 12px 4px 0")}</div>'
JOB=job("Compressione 5 di 12","41 MB risparmiati finora",36,"","pause")
V2=V[3:]
VC=[("alley","960 MB","2:02","c"),("pasta","520 MB","0:58","c"),("coast","410 MB","0:51","c")]+[(a,z,d,"c") for a,z,d in (("cat","380 MB","1:51"),("park","350 MB","1:44"),("books","310 MB","1:18"),("desk","290 MB","1:04"),("fount","260 MB","0:49"),("rain","240 MB","0:47"),("flow","210 MB","0:44"))]
assert 960+520+410==1890
save("81-spazio-niente-da-comprimere",sb()+sbar("3 video","1,9 GB")+f'<div class="scroll">{vgrid(10,3,l=VC)}</div>'+keeptrash(3,"1,9 GB"))
save("25-spazio-cestinati",sb()+shead("Video",JOB)+SVH+f'<div class="scroll">{vgrid(8,l=[V[2]]+V2)}</div>'+snk(f"2 video nel cestino, {gb(PICK_C_NOW)}","Annulla","Libera ora")+nav("s"),dark=True)

# compression
def comp(n,a,b,h="min(340px,38vh)",pos="50% 45%",extra="",z=1.12,play=False):
    return f'<div style="position:relative;margin:0 16px;flex:none">{img(n,h=h,r=12,pos=pos,zoom=z,inner=f"<span class=lab style=bottom:auto;top:6px;left:6px;max-width:46%>{a}</span><span class=lab style=bottom:auto;top:6px;left:auto;right:6px;max-width:46%>{b}</span>"+extra)}<div style="position:absolute;left:50%;margin-left:-1px;top:0;bottom:0;width:2px;background:#fff;z-index:3"></div><div {T} style="position:absolute;z-index:3;left:50%;top:50%;margin:-24px;width:48px;height:48px;border-radius:24px;background:#fff;color:#14181b;display:flex;align-items:center;justify-content:center;box-shadow:0 1px 5px rgba(0,0,0,.4)">{ic("right",22,"transform:scaleX(-1);margin-right:-3px")}{ic("right",22,"margin-left:-3px")}</div>{f'<div {T} style="position:absolute;z-index:3;right:6px;bottom:6px;width:48px;height:48px;border-radius:24px;background:rgba(10,12,14,.76);color:#fff;display:grid;place-items:center">{ic("pause")}</div>' if play else ""}</div>'
def thumbs(l,note): return f'<div style="display:flex;gap:4px;padding:8px 16px 0;align-items:center;flex:none">'+''.join(f'<div {T} style="flex:none;border-radius:13px;padding:3px;border:2px solid {"var(--text)" if k==0 else "transparent"}">{img(n,w="52px",r=8)}</div>' for k,n in enumerate(l))+f'<span class="muted g sm" style="padding-left:8px">{note}</span></div>'
def saving(a,b,s): return f'<div class="pad" style="flex:none;padding-top:8px"><div class="num" style="font-size:3rem;line-height:3.4rem">{a} → {b}</div><div class="muted">{s}</div></div>'
def seg(l,on,st=""): return f'<div class="seg" style="{st}">'+''.join(f'<div {T} class="{"on" if x==on else ""}">{ic("check") if x==on else ""}{x}</div>' for x in l)+'</div>'
def capr(t,l,on): return f'<div class="b pad" style="padding-top:10px;padding-bottom:6px;flex:none">{t}</div>'+seg(l,on,"margin:0 16px")
def loss(t,l,b="Tutto questo torna solo ripristinando l'originale dal cestino di Anteater, entro 30 giorni."): return f'<div class="warn" style="margin:12px 16px 0"><div class="big" style="display:flex;gap:10px;align-items:center">{ic("warn",22,"color:var(--redtext)")}Cosa perdi</div>'+''.join(f'<p style="margin-top:6px">{x}</p>' for x in l)+f'<p class="b" style="margin-top:6px">{b}</p></div>'
CB=lambda n:f'<div class="acts" style="border-top:1px solid var(--line)">{btn(f"Comprimi {n}",m=True)}{btn("Programma","out")}</div>'+GEST
vbar=f'<div class="bar">{ib("close")}<h1 class="g" style="padding-left:4px">Comprimi 2 video</h1></div>'
vtop=comp("park","Originale<br>2,9 GB · 2160p · 60 fps","Compresso<br>circa 0,6 GB · 1080p · 60 fps","262px",play=True)+thumbs(["park","coast"],"Tre secondi di ogni video, prima e dopo. Pizzica per ingrandire.")+saving(gb(PICK_C_NOW),"0,9 GB",f"Risparmi circa {gb(PICK_C_NOW-PICK_AFTER)}. È una stima, dal bitrate di ogni video.")+capr("Risoluzione, al massimo",["Originale","1440p","1080p","720p"],"1080p")+capr("Frequenza dei fotogrammi, al massimo",["30 fps","60 fps"],"60 fps")
vend=f'<div style="margin:12px 16px 0" class="note"><div class="big">1 video resta com\'è</div><p style="margin-top:4px">Quello da 1,6 GB è HDR10 o HDR10+, e perderebbe l\'HDR.</p></div>'+loss("",["La data, il luogo e la rotazione restano. I dati di Samsung su come è stato registrato il video no.","1 video in slow motion perde la modifica dello slow motion di Samsung. La parte lenta resta lenta e il resto va a velocità normale, ma non potrai più cambiarle."])+f'<p class="muted pad" style="padding-top:12px">1 video HDR resta HDR (HLG), senza essere trasformato in SDR.</p><p class="muted pad" style="padding-top:8px">Comprimere richiede circa quanto durano i video, o di più, e il telefono può scaldarsi. Puoi fermarti in qualsiasi momento.</p>'
def shift(px,b): return f'<div class="scroll"><div style="margin-top:-{px}px">{b}</div></div>'
save("21-comprimi-video",sb()+vbar+f'<div class="scroll">{vtop}{vend}</div>'+CB("2 video"))
save("22-comprimi-video-fine",sb()+vbar+shift(404,vtop+vend)+CB("2 video"))
def cfoto(): return sb()+f'<div class="bar">{ib("close")}<h1 class="g" style="padding-left:4px">Comprimi 3 foto</h1></div><div class="scroll">'+comp("books","Originale<br>24 MB · 200 MP","Compressa<br>8 MB · 50 MP","236px")+thumbs(["books","desk","pasta"],"Trascina la linea per confrontare. Pizzica per ingrandire.")+f'{seg(["Alta qualità","Bilanciato","Più piccolo"],"Bilanciato","margin:8px 16px 4px")}'+saving("49 MB","17 MB","Risparmi circa 32 MB. Fino a 50 MP.")+loss("",["La data, il luogo, i dati della fotocamera e le informazioni sulla modalità di scatto restano. La copia compressa perde anche:","• Il Ripristina originale di Samsung Gallery, per 1 foto modificata che questo livello ridimensiona","• Le modifiche, le valutazioni, le parole chiave, le didascalie e i tag delle persone salvati da altre app, in 1 foto"])+'</div>'+CB("3 foto")
save("23-comprimi-foto",cfoto())
def q(t,h,s,p,b): return f'<div class="card" style="margin:0 16px 8px;padding:14px 16px"><div class="muted sm">{t}</div><div class="big">{h}</div>{lp(p,"margin:10px 0 8px") if p is not None else ""}<div class="muted">{s}</div><div style="display:flex;flex-wrap:wrap;gap:8px;margin-top:10px">{b}</div></div>'
def cpage(*a): return sb()+f'<div class="bar">{ib("back")}<h1 class="g" style="padding-left:4px">Compressioni</h1></div><div class="scroll">'+"".join(a)+f'<p class="muted pad" style="padding-top:4px">Un video in corso ricomincia dall\'inizio quando riprendi. Quello che è già compresso resta compresso.</p></div>{GEST}'
DONEQ=q("Foto, ieri","10 foto compresse","Risparmiati 96 MB. 2 foto non sono diventate più piccole, quindi sono rimaste com'erano.",None,btn("Fatto","pri",s=True)+btn("Ripristina gli originali","out",s=True))
save("24-compressioni",cpage(q("Foto","Compressione 5 di 12","41 MB risparmiati finora",36,btn("Metti in pausa","out",s=True)),q("Video","In pausa, ne restano 3 su 5","2,1 GB risparmiati finora",40,btn("Riprendi","pri",s=True)+btn("Programma","out",s=True)+btn("Termina","out",s=True)),q("Video","2 video, parte dopo le altre","Risparmio stimato: 3,8 GB",None,btn("Metti in pausa","out",s=True)+btn("Annulla","out",s=True)),DONEQ))
BATT=f'<span style="display:flex;gap:10px;margin-top:10px;color:var(--text)">{ic("warn",20,"color:var(--redtext)")}<span class="g">Il telefono può fermare la compressione quando usi altre app. In quel caso il video in corso ricomincia dall\'inizio.</span></span>'
save("52-compressione-programmata",cpage(q("Video","Parte dopo le ore 23:00, durante la ricarica",f"2 video. Risparmio stimato: {gb(PICK_C_NOW-PICK_AFTER)}.{BATT}",None,btn("Avvia ora","pri",s=True)+btn("Annulla","out",s=True)+btn("Consenti in background","out",s=True)),DONEQ))

# lists
def lrow(i,t,s,z,sel=False,play=False,mark=None):
    dead=i=="dead"
    a=f'<div class="ib" {T if play and not dead else ""} style="{"background:var(--card);background-clip:content-box;padding:4px" if play and not dead else ""}">{ic("note" if dead else i,24,"color:var(--muted)" if dead or not play else "")}</div>'
    if sel: a=f'<div class="ib" style="background:var(--pri);background-clip:content-box;padding:4px;color:var(--onpri)">{ic("check")}</div>'
    m="" if mark is None else f'<span style="width:26px;flex:none">{KEEPD if mark=="b" else DOT if mark else ""}</span>'
    return f'<div class="row" {T} style="padding:4px 4px 4px 12px;gap:8px;min-height:68px;{"background:var(--raised)" if sel else ""}">{a}<div class="g"><div class="big nm">{t}</div><div class="muted sm">{s}</div></div><span class="b" style="white-space:nowrap">{z}</span>{m}<div class="ib" {T} style="margin-left:-8px">{ic("full",20,"color:var(--muted)")}</div></div>'
def radio2(t,n,on=False): return radio(t,on).replace(t+"</div>",f'<span class="g">{t}</span><span class="muted">{n}</span></div>')
AU=[("Concerto in piazza.wav","Music · 41:20","412 MB"),("Prove in sala.wav","Music · 33:54","338 MB"),("Vecchia raccolta.wma","Music · non riproducibile","96 MB"),("Lezione 14 ottobre.m4a","Recordings · 1:04:12","61 MB"),("Intervista.m4a","Recordings · 52:40","50 MB"),("AUD-20261011-WA0007.m4a","WhatsApp Audio · 47:05","44 MB"),("Viaggio.flac","Music · 4:06","31 MB")]
def player(n,a,b,p): return f'<div class="card" style="margin:8px 16px;padding:4px 4px 8px 16px;flex:none"><div style="display:flex;align-items:center"><div class="g b" style="overflow:hidden;text-overflow:ellipsis;white-space:nowrap">{n}</div>{txt("1,5x")}{ib("close")}</div><div style="display:flex;align-items:center;gap:8px;padding-right:12px;margin-left:-12px">{ib("pause")}<div class="g" {T} style="height:48px;display:flex;align-items:center;position:relative"><div style="height:4px;border-radius:2px;background:var(--outline);width:100%"></div><div style="position:absolute;left:0;height:4px;border-radius:2px;background:var(--text);width:{p}%"></div><div style="position:absolute;left:{p}%;width:16px;height:16px;border-radius:8px;background:var(--text);margin-left:-8px"></div></div><span class="sm b">{a} / {b}</span></div></div>'
PLAY=player("Lezione 14 ottobre.m4a","18:02","1:04:12",28)
save("26-spazio-audio",sb()+shead("Audio")+lhead("Tutti","Dal più grande","sort")+f'<div class="scroll">{"".join(lrow("pause" if k==3 else "dead" if k==2 else "play",*a,play=True) for k,a in enumerate(AU))}</div>'+PLAY+nav("s"))
AU2=[("Assemblea.m4a","Recordings · 28:15","27 MB"),("AUD-20260918-WA0003.m4a","WhatsApp Audio · 24:50","23 MB"),("Saggio di fine anno.mp3","Music · 18:02","22 MB"),("Podcast 12.mp3","Download · 21:30","20 MB")]
VN=[("PTT-20261104-WA0011.opus","WhatsApp Voice Notes · 14:32","8,1 MB"),("PTT-20261021-WA0004.opus","WhatsApp Voice Notes · 11:08","6,4 MB"),("PTT-20260912-WA0019.opus","WhatsApp Voice Notes · 9:50","5,6 MB"),("PTT-20260830-WA0002.opus","WhatsApp Voice Notes · 9:12","5,2 MB"),("PTT-20260802-WA0007.opus","WhatsApp Voice Notes · 8:40","4,9 MB"),("PTT-20260719-WA0001.opus","WhatsApp Voice Notes · 7:58","4,5 MB"),("PTT-20260711-WA0013.opus","WhatsApp Voice Notes · 7:15","4,1 MB"),("PTT-20260628-WA0005.opus","WhatsApp Voice Notes · 6:44","3,8 MB"),("PTT-20260615-WA0008.opus","WhatsApp Voice Notes · 6:20","3,6 MB"),("PTT-20260601-WA0010.opus","WhatsApp Voice Notes · 5:59","3,4 MB")]
def arows(l): return "".join(lrow("dead" if "wma" in a[0] else "play",*a,play=True) for a in l)
save("82-spazio-audio-filtro",sb()+shead("Audio")+lhead("Tutti","Dal più grande","sort")+f'<div class="scroll">{arows(AU+AU2)}</div>'+nav("s")+f'<div class="menu" style="top:238px;right:auto;left:16px;width:290px">{radio2("Tutti","3 GB",True)}{"".join(radio2(n,gb(m) if m>=1000 else f"{m} MB") for n,_,m in AUDIO_SRC)}</div>')
save("83-spazio-audio-filtrato",sb()+shead("Audio")+lhead(ic("filter",18)+"Messaggi vocali","1,1 GB","sort",True)+f'<div class="scroll">{arows(VN)}</div>'+nav("s"))
save("85-testo15-audio-filtrato",sb()+shead("Audio")+lhead(ic("filter",18)+"Messaggi vocali","1,1 GB","sort",True)+f'<div class="scroll">{arows(VN)}</div>'+nav("s"),360,640,dark=True,fs=1.5)
FI=[("zip","Backup foto 2024.zip","Download · Archivio","2,4 GB"),("zip","Vecchio telefono.zip","Documents · Archivio","1,9 GB"),("doc","Mappa Europa.map","Download · Altro","1,2 GB"),("doc","Manuale lavatrice.pdf","Download · Documento","184 MB"),("apk","mappe-offline.apk","Download · APK, già installato","152 MB"),("doc","Slide corso.pdf","Documents · Documento","96 MB"),("zip","tesi-finale.zip","Documents · Archivio","88 MB"),("doc","Catalogo 2026.pdf","WhatsApp Documents · Documento","61 MB"),("apk","lettore-libri.apk","Download · APK","58 MB"),("zip","Loghi.zip","Download · Archivio","52 MB")]
FK=[("Archivi",84,5100),("Altro",301,2300),("Documenti",206,1200),("APK",21,400)]; assert (sum(x[1] for x in FK),sum(x[2] for x in FK))==(COUNT["File"],TYPES_["File"]*1000)
# Organizza Download: the first row of the list, so it scrolls away with it. No size and no expand icon, so it does not look like a file
ORG=f'<div {T} style="display:flex;align-items:center;gap:12px;min-height:56px;padding:4px 16px;margin-bottom:4px;border-bottom:1px solid var(--line)"><div style="width:40px;display:grid;place-items:center;flex:none;color:var(--muted)">{ic("move")}</div><span class="g b">Organizza Download</span>{ic("right",22,"color:var(--muted);margin-right:1px")}</div>'
def sfile(n): return sb()+shead("File")+lhead("Tutti","Dal più grande")+f'<div class="scroll">{ORG}{"".join(lrow(*a) for a in FI[:n])}</div>'+nav("s")
save("128-spazio-file",sfile(10)); save("130-piccolo-spazio-file",sfile(6),360,640); save("131-piccolo-testo15-spazio-file",sfile(3),360,640,dark=True,fs=1.5)
save("124-spazio-file-filtro",sb()+shead("File")+lhead("Tutti","Dal più grande")+f'<div class="scroll">{ORG}{"".join(lrow(*a) for a in FI)}</div>'+nav("s")+f'<div class="menu" style="top:238px;right:auto;left:16px;width:250px">{radio2("Tutti","9 GB",True)}{"".join(radio2(n,gb(m)) for n,_,m in FK)}</div>',dark=True)
FC3=[("books","24 MB",""),("desk","15 MB",""),("cat","9,1 MB","c"),("rain","14 MB",""),("pasta","10 MB",""),("coast","9,8 MB","h"),("alley","8,7 MB",""),("park","8,2 MB",""),("coffee","7,9 MB",""),("fount","7,4 MB","c"),("flow","7,1 MB",""),("notes","6,8 MB",""),("board","6,6 MB",""),("rain","6,1 MB",""),("cat","6,0 MB","")]
save("125-spazio-ricomprimi",sb()+sbar("3 foto","48 MB")+f'<div class="scroll"><div data-g style="display:grid;grid-template-columns:repeat(3,1fr);gap:4px;padding:0 16px">'+"".join(tile(a,"s" if k<3 else "",tl=(HRT if c=="h" else '<span class="lab">Compressa</span>' if c else ""),bl=f'<b class="b" style="font-size:1.4rem">{s}</b>',pos=f"{30+13*(k%4)}% 50%",zoom=1+.08*(k%3)) for k,(a,s,c) in enumerate(FC3))+'</div></div>'+two("Comprimi 3","1 per la seconda volta","Cestina 3","48 MB"))
assert round(24+15+9.1)==48
def fsel(): return sb()+sbar("2 file","2,6 GB")+f'<div class="scroll">{"".join(lrow(*a,sel=k in(0,3)) for k,a in enumerate(FI))}</div>'+keeptrash(2,"2,6 GB")
def asel(): return sb()+sbar("3 audio","484 MB")+f'<div class="scroll">{"".join(lrow("dead" if k==2 else "play",*a,sel=k in(1,2,4),play=True) for k,a in enumerate(AU+AU2))}</div>'+keeptrash(3,"484 MB")
save("27-spazio-file",fsel(),dark=True); save("66-spazio-audio-selezione",asel()); save("67-piccolo-file-selezione",fsel(),360,640,dark=True); save("68-piccolo-testo15-audio-selezione",asel(),360,640,fs=1.5)
assert 2400+184==2584 and 338+96+50==484
# audio and files inside a review category
AB=[("PTT-20261104…0011.opus","WhatsApp Voice Notes · 0:02","0,9 MB",1),("PTT-20261104…0009.opus","WhatsApp Voice Notes · 0:03","0,9 MB",1),("Registrazione 12.m4a","Recordings · 0:01","0,8 MB",1),("AUD-20261020…0002.m4a","WhatsApp Audio · 0:04","0,8 MB",0),("PTT-20261019…0003.opus","WhatsApp Voice Notes · 0:02","0,7 MB",1),("Prova microfono.wma","Music · non riproducibile","0,7 MB",1),("PTT-20261009…0012.opus","WhatsApp Voice Notes · 0:01","0,6 MB",1),("Registrazione 9.m4a","Recordings · 0:03","0,6 MB",1),("PTT-20260930…0004.opus","WhatsApp Voice Notes · 0:02","0,5 MB",1)]
def audio(pl=None): return sb()+rbar("Audio brevi","Pagina 1 di 2 · 52 audio",50,False)+f'<div class="scroll"><div class="muted pad" style="padding-bottom:6px">Durano pochi secondi. Vanno via quelli con il cestino, restano quelli con la spunta.</div>{"".join(lrow("pause" if n==pl else "dead" if "wma" in n else "play",n,s,z,play=True,mark=m or "b") for n,s,z,m in AB)}</div>'+(player(pl,"0:01","0:03",38) if pl else "")+acts("Cestina 47, tieni 3")
P2=[("PTT-20260904…0006.opus","WhatsApp Voice Notes · 0:02","0,4 MB",1),("Registrazione 3.m4a","Recordings · 0:04","0,3 MB",0)]
save("79-audio-annulla-e-ascolto",sb()+rbar("Audio brevi","Pagina 2 di 2 · 52 audio",100,False)+f'<div class="scroll">{"".join(lrow("pause" if k else "play",n,s,z,play=True,mark=m or "b") for k,(n,s,z,m) in enumerate(P2))}</div>'+snk("47 audio nel cestino, 18 MB","Annulla")+player(P2[1][0],"0:01","0:04",25)+acts("Cestina 1, tieni 1"))
save("53-categoria-audio",audio()); save("64-categoria-audio-ascolto",audio(AB[1][0]))
def fgroup(t,l): return f'<div><div style="display:flex;align-items:center;min-height:48px;padding:0 4px 0 16px"><span class="g b">{t}</span>{txt("Tieni tutti","color:var(--keep)")}</div>{"".join(lrow(i,n,s,z,mark="b" if m is None else m) for i,n,s,z,m in l)}</div>'
save("54-categoria-file",sb()+rbar("Copie identiche","9 copie in 3 gruppi · 44 MB",None,False)+f'<div class="scroll">{fgroup("3 file identici, 12 MB ciascuno",[("doc","Dispensa fisica.pdf","Documents","12 MB",None),("doc","Dispensa fisica (1).pdf","Download","12 MB",1),("doc","Dispensa fisica.pdf","WhatsApp Documents","12 MB",1)])}{fgroup("2 file identici, 8 MB ciascuno",[("zip","Foto viaggio.zip","Documents","8 MB",None),("zip","Foto viaggio-1.zip","Download","8 MB",1)])}{fgroup("7 file identici, 2 MB ciascuno",[("doc","Orario treni.pdf","Documents","2 MB",None)]+[("doc",f"Orario treni ({k}).pdf","Download","2 MB",1) for k in range(1,7)])}</div>'+acts("Cestina 9, tieni 3"),dark=True)
assert 2*12+8+6*2==44

# folders
GBF={a:b for a,b,_ in FOLDERS}
def mixc(p): return "#"+"".join(f"{round(a+(b-a)*p/100):02x}" for a,b in ((0xef,0xcf),(0xef,0xcf),(0xeb,0xc8)))   # card to track, light theme
def blk(x,y,w,h,n,on=False,mix=0): return f'<div {T if min(w*3.8,h*2.4)>=48 else ""} style="position:absolute;left:{x}%;top:{y}%;width:{w}%;height:{h}%;padding:2px"><div style="height:100%;border-radius:12px;padding:{"8px 10px" if w>20 else "6px 7px"};overflow:hidden;position:relative;{"background:var(--pri);color:var(--onpri)" if on else f"background:{mixc(mix)};border:1px solid var(--track)"}"><div class="b">{n}</div><div class="sm">{GBF[n]} GB</div>{f'<span style="position:absolute;right:10px;bottom:10px">{ic("check",22)}</span>' if on else ""}</div></div>'
def tmap(h=236,tall=False): return f'<div style="position:relative;height:{h}px;margin:0 14px;flex:none">{blk(0,0,68,100,"DCIM",mix=85)}{blk(68,0,32,48,"WhatsApp",True)}{blk(68,48,32,28,"Download",mix=45)}{blk(68,76,32,13,"Movies",mix=20)+blk(68,89,32,11,"Altre") if tall else blk(68,76,17.5,24,"Movies",mix=20)+blk(85.5,76,14.5,24,"Altre")}</div>'
def frow(n,g,k,on=False): return f'<div {T} style="display:flex;align-items:center;gap:14px;min-height:56px;padding:6px 16px;{"background:var(--raised)" if on else ""}">{ic("folder",22,f"color:var(--{'text' if on else 'muted'})")}<div class="g"><div style="display:flex;gap:10px"><span class="g b">{n}</span><span class="muted">{f"{k:,}".replace(",",".")} file</span><b class="b" style="min-width:5rem;text-align:right">{g} GB</b></div><div style="height:4px;border-radius:2px;margin-top:5px;background:var(--{'track' if on else 'raised'})"><div style="height:4px;border-radius:2px;width:{g/sum(GBF.values())*100:.1f}%;background:var(--{'text' if on else 'outline'})"></div></div></div></div>'
FC=f'<div class="card" style="margin:10px 16px 8px;padding:14px 16px"><div class="big">WhatsApp</div><div class="muted">14 GB, 6.204 file. 9 GB sono video.</div><div style="display:flex;flex-wrap:wrap;gap:8px;margin-top:12px">{btn("File più grandi","pri",s=True,st="flex:1 1 auto")}{btn("Apri sottocartelle","out",s=True,st="flex:1 1 auto")}</div><div style="display:flex;margin:4px -12px -8px">{txt(ic("block",20,"color:var(--muted)")+"Escludi questa cartella")}</div></div>'
save("28-cartelle",sb()+f'<div class="bar">{ib("back")}<h1 class="g" style="padding-left:4px">Cartelle</h1><span class="muted" style="padding-right:12px">{sum(GBF.values())} GB in tutto</span></div><div class="scroll">{tmap()}{FC}{"".join(frow(*f,on=f[0]=="WhatsApp") for f in FOLDERS)}</div>{GEST}')

# ---------- Cestino
def th(l,n,cols=4): return f'<div {T} style="display:grid;grid-template-columns:repeat({cols},1fr);gap:4px">'+''.join(img(a,f=f,inner=(f'<span class="lab r" style="padding:3px 5px">{ic("play")}</span>' if v else "")) for a,f,v in l[:3])+img(l[3][0],f="brightness(.4)",inner=f'<span class="big" style="position:absolute;inset:0;display:grid;place-items:center;color:#fff">+{n}</span>')+'</div>'
def day(t,n,m,d,l,on=False,w="file"): return f'<div style="padding:4px 16px 12px;{"background:var(--raised);border-radius:20px" if on else ""}"><div style="display:flex;flex-wrap:wrap;align-items:center"><div {T} style="flex:1 1 150px;min-height:56px;padding:6px 0"><div class="big">{t}&nbsp;{ic("right",20,"display:inline-block;vertical-align:-4px;margin-left:-4px")}</div><div class="muted"><span style="display:inline-block">{n} {w}, {gb(m)}.&nbsp;</span><span style="display:inline-block">{d} giorni rimasti</span></div></div>{txt(ic("undo",20)+f"Ripristina {n}","padding:0 0 0 8px")}</div>{th(l,n-3)}</div>'
D1=[("coast","",0),("fount","",1),("chat3","",0),("coffee","",0)];D2=[("flow","",0),("meme","",0),("notes","",0),("board","",0)];D3=[("desk","",0),("books","",0),("park","",0),("pasta","",0)]
def days(on=None): return day("Oggi",S_N,S_MB,30,D1,on==0)+day("18 dicembre",64,410,24,D2)+day("Originali, 2 dic",12,118,8,D3,w="originali")
def tnum(): return f'<div class="pad" style="display:flex;flex-wrap:wrap;align-items:flex-end;gap:8px 16px;padding-bottom:6px;flex:none"><div style="flex:1 0 auto"><div class="muted">Occupa ancora</div><div class="num" style="font-size:5rem;line-height:5.2rem;margin-left:-2px">{gb(T_MB)}</div></div>{btn("Svuota","out",s=True,st="color:var(--redtext)")}</div><div class="muted pad" style="padding-bottom:8px;flex:none">I primi 12 file si eliminano il 1º gennaio.</div>'
save("29-cestino",sb()+f'<div class="bar h"><h1 class="g">Cestino</h1>{ib("settings")}</div>'+tnum()+f'<div class="scroll">{days()}</div>'+nav("c"))
TG=[("coast","","4,1 MB"),("fount","","88 MB"),("chat3","","1,2 MB"),("alley","blur(1.6px)","3,9 MB"),("coffee","","3,1 MB"),("chat8","","0,9 MB"),("park","","46 MB"),("cat","blur(1.6px)","4,4 MB"),("rain","","2,2 MB"),("chat5","","1,4 MB"),("desk","blur(1.6px)","3,6 MB"),("books","","2,9 MB"),("chat2","","1,1 MB"),("coast","","0,6 MB"),("cat","","120 MB"),("alley","","4,0 MB"),("chat9","","1,0 MB"),("rain","","3,9 MB")]
def tgrid(cols=3): return f'<div style="display:grid;grid-template-columns:repeat({cols},1fr);gap:4px;padding:0 16px">'+''.join(tile(a,"s" if k in(1,3,4) else "",tl=dur({1:"0:42",6:"0:21",14:"1:10"}[k]) if k in(1,6,14) else "",bl=s,f=f,pos=f"{40+7*(k%3)}% 50%") for k,(a,f,s) in enumerate(TG))+'</div>'
DT=tabs("Tutto",[("Tutto",S_N),("Foto",S_FOTO),("Video",S_VIDEO)])
TA=f'<div class="acts">{btn(ic("undo",22)+"Ripristina 3",m=True)}{btn("Elimina 3","out",st="color:var(--redtext)")}</div>'
D18=[("flow","","2,1 MB"),("meme","","1,2 MB"),("notes","","2,4 MB"),("board","","2,0 MB"),("chat5","","1,1 MB"),("pasta","","3,4 MB")]
save("60-cestino-ripristinati",sb()+f'<div class="bar">{ib("back")}<div class="g" style="padding-left:4px"><h1>18 dicembre</h1><div class="muted sm">61 file, 401 MB. 24 giorni rimasti.</div></div></div>'+tabs("Tutto",[("Tutto",61),("Foto",40),("Sticker",17),("Audio",2),("File",2)])+f'<div class="scroll" style="padding-top:12px"><div style="display:grid;grid-template-columns:repeat(3,1fr);gap:4px;padding:0 16px 10px">{"".join(tile(a,bl=s) for a,f,s in D18)}</div><div class="b pad" style="padding-top:6px">Audio e file</div>{"".join(lrow(i,n,s,z,play=i=="play") for i,n,s,z in (("play","Intervista vecchia.m4a","Recordings · 38:10","36 MB"),("play","AUD-20261002-WA0001.m4a","WhatsApp Audio · 4:20","4 MB"),("zip","Vecchi appunti.zip","Download","148 MB"),("apk","gioco.apk","Download","61 MB")))}</div>'+snk("3 file ripristinati","Annulla")+GEST)
save("30-cestino-giorno",sb()+sbar("3 file","95 MB")+DT+f'<div class="muted" style="padding:10px 16px 8px;flex:none">Cestinati oggi, 30 giorni rimasti</div><div class="scroll">{tgrid()}</div>{TA}{GEST}',dark=True)
save("31-cestino-vuoto",sb()+f'<div class="bar h"><h1 class="g">Cestino</h1>{ib("settings")}</div>'+empty(ic("delete",40),"Il cestino è vuoto","Quello che cestini resta qui per 30 giorni, poi si elimina da solo.")+nav("c"))

# ---------- Opzioni
def sr(i,t,s,end=None): return f'<div {T} style="display:flex;align-items:center;gap:16px;min-height:62px;padding:8px 14px 8px 16px">{ic(i,24,"color:var(--muted)")}<div class="g"><div class="big">{t}</div><div class="muted">{s}</div></div>{ic("right",24,"color:var(--muted)") if end is None else end}</div>'
def scard(t,b): return f'<div class="b muted" style="padding:12px 16px 6px">{t}</div><div class="card" style="margin:0 16px">{b}</div>'
OP=(scard("Suggerimenti",sr("tune","Soglie di rilevamento","Sensibilità equilibrata")+sr("block","Cartelle escluse","Pictures/Memes e un'altra")+sr("folder","Cartelle nascoste delle app","4 nascoste"))
+scard("Scansione e cestino",sr("clock","Scansione giornaliera","Foto e video, tra le ore 02:00 e le 06:00")+sr("refresh","Stato della scansione","Nessun errore nell'ultima scansione")+sr("delete","Tieni nel cestino i file per 30 giorni","Disinstallando l'app la cartella del cestino resta, quindi svuotalo prima."))
+scard("Archiviazione",sr("check","Spazio liberato","41 GB in totale")+sr("move","Organizza Download","Sposta i file nelle cartelle giuste")+sr("save","Dati di Anteater","Dati dell'analisi e file indicizzati"))
+scard("App",sr("lang","Lingua","Italiano")+sr("vib","Feedback tattile","Quando selezioni, salti o cestini",'<span class="sw"></span>')+sr("doc","Rapporto diagnostico","Lo leggi prima di condividerlo")+sr("info","Informazioni","Versione 5.1.0, privacy, licenze"))+'<div style="height:16px"></div>')
obar=f'<div class="bar">{ib("back")}<h1 class="g" style="padding-left:4px">Opzioni</h1></div>'
save("32-opzioni",sb()+obar+f'<div class="scroll">{OP}</div>{GEST}',dark=True)
save("33-opzioni-fine",sb()+obar+f'<div class="scroll" style="display:flex;flex-direction:column;justify-content:flex-end"><div>{OP}</div></div>{GEST}',dark=True)

def swrow(t,s,on=True): return f'<div {T} style="display:flex;align-items:center;gap:16px;min-height:64px;padding:12px 16px"><div class="g"><div class="big">{t}</div><div class="muted">{s}</div></div><span class="sw{"" if on else " off"}" style="flex:none"></span></div>'
def nightly(): return f'<div class="scroll"><div class="card" style="margin:0 16px 8px">{swrow("Scansione giornaliera","Tra le ore 02:00 e le 06:00, "+ibk("durante la ricarica"))}</div><div class="b muted" style="padding:14px 16px 6px">Cosa analizza</div><div class="card" style="margin:0 16px">{swrow("Immagini","Le nuove foto, ogni notte.")}<div style="height:1px;background:var(--line);margin:0 16px"></div>{swrow("Video","I nuovi video, dopo le foto. Vale dopo la prima volta che usi Scansiona i video.")}</div><p class="muted" style="padding:14px 16px">Svuota anche il cestino scaduto. Se spegni immagini e video, la notte fa solo quello.</p></div>'
save("123-scansione-giornaliera",sb()+f'<div class="bar">{ib("back")}<h1 class="g" style="padding-left:4px">Scansione giornaliera</h1></div>'+nightly()+GEST)

# one file that cannot be opened, and the phone on its side
save("55-non-leggibile",f'''<div class="black dark">{sb()}<div class="bar">{ib("close")}<div class="g big" style="padding-left:4px">Video</div>{HOFF}{ib("share")}{ib("more")}</div><div class="scroll" style="display:flex;flex-direction:column;align-items:center;justify-content:center;text-align:center;padding:0 40px;background:#1d2327"><div class="muted">{ic("warn",48)}</div><div class="h1" style="margin:14px 0 8px">Non leggibile</div><p class="muted" style="margin-bottom:20px">Anteater non riesce ad aprire questo video. Può essere danneggiato, o in un formato che il telefono non supporta.</p>{btn("Apri con","out",s=True)}</div><div style="padding:12px 16px 8px;flex:none"><div class="big">VID-20250614-WA0021.mp4</div><div class="muted">WhatsApp Video · 640 MB</div></div><div class="acts">{btn("Seleziona","pri",m=True)}</div>{GEST}</div>''',dark=True)
LS=sb("height:28px;padding-top:2px",False)
save("56-orizzontale-griglia",LS+f'<div class="scroll" style="display:flex"><div style="width:316px;flex:none;display:flex;flex-direction:column">{rbar("Sfocate","Pagina 1 di 3 · 128 foto",33)}{HINT}<div style="margin-top:auto"></div><div style="padding:0 16px;display:flex">{btn(DOT+"Cestina 45, tieni 3",st="flex:1")}</div><div style="display:flex;justify-content:center">{txt("Salta","padding:0 32px")}</div></div><div class="g" style="padding-top:4px">{grid(B,5)}</div></div>'+GEST,915,412)
save("57-orizzontale-schermo-intero",f'''<div class="black dark" style="flex-direction:row"><div class="g">{big("fount","blur(3.2px)",ar="auto").replace("aspect-ratio:auto","height:388px")}</div><div style="position:absolute;left:0;right:0;top:0;height:64px;background:linear-gradient(rgba(0,0,0,.78),rgba(0,0,0,.5) 28px,transparent)">{LS}</div><div style="width:392px;flex:none;display:flex;flex-direction:column;padding-top:28px"><div class="bar">{ib("close")}<div class="g big" style="padding-left:4px">2 di 48</div>{HOFF}{ib("share")}{ib("more")}</div><div style="padding:4px 16px 12px"><div class="big">Sfocata, il soggetto non è a fuoco</div><div class="muted">Camera · 4,1 MB · 12 MP</div></div><div style="margin-top:auto"></div>{strip(B[:7],1)}{toggle("c")}{CAP}<div style="height:24px"></div></div><div style="position:absolute;left:0;right:0;bottom:0;background:#000">{GEST}</div></div>''',915,412,dark=True)
exec(open(f"{M}/fold.py").read())
open(f"{M}/sizes.txt","w").write(''.join(f"{n} {w} {h}\n" for n,(w,h) in SIZES.items()))
