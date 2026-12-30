#include "usb_mac.h"
static int usbBatch;
static NSString *usbStatus,*batchFirst;
static uint8_t batchNext[21];
static void batchError(void){
 if(!usbBatch)return;
 put(&usbStatus,batchFirst?fmt:@"%@ · Slot 2: %@",batchFirst,usbStatus]:fmt:@"Slot 1: %@ · Slot 2 not started",usbStatus]);
 usbBatch=0;
}
static USBJob *usbJob;
static MeterSlot shown[2];
static int failedSlot,verifiedSlot,slotsChecked,checkingArchive;
static int usbBusy,usbLastProgress=-1;
static NSString *meterTotals(void){
 MeterSlot slot=usbJob->slots[usbJob->selected];
 return fmt:@"Meter    %.6f Wh    ·    %.3f mAh",slot.mwh/1000.,slot.mah];
}
static void usbSave(int report){
 if(!usbJob||usbBusy||(!report&&(!usbJob->csvLength||usbJob->error)))return;
 NSSavePanel *save=[NSSavePanel savePanel];
 [save setAllowedContentTypes:report?@[UTTypePlainText]:@[UTTypeCommaSeparatedText]];
 time_t ts=time(NULL);struct tm local;char name[68]="C2-USB-report.txt";
 if(localtime_r(&ts,&local))strftime(name,sizeof(name),"C2-USB-report-%Y%m%d-%H%M%S.txt",&local);
 [save setNameFieldStringValue:report?fmt:@"%s",name]:fmt:@"C2-USB-Slot-%d.csv",usbJob->selected+1]];
 if([save runModal]!=1)return;
 NSData *data=report?[NSData dataWithBytes:usbJob->report length:strlen(usbJob->report)]:
                      [NSData dataWithBytes:usbJob->csv length:usbJob->csvLength];
 if(!report && [recent() containsObject:[[save URL]path]]){
  put(&usbStatus,@"Choose a new export name outside the recordings library.");return;
 }
 if([data writeToURL:[save URL] atomically:YES]){
  put(&usbStatus,report?@"USB report saved.":fmt:@"Slot %d saved as CSV. The recording remains on the meter.",usbJob->selected+1]);
 }else put(&usbStatus,@"Could not save. Choose another location and try again.");
}
static void usbBegin(int index){
 if(usbBusy)return;
 if(index<0)usbBatch=0;
 USBJob *next=calloc(1,sizeof(*next));
 if(!next){put(&usbStatus,@"Not enough memory.");batchError();return;}
 if(usbJob){free(usbJob->csv);free(usbJob);}
 failedSlot=verifiedSlot=0;slotsChecked=0;
 usbJob=next;next->expected=-1;next->selected=index;
 if(index>=0)memcpy(next->wanted,shown[index].meta,21);
 else for(int i=0;i<2;i++){
  shown[i]=(MeterSlot){0};
 }
 usbStop=0;usbReady=0;usbStage=0;usbRows=0;usbLastProgress=-1;
 usbBusy=1;put(&usbStatus,@"Looking for the C2 Pro…");
 pthread_t worker;
 if(pthread_create(&worker,NULL,usbWorker,next)){
  usbFail(next,"Cannot start the USB reader.");usbReady=1;
 }else pthread_detach(worker);
}
static void usbTick(void){
 if(!usbBusy||checkingArchive)return;
 USBJob *j=usbJob;
 if(!atomic_load(&usbReady)){
  int stage=atomic_load(&usbStage),rows=atomic_load(&usbRows);
  int code=stage*100000+rows;
  if(code!=usbLastProgress){
   usbLastProgress=code;
   if(stage==1)put(&usbStatus,@"Verifying C2 Pro…");
   if(stage==8)put(&usbStatus,@"Checking the two recording slots…");
   if(stage==9)put(&usbStatus,fmt:@"Downloading slot %d     ·     %d / %u samples",j->selected+1,rows,shown[j->selected].n]);
   if(stage==10)put(&usbStatus,@"Preparing the CSV…");
  }
  return;
 }
 usbBusy=0;
 if(atomic_load(&usbStop))usbFail(j,"Transfer cancelled.");
 slotsChecked=!j->error&&j->selected!=USB_SCAN_ONLY;
 for(int i=0;i<2;i++){
  shown[i]=j->error&&!(j->selected>=0&&j->found==j->expected&&j->found>0)?(MeterSlot){0}:j->slots[i];
 }
 put(&usbStatus,j->error?fmt:@"%s",j->error]:j->selected>=0?@"Download complete. Select Save CSV to save another copy.":j->found?@"Choose a recording to download.":@"No saved recordings found.");
 if(j->error){if(!usbStop && j->selected>=0 && viewUSB)failedSlot=j->selected+1;batchError();}
 if(!j->error&&j->selected==USB_SCAN_ONLY){
  put(&usbStatus,fmt:@"Scan complete    ·    %u devices    ·    %u matching interfaces    ·    No commands sent",j->devices,j->candidates]);
 }

 if(!j->error&&j->selected>=0){
  modal=1;
  if(viewUSB&&page==1)openUSB();else if(!viewUSB)usbSave(0);
  modal=0;
 }
}

static void openUSB(void){
 extern void beginArchive(void *,unsigned long,int);
 checkingArchive=usbBusy=1;
 put(&usbStatus,@"Verifying samples against local recordings…");
 beginArchive(usbJob->csv,usbJob->csvLength,usbJob->selected+1);
}
const char *c2slotKey(int index){
 if(index<0||index>1||!shown[index].n)return "";
 return [[[NSData dataWithBytes:shown[index].meta length:21] base64EncodedStringWithOptions:0] UTF8String];
}
void c2archiveDone(int reused,const char *p,const char *message){
 if(!checkingArchive)return;
 checkingArchive=usbBusy=0;
 put(&usbStatus,[NSString stringWithUTF8String:message]);
 if(!p){failedSlot=usbJob->selected+1;batchError();return;}
 NSString *path=[NSString stringWithUTF8String:p];
 storeMeter(path,meterTotals());
 if(![recent() containsObject:path])remember(path);
 verifiedSlot=usbJob->selected+1;
 if(viewUSB==1&&page==1)openFile(path);
 if(usbBatch){
  NSString *result=fmt:@"Slot %d: %@",verifiedSlot,reused?@"already saved":@"imported"];
  if(verifiedSlot==1){
   put(&batchFirst,result);
   if(page==1&&shown[1].n&&!memcmp(batchNext,shown[1].meta,21)){usbBegin(1);return;}
   put(&usbStatus,fmt:@"%@ · Slot 2 changed or unavailable. Refresh to retry.",result]);
  }else put(&usbStatus,fmt:@"%@ · %@",batchFirst,result]);
  usbBatch=0;
 }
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
