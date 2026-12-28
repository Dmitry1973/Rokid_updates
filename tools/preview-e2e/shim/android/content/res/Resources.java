package android.content.res;
import java.io.*;
public class Resources {
  public InputStream openRawResource(int id){ try{ return new FileInputStream(android.content.Context.raw.get(id)); }catch(IOException e){ throw new RuntimeException(e);} }
}
