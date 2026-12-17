package app.c2link.monitor;
import java.io.*;
import android.os.Bundle;
import java.util.Arrays;
import static app.c2link.monitor.Focus.*;
import android.app.*;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import static app.c2link.monitor.Engine.*;
import static app.c2link.monitor.Home.*;

final class HistoryView{
 final Home h;final File file;final Dialog dialog;
 Thread loader;Series data;LinearLayout body;TextView message,readout,range,energy,percent;SeekBar bar;Plot plot;
 boolean moving;
 HistoryView(Home home,File f){h=home;file=f;dialog=new androidx.activity.ComponentDialog(h,android.R.style.Theme_Material_NoActionBar);}
 int dp(float n){return h.dp(n);}
 LinearLayout fixed,host,head;
 ProgressBar progress;
 TextView delta;
 int reference=-1;
 long tap;
 void show(){
  if(h.viewer!=null)h.viewer.dialog.dismiss();h.viewer=this;
  ScrollView scroll=new ScrollView(h);scroll.setBackgroundColor(D);scroll.setFillViewport(true);
  host=h.box(null,false,D,0);
  host.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
  fixed=h.box(host,false,P,8);
  host.setOnApplyWindowInsetsListener((v,i)->{Insets b=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(b.left,b.top,b.right,b.bottom);return i;});
  body=h.box(null,false,D,14);scroll.addView(body);
  head=h.box(body,true,0,0);h.label(head,h.title(file),21,F);
  h.fixed(h.button(head,"Back",false,()->{dialog.dismiss();h.history();}),78);
  h.label(body,h.stamp(file)+(h.isOpen(file)?"   ·   Snapshot":""),13,S);
  message=h.label(body,"Reading saved samples…",14,M);
  dialog.setContentView(host);
  dialog.setOnDismissListener(d->{if(loader!=null)loader.interrupt();if(h.viewer==this)h.viewer=null;pool.shutdownNow();});
  dialog.show();
  length=restore==null?file.length():Math.min(file.length(),restore.getLong("graphLength",file.length()));
  loader=new Thread(()->{
   try{
    Series result=Series.load(file,h.getCacheDir(),length);
    h.runOnUiThread(()->{if(dialog.isShowing()&&!h.isDestroyed()){data=result;ready();}});
   }catch(IOException|RuntimeException ex){
    h.runOnUiThread(()->{if(dialog.isShowing())message.setText("Unable to open the graph. Check for complete readings and free storage.");});
   }
  });loader.start();
 }
 String clock(long t){return duration(t)+fmt(".%03d",t%1000);}
 void ready(){
  message.setText(fmt("%,d samples   ·   %s",data.size,clock(data.end-data.first)));
  controls();
  LinearLayout panel=h.box(body,false,P,10);
  range=h.label(panel,"",12,S);
  plot=new Plot();int height=h.getResources().getConfiguration().screenHeightDp;
  panel.addView(plot,-1,dp(Math.max(225,Math.min(470,height-545))));
  timeline=new Plot(true);panel.addView(timeline,-1,dp(56));
  feedback=h.label(panel,"",12,O);feedback.setVisibility(View.GONE);
  readout=h.label(fixed,"",13,F);
  delta=h.label(fixed,"",13,B);
  progress=new ProgressBar(h,null,android.R.attr.progressBarStyleHorizontal);
  progress.setMax(10000);fixed.addView(progress,-1,dp(5));
  LinearLayout strip=h.box(fixed,true,D,6);
  LinearLayout amount=h.box(strip,false,0,0);
  h.label(amount,"Energy so far",12,S);
  energy=h.label(amount,"",17,M);
  LinearLayout share=h.box(strip,false,0,0);
  h.fixed(share,98);
  h.label(share,"Share of total",12,S);
  percent=h.label(share,"",17,O);
  String meter=h.prefs.getString("meter:"+file.getName(),null);
  if(meter!=null)h.label(panel,"Meter   "+meter,14,B);
  String charge=data.finalMicroAh<0?"":fmt("    ·    %.3f mAh",data.finalMicroAh/1000.);
  h.label(panel,"Calculated   "+data.wh(data.size-1)+charge,14,F);
  if(meter!=null)h.label(panel,"Percentage uses the calculated energy total.",12,S);
  TextView axesText=h.label(body,"",12,S);axisRanges=axesText;
  LinearLayout row=h.box(body,true,0,0);
  h.button(row,"−",false,()->zoom(.5)).setContentDescription("Zoom out");
  h.button(row,"Full range",false,()->{data.full();update();});
  h.button(row,"+",false,()->zoom(2)).setContentDescription("Zoom in");
  bar=new SeekBar(h);bar.setMax(100000);bar.setContentDescription("Position in recording");
  h.add(body,bar);bar.getLayoutParams().height=dp(40);
  bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar b){}
   public void onStopTrackingTouch(SeekBar b){}
   public void onProgressChanged(SeekBar b,int x,boolean user){
    if(user){double t=data.first+data.durationMs()*(x/100000.);data.move(t-data.span/2);data.pick(t);moving=true;update();moving=false;}
   }
  });
  LinearLayout step=h.box(body,true,0,0);
  h.button(step,"‹  Previous",false,()->step(-1));h.button(step,"Next  ›",false,()->step(1));
  h.label(body,"Overlay uses the first selected scale at left. See all ranges below the totals. Drag to inspect. Pinch or slide two fingers to navigate. Drag the overview to select or move a window. Hold a tile to isolate or restore it.",13,S);
  LinearLayout extra=h.box(body,true,0,0);
  Button ref=h.button(extra,"Set reference",false,()->{});
  ref.setOnClickListener(v->{reference=reference<0?data.at:-1;ref.setText(reference<0?"Set reference":"Clear reference");update();});
  h.button(extra,"Export PNG",false,this::export);
  Button expand=h.button(head,"Expand",false,()->{});h.fixed(expand,76);
  expand.setOnClickListener(v->{
    boolean full=message.getVisibility()==View.VISIBLE;
    for(int i=1;i<body.getChildCount();i++)if(body.getChildAt(i)!=panel)body.getChildAt(i).setVisibility(full?View.GONE:View.VISIBLE);
    plot.getLayoutParams().height=dp(full?Math.max(150,height-330):Math.max(225,Math.min(470,height-545)));
    expand.setText(full?"Restore":"Expand");plot.requestLayout();
  });
  if(h.getResources().getConfiguration().orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE)expand.performClick();
  update();
 }
 void export(){
  try{
   Bitmap image=Bitmap.createBitmap(plot.getWidth(),plot.getHeight()+fixed.getHeight(),Bitmap.Config.ARGB_8888);
   Canvas c=new Canvas(image);c.drawColor(P);plot.draw(c);c.translate(0,plot.getHeight());fixed.draw(c);
   File target=new File(h.getCacheDir(),"chart.png");
   try(FileOutputStream out=new FileOutputStream(target)){image.compress(Bitmap.CompressFormat.PNG,100,out);}
   h.startActivityForResult(new android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).setType("image/png").putExtra(android.content.Intent.EXTRA_TITLE,"C2-Link.png"),17);
  }catch(Exception ex){h.say("Unable to export image");}
 }
 void step(int dir){
  data.at=Math.max(0,Math.min(data.size-1,data.at+dir));long t=data.time(data.at);
  if(t<data.left||t>data.left+data.span)data.move(t-data.span/2);
  update();
 }
 void zoom(double amount){
  double anchor=(data.time(data.at)-data.left)/data.span;
  if(anchor<0||anchor>1)anchor=.5;
  data.zoom(amount,anchor,anchor);if(data.time(data.at)<data.left||data.time(data.at)>data.left+data.span)data.pick(data.left+anchor*data.span);update();
 }
 void update(){
  int a=data.at;long t=data.time(a);
  long l=Math.round(data.left),r=Math.min(data.end,Math.round(data.left+data.span));
  range.setText(clock(l)+" – "+clock(r)+"  ·  "+clock(r-l)+"  ·  "+modes[mode]);
  if(!moving)bar.setProgress((int)Math.round((t-data.first)*100000./data.durationMs()));
  readout.setText(clock(data.raw(a))+fmt("   ·   Sample %,d",a+1));
  double total=data.value(data.size-1,3);
  progress.setProgress(total>0?(int)Math.round(10000*data.value(a,3)/total):0);
  delta.setVisibility(reference<0?View.GONE:View.VISIBLE);
  if(reference>=0)delta.setText(fmt("Δ %+.3f s   %+.6f Wh   %+.3f W",(data.raw(a)-data.raw(reference))/1000.,data.value(a,3)-data.value(reference,3),data.value(a,2)-data.value(reference,2)));
  energy.setText(data.wh(a));percent.setText(data.share(a));
  for(int k=0;k<6;k++){
   boolean on=(mask&(1<<k))!=0;
   tiles[k].setText((on?"✓ ":"○ ")+names[k]+"\n"+number(data.value(a,k),0)+" "+Focus.units[k]);
   tiles[k].setTextColor(on?inks[k]:S);tiles[k].setSelected(on);
  }
  plot.invalidate();timeline.invalidate();
 }
 final int[] inks={M,B,O,0xffd4adff,0xffff93b1,0xff56d4e8};
 final Button[] tiles=new Button[6];
 final java.util.concurrent.ExecutorService pool=java.util.concurrent.Executors.newSingleThreadExecutor();
 int mask,solo,mode,generation;boolean smooth,stack;Plot timeline;TextView feedback,axisRanges;
 Bundle restore;long length;double[] limits=new double[12];
 void save(Bundle b){
  b.putString("graphPath",file.getName());b.putLong("graphLength",length);
  if(data==null){if(restore!=null)b.putBundle("graphState",restore.getBundle("graphState"));return;}
  Bundle g=new Bundle();g.putDoubleArray("limits",limits);g.putInt("mode",mode);g.putInt("at",data.at);
  g.putDouble("l",data.left);g.putDouble("span",data.span);g.putBoolean("smooth",smooth);g.putInt("solo",solo);
  b.putBundle("graphState",g);
 }
 String number(double v,double step){
  if(!Double.isFinite(v))return "—";if(v==0)return "0";
  int n=step>0?Math.min(15,Math.max(6,(int)Math.ceil(Math.log10(Math.abs(v)/step))+2)):6;
  java.math.BigDecimal b=java.math.BigDecimal.valueOf(v).round(new java.math.MathContext(n)).stripTrailingZeros();return Math.abs(v)>=1e6||Math.abs(v)<.0001?b.toString():b.toPlainString();
 }
 void controls(){
  mask=h.prefs.getInt("graphMask",7)&63;if(mask==0)mask=7;
  stack=h.prefs.getBoolean("graphStack",false);Arrays.fill(limits,Double.NaN);
  Bundle g=restore==null?null:restore.getBundle("graphState");
  if(g!=null){
   mode=g.getInt("mode");solo=g.getInt("solo");limits=g.getDoubleArray("limits");smooth=g.getBoolean("smooth");
   data.at=Math.min(data.size-1,g.getInt("at"));data.span=Math.min(data.durationMs(),g.getDouble("span"));data.move(g.getDouble("l"));
  }
  LinearLayout strip=null;
  for(int i=0;i<6;i++){
   final int k=i;if(i%3==0)strip=h.box(body,true,0,0);
   Button tile=tiles[i]=h.button(strip,"",false,()->toggle(k,false));
   tile.setTextSize(12);tile.setOnLongClickListener(v->{toggle(k,true);return true;});
  }
  strip=h.box(body,true,0,0);
  h.button(strip,"Chart",false,()->DashboardKt.chartOptions(this));
  Button sm=h.button(strip,smooth?"Smooth":"Raw",false,()->{});
  sm.setOnClickListener(v->{smooth=!smooth;sm.setText(smooth?"Smooth":"Raw");generation++;update();});
  Button layout=h.button(strip,stack?"Stacked":"Overlay",false,()->{});
  layout.setOnClickListener(v->{stack=!stack;layout.setText(stack?"Stacked":"Overlay");h.prefs.edit().putBoolean("graphStack",stack).apply();generation++;update();});
 }
 void toggle(int k,boolean isolate){
  int bit=1<<k;
  if(isolate){if(mask==bit&&solo!=0){mask=solo;solo=0;}else if(mask!=bit){if(solo==0)solo=mask;mask=bit;}}
  else if(mask!=bit){mask^=bit;solo=0;}
  h.prefs.edit().putInt("graphMask",mask).apply();generation++;update();
 }
 void edit(){
  ScrollView scroll=new ScrollView(h);LinearLayout list=h.box(null,false,D,16);scroll.addView(list);
  RadioGroup choices=new RadioGroup(h);h.add(list,choices);
  for(int i=0;i<3;i++){RadioButton rb=new RadioButton(h);rb.setText(modes[i]);rb.setTextColor(F);rb.setId(100+i);choices.addView(rb);}
  choices.check(100+mode);
  h.label(list,"Limits apply in Auto. Leave either side blank to follow the data. Fit all shows every reading and keeps your limits.",13,S);
  EditText[] fields=new EditText[12];
  for(int k=0;k<6;k++){
   h.label(list,names[k]+"  /  "+Focus.units[k],14,inks[k]);LinearLayout row=h.box(list,true,0,0);
   for(int i=2*k;i<2*k+2;i++){
    EditText t=fields[i]=new EditText(h);h.add(row,t);t.setTextColor(F);t.setHintTextColor(S);t.setHint(i%2==0?"Minimum":"Maximum");t.setSingleLine();
    t.setInputType(0x3002);t.setContentDescription(names[k]+(i%2==0?" minimum":" maximum"));if(Double.isFinite(limits[i]))t.setText(java.math.BigDecimal.valueOf(limits[i]).stripTrailingZeros().toPlainString());
   }
  }
  AlertDialog d=h.dialog("Vertical scales").setView(scroll).setPositiveButton("Apply",null).setNeutralButton("Clear limits",null).show();
  d.getButton(-3).setOnClickListener(v->{for(EditText f:fields)f.setText("");choices.check(100);});
  d.getButton(-1).setOnClickListener(v->{
   double[] next=new double[12];for(int i=0;i<12;i++){
    String str=fields[i].getText().toString().trim().replace(',','.');
    try{next[i]=str.isEmpty()?Double.NaN:Double.parseDouble(str);
     if(!str.isEmpty()&&!Double.isFinite(next[i]))throw new NumberFormatException();
     if(i%2==1&&!valid(next[i-1],next[i]))throw new NumberFormatException();
    }catch(NumberFormatException e){fields[i].requestFocus();fields[i].setError("Enter finite limits with minimum below maximum");return;}
   }
   limits=next;mode=choices.getCheckedRadioButtonId()-100;generation++;d.dismiss();update();
  });
 }
 final class Plot extends View{
  final boolean nav;
  final Paint p=new Paint(1);
  float start,width,downX,downY,focusX,focusWidth;double base,span0;int drag;boolean multi,running;
  Drawing shown;
  Plot(){this(false);}
  Plot(boolean n){super(h);nav=n;setContentDescription(n?"Full recording. Drag to select a time window":"Recording graph. Drag to inspect or pinch to zoom");}
  class Drawing{
   final int w=getWidth(),height=getHeight(),key=nav?mask:generation,bits=mask,style=nav?NAV:mode;
   final boolean lanes=!nav&&stack,filter=!nav&&smooth;
   final double l=nav?data.first:data.left,len=nav?data.durationMs():data.span;
   final double[] pins=limits;
   final int count=lanes?Integer.bitCount(bits):1;
   final float margin=nav?dp(4):dp(62),size=w-margin-dp(6),lane=(float)height/count;
   final int div=lanes&&lane<dp(110)?1:Math.max(3,Math.min(8,(int)(lane/dp(54))));
   final Path[] lines=new Path[6],marks=new Path[6];
   final float[] top=new float[6];final String[][] labels=new String[6][];
   final float usable=lane-(nav?dp(10):dp(20));
   Focus.Frame f;
   boolean matches(){return w==getWidth()&&height==getHeight()&&key==(nav?mask:generation)&&(nav||l==data.left&&len==data.span);}
   void build(){
    f=new Focus.Frame(data,bits,l,len,style,pins,div);
    int row=0;for(int k=0;k<6;k++)if(f.axes[k]!=null){
     Axis axis=f.axes[k];Path line=lines[k]=new Path(),dots=marks[k]=new Path();
     float y0=top[k]=(lanes?row++:0)*lane+(nav?dp(5):dp(10));
     labels[k]=new String[div+1];double step=(axis.top-axis.bottom)/div;
     for(int j=0;j<=div;j++)labels[k][j]=axis.present?number(j==div?axis.bottom:axis.top-j*step,step)+" "+Focus.units[k]:"—";
     Focus.path(data,k,axis,f.l,f.r,l,len,(int)size,filter,(i,first,side,x,y)->{
      float xx=margin+(float)x*size,yy=y0+(float)y*usable;
      if(first){line.moveTo(xx,yy);line.lineTo(xx+.3f,yy);}else line.lineTo(xx,yy);
      if(side!=0){dots.moveTo(xx-4,yy+side*7);dots.lineTo(xx,yy);dots.lineTo(xx+4,yy+side*7);}
     });
    }
   }
  }
  void request(){
   if(running||pool.isShutdown())return;
   Drawing d=new Drawing();running=true;
   pool.execute(()->{
    d.build();h.runOnUiThread(()->{
     running=false;if(!dialog.isShowing()||h.viewer!=HistoryView.this)return;
     if(d.matches()){
      shown=d;
      if(!nav){
       Focus.Frame f=d.f;
       String note=!f.present?"No readings in this interval":!f.active?(d.len<data.durationMs()?"Selected traces are quiet here":"No activity in selected traces"):f.clipped>0?f.clipped+" off-scale samples · use Fit all":"";
       if(!d.lanes&&Integer.bitCount(d.bits)>1){
        StringBuilder sb=new StringBuilder();
        for(int k=0;k<6;k++)if(d.labels[k]!=null)sb.append(sb.length()==0?"":"\n").append(names[k]).append("   ").append(d.labels[k][d.div]).append(" – ").append(d.labels[k][0]);
        axisRanges.setText(sb.toString());axisRanges.setVisibility(VISIBLE);
       }else axisRanges.setVisibility(GONE);
       feedback.setText(note);feedback.setVisibility(note.isEmpty()?GONE:VISIBLE);
      }
     }
     invalidate();
    });
   });
  }
  void line(Canvas c,float x,float y,float x2,float y2,int color,float thickness){
   p.setColor(color);p.setStrokeWidth(thickness);c.drawLine(x,y,x2,y2,p);
  }
  protected void onDraw(Canvas c){
   start=nav?dp(4):dp(62);width=getWidth()-start-dp(6);if(width<=1)return;
   Drawing d=shown;if(d==null||!d.matches()){request();if(d==null||d.bits!=mask||d.w!=getWidth())return;}
   int first=Integer.numberOfTrailingZeros(mask);
   if(nav)c.drawColor(D);
   for(int k=0;k<6;k++)if(d.lines[k]!=null){
    float y0=d.top[k];Axis axis=d.f.axes[k];
    if(!nav&&(d.lanes||k==first)){
     for(int j=0;j<=d.div;j++){
      float y=y0+d.usable*j/d.div;
      line(c,start,y,start+width,y,0xff30445c,1);
      String txt=d.labels[k][j];p.setStyle(Paint.Style.FILL);p.setColor(inks[k]);p.setTextSize(dp(10));
      if(p.measureText(txt)>start-6)p.setTextSize(p.getTextSize()*(start-6)/p.measureText(txt));
      c.drawText(txt,0,y+dp(3),p);
     }
     for(int j=0;j<5;j++){float x=start+width*j/4;line(c,x,y0,x,y0+d.usable,0xff30445c,1);}
    }
    p.setColor(inks[k]);p.setStyle(Paint.Style.STROKE);p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeWidth(dp(nav?1:1.5f));
    c.drawPath(d.lines[k],p);p.setStrokeWidth(dp(2));c.drawPath(d.marks[k],p);
   }
   p.setStyle(Paint.Style.FILL);
   if(nav){
    float a=start+width*(float)((data.left-data.first)/data.durationMs()),b=a+width*(float)(data.span/data.durationMs());
    p.setColor(0xa5091420);c.drawRect(0,0,a,getHeight(),p);c.drawRect(b,0,getWidth(),getHeight(),p);
    p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(dp(2));p.setColor(M);c.drawRect(a,dp(2),b,getHeight()-dp(2),p);
   }
   double frac=data.size==1?.5:(data.time(data.at)-d.l)/d.len;
   if(frac<0||frac>1)return;
   float x=start+width*(float)frac;line(c,x,0,x,getHeight(),F,dp(1));p.setStyle(Paint.Style.FILL);
   if(!nav)for(int k=0;k<6;k++)if(d.lines[k]!=null){
    double v=data.value(data.at,k);if(!Double.isFinite(v))continue;
    float y=d.top[k]+(float)d.f.axes[k].y(v,v)*d.usable;
    p.setColor(D);c.drawCircle(x,y,dp(5),p);p.setColor(inks[k]);c.drawCircle(x,y,dp(3),p);
   }
  }
  float pos(float x){return Math.max(0,Math.min(1,(x-start)/Math.max(1,width)));}
  double instant(float x){return data.first+pos(x)*data.durationMs();}
  public boolean onTouchEvent(MotionEvent e){
   float x=e.getX();int t=e.getActionMasked();
   if(t==0){
    if(!nav && tap!=0 && e.getEventTime()-tap<280 && Math.abs(x-downX)<dp(28)){data.full();update();multi=true;tap=0;return true;}
    tap=0;
    downX=x;downY=e.getY();base=data.left;span0=data.span;multi=false;drag=0;
    if(nav){
     getParent().requestDisallowInterceptTouchEvent(true);
     double a=start+width*(data.left-data.first)/data.durationMs(),b=a+width*span0/data.durationMs();
     drag=span0==data.durationMs()?1:Math.abs(x-a)<dp(12)&&Math.abs(x-a)<=Math.abs(x-b)?2:Math.abs(x-b)<dp(12)?3:x>a&&x<b?4:1;
    }
   }
   if(e.getPointerCount()>=2&&!nav){
    getParent().requestDisallowInterceptTouchEvent(true);
    float center=pos((x+e.getX(1))/2),dist=Math.max(1,(float)Math.hypot(x-e.getX(1),e.getY()-e.getY(1)));
    if(multi&&t==2){data.zoom(dist/focusWidth,focusX,center);data.pick(data.left+center*data.span);update();}
    multi=true;focusX=center;focusWidth=dist;
   }else if(!multi&&(t==2||t==1)){
    if(nav){
     double at=instant(x);
     if(t==1&&Math.abs(x-downX)<dp(3)){data.span=span0;data.move(at-span0/2);data.pick(at);}
     else if(drag==4)data.move(base+instant(x)-instant(downX));
     else if(drag==2)data.section(Math.min(at,base+span0-data.minStep),base+span0);
     else if(drag==3)data.section(base,Math.max(base+data.minStep,at));
     else if(Math.abs(x-downX)>=dp(3))data.section(at,instant(downX));
     update();
    }else{
     if(Math.abs(x-downX)>dp(3)&&Math.abs(x-downX)>Math.abs(e.getY()-downY)){drag=1;getParent().requestDisallowInterceptTouchEvent(true);}
     if(t==1&&drag==0){tap=e.getEventTime();performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);}
     if(t==1||drag!=0){data.pick(data.left+pos(x)*data.span);update();}
    }
   }
   if(t==1||t==3)getParent().requestDisallowInterceptTouchEvent(false);return true;
  }
 }
}
