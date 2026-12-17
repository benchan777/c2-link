package app.c2link.monitor;
import static app.c2link.monitor.Engine.*;
import static app.c2link.monitor.Offline.hex;

// All transitions and GATT callbacks run on the service's handler.
final class BleTrial {
 enum Stage { BEFORE, SLOTS, AFTER, IMPORT, DONE }
 static final long SLOT_GAP_MS=500;
 long beforeReply;
 int gapChunks;
 final Offline o;
 final boolean compact;
 Stage stage;
 long deadline,tx=-1,first=-1,last=-1;
 int chunks,bytes,valid,bad,discarded,partial,callbacks,largeGap;
 boolean ok,started;
 String result;
 BleTrial(Offline offline,int slot,boolean shortForm,long now){
  o=offline;o.begin(slot,now);compact=slot<0&&shortForm;
  stage=slot<0?Stage.BEFORE:Stage.IMPORT;
  deadline=now+4000;
  event(now,slot>=0?"Transfer":compact?"Format: short BLE (no payload)":"Format: v1.4 (00 05)");
  if(slot<0)o.message="Checking live communication…";
 }
 void event(long t,String msg){o.log("+"+(t-o.start)+" ms  "+msg);}
 void change(Stage next,long now){
  event(now,stage+" chunks="+chunks+" bytes="+bytes+" frames="+valid+" checksumErrors="+bad+
   " discardedBytes="+discarded+" bufferedBytes="+partial+" writeCallbacks="+callbacks+
   " firstRX="+(first<0?"none":(first-tx)+"ms")+" maxChunkGap="+largeGap+"ms");
  stage=next;tx=first=last=-1;chunks=bytes=valid=bad=discarded=partial=callbacks=largeGap=0;
  deadline=now+4000;
 }
 boolean control(){return stage==Stage.BEFORE||stage==Stage.AFTER;}
 boolean handles(){return started&&stage!=Stage.DONE;}
 byte[] next(long now,boolean idle){
  if(stage==Stage.DONE)return null;
  if(tx<0){
   if(now>=deadline){abort(now,"Bluetooth busy before "+stage+".");return null;}
   if(stage==Stage.SLOTS && now-beforeReply<SLOT_GAP_MS)return null;
   if(!idle)return null;
   if(stage==Stage.SLOTS)event(now,"Live-to-slot gap="+(now-beforeReply)+"ms, intervening chunks="+gapChunks);
   started=true;tx=now;deadline=now+(control()?3000:6000);
   byte[] data=control()?Engine.request(4):o.send(now,compact);
   event(now,stage+" TX "+hex(data,20)+" timeout="+(deadline-now)+"ms");
   return data;
  }
  if(control()){
   if(now>=deadline)abort(now,stage==Stage.BEFORE?"No live reply before test. Slot request skipped.":"No live reply after test. Link inconclusive. "+result);
   return null;
  }
  o.tick(now);
  if(!o.active){
   if(stage==Stage.IMPORT)change(Stage.DONE,now);
   else{
    result=o.message;ok=o.complete;
    event(now,"Slot result: "+result);
    change(Stage.AFTER,now);o.message="Rechecking live communication…";
   }
  }
  return null;
 }
 void write(long now,int status){
  if(tx>=0)callbacks++;
  event(now,"GATT callback status="+status+(tx<0?" (earlier operation)":" latency="+(now-tx)+"ms"));
 }
 void chunk(long now,String channel,byte[] data){
  if(tx<0){
   if(stage==Stage.SLOTS&&gapChunks++<3)event(now,"During gap RX "+channel+" "+data.length+" B");
   return;
  }
  chunks++;bytes+=data.length;
  if(first<0)first=now;
  if(last>=0)largeGap=Math.max(largeGap,(int)(now-last));
  last=now;
  if(chunks<=6||chunks==7){
   if(chunks==7)event(now,"Further chunks counted only");
   else event(now,stage+" RX "+channel+" "+data.length+" B"+(control()?"":"  "+hex(data,48)));
  }
  if(!control())o.note(data);
 }
 void parserStats(long t,int errors,int noise,int pending){
  bad+=errors;discarded+=noise;partial=pending;
  if(errors>0||noise>0){
   if(bad+discarded<100)event(t,"Parser checksumErrors="+errors+" discarded="+noise+" buffered="+pending);
   if(!control()){
    o.errors+=errors;
    if(stage==Stage.IMPORT&&errors>0)o.finish("Checksum error. No file saved.",false);
   }
  }
 }
 void frame(long now,int cmd,byte[] payload){
  if(tx<0)return;
  valid++;
  if(valid<=5)event(now,fmt("%s valid frame cmd=%02X length=%d delay=%dms",stage,cmd,payload.length,now-tx));
  if(!control()){o.accept(cmd,payload,now);return;}
  if(cmd!=4||payload.length!=199){
   if(valid<=3)event(now,"Unexpected response "+hex(payload,32));
   return;
  }
  partial=0;
  event(now,stage+" live reply OK");
  if(stage==Stage.BEFORE){
   beforeReply=now;
   change(Stage.SLOTS,now);o.deadline=deadline;
   event(now,"Waiting at least "+SLOT_GAP_MS+"ms before requesting slots");
   o.message="Live check passed. Waiting 500 ms…";
  }else{
   change(Stage.DONE,now);
   o.message=ok?result:("Live readings worked before and after. "+(o.packets==0?"No slot notifications arrived.":result));
  }
 }
 void abort(long now,String why){
  if(stage==Stage.DONE)return;
  event(now,why);change(Stage.DONE,now);
  if(o.active)o.finish(why,false);
  else {o.complete=false;o.clear();o.message=why;}
 }
}
