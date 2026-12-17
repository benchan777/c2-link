package app.c2link.monitor;
import android.app.*;
import android.content.*;
import android.hardware.usb.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import static app.c2link.monitor.Home.*;
import static app.c2link.monitor.Engine.*;

final class UsbRecords {
 final Home h;
 final Dialog panel;
 final UsbManager manager;
 final String action="app.c2link.monitor.USB_"+java.util.UUID.randomUUID();
 final TextView[] labels=new TextView[2];
 final Button[] get=new Button[2];
 Button check,cancel,history,save,copy;
 ProgressBar bar;
 TextView status;
 String report="";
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
  this.h=h;manager=h.getSystemService(UsbManager.class);
  panel=new Dialog(h,android.R.style.Theme_Material_NoActionBar);
 }
 void show(){
  ScrollView screen=new ScrollView(h);screen.setBackgroundColor(D);
  screen.setOnApplyWindowInsetsListener((v,i)->{
   android.graphics.Insets b=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
   v.setPadding(b.left,b.top,b.right,b.bottom);return i;
  });
  LinearLayout page=h.box(null,false,D,16);screen.addView(page);
  LinearLayout title=h.box(page,true,0,0);
  h.label(title,"USB recordings",21,F);
  h.fixed(h.button(title,"Close",false,panel::dismiss),76);
  h.label(page,"C2 PRO   /   OFFLINE",12,M);
  h.label(page,"Connect the meter’s PC port with a USB data cable. Leave this screen open while importing. Both recordings stay on the meter.",14,S);
  check=h.button(page,"Check slots",true,()->request(-1));
  status=h.label(page,"Ready to check the meter.",14,M);
  bar=new ProgressBar(h,null,android.R.attr.progressBarStyleHorizontal);h.add(page,bar);
  cancel=h.button(page,"Cancel transfer",false,()->{
   stopped=true;cancel.setEnabled(false);
   if(waiting!=null){waiting=null;finish("Cancelled.",null);}
  });
  for(int k=0;k<2;k++){
   final int id=k;LinearLayout card=h.box(page,false,P,14);
   h.label(card,"Slot "+(k+1),17,k==0?M:B);
   labels[k]=h.label(card,"",14,F);
   get[k]=h.button(card,"Import and open",false,()->request(id));
  }
  history=h.button(page,"Open History",false,()->{panel.dismiss();h.history();});
  h.label(page,"Open the imported graph in History to compare meter totals with the saved samples.",13,S);
  LinearLayout tools=h.box(page,true,0,0);
  copy=h.button(tools,"Copy report",false,()->{
   h.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("C2 USB",report));
   h.say("USB report copied");
  });
  save=h.button(tools,"Save report",false,()->h.saveReport(report));
  h.label(page,"Reports include USB IDs, transfer timing and counts. Sample values are omitted. Nothing is sent automatically.",12,S);
  panel.setContentView(screen);
  h.registerReceiver(receiver,new IntentFilter(action),Context.RECEIVER_NOT_EXPORTED);
  panel.setOnDismissListener(d->{
   closed=stopped=true;waiting=null;h.unregisterReceiver(receiver);
   if(h.usbPanel==this)h.usbPanel=null;
  });
  panel.show();refresh();
  if(manager!=null)try{
   for(UsbDevice device:manager.getDeviceList().values())if(matches(device)){
    if(manager.hasPermission(device))request(-1);
    else status.setText("C2 Pro detected. Tap Check slots to grant USB access.");
    break;
   }
  }catch(RuntimeException ignored){status.setText("Tap Check slots to retry USB detection.");}
 }
 void refresh(){
  h.enabled(check,!busy);h.enabled(copy,!busy&&!report.isEmpty());h.enabled(save,copy.isEnabled());
  h.enabled(history,!busy);cancel.setVisibility(busy?View.VISIBLE:View.GONE);cancel.setEnabled(busy);
  bar.setVisibility(busy?View.VISIBLE:View.GONE);
  if(busy)panel.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
  else panel.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
  for(int i=0;i<2;i++){
   Offline.Slot slot=list==null?null:list.slots[i];
   get[i].setVisibility(slot==null?View.GONE:View.VISIBLE);h.enabled(get[i],slot!=null&&!busy);
   labels[i].setText(slot!=null?slot.description():list==null?"Unchecked":"Empty");
  }
 }
 void finish(String message,UsbProtocol result){
  if(closed)return;
  busy=false;list=result;status.setText(message);refresh();
 }
 static boolean matches(UsbDevice d){
  return d.getVendorId()==0x2e88&&d.getProductId()==0xc2c2||
         d.getVendorId()==0x2e3c&&d.getProductId()==0x5780;
 }
 void request(int id){
  if(busy)return;
  selection=id<0?null:list.metadata[id];
  if(id<0)list=null;
  report="C2 Link 2.0 · USB offline recordings\n";
  busy=true;stopped=false;bar.setIndeterminate(true);refresh();
  try{
   if(manager==null){finish("USB host mode is unavailable.",null);return;}
   UsbDevice target=null;
   for(UsbDevice d:manager.getDeviceList().values()){
    if(!matches(d))continue;
    if(target!=null){finish("Connect only one C2 Pro.",null);return;}
    target=d;
   }
   if(target==null){report+="No matching USB device.";finish("C2 Pro not found. Check the PC port, data cable and phone’s USB host mode.",null);return;}
   if(manager.hasPermission(target)){start(target);return;}
   status.setText("Allow C2 Link to use the USB device.");
   waiting=target;
   manager.requestPermission(target,PendingIntent.getBroadcast(h,0,new Intent(action).setPackage(h.getPackageName()),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_ONE_SHOT));
  }catch(RuntimeException e){waiting=null;finish("Unable to access USB. Reconnect the meter.",null);}
 }
 void start(UsbDevice device){
  status.setText("Connecting over USB…");
  new Thread(()->{
   UsbProtocol reader=new UsbProtocol();
   String message;boolean ok=false;
   try{
    Offline.Transfer t=read(device,reader);
    if(stopped)throw new IOException("Cancelled.");
    if(t==null)message=reader.found==0?"No saved recordings.":reader.found==1?"One recording found.":"Two recordings found.";
    else{
     h.h.post(()->{if(!closed){status.setText("Saving to History…");cancel.setVisibility(View.GONE);bar.setIndeterminate(true);}});
     message=Monitor.storeImport(h.getApplicationContext(),t,"USB");
     if(message.startsWith("Import failed"))throw new IOException(message);
     String saved=h.prefs.getString("import:"+t.fingerprint(),"");
     File imported=new File(Exports.folder(h),saved);
     if(imported.isFile())h.h.post(()->{if(!closed&&!h.isDestroyed()){panel.dismiss();h.history();new HistoryView(h,imported).show();}});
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
        status.setText(message+(total==0?"":fmt("   %,d / %,d",done,total)));
        bar.setIndeterminate(total==0);if(total>0){bar.setMax(total);bar.setProgress(done);}
       }});
      }
     },selection);
    }finally{c.releaseInterface(intf);}
   }finally{c.close();}
  }
  throw new IOException("C2 USB interface unavailable. Check PC mode and save the report.");
 }
}
