package app.c2link.monitor;
import java.io.*;
import java.nio.file.Files;
import static app.c2link.monitor.Engine.*;
class ActivityTest {
 static ActivityGate g=new ActivityGate();
 static ActivityGate.Policy p=new ActivityGate.Policy();
 static Engine live=new Engine();
 static boolean fail;
 static int rows;
 static ActivityGate.Row first,last;
 static AutomaticCsv output=new AutomaticCsv(new File("."));
 static void collect(ActivityGate.Row r)throws IOException{
  if(fail){fail=false;throw new IOException();}
  if(output!=null)output.write(r);
  if(r==null)return;
  if(rows++==0)first=r;
  last=r;
 }
 static void feed(long t,double w,boolean cut)throws IOException{
  Sample s=new Sample(5,w/5);if(cut)live.cut=true;
  live.accept(s,t);g.accept(new ActivityGate.Row(t,s,live.all),s.split,p,ActivityTest::collect);
 }
 static void end()throws IOException{
  g.end(p,ActivityTest::collect);rows=0;live=new Engine();
 }
 public static void main(String[] args)throws Exception{
  for(int i=0;i<=231;i++){
   feed((i+1)*1000,(i>=50&&i<=65)||(i>=100&&i<=110)?10:0,false);
   if(i==52)assert rows==0;
   if(i==53)assert rows==9;
   if(i==230)assert g.remaining==1;
  }
  assert !g.active&&rows==71&&last.ms-first.ms==70000;
  assert Math.abs(output.totals.wh-.075)<1e-10&&Math.abs(output.totals.mah-15)<1e-10;
  File f=new File(".").listFiles((d,n)->n.startsWith("C2-Automatic-"))[0];
  assert Files.mismatch(f.toPath(),new File("activity.csv").toPath())==-1;
  output=null;rows=0;
  for(int i=232;i<=254;i++)feed((i+1)*1000,i>=251?10:0,false);
  assert g.active&&rows==9&&first.ms==247000;end();
  feed(1000,.1,false);assert g.candidate==0;feed(2000,10,false);feed(3000,10,true);
  feed(4000,10,false);feed(5000,10,false);assert !g.active;feed(6000,10,false);assert g.active;end();
  p.discard=false;for(int i=1;i<=13;i++)feed(i*1000,0,false);assert rows==7;
  g.end(p,ActivityTest::collect);assert rows==13;end();
  p.discard=true;p.confirm=0;p.timeout=1000;
  fail=true;try{feed(1000,-10,false);}catch(IOException expected){}
  assert g.failed&&rows==0;g.flush(ActivityTest::collect);assert rows==1;
  g.accept(first,false,p,ActivityTest::collect);assert rows==1;
  feed(2500,-10,false);feed(4001,-10,false);feed(5001,-10,true);
  assert Math.abs(last.mah-first.mah+3/3.6)<1e-9&&Math.abs(last.wh-first.wh+15/3600.)<1e-9;
  feed(6001,0,false);feed(7001,10,false);assert g.active;
  feed(8001,0,false);fail=true;try{feed(9001,0,false);}catch(IOException expected){}
  assert g.failed&&!g.active&&last.ms==8001;end();
  p.after=0;p.timeout=3600000;
  feed(100,10,false);for(int i=2;i<=36001;i++)feed(i*100,0,false);
  assert rows==1;feed(3600200,10,false);assert rows==36002;end();
  p=new ActivityGate.Policy();
  for(int dt:periods){
   for(int t=100;t<=15100;t+=dt)feed(t,t<9100?.05:10,false);
   assert g.active&&first.ms>=4100&&first.ms<4100+dt;
   assert first.mah>0&&first.wh>0;
   double seconds=(last.ms-first.ms)/1000.;
   double high=(last.ms-9100+dt/2.)/1000.;
   double ws=10*high+.05*(seconds-high);
   assert Math.abs(last.wh-first.wh-ws/3600)<1e-9;
   assert Math.abs(last.mah-first.mah-ws/18)<1e-9;
   end();
  }
  p.confirm=p.before=p.after=0;p.timeout=3000;
  feed(1000,10,false);feed(2000,0,false);assert rows==1;
  feed(9000,0,true);assert rows==3&&g.remaining==3;
  feed(10000,0,false);assert rows==3;end();
  p.confirm=3000;feed(1000,10,false);assert g.candidate!=0&&rows==0;
  g.end(p,ActivityTest::collect);assert rows==0&&g.candidate==0;
  live.start();
  for(int i=2;i<=180;i++)live.accept(new Sample(5,0),1000*i);
  assert live.recording&&live.rec.count==179&&live.rec.wh==0;
  end();p.threshold=-1;p.confirm=0;p.before=600000;
  for(int i=1;i<=150;i++)feed(i*1000,i==80?-5:0,false);
  assert g.active&&rows==150&&g.remaining==0;end();
  feed(151000,0,false);assert g.active&&rows==1;end();
  System.out.println("Android activity replay and cross-platform CSV comparison passed");
 }
}
