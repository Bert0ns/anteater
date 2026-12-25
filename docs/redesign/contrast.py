"""WCAG contrast of the v6 colour tokens, read from screens/v6.css. Limits: 4.5 text, 3 icons and borders that carry meaning.
Anything over a photo is computed on a pure white photo, the worst case, so it holds for every picture."""
import re,os
css=open(os.path.join(os.path.dirname(os.path.abspath(__file__)),"screens/v6.css")).read()
tok=lambda s:dict(re.findall(r"--(\w+):(#[0-9a-f]{6})",re.search(s+r"\{(.*?)\}",css,re.S)[1]))
L=tok(":root"); D={**L,**tok(r"\.dark")}
rgb=lambda h:[int(h[i:i+2],16) for i in (1,3,5)]
def lum(c): return sum(k*((v/255/12.92) if v/255<=.04045 else ((v/255+.055)/1.055)**2.4) for k,v in zip((.2126,.7152,.0722),c))
def cr(a,b):
    a,b=sorted((lum(a),lum(b)),reverse=True); return (a+.05)/(b+.05)
over=lambda c,al,b=(255,255,255):[x*al+y*(1-al) for x,y in zip(c,b)]
W=(255,255,255); INK=(10,12,14)
P=[("text",4.5,[(a,b) for a in("text","muted") for b in("bg","card","raised")]+[("redtext","bg"),("redtext","card"),("keep","bg"),("onpri","pri"),("onkeepc","keepc"),("onredc","redc"),("onsnack","snack")]),
("border or mark",3,[("outline","bg"),("outline","card"),("pri","bg"),("pri","card"),("red","bg"),("red","card"),("keep","bg"),("keep","card"),("text","bg"),("text","track"),("onpri","pri"),("onkeepc","keepc")])]
low={};bad=0
print(f"{'pair':28}{'limit':>6}{'light':>8}{'dark':>8}")
for kind,lim,l in P:
    print(f"-- {kind}")
    for a,b in l:
        v=[cr(rgb(t[a]),rgb(t[b])) for t in (L,D)]; f=[x<lim for x in v]; bad+=sum(f); low[kind]=min([low.get(kind,99)]+v)
        print(f"{a+' on '+b:28}{lim:>6}{v[0]:>8.2f}{v[1]:>8.2f}"+("  FAIL" if any(f) else ""))
print("-- on photos, worst case (white photo)")
X=[("white bin on the red badge",3,cr(W,rgb(L["red"])),cr(W,rgb(D["red"]))),
("white text on a photo label",4.5,)+(cr(W,over(INK,.76)),)*2,("favourite heart on a label",3,)+(cr(rgb("#ff8a85"),over(INK,.76)),)*2,
("expand icon on its circle",3,)+(cr(W,over(INK,.66)),)*2,("white count on a photo at 40%",4.5,)+(cr(W,[102]*3),)*2]
for n,lim,a,b in X: bad+=(a<lim)+(b<lim); print(f"{n:32}{lim:>4}{a:>6.2f}{b:>8.2f}"+("  FAIL" if min(a,b)<lim else ""))
print("-- decorative or with a second cue, no limit")
for a,b,w in (("line","bg","divider"),("raised","bg","selected row on the Fold, also in the title of the right pane"),("track","bg","other types in the storage bar, named by the tabs below"),("sys","bg","apps and system in the storage bar, named in the line above")): print(f"{a+' on '+b:28}{'':6}{cr(rgb(L[a]),rgb(L[b])):>8.2f}{cr(rgb(D[a]),rgb(D[b])):>8.2f}  {w}")
print(f"lowest text {low['text']:.2f}, lowest border or mark {low['border or mark']:.2f}, failures {bad}")
