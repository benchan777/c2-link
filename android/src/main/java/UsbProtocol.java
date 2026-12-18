package app.c2link.monitor;
import java.io.IOException;
import java.util.Arrays;
import static app.c2link.monitor.Engine.*;

// ATK-C USB protocol. The USB transport never sends a BLE frame.
final class UsbProtocol {
 interface Link {
  default void pace()throws IOException{
   try{Thread.sleep(10);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException("Transfer interrupted.");}
  }
  void send(byte[] bytes)throws IOException;
  int receive(byte[] bytes)throws IOException;
  long time();
  void status(String message,int done,int total)throws IOException;
 }
 final StringBuilder report;
 UsbProtocol(){this("");}
 UsbProtocol(String version){report=new StringBuilder("C2 Link "+version+" · USB offline recordings\n");}
 private static final class ShortRead extends IOException {
  ShortRead(int missing){super("Incomplete transfer. Missing "+missing+" samples. No file saved.");}
 }
 final Offline.Slot[] slots=new Offline.Slot[2];
 final byte[][] metadata=new byte[2][];
 final byte[] frame=new byte[256];
 int used,frames,others,received,found,expected=-1;
 byte[] data;
 boolean verified;
 void log(String s){if(report.length()<6000)report.append(s).append('\n');}
 static byte[] request(int cmd,Offline.Slot slot){
  if(cmd!=1&&cmd!=8&&cmd!=9||((cmd==9)!=(slot!=null)))throw new IllegalArgumentException();
  byte[] b=new byte[63];b[0]=(byte)0xee;b[1]=(byte)cmd;b[2]=(byte)(cmd==9?4:2);
  if(cmd==8)b[4]=5;
  if(cmd==9){b[4]=(byte)slot.id;b[5]=(byte)slot.n;b[6]=(byte)(slot.n>>>8);}
  int last=b[2]+3;
  for(int i=0;i<last;i++)b[last]-=b[i];
  b[last+1]=-1;
  return b;
 }
 void accept(int cmd,int n)throws IOException{
  frames++;
  if(cmd==1){
   if(n!=29&&n!=30)throw new IOException("Unknown USB version reply.");
   int offset=n-29,model=read(frame,7+offset);
   log("Model "+model+" · version bytes "+n);
   if(model!=778&&model!=2)throw new IOException("The attached device did not identify as a C2.");
   if(frame[29+offset]==1)throw new IOException("Exit firmware update mode on the meter first.");
   verified=true;
  }else if(cmd==8){
   if(n!=21&&n!=42)throw new IOException("Unexpected slot list length.");
   for(int i=3;i<3+n;i+=21){
    byte[] entry=Arrays.copyOfRange(frame,i,i+21);
    int count=u(entry[0]);
    if(count>2||expected>=0&&count!=expected)throw new IOException("Slot list changed. Check again.");
    expected=count;
    if(count==0)continue;
    Offline.Slot slot;
    try{slot=new Offline.Slot(entry);}catch(IllegalArgumentException e){throw new IOException("Unknown recording format.");}
    int id=slot.id;
    if(metadata[id]!=null&&!Arrays.equals(metadata[id],entry))throw new IOException("Recording changed. Check again.");
    if(slots[id]==null)found++;
    slots[id]=slot;metadata[id]=entry;
    log(fmt("Slot %d · %d samples · %d ms · type %d",id+1,slot.n,slot.ms,slot.type));
    if(found>expected)throw new IOException("Conflicting recording count.");
   }
  }else{
   if(n==0||received+n>data.length)throw new IOException("Unexpected sample count.");
   System.arraycopy(frame,3,data,received,n);received+=n;
  }
 }
 void feed(int cmd,byte[] b,int size)throws IOException{
  for(int i=0;i<size;i++){
   if(used==0&&u(b[i])!=238)continue; // padding and optional FF terminator
   frame[used++]=b[i];
   if(used<3)continue;
   int n=u(frame[2]);
   if(n>251)throw new IOException("Invalid USB frame length.");
   if(used<n+4)continue;
   byte sum=0;for(int j=0;j<used;j++)sum+=frame[j];
   if(sum!=0)throw new IOException("USB checksum failed. Retry the transfer.");
   if(u(frame[1])==cmd)accept(cmd,n);else others++;
   used=0;
  }
 }
 boolean done(int cmd){
  return cmd==1?verified:cmd==8?expected>=0&&found==expected:received==data.length;
 }
 void exchange(Link io,int cmd,Offline.Slot slot)throws IOException{
  byte[] request=request(cmd,slot),buf=new byte[16384];used=0;
  io.status(cmd==1?"Verifying C2 Pro…":cmd==8?"Reading slot list…":"Downloading "+slot.name()+"…",0,0);
  long beforeWrite=io.time();io.pace();
  log("Pre-write wait "+(io.time()-beforeWrite)+" ms");
  if(cmd==9)log("Expecting "+data.length+" sample bytes · first packet deadline 15000 ms");
  log("TX "+Offline.hex(Arrays.copyOf(request,request[2]+5),10)+" · 63 B");
  io.send(request);
  long start=io.time(),last=start,progress=start;int packets=0,timeouts=0;
  try{
   while(!done(cmd)){
    int n=io.receive(buf);
    long t=io.time();
    if(n<=0&&++timeouts<=30)log("Empty read "+timeouts+" · "+(t-start)+" ms");
    if(n>0){
     if(packets++<2)log("RX "+n+" B · "+(t-start)+" ms");
     int before=frames;
     feed(cmd,buf,n);
     if(frames!=before)last=t;
     if(cmd==9&&t-progress>=100){io.status("Downloading "+slot.name()+"…",received/slot.width,slot.n);progress=t;}
    }
    if(cmd==9&&packets==0&&t-start>=15000)throw new IOException("No recording reply after 15 seconds. Save the report.");
    if(cmd==9 && received>0 && !done(cmd) && t-last>5000 && t-start<=300000)
     throw new ShortRead((data.length-received+slot.width-1)/slot.width);
    if(!done(cmd)&&((t-last>5000&&(cmd!=9||packets>0))||t-start>300000))throw new IOException(cmd==9?"Incomplete transfer. No file saved.":cmd==8?"Incomplete slot list. Check the cable and retry.":"No C2 version reply. Reconnect and retry.");
   }
  }finally{log(fmt("Command %02X · %d packets · %d ms · %d sample bytes · %d other frames",cmd,packets,io.time()-start,received,others));}
 }
 Offline.Transfer run(Link io,byte[] selected)throws IOException{
  exchange(io,1,null);
  exchange(io,8,null);
  if(selected==null)return null;
  int id=u(selected[1]);
  if(!Arrays.equals(selected,metadata[id]))throw new IOException("The recording changed. Check slots again.");
  Offline.Slot slot=slots[id];data=new byte[slot.n*slot.width];
  try{exchange(io,9,slot);}
  catch(ShortRead ex){
   // No sequence numbers. Never append to a partial transfer.
   log(ex.getMessage()+" Retrying once from the beginning.");
   io.status("Rechecking the meter before retry…",0,0);
   verified=false;found=0;expected=-1;received=0;
   Arrays.fill(metadata,null);Arrays.fill(slots,null);
   exchange(io,1,null);
   exchange(io,8,null);
   if(!Arrays.equals(selected,metadata[id]))throw new IOException("The recording changed. Check slots again.");
   exchange(io,9,slot);
  }
  log("Complete · "+slot.n+" samples · "+frames+" valid reply frames");
  return new Offline.Transfer(slot,data);
 }
}
