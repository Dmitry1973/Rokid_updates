import osmium, sys, json
IDS={11825937,11826939,11825936,11826940,11826962,11827003,11827201,11827202,11827203,11827250,11827332,11827333}
res={}
class H(osmium.SimpleHandler):
    def area(s, a):
        if a.from_way() or a.orig_id() not in IDS: return
        res[a.orig_id()]={"name":a.tags.get("name"),"rings":[[[round(n.lat,6),round(n.lon,6)] for n in o] for o in a.outer_rings()]}
H().apply_file(sys.argv[1], locations=True, idx="flex_mem")
print(len(res), sorted(v["name"] for v in res.values()))
json.dump(res, open(sys.argv[2],"w"))
