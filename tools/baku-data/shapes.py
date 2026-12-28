import osmium, sys, gzip, math
ids=set()
with gzip.open(sys.argv[2],"rt",encoding="utf-8") as f:
    for line in f:
        ids.add(int(line.split("\t")[0]))
rels={}
class R(osmium.SimpleHandler):
    def relation(s,r):
        if r.id in ids:
            rels[r.id]=[m.ref for m in r.members if m.type=="w" and m.role in ("","forward","backward","main")]
R().apply_file(sys.argv[1])
need=set(w for ws in rels.values() for w in ws)
geo={}
class W(osmium.SimpleHandler):
    def way(s,w):
        if w.id in need:
            try: geo[w.id]=[(n.lat,n.lon) for n in w.nodes]
            except osmium.InvalidLocationError: pass
W().apply_file(sys.argv[1], locations=True, idx="flex_mem")
def d(a,b):
    c=math.cos(math.radians(a[0])); return math.hypot((a[0]-b[0])*111320,(a[1]-b[1])*111320*c)
def simp(pts,tol):
    if len(pts)<3: return pts
    c=math.cos(math.radians(pts[0][0])); P=[(p[1]*111320*c,p[0]*111320) for p in pts]
    keep=[False]*len(P); keep[0]=keep[-1]=True; st=[(0,len(P)-1)]
    while st:
        a,b=st.pop(); ax,ay=P[a]; bx,by=P[b]; dx,dy=bx-ax,by-ay; L=math.hypot(dx,dy) or 1e-9; best,bi=0,-1
        for i in range(a+1,b):
            x,y=P[i]; q=abs(dy*(x-ax)-dx*(y-ay))/L
            if q>best: best,bi=q,i
        if best>tol: keep[bi]=True; st+=[(a,bi),(bi,b)]
    return [p for p,k in zip(pts,keep) if k]
ok=0; gaps=0
with gzip.open(sys.argv[3],"wt",encoding="utf-8") as f:
    for rid,ws in rels.items():
        chain=[]
        for w in ws:
            g=geo.get(w)
            if not g: continue
            if not chain: chain=list(g); continue
            # orient: connect to the chain end; flip the first way if needed
            e=chain[-1]
            if d(e,g[0])<=d(e,g[-1]): seg=g
            else: seg=g[::-1]
            if len(chain)==len(geo.get(ws[0],[])) and min(d(chain[0],seg[0]),d(chain[0],seg[-1]))<min(d(e,seg[0]),d(e,seg[-1])):
                chain=chain[::-1]; e=chain[-1]; seg=g if d(e,g[0])<=d(e,g[-1]) else g[::-1]
            if d(e,seg[0])>50: gaps+=1
            chain+=seg[1:] if d(e,seg[0])<1 else seg
        if len(chain)<2: continue
        chain=simp(chain,4)
        f.write("%d\t%s\n"%(rid,";".join("%.5f,%.5f"%p for p in chain))); ok+=1
print(len(ids),"lines,",len(rels),"relations found,",ok,"shapes,",gaps,"gaps>50m")
