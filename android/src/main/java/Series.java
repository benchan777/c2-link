package app.c2link.monitor;
import java.io.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.util.*;

// Temporary fixed-width index for exact lookups. Only block extrema stay on the Java heap.
final class Series {
 static final int STEP=64, BLOCK=256, PAGE=4096;
 final List<ByteBuffer> pages=new ArrayList<>();
 final List<Block> blocks=new ArrayList<>();
 static class Block{
  float[] lo={Float.MAX_VALUE,Float.MAX_VALUE,Float.MAX_VALUE},hi=new float[3];
  boolean gap;
 }
 final BitSet joins=new BitSet();
 private void readJoins(File file)throws IOException {
  File map=new File(file.getPath()+".joins");
  if(!map.isFile())return;
  try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(map)))){
   java.security.MessageDigest hash=java.security.MessageDigest.getInstance("SHA-256");
   try(InputStream csv=new FileInputStream(file)){
    byte[] buf=new byte[16384];
    for(int n;(n=csv.read(buf))>0;)hash.update(buf,0,n);
   }
   if(!in.readUTF().equals(String.format(Locale.ROOT,"%064x",new java.math.BigInteger(1,hash.digest()))))return;
   in.readLong();
   int count=in.readInt();
   if(count<0||count>size)throw new IOException("Invalid merge index");
   while(count-->0){
    int i=in.readInt();
    if(i<1||i>=size)throw new IOException("Invalid merge boundary");
    joins.set(i);blocks.get(i/BLOCK).gap=true;
   }
  }catch(java.security.NoSuchAlgorithmException e){throw new IOException(e);}
 }
 boolean knownCadence=false;boolean regular=true;long finalMicroAh=-1,minStep=Long.MAX_VALUE,first,sourceEnd;int peak; double maxPower=Double.NEGATIVE_INFINITY,minPower=Double.POSITIVE_INFINITY;
 long consumed;
 int size;long end;double span,left;int at;
 static Series load(File file,File cache,long length)throws IOException{
  Series s=new Series();File temp=File.createTempFile("trace-",".tmp",cache);
  try(RandomAccessFile index=new RandomAccessFile(temp,"rw");
      InputStream in=new BufferedInputStream(new FileInputStream(file),65536)){
   temp.delete();
   ByteBuffer out=ByteBuffer.allocate(65536);
   byte[] line=new byte[512];int used=0;double[] v=new double[4];long[] energy=new long[2];
   for(long i=0;i<length;i++){
    int b=in.read();if(b<0)break;
    if(b!=10){if(b!=13&&used<line.length)line[used++]=(byte)b;continue;}
    if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
    s.consumed=i+1;
    long t=parse(line,used,v,energy);used=0;
    if(out.remaining()<STEP){index.write(out.array(),0,out.position());out.clear();}
    s.add(t,v,energy,out);
   }
   index.write(out.array(),0,out.position());
   if(s.size==0)throw new IOException("No complete samples");
   for(long start=0;start<s.size;start+=PAGE)
    s.pages.add(index.getChannel().map(FileChannel.MapMode.READ_ONLY,start*STEP,Math.min(PAGE,s.size-start)*STEP));
  }finally{temp.delete();}
  s.readJoins(file);if(s.size==1)s.minStep=1;s.full();s.at=s.peak;return s;
 }
 private void add(long t,double[] v,long[] energy,ByteBuffer out){
    if(t<0||(size>0&&t<sourceEnd))return;
    sourceEnd=t;
    if(size>0){t=Math.max(end+1,t);if(size>1&&t-end!=minStep)regular=false;minStep=Math.min(minStep,t-end);}else first=t;
    if(v[2]<minPower)minPower=v[2];
    if(v[2]>maxPower){maxPower=v[2];peak=size;}
    if(size%BLOCK==0)blocks.add(new Block());
    Block block=blocks.get(size/BLOCK);
    if(t-end>1500)block.gap=true;
    out.putLong(t);
    for(int k=0;k<3;k++){
     out.putDouble(v[k]);block.lo[k]=Math.min(block.lo[k],(float)v[k]);block.hi[k]=Math.max(block.hi[k],(float)v[k]);
    }
    out.putLong(energy[0]).putLong(energy[1]).putDouble(v[3]).putLong(sourceEnd);
    finalMicroAh=energy[1];size++;end=t;
 }

 // Completed index pages and extrema are immutable. Copy only the partial
 // page and block, so renders in flight can finish on the preceding snapshot.
 Series append(File file,long limit)throws IOException{
  if(limit<consumed)throw new IOException("Recording replaced");
  if(limit==consumed)return this;
  Series s=fork();
  if(size%BLOCK!=0){
   Block old=s.blocks.remove(s.blocks.size()-1),copy=new Block();
   copy.gap=old.gap;copy.lo=old.lo.clone();copy.hi=old.hi.clone();s.blocks.add(copy);
  }
  ByteBuffer out=null;
  if(size%PAGE!=0){
   out=ByteBuffer.allocate(PAGE*STEP);
   ByteBuffer last=s.pages.remove(s.pages.size()-1).duplicate();
   last.position(0);last.limit((size%PAGE)*STEP);out.put(last);s.pages.add(out);
  }
  try(FileInputStream stream=new FileInputStream(file)){
   stream.getChannel().position(consumed);
   BufferedInputStream in=new BufferedInputStream(stream);
   byte[] line=new byte[512];int used=0;double[] v=new double[4];long[] energy=new long[2];
   for(long pos=consumed;pos<limit;pos++){
    int b=in.read();if(b<0)break;
    if(b!=10){if(b!=13&&used<line.length)line[used++]=(byte)b;continue;}
    if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
    long t=parse(line,used,v,energy);used=0;
    if(t<sourceEnd||t<s.sourceEnd)throw new IOException("Unexpected recording boundary");
    if(out==null||out.remaining()<STEP){out=ByteBuffer.allocate(PAGE*STEP);s.pages.add(out);}
    s.add(t,v,energy,out);s.consumed=pos+1;
   }
  }
  if(s.size==size)return this;
  s.full();s.at=s.size-1;return s;
 }
 // Shared index pages are read-only. Each viewer owns its cursor and viewport.
 Series fork(){
  Series s=new Series();
  s.size=size;s.end=end;s.first=first;s.sourceEnd=sourceEnd;s.consumed=consumed;
  s.minPower=minPower;s.maxPower=maxPower;s.peak=peak;s.regular=regular;s.minStep=size==1?Long.MAX_VALUE:minStep;
  s.knownCadence=knownCadence;s.joins.or(joins);s.finalMicroAh=finalMicroAh;
  s.pages.addAll(pages);s.blocks.addAll(blocks);
  s.full();s.at=s.peak;
  return s;
 }
 static long parse(byte[] a,int n,double[] v,long[] energy){
  if(n==0||n==a.length)return -1;
  int j=0;
  for(int k=0;k<4;k++){
   int begin=j;
   while(j<n&&a[j]!=',')j++;
   if(j==n)return -1;
   double x=Double.NaN;
   if(j>begin)try{x=Double.parseDouble(new String(a,begin,j-begin,java.nio.charset.StandardCharsets.US_ASCII));}catch(NumberFormatException ignored){}
   v[k]=Double.isFinite(x)&&Math.abs(x)<=1e14?x:Double.NaN;
   if(k<3)j++;
  }
  int start=++j;
  while(j<n&&a[j]!=',')j++;
  energy[0]=microWh(a,start,j);
  j++;
  start=j;
  while(j<n&&a[j]!=',')j++; // capacity
  if(energy.length>1)energy[1]=microWh(a,start,j);
  j++;
  if(j>=n)return -1;long t=0;
  while(j<n){int c=a[j++]-48;if(c<0||c>9||t>10000000000000L)return -1;t=t*10+c;}
  return t;
 }
 // The logger writes six fractional digits. Store them as integers to keep every digit.
 static long microWh(byte[] a,int start,int stop){
  long raw=0;int fraction=-1;boolean digits=false;
  for(int i=start;i<stop;i++){
   if(a[i]=='.'&&fraction<0){fraction=0;continue;}
   int d=a[i]-'0';
   if(d<0||d>9||fraction==6||raw>(Long.MAX_VALUE-d)/10)return -1;
   raw=raw*10+d;digits=true;if(fraction>=0)fraction++;
  }
  if(!digits)return -1;
  for(int k=Math.max(fraction,0);k<6;k++){
   if(raw>Long.MAX_VALUE/10)return -1;
   raw*=10;
  }
  return raw;
 }
 long energy(int i){return pages.get(i/PAGE).getLong(i%PAGE*STEP+32);}
 String wh(int i){
  long raw=energy(i);
  return raw<0?"—":BigDecimal.valueOf(raw,6).toPlainString()+" Wh";
 }
 String share(int i){
  long part=energy(i),total=energy(size-1);
  if(total<=0||part<0)return "—";
  BigDecimal percent=BigDecimal.valueOf(part).movePointRight(2)
   .divide(BigDecimal.valueOf(total),2,RoundingMode.HALF_UP);
  if(part>0&&percent.signum()==0)return "<0.01%";
  if(part<total&&percent.compareTo(BigDecimal.valueOf(100))==0)return ">99.99%";
  return percent.toPlainString()+"%";
 }
 long time(int i){return pages.get(i/PAGE).getLong(i%PAGE*STEP);}
 long raw(int i){return pages.get(i/PAGE).getLong(i%PAGE*STEP+56);}
 boolean gap(int i){return joins.get(i)||!(regular&&(size>2||knownCadence))&&i>0&&raw(i)-raw(i-1)>1500;}
 double value(int i,int k){
  ByteBuffer b=pages.get(i/PAGE);int p=i%PAGE*STEP;
  if(k<3)return b.getDouble(p+8+8*k);
  if(k==5){
   double amps=b.getDouble(p+16);
   return !Double.isFinite(amps)||amps==0?Double.NaN:b.getDouble(p+48);
  }
  long q=b.getLong(p+(k==3?32:40));return q<0?Double.NaN:q/(k==3?1e6:1e3);
 }
 float val(int i,int k){return (float)value(i,k);}
 double durationMs(){return Math.max(1,end-first);}
 void section(double a,double b){span=Math.min(durationMs(),Math.max(minStep,Math.abs(b-a)));move(Math.min(a,b));}
 int lower(double t){
  int l=0,r=size;while(l<r){int m=(l+r)>>>1;if(time(m)<t)l=m+1;else r=m;}return l;
 }
 void full(){left=first;span=durationMs();}
 void pick(double t){
  int i=lower(t);if(i==size||(i>0&&t-time(i-1)<=time(i)-t))i--;
  at=i;
 }
 void zoom(double amount,double from,double to){
  double anchor=left+from*span,total=durationMs();
  span=Math.min(total,Math.max(minStep,span/amount));
  move(anchor-span*to);
 }
 void move(double start){left=Math.max(first,Math.min(start,end-span));}
}
