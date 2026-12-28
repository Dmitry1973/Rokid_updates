package android.content;
import java.io.File;
import java.util.*;
public class Context {
  public static final int MODE_PRIVATE = 0;
  public static File filesDir = new File("/tmp/e2e/files");
  public static Map<Integer,String> raw = new HashMap<>();
  public Intent registerReceiver(BroadcastReceiver r, IntentFilter f){return null;}
  public File getFilesDir(){ filesDir.mkdirs(); return filesDir; }
  public Context getApplicationContext(){ return this; }
  public android.content.res.Resources getResources(){ return new android.content.res.Resources(); }
  static Map<String,SharedPreferences> prefs = new HashMap<>();
  public SharedPreferences getSharedPreferences(String n, int m){ SharedPreferences p=prefs.get(n); if(p==null){p=new MemPrefs();prefs.put(n,p);} return p; }
}
