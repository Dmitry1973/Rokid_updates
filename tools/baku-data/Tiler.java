package kz.rokid.navbridge;
import kz.rokid.navshared.*;
import java.io.*;
import java.util.*;
/** Offline: Overpass-style JSON -> bridge tiles, packed as "#T id" headers + tile lines (gz). */
public class Tiler {
  public static void main(String[] a) throws Exception {
    String json = new String(java.nio.file.Files.readAllBytes(new File(a[0]).toPath()), "UTF-8");
    List<MapFetcher.RawWay> ways = MapFetcher.parse(json);
    // tiles: every 1 km tile touching the Baku raion polygons (rings.json), sampled at 3x3 points
    LinkedHashSet<String> ids = new LinkedHashSet<String>();
    org.json.JSONObject rj = new org.json.JSONObject(new String(java.nio.file.Files.readAllBytes(new File(a[2]).toPath()), "UTF-8"));
    List<double[]> rings = new ArrayList<double[]>();
    for (Iterator<String> it = rj.keys(); it.hasNext();) {
      org.json.JSONArray rs = rj.getJSONObject(it.next()).getJSONArray("rings");
      for (int q = 0; q < rs.length(); q++) { org.json.JSONArray r = rs.getJSONArray(q); double[] d = new double[r.length()*2];
        for (int k = 0; k < r.length(); k++) { d[2*k] = r.getJSONArray(k).getDouble(0); d[2*k+1] = r.getJSONArray(k).getDouble(1); } rings.add(d); }
    }
    double s0=90,w0=180,n0=-90,e0=-180;
    for (double[] d : rings) for (int k=0;k<d.length;k+=2){s0=Math.min(s0,d[k]);n0=Math.max(n0,d[k]);w0=Math.min(w0,d[k+1]);e0=Math.max(e0,d[k+1]);}
    long a0=(long)Math.floor(s0*Geo.M_PER_DEG_LAT/MapFetcher.TILE_M), a1=(long)Math.floor(n0*Geo.M_PER_DEG_LAT/MapFetcher.TILE_M);
    for (long ta=a0; ta<=a1; ta++) {
      double[] b0 = MapFetcher.tileBox(ta, 0); double lonW=b0[3]-b0[1];
      for (long tb=(long)Math.floor(w0/lonW); tb<=(long)Math.floor(e0/lonW); tb++) {
        double[] bx = MapFetcher.tileBox(ta, tb); boolean in=false;
        for (int u=0;u<=2&&!in;u++) for(int v=0;v<=2&&!in;v++){ double la=bx[0]+(bx[2]-bx[0])*u/2, lo=bx[1]+(bx[3]-bx[1])*v/2;
          for (double[] d : rings) if (inside(d, la, lo)) { in=true; break; } }
        if (in) ids.add(ta+"_"+tb);
      }
    }
    // index ways by tile for speed
    Map<String,List<MapFetcher.RawWay>> by = new HashMap<String,List<MapFetcher.RawWay>>();
    for (MapFetcher.RawWay rw : ways) {
      long r0=(long)Math.floor(rw.minLat*Geo.M_PER_DEG_LAT/MapFetcher.TILE_M), r1=(long)Math.floor(rw.maxLat*Geo.M_PER_DEG_LAT/MapFetcher.TILE_M);
      for (long ta=r0; ta<=r1; ta++) {
        double[] b0 = MapFetcher.tileBox(ta, 0);
        double lonW = b0[3]-b0[1];
        long c0=(long)Math.floor(rw.minLon/lonW)-1, c1=(long)Math.floor(rw.maxLon/lonW)+1;
        for (long tb=c0; tb<=c1; tb++) { String id=ta+"_"+tb; if (!ids.contains(id)) continue;
          List<MapFetcher.RawWay> l=by.get(id); if(l==null) by.put(id,l=new ArrayList<MapFetcher.RawWay>()); l.add(rw);}
      }
    }
    Writer idw = new OutputStreamWriter(new FileOutputStream(a[1] + ".ids"), "UTF-8");
    int nonEmpty = 0;
    Writer out = new OutputStreamWriter(new java.util.zip.GZIPOutputStream(new FileOutputStream(a[1])), "UTF-8");
    long raw=0;
    for (String id : ids) {
      String[] p=id.split("_"); long ta=Long.parseLong(p[0]), tb=Long.parseLong(p[1]);
      double[] box = MapFetcher.tileBox(ta, tb);
      double lat0=(box[0]+box[2])/2, lon0=(box[1]+box[3])/2;
      StringBuilder sb = new StringBuilder();
      List<MapFetcher.RawWay> l = by.get(id);
      if (l != null) for (MapFetcher.RawWay rw : l) {
        if (rw.maxLat < box[0] || rw.minLat > box[2] || rw.maxLon < box[1] || rw.minLon > box[3]) continue;
        double[] xy = new double[rw.latLon.length];
        for (int i = 0; i + 1 < xy.length; i += 2) { xy[i] = Geo.east(lat0, lon0, rw.latLon[i + 1]); xy[i + 1] = Geo.north(lat0, rw.latLon[i]); }
        double tol = rw.kind == MapFeature.BUILDING ? 0.8 : 1.5;
        MapFeature mf = new MapFeature(rw.kind, rw.label, rw.height, MapFeature.simplify(xy, tol));
        sb.append(mf.toMessage().put("w", Long.toString(rw.id)).encode()).append('\n');
      }
      if (sb.length() == 0 && !keepEmpty(id, by)) continue; // open sea / empty desert far from anything
      if (sb.length() > 0) nonEmpty++;
      idw.write(id + "\n");
      out.write("#T " + id + "\n"); out.write(sb.toString()); raw += sb.length();
    }
    out.close(); idw.close();
    System.out.println("non-empty " + nonEmpty);
    System.out.println("candidates " + ids.size()+" tiles, "+ways.size()+" ways, raw "+raw/1024+" KB, gz "+new File(a[1]).length()/1024+" KB");
  }

  /** Keep an empty tile when a neighbour within 2 km has ways (parks, edges), so the glasses never ask for it online. */
  static boolean keepEmpty(String id, Map<String,List<MapFetcher.RawWay>> by) {
    String[] p=id.split("_"); long ta=Long.parseLong(p[0]), tb=Long.parseLong(p[1]);
    for (long i=-2;i<=2;i++) for (long j=-2;j<=2;j++) if (by.containsKey((ta+i)+"_"+(tb+j))) return true;
    return false;
  }
  static boolean inside(double[] d, double la, double lo) {
    boolean c=false; int n=d.length/2;
    for (int i=0,j=n-1;i<n;j=i++){ double yi=d[2*i],xi=d[2*i+1],yj=d[2*j],xj=d[2*j+1];
      if (((yi>la)!=(yj>la)) && (lo < (xj-xi)*(la-yi)/(yj-yi)+xi)) c=!c; }
    return c;
  }
}
