package android.view;
public class View {
  public int w = 480, h = 640;
  public View(android.content.Context c) {}
  public int getWidth() { return w; }
  public int getHeight() { return h; }
  public void setBackgroundColor(int c) {}
  public void setKeepScreenOn(boolean b) {}
  public void invalidate() {}
  public void postInvalidate() {}
  public void postInvalidateDelayed(long d) {}
  public boolean post(Runnable r) { return true; }
  public boolean postDelayed(Runnable r, long d) { return true; }
  public android.content.Context getContext(){return new android.content.Context();}
  protected void onDraw(android.graphics.Canvas c) {}
}
