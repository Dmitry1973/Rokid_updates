import osmium, json, sys
S,W,N,E = 39.50, 49.20, 40.82, 51.20
KEEP = ("building","building:levels","height","addr:housenumber","highway","name")
out=[]
class H(osmium.SimpleHandler):
    def way(self, w):
        t=w.tags
        if "highway" not in t and "building" not in t: return
        try: g=[(n.lat,n.lon) for n in w.nodes]
        except osmium.InvalidLocationError: return
        if not any(S<=a<=N and W<=b<=E for a,b in g): return
        out.append({"type":"way","id":w.id,"tags":{k:t[k] for k in KEEP if k in t},
                    "geometry":[{"lat":round(a,7),"lon":round(b,7)} for a,b in g]})
h=H(); h.apply_file(sys.argv[1], locations=True, idx="flex_mem")
json.dump({"elements":out}, open(sys.argv[2],"w"))
print(len(out))
