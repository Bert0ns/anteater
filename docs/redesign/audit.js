// Runs only with #audit in the address: replaces the page with a JSON report. Used by audit.py.
if(location.hash=="#audit")addEventListener("load",()=>document.fonts.ready.then(()=>{
const W=document.body.clientWidth,H=document.body.clientHeight,R=[],n=e=>(e.innerText||"").trim().replace(/\s+/g," ").slice(0,40)||e.className;
const rgb=s=>{const m=(s.match(/[\d.]+/g)||[0,0,0,0]).map(Number);return[m[0],m[1],m[2],m[3]===undefined?1:m[3]]};
const mix=(a,b)=>[0,1,2].map(i=>a[i]*a[3]+b[i]*(1-a[3]));
const L=c=>{const f=c.slice(0,3).map(v=>(v/=255)<=.04045?v/12.92:((v+.055)/1.055)**2.4);return .2126*f[0]+.7152*f[1]+.0722*f[2]};
const C=(a,b)=>{a=L(a);b=L(b);return(Math.max(a,b)+.05)/(Math.min(a,b)+.05)};
const seen=e=>{const r=e.getBoundingClientRect();return(r.width||e.scrollWidth)&&r.bottom>0&&r.top<H};
// targets
const T=[...document.querySelectorAll("[data-t]")].filter(seen);let min=999;
for(const e of T){const r=e.getBoundingClientRect(),m=Math.min(r.width,r.height);min=Math.min(min,m);if(m<47.5)R.push(["target",n(e),r.width.toFixed(1)+"x"+r.height.toFixed(1)])}
for(let i=0;i<T.length;i++)for(let j=i+1;j<T.length;j++){const a=T[i],b=T[j];if(a.contains(b)||b.contains(a))continue;if(a.closest(".sheet,.dlg,.menu")!=b.closest(".sheet,.dlg,.menu"))continue;
const p=a.getBoundingClientRect(),q=b.getBoundingClientRect(),x=Math.min(p.right,q.right)-Math.max(p.left,q.left),y=Math.min(p.bottom,q.bottom)-Math.max(p.top,q.top);
if(x>1&&y>1&&!(a.closest(".scroll")!=b.closest(".scroll")))R.push(["overlap",n(a)+" / "+n(b),x.toFixed(0)+"x"+y.toFixed(0)])}
// background behind an element: solid colour, or white and black when there is a photo below
const back=e=>{let st=[],ph=false;for(let p=e;p;p=p.parentElement){const c=rgb(getComputedStyle(p).backgroundColor);if(c[3])st.push(c);if(c[3]==1)break;if(p.classList.contains("im")){ph=true;break}}
return(ph?[[255,255,255],[0,0,0]]:[[255,255,255]]).map(b=>st.reduceRight((u,c)=>mix(c,u),b))};
let texts=0,low=99;
for(const e of document.querySelectorAll("body *")){if(!seen(e)||e.closest(".sb"))continue;
if(document.querySelector(".scrim")&&!e.closest(".sheet,.dlg"))continue;
const own=[...e.childNodes].some(k=>k.nodeType==3&&k.textContent.trim()),svg=e.matches("svg.i");if(!own&&!svg)continue;
let o=1;for(let p=e;p;p=p.parentElement)o*=+getComputedStyle(p).opacity;if(o<1){R.push(["dimmed",n(e.parentElement),"opacity "+o.toFixed(2)]);continue}
const s=getComputedStyle(e),fs=parseFloat(s.fontSize),need=svg?3:(fs>=24||(fs>=18.66&&+s.fontWeight>=700))?3:4.5;
let c=Math.min(...back(e).map(b=>C(rgb(s.color),b)));
if(e.closest(".im")&&!e.closest(".lab,.dot,.ck,.ex,.btn"))c=NaN;           // white count on a darkened photo: measured in contrast.py
if(own){texts++;if(c<low)low=c}if(c<need)R.push(["contrast",svg?"icon in "+n(e.parentElement):n(e),c.toFixed(2)+" < "+need]);
if(own&&!e.closest(".chips,.strip")){const q=document.createRange();q.selectNodeContents(e);const r=q.getBoundingClientRect();
if(r.right>W+.5||r.left<-.5)R.push(["off screen",n(e),r.right.toFixed(0)]);if(e.scrollWidth>e.clientWidth+1&&s.overflowX=="hidden")R.push(["cut text",n(e),e.scrollWidth+">"+e.clientWidth]);
const b=e.closest(".btn,.chip,.types div,.tabs div,.seg div,.im");if(b){const z=b.getBoundingClientRect();if(r.right>z.right+.5||r.left<z.left-.5||r.bottom>z.bottom+.5||r.top<z.top-.5)R.push(["text out of its box",n(e),""])}}}
// text under or over a neighbouring control
for(const e of document.querySelectorAll("body *")){if(!seen(e)||e.closest(".sb"))continue;if(document.querySelector(".scrim,.menu")&&!e.closest(".sheet,.dlg,.menu"))continue;for(const k of e.childNodes)if(k.nodeType==3&&k.textContent.trim()){const q=document.createRange();q.selectNodeContents(k);const r=q.getBoundingClientRect();for(const t of T){if(t.contains(e)||e.contains(t)||t.closest(".scroll")!=e.closest(".scroll")||t.closest(".sheet,.dlg,.menu,.snack")!=e.closest(".sheet,.dlg,.menu,.snack"))continue;const z=t.getBoundingClientRect(),x=Math.min(r.right,z.right)-Math.max(r.left,z.left),y=Math.min(r.bottom,z.bottom)-Math.max(r.top,z.top);if(x>4&&y>9)R.push(["text on control",n(e)+" / "+n(t),x.toFixed(0)+"x"+y.toFixed(0)])}}}
// the open Fold: the crease is only a preference, so this is a note and not an issue: main buttons whose text crosses the middle
const N=[];if(W>=700&&W<800&&H>800)for(const e of T){if(!e.matches(".btn")||(document.querySelector(".scrim")&&!e.closest(".sheet")))continue;const q=document.createRange();q.selectNodeContents(e);if([...q.getClientRects()].some(r=>r.width&&r.left<W/2-1&&r.right>W/2+1))N.push(n(e))}
// even spacing: the columns of every photo grid are 4 dp apart
for(const g of document.querySelectorAll("[data-g]")){const k=[...g.children].map(e=>e.getBoundingClientRect());for(let i=1;i<k.length;i++)if(Math.abs(k[i].top-k[i-1].top)<1&&Math.abs(k[i].left-k[i-1].right-4)>.6)R.push(["uneven gap",(k[i].left-k[i-1].right).toFixed(1),""])}
// labels against the badges on a tile
for(const t of document.querySelectorAll(".im")){if(!seen(t))continue;const a=[...t.querySelectorAll(".lab")],b=[...t.querySelectorAll(".bd,.ck,.ex b")];for(const l of a)for(const k of b){const p=l.getBoundingClientRect(),q=k.getBoundingClientRect(),x=Math.min(p.right,q.right)-Math.max(p.left,q.left),y=Math.min(p.bottom,q.bottom)-Math.max(p.top,q.top);if(x>1&&y>1)R.push(["label on badge",n(l),x.toFixed(0)+"x"+y.toFixed(0)])}}
document.body.innerHTML='<pre id="a"></pre>';document.getElementById("a").textContent="@@"+JSON.stringify({targets:T.length,min:+min.toFixed(1),texts,low:+low.toFixed(2),crease:N,issues:R})+"@@"}));
