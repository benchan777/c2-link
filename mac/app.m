#include "discovery.h"
#import <AppKit/AppKit.h>
#import <CoreBluetooth/CoreBluetooth.h>
#import <UniformTypeIdentifiers/UniformTypeIdentifiers.h>
#import <IOKit/IOKitLib.h>
#define Point C2TracePoint
#include "Bridge.h"
#include "metrics.h"
#include "live_plot.h"
// Only a decoded reading arms a new outage. Retry attempts are not new links.
static BOOL linkHadReading;
static void reportLinkLoss(void){
 if(!linkHadReading)return;
 linkHadReading=NO;
 [[NSNotificationCenter defaultCenter]postNotificationName:@"C2LinkUnexpectedDisconnect" object:nil];
}
static int liveRSSI;
int c2rssi(void){return liveRSSI;}
#include "recovery.h"
#define fmt [NSString stringWithFormat
static double now(void){return clock_gettime_nsec_np(CLOCK_MONOTONIC)/1e9;}
static NSString *problem,*status,*signalField,*fileNotice;
static void put(NSString **target,NSString *text){
 NSString *old=*target;*target=[text copy];[old release];
}
static Session stats;
static Base sessionBase;
static RecordingTotals rec;
static int suspended,reconnectTimeout;
static int recordError,historyError,autoScan,remembered;
static FILE *recording,*historyFile;
static Poll pollClock;
static int preferredRank=0,explicitSelection=0;
static int selected=-1,rateIndex=2;
static unsigned long long exportedCount;
static double signalAt,nextSignal;
double c2signalAge(void){return signalAt ? now()-signalAt : -1;}
static int stalled,writeFailures;
static NSMutableArray *namesList;
#include "library.h"
#include "usb_panel.h"
static NSString *sessionUID;
static int archived;
static NSString *activeArchive;
enum {C2_Idle,C2_Scan,C2_Connecting,C2_Discover,C2_Subscribe,C2_Identify,C2_Handshake,C2_Live,C2_Retry,C2_Radio};
static CBCentralManager *central;
static NSMutableArray *devices,*notify;
static CBPeripheral *meter;
static CBCharacteristic *tx;
// This file uses manual reference counting. The scan list and CoreBluetooth
// service cache may disappear independently of our in-flight connection.
static void clearChannels(void){
 [tx release];tx=nil;
 [notify removeAllObjects];
}
static void detachMeter(BOOL cancel){
 // Transfer our owned reference to the local before callbacks can re-enter.
 CBPeripheral *previous=meter;
 meter=nil;
 [previous setDelegate:nil];
 clearChannels();
 if(cancel && [central state]==CBManagerStatePoweredOn){
  [central stopScan];
  if(previous)[central cancelPeripheralConnection:previous];
 }
 [previous release];
}
static int phase,remaining,retries;
static double deadline,last,replyDelay;
static NSTimeInterval lastReadingWall;
static unsigned long long expiredPolls,blockedPolls;
static C2_Frames queues[16];
#include "bluetooth_log.h"
#define BLE_NOTE(t,...) bleEvent((t),liveRSSI,signalAt ? (t)-signalAt : -1,__VA_ARGS__)
static void bleError(const char *event,NSError *error){
 double t=now();
 if(error)ble.errors++;
 BLE_NOTE(t,"%s code=%ld phase=%d",event,(long)[error code],phase);
}
static NSString *bleSummary(void){
 return fmt:@"%llu polls · %llu replies · %llu excluded intervals · %llu retries\n%llu blocked ticks · %llu checksum failures · %llu Bluetooth errors",
    ble.polls,ble.replies,ble.gaps,ble.retries,ble.blocked,ble.bad,ble.errors];
}
static NSString *bleText(unsigned limit){
 NSMutableString *text=[NSMutableString string];
 for(unsigned i=0;i<limit && *bleLine(i);i++)[text appendFormat:@"%s\n",bleLine(i)];
 return text;
}
static uint64_t usbID;
static double lastWatch;
static BOOL off(NSString *key){return [[NSUserDefaults standardUserDefaults]boolForKey:key];}
#include "automatic.h"
static void navigate(int i){if(i==2)flushSnapshot();loadToken++;page=i;}
static void watch(void){
 if(!modal)pollGraph();
 double t=now();
 // Passive registry lookup keeps Monitor current. USBManual still gates slot commands.
 if(!usbBusy&&!modal&&t-lastWatch>2){
  lastWatch=t;uint64_t found=connectedUSB();
  if(usbID!=found){
   usbID=found;failedSlot=verifiedSlot=0;slotsChecked=0;memset(shown,0,sizeof shown);
   if(found&&!off(@"USBManual")&&page!=4)usbBegin(USB_LIST);
   else put(&usbStatus,found?@"Choose Check slots to look for saved recordings.":@"Connect the C2 Pro’s PC port with a USB data cable.");

  }
 }
 }
