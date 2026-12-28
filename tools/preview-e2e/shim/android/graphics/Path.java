package android.graphics;
import java.awt.geom.Path2D;
public class Path { Path2D.Float p=new Path2D.Float(); boolean empty=true;
 public void reset(){p=new Path2D.Float();empty=true;}
 public void moveTo(float x,float y){p.moveTo(x,y);empty=false;}
 public void lineTo(float x,float y){if(empty)moveTo(x,y);else p.lineTo(x,y);}
 public void close(){p.closePath();}
 public void arcTo(RectF r,float a,float s,boolean f){}
}
