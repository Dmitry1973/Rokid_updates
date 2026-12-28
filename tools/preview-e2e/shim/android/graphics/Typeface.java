package android.graphics;
public class Typeface { public static final Typeface SANS_SERIF=new Typeface(); public static final int NORMAL=0, BOLD=1; int style;
 public static Typeface create(Typeface f,int s){Typeface t=new Typeface();t.style=s;return t;} }
