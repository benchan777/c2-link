package app.c2link.monitor;

import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import static app.c2link.monitor.Engine.*;

// All mutations run on the same handler as Monitor's ordinary CSV writer.
final class AutomaticCsv implements ActivityGate.Sink {
 private final File directory;
 private RandomAccessFile output;
 File file;
 private ActivityGate.Row first;
 long offset;
 Totals totals=new Totals();
 AutomaticCsv(File directory){this.directory=directory;}
 public void write(ActivityGate.Row row)throws IOException{
  if(row==null){
   if(output!=null){
    output.getFD().sync();
    output.close();
    output=null;file=null;
   }
   return;
  }
  if(output==null){
   String stamp=new SimpleDateFormat("yyyyMMdd-HHmmss-SSS",Locale.US).format(new Date());
   File next=new File(directory,"C2-Automatic-"+stamp+".csv");
   if(!next.createNewFile())throw new IOException("Recording already exists");
   output=new RandomAccessFile(next,"rw");file=next;offset=0;first=row;totals=new Totals();
  }
  Totals updated=totals.copy();
  updated.count++;updated.elapsed=row.ms-first.ms;
  updated.wh=row.wh-first.wh;updated.mah=row.mah-first.mah;
  Sample sample=new Sample(row.v,row.a);sample.v[2]=row.w;
  byte[] data=((offset==0?HEADER:"")+updated.row(sample)).getBytes("UTF-8");
  output.seek(offset);output.write(data);
  offset+=data.length;totals=updated;
 }
}
