static double W,H;
#define X 24
#define GX (X+16+(!stacked?((__builtin_popcount(mask)+1)/2):1)*75)
#define GY 175
#define GW (W-GX-44-(!stacked?(__builtin_popcount(mask)/2)*75:0))
#define GH (H-GY-301)
#define NY (H-271)
#define NX (X+16)
#define NW (W-X-56)
static double pxTime(double x){return leftT+(rightT-leftT)*(x-GX)/GW;}
static double px(double t){return series.n==1?GX+GW/2:GX+(t-leftT)*GW/(rightT-leftT);}
static NSString *stamp(double t){
 long long m=llround(t);
 return fmt:@"%02lld:%02lld:%02lld.%03lld",m/3600000,m/60000%60,m/1000%60,m%1000];
}
static void limitWindow(double start,double length){
 double first=series.v[0].t,last=fmax(first+1,series.v[series.n-1].t);
 length=fmin(last-first,fmax(length,series.step));leftT=fmax(first,fmin(last-length,start));rightT=leftT+length;
}
typedef struct {double x,y,w;int action;} Hit;
static Hit hits[40];static int hitCount;
static void buttonAt(NSString *title,double x,double y,double w,int action,int active){
 if(hitCount>=40)return;hits[hitCount++]=(Hit){x,y,w,action};
 panel(x,y,w,34,active?0x1a4147:0x24364b,8);
 label(title,x+12,y+8,w-23,13,active?MINT:LIGHT);
}
static unsigned inks[]={MINT,BLUE,GOLD,0xd4adff,0xff93b1,0x56d4e8};
static NSString *channels[]={@"Voltage",@"Current",@"Power",@"Energy",@"Charge",@"Resistance"};
static NSString *units6[]={@"V",@"A",@"W",@"Wh",@"mAh",@"Ω"};
static NSString *modes[]={@"Auto",@"Fit all",@"Zero-based"};
static NSString *number(double v,double step){
 if(!isfinite(v))return @"—";if(v==0)return @"0";
 int digits=step>0?fmax(6,fmin(15,ceil(log10(fabs(v)/step))+2)):6;
 return fmt:@"%.*g",digits,v];
}
static double durationMS(void){return fmax(1,series.v[series.n-1].t-series.v[0].t);}
static double navX(double t){return NX+NW*(t-series.v[0].t)/durationMS();}
static double navT(double x){return series.v[0].t+durationMS()*fmax(0,fmin(1,(x-NX)/NW));}
static void zoomAt(double factor,double fraction){
 fraction=fmax(0,fmin(1,fraction));double len=rightT-leftT;
 double next=fmin(durationMS(),fmax(series.step,len/factor));
 limitWindow(leftT+(len-next)*fraction,next);
}
static void toggleTrace(int i,int solo){
 int bit=1<<i;
 if(solo){
  if(mask==bit&&priorMask){mask=priorMask;priorMask=0;}
  else if(mask!=bit){if(!priorMask)priorMask=mask;mask=bit;}
 }else if(mask!=bit){mask^=bit;priorMask=0;}
 [[NSUserDefaults standardUserDefaults]setInteger:mask forKey:@"GraphMask"];
 graphRevision++;[shell setNeedsDisplay:YES];
}
static void axisEditor(void){
 NSAlert *a=[NSAlert new];[a setMessageText:@"Y-axis limits"];
 [a setInformativeText:@"Enter a minimum and maximum, or leave either blank for Auto. Fit all and Zero-based temporarily ignore saved limits."];
 NSView *v=[[NSView alloc]initWithFrame:NSMakeRect(0,0,390,211)];
 NSTextField *fields[12];
 for(int i=0;i<6;i++){
  NSTextField *name=[NSTextField labelWithString:fmt:@"%@  /  %@",channels[i],units6[i]]];
  [name setFrame:NSMakeRect(0,179-34*i,130,24)];[v addSubview:name];
  for(int j=0;j<2;j++){
   int k=2*i+j;NSTextField *f=[[NSTextField alloc]initWithFrame:NSMakeRect(136+j*128,178-34*i,120,26)];
   [f setPlaceholderString:j?@"Maximum":@"Minimum"];
   if(isfinite(pins[k]))[f setStringValue:fmt:@"%.15g",pins[k]]];
   fields[k]=f;[v addSubview:f];[f release];
  }
 }
 [a setAccessoryView:v];[v release];[a addButtonWithTitle:@"Apply"];[a addButtonWithTitle:@"Cancel"];[a addButtonWithTitle:@"Clear all"];
 for(;;){
  NSInteger rc=[a runModal];if(rc!=1000&&rc!=1002)break;
  int ok=1;double limits[12];
  for(int i=0;i<12;i++){
   const char *t=[[fields[i]stringValue]UTF8String];while(*t==' '||*t=='\t')t++;
   limits[i]=NAN;
   if(*t&&rc==1000){char *end;limits[i]=strtod(t,&end);while(*end==' '||*end=='\t')end++;
    if(*end||!isfinite(limits[i]))ok=0;}
   if(i%2&&!validBounds(limits[i-1],limits[i]))ok=0;
  }
  if(!ok){[a setInformativeText:@"Enter finite numbers with minimum below maximum. Blank sides are automatic."];continue;}
  memcpy(pins,limits,sizeof pins);axisMode=0;graphRevision++;break;
 }
 [a release];
}
typedef struct{
 NSBezierPath *line,*marks;double x,y,w,h;Band band;
 NSString *ticks[10];
} Layer;
typedef struct{
 Layer layers[6];int rev,key,bits,div,clipped,active,present;double width,height,left,right;
} ChartCache;
static ChartCache overview,mainChart;
static void emitPoint(void *ctx,int i,int first,int sideFlag,double u,double v){
 Layer *p=ctx;double x=p->x+u*p->w,y=height-p->y-v*p->h;
 if(first){[p->line moveToPoint:NSMakePoint(x,y)];[p->line lineToPoint:NSMakePoint(x+.2,y)];}
 else [p->line lineToPoint:NSMakePoint(x,y)];
 if(sideFlag){
  [p->marks moveToPoint:NSMakePoint(x-3,y-sideFlag*5)];[p->marks lineToPoint:NSMakePoint(x,y)];
  [p->marks lineToPoint:NSMakePoint(x+3,y-sideFlag*5)];
 }
}
static void buildPlot(ChartCache *c,int nav){
 if(c->key==sessionKey&&c->bits==mask&&c->width==W&&c->height==H&&
   (nav||(c->left==leftT&&c->right==rightT&&c->rev==graphRevision)))return;
 for(int k=0;k<6;k++){
  Layer *p=&c->layers[k];[p->line release];[p->marks release];for(int j=0;j<10;j++)[p->ticks[j]release];
 }
 *c=(ChartCache){.key=sessionKey,.bits=mask,.width=W,.height=H,.left=leftT,.right=rightT,.rev=graphRevision};
 int mode=nav?NAV_RANGE:axisMode,lanes=!nav&&stacked;
 double left=nav?series.v[0].t:leftT,len=nav?durationMS():rightT-leftT;
 int l=nav?0:lowerIndex(series,leftT,0),r=nav?series.n:lowerIndex(series,rightT,1);
 double lane=GH/(lanes?__builtin_popcount(mask):1);
 c->div=lanes&&lane<100?1:fmax(4,fmin(9,floor(lane/55)));
 int row=0;double *buf=mode==0?malloc((r-l)*sizeof(double)):NULL;
 unsigned char *offscreen=mode==0?calloc(r-l,1):NULL;
 for(int k=0;k<6;k++)if(mask&(1<<k)){
  Layer *p=c->layers+k;
  Band b=p->band=boundsFor(series,k,l,r,mode,pins[2*k],pins[2*k+1],buf,c->div);
  c->active|=b.active;c->present|=b.present;
  p->x=nav?NX:GX;p->w=nav?NW:GW;p->y=nav?NY+4:GY+(lanes?row++:0)*lane+5;p->h=nav?42:lane-10;
  p->line=[[NSBezierPath bezierPath]retain];p->marks=[[NSBezierPath bezierPath]retain];
  [p->line setLineWidth:nav?1:1.65];[p->marks setLineWidth:2.2];
  if(!nav){
   double step=(b.high-b.low)/c->div;
   for(int j=0;j<=c->div;j++){
    NSString *tick=b.present?fmt:@"%@ %@",number(j==c->div?b.low:b.high-step*j,step),units6[k]]:@"—";
    p->ticks[j]=[tick retain];
   }
   if(offscreen)for(int i=l;i<r;i++)if(!offscreen[i-l]&&side(b,value(series,i,k))){offscreen[i-l]=1;c->clipped++;}
  }
  emitPath(series,k,b,l,r,left,len,(int)p->w,!nav&&smoothing,emitPoint,p);
 }
 free(buf);free(offscreen);
}
static void chart(void){
 Sample *v=series.v;
 buttonAt(@"‹  Back",X,12,80,50,0);label(chartTitle,X+92,17,W-X-270,20,LIGHT);
 if(graphBytes)buttonAt(@"Save CSV…",W-150,12,125,51,1);
 double cell=(W-X-24)/6;
 for(int k=0;k<6;k++){
  double x=X+k*cell;int on=mask&(1<<k);
  hits[hitCount++]=(Hit){x,57,cell-6,52+k};hits[hitCount++]=(Hit){x,80,cell-6,52+k};
  panel(x,57,cell-6,57,on?TILE:0x111e30,9);
  NSString *name=fmt:@"%@  %@",on?@"✓":@"○",channels[k]];
  label(name,x+10,63,cell-24,12,on?inks[k]:MUTED);
  NSString *val=fmt:@"%@ %@",number(value(series,cursor,k),0),units6[k]];
  label(val,x+10,83,cell-24,16,on?LIGHT:MUTED);
 }
 NSString *modeTitle=fmt:@"%@  ↻",modes[axisMode]];buttonAt(modeTitle,X,123,103,61,axisMode!=0);buttonAt(@"Y-axis…",X+108,123,88,62,0);
 buttonAt(smoothing?@"Smooth":@"Raw",X+201,123,84,63,smoothing);
 buttonAt(stacked?@"Stacked":@"Overlay",X+290,123,89,64,stacked);
 buttonAt(@"−",W-206,123,40,65,0);buttonAt(@"+",W-161,123,40,66,0);buttonAt(@"Reset",W-116,123,92,67,0);
 panel(X,165,W-X-24,GH+38,0x132134,11);
 buildPlot(&overview,1);buildPlot(&mainChart,0);
 NSString *notice=mainChart.clipped?fmt:@"%d off-scale · Fit all to reveal",mainChart.clipped]:!mainChart.present?@"No readings in this interval":!mainChart.active?(rightT-leftT<durationMS()?@"Quiet interval":@"No activity in selected traces"):fmt:@"Window   %@",stamp(llround(rightT)-llround(leftT))];
 if(!mainChart.clipped&&mainChart.active&&axisMode==0){
  for(int k=0;k<12;k++)if((mask&(1<<(k/2)))&&isfinite(pins[k])){notice=@"Manual limits active";break;}
 }
 label(notice,X+390,131,W-X-602,12,mainChart.clipped?GOLD:MUTED);
 int ordinal=0;
 int a=selA<0?0:(selA<selB?selA:selB),b=selA<0?series.n-1:(selA<selB?selB:selA);
 if(selA>=0){double x=fmax(GX,px(v[a].t)),w=fmin(GX+GW,px(v[b].t))-x;if(w>0)panel(x,GY,w,GH,0x21414e,1);}
 for(int j=0;j<=4;j++){
  double x=GX+GW*j/4;panel(x,GY,1,GH,0x30445c,0);
  label(stamp(fmin(v[series.n-1].t,pxTime(x))),x-(j==4?86:42),GY+GH+4,91,10,MUTED);
 }
 double pointer=px(v[cursor].t);int inside=pointer>=GX&&pointer<=GX+GW;
 if(inside)panel(pointer,GY,1,GH,LIGHT,0);
 panel(NX,NY,NW,50,0x15273b,6);
 for(int k=0;k<6;k++)if(mask&(1<<k)){
  Layer *p=mainChart.layers+k;
  int right=!stacked&&ordinal%2;double dx=stacked?0:75*(ordinal/2);
  for(int j=0;j<=mainChart.div;j++){
   double y=p->y+j*p->h/mainChart.div;
   if(!ordinal||stacked)panel(GX,y,GW,1,0x30445c,0);
   printLabel(p->ticks[j],right?GX+GW+5+dx:GX-74-dx,y-6,69,11,inks[k],1,!right);
  }
  [rgb(inks[k])setStroke];[p->line stroke];[p->marks stroke];[overview.layers[k].line stroke];
  double raw=value(series,cursor,k);
  if(inside&&isfinite(raw))panel(pointer-3,p->y+p->h*project(p->band,raw,raw)-3,6,6,inks[k],3);
  ordinal++;
 }
 double x1=navX(leftT),x2=navX(rightT);
 [[NSColor colorWithSRGBRed:.02 green:.06 blue:.1 alpha:.68]setFill];
 [[NSBezierPath bezierPathWithRoundedRect:NSMakeRect(NX,height-NY-50,x1-NX,50) xRadius:0 yRadius:0]fill];
 [[NSBezierPath bezierPathWithRoundedRect:NSMakeRect(x2,height-NY-50,fmax(0,NX+NW-x2),50) xRadius:0 yRadius:0]fill];
 panel(x1,NY,x2-x1,2,MINT,0);panel(x1,NY+48,x2-x1,2,MINT,0);
 panel(x1-2,NY,4,50,MINT,2);panel(x2-2,NY,4,50,MINT,2);
 panel(series.n==1?NX+NW/2:navX(v[cursor].t),NY,1.5,50,LIGHT,0);
 Sample p=v[cursor];double totalWh=v[series.n-1].wh;
 NSString *percent=totalWh>0&&isfinite(p.wh)?fmt:@"%.2f%%",100*p.wh/totalWh]:@"—";
 if(p.wh>0&&p.wh<totalWh){if(100*p.wh/totalWh<.005)percent=@"<0.01%";if(100*p.wh/totalWh>=99.995)percent=@">99.99%";}
 NSString *wh=isfinite(p.wh)?fmt:@"%.6f Wh",p.wh]:@"—";
 NSString *detail=fmt:@"%@     Sample %d of %d      %@   ·   %@ of total",stamp(p.raw),cursor+1,series.n,wh,percent];
 label(detail,X+12,H-208,W-X-44,16,MINT);
 static Range selection;static int cachedA=-1,cachedB=-1,cachedSession;
 if(selA>=0&&(cachedA!=a||cachedB!=b||cachedSession!=sessionKey)){
  selection=measures(series,a,b);cachedA=a;cachedB=b;cachedSession=sessionKey;
 }
 Range m=selA<0?full:selection;
 panel(X,H-171,W-X-24,124,TILE,12);
 NSString *calc=fmt:@"Calculated    %@ Wh    ·    %@ mAh",isfinite(full.wh)?fmt:@"%.6f",full.wh]:@"—",isfinite(full.mah)?fmt:@"%.3f",full.mah]:@"—"];
 label(calc,X+16,H-158,365,15,MINT);
 if(chartMeter)label(chartMeter,X+395,H-158,W-X-435,15,BLUE);
 panel(X+16,H-128,W-X-56,1,0x30445c,0);
 NSString *span=fmt:@"%@    %@ – %@",selA<0?@"Full session":@"Selection",stamp(v[a].t),stamp(v[b].t)];
 label(span,X+16,H-115,W-X-62,13,MUTED);
 NSString *summary=fmt:@"%.6f Wh        %.3f mAh        %.4f W average        %.4f W peak",m.wh,m.mah,m.avg,m.peak];
 if(selA<0)summary=fmt:@"%.4f W average      %.4f W peak      ·      Percentage uses calculated energy",m.avg,m.peak];
if(!isfinite(m.avg)||!isfinite(m.wh)||!isfinite(m.mah)){
  summary=fmt:@"%@ Wh    %@ mAh    %@ W average    %@ W peak",number(m.wh,0),number(m.mah,0),number(m.avg,0),number(m.peak,0)];
 }
 label(summary,X+16,H-89,W-X-60,17,LIGHT);
 label(@"Option-click to isolate  ·  1–6 toggle  ·  0 reset  ·  Shift-drag for totals  ·  Drag overview to zoom",X,H-32,W-X-40,12,MUTED);
}
