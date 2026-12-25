# Opens every screen with #audit and collects targets, contrast, cut and overlapping text. Writes audit.txt.
import html,json,os,re,subprocess
M=os.path.dirname(os.path.abspath(__file__)); C=subprocess.run([f"{M}/chrome.sh"],capture_output=True,text=True,check=True).stdout.strip()
out=[];tot=dict(screens=0,targets=0,texts=0,issues=0);low=99;mn=999
def dump(l):
    n,w,h=l.split()
    return n,subprocess.run([C,"--headless","--no-sandbox","--allow-file-access-from-files","--virtual-time-budget=3000",f"--window-size={w},{h}","--dump-dom",f"file://{M}/screens/{n}.html#audit"],capture_output=True,text=True).stdout
from concurrent.futures import ThreadPoolExecutor
for n,d in ThreadPoolExecutor(4).map(dump,open(f"{M}/sizes.txt")):   # four at a time, in the order of sizes.txt
    m=re.search("@@(.*)@@",d,re.S)
    if not m: out.append(f"{n}: NO REPORT"); tot["issues"]+=1; continue
    r=json.loads(html.unescape(m[1])); tot["screens"]+=1; tot["targets"]+=r["targets"]; tot["texts"]+=r["texts"]; low=min(low,r["low"]); mn=min(mn,r["min"])
    i=[x for x in r["issues"] if x[0]!="dimmed"]; tot["issues"]+=len(i)
    out.append(f'{n}: {r["targets"]} targets, smallest {r["min"]}; {r["texts"]} texts, lowest contrast {r["low"]}; {len(i)} issues')
    if r["crease"]: out.append("  note, text of a button across the crease: "+", ".join(r["crease"]))
    out+=[f"    {a}: {b} {c}" for a,b,c in r["issues"]]
out.append(f"TOTAL {tot}, smallest target {mn}, lowest text contrast {low}")
open(f"{M}/audit.txt","w").write("\n".join(out)+"\n"); print("\n".join(x for x in out if x[0]==" " or "NO REPORT" in x or x[0]=="T")[:6000])
