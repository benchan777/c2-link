package app.c2link.monitor;
import android.app.*;
import android.appwidget.*;
import android.content.*;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.util.*;
public final class MeterWidget extends AppWidgetProvider {
 static PendingIntent launch(Context c){
  return PendingIntent.getActivity(c,0,new Intent(c,Home.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
 }
 public void onUpdate(Context c,AppWidgetManager m,int[] ids){refresh(c,Monitor.live);}
 static void refresh(Context c,Monitor s){
  AppWidgetManager wm=AppWidgetManager.getInstance(c);if(wm==null)return;
  ComponentName cn=new ComponentName(c,MeterWidget.class);if(wm.getAppWidgetIds(cn).length==0)return;
  RemoteViews v=new RemoteViews(c.getPackageName(),R.layout.widget);
  boolean ok=s!=null&&s.fresh();
  String label=ok?(s.e.recording?"REC":"LIVE"):s!=null&&s.e.paused?"PAUSED":s!=null&&s.running?"WAITING":"OFFLINE";
  v.setTextViewText(R.id.head,"C2 LINK   /   "+label+"   "+new SimpleDateFormat("HH:mm:ss",Locale.US).format(new Date()));
  v.setTextViewText(R.id.power,ok?Engine.fmt("%.3f W",s.e.latest.v[2]):"— W");
  v.setTextViewText(R.id.detail,ok?Engine.fmt("%.3f V   ·   %.3f A",s.e.latest.v[0],s.e.latest.v[1]):"Tap to open C2 Link");
  v.setOnClickPendingIntent(R.id.widget,launch(c));wm.updateAppWidget(cn,v);
 }
}
