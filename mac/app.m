extern void installC2(void *,void *);
#import "abi.h"
#include "metrics.h"
#include "recovery.h"
#define fmt [NSString stringWithFormat
static NSColor* rgb(unsigned c){return [NSColor colorWithSRGBRed:(c>>16)/255. green:(c>>8&255)/255. blue:(c&255)/255. alpha:1];}
static double now(void){return [NSDate timeIntervalSinceReferenceDate];}
#include "dashboard.h"
#include "library.h"
#include "usb_panel.h"
static NSString *sessionUID;
static int archived;
enum {C2_Idle,C2_Scan,C2_Connecting,C2_Discover,C2_Subscribe,C2_Identify,C2_Handshake,C2_Live,C2_Retry,C2_Radio};
static NSWindow *win;
static NSView *root;
static NSTextField *status,*signalField;
static double signalAt,nextSignal;
static int stalled,writeFailures;
static NSButton *scan,*connect,*pauseButton,*quitButton;
static BOOL asking,approved;
static unsigned long long exportedCount;
static NSPopUpButton *list;
static C2_Plot *plot;
static CBCentralManager *central;
static NSMutableArray *devices,*notify;
static CBPeripheral *meter;
static CBCharacteristic *tx;
static int phase,remaining,retries;
static double deadline,last;
static C2_Frames queues[16];
#include "shell.h"
@interface C2Controller:NSObject<NSApplicationDelegate,CBCentralManagerDelegate,CBPeripheralDelegate>
@end
@implementation C2Controller
-(NSTextField*)label:(NSString*)s x:(double)x y:(double)y width:(double)w size:(double)sz color:(unsigned)c{
 NSTextField *l=[NSTextField labelWithString:s];
 [l setFrame:NSMakeRect(x,y,w,sz*1.4+4)];[l setTextColor:rgb(c)];
 [l setFont:sz>26?[NSFont monospacedDigitSystemFontOfSize:sz weight:0.25]:[NSFont systemFontOfSize:sz weight:0.15]];
 [root addSubview:l];return l;
}
-(NSButton*)button:(NSString*)s action:(SEL)a x:(double)x y:(double)y width:(double)w{
 NSButton *b=[NSButton buttonWithTitle:s target:self action:a];[b setFrame:NSMakeRect(x,y,w,34)];[root addSubview:b];return b;
}
-(void)layout{
 NSRect r=[root bounds];double w=r.size.width,h=r.size.height;
 [shell setFrame:r];[shell setNeedsDisplay:YES];
 NSView *live[]={scan,list,connect,status,pauseButton,signalField,plot,recordButton,exportButton,resetButton,fileNotice};
 for(unsigned i=0;i<sizeof live/sizeof *live;i++)[live[i] setHidden:page!=0];
 [usbStatus setHidden:page!=1&&page!=4];
 [automatic setHidden:page!=3];[autoLabel setHidden:page!=3];[labelHit setHidden:page!=3];
 [rate setHidden:page!=0&&page!=3];
 [usbStatus setFrame:NSMakeRect(X,h-95,w-X-34,24)];
 [scan setFrame:NSMakeRect(X+195,h-53,81,33)];
 [list setFrame:NSMakeRect(X+282,h-52,w-X-430,32)];
 [connect setFrame:NSMakeRect(w-141,h-53,121,33)];
 [automatic setFrame:NSMakeRect(X+20,h-177,22,28)];
 [autoLabel setFrame:NSMakeRect(X+45,h-173,420,21)];
 [labelHit setFrame:NSMakeRect(X+44,h-179,420,28)];
 [status setFrame:NSMakeRect(X,h-91,w-X-284,21)];
 [signalField setFrame:NSMakeRect(w-229,h-91,212,21)];
 [plot setFrame:NSMakeRect(X,37,w-X-24,h-197)];[plot setNeedsDisplay:YES];
 double x=w-727;
 [rate setFrame:NSMakeRect(page==3?w-207:x,page==3?h-333:h-141,140,32)];
 [pauseButton setFrame:NSMakeRect(x+143,h-142,145,34)];
 [recordButton setFrame:NSMakeRect(x+290,h-142,140,34)];
 [exportButton setFrame:NSMakeRect(x+432,h-142,143,34)];
 [resetButton setFrame:NSMakeRect(x+577,h-142,124,34)];
 [fileNotice setFrame:NSMakeRect(X,6,w-X-38,22)];
 [quitButton setFrame:NSMakeRect(16,18,150,34)];
}
-(void)windowDidResize:(NSNotification*)n{[self layout];}
-(void)applicationDidFinishLaunching:(NSNotification*)note{
 win=[[NSWindow alloc]initWithContentRect:NSMakeRect(0,0,1280,840) styleMask:15 backing:2 defer:NO];
 [win setTitle:@"C2 Link   /   Alientek C2 Pro"];[win setContentMinSize:(NSSize){1100,735}];
 [win setBackgroundColor:rgb(0x0c1726)];root=[[NSView alloc]initWithFrame:NSMakeRect(0,0,960,730)];
 controller=self;shell=[[C2Shell alloc]initWithFrame:[root bounds]];[root addSubview:shell];
 usbStatus=[self label:@"Connect the C2 Pro’s PC port using a USB data cable." x:0 y:0 width:630 size:14 color:MINT];
 scan=[self button:@"Scan" action:@selector(find:) x:0 y:0 width:80];
 list=[[NSPopUpButton alloc]initWithFrame:NSMakeRect(0,0,300,32) pullsDown:NO];[root addSubview:list];
 connect=[self button:@"Connect" action:@selector(toggle:) x:0 y:0 width:120];
 automatic=[NSButton checkboxWithTitle:@"" target:self action:@selector(preference:)];
 [automatic setState:![[NSUserDefaults standardUserDefaults]boolForKey:@"DisableReconnect"]];
 [automatic setAccessibilityLabel:@"Auto-connect"];
 [root addSubview:automatic];
 autoLabel=[self label:@"Auto-connect to the last C2 Pro" x:0 y:0 width:118 size:13 color:LIGHT];
 [autoLabel setAccessibilityElement:NO];
 labelHit=[NSButton buttonWithTitle:@"" target:self action:@selector(clickAuto:)];
 [labelHit setTransparent:YES];[labelHit setAccessibilityElement:NO];
 [root addSubview:labelHit];
 signalField=[self label:@"Signal    —" x:0 y:0 width:216 size:13 color:MUTED];
 status=[self label:@"Waiting for Bluetooth…" x:0 y:0 width:720 size:13 color:MINT];
 [scan setEnabled:NO];[connect setEnabled:NO];
 plot=[[C2_Plot alloc]initWithFrame:NSMakeRect(20,60,980,570)];[root addSubview:plot];
 pauseButton=[self button:@"Pause session" action:@selector(pauseSession:) x:0 y:0 width:150];
 [pauseButton setEnabled:NO];
 quitButton=[self button:@"Quit" action:@selector(requestQuit:) x:0 y:0 width:80];
 recordButton=[self button:@"Record CSV…" action:@selector(record:) x:0 y:0 width:140];
 exportButton=[self button:@"Export session…" action:@selector(exportCSV:) x:0 y:0 width:142];
 resetButton=[self button:@"Reset session" action:@selector(reset:) x:0 y:0 width:123];
 rate=[[NSPopUpButton alloc]initWithFrame:NSMakeRect(0,0,136,32) pullsDown:NO];
 [rate addItemWithTitle:@"BLE • 1 SPS"];[rate addItemWithTitle:@"BLE • 2 SPS"];[rate addItemWithTitle:@"BLE • 3.33 SPS"];[rate addItemWithTitle:@"BLE • 5 SPS"];[rate addItemWithTitle:@"BLE • 10 SPS"];
 NSInteger choice=[[NSUserDefaults standardUserDefaults]integerForKey:@"C2RateIndex"]-1;
 [rate selectItemAtIndex:choice>=0&&choice<5?choice:2];[rate setTarget:self];[rate setAction:@selector(setRate:)];[root addSubview:rate];
 fileNotice=[self label:@"Export before quitting." x:0 y:0 width:410 size:12 color:MUTED];
 [exportButton setEnabled:NO];[resetButton setEnabled:NO];
 [quitButton setHidden:YES];[win setDelegate:self]; installC2(win,root);[win center];[win setFrameAutosaveName:@"Dashboard30"];[self layout];
 [win makeKeyAndOrderFront:nil];[[NSApplication sharedApplication]activateIgnoringOtherApps:YES];
 devices=[NSMutableArray new];notify=[NSMutableArray new];
 central=[[CBCentralManager alloc]initWithDelegate:self queue:NULL];
 NSTimer *clock=[NSTimer scheduledTimerWithTimeInterval:0.025 target:self selector:@selector(tick:) userInfo:nil repeats:YES];
 [[NSRunLoop mainRunLoop]addTimer:clock forMode:@"kCFRunLoopCommonModes"];
}
-(void)pauseSession:(id)sender{
 setPaused(&stats,!stats.paused,now());
 [pauseButton setTitle:stats.paused?@"Resume session":@"Pause session"];
 [recordButton setEnabled:!stats.paused||recording!=NULL];
 if(phase==C2_Live&&!stalled){
  [status setTextColor:rgb(stats.paused?GOLD:MINT)];
  [status setStringValue:stats.paused?@"Session paused   ·   Bluetooth connected":@"Resuming   ·   Waiting for a reading…"];
 }
 if(!recording&&!stats.count&&!stats.paused)[fileNotice setStringValue:@"Waiting for data…"];
 if(recording)[fileNotice setStringValue:stats.paused?@"CSV paused   ·   File open":@"CSV open   ·   Waiting for data"];
 [plot setNeedsDisplay:YES];
}
-(void)requestQuit:(id)sender{
 if(!asking&&!approved)[[NSApplication sharedApplication]terminate:sender];
}
-(BOOL)windowShouldClose:(id)sender{
 if(approved)return YES;
 [self requestQuit:sender];return NO;
}
-(NSUInteger)applicationShouldTerminate:(NSApplication*)app{
 if(approved)return 1;
 if(asking)return 0;
 asking=YES;
 NSAlert *alert=[NSAlert new];
 [alert setMessageText:@"Quit C2 Link?"];
 NSString *text=recording?@"Quitting will stop recording and close the CSV. Readings already written will stay in the file.":@"Quitting will end this session and disconnect the meter.";
 if((!archived||historyError)&&stats.count>exportedCount)
  text=fmt:@"%@\n\nAny session data you haven’t saved will be lost. To keep the full session, cancel and use Export session.",text];
 if(usbBusy)text=fmt:@"%@\n\nThe current USB download will be cancelled.",text];
 [alert setInformativeText:text];
 [alert addButtonWithTitle:@"Cancel"];[alert addButtonWithTitle:@"Quit"];
 NSInteger result=[alert runModal];[alert release];asking=NO;
 if(!confirmedQuit(result))return 0;
 if(recording){
  [self finishRecording];
  if(recordError){[fileNotice setStringValue:@"CSV write failed. Export session."];return 0;}
 }
 atomic_store(&usbStop,1);approved=YES;return 1;
}

