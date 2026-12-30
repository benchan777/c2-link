package app.c2link.monitor;
import android.app.*;
import android.content.*;
import android.hardware.usb.*;
import android.os.*;


import java.io.*;
import static app.c2link.monitor.Home.*;
import static app.c2link.monitor.Engine.*;

final class UsbRecords {
 final Home h;
 final KmModel meters;
 String source;

 final UsbManager manager;
 final String action="app.c2link.monitor.USB_"+java.util.UUID.randomUUID();
 String status="Connect the PC port using a USB data cable.";
 float progress=-1;
 boolean saving;
 String report="";
 String version(){
  try{return h.getPackageManager().getPackageInfo(h.getPackageName(),0).versionName;}
  catch(android.content.pm.PackageManager.NameNotFoundException ex){return "";}
 }
 UsbDevice waiting;
 byte[] selection;
 UsbProtocol list;
 boolean busy,closed;
 volatile boolean stopped;
 final BroadcastReceiver receiver=new BroadcastReceiver(){
  public void onReceive(Context c,Intent i){
   if(closed||!action.equals(i.getAction())||waiting==null)return;
   UsbDevice d=waiting;waiting=null;
   if(manager.hasPermission(d))start(d);
   else finish("USB permission was denied. Tap Check slots to retry.",null);
  }
 };
 UsbRecords(Home h){
  meters=new androidx.lifecycle.ViewModelProvider(h).get(KmModel.class);
  this.h=h;manager=h.getSystemService(UsbManager.class);
 }
 void show(){
  h.registerReceiver(receiver,new IntentFilter(action),Context.RECEIVER_NOT_EXPORTED);
  if(manager!=null)try{
   for(UsbDevice device:manager.getDeviceList().values())if(matches(device)){
    if(manager.hasPermission(device))request(-1);
    else status="C2 Pro detected. Tap Check slots to grant USB access.";
    break;
   }
  }catch(RuntimeException ignored){status="Tap Check slots to retry USB detection.";}
 }
 void close(){closed=stopped=true;waiting=null;h.unregisterReceiver(receiver);h.routes.setTransferring(false);}
 void cancel(){stopped=true;if(waiting!=null){waiting=null;finish("Cancelled.",null);}}
 void refresh(){h.routes.setTransferring(busy);}
 void finish(String message,UsbProtocol result){
  if(closed)return;
  meters.updateC2();
  meters.setC2Count(result!=null && meters.getC2().size()==1 && meters.getC2().contains(source)?result.found:null);
  int completed=active;
  failed=result==null&&!stopped;
  if(result!=null && completed>=0 && mode!=Mode.EXPORT && mode!=Mode.BATCH)completedSlot=completed;
  busy=saving=false;list=result;status=message;active=-1;refresh();
  if(mode==Mode.BATCH){
   if(result==null||stopped){
    status=batchResult+"Slot "+(completed+1)+" · "+message+(completed==0?" · Slot 2 not started":"");
    queued=null;return;
   }
   message=message.contains("already")?"already saved":"imported";
  }
  if(mode==Mode.BATCH && !stopped && result!=null && queued!=null){
   boolean unchanged=java.util.Arrays.equals(queued,result.metadata[1]);
   queued=null;batchResult="Slot 1 · "+message+"\n";
   if(unchanged)request(1,Mode.BATCH);
   else status=batchResult+"Slot 2 changed. Refresh before importing.";
  }else if(mode==Mode.BATCH && !batchResult.isEmpty())status=batchResult+"Slot 2 · "+message;
 }
 static boolean matches(UsbDevice d){
  return d.getVendorId()==0x2e88&&d.getProductId()==0xc2c2||
         d.getVendorId()==0x2e3c&&d.getProductId()==0x5780;
 }
 enum Mode { OPEN, IMPORT, EXPORT, BATCH, VERIFY }
 int completedSlot=-1;
 boolean failed;
 int active=-1;
 Mode mode;
 byte[] queued;
 String batchResult="";
 void request(int id){request(id,Mode.OPEN);}
 void request(int id,Mode operation){
  if(busy)return;
  if(id>=0&&(list==null||list.metadata[id]==null))return;
  completedSlot=-1;failed=false;active=id;mode=operation;
  if(operation==Mode.BATCH&&id==0){queued=list.metadata[1];batchResult="";}
  else if(operation!=Mode.BATCH){queued=null;batchResult="";}
  selection=id<0?null:list.metadata[id];
  if(id<0)list=null;
  report="C2 Link "+version()+" · USB offline recordings\n";
  busy=true;stopped=false;progress=-1;refresh();
  try{
   if(manager==null){finish("USB host mode is unavailable.",null);return;}
   UsbDevice target=null;
   for(UsbDevice d:manager.getDeviceList().values()){
    if(!matches(d))continue;
    if(target!=null){finish("Connect only one C2 Pro.",null);return;}
    target=d;
   }
   if(target==null){report+="No matching USB device.";finish("C2 Pro not found. Check the PC port, data cable and phone’s USB host mode.",null);return;}
   source=target.getDeviceName();
   if(manager.hasPermission(target)){start(target);return;}
   status="Allow C2 Link to use the USB device.";
   waiting=target;
   manager.requestPermission(target,PendingIntent.getBroadcast(h,0,new Intent(action).setPackage(h.getPackageName()),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_ONE_SHOT));
  }catch(RuntimeException e){waiting=null;finish("Unable to access USB. Reconnect the meter.",null);}
 }
 void start(UsbDevice device){
  status="Connecting over USB…";
  new Thread(()->{
   UsbProtocol reader=new UsbProtocol(version());
   String message;boolean ok=false;
   try{
    Offline.Transfer t=read(device,reader);
    if(stopped)throw new IOException("Cancelled.");
    if(t==null)message=reader.found==0?"No saved recordings.":reader.found==1?"One recording found.":"Two recordings found.";
    else if(mode==Mode.EXPORT){
     File out=File.createTempFile("C2-Slot-"+(t.slot.id+1)+"-", ".csv",h.getCacheDir());
     try(Writer w=new BufferedWriter(new OutputStreamWriter(new FileOutputStream(out),"UTF-8"))){t.write(w);}
     catch(IOException e){out.delete();throw e;}
     h.h.post(()->{if(!closed&&!h.isDestroyed())h.saveCSV(out);else out.delete();});
     message="Choose a destination for the standalone CSV.";
    }else{
     h.h.post(()->{if(!closed){status="Verifying samples…";saving=true;progress=-1;}});
     message=Monitor.storeImport(h.getApplicationContext(),t,"USB",mode==Mode.VERIFY);
     if(mode==Mode.VERIFY && !message.contains("already")){
      final String outcome=message;
      h.h.post(()->{report=reader.report.toString();finish(outcome,reader);completedSlot=-1;failed=true;});
      return;
     }
     if(message.startsWith("Import failed"))throw new IOException(message);
     String saved=h.prefs.getString("import:"+t.fingerprint(),"");
     File imported=new File(Exports.folder(h),saved);
     if(!imported.isFile())throw new IOException("Local copy unavailable. Refresh and retry.");
     String key="slot.last."+t.slot.id;
     h.prefs.edit().putString(key,saved).putString(key+".meta",Offline.hex(selection,21))
       .putString(key+".digest",ImportLibrary.fingerprint(imported)).apply();
     if(mode!=Mode.BATCH)message=message.contains("already")?"Already saved · Verified · No duplicate added":fmt("Imported and verified · %,d samples",t.slot.n);
     if(mode==Mode.OPEN){
      final String receipt=message;h.h.post(()->{if(!closed)h.say(receipt);});
      h.h.post(()->{if(!closed&&!h.isDestroyed()){h.history();h.routes.graph(imported);}});
     }
    }
    ok=true;
   }catch(IOException ex){message=ex.getMessage();}
   catch(RuntimeException ex){reader.log(ex.getClass().getSimpleName());message="USB access failed. Reconnect the meter.";}
   final String result=message;final boolean success=ok;
   reader.log(result);
   h.h.post(()->{report=reader.report.toString();finish(result,success?reader:null);});
  },"C2 USB reader").start();
 }
 Offline.Transfer read(UsbDevice d,UsbProtocol reader)throws IOException{
  reader.log(fmt("Android %d · %04X:%04X",Build.VERSION.SDK_INT,d.getVendorId(),d.getProductId()));
  for(int i=0;i<d.getInterfaceCount();i++){
   UsbInterface intf=d.getInterface(i);
   if(intf.getId()!=0||intf.getAlternateSetting()!=0)continue;
   UsbEndpoint in=null,out=null;
   for(int j=0;j<intf.getEndpointCount();j++){
    UsbEndpoint ep=intf.getEndpoint(j);
    reader.log(fmt("Endpoint %02X · type %d · max %d",ep.getAddress(),ep.getType(),ep.getMaxPacketSize()));
    if(ep.getType()!=UsbConstants.USB_ENDPOINT_XFER_BULK)continue;
    if(ep.getAddress()==0x82)in=ep;
    if(ep.getAddress()==1)out=ep;
   }
   if(in==null||out==null)continue;
   final UsbEndpoint rx=in,tx=out;
   UsbDeviceConnection c=manager.openDevice(d);
   if(c==null)throw new IOException("Cannot open the meter. Check USB permission.");
   try{
    // Only configure a positively identified unconfigured device with one configuration.
    byte[] active=new byte[1];
    int count=c.controlTransfer(0x80,8,0,0,active,1,500);
    reader.log("Active configuration "+(count==1?String.valueOf(active[0]&255):"unknown"));
    if(count==1&&active[0]==0&&d.getConfigurationCount()==1){
     if(!c.setConfiguration(d.getConfiguration(0)))throw new IOException("USB configuration failed. Reconnect the C2 Pro.");
     reader.log("Selected single USB configuration");
    }
    if(!c.claimInterface(intf,false))throw new IOException("USB is busy. Close other meter apps.");
    try{
     return reader.run(new UsbProtocol.Link(){
      public long time(){return SystemClock.elapsedRealtime();}
      void check()throws IOException{if(stopped)throw new IOException("Transfer cancelled.");}
      public void send(byte[] bytes)throws IOException{
       check();if(c.bulkTransfer(tx,bytes,bytes.length,1500)!=bytes.length)throw new IOException("USB write failed. Reconnect the meter.");
      }
      public int receive(byte[] bytes)throws IOException{
       check();int n=c.bulkTransfer(rx,bytes,Math.min(rx.getMaxPacketSize(),bytes.length),500);
       if(n<0&&!manager.getDeviceList().containsKey(d.getDeviceName()))throw new IOException("USB disconnected. No file saved.");
       return n;
      }
      public void status(String message,int done,int total)throws IOException{
       check();
       h.h.post(()->{if(!closed){
        status=message+(total==0?"":fmt("   %,d / %,d",done,total));
        progress=total==0?-1:(float)done/total;
       }});
      }
     },selection);
    }finally{c.releaseInterface(intf);}
   }finally{c.close();}
  }
  throw new IOException("C2 USB interface unavailable. Check PC mode and save the report.");
 }
}
