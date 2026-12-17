// Registry inventory. No plug-in is created and no USB pipe is opened here.
#pragma once
#ifndef __APPLE__
extern void *IORegistryEntryCreateCFProperty(U32,const void*,void*,U32);
extern int IORegistryEntryGetRegistryEntryID(U32,uint64_t*);
extern int IORegistryEntryGetParentEntry(U32,const char*,U32*);
extern int IORegistryEntryGetChildIterator(U32,const char*,U32*);
extern int IOObjectConformsTo(U32,const char*);
extern int IOIteratorIsValid(U32);
extern unsigned long CFDataGetTypeID(void);
extern long CFDataGetLength(void*);
extern const U8 *CFDataGetBytePtr(void*);
#endif

#ifdef __OBJC__
#define USBKEY(s) @s
#else
#define USBKEY(s) s
#endif
enum { USB_SCAN_ONLY=-2, USB_LIST=-1, MAX_NODES=512 };
typedef struct {int value; const char *kind;} Property;
static Property usbProperty(U32 obj,const void *key,int bits){
 const void *v=IORegistryEntryCreateCFProperty(obj,key,NULL,0);
 if(!v)return (Property){-1,"missing"};
 Property p={-1,"unsupported"};
 if(CFGetTypeID(v)==CFNumberGetTypeID()){
  int n=0;
  if(!CFNumberGetValue(v,3,&n))p.kind="conversion-failed";
  else if(n>=0&&n<(1<<bits))p=(Property){n,"number"};
  else if(n<0&&n>=-(1<<(bits-1)))p=(Property){n+(1<<bits),"signed"};
  else p.kind="out-of-range";
 }else if(CFGetTypeID(v)==CFDataGetTypeID()){
  long n=CFDataGetLength(v);
  const U8 *b=CFDataGetBytePtr(v);
  if(b&&n==bits/8)p=(Property){bits==8?b[0]:(int)u16le(b),"data-le"};
  else p.kind="wrong-size";
 }
 CFRelease(v);return p;
}
typedef struct {uint64_t key; int vendor,product;} SeenDevice;
typedef struct {SeenDevice items[MAX_NODES];unsigned count;int valid;} Snapshot;
static Snapshot previousUSB; // Serialized on the USB worker, never written to disk.
typedef struct {
 Snapshot current;
 uint64_t seen[MAX_NODES];unsigned count;
 U32 match,device;int ambiguous,errors,matchedIDs;
} Inventory;
static int meterID(int vendor,int product){
 return (vendor==0x2e88&&product==0xc2c2)||(vendor==0x2e3c&&product==0x5780);
}
static uint64_t nodeKey(USBJob *j,U32 object){
 uint64_t id=0;int rc=IORegistryEntryGetRegistryEntryID(object,&id);
 if(rc)usbLog(j,"Registry ID lookup failed 0x%08X\n",rc);
 return id;
}
static int usbSeen(const Snapshot *s,SeenDevice dev){
 if(!dev.key)return 0;
 for(unsigned i=0;i<s->count;i++)if(s->items[i].key==dev.key)return 1;
 return 0;
}
static int usbDeviceNode(U32 obj){
 return IOObjectConformsTo(obj,"IOUSBHostDevice")||IOObjectConformsTo(obj,"IOUSBDevice");
}
static int usbInterfaceNode(U32 obj){
 return IOObjectConformsTo(obj,"IOUSBHostInterface")||IOObjectConformsTo(obj,"IOUSBInterface");
}
static void usbIDs(USBJob *j,Property v,Property p){
 usbLog(j,"VID=%04X(%s) PID=%04X(%s)",v.value&65535,v.kind,p.value&65535,p.kind);
}
static void scanInterface(USBJob *j,Inventory *a,U32 obj,const char *source){
 uint64_t key=nodeKey(j,obj);
 if(key)for(unsigned k=0;k<a->count;k++)if(a->seen[k]==key)return;
 if(a->count>=MAX_NODES){a->errors++;return;}
 a->seen[a->count++]=key;
 Property v=usbProperty(obj,USBKEY("idVendor"),16),p=usbProperty(obj,USBKEY("idProduct"),16);
 Property num=usbProperty(obj,USBKEY("bInterfaceNumber"),8);
 Property alt=usbProperty(obj,USBKEY("bAlternateSetting"),8);
 Property cls=usbProperty(obj,USBKEY("bInterfaceClass"),8);
 Property eps=usbProperty(obj,USBKEY("bNumEndpoints"),8);
 usbLog(j,"  I%u %s ",++j->interfaces,source);usbIDs(j,v,p);
 usbLog(j," interface=%d(%s) alt=%d class=%d endpoints=%d",num.value,num.kind,alt.value,cls.value,eps.value);
 U32 parent=0;int rc=IORegistryEntryGetParentEntry(obj,"IOService",&parent);
 int conflict=0;
 if(!rc&&parent){
  if(usbDeviceNode(parent)){
   Property pv=usbProperty(parent,USBKEY("idVendor"),16),pp=usbProperty(parent,USBKEY("idProduct"),16);
   usbLog(j," parent ");usbIDs(j,pv,pp);
   if(pv.value>=0&&pp.value>=0){
    conflict=(v.value>=0&&v.value!=pv.value)||(p.value>=0&&p.value!=pp.value);
    v=pv;p=pp;
   }
  }else usbLog(j," parent not a USB device");
  IOObjectRelease(parent);
 }else usbLog(j," parent query=0x%08X",rc);
 if(conflict){usbLog(j," -> skipped, IDs disagree\n");return;}
 if(v.value<0||p.value<0){usbLog(j," -> skipped, missing USB IDs\n");return;}
 if(!meterID(v.value,p.value)){usbLog(j," -> skipped, different IDs\n");return;}
 a->matchedIDs++;
 if(num.value>0||alt.value>0){usbLog(j," -> skipped, need interface 0 alt 0\n");return;}
 usbLog(j," -> candidate, %s\n",num.value<0?"verify missing interface number via plug-in":"verify descriptors before opening");
 j->candidates++;
 if(j->selected==USB_SCAN_ONLY)return;
 if(a->match){a->ambiguous=1;return;}
 if(IOObjectRetain(obj)){a->errors++;usbLog(j,"  Failed to retain interface\n");return;}
 a->match=obj;
}
static void scanDevice(USBJob *j,Inventory *a,U32 obj){
 uint64_t key=nodeKey(j,obj);
 Property v=usbProperty(obj,USBKEY("idVendor"),16),p=usbProperty(obj,USBKEY("idProduct"),16);
 SeenDevice d={key,v.value,p.value};
 if(usbSeen(&a->current,d))return;
 if(a->current.count>=MAX_NODES){a->errors++;return;}
 a->current.items[a->current.count++]=d;
 int added=previousUSB.valid&&key&&!usbSeen(&previousUSB,d);
 if(added)j->added++;
 int known=meterID(v.value,p.value);
 usbLog(j,"  D%u %s",++j->devices,added?"ADDED ":"");usbIDs(j,v,p);
 usbLog(j," class=%d configurations=%d -> %s\n",usbProperty(obj,USBKEY("bDeviceClass"),8).value,
        usbProperty(obj,USBKEY("bNumConfigurations"),8).value,known?"recognized C2 ID":v.value<0||p.value<0?"incomplete IDs":"different IDs");
 if(!known)return;
 a->matchedIDs++;
 if(j->selected!=USB_SCAN_ONLY){
  if(a->device)a->ambiguous=1;
  else if(IOObjectRetain(obj))a->errors++;
  else a->device=obj;
 }
 U32 it=0,child;int rc=IORegistryEntryGetChildIterator(obj,"IOService",&it);
 if(rc||!it){usbLog(j,"  Child search failed 0x%08X\n",rc);return;}
 unsigned n=0;
 while((child=IOIteratorNext(it))){
  if(usbInterfaceNode(child)){n++;scanInterface(j,a,child,"device child");}
  IOObjectRelease(child);
 }
 usbLog(j,"  %u USB interface children\n",n);
 if(!IOIteratorIsValid(it)){a->errors++;usbLog(j,"  Child iterator changed during scan\n");}
 IOObjectRelease(it);
}
static U32 scanUSB(USBJob *j,U32 *fallback){
 Inventory a={0};
 const char *classes[]={"IOUSBHostDevice","IOUSBDevice","IOUSBHostInterface","IOUSBInterface"};
 usbLog(j,"Expected 2E88:C2C2 or 2E3C:5780, interface 0, alt 0, bulk OUT 01 / IN 82\n");
 usbLog(j,"Missing numeric fields show -1 or FFFF(missing). Duplicate registry entries omitted.\n");
 for(int i=0;i<4;i++){
  if(atomic_load(&usbStop))break;
  U32 it=0,object;void *dict=IOServiceMatching(classes[i]);
  int rc=dict?IOServiceGetMatchingServices(0,dict,&it):-1;
  usbLog(j,"Search %s result 0x%08X\n",classes[i],rc);
  if(rc||!it){a.errors++;continue;}
  unsigned returned=0;
  while((object=IOIteratorNext(it))){
   returned++;
   if(i<2)scanDevice(j,&a,object);else scanInterface(j,&a,object,classes[i]);
   IOObjectRelease(object);
  }
  if(!IOIteratorIsValid(it)){a.errors++;usbLog(j,"  Iterator changed during scan\n");}
  IOObjectRelease(it);
  usbLog(j,"  Returned %u entries\n",returned);
 }
 if(!atomic_load(&usbStop)&&!a.errors){
  j->compared=previousUSB.valid;
  for(unsigned i=0;i<previousUSB.count;i++){
   SeenDevice d=previousUSB.items[i];
   if(d.key&&!usbSeen(&a.current,d)){
    usbLog(j,"REMOVED %04X:%04X\n",d.vendor&65535,d.product&65535);j->removed++;
   }
  }
  a.current.valid=1;previousUSB=a.current;
 }
 usbLog(j,"Summary: %u devices, %u interfaces, %u candidates, %d scan errors\n",j->devices,j->interfaces,j->candidates,a.errors);
 if(j->compared)usbLog(j,"Since previous scan: %u added, %u removed\n",j->added,j->removed);
 if(atomic_load(&usbStop))usbFail(j,"Cancelled.");
 else if(a.errors)usbFail(j,"USB inventory incomplete. Retry and save the report.");
 else if(a.ambiguous)usbFail(j,"Multiple matching interfaces. Connect only one C2 Pro.");
 else if(j->selected==USB_SCAN_ONLY)usbLog(j,"Inventory only. No device opened or command sent.\n");
 else if(!a.match&&fallback&&a.device){
  *fallback=a.device;a.device=0;
  usbLog(j,"No interface match. Trying the C2 device service.\n");
 }
 else if(!a.match)usbFail(j,a.matchedIDs?"C2 ID found, but no usable USB interface. Save the report.":
   !j->devices&&!j->interfaces?"No USB devices visible to C2 Link. Save the report.":"No matching C2 USB ID. Save the report to inspect the scan.");
 if(a.device)IOObjectRelease(a.device);
 if(j->error&&a.match){IOObjectRelease(a.match);a.match=0;}
 return a.match;
}
