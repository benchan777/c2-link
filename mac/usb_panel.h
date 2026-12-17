#include "usb_mac.h"
@interface NSWindow (USBWindow)
-(void)setReleasedWhenClosed:(BOOL)b;
-(void)orderOut:(id)sender;
@end
@interface NSPasteboard:NSObject
+(instancetype)generalPasteboard;
-(NSInteger)clearContents;
-(BOOL)setString:(NSString*)s forType:(NSString*)t;
@end
static NSTextField *usbStatus;
static USBJob *usbJob;
static MeterSlot shown[2];
static int usbBusy,usbLastProgress=-1;
static void usbUpdate(void){[shell setNeedsDisplay:YES];}
static NSString *meterTotals(void){
 MeterSlot slot=usbJob->slots[usbJob->selected];
 return fmt:@"Meter    %.6f Wh    ·    %.3f mAh",slot.mwh/1000.,slot.mah];
}
static void usbSave(int report){
 if(!usbJob||usbBusy||(!report&&(!usbJob->csvLength||usbJob->error)))return;
 NSSavePanel *save=[NSSavePanel savePanel];
 [save setAllowedFileTypes:report?@[@"txt"]:@[@"csv"]];
 time_t ts=time(NULL);struct tm local;char name[68]="C2-USB-report.txt";
 if(localtime_r(&ts,&local))strftime(name,sizeof(name),"C2-USB-report-%Y%m%d-%H%M%S.txt",&local);
 [save setNameFieldStringValue:report?fmt:@"%s",name]:fmt:@"C2-USB-Slot-%d.csv",usbJob->selected+1]];
 if([save runModal]!=1)return;
 NSData *data=report?[NSData dataWithBytes:usbJob->report length:strlen(usbJob->report)]:
                      [NSData dataWithBytes:usbJob->csv length:usbJob->csvLength];
 if([data writeToURL:[save URL] atomically:YES]){
  if(!report){remember([[save URL]path]);storeMeter([[save URL]path],meterTotals());}
  [usbStatus setStringValue:report?@"USB report saved.":fmt:@"Slot %d saved as CSV. The recording remains on the meter.",usbJob->selected+1]];
 }else [usbStatus setStringValue:@"Could not save. Choose another location and try again."];
}
static void usbBegin(int index){
 if(usbBusy)return;
 if(index>=0&&usbJob&&usbJob->selected==index&&usbJob->csvLength&&!usbJob->error){if(viewUSB)openUSB();else usbSave(0);return;}
 USBJob *next=calloc(1,sizeof(*next));
 if(!next){[usbStatus setStringValue:@"Not enough memory."];return;}
 if(usbJob){free(usbJob->csv);free(usbJob);}
 usbJob=next;next->expected=-1;next->selected=index;
 if(index>=0)memcpy(next->wanted,shown[index].meta,21);
 else for(int i=0;i<2;i++){
  shown[i]=(MeterSlot){0};
 }
 usbStop=0;usbReady=0;usbStage=0;usbRows=0;usbLastProgress=-1;
 usbBusy=1;usbUpdate();[usbStatus setStringValue:@"Looking for the C2 Pro…"];
 pthread_t worker;
 if(pthread_create(&worker,NULL,usbWorker,next)){
  usbFail(next,"Cannot start the USB reader.");usbReady=1;
 }else pthread_detach(worker);
}
static void usbTick(void){
 if(!usbBusy)return;
 USBJob *j=usbJob;
 if(!atomic_load(&usbReady)){
  int stage=atomic_load(&usbStage),rows=atomic_load(&usbRows);
  int code=stage*100000+rows;
  if(code!=usbLastProgress){
   usbLastProgress=code;
   if(stage==1)[usbStatus setStringValue:@"Verifying C2 Pro…"];
   if(stage==8)[usbStatus setStringValue:@"Checking the two recording slots…"];
   if(stage==9)[usbStatus setStringValue:fmt:@"Downloading slot %d     ·     %d / %u samples",j->selected+1,rows,shown[j->selected].n]];
   if(stage==10)[usbStatus setStringValue:@"Preparing the CSV…"];
  }
  return;
 }
 usbBusy=0;
 if(atomic_load(&usbStop))usbFail(j,"Transfer cancelled.");
 for(int i=0;i<2;i++){
  shown[i]=j->error&&!(j->selected>=0&&j->found==j->expected&&j->found>0)?(MeterSlot){0}:j->slots[i];
 }
 [usbStatus setStringValue:j->error?fmt:@"%s",j->error]:j->selected>=0?@"Download complete. Select Save CSV to save another copy.":j->found?@"Choose a recording to download.":@"No saved recordings found."];
 if(!j->error&&j->selected==USB_SCAN_ONLY){
  [usbStatus setStringValue:fmt:@"Scan complete    ·    %u devices    ·    %u matching interfaces    ·    No commands sent",j->devices,j->candidates]];
 }
 usbUpdate();
 if(!j->error&&j->selected>=0){
  modal=1;
  if(viewUSB&&page==1)openUSB();else if(!viewUSB)usbSave(0);
  modal=0;
 }
}

static void openUSB(void){
 extern void *archiveSlot(void *,unsigned long,int);
 NSString *path=(NSString *)archiveSlot(usbJob->csv,usbJob->csvLength,usbJob->selected+1);
 if(path){storeMeter(path,meterTotals());openFile(path);[path release];return;}
 queueGraph(nil,fmt:@"C2 USB • Slot %d",usbJob->selected+1],meterTotals(),[NSData dataWithBytes:usbJob->csv length:usbJob->csvLength]);
}
static uint64_t connectedUSB(void){
 U32 it=0,obj;uint64_t ident=0;void *dict=IOServiceMatching("IOUSBHostDevice");
 if(dict&&!IOServiceGetMatchingServices(0,dict,&it)&&it){
  while((obj=IOIteratorNext(it))){
   if(meterID(usbProperty(obj,USBKEY("idVendor"),16).value,usbProperty(obj,USBKEY("idProduct"),16).value)){
    uint64_t key=0;IORegistryEntryGetRegistryEntryID(obj,&key);ident^=key;
   }
   IOObjectRelease(obj);
  }
  IOObjectRelease(it);
 }
 return ident;
}
