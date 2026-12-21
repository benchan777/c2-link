package app.c2link.monitor;
import java.util.*;
import java.nio.charset.StandardCharsets;

final class Engine {
 static final String HEADER="Voltage(V),Current(A),Power(W),Resistance(R),Energy(Wh),Capacity(Ah),Time(ms)\r\n";
 static final int[] periods={1000,500,300,200,100};
 static final String[] rates={"1","2","3.33","5","10"};
 static String fmt(String f,Object...args){return String.format(Locale.US,f,args);}
 static int u(byte x){return x&255;}
 static byte[] request(int id){
  if(id!=0&&id!=1&&id!=4)throw new IllegalArgumentException();
  return new byte[]{(byte)175,(byte)(id==0?255:10),(byte)(id==0?255:3),(byte)id,0,(byte)(id==0?83:68-id)};
 }
 interface Sink{void got(int cmd,byte[] payload);}
 static final class Parser{
  byte[] buf=new byte[261];int used,errors,discarded;
  void drop(int n){used-=n;System.arraycopy(buf,n,buf,0,used);}
  void feed(byte[] bytes,Sink sink){
   for(byte v:bytes){
    buf[used++]=v;
    while(used>0){
     if(u(buf[0])!=223){discarded++;drop(1);continue;}
     if(used<5)break;
     int n=6+u(buf[4]);if(used<n)break;
     byte sum=0;for(int i=0;i<n;i++)sum+=buf[i];
     if(sum!=0){errors++;drop(1);continue;}
     int cmd=u(buf[3]);byte[] payload=Arrays.copyOfRange(buf,5,n-1);drop(n);
     sink.got(cmd,payload);
    }
   }
  }
 }
 static int read(byte[] p,int i){return u(p[i])+256*u(p[i+1]);}
 static double channel(byte[] p,int i){return (read(p,i)+65536*u(p[i+2]))/100000.;}
 static final class Sample{
  final double[] v=new double[3],line=new double[4];
  final String[] pd=new String[6];long time;boolean split;
  Sample(double volts,double amps){v[0]=volts;v[1]=amps;v[2]=volts*amps;Arrays.fill(pd,"—");}
  static Sample parse(byte[] p){
   if(p.length!=199)return null;
   Sample a=new Sample(channel(p,84),channel(p,114));
   for(int i=0;i<4;i++)a.line[i]=read(p,135+20*i)/1000.;
   int[] off={0,10,18,26,34,44,54};
   for(int i=0;i<6;i++){
    int start=off[i],end=start;while(end<off[i+1]&&p[end]>=32&&p[end]<127)end++;
    String text=new String(p,start,end-start,StandardCharsets.US_ASCII).trim();
    if(!text.isEmpty()&&!text.matches("(?i)protocols?|-*(NA)?-*"))a.pd[i]=text;
   }
   return a;
  }
 }
 static String num(double v){
  String s=fmt("%.6g",v);int e=s.indexOf('e');String exp=e<0?"":s.substring(e);
  if(e>=0)s=s.substring(0,e);
  if(s.indexOf('.')>=0){while(s.endsWith("0"))s=s.substring(0,s.length()-1);if(s.endsWith("."))s=s.substring(0,s.length()-1);}
  return s+exp;
 }
 static final class Totals{
  long count,elapsed,active;double wh,mah;
  Totals copy(){Totals x=new Totals();x.count=count;x.elapsed=elapsed;x.active=active;x.wh=wh;x.mah=mah;return x;}
  void step(long delta,long good,double energy,double charge){
   if(count++==0)return;elapsed+=delta;active+=good;wh+=energy;mah+=charge;
  }
  String row(Sample a){
   double[] v=a.v;float ohms=v[1]==0?0:(float)v[0]/(float)v[1];
   return fmt("%s,%s,%s,%s,%.6f,%.6f,%d\r\n",num(v[0]),num(v[1]),num(v[2]),num(ohms),wh,mah/1000,elapsed);
  }
 }
 // Bounded display history, independent of the CSV and full-resolution totals.
 static final class Point {
  final long t; final double[] v; boolean split;
  Point(long t,double volts,double amps,double watts,double wh,double mah,boolean split){
   this.t=t;v=new double[]{volts,amps,watts,wh,mah,Double.NaN};this.split=split;
  }
 }
 static final class Preview {
  final ArrayDeque<Point> recent=new ArrayDeque<>();
  final ArrayList<Point> past=new ArrayList<>();
  long stride=1,seen;
  void add(Point p){
   recent.addLast(p);
   while(recent.size()>10000||p.t-recent.getFirst().t>900000){
    Point old=recent.removeFirst();
    if(seen++%stride==0)past.add(old);
    else if(old.split)pending=true;
    if(pending&&past.get(past.size()-1)==old){old.split=true;pending=false;}
    if(past.size()>=4096){
     for(int i=0;i<2048;i++){
      Point keep=past.get(i*2);
      if(i>0&&past.get(i*2-1).split)keep.split=true;
      past.set(i,keep);
     }
     pending|=past.get(4095).split;
     past.subList(2048,4096).clear();stride*=2;
    }
   }
  }
  boolean pending;
  ArrayList<Point> snapshot(boolean all){
   ArrayList<Point> out=new ArrayList<>(all?past.size()+recent.size():recent.size());
   if(all)out.addAll(past);
   out.addAll(recent);return out;
  }
 }
 final Preview preview=new Preview();
 Totals all=new Totals(),rec=new Totals();
 long linkGap,breaks,excludedIntervals;
 boolean linkLost;
 int signal;
 boolean recording,paused,cut=true;
 long pauseStart,removed,previous;
 Sample latest;
 double[] low=new double[3],high=new double[3],mean=new double[3];
 final ArrayDeque<Sample> graph=new ArrayDeque<>();
 void pause(long wall){
  if(!paused)pauseStart=wall;else removed+=Math.max(0,wall-pauseStart);
  paused=!paused;cut=true;
 }
 static Engine empty(boolean hold,long time){Engine x=new Engine();if(hold)x.pause(time);return x;}
 double recordingPeak=Double.NEGATIVE_INFINITY;
 void start(){rec=new Totals();recordingPeak=Double.NEGATIVE_INFINITY;recording=true;}
 void accept(Sample a,long wall){
  if(paused)return;
  long t=wall-removed;
  long delta=all.count==0?0:Math.max(1,t-previous);
  long good=cut||latest==null||delta>1500?0:delta;
  if(linkLost){linkGap+=delta-good;linkLost=false;}
  double energy=good==0?0:(a.v[2]+latest.v[2])*good/7200000;
  double charge=good==0?0:(a.v[1]+latest.v[1])*good/7200;
  all.step(delta,good,energy,charge);if(recording)rec.step(delta,good,energy,charge);
  if(recording)recordingPeak=Math.max(recordingPeak,a.v[2]);
  for(int i=0;i<3;i++){
   if(all.count==1||low[i]>a.v[i])low[i]=a.v[i];
   if(all.count==1||high[i]<a.v[i])high[i]=a.v[i];
   mean[i]+=(a.v[i]-mean[i])/all.count;
  }
  a.time=all.elapsed;a.split=good==0;
  if(a.split && all.count>1)excludedIntervals++;
  previous=t;latest=a;cut=false;
  preview.add(new Point(a.time,a.v[0],a.v[1],a.v[2],all.wh,all.mah,a.split));
  if(signal<0)preview.recent.getLast().v[5]=signal;
  graph.addLast(a);while(graph.size()>800||a.time-graph.peekFirst().time>60000)graph.removeFirst();
 }
 double sps(){
  Iterator<Sample> it=graph.descendingIterator();if(!it.hasNext())return 0;
  Sample a=it.next();int n=0;
  while(!a.split&&it.hasNext()){Sample b=it.next();if(latest.time-b.time>6000)break;a=b;n++;}
  return n==0||latest.time<=a.time?0:n*1000./(latest.time-a.time);
 }
 static String duration(long t){return fmt("%02d:%02d:%02d",t/3600000,t/60000%60,t/1000%60);}
}
