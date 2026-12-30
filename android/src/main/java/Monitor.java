package app.c2link.monitor;
import android.app.*;
import android.bluetooth.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import android.widget.RemoteViews;
import java.io.*;
import java.util.*;
import java.text.SimpleDateFormat;
import static app.c2link.monitor.Engine.*;

public class Monitor extends Service {
 static Monitor live;
 final Offline offline=new Offline();
 boolean testing,saving,wasPaused,verifiedLive;
 long checkedAt;
 String blocked(){
  if(testing)return "Request in progress";
  if(saving)return "Saving CSV…";
  if(e.recording)return "Stop manual recording before testing.";
  if(!running||phase!=6||!verifiedLive||now()-last>2500)return "Wait for live readings from the C2 Pro.";
  return "";
 }
 BleTrial trial;
 int negotiatedMtu;
 String channels="";
 String channel(BluetoothGattCharacteristic c){
  String id=c.getUuid().toString();
  return (id.startsWith("0000")&&id.endsWith("-0000-1000-8000-00805f9b34fb")?id.substring(4,8):id)+"#"+c.getInstanceId();
 }
 void probe(int id){probe(id,false);}
 void probe(int id,boolean compact){
  if(!blocked().isEmpty())return;
  if(id>=0&&(offline.slots[id]==null||now()-checkedAt>120000)){
   offline.clear();offline.message="Check slots again before importing.";return;
  }
  long t=now();
  trial=new BleTrial(offline,id,compact,t);testing=true;wasPaused=e.paused;
  offline.log(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z",Locale.US).format(new Date())+
    " · Android API "+Build.VERSION.SDK_INT+" · "+Build.MANUFACTURER+" "+Build.MODEL);
  offline.log("C2 type 778 · service FFF0 · MTU "+(negotiatedMtu==0?"unknown":negotiatedMtu)+
    " · RSSI "+(rssi==0?"unknown":rssi+" dBm"));
  offline.log("TX "+channel(tx)+" · "+((tx.getProperties()&4)!=0?"without response":"with response")+" · "+channels);
  offline.log("Live "+rates[rate]+" SPS · last valid sample "+(t-last)+"ms ago · paused="+wasPaused+
    " · busy="+busy+" · awaitingReply="+waiting);
  if(!wasPaused)e.pause(now());
  notifyDue=widgetDue=0;
 }
 void cancelProbe(){
  if(!testing)return;
  boolean stream=offline.sent&&offline.selected!=null;
  trial.abort(now(),"Cancelled. No partial file saved.");endProbe();
  if(stream)lost();
 }
 void endProbe(){
  if(!testing)return;
  testing=false;
  if(!wasPaused&&e.paused)e.pause(now());
  verifiedLive=false;waiting=false;next=last=now();notifyDue=widgetDue=0;
  streams.clear();state="Waiting for live data";
  if(offline.complete&&offline.selected==null)checkedAt=now();
  prefs.edit().putString("testReport",offline.report()).apply();
  if(offline.complete&&offline.selected!=null)saveImport(new Offline.Transfer(offline));
 }
 void probeTick(long t){
  byte[] data=trial.next(t,!busy&&!waiting);
  if(trial.stage==BleTrial.Stage.DONE){
   boolean reconnect=offline.sent&&!offline.complete&&offline.selected!=null;
   endProbe();if(reconnect)lost();return;
  }
  if(data!=null){
   streams.clear();busy=true;
   int code=g.writeCharacteristic(tx,data,(tx.getProperties()&4)!=0?1:2);
   trial.event(now(),"Android write submission="+code);
   if(code!=0)lost();
  }
 }
 static String storeImport(Context context, Offline.Transfer transfer,String source){
  return storeImport(context,transfer,source,false);
 }
 static synchronized String storeImport(Context context, Offline.Transfer transfer,String source,boolean verifyOnly){
  File dir=Exports.folder(context);
  SharedPreferences prefs=context.getSharedPreferences("c2",0);
   File tmp=null;
   String result;
   try{
    String key="import:"+transfer.fingerprint();
    String old=prefs.getString(key,"");
    String meter=fmt("%.6f Wh    ·    %.3f mAh",transfer.slot.mwh/1000.,transfer.slot.mah);
    {
     tmp=File.createTempFile("offline-",".part",dir);
     Totals totals;
     try(Writer w=new BufferedWriter(new OutputStreamWriter(new FileOutputStream(tmp),"UTF-8"))){
      totals=transfer.write(w);
     }
     String baseId=null;
     if(tmp.length()<=16L*1024*1024){
      String id=CsvWire.INSTANCE.validate(java.nio.file.Files.readAllBytes(tmp.toPath()),true);
      baseId=id;
      File existing=ImportLibrary.find(tmp,prefs,id,prefs.getString("usbMatch:"+id,old));
      if(existing!=null){
       String match=existing.getName();
       prefs.edit().putString(key,match).putString("usbMatch:"+id,match).putString("meter:"+match,meter).apply();
       return "This recording is already in History.";
      }
     }
     if(verifyOnly)return "No identical recording found. Nothing imported.";
     String stamp=new SimpleDateFormat("yyyyMMdd-HHmmss-SSS",Locale.US).format(new Date());
     File dest=new File(dir,"C2-Recording-"+stamp+".csv");
     if(dest.exists()||!tmp.renameTo(dest))throw new IOException();
     String label=transfer.slot.name()+" · "+source;
     SharedPreferences.Editor edit=prefs.edit().putString(key,dest.getName()).putString("meter:"+dest.getName(),meter).putString("label:"+dest.getName(),label);
     if("USB".equals(source))edit.putInt("usbSlot:"+dest.getName(),transfer.slot.id+1)
          .putLong("usbTime:"+dest.getName(),System.currentTimeMillis());
     if(baseId!=null){
      String sync="sync:"+dest.getName(),revision=dest.length()+"-"+dest.lastModified();
      edit.putString(sync,baseId).putString("stamp:"+sync,revision).putBoolean("usb:"+sync,true)
          .putString("imported:"+sync,revision).putString("usbMatch:"+baseId,dest.getName());
     }
     edit.apply();
     Synology.INSTANCE.committed();
     result=label+fmt(" saved in History. Estimated %.6f Wh from %,d samples.",totals.wh,totals.count);
    }
   }catch(IOException|RuntimeException ex){
    result="Import failed. "+(ex instanceof IOException && ex.getMessage()!=null && ex.getMessage().startsWith("Matching samples")?ex.getMessage():"Check storage or copy the report.");
   }finally{if(tmp!=null&&tmp.exists())tmp.delete();}
   return result;
 }
 void saveImport(Offline.Transfer transfer){
  saving=true;offline.message="Converting samples for History…";
  new Thread(()->{
   String result=storeImport(this,transfer,"BLE test");
   String msg=result;
   h.post(()->{saving=false;offline.message=msg;prefs.edit().putString("testReport",offline.report()).apply();});
  },"C2 import").start();
 }

