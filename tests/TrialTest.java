package app.c2link.monitor;
import java.util.*;
import static app.c2link.monitor.Engine.*;
class TrialTest{
 static byte[] live=new byte[199];
 static void rx(BleTrial t,int now,int cmd,byte[] p){
  byte[] b=OfflineTest.reply(cmd,p);Parser parser=new Parser();
  for(int i=0;i<b.length;i+=20){
   byte[] part=Arrays.copyOfRange(b,i,Math.min(b.length,i+20));
   t.chunk(now,"fff1#2",part);
   parser.feed(part,(c,d)->t.frame(now,c,d));
   if(t.tx>=0)t.parserStats(now,0,0,parser.used);
  }
 }
 static BleTrial check(boolean compact){
  BleTrial t=new BleTrial(new Offline(),-1,compact,0);
  assert t.next(1,false)==null;
  assert Arrays.equals(t.next(20,true),request(4));t.write(22,0);
  rx(t,70,4,live);
  assert t.next(80,false)==null;
  assert t.next(74,true)==null&&t.next(569,true)==null&&!t.o.sent;
  byte[] b=t.next(570,true);
  assert Offline.hex(b,12).equals(compact?"AF 0A 03 08 00 3C":"AF 0A 03 08 02 00 05 35");
  byte sum=0;for(byte v:b)sum+=v;assert sum==0;t.write(575,0);
  return t;
 }
 public static void main(String[] args)throws Exception{
  // Field report: v1.5 received its first live frame at 132 ms and sent the slot query at 136 ms.
  BleTrial paced=new BleTrial(new Offline(),-1,true,0);
  assert Arrays.equals(paced.next(52,true),request(4));paced.write(56,0);
  rx(paced,132,4,live);
  assert paced.next(136,true)==null&&paced.next(631,true)==null;
  assert paced.next(632,false)==null;
  assert Offline.hex(paced.next(656,true),20).equals("AF 0A 03 08 00 3C");
  paced.write(658,0);
  assert paced.next(6655,true)==null&&paced.stage==BleTrial.Stage.SLOTS;
  assert paced.next(6656,true)==null&&paced.stage==BleTrial.Stage.AFTER;
  assert Arrays.equals(paced.next(6696,true),request(4));
  rx(paced,6792,4,live);
  assert paced.o.report().contains("gap=524ms")&&paced.o.report().contains("SLOTS chunks=0");
  assert paced.o.message.contains("No slot notifications");
  BleTrial cancel=new BleTrial(new Offline(),-1,true,0);
  cancel.next(52,true);rx(cancel,132,4,live);cancel.abort(350,"Cancelled");
  assert cancel.next(750,true)==null&&!cancel.o.sent;
  for(boolean compact:new boolean[]{false,true}){
   BleTrial t=check(compact);
   assert t.next(6569,true)==null&&t.stage==BleTrial.Stage.SLOTS;
   assert t.next(6570,true)==null&&t.stage==BleTrial.Stage.AFTER;
   assert Arrays.equals(t.next(6580,true),request(4));t.write(6583,0);
   rx(t,6670,4,live);
   assert t.stage==BleTrial.Stage.DONE&&!t.o.complete;
   String r=t.o.report();
   assert r.contains("BEFORE live reply OK")&&r.contains("AFTER live reply OK")&&r.contains("SLOTS chunks=0")&&r.contains("No slot notifications");
   assert t.next(6680,true)==null;
   if(!compact)System.out.println(r);
  }
  BleTrial t=new BleTrial(new Offline(),-1,true,0);t.next(1,true);t.next(3001,true);
  assert t.stage==BleTrial.Stage.DONE&&!t.o.report().contains("SLOTS TX");
  t=check(true);t.next(6580,true);t.next(6680,true);t.next(9780,true);
  assert t.stage==BleTrial.Stage.DONE&&t.o.message.contains("inconclusive");
  t=check(true);rx(t,600,8,OfflineTest.info(0,2));rx(t,620,8,OfflineTest.info(1,2));
  t.next(640,true);t.next(660,true);rx(t,700,4,live);
  assert t.stage==BleTrial.Stage.DONE&&t.o.complete&&t.o.count==2;
  t=new BleTrial(t.o,1,true,300);
  assert t.next(320,true)[3]==9;
  rx(t,400,9,new byte[8]);t.next(820,true);
  assert t.stage==BleTrial.Stage.DONE&&t.o.complete&&t.o.report().contains("BEFORE live reply OK");
  t=check(true);t.parserStats(599,1,3,5);t.abort(600,"Link closed");
  assert t.o.report().contains("checksumErrors=1 discardedBytes=3 bufferedBytes=5");
  assert !t.o.complete&&t.stage==BleTrial.Stage.DONE;
  System.out.println("Passed controlled trials, pre/post timeouts, v1.4 silent case, both slots, import and parser diagnostics.");
 }
}
