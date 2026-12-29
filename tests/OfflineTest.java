package app.c2link.monitor;
import java.io.*;
import java.nio.*;
import java.util.*;
import static app.c2link.monitor.Engine.*;
class OfflineTest{
 static byte[] info(int id,int n){
  return ByteBuffer.allocate(21).order(ByteOrder.LITTLE_ENDIAN).put((byte)2).put((byte)id).putInt(2000).putInt(4).putShort((short)n).putFloat(2.2222f).putFloat(11.1111f).put((byte)id).array();
 }
 static byte[] reply(int cmd,byte[] p){
  byte[] b=new byte[p.length+6];b[0]=(byte)223;b[1]=10;b[2]=3;b[3]=(byte)cmd;b[4]=(byte)p.length;
  System.arraycopy(p,0,b,5,p.length);
  for(int i=0;i<b.length-1;i++)b[b.length-1]-=b[i];
  return b;
 }
 static void receive(Offline state,int cmd,byte[] p){
  Parser parser=new Parser();
  byte[] b=reply(cmd,p);
  for(int i=0;i<b.length;i+=5){
   byte[] piece=Arrays.copyOfRange(b,i,Math.min(b.length,i+5));
   state.note(piece);parser.feed(piece,(c,data)->state.accept(c,data,1100));
  }
  assert parser.errors==0;
 }
 static void query(Offline s){
  s.begin(-1,0);
  assert Offline.hex(s.send(500),20).equals("AF 0A 03 08 02 00 05 35");
 }
 public static void main(String[] args)throws Exception{
  Offline.Slot prior=Offline.Slot.previous(Offline.hex(info(0,6269),21));
  assert prior!=null && new Offline.Slot(info(0,61)).restarted(prior);
  assert !prior.restarted(prior) && !new Offline.Slot(info(0,6270)).restarted(prior);
  assert Offline.Slot.previous("bad")==null && Offline.Slot.previous(null)==null;
  Offline s=new Offline();query(s);receive(s,4,new byte[199]);assert s.active&&s.count==0;
  receive(s,8,info(1,3));receive(s,8,info(1,3));assert s.active&&s.count==1;
  receive(s,8,info(0,3));assert s.complete&&s.count==2&&!s.active;
  assert s.slots[0].ms==2000&&s.slots[1].width==4&&s.slots[0].width==6;
  for(int id=0;id<2;id++){
   s.begin(id,0);byte[] b=s.send(1000);
   assert Offline.hex(b,20).equals(id==0?"AF 0A 03 09 04 00 00 03 00 34":"AF 0A 03 09 04 00 01 03 00 33");
   byte[] pair=id==0?new byte[]{-120,19,0,-48,7,0}:new byte[]{-120,19,-48,7};
   for(int k=0;k<3;k++)receive(s,9,pair);
   assert !s.complete;s.tick(1501);assert s.complete;
   StringWriter w=new StringWriter();Offline.Transfer transfer=new Offline.Transfer(s);
   Totals totals=transfer.write(w);
   assert totals.count==3&&totals.elapsed==4000&&Math.abs(totals.wh-40./3600)<1e-9;
   File dir=new File("tests/out"),path=new File(dir,"slot"+id+".csv");
   try(FileWriter writer=new FileWriter(path)){writer.write(w.toString());}
   Series graph=Series.load(path,dir,path.length());
   assert graph.size==3&&graph.end==4000&&graph.val(2,0)==5&&graph.val(2,1)==2;
   assert graph.wh(2).equals("0.011111 Wh")&&graph.share(2).equals("100.00%");
   assert s.report().contains("Read list")&&s.report().contains("Read Meter slot");
  }
  s.begin(0,0);s.send(1);receive(s,9,new byte[6]);s.tick(9200);
  assert !s.complete&&s.raw==null&&!s.active&&s.slots[0]==null;
  try{new Offline.Transfer(s);throw new AssertionError();}catch(IllegalStateException expected){}
  query(s);receive(s,8,new byte[]{1,2,3});s.tick(6600);assert !s.complete&&s.invalid==1;
  query(s);s.tick(7000);assert !s.complete&&s.frames==0;
  query(s);receive(s,8,new byte[21]);s.tick(3200);assert s.complete&&s.count==0;
  query(s);byte[] bad=reply(8,info(1,3));bad[11]^=1;Parser parser=new Parser();
  parser.feed(bad,(c,p)->{throw new AssertionError();});assert parser.errors==1;
  receive(s,8,info(0,65535));s.tick(3200);assert s.complete&&s.count==1;
  s.begin(0,0);assert s.send(0)[7]==-1;
  s.finish("Cancelled",false);assert s.slots[0]==null&&!s.complete;
  query(s);receive(s,8,info(1,1));s.tick(3101);s.begin(1,0);s.send(0);
  receive(s,9,new byte[8]);assert !s.complete&&!s.active&&s.invalid==1;
  System.out.println("Passed BLE metadata, both encodings, frame splits, checksum rejection, timeouts, cancellation, oversize, export and history graph.");
 }
}
