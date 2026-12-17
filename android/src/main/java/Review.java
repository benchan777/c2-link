package app.c2link.monitor;
import static app.c2link.monitor.Engine.*;
import java.io.*;
import java.util.*;
import java.text.*;

final class Review {
 final ArrayList<Sample> points;
 final Engine owner;
 final long end;
 double span=60000,left;
 Sample selected;
 Review(Engine e){
  owner=e;points=new ArrayList<>(e.graph);end=e.all.elapsed;left=end-span;
 }
 void zoom(double factor,double anchor,double move){
  double fixed=left+span*anchor;
  span=Math.max(2000,Math.min(60000,span/factor));
  left=Math.max(end-60000,Math.min(end-span,fixed-span*move));
  if(!points.isEmpty())left=Math.max(left,points.get(0).time-span);
  if(selected!=null&&(selected.time<left||selected.time>left+span))selected=null;
 }
 void select(double x){
  double t=left+span*Math.max(0,Math.min(1,x));selected=null;
  for(Sample a:points){
   if(a.time<left||a.time>left+span)continue;
   if(selected==null||Math.abs(a.time-t)<Math.abs(selected.time-t))selected=a;
  }
 }
 static String name(File f){
  String n=f.getName();
  return n.startsWith("C2-Automatic-")?"Automatic":n.startsWith("C2-Session-")?"Session":"Recording";
 }
 static Date start(File f){
  String n=f.getName();
  try{
   SimpleDateFormat p=new SimpleDateFormat("yyyyMMdd-HHmmss-SSS",Locale.US);
   p.setLenient(false);
   return p.parse(n.substring(n.indexOf('-',3)+1,n.length()-4));
  }catch(Exception ex){return new Date(f.lastModified());}
 }
 static String summary(File f){
  try(RandomAccessFile r=new RandomAccessFile(f,"r")){
   long len=r.length();byte[] b=new byte[(int)Math.min(512,len)];
   r.seek(len-b.length);r.readFully(b);
   String text=new String(b,"US-ASCII");int last=text.lastIndexOf('\n');
   if(last<1)return "";
   String[] c=text.substring(text.lastIndexOf('\n',last-1)+1,last).trim().split(",");
   if(c.length!=7)return "";
   long ms=Long.parseLong(c[6]);double wh=Double.parseDouble(c[4]);
   return duration(ms)+fmt("   ·   %.5f Wh",wh);
  }catch(IOException|NumberFormatException ex){return "";}
 }
}