static void act(int a){
 if(a<5){navigate(a);return;}
 if((a==60||a==61)&&!usbBusy&&shown[a-60].n){usbBatch=0;viewUSB=3;usbBegin(a-60);}
 if(a==10&&!usbBusy)usbBegin(USB_LIST);
 if(a==11&&usbBusy&&!checkingArchive)atomic_store(&usbStop,1);
 if(a>=16&&a<=18&&!usbBusy){
  int i=a==18?0:a-16;
  if(shown[i].n){viewUSB=2;usbBatch=a==18;if(usbBatch){memcpy(batchNext,shown[1].meta,21);put(&batchFirst,nil);}usbBegin(i);}
 }
 if(a>=12&&a<=15&&!usbBusy&&shown[(a-12)/2].n){usbBatch=0;viewUSB=a%2;usbBegin((a-12)/2);}
 if(a==20)openFile(nil);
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
  put(&usbStatus,ok?@"USB report copied.":@"Could not copy. Use Save report.");
 }
 if(a==50){++loadToken;free(series.v);series=(Series){0};[graphBytes release];graphBytes=nil;}
 if(a==51&&graphBytes)saveGraph();
}
@interface C2Controller:NSObject<CBCentralManagerDelegate,CBPeripheralDelegate>
@end
static C2Controller *controller;
@implementation C2Controller
-(void)start{
 prepareRecovery();
 namesList=[NSMutableArray new];
 put(&status,@"Waiting for Bluetooth…");
 put(&usbStatus,@"Connect the C2 Pro’s PC port with a USB data cable.");
 NSInteger saved=[[NSUserDefaults standardUserDefaults]integerForKey:@"C2RateIndex"]-1;
 rateIndex=saved>=0&&saved<5?(int)saved:2;
 devices=[NSMutableArray new];notify=[NSMutableArray new];
 central=[[CBCentralManager alloc]initWithDelegate:self queue:NULL];
 NSTimer *clock=[NSTimer scheduledTimerWithTimeInterval:0.025 target:self selector:@selector(tick:) userInfo:nil repeats:YES];
 [[NSRunLoop mainRunLoop]addTimer:clock forMode:@"kCFRunLoopCommonModes"];
}
-(void)pauseSession:(id)sender{
 setPaused(&stats,!stats.paused,now());flushSnapshot();
 double t=now();BLE_NOTE(t,"%s",stats.paused?"Paused":"Resumed");


 if(phase==C2_Live&&!stalled){

  put(&status,stats.paused?@"Session paused   ·   Bluetooth connected":@"Resuming   ·   Waiting for a reading…");
 }
 if(!recording&&!stats.count&&!stats.paused)put(&fileNotice,@"Waiting for data…");
 if(recording)put(&fileNotice,stats.paused?@"CSV paused   ·   File open":@"CSV open   ·   Waiting for data");

}
-(void)applicationWillTerminate:(NSNotification*)n{
 linkHadReading=NO;
 finishActivity();
 detachMeter(YES);
 if(recording)fclose(recording);
 if(historyFile)fclose(historyFile);
}
-(void)clear{
 if(!stats.paused)stats.active=0;

}
-(void)reset:(id)sender{
 if(recording||!finishActivity())return;
 if(historyFile)fclose(historyFile);
 exportedCount=0;archived=0;
 historyFile=NULL;sessionBase=(Base){0};rec=(RecordingTotals){0};recordError=0;historyError=0;
 plotReset();
 manualHold=0;stats.paused=0;resetSession(&stats,0,now());
 double t=now();BLE_NOTE(t,"Session reset");


 if(stats.paused&&phase==C2_Live){put(&status,@"Session paused   ·   Select Resume session to begin");}

 put(&fileNotice,stats.paused?@"Session reset   ·   Paused":@"Session reset.");
}
-(FILE*)destination:(NSString*)name{
 NSSavePanel *save=[NSSavePanel savePanel];
 [save setAllowedContentTypes:@[UTTypeCommaSeparatedText]];[save setNameFieldStringValue:name];
 if([save runModal]!=1)return NULL;
 [destPath release];destPath=[[[save URL]path]retain];
 if([autoPath isEqual:destPath]||(archived&&[activeArchive isEqual:destPath])){
  put(&fileNotice,@"Choose a different path from the active recording.");return NULL;
 }
 const char *path=[[save URL]fileSystemRepresentation];FILE *fp=path?fopen(path,"wb"):NULL;
 if(!fp)put(&fileNotice,@"Cannot create file. Choose another location.");
 return fp;
}
-(void)finishRecording{
 int err=fclose(recording);recording=NULL;recordError=err!=0;
 if(!err&&rec.rows){tagCapture(recordPath,@"BLE");remember(recordPath);}


 put(&fileNotice,err?@"Could not finish writing the recording.":@"Recording saved.");
}
-(void)record:(id)sender{
 if(recording){[self finishRecording];return;}
 if(stats.paused||gate.failed)return;
 choosingCSV=1;
 FILE *fp=[self destination:@"C2-Recording-ATK-C.csv"];
 choosingCSV=0;
 if(!fp)return;
 if(fputs(atkHeader,fp)<0||fflush(fp)){fclose(fp);put(&fileNotice,@"Unable to write CSV.");return;}
 if(!finishActivity()){fclose(fp);return;}
 [self reset:nil];manualHold=1;
 [recordPath release];recordPath=[destPath retain];
 [[NSUserDefaults standardUserDefaults]removeObjectForKey:[@"C2Start." stringByAppendingString:recordPath]];
 remember(recordPath);
 rec=(RecordingTotals){0};recordError=0;recording=fp;
 put(&fileNotice,@"CSV open   ·   Waiting for data");
}
-(void)exportCSV:(id)sender{
 if(!historyFile||historyError||recording)return;
 FILE *fp=[self destination:@"C2-Session-ATK-C.csv"];if(!fp)return;
 if(!historyFile||historyError){fclose(fp);return;}
 int err=fseek(historyFile,0,SEEK_SET);char buf[16384];size_t n;
 while(!err&&(n=fread(buf,1,sizeof buf,historyFile)))if(fwrite(buf,1,n,fp)!=n)err=1;
 if(ferror(historyFile)||fseek(historyFile,0,SEEK_END))err=1;
 if(fclose(fp))err=1;
 if(!err){
  exportedCount=stats.count;
  [[NSUserDefaults standardUserDefaults]removeObjectForKey:[@"C2Start." stringByAppendingString:destPath]];
  tagCapture(destPath,@"BLE");remember(destPath);
 }
 put(&fileNotice,err?@"Export failed. Check disk space and retry.":fmt:@"Exported %llu readings to CSV.",stats.count]);
}
-(void)noSignal{
 signalAt=0;nextSignal=0;liveRSSI=0;
 put(&signalField,@"Signal    —");
}
-(void)peripheral:(CBPeripheral*)p didReadRSSI:(NSNumber*)rssi error:(NSError*)error{
 if(p!=meter||phase!=C2_Live)return;
 if(error || !rssi){bleError("RSSI unavailable",error);return;}
 int db=[rssi intValue],q=quality(db);if(!q)return;
 signalAt=now();liveRSSI=db;BLE_NOTE(signalAt,"Signal update");
 NSString *names[]={@"—",@"Weak",@"Fair",@"Good",@"Strong"};

 put(&signalField,fmt:@"Signal    %d dBm    ·    %@",db,names[q]]);
}
-(void)waiting{
 linkInterrupted(&stats);flushSnapshot();[self clear];[self noSignal];
 if(recording)put(&fileNotice,@"CSV open   ·   Waiting for data");
}
-(void)lost{
 if(!meter||phase==C2_Retry||phase==C2_Radio)return;
 reportLinkLoss();
 if(!remembered && !retries && [[[meter identifier]UUIDString]isEqual:[[NSUserDefaults standardUserDefaults]stringForKey:@"LastWorkingMeter"]]){
   reconnectTimeout=1;[self stop:@"Couldn’t reach the saved C2 Pro. Move closer or disconnect other clients."];return;
 }
 [self waiting];[meter setDelegate:nil];clearChannels();
 if(off(@"NoRetry")){[self stop:@"Disconnected. Select a meter to reconnect."];return;}
 if(!retryAllowed(remembered,++retries)){[self stop:@"Could not connect. Check the meter and scan again."];return;}
 phase=C2_Retry;deadline=now()+backoff(retries);
 double t=now();BLE_NOTE(t,"Retry %d in %.1f s",retries,deadline-t);
 put(&status,fmt:@"Connection lost   ·   Retrying the same meter (attempt %d)…",retries]);
 if([central state]==5&&[meter state]!=0)[central cancelPeripheralConnection:meter];
}
-(void)recover:(NSString*)reason{
 if(remembered&&meter)[self lost];else {reconnectTimeout=1;[self stop:reason];}
}
-(void)stop:(NSString*)reason{
 linkHadReading=NO;
 if((meter||phase==C2_Radio)&&finishActivity()&&!recording)manualHold=0;
 phase=C2_Idle;autoScan=0;remembered=0;[self noSignal];
 detachMeter(YES);
 [devices removeAllObjects];[namesList removeAllObjects];selected=-1;
 if(recording)put(&fileNotice,@"CSV open   ·   Waiting for data");
 [self clear];
 put(&status,reason);
}
-(void)reconnect{
 if(meter||phase==C2_Radio||[central state]!=5||gate.failed)return;
 NSString *saved=[[NSUserDefaults standardUserDefaults]stringForKey:@"LastWorkingMeter"];
 NSUUID *uid=[[[NSUUID alloc]initWithUUIDString:saved?:@""]autorelease];
 if(!uid)return;
 suspended=reconnectTimeout=0;
 [self stop:@"Finding your last C2 Pro…"];
 CBPeripheral *known=[[central retrievePeripheralsWithIdentifiers:@[uid]] firstObject];
 if(known && [known state]==CBPeripheralStateDisconnected && [[known identifier]isEqual:uid]){
  [devices addObject:known];[namesList addObject:[known name]?:@"C2 Pro"];selected=0;[self toggle:nil];
 }else{
  [self find:nil];autoScan=1;deadline=now()+10;put(&status,@"Finding your last C2 Pro…");
 }
}
-(void)centralManagerDidUpdateState:(CBCentralManager*)c{
 double t=now();BLE_NOTE(t,"Bluetooth state %ld (5 = powered on)",(long)[c state]);
 if(meter)reportLinkLoss();
 if((phase==C2_Radio||(remembered&&meter))&&sessionUID&&[c state]!=2&&[c state]!=3){
  [self waiting];detachMeter(NO);
  [devices removeAllObjects];[namesList removeAllObjects];selected=-1;phase=C2_Radio;autoScan=0;

  if([c state]==5){
   put(&status,@"Bluetooth restored   ·   Looking for the same meter…");
   [c scanForPeripheralsWithServices:nil options:nil];
  }else put(&status,@"Bluetooth unavailable   ·   Waiting for Bluetooth to return…");
  return;
 }
 [self stop:@"Bluetooth state changed"];[devices removeAllObjects];[namesList removeAllObjects];selected=-1;
 switch([c state]){
 case 5:[self stop:@"Ready. Disconnect the Android app, enable Bluetooth on your C2 Pro, then scan."];
 if(!suspended&&!off(@"DisableReconnect")&&[[NSUserDefaults standardUserDefaults]stringForKey:@"LastWorkingMeter"]){
  [self reconnect];
 }
 break;
 case 3:[self stop:@"Allow C2 Link in System Settings → Privacy & Security → Bluetooth, then reopen."];break;
 case 2:[self stop:@"Bluetooth Low Energy is unavailable."];break;
 default:[self stop:@"Waiting for Bluetooth. Check that it is turned on."];
 }
}
-(void)find:(id)sender{
 reconnectTimeout=0;
 [self stop:@"Scanning for C2 devices and meters advertising service FFF0…"];
 [devices removeAllObjects];[namesList removeAllObjects];selected=-1;preferredRank=explicitSelection=0;phase=C2_Scan;deadline=now()+12;
 [central scanForPeripheralsWithServices:nil options:@{CBCentralManagerScanOptionAllowDuplicatesKey:@YES}];
}
-(void)centralManager:(CBCentralManager*)c didDiscoverPeripheral:(CBPeripheral*)p advertisementData:(NSDictionary*)ad RSSI:(NSNumber*)r{
 if(phase==C2_Radio){
  if([c state]!=5||![[[p identifier]UUIDString]isEqual:sessionUID])return;
  [c stopScan];[devices addObject:p];meter=[p retain];if(selected<0)selected=0;[namesList addObject:[p name]?:@"C2 Pro"];[self begin];return;
 }
 if(phase!=C2_Scan)return;
 NSUInteger existing=[devices indexOfObject:p];
 if(existing!=NSNotFound){
  NSString *line=[namesList objectAtIndex:existing];
  NSRange separator=[line rangeOfString:@" · " options:NSBackwardsSearch];
  if(separator.location!=NSNotFound)[namesList replaceObjectAtIndex:existing withObject:fmt:@"%@ · %@ dBm",[line substringToIndex:separator.location],r]];
  return;
 }
 NSString *name=[ad objectForKey:CBAdvertisementDataLocalNameKey]?:[p name];
 NSArray *ids=[ad objectForKey:CBAdvertisementDataServiceUUIDsKey];
 BOOL known=[[[p identifier]UUIDString]isEqual:[[NSUserDefaults standardUserDefaults]stringForKey:@"LastWorkingMeter"]];
 NSString *normalized=[[name stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]]uppercaseString];
 if(autoScan&&!known)return;
 int rank=meterRank([normalized UTF8String],[ids containsObject:[CBUUID UUIDWithString:@"FFF0"]],known);
 if(!rank)return;
 int index=(int)[devices count];
 [devices addObject:p];
 NSString *hint=known?@" · Last used":rank==1?@" · Unverified FFF0":@"";
 [namesList addObject:fmt:@"%@%@ · %@ dBm",name?:@"Bluetooth device",hint,r]];
 if(!explicitSelection&&rank>1&&rank>preferredRank){selected=index;preferredRank=rank;}
 put(&status,@"Select your C2 Pro, then click Connect.");
 if(autoScan&&known){selected=index;[self toggle:nil];}
}
-(void)begin{
 double t=now();BLE_NOTE(t,"Connect attempt %d",retries+1);
 replyDelay=-1;expiredPolls=blockedPolls=0;
 writeFailures=0;stalled=0;phase=C2_Connecting;deadline=now()+(remembered?20:10);memset(queues,0,sizeof queues);clearChannels();
 put(&status,remembered?@"Reconnecting to the same meter…":@"Connecting to the meter…");[central connectPeripheral:meter options:nil];
}
-(void)toggle:(id)sender{
 if(meter||phase==C2_Radio){bleError("User disconnect",nil);suspended=1;if(recording)[self finishRecording];[self stop:@"Disconnected."];return;}
 if(gate.failed){put(&problem,@"Retry the previous save before connecting.");return;}
 NSInteger i=selected;if(i<0)return;
 suspended=reconnectTimeout=0;autoScan=0;remembered=0;[central stopScan];meter=[[devices objectAtIndex:i] retain];retries=0;
 [self begin];
}
-(void)centralManager:(CBCentralManager*)c didFailToConnectPeripheral:(CBPeripheral*)p error:(NSError*)e{if(p==meter&&phase==C2_Connecting){bleError("Connect failed",e);[self lost];}}
-(void)centralManager:(CBCentralManager*)c didDisconnectPeripheral:(CBPeripheral*)p error:(NSError*)e{if(p==meter&&phase!=C2_Retry){bleError("Disconnected",e);[self lost];}}
-(void)centralManager:(CBCentralManager*)c didConnectPeripheral:(CBPeripheral*)p{
 if(p==meter&&phase==C2_Retry){[c cancelPeripheralConnection:p];return;}
 if(p!=meter||phase!=C2_Connecting)return;
 bleError("Connected",nil);phase=C2_Discover;deadline=now()+8;[p setDelegate:self];[p discoverServices:@[[CBUUID UUIDWithString:@"FFF0"]]];
}
-(void)peripheral:(CBPeripheral*)p didDiscoverServices:(NSError*)e{
 if(p!=meter||phase!=C2_Discover)return;
 if(e){[self recover:[e localizedDescription]];return;}
 for(CBService *service in [p services]){
  if([[service UUID]isEqual:[CBUUID UUIDWithString:@"FFF0"]]){
   [p discoverCharacteristics:nil forService:service];return;
  }
 }
 [self recover:@"This device lacks FFF0. Scan again and select the Alientek C2 Pro."];
}
-(void)peripheral:(CBPeripheral*)p didDiscoverCharacteristicsForService:(CBService*)s error:(NSError*)e{
 if(p!=meter||phase!=C2_Discover)return;
 NSArray *a=[s characteristics];
 for(NSUInteger i=0;i<[a count];i++){
  CBCharacteristic *ch=[a objectAtIndex:i];NSUInteger flags=[ch properties];
  if((flags&12)&&!tx)tx=[ch retain];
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
 if(--remaining==0){phase=C2_Identify;deadline=now()+4;put(&status,@"Checking C2 device type…");[self send:0];}
}
-(void)peripheral:(CBPeripheral*)p didWriteValueForCharacteristic:(CBCharacteristic*)ch error:(NSError*)e{
 if(p!=meter||ch!=tx||phase<C2_Identify||phase>C2_Live)return;
 if(!e){writeFailures=0;return;}
 bleError("Write failed",e);
 if(phase==C2_Live&&++writeFailures<3){pollClock.pending=0;return;}
 [self recover:[e localizedDescription]];
}
-(void)display:(C2_Sample)s payload:(const uint8_t*)p{
 linkHadReading=YES;
 lastReadingWall=[NSDate timeIntervalSinceReferenceDate];
 last=now();replyDelay=pollClock.pending ? (last-pollClock.sent)*1000:-1;retries=0;stalled=0;writeFailures=0;pollClock.pending=0;
 ble.replies++;
 BLE_NOTE(last,"Reply #%llu after %.1f ms, first chunk %.1f ms, %u chunks / %u bytes%s",ble.polls,replyDelay,
    ble.chunks?(ble.firstByte-pollClock.sent)*1000:-1,ble.chunks,ble.bytes,stats.paused?" (paused)":"");
 if(!remembered){
  NSString *uid=[[meter identifier]UUIDString];
  if(uid){
   [[NSUserDefaults standardUserDefaults]setObject:[meter name]?:@"C2 Pro" forKey:@"LastWorkingName"];
   [[NSUserDefaults standardUserDefaults]setObject:uid forKey:@"LastWorkingMeter"];
   if(sessionUID&&![sessionUID isEqual:uid]){
    if(!finishActivity())return;
    if(recording)[self finishRecording];
    [self reset:nil];
    put(&fileNotice,stats.paused?@"Different meter   ·   Paused":@"Different meter. Started a new session.");
   }
   [sessionUID release];sessionUID=[uid retain];remembered=1;
  }
 }

 restoreActivity();
 if(!acceptSample(&stats,s,p,last)){
  put(&status,@"Session paused   ·   Bluetooth connected");
  if(recording)put(&fileNotice,@"CSV paused   ·   File open");
  return;
 }

 int n1=stats.n-1,n0=n1;
 if(n1>0){
  Point cur=stats.points[n1];
  double interval=cur.time-stats.points[n1-1].time;
  if(cur.split && !cur.resumed && interval>0){
   ble.gaps++;
   BLE_NOTE(last,"EXCLUDED %.1f ms (%s), target %.0f ms, session gap #%llu",interval*1000,
      cur.loss?"link interruption":"sample gap",intervalFor(rateIndex)*1000,stats.gaps);
  }else if(!cur.resumed && interval>intervalFor(rateIndex)*1.5){
   BLE_NOTE(last,"Long interval %.1f ms, target %.0f ms",interval*1000,intervalFor(rateIndex)*1000);
  }
 }
 while(n0>0&&!stats.points[n0].split&&stats.points[n1].time-stats.points[n0-1].time<=6)n0--;
 double dt=stats.points[n1].time-stats.points[n0].time;
 put(&status,dt>0?fmt:@"Live   ·   %.2f SPS received",(n1-n0)/dt]:@"Live   ·   Bluetooth");
 double sampleTime=stats.points[n1].time;
 int rebuilt=0;
 if(armed()&&!recording){
  Reading reading={llround(sampleTime*1000),s.volts,s.amps,s.watts,stats.wh+liveBase.wh,stats.mah+liveBase.mah,stats.points[n1].split,stats.points[n1].loss,stats.points[n1].resumed,liveRSSI};
  if(activityInput(&gate,policy(),reading,reading.split)){
   int edge=gate.seal;
   int first=(gate.head+gate.ready)%PendingLimit,count=gate.count-gate.ready;
   if(edge==2){first=(gate.head+gate.count-1)%PendingLimit;count=1;}
   if(activityFlush(&gate,saveActivity)){
    if(!checkpoint(edge||reading.split))gate.failed=1;
    if(edge&&!gate.failed){
     clearLiveFile();
     rebuildLive(&stats,&liveBase,&gate,first,count,sampleTime,p);
     for(int i=0;i<count;i++){
      Reading r=gate.rows[(first+i)%PendingLimit];
      double v[]={r.v,r.a,r.w},ago=(reading.ms-r.ms)/1000.;
      plotAppend(sampleTime-ago,[NSDate timeIntervalSinceReferenceDate]-ago,v,!i ? 1:plotBreak(r.split,r.loss,r.resumed),r.wh-liveBase.wh,r.mah-liveBase.mah,r.rssi);
     }
     rebuilt=1;
     if(edge==1){
      historyFile=tmpfile();
      char buf[16384];off_t pos=0;
      while(historyFile&&pos<committed){
       ssize_t len=pread(autoFD,buf,sizeof buf,pos);
       if(len<=0||fwrite(buf,1,len,historyFile)!=len){historyError=1;break;}
       pos+=len;
      }
      if(!historyFile)historyError=1;
      sessionBase=(Base){1,0,0,origin.ms,tail.ms-origin.ms};
      return;
     }
     put(&fileNotice,@"Recording saved · Waiting for activity");
    }
   }
  }
 }
 if(!rebuilt)plotAppend(sampleTime,[NSDate timeIntervalSinceReferenceDate],stats.points[n1].v,plotBreak(stats.points[n1].split,stats.points[n1].loss,stats.points[n1].resumed),stats.wh,stats.mah,liveRSSI);
 char row[512];int n=atkRow(row,sizeof row,&sessionBase,&stats,sampleTime);
 if(n<=0||n>=(int)sizeof row){put(&fileNotice,@"Unable to format CSV reading.");historyError=1;return;}
 if(!historyFile&&!historyError){
  if(!historyFile)historyFile=tmpfile();
  if(!historyFile||fputs(atkHeader,historyFile)<0)historyError=1;
 }
 if(!historyError&&(fputs(row,historyFile)<0||(archived&&fflush(historyFile))))historyError=1;
 if(recording){
  if(!rec.rows)[[NSUserDefaults standardUserDefaults]setObject:[NSDate date] forKey:[@"C2Start." stringByAppendingString:recordPath]];
  if(!writeReading(recording,&rec,&stats,sampleTime)){
   [self finishRecording];recordError=1;put(&fileNotice,@"Recording stopped. Check disk space.");
  }else put(&fileNotice,@"●  Recording CSV");
 }else if(historyError)put(&fileNotice,@"Session export unavailable. Use Start manual recording.");


}
-(void)peripheral:(CBPeripheral*)p didUpdateValueForCharacteristic:(CBCharacteristic*)ch error:(NSError*)e{
 if(p!=meter||phase<C2_Identify||phase>C2_Live)return;
 if(e){bleError("Notification failed",e);return;}
 int i=0;while(i<(int)[notify count]&&[notify objectAtIndex:i]!=ch)i++;
 if(i>=(int)[notify count])return;
 NSData *d=[ch value];const uint8_t *bytes=[d bytes];uint8_t f[261];C2_Frames *q=queues+i;
 double received=now();
 if(phase==C2_Live && pollClock.pending){
  if(!ble.chunks)ble.firstByte=received;
  ble.chunks++;ble.bytes+=(unsigned)[d length];
 }
 for(NSUInteger j=0;j<[d length];j++){
  unsigned bad=q->badChecksums;
  C2_feed(q,bytes[j]);int ready=C2_nextFrame(q,f);
  if(q->badChecksums!=bad){
   ble.bad+=q->badChecksums-bad;
   BLE_NOTE(received,"Checksum failure on channel %d",i);
  }
  if(!ready)continue;
  if(phase==C2_Live && (f[3]!=4 || !pollClock.pending))
   BLE_NOTE(received,"Ignored frame command=%u pending=%d",f[3],pollClock.pending);
  if(phase==C2_Identify&&f[3]==0){
   if(f[4]<2||f[5]!=10||f[6]!=3){[self stop:@"Device type is not C2 (778). No further requests sent."];return;}
   phase=C2_Handshake;deadline=now()+0.35;[self send:1];put(&status,@"C2 identified. Waiting for measurements…");
  }else if(phase==C2_Live&&f[3]==4&&pollClock.pending){
   C2_Sample s={0};if(!C2_decode(f+5,f[4],&s)){BLE_NOTE(received,"Decode failed length=%u",f[4]);[self stop:fmt:@"Unexpected data length %u (expected 199). Check firmware compatibility.",f[4]]];return;}
   [self display:s payload:f+5];
   double done=now();
   if(done-received>0.05)BLE_NOTE(done,"Slow reading callback %.1f ms, manual=%d automatic=%d",(done-received)*1000,recording!=NULL,gate.active!=0);
  }
 }
}
-(void)tick:(NSTimer*)timer{
 if(!modal)usbTick();watch();
 double t=now();
 if(phase==C2_Live){
  if(ble.tick && t-ble.tick>0.1)BLE_NOTE(t,"Timer interval %.1f ms (expected 25 ms), modal=%d USB=%d",(t-ble.tick)*1000,modal,usbBusy);
  ble.tick=t;
  int gap=silence(t-last);
  if(gap==2){BLE_NOTE(t,"Silence timeout %.1f ms",(t-last)*1000);[self lost];return;}
  if(gap&&!stalled){
   int partial=0;
   for(int j=0;j<16;j++)partial+=queues[j].n;
   BLE_NOTE(t,"Delayed %.1f ms, pending=%d, clearing %d buffered bytes",(t-last)*1000,pollClock.pending,partial);
   stalled=1;[self clear];
   put(&status,@"Readings delayed   ·   Waiting for the meter…");
   if(recording)put(&fileNotice,@"CSV open   ·   Waiting for data");
   memset(queues,0,sizeof queues);
  }
  if(signalAt&&t-signalAt>3.5)[self noSignal];
  if(t>=nextSignal){nextSignal=t+1;[meter readRSSI];}
  Poll candidate=pollClock;
  if(pollNow(&candidate,t,intervalFor(rateIndex))){
   // Avoid queuing writes while CoreBluetooth applies backpressure.
   if(([tx properties]&CBCharacteristicPropertyWriteWithoutResponse)&&![meter canSendWriteWithoutResponse]){
    blockedPolls++;ble.blocked++;
    BLE_NOTE(t,"Write blocked by Bluetooth flow control");return;
   }
   if(pollClock.pending){
    expiredPolls++;ble.retries++;
    BLE_NOTE(t,"Expired #%llu after %.1f ms, %u chunks / %u bytes",ble.polls,(t-pollClock.sent)*1000,ble.chunks,ble.bytes);
   }
   ble.chunks=ble.bytes=0;ble.polls++;
   double due=candidate.period==pollClock.period?pollClock.due:pollClock.sent+candidate.period;
   BLE_NOTE(t,"Poll #%llu target %.0f ms, schedule offset %+.1f ms%s",ble.polls,candidate.period*1000,due?(t-due)*1000:0,due?"":" (manual)");
   pollClock=candidate;[self send:4];
  }
  return;
 }
 if(t<deadline||phase==C2_Idle||phase==C2_Radio)return;
 switch(phase){
 case C2_Scan:if(autoScan){reconnectTimeout=1;[self stop:@"Couldn’t find your C2 Pro. Move closer or disconnect other clients."];break;}deadline=t+12;if(![devices count])put(&status,@"Still scanning. Enable Bluetooth on your C2 Pro and close other meter apps.");break;
 case C2_Retry:
   if([central state]!=5||!meter)return;
   if([meter state]!=0){[central cancelPeripheralConnection:meter];deadline=t+1;return;}
   [self begin];break;
 case C2_Handshake:
  ble.tick=t;
  BLE_NOTE(t,"Live, target %.0f ms, write %s response",intervalFor(rateIndex)*1000,([tx properties]&4)?"without":"with");
  phase=C2_Live;last=t;linkHadReading=NO;
  // Let the next timer tick submit the first poll through the same flow-control check.
  pollClock=(Poll){.period=intervalFor(rateIndex),.due=t};
  break;
 case C2_Identify:[self recover:@"No C2 identification reply. Check that XTool is disconnected."];break;
 default:[self recover:@"Connection timed out. Move the meter closer and scan again."];
 }
}
@end

