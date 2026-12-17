package app.c2link.monitor;
import java.nio.file.*;
import java.util.*;
import static app.c2link.monitor.Engine.*;
class Test{
 public static void main(String[] args)throws Exception{
  for(int id:new int[]{0,1,4}){byte x=0;for(byte b:request(id))x+=b;assert x==0;}
  byte[] data=new byte[205];data[0]=-33;data[1]=10;data[2]=3;data[3]=4;data[4]=-57;
  System.arraycopy("PD3.0".getBytes(),0,data,5,5);
  data[89]=32;data[90]=-95;data[91]=7;data[119]=64;data[120]=13;data[121]=3;
  for(int i=0;i<204;i++)data[204]-=data[i];
  int[] count={0}; Sink sink=(cmd,p)->{Sample a=Sample.parse(p);assert cmd==4&&a.v[2]==10&&a.pd[0].equals("PD3.0");count[0]++;};
  for(int i=1;i<205;i++){
   Parser q=new Parser();byte[] bad=data.clone();bad[50]++;
   q.feed(bad,sink);q.feed(Arrays.copyOf(data,i),sink);assert count[0]==i-1;
   q.feed(Arrays.copyOfRange(data,i,205),sink);assert count[0]==i;
  }
  Engine e=new Engine();e.start();
  StringBuilder csv=new StringBuilder(HEADER);
  for(long t:new long[]{0,500,700,1250,1750,2000,4000,12250,12750,17750,18250}){
   if(t==700)e.pause(600);if(t==1250)e.pause(850);if(t==2000)e.pause(1900);if(t==12250)e.pause(11900);
   e.accept(new Sample(5,2),t);if(!e.paused)csv.append(e.rec.row(e.latest));
  }
  assert e.rec.count==8&&e.all.active==2000&&e.rec.elapsed==8000;
  assert csv.toString().equals(Files.readString(Paths.get("tests/paused.csv"))):csv;
  for(int period:periods){
   e=new Engine();
   for(int i=0;i<=3600000/period;i++){
    if(i==1800000/period)e.start();
    e.accept(new Sample(5,2),i*period);
   }
   assert Math.abs(e.rec.wh-5)<1e-8&&Math.abs(e.all.wh-10)<1e-8&&Math.abs(e.rec.mah-1000)<1e-8;
   assert e.graph.size()<=601&&Math.abs(e.sps()-1000./period)<.001;
  }
  System.out.println("Passed all 204 BLE splits, damaged frames, pause and outage CSV exact match to Mac, 1-hour session and recording at all rates.");
 }
}
