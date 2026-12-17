package app.c2link.monitor;
import java.io.*;
import java.nio.file.*;
class BoundaryTest {
 static Engine e=new Engine();
 static ActivityGate g=new ActivityGate();
 static ActivityGate.Policy p=new ActivityGate.Policy();
 static AutomaticCsv csv;
 static void step(int sec,double w)throws IOException{
  long tick=(sec+1)*1000L;
  e.accept(new Engine.Sample(5,w/5),tick);
  e=g.update(e,tick,p,csv);
  if(g.active)csv.checkpoint(false);
 }
 static AutomaticCsv writer(File folder){
  AutomaticCsv x=new AutomaticCsv(folder);x.owner="meterA";x.boot=11;return x;
 }
 public static void main(String[] args)throws Exception{
  File dir=Files.createTempDirectory("boundary").toFile(),cache=new File(dir,"export");
  csv=writer(dir);
  for(int i=0;i<=130;i++)step(i,i<=10?10:.09);
  assert csv.totals.count==16&&g.remaining==1&&Math.abs(e.all.wh-115.755/3600)<1e-12&&Math.abs(csv.totals.wh-105.405/3600)<1e-12;
  step(131,.09);
  assert !g.active&&e.all.count==1&&e.graph.size()==1&&e.all.wh==0&&e.all.mah==0&&csv.protectedName().isEmpty();
  for(int i=132;i<=145;i++)step(i,i>=142?10:.09);
  assert g.active&&csv.totals.count==9&&e.all.count==9&&e.graph.getFirst().time==0;
  assert Math.abs(e.all.wh-csv.totals.wh)<1e-12&&Math.abs(e.all.mah-csv.totals.mah)<1e-12;
  double wh=e.all.wh,mah=e.all.mah;
  File file=csv.file;csv.detach();
  AutomaticCsv bad=writer(dir);bad.owner="meterB";
  assert bad.restore(160000,cache)==null;
  bad.owner="meterA";bad.boot=12;assert bad.restore(160000,cache)==null;
  csv=writer(dir);e=csv.restore(160000,cache);
  assert e!=null&&e.cut&&e.all.count==9&&Files.mismatch(cache.toPath(),file.toPath())==-1;
  g=new ActivityGate();g.active=true;g.previous=g.power=e.previous;
  step(159,10);
  assert e.all.count==10&&e.all.wh==wh&&e.all.mah==mah&&csv.totals.wh==wh&&csv.totals.elapsed==22000;
  step(160,10);assert Math.abs(e.all.wh-wh-10/3600.)<1e-12;
  csv.detach();
  byte[] data=Files.readAllBytes(file.toPath());data[data.length-4]^=1;
  Files.write(file.toPath(),data);
  assert writer(dir).restore(170000,cache)==null;
  Files.writeString(file.toPath(),"partial",StandardOpenOption.APPEND);
  assert writer(dir).restore(170000,cache)==null;
  // Verify that a failed seal does not reset the displayed engine or totals.
  ActivityGate broken=new ActivityGate();
  ActivityGate.Policy quick=new ActivityGate.Policy();
  quick.confirm=0;quick.timeout=1000;
  Engine display=new Engine();
  for(int i=1;i<=3;i++){
   display.accept(new Engine.Sample(5,i==1?2:0),1000*i);
   final int at=i;
   try{
    display=broken.update(display,1000*i,quick,r->{if(at==3&&r==null)throw new IOException("disk full");});
   }catch(IOException ex){assert at==3;}
  }
  assert broken.failed&&display.all.count==3&&display.all.wh>0;
  int[] retries={0};broken.flush(r->{assert r==null;retries[0]++;});
  assert retries[0]==1&&!broken.failed;
  System.out.println("Android live/committed, timeout, recovery, owner, boot, CRC and truncated write passed");
 }
}