 static UUID uuid(String id){return UUID.fromString("0000"+id+"-0000-1000-8000-00805f9b34fb");}
 static long now(){return SystemClock.elapsedRealtime();}
 Handler h=new Handler(Looper.getMainLooper());
 SharedPreferences prefs;
 NotificationManager nm;
 PowerManager.WakeLock lock;
 Engine e=new Engine();
 boolean running,known,busy,waiting;
 String address="",state="Scan for your C2 Pro",error="";
 long replyMs=-1,pollRetries;
 // Service-thread only. Deliberately exclude addresses, device names, sample values and payloads.
 final ArrayDeque<String> events=new ArrayDeque<>();
 long polls,replies,checksumErrors,linkErrors,retryBase;
 void event(String summary){
  if(events.size()>=600)events.removeLast();
  events.addFirst(now()+" ms  "+summary+"  RSSI "+(rssi==0?"—":rssi+" dBm"));
 }
 void clearEvents(){events.clear();polls=replies=checksumErrors=linkErrors=0;retryBase=pollRetries;}
 String diagnostics(){
  return "C2 Link · Bluetooth diagnostics\n"+(running?(phase==6?"Connected":"Connecting"):"Disconnected")+
    " · "+rates[rate]+" SPS requested · "+fmt("%.2f SPS received",e.sps())+
    "\n"+polls+" polls · "+replies+" replies · "+(pollRetries-retryBase)+" retries"+
    "\n"+checksumErrors+" checksum failures · "+linkErrors+" link errors"+
    "\nSession · "+e.excludedIntervals+" excluded intervals · "+e.breaks+" link losses"+
    "\nLast response · "+(replyMs<0?"—":replyMs+" ms")+
    "\nNewest first · milliseconds since boot\n"+String.join("\n",events);
 }
 int retry,rssi,rate,phase;
 long next,last,rssiDue,notifyDue,widgetDue,deadline,renew,alertDue,sent;
 BluetoothGatt g;
 BluetoothGattCharacteristic tx;
 ArrayDeque<BluetoothGattCharacteristic> subs=new ArrayDeque<>();
 Map<Integer,Parser> streams=new HashMap<>();
 final ActivityGate gate=new ActivityGate();
 AutomaticCsv archive;
 String protectedRecording="";
 boolean restorePending;
 long lastReading,lastReadingWall;
 boolean refreshable(){return running&&!testing&&phase==6&&!busy&&!waiting&&g!=null;}
 void refreshPower(){if(refreshable())next=0;}
 void checkpoint(){
  if(!gate.active||gate.failed)return;
  try{archive.checkpoint(true);}catch(IOException ex){gate.failed=true;}
 }
 public void onTaskRemoved(Intent root){checkpoint();if(running&&!prefs.getBoolean("background",true))stop("Disconnected");super.onTaskRemoved(root);}
 // Check long CSVs away from the main/Bluetooth callback thread. The worker
 // owns a separate writer until the meter, gate and service are rechecked.
 private void recoverAutomatic(BluetoothGatt link){
  phase=7;state="Checking interrupted recording";
  AutomaticCsv candidate=new AutomaticCsv(Exports.folder(this));
  candidate.owner=address;candidate.boot=archive.boot;
  File temp=new File(getCacheDir(),"recovery-"+UUID.randomUUID()+".tmp");
  Handler completion=new Handler(Looper.getMainLooper());
  new Thread(()->{
   try{
    Engine loaded=candidate.restore(now(),temp);
    completion.post(()->finishRecovery(link,candidate,loaded,temp,false));
   }catch(IOException|RuntimeException ex){
    completion.post(()->finishRecovery(link,candidate,null,temp,true));
   }
  },"C2 recovery").start();
 }
 private void finishRecovery(BluetoothGatt link,AutomaticCsv candidate,Engine previous,File temp,boolean failed){
  try{
   if(link!=g||phase!=7||!running||!address.equals(candidate.owner))return;
   phase=5;state="C2 identified";next=0;
   if(!restorePending||!armed()||e.recording)return;
   restorePending=false;
   if(failed)throw new IOException();
   if(previous==null||!candidate.file.getName().equals(archive.protectedName())){
    archive.forget();protectedRecording="";
    error="Could not verify the interrupted recording. Original file kept.";
    return;
   }
   File cache=new File(getCacheDir(),"latest-session.tmp");
   java.nio.file.Files.move(temp.toPath(),cache.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
   session.out=new FileOutputStream(cache,true);session.file=cache;session.temporary=true;
   candidate.finalized=Synology.INSTANCE::committed;archive=candidate;protectedRecording="";
   boolean paused=e.paused;
   e=previous;if(paused)e.pause(now());
   gate.active=true;gate.previous=gate.power=e.previous;
   error="Recovered automatic recording · interruption excluded";
  }catch(IOException ex){gate.failed=true;error="Automatic recovery failed. Check storage.";}
  finally{
   if(archive!=candidate)try{candidate.detach();}catch(IOException ignored){}
   if(temp.exists())temp.delete();
  }
 }
 private void acceptLive(Sample a)throws IOException{
  e.signal=rssi;e.accept(a,last);
  if(a.split&&e.all.count>1)event("Excluded interval");
  if(armed()&&!e.recording&&!gate.failed){
   Engine before=e;
   try{
    e=gate.update(e,last-e.removed,activityPolicy(),archive);
    if(gate.active){archive.clockOffset=e.removed;archive.checkpoint(before!=e||a.split);}
   }catch(IOException ex){gate.failed=true;}
   if(before!=e){
    session.close();session=new Log();notifyDue=widgetDue=0;
    if(gate.active){
     File cache=new File(getCacheDir(),"latest-session.tmp");
     java.nio.file.Files.copy(archive.file.toPath(),cache.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
     session.file=cache;session.temporary=true;session.out=new FileOutputStream(cache,true);
     return;
    }
   }
  }
  if(e.recording)record.append("Recording",e.rec.row(a));
  session.append("Session",e.all.row(a));
 }

 boolean manualHold;
 static void initializeMode(SharedPreferences p){
  if(!p.contains("ActivityEnabled"))p.edit().putBoolean("ActivityEnabled",!p.contains("target")&&!p.contains("started")).apply();
 }
 boolean detecting(){return prefs.getBoolean("ActivityEnabled",true);}
 boolean armed(){return !manualHold;}
 ActivityGate.Policy activityPolicy(){
  ActivityGate.Policy p=new ActivityGate.Policy();
  if(!detecting()){p.threshold=-1;p.confirm=0;p.before=600000;return p;}
  p.threshold=Double.parseDouble(prefs.getString("Threshold","0.1"));
  p.confirm=prefs.getInt("Confirm",3)*1000L;p.timeout=prefs.getInt("Timeout",120)*1000L;
  p.before=prefs.getInt("Before",5)*1000L;p.after=prefs.getInt("After",5)*1000L;
  p.discard=!prefs.getBoolean("KeepIdle",false);
  return p;
 }
 boolean finishActivity(){
  try{gate.end(activityPolicy(),archive);return true;}
  catch(IOException ex){return false;}
 }
 boolean arm(boolean enabled){
  if(e.recording||gate.failed||restorePending)return false;
  if(manualHold)clearSession(false);
  manualHold=false;
  prefs.edit().putBoolean("ActivityEnabled",enabled).apply();notifyDue=0;
  if(error.startsWith("Free storage"))error="";return true;
 }
 String activityStatus(){
  if(gate.failed)return gate.overflow?"Buffer full · Stop and rearm":"Save failed · Free storage and retry";
  if(e.recording)return "";
  if(!armed())return "Monitoring only";
  if(e.paused)return "Paused";
  if(!running)return "";
  if(phase!=6||!fresh())return status();
  String label=gate.active?(gate.remaining>0?fmt("Idle · %02d:%02d",gate.remaining/60,gate.remaining%60):(detecting()?"Recording · ":"Continuous · ")+duration(e.all.elapsed)):
    "Waiting for activity";
  return archive.file==null?label:label+fmt(" · Saved %.6f Wh",archive.totals.wh);
 }
 File exportSession()throws IOException{
  if(!session.temporary)return session.file;
  String stamp=new SimpleDateFormat("yyyyMMdd-HHmmss-SSS",Locale.US).format(new Date());
  File snapshot=new File(Exports.folder(this),"C2-Session-"+stamp+".csv");
  java.nio.file.Files.copy(session.file.toPath(),snapshot.toPath());
  Synology.INSTANCE.committed();return snapshot;
 }
 Log session=new Log(),record=new Log();
 class Log {
  File file; FileOutputStream out; boolean temporary;
  void append(String kind,String row)throws IOException{
   if(out==null){
    String stamp=new SimpleDateFormat("yyyyMMdd-HHmmss-SSS",Locale.US).format(new Date());
    temporary=kind.equals("Session");
    file=temporary?new File(getCacheDir(),"latest-session.tmp"):new File(Exports.folder(Monitor.this),"C2-"+kind+"-"+stamp+".csv");
    if(!temporary&&!file.createNewFile()){file=null;throw new IOException();}
    out=new FileOutputStream(file);out.write(HEADER.getBytes("UTF-8"));
   }
   out.write(row.getBytes("UTF-8"));
  }
  void close(){try{if(out!=null){out.close();if(!temporary)Synology.INSTANCE.committed();}}catch(IOException ex){error="Could not close CSV";}out=null;}
 }
 public IBinder onBind(Intent i){return new Binder();}
 public void onCreate(){
  super.onCreate();archive=new AutomaticCsv(Exports.folder(this));protectedRecording=archive.protectedName();live=this;prefs=getSharedPreferences("c2",0);initializeMode(prefs);rate=prefs.getInt("rate",0);
  Synology.INSTANCE.start(this);archive.finalized=Synology.INSTANCE::committed;
  nm=getSystemService(NotificationManager.class);
  nm.createNotificationChannel(new NotificationChannel("meter","Live readings",NotificationManager.IMPORTANCE_LOW));
  nm.createNotificationChannel(new NotificationChannel("limits","Threshold alerts",NotificationManager.IMPORTANCE_HIGH));
  lock=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"C2Link:Monitoring");
  lock.setReferenceCounted(false);
 }
 boolean fresh(){return running&&phase==6&&!e.paused&&e.latest!=null&&!e.cut&&now()-last<=1500;}
 String status(){if(testing)return "Checking device recordings";return phase==6&&now()-last>1500?"Waiting for data":state;}
 static String noticeDuration(long elapsed){
  long t=Math.max(0,elapsed/1000);
  if(t>=3600)return fmt("%dh%02dm%02ds",t/3600,t/60%60,t%60);
  return t>=60?fmt("%dm%02ds",t/60,t%60):t+"s";
 }
 Notification notice(){
  Notification.Builder builder=new Notification.Builder(this,"meter").setSmallIcon(R.drawable.bolt);
  boolean current=fresh();
  boolean automatic=armed()&&gate.active&&gate.remaining==0&&!gate.failed;
  if(current&&!testing&&(e.recording||automatic)){
   // Only the expanded body is custom. Android owns the header, actions and compact view.
   Totals session=e.recording?e.rec:e.all;
   String mode=e.recording?"Manual":detecting()?"Recording":"Continuous";
   String power=fmt("%.3f W",e.latest.v[2]);
   String voltage=fmt("%.4f V",e.latest.v[0]);
   String amps=fmt("%.4f A",e.latest.v[1]);
   boolean saved=!e.recording&&archive.file!=null;
   String energy=e.recording?fmt("%.5f Wh",session.wh):fmt("%.6f Wh",saved?archive.totals.wh:session.wh);
   RemoteViews body=new RemoteViews(getPackageName(),R.layout.live_recording);
   body.setTextViewText(R.id.live_power,power);
   body.setTextViewText(R.id.live_energy,energy);
   body.setContentDescription(R.id.live_energy,(saved?"Saved energy ":"Session energy ")+energy);
   body.setTextViewText(R.id.live_voltage,voltage);
   body.setTextViewText(R.id.live_current,amps);
   builder.setShowWhen(false).setSubText(mode+" · "+noticeDuration(session.elapsed))
    .setContentTitle(power).setContentText(voltage+" · "+amps+" · "+energy)
    .setStyle(new Notification.DecoratedCustomViewStyle()).setCustomBigContentView(body);
  }else{
   builder.setContentTitle(current?fmt("%.4f V    %.4f A    %.3f W",e.latest.v[0],e.latest.v[1],e.latest.v[2]):status())
    .setContentText(e.recording?(e.paused?"Paused":"Manual")+fmt(" · %.5f Wh · %s",e.rec.wh,duration(e.rec.elapsed)):activityStatus());
  }
  if(e.paused||prefs.getBoolean("AdvancedRecording",false))
   builder.addAction(new Notification.Action.Builder((android.graphics.drawable.Icon)null,e.paused?"Resume":"Pause",PendingIntent.getService(this,5,
    new Intent(this,Monitor.class).setAction(e.paused?"resume":"pause"),PendingIntent.FLAG_IMMUTABLE)).build());
  return builder
   .addAction(new Notification.Action.Builder((android.graphics.drawable.Icon)null,"Disconnect",PendingIntent.getService(this,6,
    new Intent(this,Monitor.class).setAction("disconnect"),PendingIntent.FLAG_IMMUTABLE)).build())
   .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(MeterWidget.launch(this)).build();
 }
 void remember(){prefs.edit().putBoolean("rec",e.recording).putBoolean("pause",e.paused).putBoolean("started",running).putString("target",address).apply();}
 public int onStartCommand(Intent intent,int flags,int id){
  if(intent!=null&&intent.getAction()!=null){
   if(!running){stopSelf();return START_NOT_STICKY;}
   if("disconnect".equals(intent.getAction())){stop("Disconnected");return running?START_STICKY:START_NOT_STICKY;}
   if((e.paused?"resume":"pause").equals(intent.getAction()))pause();
   return START_STICKY;
  }
  if(running)return START_STICKY;
  boolean recover=intent==null;
  String a=recover?prefs.getString("target",""):intent.getStringExtra("meter");
  if((recover&&(!prefs.getBoolean("started",false)||!prefs.getBoolean("background",true)))||!BluetoothAdapter.checkBluetoothAddress(a)||checkSelfPermission("android.permission.BLUETOOTH_CONNECT")!=0){stopSelf();return START_NOT_STICKY;}
  if(!recover&&!a.equals(address))clearSession(false);
  address=a;known=a.equals(prefs.getString("last",""));state="Connecting";retry=0;next=0;
  archive.owner=a;archive.boot=android.provider.Settings.Global.getInt(getContentResolver(),android.provider.Settings.Global.BOOT_COUNT,-1);
  restorePending=recover&&armed()&&known&&!prefs.getBoolean("rec",false);
  if(!restorePending)try{archive.forget();protectedRecording="";}catch(IOException ex){error="Could not clear recovery marker";stopSelf();return START_NOT_STICKY;}
  if(recover){
   if(prefs.getBoolean("rec",false)){manualHold=true;e.start();}
   if(prefs.getBoolean("pause",false))e.pause(now());
   error="Android restarted monitoring. Earlier files are in History.";
  }
  running=true;Synology.INSTANCE.serviceChanged();
  try{startForeground(10,notice(),ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);}
  catch(RuntimeException ex){stop("Open the app and reconnect");return START_NOT_STICKY;}
  remember();tick.run();return START_STICKY;
 }
 void toggleRecord(){
  if(testing)return;
  if(e.recording){record.close();e.recording=false;manualHold=true;}
  else{
   if(gate.failed||e.paused||restorePending||!finishActivity())return;
   clearSession(false);manualHold=true;
   record=new Log();e.start();
  }
  remember();notifyDue=widgetDue=0;
 }
 void pause(){if(testing)return;checkpoint();e.pause(now());if(!e.paused)prefs.edit().putBoolean("hold",false).apply();remember();notifyDue=widgetDue=0;}
 void reset(){if(testing||e.recording||!finishActivity())return;
  if(restorePending)try{archive.forget();protectedRecording="";}catch(IOException ex){error="Could not reset recovery";return;}
  restorePending=false;manualHold=false;prefs.edit().putBoolean("hold",false).apply();clearSession(false);}
 void clearSession(boolean hold){session.close();record.close();session=new Log();record=new Log();e=Engine.empty(hold,now());error="";remember();notifyDue=widgetDue=0;}
 void closeGatt(){
  if(testing){trial.abort(now(),"Link closed. Transfer interrupted.");endProbe();}
  negotiatedMtu=0;channels="";
  verifiedLive=false;offline.clear();
  BluetoothGatt old=g;g=null;phase=0;rssi=0;busy=waiting=false;tx=null;streams.clear();subs.clear();e.cut=true;
  try{if(old!=null)old.close();}catch(RuntimeException ignore){}
 }
 void release(){h.removeCallbacksAndMessages(null);closeGatt();if(lock.isHeld())lock.release();renew=0;}
 void stop(String reason){
  if(!finishActivity()){error="Free storage and retry the automatic save before disconnecting.";return;}
  restorePending=false;protectedRecording="";lastReading=0;
  try{archive.forget();}catch(IOException ex){error="Failed to retire recovery marker";return;}
  running=false;Synology.INSTANCE.serviceChanged();manualHold=false;release();state=reason;
  record.close();e.recording=false;if(e.paused&&!prefs.getBoolean("hold",false))e.pause(now());remember();
  stopForeground(STOP_FOREGROUND_REMOVE);MeterWidget.refresh(this,null);stopSelf();
 }
 public void onDestroy(){checkpoint();try{archive.detach();}catch(IOException ignored){}live=null;Synology.INSTANCE.serviceChanged();release();session.close();record.close();MeterWidget.refresh(this,null);super.onDestroy();}
 void lost(){
  linkErrors++;event("Link unavailable · phase "+phase);
  if(verifiedLive&&!testing&&running){
   e.breaks++;e.linkLost=!e.paused;
   if(prefs.getBoolean("disconnectAlert",false))try{
    nm.notify(30,new Notification.Builder(this,"limits").setSmallIcon(R.drawable.bolt)
      .setContentTitle("C2 Pro disconnected").setContentText("Retrying the Bluetooth connection.")
      .setAutoCancel(true).setContentIntent(MeterWidget.launch(this)).build());
   }catch(SecurityException ignored){}
  }
  replyMs=-1;
  checkpoint();closeGatt();
  if(!known&&!e.recording&&retry>=2){stop("No response. Disconnect other clients and scan again.");return;}
  next=now()+Math.min(8000,500L<<Math.min(4,retry++));state="Reconnecting · attempt "+retry;widgetDue=0;
 }
 void discover(){phase=2;deadline=now()+9000;if(!g.discoverServices())lost();}
 void subscribe(){
  if(subs.isEmpty()){phase=4;state="Checking device type";deadline=now()+5000;send(0);return;}
  BluetoothGattCharacteristic c=subs.remove();
  BluetoothGattDescriptor d=c.getDescriptor(uuid("2902"));
  if(!g.setCharacteristicNotification(c,true)||g.writeDescriptor(d,(c.getProperties()&16)!=0?BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE:BluetoothGattDescriptor.ENABLE_INDICATION_VALUE)!=0)lost();
 }
 BluetoothGattCallback cb=new BluetoothGattCallback(){
  public void onConnectionStateChange(BluetoothGatt b,int code,int s){
   if(b!=g)return;
   if(code!=0||s==0){if(testing)trial.event(now(),"GATT state="+s+" status="+code);lost();return;}
   if(s==2){phase=1;deadline=now()+2000;state="Discovering services";if(!b.requestMtu(247))discover();}
  }
  public void onMtuChanged(BluetoothGatt b,int mtu,int status){if(b==g&&status==0)negotiatedMtu=mtu;if(b==g&&phase==1)discover();}
  public void onServicesDiscovered(BluetoothGatt b,int code){
   if(b!=g||phase!=2)return;
   BluetoothGattService svc=b.getService(uuid("fff0"));
   if(code!=0||svc==null){lost();return;}
   for(BluetoothGattCharacteristic c:svc.getCharacteristics()){
    channels+=fmt("%s flags=%02X ",channel(c),c.getProperties());
    if(tx==null&&(c.getProperties()&12)!=0)tx=c;
    if((c.getProperties()&48)!=0&&c.getDescriptor(uuid("2902"))!=null)subs.add(c);
   }
   if(tx==null||subs.isEmpty()){stop("Missing C2 characteristics");return;}
   phase=3;deadline=now()+9000;subscribe();
  }
  public void onDescriptorWrite(BluetoothGatt b,BluetoothGattDescriptor d,int status){
   if(b!=g||phase!=3)return;if(status!=0)lost();else subscribe();
  }
  public void onCharacteristicWrite(BluetoothGatt b,BluetoothGattCharacteristic c,int status){
   if(b!=g)return;busy=false;if(testing)trial.write(now(),status);if(status!=0)lost();
  }
  public void onReadRemoteRssi(BluetoothGatt b,int value,int status){
   if(b==g){busy=false;rssi=status==0&&value>=-127&&value<=0?value:0;}
  }
  public void onCharacteristicChanged(BluetoothGatt b,BluetoothGattCharacteristic c,byte[] data){
   if(b!=g)return;
   Parser parser=streams.computeIfAbsent(c.getInstanceId(),k->new Parser());
   int errors=parser.errors,noise=parser.discarded;
   boolean captured=testing&&trial.handles();
   if(captured)trial.chunk(now(),channel(c),data);
   parser.feed(data,(cmd,p)->{
    if(captured){trial.frame(now(),cmd,p);return;}
    if(b!=g)return;
    if(phase==4&&cmd==0){
     if(p.length<2||read(p,0)!=778){stop("Incompatible device · expected C2");return;}
     if(restorePending&&armed()&&!protectedRecording.isEmpty()){recoverAutomatic(b);return;}
     restorePending=false;
     phase=5;state="C2 identified";next=0;
    }else if(phase==6&&cmd==4&&waiting){
     Sample a=Sample.parse(p);if(a==null){stop("Unsupported C2 firmware");return;}
     lastReading=last=now();lastReadingWall=System.currentTimeMillis();if(waiting)replyMs=last-sent;verifiedLive=true;waiting=false;state="Live";retry=0;
     replies++;
     if(replies==1||replies%60==0||replyMs>500)event("Reply "+replies+" after "+replyMs+" ms");
     if(!known){known=true;prefs.edit().putString("last",address).apply();}
     if(e.paused)return;
     if(e.latest!=null&&last-e.removed<=e.previous)return;
     try{acceptLive(a);}catch(IOException ex){error="CSV write failed. Check storage and reset the session.";stop("Storage error");}
    }
   });
   if(!captured && parser.errors>errors){
    checksumErrors+=parser.errors-errors;event("Checksum failure");
   }
   if(captured&&trial.tx>=0){
    int pending=0;for(Parser v:streams.values())pending+=v.used;
    trial.parserStats(now(),parser.errors-errors,parser.discarded-noise,pending);
   }
  }
 };
 void send(int id){
  busy=true;
  if(g.writeCharacteristic(tx,request(id),(tx.getProperties()&4)!=0?1:2)!=0)lost();
 }
 void work(long t){
  if(g==null){
   if(t<next)return;
   BluetoothAdapter a=getSystemService(BluetoothManager.class).getAdapter();
   if(a==null||!a.isEnabled()){state="Turn Bluetooth on";next=t+2000;return;}
   deadline=t+15000;state=retry==0?"Connecting":"Reconnecting · attempt "+retry;
   g=a.getRemoteDevice(address).connectGatt(this,false,cb,BluetoothDevice.TRANSPORT_LE,BluetoothDevice.PHY_LE_1M_MASK,h);
   if(g==null)lost();return;
  }
  if(phase<6&&t>=deadline){if(phase==1)discover();else lost();return;}
  if(phase==5&&!busy){
   if(next==0){next=t+350;send(1);}
   else if(t>=next){phase=6;last=t;rssiDue=t+300;next=t;state="Waiting for data";}
  }
  if(phase!=6)return;
  if(testing){probeTick(t);return;}
  if(t-last>8000){lost();return;}
  if(busy)return;
  if(t>=next&&(!waiting||t-sent>=750)){
   polls++;
   if(waiting){pollRetries++;event("Retry after "+(t-sent)+" ms");}
   waiting=true;sent=t;next+=periods[rate];if(next<t+periods[rate]/2)next=t+periods[rate];send(4);
  }else if(t>=rssiDue&&!waiting){busy=g.readRemoteRssi();rssiDue=t+1500;}
 }
 boolean[] latched=new boolean[4];
 void check(int i,boolean hit,String msg){
  if(hit&&!latched[i])nm.notify(20+i,new Notification.Builder(this,"limits").setSmallIcon(R.drawable.bolt).setContentTitle("C2 Link").setContentText(msg).setAutoCancel(true).setContentIntent(MeterWidget.launch(this)).build());
  latched[i]=hit;
 }
 void alerts(){
  int b=getSystemService(BatteryManager.class).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
  float lo=prefs.getFloat("lo",0),hi=prefs.getFloat("hi",0),w=prefs.getFloat("w",0),a=prefs.getFloat("a",0);
  check(0,lo>0&&b>=0&&b<=lo,"Phone battery low · "+b+"%");
  check(1,hi>0&&b>=hi,"Phone battery reached "+b+"%");
  if(fresh()){
   double[] v=e.latest.v;
   check(2,w>0&&v[2]>=w,fmt("Power high · %.3f W",v[2]));
   check(3,a>0&&v[1]<=a,fmt("Current low · %.4f A",v[1]));
  }
 }
 Runnable tick=new Runnable(){public void run(){
  if(!running)return;
  long t=now();
  if(t>=renew){lock.acquire(600000);renew=t+300000;}
  try{work(t);}catch(SecurityException ex){stop("Allow Nearby Devices");}catch(RuntimeException ex){if(testing)trial.event(now(),"GATT error "+ex.getClass().getSimpleName());lost();}
  if(!running)return;
  if(t>=notifyDue){nm.notify(10,notice());notifyDue=t+1100;}
  if(t>=widgetDue){MeterWidget.refresh(Monitor.this,Monitor.this);widgetDue=t+3000;}
  if(t>=alertDue){alerts();alertDue=t+1000;}
  h.postDelayed(this,testing?40:g==null?400:phase==6&&!busy&&!waiting?Math.max(5,Math.min(100,next-now())):25);
 }};
}
