package app.c2link.monitor;
import android.app.*;
import android.os.*;
import android.content.*;
import android.bluetooth.*;
import android.bluetooth.le.*;


import android.view.*;

import android.net.Uri;
import android.provider.Settings;
import java.io.*;
import java.util.*;
import static app.c2link.monitor.Engine.*;

public class Home extends androidx.activity.ComponentActivity {
 static final int M=0xff76ed91,B=0xffff974a,O=0xff38dce6,F=0xffecf3ff,S=0xffa2b8d1,P=0xff16263a,D=0xff091421;
 int[] colors={M,B,O};
 String[] units={"V","A","W"},names={"Voltage","Current","Power"};
 Handler h=new Handler(Looper.getMainLooper());
 Monitor s;SharedPreferences prefs;
 boolean visible,tried,external;
 // Document pickers, shares and Android settings temporarily cover the activity.
 @Override public void startActivityForResult(Intent intent,int request,Bundle options){
  super.startActivityForResult(intent,request,options);
  external=true;
 }

 MonitorModel model;
 final Routes routes=new Routes();

 void say(String m){routes.notice(m);}
 void quit(){routes.show("Quit");}
 void fileMenu(File f){routes.file(f);}
 void disconnect(){if(s.e.recording||s.gate.active)routes.show("Disconnect");else s.stop("Disconnected");}
 ServiceConnection binding=new ServiceConnection(){
  public void onServiceConnected(ComponentName n,IBinder b){s=Monitor.live;refresh();automatic();}
  public void onServiceDisconnected(ComponentName n){s=null;}
 };
 public void onCreate(Bundle saved){
  super.onCreate(saved);prefs=getSharedPreferences("c2",0);Monitor.initializeMode(prefs);
  if(saved!=null)pendingReport=saved.getString("report");
  if(saved!=null)routes.setGraphPath(saved.getString("graph",""));
  if((saved!=null&&saved.getBoolean("km"))||(saved==null&&android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(getIntent().getAction())))routes.show("KM003C");
  tried=saved!=null&&saved.getBoolean("tried");if(saved!=null&&saved.containsKey("save"))saving=new File(saved.getBoolean("slotExport")?getCacheDir():Exports.folder(this),new File(saved.getString("save")).getName());
  model=new androidx.lifecycle.ViewModelProvider(this).get(MonitorModel.class);
  Synology.INSTANCE.start(this);
  if(saved==null && "app.c2link.monitor.SYNC_SETTINGS".equals(getIntent().getAction()))routes.show("Recording sync");
  DashboardKt.mount(this);
  refresh();bindService(new Intent(this,Monitor.class),binding,BIND_AUTO_CREATE);
  if(!prefs.getBoolean("asked",false)&&(!allowed()||checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=0)){prefs.edit().putBoolean("asked",true).apply();permissions();}
 }
 public void onSaveInstanceState(Bundle out){super.onSaveInstanceState(out);out.putBoolean("km","KM003C".equals(routes.getTitle()));out.putString("graph",routes.getGraphPath());out.putString("report",pendingReport);out.putBoolean("tried",tried);if(saving!=null){out.putString("save",saving.getName());out.putBoolean("slotExport",getCacheDir().equals(saving.getParentFile()));}}
 protected void onNewIntent(Intent intent){super.onNewIntent(intent);if("app.c2link.monitor.SYNC_SETTINGS".equals(intent.getAction())){routes.setGraphPath("");routes.show("Recording sync");}if(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(intent.getAction())&&routes.getTitle().isEmpty())routes.show("KM003C");}
 protected void onStart(){super.onStart();new androidx.lifecycle.ViewModelProvider(this).get(KmModel.class).updateC2();Synology.INSTANCE.foreground(true);visible=true;update.run();}
 protected void onResume(){super.onResume();external=false;automatic();}
 boolean disconnectOnLeave(){
  return !external && !isChangingConfigurations() && !prefs.getBoolean("background",true);
 }
 protected void onStop(){
  Synology.INSTANCE.foreground(false);
  visible=false;
  if(s!=null){
   s.checkpoint();
   if(s.running && disconnectOnLeave())s.stop("Saved and disconnected");
  }
  h.removeCallbacks(update);
  stopScan();
  super.onStop();
 }
 protected void onDestroy(){unbindService(binding);super.onDestroy();}
 Runnable update=new Runnable(){public void run(){refresh();h.postDelayed(this,s!=null&&!s.running?1000:300);}};
 String totals(Totals t){return fmt("%.3f mAh     ·     %.6f Wh\n%s active   /   %s elapsed   ·   %d samples",t.mah,t.wh,duration(t.active),duration(t.elapsed),t.count);}
 void refresh(){

  model.refresh(this);
  if(s==null)return;
  boolean on=s.running;Engine e=s.e;
  if(routes.getTransferring()||on&&!e.paused&&prefs.getBoolean("awake",true))getWindow().addFlags(128);else getWindow().clearFlags(128);
 }
 boolean allowed(){return checkSelfPermission("android.permission.BLUETOOTH_SCAN")==0&&checkSelfPermission("android.permission.BLUETOOTH_CONNECT")==0;}
 void permissions(){requestPermissions(new String[]{"android.permission.BLUETOOTH_SCAN","android.permission.BLUETOOTH_CONNECT","android.permission.POST_NOTIFICATIONS"},10);}
 public void onRequestPermissionsResult(int n,String[] p,int[] results){super.onRequestPermissionsResult(n,p,results);if(n!=10)return;boolean resume=scanAfterGrant;scanAfterGrant=false;if(allowed()){if(resume){tried=true;scan();}else automatic();}else say("Allow Nearby Devices in app settings to scan.");}
 void automatic(){
  if(!visible||s==null||tried||!allowed())return;
  tried=true;String a=prefs.getString("last","");
  if(!s.running&&prefs.getBoolean("auto",false)&&!a.isEmpty())start(a);
 }
 void start(String address){
  stopScan();
  try{startForegroundService(new Intent(this,Monitor.class).putExtra("meter",address));}
  catch(RuntimeException ex){say("Allow Nearby Devices and try again.");}
 }
 BluetoothLeScanner scanner;ScanCallback callback;
 void stopScan(){
  if(scanner!=null)try{scanner.stopScan(callback);}catch(RuntimeException ignore){}
  scanner=null;callback=null;if("Bluetooth".equals(routes.getTitle()))routes.show("");
 }
 boolean scanAfterGrant;
 void scan(){
  if(scanner!=null||s!=null&&s.running)return;
  if(!allowed()){scanAfterGrant=true;permissions();return;}
  BluetoothAdapter a=getSystemService(BluetoothManager.class).getAdapter();
  if(a==null){say("Bluetooth LE unavailable");return;}
  if(!a.isEnabled()){startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));return;}
  scanner=a.getBluetoothLeScanner();if(scanner==null){say("Bluetooth is starting. Try again shortly.");return;}
  routes.beginScan();
  callback=new ScanCallback(){
   public void onScanResult(int type,ScanResult r){
    if(callback!=this||scanner==null)return;
    ScanRecord sr=r.getScanRecord();String name=sr==null?null:sr.getDeviceName();
    if(name==null)name=r.getDevice().getName();
    boolean service=sr!=null&&sr.getServiceUuids()!=null&&sr.getServiceUuids().contains(new ParcelUuid(Monitor.uuid("fff0")));
    String id=r.getDevice().getAddress();
    int rank=MeterDiscovery.rank(name,service,id.equals(prefs.getString("last","")));
    if(rank==0)return;
    String hint=rank==3?" · Last used":rank==1?" · Unverified FFF0":"";
    routes.found(id,(name==null?"Bluetooth device":name)+hint+" · "+r.getRssi()+" dBm",rank);
   }
   public void onScanFailed(int reason){if(callback==this){stopScan();say("Scan failed ("+reason+"). Check Bluetooth and try again.");}}
  };
  try{scanner.startScan(null,new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),callback);}
  catch(RuntimeException ex){stopScan();routes.scanStatus("Check Bluetooth permissions");return;}

 }
 String stamp(File f){
  Date date=new Date(CsvStoreKt.recorded(prefs,f));
  if(date.getTime()<=0 || date.getTime()>253402300799999L)return LibrarySafetyKt.UNKNOWN_DATE;
  return new java.text.SimpleDateFormat("EEE, MMM d, yyyy",Locale.getDefault()).format(date)+"   ·   "+android.text.format.DateFormat.getTimeFormat(this).format(date);
 }
 String title(File f){return prefs.getString("label:"+f.getName(),Review.name(f));}
 boolean isOpen(File f){
  return s!=null&&((f.equals(s.archive.file)||f.getName().equals(s.protectedRecording))||(s.session.out!=null&&f.equals(s.session.file))||(s.record.out!=null&&f.equals(s.record.file)));
 }
 void history(){ DashboardKt.recordings(); }
 String pendingReport;
 void saveReport(String text){
  if(text==null||text.isEmpty()){say("Run a test first");return;}
  pendingReport=text;
  String stamp=new java.text.SimpleDateFormat("yyyyMMdd-HHmmss",Locale.US).format(new Date());
  try{
   startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
    .setType("text/plain").putExtra(Intent.EXTRA_TITLE,(text.contains(" · USB offline recordings")?"C2-USB-report-":"C2-BLE-report-")+stamp+".txt"),16);
  }catch(ActivityNotFoundException ex){pendingReport=null;say("File picker unavailable. Use Copy report.");}
 }
 File saving;
 void saveCSV(File f){
    saving=f;startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/csv").putExtra(Intent.EXTRA_TITLE,f.getName()),15);
 }
 void shareCSV(File f){
    Uri u=Exports.uri(f);Intent i=new Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_STREAM,u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    i.setClipData(ClipData.newRawUri("CSV",u));startActivity(Intent.createChooser(i,"Share CSV"));
 }
 static final int CSV_PREVIEW=18,CSV_IMPORT=19,CSV_OPEN=20;
 void openCsv(){pickCsv(CSV_PREVIEW);}
 void pickCsv(int mode){
  startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),mode);
 }
 // Serialize the duplicate check and final rename with meter imports.
 static final class CsvResult {
  final File file;
  final boolean reused;
  CsvResult(File file,boolean reused){this.file=file;this.reused=reused;}
  String confirmation(){return reused?"Already in Recordings":"Added to Recordings";}
  void confirm(Home home){
   android.widget.Toast.makeText(home,confirmation(),android.widget.Toast.LENGTH_SHORT).show();
  }
 }
 static CsvResult commitCSV(Home home,File snapshot)throws IOException{
  synchronized(Monitor.class){
   File dir=Exports.folder(home);
   File tmp=File.createTempFile("import-", ".tmp",dir);
   try{
    java.nio.file.Files.copy(snapshot.toPath(),tmp.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    if(tmp.length()==0||tmp.length()!=snapshot.length())throw new IOException();
    File existing=ImportLibrary.find(tmp,home.prefs,null,null);
    if(existing!=null)return new CsvResult(existing,true);
    String stamp=new java.text.SimpleDateFormat("yyyyMMdd-HHmmss-SSS",Locale.US).format(new Date());
    File dest=new File(dir,"C2-Import-"+stamp+".csv");
    java.nio.file.Files.move(tmp.toPath(),dest.toPath());
    Synology.INSTANCE.committed();
    return new CsvResult(dest,false);
   }finally{tmp.delete();}
  }
 }
 public void onActivityResult(int request,int code,Intent data){
  super.onActivityResult(request,code,data);
  if((request==CSV_PREVIEW||request==CSV_IMPORT||request==CSV_OPEN)&&code==RESULT_OK&&data!=null&&data.getData()!=null){
   Uri uri=data.getData();
   new Thread(()->{
    File tmp=null;
    try(InputStream in=getContentResolver().openInputStream(uri)){
     if(in==null)throw new IOException();
     tmp=File.createTempFile("C2-Preview-", ".csv",getCacheDir());
     try(OutputStream out=new BufferedOutputStream(new FileOutputStream(tmp))){
      byte[] buf=new byte[65536];long total=0;int lineBytes=0;
      for(int n;(n=in.read(buf))!=-1;){
       if((total+=n)>256L*1024*1024)throw new IOException();
       for(int j=0;j<n;j++){
        if(buf[j]==10)lineBytes=0;
        else if(++lineBytes>=512)throw new IOException();
       }
       out.write(buf,0,n);
      }
      if(lineBytes>0)out.write(10);
     }
     try(BufferedReader r=new BufferedReader(new FileReader(tmp))){
      String header=r.readLine();
      if(header==null||!HEADER.trim().equals(header.replace("\uFEFF","").trim()))throw new IOException();
     }
     Series.load(tmp,getCacheDir(),tmp.length());
     if(request==CSV_PREVIEW){
      File snapshot=tmp;
      runOnUiThread(()->{
       if(isDestroyed()){snapshot.delete();return;}
       routes.graph(snapshot);
      });
      tmp=null;
     }else{
      CsvResult saved=commitCSV(this,tmp);
      runOnUiThread(()->{
       if(isDestroyed())return;
       history();
       if(request==CSV_OPEN)routes.graph(saved.file);
       else routes.setFocusRecording(saved.file.getName());
       saved.confirm(this);
      });
     }
    }catch(IOException|RuntimeException ex){runOnUiThread(()->say("Could not open CSV. Choose a compatible file up to 256 MB and check free storage."));}
    finally{if(tmp!=null)tmp.delete();}
   },"CSV reader").start();
   return;
  }
  if(request==17&&code==RESULT_OK&&data!=null){
   new Thread(()->{
    try(InputStream in=new FileInputStream(new File(getCacheDir(),"chart.png"));OutputStream out=getContentResolver().openOutputStream(data.getData(),"wt")){
     in.transferTo(out);
    }catch(Exception ex){runOnUiThread(()->say("Could not save image"));return;}
    runOnUiThread(()->say("Graph saved"));
   }).start();return;
  }
  if(request==16){
   final String text=pendingReport;pendingReport=null;
   if(code!=RESULT_OK)return;
   if(text==null||data==null||data.getData()==null){say("Unable to save report. Please try again.");return;}
   final Uri uri=data.getData();
   new Thread(()->{
    try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){
     out.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }catch(Exception ex){runOnUiThread(()->say("Unable to save report. Choose another folder."));return;}
    runOnUiThread(()->say("Report saved"));
   },"C2 report").start();
   return;
  }
  if(request!=15||saving==null)return;
  if(code!=RESULT_OK||data==null){if(saving.getName().startsWith("C2-Slot-")&&getCacheDir().equals(saving.getParentFile()))saving.delete();saving=null;return;}
  final File src=saving;final long length=src.length();saving=null;
  new Thread(()->{
   try(InputStream in=new FileInputStream(src);OutputStream out=getContentResolver().openOutputStream(data.getData(),"wt")){
    byte[] buf=new byte[65536];long left=length;
    while(left>0){int n=in.read(buf,0,(int)Math.min(left,buf.length));if(n<0)throw new EOFException();out.write(buf,0,n);left-=n;}
   }catch(Exception ex){runOnUiThread(()->say("Could not save copy"));return;}
   finally{if(src.getName().startsWith("C2-Slot-")&&getCacheDir().equals(src.getParentFile()))src.delete();}
   runOnUiThread(()->say("CSV saved"));
  }).start();
 }
}