void c2start(void){if(!controller){
 NSUserDefaults *defaults=[NSUserDefaults standardUserDefaults];
 if(![defaults objectForKey:@"ActivityEnabled"])
  [defaults setBool:![defaults objectForKey:@"LastWorkingName"]&&![defaults objectForKey:@"SkipArchive"] forKey:@"ActivityEnabled"];
 controller=[C2Controller new];[controller start];}}
void c2finish(void){atomic_store(&usbStop,1);[controller applicationWillTerminate:nil];}
int c2page(void){return page;}

int c2usb(void){return usbID!=0;}
int c2busy(void){return usbBusy;}
int c2rate(void){return rateIndex;}
int c2live(void){return phase==C2_Live&&!stalled&&stats.active&&!stats.paused;}
double c2power(void){return c2live()?stats.current.watts:NAN;}
void c2open(const char *path){if(!modal)openFile([NSString stringWithUTF8String:path]);}
void c2select(int i){if(i>=0&&i<[devices count]&&!meter){selected=i;explicitSelection=1;autoScan=0;}}
void c2action(int code){
 if(modal)return;
 modal=1;
 switch(code){
 case 100:[controller pauseSession:nil];break;
 case 101:[controller record:nil];break;
 case 102:
  [[NSUserDefaults standardUserDefaults]setBool:!off(@"DisableReconnect") forKey:@"DisableReconnect"];
  if(off(@"DisableReconnect"))autoScan=0;break;
 case 119:[controller reconnect];break;
 case 103:if(!meter&&phase!=C2_Radio)[controller find:nil];break;
 case 104:[controller toggle:nil];break;
 case 105:[controller exportCSV:nil];break;
 case 106:[controller reset:controller];break;
 case 108:if(phase==C2_Scan){suspended=1;[controller stop:@"Scan stopped."];}break;
 case 109:if(!recording)setArmed(!detecting());break;
 case 115:if(manualHold&&!recording)[controller reset:nil];break;
 case 116:finishActivity();break;
 case 117:if(phase==C2_Live&&!pollClock.pending)pollClock.due=0;break;
 case 118:flushSnapshot();break;
 case 120:bleClear();break;
 case 107:put(&problem,nil);break;
 default:if(code>=110&&code<115){
  rateIndex=code-110;
  double t=now();BLE_NOTE(t,"Changed period to %.0f ms",intervalFor(rateIndex)*1000);
  [[NSUserDefaults standardUserDefaults]setInteger:rateIndex+1 forKey:@"C2RateIndex"];
 }else act(code);
 }
 modal=0;
}
int c2flag(int key){
 switch(key){
 case 0:return stats.paused;
 case 1:return recording!=NULL;
 case 2:return (meter!=nil||phase==C2_Radio);
 case 3:return [central state]==5;
 case 4:return (int)[namesList count];
 case 5:return selected;
 case 6:return stats.n;
 case 7:return historyFile&&!recording&&!historyError;
 case 8:return sessionKey;
 case 9:return usbJob&&!usbBusy;
 case 10:return stats.count>exportedCount&&!armed()&&!recording;
 case 11:return pending!=NULL;
 case 12:return phase==C2_Scan;
 case 13:return phase==C2_Live;
 case 14:return detecting();
 case 22:return manualHold;
 case 15:return gate.active;
 case 16:return gate.failed;
 case 17:return phase==C2_Live&&!pollClock.pending;
 case 19:return autoScan;
 case 20:return reconnectTimeout;
 case 21:return verifiedSlot;
 case 29:return failedSlot;
 case 30:return viewUSB;
 // A retry must never import a different recording after a slot replacement.
 case 31:return failedSlot>0&&failedSlot<=2&&usbJob&&!memcmp(usbJob->wanted,shown[failedSlot-1].meta,21);
 case 24:return usbBusy&&usbJob?usbJob->selected+1:0;
 case 25:return checkingArchive;
 case 26:return atomic_load(&usbRows);
 case 27:return viewUSB==3;
 case 28:return usbBusy&&usbBatch;
 case 23:return slotsChecked;
 case 18:return gate.active&&!gate.remaining&&c2live()&&!gate.failed;
 default:return 0;
 }
}
const char *c2info(int field){
 if(field>=100&&field-100<[namesList count])return [[namesList objectAtIndex:field-100] UTF8String];
 if(field>=10&&field<16)return stats.active&&stats.field[field-10][0]?stats.field[field-10]:"—";
 NSString *v=nil;
 switch(field){
 case 0:
  if(!stats.paused&&!recording)return c2info(20);
  v=stats.paused?@"Paused":@"Recording";break;
 case 1:v=chartTitle;break;
 case 23:v=chartPath;break;
 case 24:v=chartDate;break;
 case 2:v=chartMeter;break;
 case 3:v=usbStatus;break;
 case 4:v=status;break;
 case 5:v=signalField;break;
 case 6:v=fileNotice;break;
 case 7:v=problem;break;
 case 16:v=recording?recordPath:nil;break;
 case 18:v=autoPath?:protectedPath;break;
 case 19:v=activityLabel();break;
 case 21:
  if(stats.paused)v=@"Paused";
  else if(phase==C2_Retry||phase==C2_Radio)v=@"Reconnecting";
  else if(phase==C2_Live&&stalled)v=@"Delayed";
  else if(phase==C2_Live&&!linkHadReading)v=@"Initializing";
  else if(!c2live())v=meter?@"Waiting for data":@"Stopped";
  else if(gate.failed)v=@"Save failed";
  else if(recording)v=@"Manual CSV";
  else if(armed())v=gate.active?(gate.remaining?fmt:@"Idle · %d s",gate.remaining]:(detecting()?@"Recording":@"Continuous")):@"Waiting for activity";
  else v=@"Monitoring only";
  break;
 case 26:v=bleSummary();break;
 case 27:v=bleText(80);break;
 case 28:v=fmt:@"C2 Link %@ · Bluetooth diagnostics · %@ · %@\n%@\nCurrent session: %llu samples, %.3f s active, %.3f s excluded (%.3f s link loss), %llu interruptions, %.0f ms target\n%llu events since clear. Newest first, up to %d. Times are seconds since the first logged event.\nReply times use the latest poll. Replies after retries may belong to an earlier request.\n%@",
   [[NSBundle mainBundle]objectForInfoDictionaryKey:@"CFBundleShortVersionString"]?:@"test",[NSDate date],[[NSProcessInfo processInfo]operatingSystemVersionString],bleSummary(),stats.count,stats.seconds,stats.excluded,stats.linkSeconds,stats.losses,intervalFor(rateIndex)*1000,ble.count,BLELogCapacity,bleText(BLELogCapacity)];break;
 case 25:v=fmt:@"Poll retries %llu · Busy ticks %llu\nLatest request to reading  %@",expiredPolls,blockedPolls,replyDelay>=0?fmt:@"%.0f ms",replyDelay]:@"—"];break;
 case 29:{
  // Display only an already cached Device Information firmware revision.
  // Never discover services or issue extra reads in the sampling loop.
  for(CBService *service in [meter services]){
   if(![[service UUID] isEqual:[CBUUID UUIDWithString:@"180A"]])continue;
   for(CBCharacteristic *field in [service characteristics]){
    if(![[field UUID] isEqual:[CBUUID UUIDWithString:@"2A26"]])continue;
    NSData *data=[field value];
    if([data length] && [data length]<=64)
     v=[[[[NSString alloc]initWithData:data encoding:NSUTF8StringEncoding]autorelease] stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]];
   }
  }
  break;
 }
 case 22:v=linkHadReading?fmt:@"Last response · %.1f s ago",fmax(0,now()-last)]:@"Waiting for first reading";break;
 case 20:
  if(phase==C2_Scan)v=autoScan?@"Finding meter…":@"Scanning";
  else if(phase==C2_Identify||phase==C2_Handshake)v=@"Authenticating…";
  else if(phase==C2_Live)v=stalled?@"Delayed":!linkHadReading?@"Initializing":@"Connected";
  else if(phase==C2_Retry||phase==C2_Radio||(meter&&remembered))v=@"Reconnecting";
  else if(meter)v=@"Connecting";
  else v=reconnectTimeout?@"Failed":@"Disconnected";
  break;
 case 17:v=archived?activeArchive:nil;break;
 case 8:if(usbJob&&!usbBusy)v=fmt:@"%u devices · %u candidates · %u replies · %u sample bytes",usbJob->devices,usbJob->candidates,usbJob->frames,usbJob->received];break;
 }
 return v?[v UTF8String]:"";
}
double c2device(int i,int field){
 MeterSlot s=shown[i];return field==0?s.n:field==1?s.ms:field==2?s.mwh/1000.:s.mah;
}
double c2metric(int group,int k){
 if(group==10)return linkHadReading?lastReadingWall:0;
 if(group==9)return autoFD>=0&&committed?(k==0?acceptedRows:tail.mah-origin.mah):0;
 if(group==8)return autoFD>=0&&committed?(k==0?tail.ms-origin.ms:tail.wh-origin.wh):0;
 if(group==7){
  if(k<4)return c2live()?recentMetric(&stats,k):NAN;
  double total=stats.seconds+stats.excluded;
  switch(k){
   case 4:return total>0?100*stats.seconds/total:NAN;
   case 5:return stats.excluded;
   case 6:return stats.gaps;
   case 7:return stats.losses;
   case 8:return stats.linkSeconds;
   case 9:return 1/intervalFor(rateIndex);
   default:return NAN;
  }
 }
 if(group<4){
  if(!stats.count)return NAN;
  if(group==0)return stats.active&&stats.n?stats.points[stats.n-1].v[k]:NAN;
  return group==1?stats.low[k]:group==2?stats.mean[k]:stats.high[k];
 }
 if(group==6)return stats.active?stats.current.lines[k]:NAN;
 int r=group==5;
 double v[]={r?rec.mah:stats.mah,r?rec.wh:stats.wh,r?rec.active:stats.seconds,r?rec.base.previous:sessionBase.previous,r?rec.rows:stats.count};
 return v[k];
}
double c2point(int i,int k){
 Point p=stats.points[i];return k==3?p.time:k==4?p.split:p.v[k];
}
#include "Snapshot.h"
