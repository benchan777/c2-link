package app.c2link.monitor;
import android.app.*;
import android.os.*;
import android.content.*;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import android.net.Uri;
import android.provider.Settings;
import java.io.*;
import java.util.*;
import static app.c2link.monitor.Engine.*;

public class Home extends androidx.activity.ComponentActivity {
 static final int M=0xff50ddb8,B=0xff70acff,O=0xffffb45c,F=0xffecf3ff,S=0xffa2b8d1,P=0xff16263a,D=0xff091421;
 int[] colors={M,B,O};
 String[] units={"V","A","W"},names={"Voltage","Current","Power"};
 Handler h=new Handler(Looper.getMainLooper());
 Monitor s;SharedPreferences prefs;
 boolean visible,tried;
 Button connect,rate,record,pause;
 TextView status,signal,details,session,rec,warning,meter,recTitle;
 TextView[] values=new TextView[3],stats=new TextView[3];
 Traces chart; TextView readout; Button followBtn;
 float scale;
 int dp(float x){return Math.round(x*scale);}
 GradientDrawable bg(int color,int radius){GradientDrawable b=new GradientDrawable();b.setColor(color);b.setCornerRadius(dp(radius));return b;}
 LinearLayout box(LinearLayout parent,boolean row,int color,int pad){
  LinearLayout l=new LinearLayout(this);l.setOrientation(row?0:1);l.setGravity(Gravity.CENTER_VERTICAL);
  if(color!=0)l.setBackground(bg(color,15));int p=dp(pad);l.setPadding(p,p,p,p);
  if(parent!=null)add(parent,l);return l;
 }
 void add(LinearLayout l,View v){
  boolean row=l.getOrientation()==0;
  LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(row?0:-1,-2,row?1:0);
  if(l.getChildCount()>0){if(row)p.leftMargin=dp(7);else p.topMargin=dp(8);}
  l.addView(v,p);
 }
 TextView label(LinearLayout l,String t,int size,int color){
  TextView v=new TextView(this);v.setText(t);v.setTextSize(size);v.setTextColor(color);
  if(size>=16)v.setTypeface(Typeface.DEFAULT_BOLD);add(l,v);return v;
 }
 Button button(LinearLayout l,String title,boolean primary,Runnable click){
  Button b=new Button(this);b.setText(title);b.setTextSize(14);b.setAllCaps(false);b.setTextColor(primary?D:F);
  b.setMinHeight(dp(46));b.setMinimumWidth(0);b.setMinWidth(0);b.setPadding(dp(4),0,dp(4),0);
  b.setBackground(bg(primary?M:0xff243a54,12));b.setStateListAnimator(null);
  b.setOnClickListener(v->click.run());add(l,b);return b;
 }
 void enabled(Button b,boolean yes){b.setEnabled(yes);b.setAlpha(yes?1:.48f);}
 void say(String m){Toast.makeText(this,m,Toast.LENGTH_LONG).show();}
 AlertDialog.Builder dialog(String title){return new AlertDialog.Builder(this).setTitle(title).setNegativeButton("Cancel",null);}
 ServiceConnection binding=new ServiceConnection(){
  public void onServiceConnected(ComponentName n,IBinder b){s=Monitor.live;refresh();automatic();}
  public void onServiceDisconnected(ComponentName n){s=null;}
 };
 public void onCreate(Bundle saved){
  super.onCreate(saved);scale=getResources().getDisplayMetrics().density;prefs=getSharedPreferences("c2",0);
  if(saved!=null)pendingReport=saved.getString("report");
  tried=saved!=null&&saved.getBoolean("tried");if(saved!=null&&saved.containsKey("save"))saving=new File(Exports.folder(this),saved.getString("save"));
  LinearLayout root=box(null,false,D,0);
  root.setOnApplyWindowInsetsListener((v,in)->{Insets i=in.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(i.left,i.top,i.right,i.bottom);return in;});
  
  boolean wide=getResources().getConfiguration().screenWidthDp>=680;
  LinearLayout main=box(null,wide,0,12);
  if(wide)root.addView(main,-1,-1);else{ScrollView sc=new ScrollView(this);sc.addView(main);root.addView(sc,-1,-1);}
  LinearLayout left=wide?column(main):main,right=wide?column(main):main;
  LinearLayout top=box(left,true,0,0);
  Button menu=button(top,"☰",false,this::drawer);fixed(menu,48);menu.setTextSize(22);menu.setContentDescription("Open menu");
  label(top,"C2 Link",24,F);
  TextView model=label(top,"C2 PRO   /   BLE",12,S);model.setGravity(Gravity.END);
  LinearLayout bar=box(left,true,0,0);
  LinearLayout info=box(bar,false,0,0);
  status=label(info,"C2 Pro",14,M);signal=label(info,"Bluetooth LE",12,S);
  connect=button(bar,"Scan",true,()->{if(s==null)return;if(s.running)disconnect();else scan();});
  rate=button(bar,"1 SPS",false,()->chooseRate());
  warning=label(left,"",13,O);warning.setVisibility(View.GONE);
  LinearLayout cards=box(left,true,0,0);
  for(int i=0;i<3;i++){
   LinearLayout c=box(cards,false,P,9);
   label(c,names[i]+"  /  "+units[i],12,colors[i]);
   values[i]=label(c,"—",23,colors[i]);values[i].setSingleLine();values[i].setAutoSizeTextTypeUniformWithConfiguration(11,23,1,2);
   values[i].setHeight(dp(32));stats[i]=label(c,"Min    —\nAvg    —\nMax   —",12,S);
  }
  LinearLayout controls=box(wide?right:left,true,0,0);
  record=button(controls,"Record CSV",true,()->{s.toggleRecord();refresh();});
  pause=button(controls,"Pause",false,()->{s.pause();refresh();});
  LinearLayout traces=box(left,false,0xff122135,12);
  LinearLayout strip=box(traces,true,0,0);
  meter=label(strip,"LIVE TRACES",12,S);
  followBtn=button(strip,"Go live",true,()->chart.follow());fixed(followBtn,82);followBtn.setVisibility(View.INVISIBLE);
  chart=new Traces();traces.addView(chart,-1,dp(wide?240:198));
  readout=label(traces,"",12,S);
  LinearLayout total=box(right,false,P,13);
  label(total,"SESSION",12,M);session=label(total,"—",14,F);
  recTitle=label(total,"RECORDING",12,O);rec=label(total,"—",14,F);
  LinearLayout pd=box(right,false,P,13);label(pd,"USB POWER DELIVERY",12,B);
  details=label(pd,"Waiting for a sample",14,F);
  label(right,"Alientek C2 Pro   /   C2 Link 2.0   •   Energy and charge estimated",11,S);
  traces.removeView(chart); DashboardKt.mount(this);
  refresh();bindService(new Intent(this,Monitor.class),binding,BIND_AUTO_CREATE);
  if(saved!=null&&saved.containsKey("graphPath")){
   File f=new File(Exports.folder(this),new File(saved.getString("graphPath")).getName());
   if(f.isFile()){HistoryView graph=new HistoryView(this,f);graph.restore=saved;graph.show();}
  }
  if(!prefs.getBoolean("asked",false)&&(!allowed()||checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=0)){prefs.edit().putBoolean("asked",true).apply();permissions();}
 }
 LinearLayout column(LinearLayout parent){ScrollView sc=new ScrollView(this);add(parent,sc);sc.getLayoutParams().height=-1;LinearLayout col=box(null,false,0,0);sc.addView(col);return col;}
 HistoryView viewer;
 public void onSaveInstanceState(Bundle out){if(viewer!=null)viewer.save(out);super.onSaveInstanceState(out);out.putString("report",pendingReport);out.putBoolean("tried",tried);if(saving!=null)out.putString("save",saving.getName());}
 protected void onStart(){super.onStart();visible=true;update.run();}
 protected void onResume(){super.onResume();automatic();}
 protected void onStop(){visible=false;h.removeCallbacks(update);stopScan();super.onStop();}
 UsbRecords usbPanel;
 protected void onDestroy(){if(viewer!=null)viewer.dialog.dismiss();if(usbPanel!=null)usbPanel.panel.dismiss();unbindService(binding);super.onDestroy();}
 void disconnect(){
  if(s.e.recording)dialog("Disconnect and finish recording?").setPositiveButton("Disconnect",(d,w)->s.stop("Disconnected")).show();
  else s.stop("Disconnected");
 }
 void quit(){dialog("Quit C2 Link?").setMessage("Quitting ends monitoring and closes the CSV. Choose Background to keep monitoring.").setNeutralButton("Background",(d,w)->moveTaskToBack(true)).setPositiveButton("Quit",(d,w)->{if(s!=null)s.stop("Disconnected");finishAndRemoveTask();}).show();}
 Runnable update=new Runnable(){public void run(){refresh();h.postDelayed(this,300);}};
 String totals(Totals t){return fmt("%.3f mAh     ·     %.6f Wh\n%s active   /   %s elapsed   ·   %d samples",t.mah,t.wh,duration(t.active),duration(t.elapsed),t.count);}
 void refresh(){
  boolean on=s!=null&&s.running;
  enabled(connect,s!=null);enabled(record,on&&!s.testing&&(!s.e.paused||s.e.recording));enabled(pause,on&&!s.testing);enabled(rate,s!=null);
  if(s==null)return;
  Engine e=s.e;Sample a=e.latest;
  connect.setText(on?"Disconnect":"Scan");rate.setText(rates[s.rate]+" SPS  ▾");
  status.setText(!on&&s.state.startsWith("Scan for")?"Ready to scan":e.paused?"Paused · "+s.status():s.status());status.setTextColor(s.fresh()?M:O);
  int r=s.rssi;signal.setText(r==0?"C2 Pro  ·  BLE":r+" dBm · "+(r>=-60?"Strong":r>=-70?"Good":r>=-80?"Fair":"Weak"));
  String note=s.error;
  if(!allowed())note="Allow Nearby Devices to connect.";
  else if(!getSystemService(NotificationManager.class).areNotificationsEnabled())note="Notifications off. Enable them in Settings for live readings and alerts.";
  warning.setText(note);warning.setVisibility(note.isEmpty()?View.GONE:View.VISIBLE);
  record.setText(e.recording?"Stop CSV":"Record CSV");pause.setText(e.paused?"Resume":"Pause");
  for(int i=0;i<3;i++){
   String f=i==2?"%.3f":"%.4f";
   values[i].setText(s.fresh()?fmt(f,a.v[i]):"—");
   stats[i].setText(a==null?"Min    —\nAvg    —\nMax   —":fmt("Min   "+f+"\nAvg   "+f+"\nMax  "+f,e.low[i],e.mean[i],e.high[i]));
  }
  chart.describe();
  session.setText(totals(e.all));rec.setText(totals(e.rec));recTitle.setText(e.recording?(e.paused?"RECORDING   /   PAUSED":"●   RECORDING"):"LAST RECORDING");
  details.setText(!s.fresh()?"Waiting for live data":fmt("Protocol   %s      PD power   %s\nSource   %s      Position   %s\nPD voltage   %s      PD current   %s\nD+  %.3f V     D−  %.3f V\nCC1  %.3f V     CC2  %.3f V",a.pd[0],a.pd[1],a.pd[2],a.pd[3],a.pd[4],a.pd[5],a.line[0],a.line[1],a.line[2],a.line[3]));
  chart.invalidate();
  if(on&&!e.paused&&prefs.getBoolean("awake",true))getWindow().addFlags(128);else getWindow().clearFlags(128);
 }
 void fixed(View v,int w){LinearLayout.LayoutParams p=(LinearLayout.LayoutParams)v.getLayoutParams();p.weight=0;p.width=dp(w);}
 void item(LinearLayout l,Dialog d,String text,Runnable action){
  Button b=button(l,text,false,()->{d.dismiss();action.run();});
  b.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);b.setPadding(dp(16),0,dp(10),0);b.setMinHeight(dp(50));b.setTextSize(16);
 }
 void drawer(){
  Dialog d=new Dialog(this,android.R.style.Theme_Material_Dialog_NoActionBar);
  ScrollView sc=new ScrollView(this);sc.setBackgroundColor(D);
  LinearLayout l=box(null,false,D,18);sc.addView(l);
  LinearLayout head=box(l,true,0,0);label(head,"C2 Link",24,F);
  Button close=button(head,"×",false,d::dismiss);fixed(close,48);close.setTextSize(23);close.setContentDescription("Close menu");
  label(l,"ALIENTEK   /   C2 PRO",12,M);
  label(l,"",6,S);
  item(l,d,"History",this::history);
  item(l,d,"USB recordings",()->{usbPanel=new UsbRecords(this);usbPanel.show();});
  item(l,d,"Bluetooth experiment",()->{if(s!=null)new DeviceRecords(this,s).show();else say("Waiting for Bluetooth service");});
  item(l,d,"Export session",()->{if(s!=null&&s.session.file!=null)fileMenu(s.session.file);else say("No session samples yet");});
  item(l,d,"Settings",this::settings);
  label(l,"",6,S);
  item(l,d,"Reset session",()->{if(s!=null&&s.testing)say("Finish the device test first.");else if(s!=null)dialog("Reset session?").setMessage("This closes the current CSV. The new session stays paused until you tap Resume. Saved files stay in History.").setPositiveButton("Reset",(a,w)->{s.reset();refresh();}).show();});
  item(l,d,"Quit",this::quit);
  label(l,"C2 Link 2.0   ·   Android",12,S);
  d.setContentView(sc);d.setCanceledOnTouchOutside(true);
  Window w=d.getWindow();w.setGravity(Gravity.LEFT|Gravity.TOP);w.setWindowAnimations(R.style.DrawerMotion);
  w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(D));
  w.setDimAmount(.58f);
  w.setLayout(Math.min(dp(320),(int)(getWindowManager().getCurrentWindowMetrics().getBounds().width()*.82)),-1);
  d.show();
 }
 class Traces extends View{
  Paint p=new Paint(1); Review review;
  float downX,downY,previousFocus;boolean dragging,pinching;
  ScaleGestureDetector detector;
  Traces(){
   super(Home.this);setContentDescription("Voltage, current and power. Tap or drag to inspect. Pinch to zoom.");
   detector=new ScaleGestureDetector(Home.this,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
    public boolean onScaleBegin(ScaleGestureDetector d){
     previousFocus=fraction(d.getFocusX());pinching=true;return freeze();
    }
    public boolean onScale(ScaleGestureDetector d){
     if(review==null)return false;
     float focus=fraction(d.getFocusX());review.zoom(d.getScaleFactor(),previousFocus,focus);
     previousFocus=focus;review.select(focus);describe();return true;
    }
   });detector.setQuickScaleEnabled(false);
  }
  float fraction(float x){return Math.max(0,Math.min(1,(x-dp(60))/Math.max(1,getWidth()-dp(65f))));}
  boolean freeze(){
   if(s==null||s.e.graph.isEmpty())return false;
   if(review==null)review=new Review(s.e);
   return true;
  }
  void follow(){review=null;describe();}
  void describe(){
   if(review!=null&&(s==null||s.e!=review.owner))review=null;
   boolean inspecting=review!=null;
   followBtn.setVisibility(inspecting?VISIBLE:INVISIBLE);
   if(inspecting){
    Sample a=review.selected;
    meter.setText(fmt("INSPECT    /    %.1f s",review.span/1000));
    readout.setTextColor(F);
    if(a==null)readout.setText("No readings in this interval");
    else{
     android.text.SpannableStringBuilder parts=new android.text.SpannableStringBuilder(duration(a.time)+fmt(".%03d",a.time%1000));
     for(int k=0;k<3;k++){
      parts.append("    ");
      parts.append(fmt(k==2?"%.3f W":"%.4f "+units[k],a.v[k]),new android.text.style.ForegroundColorSpan(colors[k]),33);
     }
     readout.setText(parts);
    }
   }else{
    meter.setText("LIVE TRACES   /   60 s"+(s!=null&&s.fresh()?fmt("   ·   %.2f SPS",s.e.sps()):""));
    readout.setTextColor(S);readout.setText("Tap or drag to inspect   ·   Pinch to zoom");
   }
   invalidate();
  }
  void inspect(float x){if(freeze()){review.select(fraction(x));describe();}}
  public boolean performClick(){super.performClick();inspect(downX);return true;}
  public boolean onTouchEvent(MotionEvent ev){
   if(s==null||s.e.latest==null)return false;
   int type=ev.getActionMasked();float x=ev.getX(),y=ev.getY();
   if(type==MotionEvent.ACTION_DOWN){downX=x;downY=y;pinching=dragging=false;}
   if(ev.getPointerCount()>1){pinching=true;getParent().requestDisallowInterceptTouchEvent(true);}
   detector.onTouchEvent(ev);
   if(type==MotionEvent.ACTION_MOVE&&!pinching){
    if(Math.abs(x-downX)>dp(3)&&Math.abs(x-downX)>Math.abs(y-downY)){
     getParent().requestDisallowInterceptTouchEvent(true);dragging=true;
    }
    if(dragging)inspect(x);
   }
   if(type==MotionEvent.ACTION_UP||type==MotionEvent.ACTION_CANCEL){
    getParent().requestDisallowInterceptTouchEvent(false);
    if(type==MotionEvent.ACTION_UP&&!pinching){if(dragging)inspect(x);else performClick();}
   }
   return true;
  }
  protected void onDraw(Canvas c){
   int w=getWidth()-dp(5),x0=dp(60),dy=(getHeight()-dp(18))/3;
   p.setTextSize(dp(11));
   Iterable<Sample> data=review!=null?review.points:s==null?Collections.emptyList():s.e.graph;
   double span=review==null?60000:review.span;
   double left=review==null?(s==null?0:s.e.all.elapsed)-span:review.left;
   Sample sel=review==null?null:review.selected;
   for(int i=0;i<3;i++){
    int top=i*dy+dp(8),bottom=(i+1)*dy-dp(4);
    p.setStrokeWidth(1);p.setColor(0xff32445b);
    for(int k=0;k<5;k++){float x=x0+(w-x0)*k/4f;c.drawLine(x,top,x,bottom,p);}
    for(int k=0;k<3;k++){float y=top+(bottom-top)*k/2f;c.drawLine(x0,y,w,y,p);}
    p.setColor(colors[i]);double peak=0;
    for(Sample a:data)if(a.time>=left&&a.time<=left+span)peak=Math.max(peak,a.v[i]);
    c.drawText(peak==0?units[i]:fmt("%.3f %s",peak,units[i]),0,top+dp(10),p);
    c.drawText("0 "+units[i],0,bottom,p);
    float x=-1,y=0;p.setStrokeWidth(dp(1.6f));
    for(Sample a:data){
     if(a.time<left||a.time>left+span)continue;
     float nx=x0+(float)((a.time-left)*(w-x0)/span),ny=bottom-(float)(a.v[i]/Math.max(.001,peak))*(bottom-top);
     if(x>=0&&!a.split)c.drawLine(x,y,nx,ny,p);
     c.drawCircle(nx,ny,dp(1.4f),p);x=nx;y=ny;
    }
    if(sel!=null){
     float cx=x0+(float)((sel.time-left)*(w-x0)/span),cy=bottom-(float)(sel.v[i]/Math.max(.001,peak))*(bottom-top);
     p.setColor(0x99ffffff);p.setStrokeWidth(dp(1));c.drawLine(cx,top,cx,bottom,p);
     p.setColor(F);c.drawCircle(cx,cy,dp(5),p);p.setColor(colors[i]);c.drawCircle(cx,cy,dp(3),p);
    }else if(x>=0)c.drawCircle(x,y,dp(2.5f),p);
   }
   p.setColor(S);int y=getHeight()-dp(3);
   for(int k=0;k<=2;k++){
    double diff=review==null?span*(k/2.-1):left+k*span/2.-review.end;
    String t=diff>=-.5?(review==null?"Latest":"Snapshot"):fmt(review==null?"%.0f s":"%.1f s",diff/1000);
    c.drawText(t,x0+(w-x0-p.measureText(t))*k/2f,y,p);
   }
  }
 }
 boolean allowed(){return checkSelfPermission("android.permission.BLUETOOTH_SCAN")==0&&checkSelfPermission("android.permission.BLUETOOTH_CONNECT")==0;}
 void permissions(){requestPermissions(new String[]{"android.permission.BLUETOOTH_SCAN","android.permission.BLUETOOTH_CONNECT","android.permission.POST_NOTIFICATIONS"},10);}
 public void onRequestPermissionsResult(int n,String[] p,int[] results){super.onRequestPermissionsResult(n,p,results);if(allowed())automatic();else say("Allow Nearby Devices in app settings to scan.");}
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
  scanner=null;
 }
 void scan(){
  if(!allowed()){permissions();return;}
  BluetoothAdapter a=getSystemService(BluetoothManager.class).getAdapter();
  if(a==null){say("Bluetooth LE unavailable");return;}
  if(!a.isEnabled()){startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));return;}
  scanner=a.getBluetoothLeScanner();if(scanner==null){say("Bluetooth is starting. Try again shortly.");return;}
  ArrayList<String> ids=new ArrayList<>();ArrayAdapter<String> rows=new ArrayAdapter<>(this,android.R.layout.simple_list_item_1);
  AlertDialog d=dialog("Scanning for C2 Pro…").setAdapter(rows,(dlg,k)->start(ids.get(k))).create();
  d.setOnDismissListener(x->stopScan());d.show();
  callback=new ScanCallback(){
   public void onScanResult(int type,ScanResult r){
    if(callback!=this||scanner==null)return;
    ScanRecord sr=r.getScanRecord();String name=sr==null?null:sr.getDeviceName();
    if(name==null)name=r.getDevice().getName();
    boolean service=sr!=null&&sr.getServiceUuids()!=null&&sr.getServiceUuids().contains(new ParcelUuid(Monitor.uuid("fff0")));
    String id=r.getDevice().getAddress();
    if(!service&&(name==null||!name.toUpperCase(Locale.US).contains("C2"))&&!id.equals(prefs.getString("last","")))return;
    if(ids.contains(id))return;ids.add(id);rows.add((name==null?"FFF0 meter":name)+"   ·   "+r.getRssi()+" dBm\n"+id);
   }
   public void onScanFailed(int reason){if(callback==this)d.setTitle("Scan failed. Retry in 30 seconds.");}
  };
  try{scanner.startScan(null,new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),callback);}
  catch(RuntimeException ex){stopScan();d.setTitle("Check Bluetooth permissions");}
  h.postDelayed(()->{if(d.isShowing()){stopScan();d.setTitle(ids.isEmpty()?"No meter found. Disconnect other clients and retry.":"Select your C2 Pro");}},12000);
 }
 void chooseRate(){
  dialog("Requested samples per second").setSingleChoiceItems(rates,s.rate,(d,k)->{s.rate=k;prefs.edit().putInt("rate",k).apply();d.dismiss();refresh();}).show();
 }
 CheckBox option(LinearLayout l,String title,String key,boolean def){
  CheckBox c=new CheckBox(this);c.setText(title);c.setTextColor(F);c.setChecked(prefs.getBoolean(key,def));add(l,c);return c;
 }
 void settings(){
  ScrollView sc=new ScrollView(this);LinearLayout l=box(null,false,D,16);sc.addView(l);
  CheckBox auto=option(l,"Auto-connect on launch","auto",false),awake=option(l,"Keep screen on while monitoring","awake",true);
  label(l,"Screen-off monitoring uses a foreground service. For long runs, allow background usage in App battery usage and select Unrestricted if available.",14,S);
  if(!getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName())){
   label(l,"Optional for long screen-off recordings. Android will ask before exempting C2 Link from Doze. This can increase battery use.",13,O);
   button(l,"Request battery exemption",false,()->{
    try{startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,Uri.parse("package:"+getPackageName())));}
    catch(RuntimeException ex){say("Open App permissions & battery to allow background use.");}
   });
  }else label(l,"Battery optimization exemption active",13,M);
  button(l,"App permissions & battery",false,()->startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName()))));
  label(l,"Threshold alerts",18,F);label(l,"Enter a limit to enable an alert. Leave blank to disable it. Battery refers to this phone.",13,S);
  String[] keys={"lo","hi","w","a"},titles={"Low battery (%)","High battery (%)","High power (W)","Low current (A)"};
  EditText[] fields=new EditText[4];
  for(int i=0;i<4;i++){
   LinearLayout r=box(l,true,0,0);label(r,titles[i],14,F);EditText f=new EditText(this);fields[i]=f;add(r,f);
   f.setInputType(8194);f.setHint("Off");float v=prefs.getFloat(keys[i],0);if(v>0)f.setText(Float.toString(v));
  }
  AlertDialog d=dialog("Monitoring settings").setView(sc).setPositiveButton("Save",null).show();
  d.getButton(-1).setOnClickListener(v->{
   SharedPreferences.Editor ed=prefs.edit();
   for(int i=0;i<4;i++){
    String t=fields[i].getText().toString().trim().replace(',','.');
    try{
     float x=t.isEmpty()?0:Float.parseFloat(t);
     if(!Float.isFinite(x)||x<0||(i<2&&x>100))throw new NumberFormatException();ed.putFloat(keys[i],x);
    }catch(NumberFormatException ex){fields[i].setError("Invalid threshold");return;}
   }
   ed.putBoolean("auto",auto.isChecked()).putBoolean("awake",awake.isChecked()).apply();
   if(s!=null)Arrays.fill(s.latched,false);d.dismiss();
  });
 }
 String stamp(File f){
  Date date=Review.start(f);
  return new java.text.SimpleDateFormat("EEE, MMM d, yyyy",Locale.getDefault()).format(date)+"   ·   "+android.text.format.DateFormat.getTimeFormat(this).format(date);
 }
 String title(File f){return prefs.getString("label:"+f.getName(),Review.name(f));}
 boolean isOpen(File f){
  return s!=null&&((s.session.out!=null&&f.equals(s.session.file))||(s.record.out!=null&&f.equals(s.record.file)));
 }
 void history(){ DashboardKt.recordings(); }
 void legacyHistory(){
  File[] fs=Exports.folder(this).listFiles((f,n)->n.endsWith(".csv"));
  if(fs==null||fs.length==0){say("Sessions and recordings appear here after the first sample.");return;}
  Arrays.sort(fs,(a,b)->Long.compare(Review.start(b).getTime(),Review.start(a).getTime()));
  String[] summaries=new String[fs.length];
  BaseAdapter list=new BaseAdapter(){
   public int getCount(){return fs.length;}
   public Object getItem(int pos){return fs[pos];}
   public long getItemId(int pos){return pos;}
   public View getView(int i,View old,ViewGroup parent){
    File f=fs[i];LinearLayout entry=box(null,false,0,16);
    String type=Review.name(f),name=title(f);
    label(entry,name+(isOpen(f)?"   •   Open":""),17,type.equals("Recording")?M:B);
    label(entry,(name.equals(type)?"":type+"   ·   ")+stamp(f),14,F);
    String size=android.text.format.Formatter.formatFileSize(Home.this,f.length());
    label(entry,(summaries[i]==null||summaries[i].isEmpty()?"":summaries[i]+"   ·   ")+size,13,S);
    return entry;
   }
  };
  AlertDialog d=dialog("History").setAdapter(list,(dlg,k)->fileMenu(fs[k])).show();
  new Thread(()->{
   String[] temp=new String[fs.length];
   for(int i=0;i<fs.length;i++)temp[i]=Review.summary(fs[i]);
   h.post(()->{if(d.isShowing()){System.arraycopy(temp,0,summaries,0,fs.length);list.notifyDataSetChanged();}});
  }).start();
 }
 void rename(File f){
  EditText field=new EditText(this);field.setHint("Example: Overnight charge");field.setSingleLine();
  field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(64)});
  String key="label:"+f.getName();field.setText(prefs.getString(key,""));field.selectAll();
  dialog("Edit history label").setMessage("Leave blank to restore the default. The CSV filename stays the same.").setView(field)
   .setPositiveButton("Save",(dlg,k)->{
    String name=field.getText().toString().trim();
    if(name.isEmpty())prefs.edit().remove(key).apply();else prefs.edit().putString(key,name).apply();
    history();
   }).show();
 }
 String pendingReport;
 void saveReport(String text){
  if(text==null||text.isEmpty()){say("Run a test first");return;}
  pendingReport=text;
  String stamp=new java.text.SimpleDateFormat("yyyyMMdd-HHmmss",Locale.US).format(new Date());
  try{
   startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
    .setType("text/plain").putExtra(Intent.EXTRA_TITLE,(text.startsWith("C2 Link 2.0 · USB")?"C2-USB-report-":"C2-BLE-report-")+stamp+".txt"),16);
  }catch(ActivityNotFoundException ex){pendingReport=null;say("File picker unavailable. Use Copy report.");}
 }
 File saving;
 void fileMenu(File f){
  boolean open=isOpen(f);
  dialog(title(f)+"\n"+stamp(f)).setItems(open?new String[]{"Open graph","Save a copy…","Share…","Edit label…"}:new String[]{"Open graph","Save a copy…","Share…","Edit label…","Delete"},(d,k)->{
   if(k==0){new HistoryView(this,f).show();return;}
   k--;
   if(k==2){rename(f);return;}
   if(k==0){
    saving=f;startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/csv").putExtra(Intent.EXTRA_TITLE,f.getName()),15);
   }else if(k==1){
    Uri u=Exports.uri(f);Intent i=new Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_STREAM,u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    i.setClipData(ClipData.newRawUri("CSV",u));startActivity(Intent.createChooser(i,"Share CSV"));
   }else dialog("Delete this CSV?").setMessage(f.getName()).setPositiveButton("Delete",(a,b)->{if(f.delete()){prefs.edit().remove("label:"+f.getName()).remove("meter:"+f.getName()).apply();say("Deleted");}else say("Could not delete");}).show();
  }).show();
 }
 public void onActivityResult(int request,int code,Intent data){
  super.onActivityResult(request,code,data);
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
  if(request!=15||code!=RESULT_OK||data==null||saving==null)return;
  final File src=saving;final long length=src.length();saving=null;
  new Thread(()->{
   try(InputStream in=new FileInputStream(src);OutputStream out=getContentResolver().openOutputStream(data.getData(),"wt")){
    byte[] buf=new byte[65536];long left=length;
    while(left>0){int n=in.read(buf,0,(int)Math.min(left,buf.length));if(n<0)throw new EOFException();out.write(buf,0,n);left-=n;}
   }catch(Exception ex){runOnUiThread(()->say("Could not save copy"));return;}
   runOnUiThread(()->say("CSV saved"));
  }).start();
 }
}
