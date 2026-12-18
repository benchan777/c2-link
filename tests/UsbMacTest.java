package app.c2link.monitor;
import java.io.*;
import java.util.*;
import java.nio.*;
class UsbMacTest implements UsbProtocol.Link {
 byte[] meta=ByteBuffer.allocate(21).order(ByteOrder.LITTLE_ENDIAN).put((byte)1).put((byte)0).putInt(1000).putInt(1081).putShort((short)1081).putFloat(724.520f).putFloat(6561.546f).put((byte)1).array();
 int step,rows,packets,delay;
 long now,last;
 public long time(){return now;}
 public void pace(){now+=10;}
 public void status(String m,int done,int total){}
 public void send(byte[] b){
  assert now-last>=10;step++;
  assert b[1]==new int[]{1,8,9}[step-1];
  if(step==3)assert Offline.hex(b,9).startsWith("EE 09 04 00 00 39 04 C8 FF");
 }
 public int receive(byte[] b){
  if(step==3&&delay>0){delay-=500;now+=500;return -1;}
  byte[] payload;
  if(step==1)payload=UsbTest.version(30);
  else if(step==2)payload=meta;
  else{
   int count=Math.min(14,1081-rows);rows+=count;packets++;
   ByteBuffer buf=ByteBuffer.allocate(count*4).order(ByteOrder.LITTLE_ENDIAN);
   for(int i=0;i<count;i++)buf.putShort((short)9000).putShort((short)2000);
   payload=buf.array();
  }
  byte[] p=UsbTest.frame(new int[]{1,8,9}[step-1],payload);
  Arrays.fill(b,(byte)0);System.arraycopy(p,0,b,0,p.length);
  last=++now;return 63;
 }
 public static void main(String[] args)throws Exception{
  // Reproduce the 159 full packets followed by a timeout on a 2,281-sample slot.
  UsbMacTest stalled=new UsbMacTest(){
   public void send(byte[] b){
    assert b[1]==new int[]{1,8,9}[step++%3];
    if(step%3==0){rows=0;assert Offline.hex(b,9).startsWith("EE 09 04 00 00 E9 08 14 FF");}
   }
   public int receive(byte[] b){
    if(step==3 && rows==2226){now+=500;return -1;}
    int cmd=new int[]{1,8,9}[(step-1)%3];
    int n=cmd==9?Math.min(14,2281-rows):0;
    rows+=n;
    byte[] p=UsbTest.frame(cmd,cmd==1?UsbTest.version(30):cmd==8?meta:new byte[n*4]);
    Arrays.fill(b,(byte)0);System.arraycopy(p,0,b,0,p.length);
    now++;return 63;
   }
  };
  ByteBuffer.wrap(stalled.meta).order(ByteOrder.LITTLE_ENDIAN).putInt(6,2281).putShort(10,(short)2281);
  UsbProtocol reader2=new UsbProtocol();
  assert reader2.run(stalled,stalled.meta).slot.n==2281 && stalled.step==6 && reader2.received==9124;
  assert reader2.report.toString().contains("8904 sample bytes") && reader2.report.toString().contains("Missing 55 samples");
  for(int ms:new int[]{0,7000,16000}){
   UsbMacTest link=new UsbMacTest();link.delay=ms;UsbProtocol reader=new UsbProtocol();
   try{
    Offline.Transfer t=reader.run(link,link.meta);
    assert ms<15000&&reader.received==4324&&link.packets==78&&reader.frames==80;
    File file=new File("tests/out/macshape.csv");
    try(Writer w=new FileWriter(file)){t.write(w);}
    Series s=Series.load(file,file.getParentFile(),file.length());
    assert s.size==1081&&s.end==1080000&&s.finalMicroAh==600000&&s.wh(1080).equals("5.400000 Wh");
    assert Math.abs(t.slot.mah-724.52)<.001;
   }catch(IOException e){if(ms!=16000||!e.getMessage().contains("15 seconds"))throw e;}
  }
  System.out.println("1081 samples, 78 packets, dual totals, delayed reply and first-packet timeout passed");
 }
}
