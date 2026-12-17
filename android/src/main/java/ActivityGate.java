package app.c2link.monitor;

import java.io.IOException;
import java.util.ArrayDeque;

// Owned by Monitor's main handler. Only decoded live measurements enter here.
final class ActivityGate {
 static final class Policy {
  double threshold=.1;
  long confirm=3000,timeout=120000,before=5000,after=5000;
  boolean discard=true;
 }
 static final class Row {
  final long ms;
  final double v,a,w,wh,mah;
  final boolean split;
  Row(long t,Engine.Sample s,Engine.Totals totals){
   ms=t;split=s.split;v=s.v[0];a=s.v[1];w=s.v[2];wh=totals.wh;mah=totals.mah;
  }
 }
 // Keep the archive on one continuous integral even when the live view rebases.
 double baseWh,baseMah;
 Engine update(Engine live,long tick,Policy policy,Sink sink)throws IOException{
  Engine.Totals absolute=live.all.copy();
  absolute.wh+=baseWh;absolute.mah+=baseMah;
  Row input=new Row(tick,live.latest,absolute);
  boolean wasActive=active;
  accept(input,input.split,policy,sink);
  if(active==wasActive)return live;
  Engine next=new Engine();
  next.removed=live.removed;
  if(active){
   Row first=started.getFirst();
   baseWh=first.wh;baseMah=first.mah;
   for(Row r:started){
    next.cut=r.split;
    next.accept(r==input?live.latest:new Engine.Sample(r.v,r.a),r.ms+next.removed);
   }
   started.clear();
   next.all.wh=input.wh-baseWh;next.all.mah=input.mah-baseMah;
  }else{
   baseWh=input.wh;baseMah=input.mah;
   next.accept(live.latest,tick+next.removed);
  }
  return next;
 }
 final ArrayDeque<Row> started=new ArrayDeque<>();
 interface Sink { void write(Row row)throws IOException; } // null seals the file
 final ArrayDeque<Row> pending=new ArrayDeque<>();
 long previous,candidate,idle,power,remaining;
 boolean active,failed,overflow;
 int ready,seal;
 void accept(Row row,boolean interrupted,Policy p,Sink sink)throws IOException{
  long t=row.ms;
  if(failed||t<=previous||!Double.isFinite(row.w)||!Double.isFinite(row.a)||!Double.isFinite(row.v))return;
  if(pending.size()>=40000){overflow=failed=true;return;}
  boolean gap=interrupted||previous==0||t-previous>2000;
  previous=t;pending.add(row);
  boolean high=Math.abs(row.w)>p.threshold;
  if(!active){
   if(gap||!high)candidate=0;
   if(high&&candidate==0)candidate=t;
   long start=candidate==0?t:candidate;
   if(p.discard){
    while(!pending.isEmpty()&&start-pending.peek().ms>p.before)pending.remove();
   }else for(Row r:pending){
    if(start-r.ms<=p.before)break;
    ready++;
   }
   if(candidate!=0&&t-start>=p.confirm){
    active=true;candidate=0;power=t;seal=1;
   }
  }else if(high){
   idle=remaining=0;power=t;ready=pending.size();
  }else{
   if(gap||idle==0)idle=t;
   long left=p.timeout-(t-idle);
   if(left<=0){
    active=false;idle=remaining=0;seal=2;
    while(pending.size()>1&&(!p.discard||t-pending.peek().ms>p.before))pending.remove();
   }else{
    remaining=(left+999)/1000;
    if(gap||t-power<=p.after)ready=pending.size();
   }
  }
  flush(sink);
 }
 void flush(Sink sink)throws IOException{
  failed=true;
  do{
   while(ready>0){sink.write(pending.peek());pending.remove();ready--;}
   if(seal==0)break;
   sink.write(null);
   if(seal==1){started.clear();started.addAll(pending);ready=pending.size();}
   seal=0;
  }while(true);
  failed=false;
 }
 void end(Policy p,Sink sink)throws IOException{
  flush(sink);
  if(!active&&!p.discard)ready=pending.size();
  seal=2;flush(sink);
  pending.clear();started.clear();baseWh=baseMah=0;active=overflow=false;idle=candidate=remaining=power=previous=0;
 }
}
