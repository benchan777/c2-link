#include "usb_records.h"
#include <pthread.h>
#include <stddef.h>
// ABI declarations for the public IOKit IOUSBInterfaceInterface245 and
// IOCFPlugIn interfaces. Only the methods used below are named.
typedef uint32_t U32;
typedef uint8_t U8;
typedef int32_t USBResult;
typedef struct {U8 b[16];} InterfaceID;
typedef struct {
 void *reserved;
 USBResult (*query)(void*,InterfaceID,void**);
 void *retain;
 U32 (*release)(void*);
} Plugin;
typedef struct {
 Plugin base;
 void *async[4];
 USBResult (*open)(void*);
 USBResult (*close)(void*);
 void *classInfo[3];
 USBResult (*vendor)(void*,uint16_t*);
 USBResult (*product)(void*,uint16_t*);
 void *releaseNumber,*configuration;
 USBResult (*number)(void*,U8*);
 USBResult (*alternate)(void*,U8*);
 USBResult (*endpoints)(void*,U8*);
 void *unused[6];
 USBResult (*pipe)(void*,U8,U8*,U8*,U8*,uint16_t*,U8*);
 void *other[12];
 USBResult (*readTO)(void*,U8,void*,U32*,U32,U32);
 USBResult (*writeTO)(void*,U8,void*,U32,U32,U32);
} USBInterface;
_Static_assert(offsetof(USBInterface,readTO)==39*sizeof(void*),"IOUSBLib ReadPipeTO");
#ifndef __APPLE__
extern void *CFUUIDGetConstantUUIDWithBytes(void*,U8,U8,U8,U8,U8,U8,U8,U8,U8,U8,U8,U8,U8,U8,U8,U8);
extern void CFRelease(const void*);
extern U8 CFNumberGetValue(const void*,long,void*);
extern unsigned long CFNumberGetTypeID(void),CFGetTypeID(const void*);

