package app.c2link.monitor;
import static app.c2link.monitor.Engine.*;
import java.io.*;
class HistoryTest{
 public static void main(String[] args)throws Exception{
  File folder=new File("tests/out"),file=new File(folder,"overnight.csv");
  try(BufferedWriter w=new BufferedWriter(new FileWriter(file))){
   w.write(HEADER);
   for(int i=0;i<=864000;i++){
    w.write(i==400000?"9,2.1,18.9,4,1,1,":"5,1e-05,5e-05,5e+05,0,0,");w.write(Long.toString(i*100L+(i>=600000?5000:0)));w.write("\r\n");
   }
   w.write("5,3,15,1.67,2,2,86405600");
  }
  Series s=Series.load(file,folder,file.length());
  assert s.size==864001&&s.end==86405000;
  assert s.val(0,1)==1e-5f;assert s.blocks.get(400000/256).hi[2]==18.9f;
  s.pick(40000015);assert s.at==400000&&s.val(s.at,2)==18.9f;assert s.wh(s.at).equals("1.000000 Wh");
  s.zoom(1000000,40000000./s.span,.5);assert s.span==100&&s.lower(s.left)==400000;
  s.move(60000000);assert s.lower(s.left)==600000&&s.blocks.get(600000/256).gap;
  s.move(s.end);assert s.left+s.span==s.end;s.pick(s.end);assert s.at==s.size-1;
  s.full();assert s.left==0&&s.span==s.end;
  for(int i=0;i<s.size;i+=7919)assert s.lower(s.time(i))==i;
  assert s.append(file,file.length())==s;
  try(FileWriter writer=new FileWriter(file,true)){writer.write("\r\n5,3,15,1.67,2.123456,2.000001,86408600\r\n");}
  Series next=s.append(file,file.length());
  assert s.size==864001 && next.size==864003 && next.pages.get(0)==s.pages.get(0);
  assert next.gap(next.size-1) && next.wh(next.size-1).equals("2.123456 Wh");
  assert next.at==next.size-1 && next.first==s.first && next.peak==s.peak;
  assert next.finalMicroAh==2000001 && s.finalMicroAh==0;
  file.delete();
  Series one=Series.load(new File("tests/paused.csv"),folder,new File("tests/paused.csv").length());
  assert one.end==8000&&one.size==8;
  Engine e=Engine.empty(true,500);e.accept(new Sample(5,2),5000);assert e.all.count==0&&e.paused&&e.latest==null;
  e.pause(90000);e.accept(new Sample(5,2),91000);assert e.all.count==1&&e.all.elapsed==0&&e.all.wh==0;
  System.out.println("Passed 24h at 10 SPS, exact peak, gap, bounds, partial last line, Mac fixture and paused reset.");
 }
}