-(void)applicationWillTerminate:(NSNotification*)n{
 if(meter&&[central state]==5)[central cancelPeripheralConnection:meter];
 if(recording)fclose(recording);
 if(historyFile)fclose(historyFile);
}
-(void)preference:(id)sender{
 [[NSUserDefaults standardUserDefaults]setBool:![automatic state] forKey:@"DisableReconnect"];
 if(![automatic state]&&autoScan){autoScan=0;[status setStringValue:@"Auto-connect off. Select a meter to connect."];}
}
-(void)clear{
 if(!stats.paused)stats.active=0;
 [plot setNeedsDisplay:YES];
}
-(void)reset:(id)sender{
 if(recording)return;
 if(historyFile)fclose(historyFile);
 exportedCount=0;archived=0;
 historyFile=NULL;sessionBase=(Base){0};rec=(RecordingTotals){0};recordError=0;historyError=0;
 resetSession(&stats,sender!=nil,now());
 [pauseButton setTitle:stats.paused?@"Resume session":@"Pause session"];
 [pauseButton setEnabled:stats.paused];[recordButton setEnabled:!stats.paused];
 if(stats.paused&&phase==C2_Live){[status setTextColor:rgb(GOLD)];[status setStringValue:@"Session paused   ·   Select Resume session to begin"];}
 [plot setNeedsDisplay:YES];[resetButton setEnabled:NO];[exportButton setEnabled:NO];
 [fileNotice setStringValue:stats.paused?@"Session reset   ·   Paused":@"Session reset."];
}
-(FILE*)destination:(NSString*)name{
 NSSavePanel *save=[NSSavePanel savePanel];
 [save setAllowedFileTypes:@[@"csv"]];[save setNameFieldStringValue:name];
 if([save runModal]!=1)return NULL;
 [destPath release];destPath=[[[save URL]path]retain];
 const char *path=[[save URL]fileSystemRepresentation];FILE *fp=path?fopen(path,"wb"):NULL;
 if(!fp)[fileNotice setStringValue:@"Cannot create file. Choose another location."];
 return fp;
}
-(void)finishRecording{
 int err=fclose(recording);recording=NULL;recordError=err!=0;[plot setNeedsDisplay:YES];
 if(!err&&rec.rows)remember(recordPath);
 [recordButton setTitle:@"Record CSV…"];[recordButton setEnabled:!stats.paused];[resetButton setEnabled:stats.count>0];[exportButton setEnabled:stats.count&&!historyError];
 [fileNotice setTextColor:rgb(err?GOLD:MUTED)];
 [fileNotice setStringValue:err?@"Could not finish writing the recording.":@"Recording saved."];
}
-(void)record:(id)sender{
 if(recording){[self finishRecording];return;}
 if(stats.paused)return;
 FILE *fp=[self destination:@"C2-Recording-ATK-C.csv"];if(!fp)return;
 if(fputs(atkHeader,fp)<0||fflush(fp)){fclose(fp);[fileNotice setStringValue:@"Unable to write CSV."];return;}
 [recordPath release];recordPath=[destPath retain];remember(recordPath);
 rec=(RecordingTotals){0};recordError=0;recording=fp;[plot setNeedsDisplay:YES];[recordButton setTitle:@"Stop recording"];[resetButton setEnabled:NO];[exportButton setEnabled:NO];
 [fileNotice setTextColor:rgb(GOLD)];[fileNotice setStringValue:@"CSV open   ·   Waiting for data"];
}
-(void)exportCSV:(id)sender{
 if(!historyFile||historyError||recording)return;
 FILE *fp=[self destination:@"C2-Session-ATK-C.csv"];if(!fp)return;
 if(!historyFile||historyError){fclose(fp);return;}
 int err=fseek(historyFile,0,SEEK_SET);char buf[16384];size_t n;
 while(!err&&(n=fread(buf,1,sizeof buf,historyFile)))if(fwrite(buf,1,n,fp)!=n)err=1;
 if(ferror(historyFile)||fseek(historyFile,0,SEEK_END))err=1;
 if(fclose(fp))err=1;
 if(!err){exportedCount=stats.count;remember(destPath);}
 [fileNotice setStringValue:err?@"Export failed. Check disk space and retry.":fmt:@"Exported %llu readings to CSV.",stats.count]];
}
-(void)setRate:(id)sender{
 [[NSUserDefaults standardUserDefaults]setInteger:[rate indexOfSelectedItem]+1 forKey:@"C2RateIndex"];
}