extern void *IOServiceMatching(const char*);
extern int IOServiceGetMatchingServices(U32,void*,U32*);
extern U32 IOIteratorNext(U32);
extern int IOObjectRelease(U32);
extern int IOObjectRetain(U32);
#endif
extern int IOCreatePlugInInterfaceForService(U32,const void*,const void*,Plugin***,int*);
extern int IODestroyPlugInInterface(Plugin**);
typedef struct {USBInterface **handle;U8 in,out;uint16_t packet;void *device;} MeterPort;
static atomic_int usbStop,usbReady,usbStage,usbRows;
#include "usb_scan.h"
#include <sys/types.h>
#include <sys/sysctl.h>
#include <time.h>
static USBInterface **usbPlugin(U32 device,USBJob *j){
 Plugin **plugin=NULL;int score=0;
 const void *type=CFUUIDGetConstantUUIDWithBytes(NULL,0x2d,0x97,0x86,0xc6,0x9e,0xf3,0x11,0xd4,0xad,0x51,0,0x0a,0x27,5,0x28,0x61);
 const void *pi=CFUUIDGetConstantUUIDWithBytes(NULL,0xc2,0x44,0xe8,0x58,0x10,0x9c,0x11,0xd4,0x91,0xd4,0,0x50,0xe4,0xc6,0x42,0x6f);
 InterfaceID iid={{0x64,0xba,0xbd,0xd2,0x0f,0x6b,0x4b,0x4f,0x8e,0x3e,0xdc,0x36,4,0x69,0x87,0xad}};
 int result=IOCreatePlugInInterfaceForService(device,type,pi,&plugin,&score);
 usbLog(j,"IOCreatePlugInInterfaceForService 0x%08X, plug-in %s\n",result,plugin?"present":"absent");
 if(result||!plugin)return NULL;
 USBInterface **usb=NULL;
 result=(*plugin)->query(plugin,iid,(void**)&usb);
 IODestroyPlugInInterface(plugin);
 usbLog(j,"QueryInterface 245 result 0x%08X, interface %s\n",result,usb?"present":"absent");
 if(result)return NULL;
 return usb;
}
#include "usb_device.h"
static int usbOpen(USBJob *j,MeterPort *port){
 U32 fallback=0;
 U32 match=scanUSB(j,&fallback);
 if(fallback){
  match=prepareDevice(j,port,fallback);
  IOObjectRelease(fallback);
 }
 if(!match)return 0;
 USBInterface **h=usbPlugin(match,j);IOObjectRelease(match);
 if(!h)return usbFail(j,"Cannot access the USB interface. Reconnect the meter.");
 USBInterface *u=*h;U8 number=255,alt=255,count=0;
 uint16_t v=0,p=0;
 int rv=u->vendor(h,&v),rp=u->product(h,&p),rn=u->number(h,&number),ra=u->alternate(h,&alt);
 usbLog(j,"Plug-in VID=%04X PID=%04X interface=%u alt=%u results %08X / %08X / %08X / %08X\n",v,p,number,alt,rv,rp,rn,ra);
 if(rv||rp||!meterID(v,p)||rn||number||ra||alt||atomic_load(&usbStop)){
  u->base.release(h);return usbFail(j,"USB descriptor check failed. Save the report.");
 }
 int result=u->open(h);
 usbLog(j,"USBInterfaceOpen 0x%08X\n",result);
 if(result){
  u->base.release(h);
  return usbFail(j,"Cannot open USB. Close other USB apps and reconnect the meter.");
 }
 port->handle=h;
 result=u->endpoints(h,&count);usbLog(j,"GetNumEndpoints 0x%08X count=%u\n",result,count);
 if(result)return usbFail(j,"Cannot read USB endpoints.");
 for(unsigned i=1;i<=count;i++){
  U8 dir,ep,type,interval;uint16_t size;
  result=u->pipe(h,i,&dir,&ep,&type,&size,&interval);
  if(result){usbLog(j,"GetPipeProperties %u error %08X\n",i,result);continue;}
  usbLog(j,"Pipe %u endpoint %02X type %d max %u\n",i,ep|(dir<<7),type,size);
  if(type!=2)continue;
  if(dir==0&&ep==1)port->out=i;
  if(dir==1&&ep==2){port->in=i;port->packet=size;}
 }
 if(!port->in||!port->out||!port->packet||port->packet>1024)return usbFail(j,"C2 bulk endpoints unavailable. Save the report.");
 return 1;
}
static double monotime(void){
 struct timespec ts;clock_gettime(CLOCK_MONOTONIC,&ts);return ts.tv_sec+ts.tv_nsec*1e-9;
}
static int usbExchange(USBJob *j,MeterPort *port,int cmd){
 USBInterface **h=port->handle;
 U8 request[63],buf[1024];j->used=0;
 if(atomic_load(&usbStop))return usbFail(j,"Cancelled.");
 if(!usbRequest(request,cmd,cmd==9?&j->slots[j->selected]:NULL))return usbFail(j,"Invalid request.");
 atomic_store(&usbStage,cmd);
 double delayStart=monotime();
 usleep(10000);
 if(atomic_load(&usbStop))return usbFail(j,"Cancelled.");
 usbLog(j,"Pre-write wait %.2f ms\n",1000*(monotime()-delayStart));
 if(cmd==9)usbLog(j,"Expecting %u sample bytes, first packet deadline 15 s\n",(unsigned)(j->slots[j->selected].n*j->slots[j->selected].width));
 usbLog(j,"TX");for(int k=0;k<request[2]+5;k++)usbLog(j," %02X",request[k]);usbLog(j," (63 bytes)\n");
 j->requests++;
 int result=(*h)->writeTO(h,port->out,request,63,1200,1500);
 usbLog(j,"WritePipeTO 0x%08X\n",result);
 if(result){return usbFail(j,"USB write failed. Reconnect the meter.");}
 double start=monotime(),last=start;unsigned packets=0,timeouts=0;
 while(!usbComplete(j,cmd)){
  if(atomic_load(&usbStop))return usbFail(j,"Transfer cancelled.");
  U32 size=port->packet;
  result=(*h)->readTO(h,port->in,buf,&size,500,750);
  double t=monotime();
  if(result&&(U32)result!=0xe00002d6u&&(U32)result!=0xe0004051u){
   usbLog(j,"Read %08x\n",result);return usbFail(j,"USB read failed. Check the connection.");
  }
  if(result){timeouts++;usbLog(j,"Read timeout %u code=%08X elapsed=%.3fs\n",timeouts,result,t-start);}
  if(!result&&size){
   if(size>sizeof(buf))return usbFail(j,"Invalid read length.");
   if(packets++<2){
    if(cmd==9&&packets==1&&size>=3&&buf[0]==0xee)usbLog(j,"Packet prefix %02X %02X %02X\n",buf[0],buf[1],buf[2]);
    usbLog(j,"RX packet %u, %u bytes after %.3f s\n",packets,size,t-start);
   }
   unsigned before=j->frames;
   if(!usbFeed(j,cmd,buf,size))return 0;
   if(j->frames>before)last=t;
   if(cmd==9)atomic_store(&usbRows,j->received/j->slots[j->selected].width);
  }
  if(cmd==9&&!packets&&t-start>=15)return usbFail(j,"No recording reply after 15 s. Save report.");
  if(!usbComplete(j,cmd)&&((t-last>5&&(cmd!=9||packets))||t-start>300))return usbFail(j,cmd==9?"Incomplete download. No file saved.":cmd==8?"Slot list incomplete. Retry.":"No C2 version reply. Reconnect and retry.");
 }
 usbLog(j,"%u packets, %.3f seconds\n",packets,monotime()-start);return 1;
}
static void *usbWorker(void *arg){
 @autoreleasepool{
  USBJob *j=arg;MeterPort port={0};
  char os[80]="unknown",stamp[48]="unknown";
  size_t bytes=sizeof(os);
  if(sysctlbyname("kern.osproductversion",os,&bytes,NULL,0))strcpy(os,"unknown");
  time_t ts=time(NULL);struct tm utc;
  if(gmtime_r(&ts,&utc))strftime(stamp,sizeof(stamp),"%Y-%m-%d %H:%M:%S UTC",&utc);
  double started=monotime();
  usbLog(j,"C2 Link 2.15 · Mac USB diagnostics\n%s · macOS %s · arm64\n",stamp,os);
  usbLog(j,"Action: %s\n",j->selected==USB_SCAN_ONLY?"scan only":j->selected==USB_LIST?"check slots":j->selected?"download slot 2":"download slot 1");
  if(usbOpen(j,&port)&&usbExchange(j,&port,1)&&usbExchange(j,&port,8)&&j->selected>=0){
   for(int attempt=0;attempt<2;attempt++){
    if(memcmp(j->wanted,j->slots[j->selected].meta,21)){
     usbFail(j,"Recording changed. Check slots again.");break;
    }
    if(usbExchange(j,&port,9)){
     atomic_store(&usbStage,10);usbCSV(j,&usbStop);break;
    }
    if(attempt || atomic_load(&usbStop) || !j->error || strcmp(j->error,"Incomplete download. No file saved."))break;
    usbLog(j,"Incomplete read at %u bytes. Rechecking model and slots before one retry.\n",j->received);
    usbRestartRead(j);atomic_store(&usbRows,0);
    if(!usbExchange(j,&port,1)||!usbExchange(j,&port,8))break;
   }
  }
  if(port.handle){
   usbLog(j,"USBInterfaceClose 0x%08X\n",(*port.handle)->close(port.handle));(*port.handle)->base.release(port.handle);
  }
  closeDevice(j,&port);
  if(atomic_load(&usbStop))usbFail(j,"Transfer cancelled.");
  usbLog(j,"%.3f s, %u outgoing USB requests\n",monotime()-started,j->requests);
  usbLog(j,"%u frames, %u other, %u sample bytes\n%s\n",j->frames,j->other,j->received,j->error?j->error:"Complete");
 }
 atomic_store(&usbReady,1);return NULL;
}
