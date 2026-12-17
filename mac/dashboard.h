static int liveMask=7;
static Session stats;
static Base sessionBase;
static RecordingTotals rec;
static int recordError;
static FILE *recording,*historyFile;
static int historyError,autoScan,remembered;
static NSButton *recordButton,*exportButton,*resetButton,*automatic;
static NSTextField *fileNotice;
static double height;
#define LIGHT 0xe8f0f9
#define MUTED 0x9eb3cc
#define MINT 0x50ddb8
#define BLUE 0x70acff
#define GOLD 0xffb45c
#define TILE 0x17273b
static unsigned colors[]={MINT,BLUE,GOLD};
static void panel(double x,double top,double w,double h,unsigned c,double radius){
 [rgb(c)setFill];[[NSBezierPath bezierPathWithRoundedRect:NSMakeRect(x,height-top-h,w,h) xRadius:radius yRadius:radius]fill];
}
static void printLabel(NSString *v,double x,double top,double width,double size,unsigned color,int numeric,int right){
 NSFont *font=numeric?[NSFont monospacedDigitSystemFontOfSize:size weight:0.25]:[NSFont systemFontOfSize:size weight:0.17];
 NSDictionary *attr=@{@"NSFont":font,@"NSColor":rgb(color)};
 NSSize s=[v sizeWithAttributes:attr];
 if(s.width>width){
  size*=width/s.width;
  font=[NSFont systemFontOfSize:size weight:0.18];attr=@{@"NSFont":font,@"NSColor":rgb(color)};s=[v sizeWithAttributes:attr];
 }
 [v drawAtPoint:NSMakePoint(x+(right?width-s.width:0),height-top-s.height) withAttributes:attr];
}
#define label(v,x,y,w,s,c) printLabel(v,x,y,w,s,c,0,0)
static NSString *reading(double x,int k){return k==2?fmt:@"%.3f",x]:fmt:@"%.4f",x];}
static NSString *field(int k){return stats.active&&stats.field[k][0]?[NSString stringWithUTF8String:stats.field[k]]:@"—";}
@interface C2_Plot:NSView
@end
@implementation C2_Plot
-(void)mouseDown:(NSEvent*)e{
 NSPoint p=[self convertPoint:[e locationInWindow] fromView:nil];NSRect b=[self bounds];
 double y=b.size.height-p.y,x=p.x-b.size.width+330;
 if(y>239&&y<270&&x>=0&&x<324){int m=liveMask^(1<<(int)(x/108));if(m)liveMask=m;[self setNeedsDisplay:YES];}
}
-(void)drawRect:(NSRect)r{
 NSRect area=[self bounds];double width=area.size.width;height=area.size.height;
 if(width<600||height<410)return;
 double card=(width-24)/3;
 NSString *names[]={@"VOLTAGE  /  V",@"CURRENT  /  A",@"POWER  /  W"};
 NSString *units[]={@"V",@"A",@"W"};
 NSString *keys[]={@"Min",@"Avg",@"Max"};
 for(int k=0;k<3;k++){
  double x=k*(card+12);
  panel(x,0,card,123,TILE,13);
  panel(x+16,17,7,7,colors[k],3.5);
  label(names[k],x+31,13,card-45,11,MUTED);
  printLabel(stats.active?reading(stats.points[stats.n-1].v[k],k):@"—",x+14,28,card-28,34,colors[k],1,0);
  double third=(card-28)/3;
  double a[]={stats.low[k],stats.mean[k],stats.high[k]};
  for(int j=0;j<3;j++){
   double tx=x+15+j*third;
   label(keys[j],tx,77,third-3,11,MUTED);
   printLabel(stats.count?reading(a[j],k):@"—",tx,93,third-4,14,LIGHT,1,0);
  }
 }
 double bottom=height-74,span=(bottom-287)/__builtin_popcount(liveMask);int lane=0;
 panel(0,239,width,bottom-239,0x132134,13);
 label(stats.paused?(stats.count?@"PAUSED   /   LAST READINGS":@"PAUSED"):@"LIVE TRACES",16,251,250,11,stats.paused?GOLD:LIGHT);
 label(@"60 s",230,251,60,11,MUTED);
 for(int k=0;k<3;k++)label(names[k],width-330+k*108,251,103,11,liveMask&(1<<k)?colors[k]:0x657388);
 double start=87,end=width-17,lastTime=stats.n?stats.points[stats.n-1].time:0;
 for(int k=0;k<3;k++){
  if(!(liveMask&(1<<k)))continue;
  double top=270+lane++*span,h=span-10,lo=1e12,hi=0;
  for(int i=0;i<stats.n;i++)if(lastTime-stats.points[i].time<=60){
   double v=stats.points[i].v[k];if(v<lo)lo=v;if(v>hi)hi=v;
  }
  if(lo>hi)lo=0;
  double pad=fmax((hi-lo)*.08,k==2?.01:.001);
  hi+=pad;lo=fmax(0,lo-pad);
  NSString *upper=fmt:@"%.3f %@",hi,units[k]],*lower=fmt:@"%.3f %@",lo,units[k]];
  printLabel(upper,3,top-2,74,11,colors[k],1,1);
  printLabel(lower,3,top+h-13,74,11,MUTED,1,1);
  for(int j=0;j<=2;j++)panel(start,top+j*h/2,end-start,1,0x293b51,0);
  for(int j=0;j<=4;j++)panel(start+j*(end-start)/4,top,1,h,0x293b51,0);
  NSBezierPath *path=[NSBezierPath bezierPath];[path setLineWidth:1.85];
  int first=1;double py=0;
  for(int i=0;i<stats.n;i++){
   Point p=stats.points[i];if(lastTime-p.time>60)continue;
   double px=end-(lastTime-p.time)*(end-start)/60;
   py=top+h*(hi-p.v[k])/(hi-lo);
   NSPoint pt=NSMakePoint(px,height-py);
   if(first||p.split)[path moveToPoint:pt];else [path lineToPoint:pt];first=0;
  }
  [rgb(colors[k])setStroke];[path stroke];
  if(!first)panel(end-3,py-3,6,6,colors[k],3);
 }
 NSString *ticks[]={@"−60 s",@"−45 s",@"−30 s",@"−15 s",@"Latest"};
 for(int j=0;j<=4;j++)label(ticks[j],start+(end-start)*j/4-(j==4?34:12),bottom-22,50,11,MUTED);
 bottom=125;panel(0,bottom+10,width,92,TILE,12);
 panel(14,bottom+68,width-28,1,0x30445c,0);
 double left=125,col=(width-left-6)/5;
 NSString *headers[]={@"CHARGE  /  mAh",@"ENERGY  /  Wh",@"ACTIVE TIME",@"ELAPSED TIME",@"SAMPLES"};
 label(@"TOTALS",16,bottom+17,125,10,MUTED);
 for(int j=0;j<5;j++)label(headers[j],left+col*j,bottom+17,col-7,10,MUTED);
 for(int i=0;i<2;i++){
  double y=bottom+36+i*35;
  unsigned long long rows=i?rec.rows:stats.count;
  unsigned long long sec=(unsigned long long)(i?rec.active:stats.seconds);
  unsigned long long ms=rows?(i?rec.base.previous:sessionBase.previous):0;
  unsigned tint=i?(recording||recordError?GOLD:BLUE):MINT;
  NSString *name=!i?(stats.paused?@"Session paused":@"Session"):recording?(stats.paused?@"CSV paused":@"●  Recording"):recordError?@"Partial recording":rec.rows?@"Last recording":@"Recording";
  label(name,16,y+1,left-24,14,i&&!rows&&!recording?MUTED:tint);
  NSString *items[]={fmt:@"%.3f",i?rec.mah:stats.mah],fmt:@"%.6f",i?rec.wh:stats.wh],
   fmt:@"%02llu:%02llu:%02llu",sec/3600,sec/60%60,sec%60],
   fmt:@"%02llu:%02llu:%02llu.%03llu",ms/3600000,ms/60000%60,ms/1000%60,ms%1000],fmt:@"%llu",rows]};
  for(int j=0;j<5;j++){
   BOOL blank=i&&!recording&&!rows;
   printLabel(blank?@"—":items[j],left+col*j,y,col-10,j<2?21:j==3?13:16,blank?MUTED:j<2?tint:LIGHT,1,0);
  }
 }
 bottom=height-143;
 NSString *fields[]={@"PROTOCOL",@"PD POWER",@"SOURCE",@"POSITION",@"PD VOLTAGE",@"PD CURRENT"};
 for(int k=0;k<6;k++){
  double x=6+k*width/6;
  label(fields[k],x,bottom+78,width/6-10,10,MUTED);
  label(field(k),x,bottom+94,width/6-12,15,k==0?MINT:LIGHT);
 }
 double *l=stats.current.lines;
 NSString *lines=stats.active?fmt:@"D+  %.3f V       D−  %.3f V       CC1  %.3f V       CC2  %.3f V",l[0],l[1],l[2],l[3]]:@"D+   —        D−   —        CC1   —        CC2   —";
 label(lines,6,bottom+121,width-226,12,MUTED);
 printLabel(@"Charge and energy estimated",width-215,bottom+121,208,12,MUTED,0,1);
}
@end

static NSPopUpButton *rate;
static Poll pollClock;
static NSTextField *autoLabel;
static NSButton *labelHit;
