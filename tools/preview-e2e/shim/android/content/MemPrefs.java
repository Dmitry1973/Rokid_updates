package android.content;
import java.util.*;
public class MemPrefs implements SharedPreferences {
  final Map<String,Object> m = new HashMap<>();
  public Map<String,?> getAll(){return m;}
  public String getString(String k,String d){Object o=m.get(k);return o==null?d:(String)o;}
  @SuppressWarnings("unchecked") public Set<String> getStringSet(String k,Set<String> d){Object o=m.get(k);return o==null?d:(Set<String>)o;}
  public int getInt(String k,int d){Object o=m.get(k);return o==null?d:(Integer)o;}
  public long getLong(String k,long d){Object o=m.get(k);return o==null?d:(Long)o;}
  public float getFloat(String k,float d){Object o=m.get(k);return o==null?d:(Float)o;}
  public boolean getBoolean(String k,boolean d){Object o=m.get(k);return o==null?d:(Boolean)o;}
  public boolean contains(String k){return m.containsKey(k);}
  public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l){}
  public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l){}
  public Editor edit(){ final Map<String,Object> t=m; return new Editor(){
    public Editor putString(String k,String v){t.put(k,v);return this;}
    public Editor putStringSet(String k,Set<String> v){t.put(k,v);return this;}
    public Editor putInt(String k,int v){t.put(k,v);return this;}
    public Editor putLong(String k,long v){t.put(k,v);return this;}
    public Editor putFloat(String k,float v){t.put(k,v);return this;}
    public Editor putBoolean(String k,boolean v){t.put(k,v);return this;}
    public Editor remove(String k){t.remove(k);return this;}
    public Editor clear(){t.clear();return this;}
    public boolean commit(){return true;}
    public void apply(){}
  };}
}