-(void)clickAuto:(id)sender{[automatic performClick:sender];}
-(void)noSignal{
 qualityLevel=0;signalAt=0;nextSignal=0;
 [signalField setStringValue:@"Signal    —"];[signalField setTextColor:rgb(MUTED)];
}
-(void)peripheral:(CBPeripheral*)p didReadRSSI:(NSNumber*)rssi error:(NSError*)error{
 if(p!=meter||phase!=C2_Live||error||!rssi)return;
 int db=[rssi intValue],q=quality(db);if(!q)return;
 qualityLevel=q;signalAt=now();
 NSString *names[]={@"—",@"Weak",@"Fair",@"Good",@"Strong"};
 [signalField setTextColor:rgb(q>=3?MINT:q==2?GOLD:0xff9388)];
 [signalField setStringValue:fmt:@"Signal    %d dBm    ·    %@",db,names[q]]];
}
-(void)waiting{
 [self clear];[self noSignal];[status setTextColor:rgb(GOLD)];
 if(recording)[fileNotice setStringValue:@"CSV open   ·   Waiting for data"];
}
-(void)lost{
 if(!meter||phase==C2_Retry||phase==C2_Radio)return;
 [self waiting];[meter setDelegate:nil];tx=nil;[notify removeAllObjects];
 if(off(@"NoRetry")){[self stop:@"Disconnected. Select a meter to reconnect."];return;}
 if(!retryAllowed(remembered,++retries)){[self stop:@"Could not connect. Check the meter and scan again."];return;}
 phase=C2_Retry;deadline=now()+backoff(retries);
 [status setStringValue:fmt:@"Connection lost   ·   Retrying the same meter (attempt %d)…",retries]];
 if([central state]==5&&[meter state]!=0)[central cancelPeripheralConnection:meter];
}
-(void)recover:(NSString*)reason{
 if(remembered&&meter)[self lost];else [self stop:reason];
}
-(void)stop:(NSString*)reason{
 phase=C2_Idle;autoScan=0;remembered=0;[self noSignal];[status setTextColor:rgb(MINT)];
 if(recording)[fileNotice setStringValue:@"CSV open   ·   Waiting for data"];
 if([central state]==5){[central stopScan];if(meter)[central cancelPeripheralConnection:meter];}
 [meter setDelegate:nil];meter=nil;tx=nil;[notify removeAllObjects];[self clear];
 [connect setTitle:@"Connect"];[connect setEnabled:[central state]==5&&[devices count]>0];[scan setEnabled:[central state]==5];[list setEnabled:YES];[status setStringValue:reason];
}
-(void)centralManagerDidUpdateState:(CBCentralManager*)c{
 if((phase==C2_Radio||(remembered&&meter))&&sessionUID&&[c state]!=2&&[c state]!=3){
  [self waiting];[meter setDelegate:nil];meter=nil;tx=nil;[notify removeAllObjects];
  [devices removeAllObjects];[list removeAllItems];phase=C2_Radio;autoScan=0;
  [connect setEnabled:YES];[connect setTitle:@"Disconnect"];[scan setEnabled:NO];[list setEnabled:NO];
  if([c state]==5){
   [status setStringValue:@"Bluetooth restored   ·   Looking for the same meter…"];
   [c scanForPeripheralsWithServices:nil options:nil];
  }else [status setStringValue:@"Bluetooth unavailable   ·   Waiting for Bluetooth to return…"];
  return;
 }
 [self stop:@"Bluetooth state changed"];[devices removeAllObjects];[list removeAllItems];
 switch([c state]){
 case 5:[self stop:@"Ready. Disconnect the Android app, enable Bluetooth on your C2 Pro, then scan."];
 if([automatic state]&&[[NSUserDefaults standardUserDefaults]stringForKey:@"LastWorkingMeter"]){
  [self find:nil];autoScan=1;[status setStringValue:@"Looking for your last C2 Pro…"];
 }
 break;
 case 3:[self stop:@"Allow C2 Link in System Settings → Privacy & Security → Bluetooth, then reopen."];break;
 case 2:[self stop:@"Bluetooth Low Energy is unavailable."];break;
 default:[self stop:@"Waiting for Bluetooth. Check that it is turned on."];
 }
}
-(void)find:(id)sender{
 [self stop:@"Scanning for C2 devices and meters advertising service FFF0…"];
 [devices removeAllObjects];[list removeAllItems];[connect setEnabled:NO];phase=C2_Scan;deadline=now()+12;
 [central scanForPeripheralsWithServices:nil options:nil];
}
-(void)centralManager:(CBCentralManager*)c didDiscoverPeripheral:(CBPeripheral*)p advertisementData:(NSDictionary*)ad RSSI:(NSNumber*)r{
 if(phase==C2_Radio){
  if([c state]!=5||![[[p identifier]UUIDString]isEqual:sessionUID])return;
  [c stopScan];[devices addObject:p];meter=p;[list addItemWithTitle:[p name]?:@"C2 Pro"];[self begin];return;
 }
 if(phase!=C2_Scan||[devices containsObject:p])return;
 NSString *name=[ad objectForKey:@"kCBAdvDataLocalName"]?:[p name];
 NSArray *ids=[ad objectForKey:@"kCBAdvDataServiceUUIDs"];
 BOOL match=autoScan&&[[[p identifier]UUIDString]isEqual:[[NSUserDefaults standardUserDefaults]stringForKey:@"LastWorkingMeter"]];
 if(!match&&![[name uppercaseString]containsString:@"C2"]&&![ids containsObject:[CBUUID UUIDWithString:@"FFF0"]])return;
 [devices addObject:p];[list addItemWithTitle:fmt:@"%lu    %@",(unsigned long)[devices count],name?:@"FFF0 meter"]];
 [status setStringValue:@"Select your C2 Pro only, then click Connect."];[connect setEnabled:YES];
 if(match){[list selectItemAtIndex:(NSInteger)[devices count]-1];[self toggle:nil];}
}
-(void)begin{
 writeFailures=0;stalled=0;phase=C2_Connecting;deadline=now()+(remembered?20:10);memset(queues,0,sizeof queues);[notify removeAllObjects];tx=nil;
 [status setStringValue:remembered?@"Reconnecting to the same meter…":@"Connecting to the meter…"];[central connectPeripheral:meter options:nil];
}
-(void)toggle:(id)sender{
 if(meter||phase==C2_Radio){[self stop:@"Disconnected."];return;}
 NSInteger i=[list indexOfSelectedItem];if(i<0)return;
 autoScan=0;remembered=0;[central stopScan];meter=[devices objectAtIndex:i];retries=0;
 [scan setEnabled:NO];[list setEnabled:NO];[connect setTitle:@"Disconnect"];[self begin];
}
-(void)centralManager:(CBCentralManager*)c didFailToConnectPeripheral:(CBPeripheral*)p error:(NSError*)e{if(p==meter&&phase==C2_Connecting)[self lost];}
-(void)centralManager:(CBCentralManager*)c didDisconnectPeripheral:(CBPeripheral*)p error:(NSError*)e{if(p==meter&&phase!=C2_Retry)[self lost];}
-(void)centralManager:(CBCentralManager*)c didConnectPeripheral:(CBPeripheral*)p{
 if(p==meter&&phase==C2_Retry){[c cancelPeripheralConnection:p];return;}
 if(p!=meter||phase!=C2_Connecting)return;
 phase=C2_Discover;deadline=now()+8;[p setDelegate:self];[p discoverServices:@[[CBUUID UUIDWithString:@"FFF0"]]];
}
-(void)peripheral:(CBPeripheral*)p didDiscoverServices:(NSError*)e{
 if(p!=meter||phase!=C2_Discover)return;
 if(e||![[p services]count]){[self recover:@"Expected BLE service FFF0 missing. Check the selected device and firmware."];return;}
 [p discoverCharacteristics:nil forService:[[p services]objectAtIndex:0]];
}
-(void)peripheral:(CBPeripheral*)p didDiscoverCharacteristicsForService:(CBService*)s error:(NSError*)e{
 if(p!=meter||phase!=C2_Discover)return;
 NSArray *a=[s characteristics];
 for(NSUInteger i=0;i<[a count];i++){
  CBCharacteristic *ch=[a objectAtIndex:i];NSUInteger flags=[ch properties];
  if((flags&12)&&!tx)tx=ch;
  if((flags&48)&&[notify count]<16)[notify addObject:ch];
 }
 if(e||!tx||![notify count]){[self recover:@"No compatible write and notify channels on service FFF0."];return;}
 phase=C2_Subscribe;remaining=(int)[notify count];
 for(int i=0;i<remaining;i++)[p setNotifyValue:YES forCharacteristic:[notify objectAtIndex:i]];
}
-(void)send:(int)cmd{
 uint8_t b[6];if(!C2_request(b,cmd))return;
 [meter writeValue:[NSData dataWithBytes:b length:6] forCharacteristic:tx type:([tx properties]&4)?1:0];
}
-(void)peripheral:(CBPeripheral*)p didUpdateNotificationStateForCharacteristic:(CBCharacteristic*)ch error:(NSError*)e{
 if(p!=meter||phase!=C2_Subscribe)return;
 if(e||![ch isNotifying]){[self recover:@"The meter declined notifications. Disconnect other clients and retry."];return;}
 if(--remaining==0){phase=C2_Identify;deadline=now()+4;[status setStringValue:@"Checking C2 device type…"];[self send:0];}
}
-(void)peripheral:(CBPeripheral*)p didWriteValueForCharacteristic:(CBCharacteristic*)ch error:(NSError*)e{
 if(p!=meter||ch!=tx||phase<C2_Identify||phase>C2_Live)return;
 if(!e){writeFailures=0;return;}
 if(phase==C2_Live&&++writeFailures<3){pollClock.pending=0;return;}
 [self recover:[e localizedDescription]];
}
-(void)display:(C2_Sample)s payload:(const uint8_t*)p{
 last=now();retries=0;stalled=0;writeFailures=0;[status setTextColor:rgb(MINT)];pollClock.pending=0;
 if(!remembered){
  NSString *uid=[[meter identifier]UUIDString];
  if(uid){
   [[NSUserDefaults standardUserDefaults]setObject:uid forKey:@"LastWorkingMeter"];
   if(sessionUID&&![sessionUID isEqual:uid]){
    if(recording)[self finishRecording];
    [self reset:nil];
    [fileNotice setStringValue:stats.paused?@"Different meter   ·   Paused":@"Different meter. Started a new session."];
   }
   [sessionUID release];sessionUID=[uid retain];remembered=1;
  }
 }

 if(!acceptSample(&stats,s,p,last)){
  [status setTextColor:rgb(GOLD)];[status setStringValue:@"Session paused   ·   Bluetooth connected"];
  if(recording)[fileNotice setStringValue:@"CSV paused   ·   File open"];
  return;
 }
 [pauseButton setEnabled:YES];
 int n1=stats.n-1,n0=n1;
 while(n0>0&&!stats.points[n0].split&&stats.points[n1].time-stats.points[n0-1].time<=6)n0--;
 double dt=stats.points[n1].time-stats.points[n0].time;
 [status setStringValue:dt>0?fmt:@"●  Live    /    C2 Pro     ·     %.2f SPS received",(n1-n0)/dt]:@"●  Live    /    Bluetooth     ·     C2 Pro"];
 double sampleTime=stats.points[n1].time;
 char row[512];int n=atkRow(row,sizeof row,&sessionBase,&stats,sampleTime);
 if(n<=0||n>=(int)sizeof row){[fileNotice setStringValue:@"Unable to format CSV reading."];historyError=1;return;}
 if(!historyFile&&!historyError){
  extern void *newSessionPath(void);
  NSString *archive=off(@"SkipArchive")?nil:newSessionPath();
  if(archive){
    historyFile=fopen([archive fileSystemRepresentation],"w+bx");
    if(historyFile){remember(archive);archived=1;}
    [archive release];
  }
  if(!historyFile)historyFile=tmpfile();
  if(!historyFile||fputs(atkHeader,historyFile)<0)historyError=1;
 }
 if(!historyError&&(fputs(row,historyFile)<0||(archived&&fflush(historyFile))))historyError=1;
 if(recording){
  if(!writeReading(recording,&rec,&stats,sampleTime)){
   [self finishRecording];recordError=1;[fileNotice setTextColor:rgb(GOLD)];[fileNotice setStringValue:@"Recording stopped. Check disk space."];
  }else [fileNotice setStringValue:@"●  Recording CSV"];
 }else if(historyError)[fileNotice setStringValue:@"Session export unavailable. Use Record CSV."];
 [exportButton setEnabled:!recording&&!historyError];[resetButton setEnabled:!recording];
 [plot setNeedsDisplay:YES];
}
-(void)peripheral:(CBPeripheral*)p didUpdateValueForCharacteristic:(CBCharacteristic*)ch error:(NSError*)e{
 if(p!=meter||e||phase<C2_Identify||phase>C2_Live)return;
 int i=0;while(i<(int)[notify count]&&[notify objectAtIndex:i]!=ch)i++;
 if(i>=(int)[notify count])return;
 NSData *d=[ch value];const uint8_t *bytes=[d bytes];uint8_t f[261];C2_Frames *q=queues+i;
 for(NSUInteger j=0;j<[d length];j++){
  C2_feed(q,bytes[j]);if(!C2_nextFrame(q,f))continue;
  if(phase==C2_Identify&&f[3]==0){
   if(f[4]<2||f[5]!=10||f[6]!=3){[self stop:@"Device type is not C2 (778). No further requests sent."];return;}
   phase=C2_Handshake;deadline=now()+0.35;[self send:1];[status setStringValue:@"C2 identified. Waiting for measurements…"];
  }else if(phase==C2_Live&&f[3]==4){
   C2_Sample s={0};if(!C2_decode(f+5,f[4],&s)){[self stop:fmt:@"Unexpected data length %u (expected 199). Check firmware compatibility.",f[4]]];return;}
   [self display:s payload:f+5];
  }
 }
}
-(void)tick:(NSTimer*)timer{
 if(!modal)usbTick();watch();
 double t=now();
 if(phase==C2_Live){
  int gap=silence(t-last);
  if(gap==2){[self lost];return;}
  if(gap&&!stalled){
   stalled=1;[self clear];[status setTextColor:rgb(GOLD)];
   [status setStringValue:@"Readings delayed   ·   Waiting for the meter…"];
   if(recording)[fileNotice setStringValue:@"CSV open   ·   Waiting for data"];
   memset(queues,0,sizeof queues);
  }
  if(signalAt&&t-signalAt>3.5)[self noSignal];
  if(t>=nextSignal){nextSignal=t+1;[meter readRSSI];}
  if(pollNow(&pollClock,t,intervalFor([rate indexOfSelectedItem])))[self send:4];
  return;
 }
 if(t<deadline||phase==C2_Idle||phase==C2_Radio)return;
 switch(phase){
 case C2_Scan:autoScan=0;[central stopScan];phase=C2_Idle;if(![devices count])[status setStringValue:@"No meter found. Enable BLE on the C2 Pro, close XTool, and scan again."];break;
 case C2_Retry:
   if([central state]!=5||!meter)return;
   if([meter state]!=0){[central cancelPeripheralConnection:meter];deadline=t+1;return;}
   [self begin];break;
 case C2_Handshake:phase=C2_Live;last=t;pollClock=(Poll){.sent=t,.pending=1};[self send:4];break;
 case C2_Identify:[self recover:@"No C2 identification reply. Check that XTool is disconnected."];break;
 default:[self recover:@"Connection timed out. Move the meter closer and scan again."];
 }
}
@end
int main(void){
 @autoreleasepool{
 NSApplication *a=[NSApplication sharedApplication];[a setActivationPolicy:0];
 NSMenu *bar=[NSMenu new];NSMenuItem *item=[NSMenuItem new];[bar addItem:item];NSMenu *menu=[NSMenu new];
 [menu addItemWithTitle:@"Quit C2 Link" action:@selector(terminate:) keyEquivalent:@"q"];[item setSubmenu:menu];[a setMainMenu:bar];
 C2Controller *delegate=[C2Controller new];[a setDelegate:delegate];[a run];
 }
 return 0;
}

