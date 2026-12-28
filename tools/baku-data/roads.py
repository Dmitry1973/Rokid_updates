import json, sys, gzip, math
d=json.load(open(sys.argv[1]))
KEEP={"motorway","trunk","primary","secondary","tertiary","unclassified"}
def simp(pts, tol):
    # Douglas-Peucker in local meters
    if len(pts)<3: return pts
    la0=pts[0][0]; c=math.cos(math.radians(la0))
    P=[((p[1])*111320*c,(p[0])*111320) for p in pts]
    keep=[False]*len(P); keep[0]=keep[-1]=True
    st=[(0,len(P)-1)]
    while st:
        a,b=st.pop(); ax,ay=P[a]; bx,by=P[b]; dx,dy=bx-ax,by-ay; L=math.hypot(dx,dy) or 1e-9
        best,bi=0,-1
        for i in range(a+1,b):
            x,y=P[i]; dd=abs(dy*(x-ax)-dx*(y-ay))/L
            if dd>best: best,bi=dd,i
        if best>tol: keep[bi]=True; st+=[(a,bi),(bi,b)]
    return [p for p,k in zip(pts,keep) if k]
n=0
with gzip.open(sys.argv[2],"wt",encoding="utf-8") as f:
    for e in d["elements"]:
        hw=e["tags"].get("highway","")
        if hw.replace("_link","") not in KEEP: continue
        pts=[(g["lat"],g["lon"]) for g in e["geometry"]]
        pts=simp(pts,10)
        f.write(";".join("%.5f,%.5f"%p for p in pts)+"\n"); n+=1
print(n)
