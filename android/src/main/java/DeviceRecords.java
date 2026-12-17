package app.c2link.monitor;
import android.app.*;
import android.content.*;
import android.view.*;
import android.widget.*;
import static app.c2link.monitor.Home.*;
import static app.c2link.monitor.Engine.*;

final class DeviceRecords {
 final Home h;final Monitor monitor;final Offline test;
 final Dialog panel;
 Button check,cancel,copy,save;
 TextView summary,progress;
 ProgressBar bar;
 TextView[] info=new TextView[2];
 Button[] download=new Button[2];
 DeviceRecords(Home h,Monitor m){
  this.h=h;monitor=m;test=m.offline;
  panel=new Dialog(h,android.R.style.Theme_Material_NoActionBar);
 }
 void show(){
  ScrollView screen=new ScrollView(h);screen.setBackgroundColor(D);
  screen.setOnApplyWindowInsetsListener((v,i)->{
   android.graphics.Insets b=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
   v.setPadding(b.left,b.top,b.right,b.bottom);return i;
  });
  LinearLayout page=h.box(null,false,D,16);
  screen.addView(page);
  LinearLayout title=h.box(page,true,0,0);
  h.label(title,"Device recordings",21,F);
  h.fixed(h.button(title,"Close",false,panel::dismiss),76);
  h.label(page,"EXPERIMENTAL   /   C2 PRO",12,O);
  h.label(page,"Back up both slots over USB first. Bluetooth support is unknown. This test briefly suspends live polling and sends no delete requests.",14,S);
  check=h.button(page,"Check slots",true,()->h.dialog("Check both recording slots?")
   .setMessage("Back up both slots first. The short test omits the USB payload. Both formats are experimental. Each waits 500 ms after a live reply, requests slots once and checks live readings again.")
   .setNeutralButton("v1.4 format",(d,k)->monitor.probe(-1,false))
   .setPositiveButton("Short test",(d,k)->monitor.probe(-1,true)).show());
  summary=h.label(page,"",14,M);
  progress=h.label(page,"",14,F);
  bar=new ProgressBar(h,null,android.R.attr.progressBarStyleHorizontal);h.add(page,bar);
  cancel=h.button(page,"Cancel transfer",false,monitor::cancelProbe);
  for(int i=0;i<2;i++){
   final int id=i;
   LinearLayout box=h.box(page,false,P,14);
   h.label(box,"Slot "+(i+1),17,i==0?M:B);
   info[i]=h.label(box,"",14,F);
   download[i]=h.button(box,"Import to History",false,()->monitor.probe(id));
  }
  h.label(page,"Imported graphs use the saved interval to estimate charge and energy. Compare the results with the meter totals above.",13,S);
  LinearLayout actions=h.box(page,true,0,0);
  copy=h.button(actions,"Copy report",false,()->{
   String report=report();
   h.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("C2 Pro BLE test",report));
   h.say("Copied the test report");
  });
  save=h.button(actions,"Save report",false,()->h.saveReport(report()));
  h.button(page,"View History",false,()->{panel.dismiss();h.history();});
  h.label(page,"Reports include the phone model, time, Bluetooth channel details and some raw response bytes. Review before sharing. Nothing is sent automatically.",12,S);
  panel.setContentView(screen);panel.setOnDismissListener(d->h.h.removeCallbacks(redraw));
  panel.show();redraw.run();
 }
 String report(){return test.details.length()==0?monitor.prefs.getString("testReport",""):test.report();}
 final Runnable redraw=new Runnable(){
  public void run(){
   if(!panel.isShowing()||h.isDestroyed())return;
   String blocked=monitor.blocked();
   boolean ready=blocked.isEmpty();
   h.enabled(check,ready);
   h.enabled(copy,!monitor.testing&&!monitor.saving&&(test.details.length()>0||monitor.prefs.contains("testReport")));
   h.enabled(save,copy.isEnabled());
   summary.setText(test.message);
   boolean loading=monitor.testing&&test.selected!=null;
   if(loading&&test.raw!=null){
    progress.setText(fmt("Slot %d   ·   %,d / %,d samples",test.selected.id+1,test.received/test.selected.width,test.selected.n));
    bar.setMax(test.raw.length);bar.setProgress(test.received);
   }else progress.setText(monitor.testing?"":blocked);
   progress.setVisibility(progress.length()==0?View.GONE:View.VISIBLE);
   bar.setVisibility(loading?View.VISIBLE:View.GONE);
   cancel.setVisibility(monitor.testing?View.VISIBLE:View.GONE);
   for(int i=0;i<2;i++){
    Offline.Slot slot=test.slots[i];
    info[i].setText(slot==null?"No confirmed details":slot.description());
    h.enabled(download[i],ready&&slot!=null);
   }
   h.h.postDelayed(this,300);
  }
 };
}