#import "Bridge.h"
void c2layout(void){ [controller layout]; }
void c2action(int code){
 if(modal)return;
 modal=1;
 if(code==102)[automatic performClick:nil];
 else if(code>=110&&code<115){[rate selectItemAtIndex:code-110];[controller setRate:nil];}
 else if(code==100)[controller pauseSession:nil];
 else if(code==101)[controller record:nil];
 else act(code);
 modal=0;
}
int c2page(void){return page;}
int c2origin(void){return page==5?origin:page;}
int c2usb(void){return usbID!=0;}
int c2live(void){return phase==C2_Live&&!stalled&&!stats.paused&&stats.n>0;}
double c2power(void){return c2live()?stats.current.watts:NAN;}
double c2sample(int channel){
 if(page!=5||!series.n)return NAN;
 if(channel==6)return series.v[series.n-1].wh;
 if(channel==7)return series.v[cursor].raw;
 return value(series,cursor,channel);
}
void c2open(const char *path){if(!modal)openFile([NSString stringWithUTF8String:path]);}
const char *c2info(int field){
 NSString *v=field==0?(stats.paused?@"Paused":recording?@"Recording":phase==C2_Retry?@"Reconnecting":phase==C2_Live?@"Connected":@"Offline"):field==1?chartTitle:field==3?[usbStatus stringValue]:chartMeter;
 return v?[v UTF8String]:"";
}
double c2device(int index,int field){
 MeterSlot s=shown[index];
 return field==0?s.n:field==1?s.ms:field==2?s.mwh/1000.:s.mah;
}
int c2busy(void){return usbBusy;}
int c2rate(void){return (int)[rate indexOfSelectedItem];}
