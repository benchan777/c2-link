// Run the actual non-ARC controller with a central that never owns the meter.
#include "app.m"
#include <assert.h>
void *newSessionPath(void){return NULL;}
void *archiveSlot(void *bytes,unsigned long length,int slot){return NULL;}
static int destroyed,cancellations,detached;
@interface LifetimeMeter : NSObject
@end
@implementation LifetimeMeter
-(void)setDelegate:(id)value{assert(!value);detached++;}
-(void)dealloc{destroyed++;[super dealloc];}
@end
@interface LifetimeCentral : NSObject
@end
@implementation LifetimeCentral
-(void)scanForPeripheralsWithServices:(NSArray *)services options:(NSDictionary *)options{}
-(CBManagerState)state{return CBManagerStatePoweredOn;}
-(void)stopScan{}
-(void)connectPeripheral:(CBPeripheral *)p options:(NSDictionary *)options{assert(p==meter);}
-(void)cancelPeripheralConnection:(CBPeripheral *)p{
 assert(p && !meter && destroyed==0 && detached==1);
 cancellations++;
 [p retain];
 [controller centralManager:central didDisconnectPeripheral:p error:nil];
 [p release];
}
@end
int main(void){
 @autoreleasepool {
  controller=[C2Controller new];central=(CBCentralManager *)[LifetimeCentral new];
  devices=[NSMutableArray new];namesList=[NSMutableArray new];notify=[NSMutableArray new];
  __block int losses=0;
  id observer=[[NSNotificationCenter defaultCenter]addObserverForName:@"C2LinkUnexpectedDisconnect"
    object:nil queue:nil usingBlock:^(NSNotification *note){losses++;}];
  for(int mode=0;mode<3;mode++){
   destroyed=cancellations=detached=0;
   LifetimeMeter *fake=[LifetimeMeter new];
   [devices addObject:fake];[fake release];selected=0;
   [controller toggle:nil];
   assert(phase==C2_Connecting && meter);
   // Simulate a scan refresh before the pending operation completes.
   [devices removeAllObjects];assert(!destroyed);
   if(mode==0){lastWatch=now();deadline=0;[controller tick:nil];}
   if(mode!=0)linkHadReading=YES;
   if(mode==1)[controller toggle:nil];
   if(mode==2){sessionUID=@"test";remembered=1;[controller centralManagerDidUpdateState:central];}
   assert(losses==(mode==2 ? 1:0));
   assert(!meter && destroyed==1 && detached==1);
   assert(cancellations==(mode==2 ? 0:1));
   [controller stop:@"Already stopped"];
   assert(destroyed==1 && phase==C2_Idle);
  }
  bleClear();bleEvent(1,-80,0.4,"EXCLUDED 2000 ms");
  assert(strstr(c2info(27),"EXCLUDED") && strstr(c2info(28),"-80 dBm"));
  c2action(120);assert(!strlen(c2info(27)));
  reportLinkLoss();assert(losses==1);
  linkHadReading=YES;
  reportLinkLoss();reportLinkLoss();assert(losses==2);
  phase=C2_Live;remembered=1;stalled=0;
  assert(!strcmp(c2info(20),"Initializing"));
  linkHadReading=YES;
  assert(!strcmp(c2info(20),"Connected"));
  stalled=1;
  assert(!strcmp(c2info(20),"Delayed"));
  phase=C2_Retry;
  assert(!strcmp(c2info(20),"Reconnecting"));
  [[NSNotificationCenter defaultCenter]removeObserver:observer];
  puts("Bluetooth timeout, cancel, reentrant disconnect and radio reset passed");
 }
 return 0;
}
