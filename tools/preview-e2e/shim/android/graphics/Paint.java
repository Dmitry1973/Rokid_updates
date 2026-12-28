package android.graphics;
import java.awt.*;
public class Paint { public static final int ANTI_ALIAS_FLAG=1;
 public enum Style{STROKE,FILL} public enum Cap{BUTT,ROUND} public enum Join{MITER,ROUND}
 Style style=Style.FILL; int color=0xff000000; float width=1, size=12; Typeface tf=Typeface.SANS_SERIF;
 public Paint(){} public Paint(int f){}
 public void setStyle(Style s){style=s;} public void setStrokeCap(Cap c){} public void setStrokeJoin(Join j){}
 public void setColor(int c){color=c;} public void setStrokeWidth(float w){width=w;} public void setTextSize(float s){size=s;}
 public void setTypeface(Typeface t){tf=t;}
 Font font(){return new Font("DejaVu Sans", tf!=null&&tf.style==1?Font.BOLD:Font.PLAIN, Math.round(size));}
 public float measureText(String s){ return (float)font().getStringBounds(s,new java.awt.font.FontRenderContext(null,true,true)).getWidth(); }
}
