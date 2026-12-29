package app.c2link.monitor;
import java.util.*;
import java.io.*;
import java.nio.*;
import java.security.*;
import static app.c2link.monitor.Engine.*;

// The BLE envelope is known. The two read payloads and expected fields come from USB.
final class Offline {
 static final String EXP="C2 Link 2.3 · C2 Pro BLE experiment";
 static final class Slot{
  final int id,n,type,width;final long ms,seconds;final float mah,mwh;
  Slot(byte[] b){
   if(b.length!=21||u(b[0])<1||u(b[0])>2)throw new IllegalArgumentException();
   ByteBuffer v=ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
   id=u(b[1]);ms=Integer.toUnsignedLong(v.getInt(2));seconds=Integer.toUnsignedLong(v.getInt(6));
   n=read(b,10);mah=v.getFloat(12);mwh=v.getFloat(16);type=u(b[20]);width=type==0?6:4;
   if(id>1||n==0||ms==0||ms>86400000||!Float.isFinite(mah)||!Float.isFinite(mwh)||mah<0||mwh<0||type>1)
    throw new IllegalArgumentException();
  }
  static Slot previous(String metadata){
   if(metadata==null || metadata.length()!=62)return null;
   try{
    byte[] bytes=new byte[21];
    for(int i=0;i<21;i++)bytes[i]=(byte)Integer.parseInt(metadata.substring(i*3,i*3+2),16);
    return hex(bytes,21).equals(metadata)?new Slot(bytes):null;
   }catch(IllegalArgumentException ignored){return null;}
  }
  boolean restarted(Slot previous){return previous!=null && previous.id==id && n<previous.n;}
  String name(){return "Meter slot "+(id+1);}
  String description(){
   return fmt("%,d samples   ·   %d ms   ·   %s\n%.3f mAh   ·   %.6f Wh",n,ms,duration((n-1L)*ms),mah,mwh/1000.);
  }
 }
 static byte[] request(Slot slot){
  byte[] a=slot==null?new byte[]{-81,10,3,8,2,0,5,0}:
   new byte[]{-81,10,3,9,4,0,(byte)slot.id,(byte)slot.n,(byte)(slot.n>>>8),0};
  int last=a.length-1;
  for(int i=0;i<last;i++)a[last]-=a[i];
  return a;
 }
 static String hex(byte[] p,int max){
  StringBuilder b=new StringBuilder();
  for(int i=0;i<Math.min(p.length,max);i++)b.append("0123456789ABCDEF".charAt(u(p[i])>>4)).append("0123456789ABCDEF".charAt(p[i]&15)).append(' ');
  return b.toString().trim()+(p.length>max?" …":"");
 }
 final Slot[] slots=new Slot[2];
 Slot selected;
 String message="Connect to a C2 Pro and check the two onboard slots.";
 StringBuilder details=new StringBuilder();
 String previous="";
 byte[] raw;
 boolean active,sent,complete;
 int count,frames,received,errors,other,packets,invalid;
 long start,deadline,quiet,absolute;
 void log(String text){if(details.length()<12000)details.append(text).append('\n');}
 String report(){
  if(details.length()==0)return "";
  return EXP+"\n"+previous+details+"Slot/transfer only: BLE chunks "+packets+", reply frames "+frames+", other frames "+other+", bad checksums "+errors+", rejected "+invalid+"\n"+message;
 }
 void clear(){Arrays.fill(slots,null);}
 void begin(int id,long now){
  if(active||id< -1||id>1||(id!=-1&&slots[id]==null))throw new IllegalStateException();
  if(id==-1){clear();previous="";}
  else if(selected==null)previous=details.toString();
  selected=id<0?null:slots[id];
  details.setLength(0);log(selected==null?"Read list":"Read "+selected.name());
  raw=selected==null?null:new byte[selected.n*selected.width];
  start=now;deadline=now+4000;absolute=now+600000;quiet=0;
  active=true;sent=complete=false;count=frames=received=errors=other=packets=invalid=0;
  message="Waiting for live polling to finish…";
 }
 byte[] send(long now){return send(now,false);}
 byte[] send(long now,boolean compact){
  if(!active||sent)throw new IllegalStateException();
  byte[] p=compact&&selected==null?new byte[]{-81,10,3,8,0,60}:request(selected);sent=true;deadline=now+6000;
  message=selected==null?"Checking both slots…":"Requesting "+selected.name()+"…";return p;
 }
 void note(byte[] data){
  if(active&&sent)packets++;
 }
 void finish(String reason,boolean ok){
  if(!active)return;
  if(selected!=null)log("Received "+received+" / "+(selected.n*selected.width)+" bytes");
  message=reason;complete=ok;active=false;
  if(!ok){raw=null;clear();}
 }
 void accept(int cmd,byte[] p,long now){
  if(!active||!sent)return;
  if(cmd!=(selected==null?8:9)){
   if(other++<3)log(fmt("Other %02X (%d B) ",cmd,p.length)+hex(p,24));
   return;
  }
  frames++;
  if(selected==null){
   if(p.length==0||p.length%21!=0||p.length>42){invalid++;return;}
   for(int i=0;i<p.length;i+=21){
    if(p[i]==0){
     if(p.length==21&&count==0)quiet=now+2000;
     continue;
    }
    try{
     Slot slot=new Slot(Arrays.copyOfRange(p,i,i+21));
     if(slots[slot.id]==null)count++;
     slots[slot.id]=slot;log("Decoded "+slot.name()+" type="+slot.type+" count="+slot.n+" intervalMs="+slot.ms+" seconds="+slot.seconds);
     quiet=now+2000;
    }catch(IllegalArgumentException ex){invalid++;log("Rejected 21-byte slot metadata at offset "+i);}
   }
   if(count==2)finish("Both slots responded. Choose a recording to import.",true);
  }else{
   if(p.length==0||p.length%selected.width!=0||received+p.length>raw.length){
    invalid++;finish("Unexpected data layout. No file saved.",false);return;
   }
   System.arraycopy(p,0,raw,received,p.length);received+=p.length;
   deadline=now+8000;
   if(received==raw.length)quiet=now+400;
  }
 }
 void tick(long t){
  if(!active)return;
  if(quiet>0&&t>=quiet){
   if(selected==null)finish(count==0?"Meter reported zero recordings.":"One slot responded. The other is unconfirmed.",true);
   else finish("Received all samples.",true);
  }else if(t>=deadline||t>=absolute){
   finish(!sent?"Bluetooth was busy. Try again.":frames==0?"No matching Bluetooth reply. Support is unconfirmed.":
    selected==null?"Unrecognized slot information. Copy the report.":"Incomplete transfer. No file saved.",false);
  }
 }
 static final class Transfer{
  final Slot slot; final byte[] bytes;
  Transfer(Slot s,byte[] data){
   if(data.length!=s.n*s.width)throw new IllegalArgumentException();
   slot=s;bytes=data;
  }
  Transfer(Offline o){
   if(!o.complete||o.selected==null||o.received!=o.raw.length)throw new IllegalStateException();
   slot=o.selected;bytes=o.raw;
  }
  double channel(int i){
   int v=read(bytes,i);
   if(slot.width==6)v|=(u(bytes[i+2])&127)<<16;else v&=32767;
   return v/1000.;
  }
  Sample sample(int row)throws IOException{
   int i=row*slot.width;Sample a=new Sample(channel(i),channel(i+slot.width/2));
   if(a.v[0]>65||a.v[1]>25)throw new IOException("Unexpected meter scale. No file saved.");
   return a;
  }
  String fingerprint(){
   try{
    MessageDigest digest=MessageDigest.getInstance("SHA-256");
    digest.update(request(slot));
    digest.update(ByteBuffer.allocate(8).putLong(slot.ms).array());
    return hex(digest.digest(bytes),32);
   }catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
  }
  Totals write(Writer out)throws IOException{
   Totals totals=new Totals();Sample prior=null;out.write(HEADER);
   for(int i=0;i<slot.n;i++){
    Sample a=sample(i);
    if(prior==null)prior=a;
    totals.step(slot.ms,slot.ms,(prior.v[2]+a.v[2])*slot.ms/7200000.,(prior.v[1]+a.v[1])*slot.ms/7200.);
    out.write(totals.row(a));prior=a;
   }
   return totals;
  }
 }
}
