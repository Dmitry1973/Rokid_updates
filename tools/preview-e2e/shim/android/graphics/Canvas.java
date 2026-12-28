package android.graphics;
import java.awt.*; import java.awt.geom.*; import java.util.*;
public class Canvas { public final Graphics2D g; Deque<AffineTransform> st=new ArrayDeque<>(); Deque<Shape> cl=new ArrayDeque<>();
 public Canvas(Graphics2D g){this.g=g;g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);}
 public void save(){st.push(g.getTransform());cl.push(g.getClip()==null?new Rectangle(-10000,-10000,20000,20000):g.getClip());}
 public void restore(){g.setTransform(st.pop());g.setClip(cl.pop());}
 public void clipRect(float l,float t,float r,float b){g.clip(new Rectangle2D.Float(l,t,r-l,b-t));}
 public void rotate(float d,float x,float y){g.rotate(Math.toRadians(d),x,y);} public void scale(float a,float b){g.scale(a,b);}
 void use(Paint p){g.setColor(new java.awt.Color(p.color,true));g.setStroke(new BasicStroke(p.width,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));}
 public void drawLine(float a,float b,float c,float d,Paint p){use(p);g.draw(new Line2D.Float(a,b,c,d));}
 public void drawPath(Path pa,Paint p){use(p);if(p.style==Paint.Style.FILL)g.fill(pa.p);else g.draw(pa.p);}
 public void drawCircle(float x,float y,float r,Paint p){use(p);Ellipse2D e=new Ellipse2D.Float(x-r,y-r,2*r,2*r);if(p.style==Paint.Style.FILL)g.fill(e);else g.draw(e);}
 public void drawRoundRect(RectF r,float rx,float ry,Paint p){drawRect(r.left,r.top,r.right,r.bottom,p);}
 public void drawRect(float l,float t,float r,float b,Paint p){use(p);Rectangle2D e=new Rectangle2D.Float(l,t,r-l,b-t);if(p.style==Paint.Style.STROKE)g.draw(e);else g.fill(e);}
 public void drawText(String s,float x,float y,Paint p){use(p);g.setFont(p.font());g.drawString(s,x,y);}
}
