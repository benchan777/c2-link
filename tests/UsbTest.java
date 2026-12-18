package app.c2link.monitor;
import java.io.*;
import java.util.*;
import static app.c2link.monitor.Engine.*;
class UsbTest {
 static byte[] frame(int cmd,byte[] payload){
  byte[] p=new byte[payload.length+5];p[0]=-18;p[1]=(byte)cmd;p[2]=(byte)payload.length;
  System.arraycopy(payload,0,p,3,payload.length);
  for(int k=0;k<p.length-2;k++)p[p.length-2]-=p[k];
  p[p.length-1]=-1;return p;
 }
 static byte[] version(int n){
  byte[] v=new byte[n];v[n-25]=10;v[n-24]=3;return v;
 }
 static class Port implements UsbProtocol.Link{
  int id,chunk=7,now,step,offset;
  byte[] pending;
  String fault="";
  public void send(byte[] b)throws IOException{
   assert b.length==63&&u(b[0])==238;
   int cmd=new int[]{1,8,9}[step++%3];
   assert b[1]==cmd;
   int n=b[2]+5;
   for(int i=n;i<63;i++)assert b[i]==0;
   String hex=Offline.hex(Arrays.copyOf(b,n),n);
   ByteArrayOutputStream out=new ByteArrayOutputStream();
   if(cmd==1){
    assert hex.equals("EE 01 02 00 00 0F FF"):hex;
    byte[] v=version(29+id);
    if(fault.equals("model"))v[v.length-25]=11;
    if(fault.equals("boot"))v[v.length-3]=1;
    out.write(frame(1,v));
   }else if(cmd==8){
    assert hex.equals("EE 08 02 00 05 03 FF"):hex;
    if(fault.equals("empty"))out.write(frame(8,new byte[21]));
    else{
     out.write(frame(4,new byte[24]));
     out.write(frame(8,OfflineTest.info(1,3)));
     out.write(new byte[9]);
     out.write(frame(8,OfflineTest.info(0,(fault.equals("changed")||fault.equals("retryChanged")&&step==5)?9:3)));
    }
   }else{
    assert hex.equals(id==0?"EE 09 04 00 00 03 00 02 FF":"EE 09 04 00 01 03 00 01 FF"):hex;
    byte[] sample=id==0?new byte[]{-120,19,0,-48,7,0}:new byte[]{-120,19,-48,7};
    for(int k=0;k<(fault.equals("extra")?4:(fault.equals("short")||fault.startsWith("retry")&&step==3)?2:3);k++)out.write(frame(9,sample));
   }
   pending=out.toByteArray();offset=0;
   if(cmd==9&&fault.equals("corrupt"))pending[3]++;
  }
  public long time(){return now;}
  public int receive(byte[] buf)throws IOException{
   if(step==3&&fault.equals("detach"))throw new IOException("USB disconnected");
   int n=Math.min(chunk,pending.length-offset);now+=n==0?500:2;
   System.arraycopy(pending,offset,buf,0,n);offset+=n;return n;
  }
  public void status(String s,int done,int total)throws IOException{if(fault.equals("cancel")&&step==2)throw new IOException("Cancelled");}
 }
 public static void main(String[] args)throws Exception{
  for(int id=0;id<2;id++)for(int chunk:new int[]{1,2,3,7,32,63,64,512}){
   Port port=new Port();port.chunk=chunk;port.id=id;
   UsbProtocol p=new UsbProtocol();Offline.Transfer t=p.run(port,OfflineTest.info(id,3));
   assert port.step==3&&p.found==2;
   StringWriter w=new StringWriter();Totals totals=t.write(w);
   assert totals.count==3&&totals.elapsed==4000&&Math.abs(totals.wh-40./3600)<1e-9;
   File f=new File("tests/out/usb"+id+".csv");try(Writer writer=new FileWriter(f)){writer.write(w.toString());}
   Series series=Series.load(f,f.getParentFile(),f.length());
   assert series.size==3&&series.end==4000&&series.wh(2).equals("0.011111 Wh");
  }
  Port retry=new Port();retry.fault="retry";retry.chunk=512;
  assert new UsbProtocol().run(retry,OfflineTest.info(0,3)).slot.n==3 && retry.step==6;
  Port empty=new Port();empty.fault="empty";UsbProtocol none=new UsbProtocol();
  assert none.run(empty,null)==null&&none.found==0&&empty.step==2;
  for(String fault:new String[]{"model","boot","changed","corrupt","short","retryChanged","detach","extra","cancel"}){
   Port port=new Port();port.chunk=512;port.fault=fault;
   try{new UsbProtocol().run(port,OfflineTest.info(0,3));throw new AssertionError(fault);}
   catch(IOException ok){
    if(fault.equals("short"))assert port.step==6;
    else if(fault.equals("retryChanged"))assert port.step==5;
    else assert port.step<=3;
    System.out.println(fault+" / "+ok.getMessage());
   }
  }
  for(int i=0;i<256;i++)if(i!=1&&i!=8&&i!=9){
   try{UsbProtocol.request(i,null);throw new AssertionError();}catch(IllegalArgumentException ok){}
  }
  System.out.println("USB protocol and History passed.");
 }
}
