@interface NSEvent (C2Clicks)
-(NSInteger)clickCount;-(unsigned short)keyCode;
@end
#include "graph.h"
@interface NSObject (Layout)
-(void)layout;
@end
static uint64_t usbID;
static double lastWatch,lastPaint;
static int dragMode;static double dragX,dragStart,dragEnd,lastX=-1,lastY;
static BOOL off(NSString *key){return [[NSUserDefaults standardUserDefaults]boolForKey:key];}
static void navigate(int i){
 loadToken++;page=i;hitCount=0;dragMode=0;
 [controller layout];if(page==5){[win makeFirstResponder:shell];NSPoint mouse=[win mouseLocationOutsideOfEventStream];lastX=mouse.x;lastY=mouse.y;}[shell setNeedsDisplay:YES];
}
static void watch(void){
 if(!modal)pollGraph();
 double t=now();
 if(!usbBusy&&!modal&&t-lastWatch>2&&(!off(@"USBManual")||page==1)){
  lastWatch=t;uint64_t found=connectedUSB();
  if(usbID!=found){
   usbID=found;memset(shown,0,sizeof shown);
   if(found&&!off(@"USBManual")&&page!=4)usbBegin(USB_LIST);
   else [usbStatus setStringValue:found?@"Meter detected. Choose Check slots.":@"Connect the C2 Pro’s PC port with a USB data cable."];
   [shell setNeedsDisplay:YES];
  }
 }
 if(page==5&&!dragMode&&!modal){
  NSPoint p=[shell convertPoint:[win mouseLocationOutsideOfEventStream] fromView:nil];
  int moved=lastX!=p.x||lastY!=p.y;lastX=p.x;lastY=p.y;
  if(moved&&p.x>=GX&&p.x<=GX+GW&&H-p.y>=GY&&H-p.y<=GY+GH){
   int i=nearest(series,pxTime(p.x));if(i!=cursor){cursor=i;[shell setNeedsDisplay:YES];}
  }
 }
 if(page!=5&&page!=2&&t-lastPaint>.5){lastPaint=t;[shell setNeedsDisplay:YES];}
}
static void act(int a){
 if(a<5){navigate(a);return;}
 if(a==10&&!usbBusy)usbBegin(USB_LIST);
 if(a==11&&usbBusy)atomic_store(&usbStop,1);
 if(a>=12&&a<=15&&!usbBusy&&shown[(a-12)/2].n){viewUSB=a%2;usbBegin((a-12)/2);}
 if(a==20)openFile(nil);
 if(a==21)offset-=6;
 if(a==22)offset+=6;
 if(a>=23&&a<29&&offset+a-23<(int)[recent() count])openFile([recent() objectAtIndex:offset+a-23]);
 if(a==30||a==31){
  NSString *key=a==30?@"USBManual":@"NoRetry";
  [[NSUserDefaults standardUserDefaults]setBool:!off(key) forKey:key];
  if(a==30&&!off(key)){usbID=0;lastWatch=0;}
 }
 if(a==40&&!usbBusy)usbBegin(USB_SCAN_ONLY);
 if(a==41&&!usbBusy&&usbJob)usbSave(1);
 if(a==42&&!usbBusy&&usbJob){
  NSPasteboard *board=[NSPasteboard generalPasteboard];[board clearContents];
  BOOL ok=[board setString:fmt:@"%s",usbJob->report] forType:@"public.utf8-plain-text"];
  [usbStatus setStringValue:ok?@"USB report copied.":@"Could not copy. Use Save report."];
 }
 if(a==50)navigate(origin);
 if(a==51&&graphBytes)saveGraph();
 if(a>=52&&a<=57)toggleTrace(a-52,0);
 if(a==61){axisMode=(axisMode+1)%3;graphRevision++;}
 if(a==62)axisEditor();
 if(a==63){smoothing=!smoothing;graphRevision++;}
 if(a==64){stacked=!stacked;[[NSUserDefaults standardUserDefaults]setBool:stacked forKey:@"GraphStacked"];graphRevision++;}
 if(a==65||a==66){double u=(series.v[cursor].t-leftT)/(rightT-leftT);zoomAt(a==65?.5:2,u>=0&&u<=1?u:.5);}
 if(a==67)fit();
 [shell setNeedsDisplay:YES];
}
@interface C2Shell:NSView
@end
@implementation C2Shell
-(void)drawRect:(NSRect)dirty{
 NSRect bounds=[self bounds];W=bounds.size.width;H=height=bounds.size.height;hitCount=0;
 panel(0,0,W,H,0x0b1421,0); NSString *nav[]={@"Monitor",@"USB recordings",@"Recordings",@"Settings",@"Diagnostics"};
 if(page==5){chart();return;}
 if(pending&&pending->token==loadToken)label(@"Opening recording…",X+245,27,180,14,MINT);
 label(nav[page],X,22,218,24,LIGHT);
 double w=W-X-24;
 if(page==0){
  for(int i=0;i<4;i++)panel(W-270+i*6,83-i*4,4,4+i*4,i<qualityLevel?MINT:0x314156,1);
  panel(X,101,w,48,TILE,11);
  label(stats.paused?@"Ⅱ   Paused":recording?@"●   Recording":phase==C2_Retry?@"Reconnecting":@"Session",X+12,115,105,14,stats.paused?GOLD:recording?0xff9999:MUTED);
 }
 if(page==1){
  if(usbBusy)buttonAt(@"Cancel",W-144,19,120,11,0);else buttonAt(@"Check slots",W-158,19,134,10,1);
  for(int i=0;i<2;i++){
   MeterSlot s=shown[i];double y=118+i*186;
   panel(X,y,w,166,s.n?TILE:0x111e30,14);
   NSString *title=fmt:@"Recording %d",i+1];
   label(title,X+20,y+18,200,20,s.n?LIGHT:MUTED);
   BOOL checked=!usbBusy&&usbJob&&!usbJob->error&&usbJob->selected!=USB_SCAN_ONLY&&usbID;
   label(s.n?@"●   Available":checked?@"Empty slot":@"Unchecked",X+219,y+22,170,13,s.n?MINT:MUTED);
   if(!s.n)continue;
   NSString *summary=fmt:@"%@     ·     %u samples     ·     %.4g SPS",stamp((s.n-1.)*s.ms),s.n,1000./s.ms];
   label(summary,X+20,y+60,w-40,15,MUTED);
   NSString *numbers=fmt:@"%.6f Wh      %.3f mAh",s.mwh/1000.,s.mah];
   label(numbers,X+20,y+111,w-330,21,LIGHT);
   if(!usbBusy){buttonAt(@"Save CSV…",W-303,y+106,120,12+2*i,0);buttonAt(@"View graph",W-173,y+106,128,13+2*i,1);}
  }
  label(@"The meter keeps both recordings. CSV energy and charge are calculated from samples.",X,508,w,13,MUTED);
  label(@"Open Diagnostics to scan the USB bus or save a transfer report.",X,537,w,13,MUTED);
 }
 if(page==2){
  buttonAt(@"Open CSV…",W-159,20,135,20,1);
  label(@"Recent files on this Mac   ·   Open an existing C2 Link or ATK-C CSV to add it here.",X,71,w,14,MUTED);
  NSArray *items=recent();int count=(int)[items count];
  if(!count)label(@"Your saved recordings and exported sessions will appear here.",X,149,w,17,LIGHT);
  for(int i=0;i<6&&offset+i<count;i++){
   NSString *p=[items objectAtIndex:offset+i];struct stat st;int ok=!stat([p fileSystemRepresentation],&st);
   double y=112+i*78;panel(X,y,w,68,TILE,11);
   label([[p lastPathComponent]stringByDeletingPathExtension],X+17,y+9,w-206,16,LIGHT);
   char date[90]="File moved or unavailable";struct tm local;
   if(ok&&localtime_r(&st.st_mtime,&local))strftime(date,sizeof date,"%d %b %Y    ·    %H:%M",&local);
   NSString *meta=ok?fmt:@"%s     ·     %.1f KB",date,st.st_size/1024.]:fmt:@"%s",date];
   label(meta,X+17,y+36,w-210,13,MUTED);
   if(ok)buttonAt(@"View graph",W-167,y+16,123,23+i,0);
  }
  if(offset)buttonAt(@"Previous",X,593,112,21,0);
  if(offset+6<count)buttonAt(@"Next",W-124,593,100,22,0);
 }
 if(page==3){
  panel(X,86,w,275,TILE,14);
  label(@"Connection",X+20,106,200,18,LIGHT);
  label(@"Retry after signal loss and keep the CSV open",X+20,199,w-185,15,LIGHT);
  buttonAt(off(@"NoRetry")?@"Off":@"On",W-138,190,82,31,!off(@"NoRetry"));
  label(@"Detect USB recordings automatically",X+20,254,w-185,15,LIGHT);
  buttonAt(off(@"USBManual")?@"Off":@"On",W-138,245,82,30,!off(@"USBManual"));
  label(@"Bluetooth sampling rate",X+20,308,w-210,15,LIGHT);
  label(@"Reset leaves the session paused. Resume continues without a timestamp gap.",X,394,w,14,MUTED);
  label(@"Live readings use Bluetooth. USB is used for saved recordings only.",X,426,w,14,MUTED);
 }
 if(page==4){
  panel(X,116,w,250,TILE,14);label(@"USB connection",X+18,136,260,19,LIGHT);
  if(usbBusy)buttonAt(@"Cancel transfer",X+18,297,153,11,0);
  else{
   buttonAt(@"Scan USB only",X+18,297,153,40,0);
   if(usbJob){
    NSString *info=fmt:@"%u devices     ·     %u candidates     ·     %u replies     ·     %u sample bytes",usbJob->devices,usbJob->candidates,usbJob->frames,usbJob->received];
    label(info,X+18,186,w-40,15,LIGHT);
    label((usbJob->error?fmt:@"%s",usbJob->error]:@"Complete"),X+18,227,w-40,14,usbJob->error?GOLD:MINT);
    buttonAt(@"Copy report",X+182,297,136,42,0);buttonAt(@"Save report…",X+330,297,150,41,1);
   }
  }
  label(@"Save the report before scanning again. Reports include device IDs and omit sample values.",X,398,w,14,MUTED);
 }
}
-(void)mouseDown:(NSEvent*)e{
 NSPoint p=[self convertPoint:[e locationInWindow] fromView:nil];double y=H-p.y;
 if(modal)return;
 for(int i=0;i<hitCount;i++){Hit b=hits[i];if(p.x>=b.x&&p.x<=b.x+b.w&&y>=b.y&&y<=b.y+34){
  if(b.action>=52&&b.action<=57&&([e modifierFlags]&(1UL<<19))){toggleTrace(b.action-52,1);return;}
  modal=1;act(b.action);modal=0;return;
 }}
 if(page==5&&p.x>=NX&&p.x<=NX+NW&&y>=NY&&y<=NY+50){
  dragX=p.x;dragStart=leftT;dragEnd=rightT;double x1=navX(leftT),x2=navX(rightT);
  dragMode=rightT-leftT>=durationMS()?3:fabs(dragX-x1)<7&&fabs(dragX-x1)<=fabs(dragX-x2)?4:fabs(dragX-x2)<7?5:dragX>x1&&dragX<x2?6:3;
  return;
 }
 if(page==5&&p.x>=GX&&p.x<=GX+GW&&y>=GY&&y<=GY+GH){
  if([e clickCount]==2){act(67);return;}
  dragMode=([e modifierFlags]&(1UL<<17))?2:1;dragX=p.x;dragStart=leftT;
  cursor=nearest(series,pxTime(p.x));if(dragMode==2)selA=selB=cursor;[self setNeedsDisplay:YES];
 }
}
-(void)mouseUp:(NSEvent*)e{
 if(dragMode>=3){
  double x=[self convertPoint:[e locationInWindow] fromView:nil].x;
  if(fabs(x-dragX)<3){double t=navT(x);limitWindow(t-(dragEnd-dragStart)/2,dragEnd-dragStart);cursor=nearest(series,t);[self setNeedsDisplay:YES];}
 }
 dragMode=0;
}
-(void)mouseDragged:(NSEvent*)e{
 if(page!=5||!dragMode)return;
 NSPoint p=[self convertPoint:[e locationInWindow] fromView:nil];double len=rightT-leftT;
 if(dragMode>=3){
  double a=navT(dragX),b=navT(p.x);
  if(dragMode==3&&fabs(p.x-dragX)>=3)limitWindow(fmin(a,b),fabs(a-b));
  if(dragMode==4){b=fmin(b,dragEnd-series.step);limitWindow(b,dragEnd-b);}
  if(dragMode==5)limitWindow(dragStart,b-dragStart);
  if(dragMode==6)limitWindow(dragStart+b-a,dragEnd-dragStart);
  [self setNeedsDisplay:YES];return;
 }
 if(dragMode==1)limitWindow(dragStart+(dragX-p.x)*len/GW,len);
 cursor=nearest(series,pxTime(fmin(GX+GW,fmax(GX,p.x))));if(dragMode==2)selB=cursor;[self setNeedsDisplay:YES];
}
-(void)scrollWheel:(NSEvent*)e{
 if(page!=5)return;
 NSPoint p=[self convertPoint:[e locationInWindow] fromView:nil];
 if(p.x<GX||p.x>GX+GW||H-p.y<GY||H-p.y>GY+GH)return;
 double dx=[e scrollingDeltaX],dy=[e scrollingDeltaY];
 if(fabs(dx)>fabs(dy))limitWindow(leftT-dx*(rightT-leftT)/GW,rightT-leftT);
 else zoomAt(exp(fmax(-.65,fmin(.65,dy*.036))),(p.x-GX)/GW);
 cursor=nearest(series,pxTime(p.x));[self setNeedsDisplay:YES];
}
-(void)magnifyWithEvent:(NSEvent*)e{
 if(page!=5)return;
 NSPoint p=[self convertPoint:[e locationInWindow] fromView:nil];
 zoomAt(fmax(.1,1+[e magnification]),(p.x-GX)/GW);[self setNeedsDisplay:YES];
}
-(BOOL)acceptsFirstResponder{return YES;}
-(void)keyDown:(NSEvent*)e{
 if(page==5&&([e keyCode]==123||[e keyCode]==124)){cursor=fmax(0,fmin(series.n-1,cursor+([e keyCode]==123?-1:1)));double t=series.v[cursor].t;if(t<leftT||t>rightT)limitWindow(t-(rightT-leftT)*.5,rightT-leftT);[self setNeedsDisplay:YES];return;}
 const char *key=[[e charactersIgnoringModifiers]UTF8String];
 if(page==5&&key&&*key&&!key[1]){
  if(*key=='0')act(67);
  if(*key>='1'&&*key<='6')toggleTrace(*key-'1',([e modifierFlags]&(1UL<<19))!=0);
 }
}
@end
