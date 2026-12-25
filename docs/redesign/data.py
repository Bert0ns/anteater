# The one place for the numbers shown in the screens. check_numbers() fails the build when they do not add up.
TY=["Foto","Video","Audio","File"]   # the same order everywhere, the one of today's tabs
UNIT={"Foto":"foto","Video":"video","Audio":"audio","File":"file"}
# Pulisci, one list for each type, from the heaviest: name, count, MB, two pictures, filter
P_={
"Foto":[("Copie simili",217,950,"coast","coffee",""),("Sfocate",128,522,"alley","cat","blur(1.6px)"),("Screenshot",236,484,"chat3","chat8",""),
("Inoltrate",310,230,"flow","meme",""),("Raffiche",64,192,"desk","cat",""),("Documenti e appunti",96,142,"notes","board",""),("Copie identiche",42,120,"pasta","books",""),
("Troppo scure o troppo chiare",31,74,"rain","rain","brightness(.35)"),("Sticker di WhatsApp",412,38,"stick","stick","")],
"Video":[("Riprese dello stesso momento",24,1100,"fount","fount",""),("Copie simili",6,650,"park","cat",""),("Inoltrati",41,168,"flow","alley",""),("Clip brevi",9,84,"desk","rain","")],
"Audio":[("Audio brevi",52,21,"ic:note","",""),("Copie identiche",4,9,"ic:note","","")],
"File":[("APK già installati",3,166,"ic:apk","",""),("Copie identiche",9,44,"ic:doc","",""),("File vuoti e temporanei",14,2,"ic:doc","","")]}
# what the user sends to the trash: files, MB. The first three photo categories and the first two of the videos are today's session
GONE={("Foto","Copie simili"):(205,930),("Foto","Sfocate"):(117,490),("Foto","Screenshot"):(230,478),("Foto","Inoltrate"):(300,222),("Foto","Raffiche"):(60,180),("Foto","Documenti e appunti"):(70,100),("Foto","Copie identiche"):(42,120),("Foto","Troppo scure o troppo chiare"):(30,72),("Foto","Sticker di WhatsApp"):(400,37),
("Video","Riprese dello stesso momento"):(15,690),("Video","Copie simili"):(5,580),("Audio","Audio brevi"):(48,19)}
SESSION=[("Foto","Copie simili"),("Foto","Sfocate"),("Foto","Screenshot"),("Video","Riprese dello stesso momento"),("Video","Copie simili")]
TRASH_OLD=[("18 dicembre",64,410,24),("Originali compressi il 2 dicembre",12,118,8)]
USED,TOTAL,FREE,SYSTEM=187,256,69,96
TYPES=[("Foto",18),("Video",61),("Audio",3),("File",9)]   # the same order everywhere, the one of today's tabs
FOLDERS=[("DCIM",62,6925),("WhatsApp",14,6204),("Download",8,412),("Movies",4,38),("Altre",3,867)]
COUNT={"Video":1204,"Foto":10220,"File":612,"Audio":2410}
PHOTOS="10.220"; PAGES=-(-COUNT["Foto"]//48)
PICK=[("park",2900,600),("coast",1800,300),("fount",1600,None)]   # video, MB now, MB after (None: cannot be compressed)
def gb(m): return (f"{m/1000:.1f}".replace(".",",")+" GB") if m>=1000 else f"{m} MB"
TYPES_=dict(TYPES)
def tot(t,done=()): return sum(c[2] for c in P_[t] if (t,c[0]) not in done)
def cat(t,n): return [c for c in P_[t] if c[0]==n][0]
PT={t:tot(t) for t in TY}; PLEFT={t:tot(t,SESSION) for t in TY}
S_N=sum(GONE[k][0] for k in SESSION); S_MB=sum(GONE[k][1] for k in SESSION)
S_FOTO=sum(GONE[k][0] for k in SESSION if k[0]=="Foto"); S_VIDEO=S_N-S_FOTO
T_N=S_N+sum(x[1] for x in TRASH_OLD); T_MB=S_MB+sum(x[2] for x in TRASH_OLD)
PICK_NOW=sum(x[1] for x in PICK); PICK_C=[x for x in PICK if x[2]]; PICK_C_NOW=sum(x[1] for x in PICK_C); PICK_AFTER=sum(x[2] for x in PICK_C)
SUMMARY=[(c[0],*GONE[("Foto",c[0])]) for c in P_["Foto"]]; ALL_N=sum(x[1] for x in SUMMARY); ALL_MB=sum(x[2] for x in SUMMARY)
AUDIO_SRC=[("Messaggi vocali",1980,1100),("Audio delle chat",310,600),("Altro",120,1300)]
SF_P=(188,181,121)   # Sfocate, MB trashed on each page
AUDIO_P=((47,3),(1,1))   # Audio brevi, trashed and kept on each page of 50
COPIES=(3,2,7)   # identical files, size of each group
def check_numbers():
    r=[]
    def ok(t,a,b): r.append((t,a,b,"ok" if a==b else "WRONG"))
    ok("Pulisci, total of each tab",[gb(PT[t]) for t in TY],["2,8 GB","2,0 GB","30 MB","212 MB"])
    ok("each tab goes from the heaviest",all([c[2] for c in l]==sorted([c[2] for c in l],reverse=True) for l in P_.values()),True)
    ok("left after the session",[gb(PLEFT[t]) for t in TY],["796 MB","252 MB","30 MB","212 MB"])
    ok("trashed <= found",all(g[0]<=cat(*k)[1] and g[1]<=cat(*k)[2] for k,g in GONE.items()),True)
    ok("files trashed in the session",S_N,572); ok("photos + videos = today in the trash",S_FOTO+S_VIDEO,S_N)
    ok("space trashed in the session",gb(S_MB),"3,2 GB"); ok("trash total = days",gb(T_MB),"3,7 GB")
    ok("used + free = total",USED+FREE,TOTAL); ok("types + system = used",sum(x[1] for x in TYPES)+SYSTEM,USED)
    ok("folders = types",sum(x[1] for x in FOLDERS),sum(x[1] for x in TYPES))
    ok("files in the folders = files by type",sum(x[2] for x in FOLDERS),sum(COUNT.values())); ok("photos scanned = photos in Spazio",PHOTOS.replace(".",""),str(COUNT["Foto"]))
    ok("audio shown <= 3 GB, files shown <= 9 GB",412+338+96+61+50+44+31<=3000 and 2400+1900+1200+184+152+96+88+61+58+52+48+41+38+35<=9000,True)
    ok("three videos picked",gb(PICK_NOW),"6,3 GB"); ok("two can be compressed",gb(PICK_C_NOW),"4,7 GB"); ok("saving",gb(PICK_C_NOW-PICK_AFTER),"3,8 GB")
    ok("photos: 24 + 15 + 10 MB",24+15+10,49); ok("photos after: 8 + 5 + 4 MB",8+5+4,17)
    ok("Copie simili, photo pages of 32",-(-217//32),7); ok("Sfocate, pages of 48",-(-128//48),3); ok("Screenshot, pages of 48",-(-236//48),5)
    ok("page confirmations, three photo categories and two of the videos",(7+3+5,1+1),(15,2))
    ok("photos finished: rows = total",(ALL_N,gb(ALL_MB)),(1454,"2,6 GB")); ok("every photo category is in the summary",len(SUMMARY),len(P_["Foto"]))
    ok("audio by source = all the audio",(sum(x[1] for x in AUDIO_SRC),sum(x[2] for x in AUDIO_SRC)),(COUNT["Audio"],TYPES_["Audio"]*1000))
    ok("Sfocate pages: 45+43+29 = 117, 3+5+3 = 11",(45+43+29,3+5+3),(117,128-117)); ok("similar photos: 217 - 205",217-205,12)
    ok("three files picked in the trash: 88 + 3,9 + 3,1",round(88+3.9+3.1),95)
    ok("Sfocate, MB of the pages",sum(SF_P),GONE[("Foto","Sfocate")][1])
    ok("Audio brevi, pages of 50",[sum(p) for p in AUDIO_P],[50,cat("Audio","Audio brevi")[1]-50]); ok("Audio brevi, trashed on both pages",sum(p[0] for p in AUDIO_P),GONE[("Audio","Audio brevi")][0])
    ok("identical files: rows - groups = copies",sum(COPIES)-len(COPIES),cat("File","Copie identiche")[1]); ok("identical files: 12 rows = 9 trashed + 3 kept",sum(COPIES),9+3)
    ok("three audio picked: 338 + 96 + 50",338+96+50,484); ok("folders in all",sum(x[1] for x in FOLDERS),91)
    return r
if __name__=="__main__":
    for t,a,b,s in check_numbers(): print(f"{s:5} {t}: {a} / {b}")
