// IOUSBDeviceInterface245. Use only after the ordinary interface scan failed.
// Never seize/reset a device, change an active configuration or write firmware.
#include <unistd.h>
typedef struct {
 Plugin base;
 void *async[4];
 USBResult (*open)(void*),(*close)(void*);
 void *classInfo[3];
 USBResult (*vendor)(void*,uint16_t*),(*product)(void*,uint16_t*);
 void *details[4];
 USBResult (*configCount)(void*,U8*);
 void *location;
 USBResult (*descriptor)(void*,U8,U8**);
 USBResult (*config)(void*,U8*);
 USBResult (*selectConfig)(void*,U8);
 void *unused[4];
 USBResult (*interfaces)(void*,uint16_t*,U32*);
} USBDeviceAPI;
_Static_assert(offsetof(USBDeviceAPI,descriptor)==21*sizeof(void*),"configuration descriptor ABI");
_Static_assert(offsetof(USBDeviceAPI,interfaces)==28*sizeof(void*),"interface iterator ABI");

static U32 configureC2(USBJob *j,USBDeviceAPI **h){
 USBDeviceAPI *d=*h;
 U8 count=0,current=0,*desc=NULL;
 int rc=d->configCount(h,&count);
 usbLog(j,"GetNumberOfConfigurations 0x%08X count=%u\n",rc,count);
 if(rc||count!=1)return usbFail(j,"Unexpected USB configuration count. Save the report.");
 rc=d->descriptor(h,0,&desc);
 usbLog(j,"GetConfigurationDescriptorPtr 0x%08X\n",rc);
 if(rc||!desc||desc[0]<9||desc[1]!=2||u16le(desc+2)<9||!desc[4]||!desc[5])
  return usbFail(j,"Missing USB configuration descriptor. Save the report.");
 U8 wanted=desc[5];
 usbLog(j,"Descriptor total=%u interfaces=%u configuration=%u\n",u16le(desc+2),desc[4],wanted);
 rc=d->config(h,&current);
 usbLog(j,"GetConfiguration 0x%08X active=%u\n",rc,current);
 if(rc||(current&&current!=wanted))return usbFail(j,"Cannot confirm the active USB configuration.");
 if(!current){
  if(atomic_load(&usbStop))return usbFail(j,"Cancelled.");
  rc=d->selectConfig(h,wanted);
  usbLog(j,"SetConfiguration(%u) 0x%08X\n",wanted,rc);
  if(rc)return usbFail(j,"USB configuration failed. Close other USB apps and reconnect the meter.");
  rc=d->config(h,&current);
  usbLog(j,"After selection GetConfiguration 0x%08X active=%u\n",rc,current);
  if(rc||current!=wanted)return usbFail(j,"USB configuration did not activate. Save the report.");
 }
 for(int pass=0;pass<21;pass++){
  if(atomic_load(&usbStop))return usbFail(j,"Cancelled.");
  uint16_t any[4]={65535,65535,65535,65535};
  U32 it=0,child;
  rc=d->interfaces(h,any,&it);
  usbLog(j,"CreateInterfaceIterator attempt %d result 0x%08X\n",pass+1,rc);
  if(!rc&&it){
   Inventory a={0};
   while((child=IOIteratorNext(it))){
    scanInterface(j,&a,child,"device iterator");
    IOObjectRelease(child);
   }
   int valid=IOIteratorIsValid(it);
   IOObjectRelease(it);
   usbLog(j,"Iterator entries=%u valid=%d candidates=%u\n",a.count,valid,j->candidates);
   if(a.match&&valid&&!a.errors&&!a.ambiguous)return a.match;
   if(a.match)IOObjectRelease(a.match);
   if(a.ambiguous)return usbFail(j,"Multiple matching C2 interfaces. Save the report.");
  }
  if(pass<20)usleep(100000);
 }
 return usbFail(j,"No usable interface after USB setup. Save the report.");
}
static U32 prepareDevice(USBJob *j,MeterPort *port,U32 obj){
 Plugin **plugin=NULL;int score=0;
 const void *type=CFUUIDGetConstantUUIDWithBytes(NULL,0x9d,0xc7,0xb7,0x80,0x9e,0xc0,0x11,0xd4,0xa5,0x4f,0,0x0a,0x27,5,0x28,0x61);
 const void *pi=CFUUIDGetConstantUUIDWithBytes(NULL,0xc2,0x44,0xe8,0x58,0x10,0x9c,0x11,0xd4,0x91,0xd4,0,0x50,0xe4,0xc6,0x42,0x6f);
 InterfaceID iid={{0xfe,0x2f,0xd5,0x2f,0x3b,0x5a,0x47,0x3b,0x97,0x7b,0xad,0x99,0,0x1e,0xb3,0xed}};
 int rc=IOCreatePlugInInterfaceForService(obj,type,pi,&plugin,&score);
 usbLog(j,"Device plug-in 0x%08X\n",rc);
 if(rc||!plugin)return usbFail(j,"USB device access unavailable. Save the report.");
 USBDeviceAPI **h=NULL;
 rc=(*plugin)->query(plugin,iid,(void**)&h);
 IODestroyPlugInInterface(plugin);
 usbLog(j,"Device QueryInterface 245 0x%08X\n",rc);
 if(rc||!h)return usbFail(j,"USB device API unavailable. Save the report.");
 USBDeviceAPI *d=*h;
 uint16_t v=0,p=0;
 int rv=d->vendor(h,&v),rp=d->product(h,&p);
 usbLog(j,"Device %04X:%04X results %08X / %08X\n",v,p,rv,rp);
 if(rv||rp||!meterID(v,p)||atomic_load(&usbStop)){
  d->base.release(h);return usbFail(j,"Device verification failed.");
 }
 rc=d->open(h);usbLog(j,"USBDeviceOpen 0x%08X\n",rc);
 if(rc){d->base.release(h);return usbFail(j,"Cannot open C2. Close other USB apps and check USB accessory approval.");}
 port->device=h;
 return configureC2(j,h);
}
static void closeDevice(USBJob *j,MeterPort *port){
 USBDeviceAPI **h=port->device;
 if(h){
  usbLog(j,"USBDeviceClose 0x%08X\n",(*h)->close(h));
  (*h)->base.release(h);port->device=NULL;
 }
}
