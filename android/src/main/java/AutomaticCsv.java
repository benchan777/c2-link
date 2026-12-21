package app.c2link.monitor;

import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.nio.file.*;
import java.util.zip.CRC32;
import static app.c2link.monitor.Engine.*;

// All mutations run on the same handler as Monitor's ordinary CSV writer.
final class AutomaticCsv implements ActivityGate.Sink {
 private final File directory;
 Runnable finalized=()->{};
 private RandomAccessFile output;
 File file;
 private ActivityGate.Row first;
 long offset,clockOffset;
 Totals totals=new Totals();
 double recordingPeak=Double.NEGATIVE_INFINITY;
 AutomaticCsv(File directory){this.directory=directory;}
 // A single append-only CSV is the archive. Only resume an exact, authenticated
 // same-device snapshot. A torn or edited file remains untouched in history.
 private final CRC32 digest=new CRC32();
 String owner="";
 int boot=-1;
 private long synced;
 private File marker(){return new File(directory,".active-v1");}
 String protectedName(){
  try(DataInputStream in=new DataInputStream(new FileInputStream(marker()))){return in.readUTF();}
  catch(IOException ex){return "";}
 }
 void checkpoint(boolean force)throws IOException{
  if(output==null||offset==0||owner.isEmpty())return;
  if(force||synced==0||totals.elapsed-synced>=15000){
   output.getFD().sync();synced=totals.elapsed+1;
  }
  File tmp=new File(directory,".active-next");
  try(DataOutputStream out=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(tmp)))){
   out.writeUTF(file.getName());out.writeUTF(owner);out.writeInt(boot);
   out.writeLong(offset);out.writeLong(digest.getValue());out.writeLong(totals.count);
   out.writeLong(totals.elapsed);out.writeDouble(totals.wh);out.writeDouble(totals.mah);
   out.writeLong(first.ms+totals.elapsed+clockOffset);out.flush();
  }
  Files.move(tmp.toPath(),marker().toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
 }
 void detach()throws IOException{
  if(output!=null){output.close();output=null;file=null;}
 }
 Engine restore(long now,File cache)throws IOException{
  if(!marker().isFile()||boot<0)return null;
  try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(marker())))){
   String name=in.readUTF();
   if(!name.matches("C2-Automatic-[0-9-]+[.]csv")||!owner.equals(in.readUTF())||boot!=in.readInt())return null;
   File saved=new File(directory,name);
   long size=in.readLong(),hash=in.readLong(),count=in.readLong(),elapsed=in.readLong();
   double wh=in.readDouble(),mah=in.readDouble();
   long tick=in.readLong();
   if(size<=0||saved.length()!=size||tick>now||tick<elapsed||!Double.isFinite(wh)||!Double.isFinite(mah))return null;
   Engine live=new Engine();
   digest.reset();
   try(BufferedReader reader=new BufferedReader(new InputStreamReader(
       new java.util.zip.CheckedInputStream(new FileInputStream(saved),digest),"UTF-8"))){
    if(!HEADER.trim().equals(reader.readLine()))return null;
    String line;
    while((line=reader.readLine())!=null){
     String[] c=line.split(",");
     if(c.length!=7)return null;
     long ms=Long.parseLong(c[6]);
     if(live.latest==null?ms!=0:ms<=live.all.elapsed)return null;
     Sample a=new Sample(Double.parseDouble(c[0]),Double.parseDouble(c[1]));
     a.v[2]=Double.parseDouble(c[2]);
     live.accept(a,tick-elapsed+ms);
    }
   }catch(NumberFormatException ex){return null;}
   if(count<1||live.all.count!=count||live.all.elapsed!=elapsed||digest.getValue()!=hash)return null;
   Files.copy(saved.toPath(),cache.toPath(),StandardCopyOption.REPLACE_EXISTING);
   output=new RandomAccessFile(saved,"rw");file=saved;offset=size;
   live.all.wh=wh;live.all.mah=mah;live.cut=true;
   first=new ActivityGate.Row(tick-elapsed,live.latest,new Totals());
   totals=live.all.copy();recordingPeak=live.high[2];return live;
  }
 }
 void forget()throws IOException{Files.deleteIfExists(marker().toPath());}
 public void write(ActivityGate.Row row)throws IOException{
  if(row==null){
   if(output!=null){
    output.getFD().sync();
    forget();detach();finalized.run();
   }
   return;
  }
  if(output==null){
   String stamp=new SimpleDateFormat("yyyyMMdd-HHmmss-SSS",Locale.US).format(new Date());
   File next=new File(directory,"C2-Automatic-"+stamp+".csv");
   if(!next.createNewFile())throw new IOException("Recording already exists");
   output=new RandomAccessFile(next,"rw");file=next;offset=0;digest.reset();synced=0;first=row;totals=new Totals();
  }
  Totals updated=totals.copy();
  updated.count++;updated.elapsed=row.ms-first.ms;
  updated.wh=row.wh-first.wh;updated.mah=row.mah-first.mah;
  Sample sample=new Sample(row.v,row.a);sample.v[2]=row.w;
  byte[] data=((offset==0?HEADER:"")+updated.row(sample)).getBytes("UTF-8");
  output.seek(offset);output.write(data);
  digest.update(data);offset+=data.length;totals=updated;
  recordingPeak=updated.count==1?row.w:Math.max(recordingPeak,row.w);
 }
}
