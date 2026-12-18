#include "metrics.h"
#include "usb_records.h"
#include <assert.h>
static USBJob job;
static atomic_int cancelled;
static void reset(int selected){
 free(job.csv);memset(&job,0,sizeof(job));job.expected=-1;job.selected=selected;
}
static unsigned mk(uint8_t *b,int cmd,const uint8_t *p,int n){
 b[0]=238;b[1]=cmd;b[2]=n;memcpy(b+3,p,n);b[n+3]=C2_check(b,n+3);b[n+4]=255;return n+5;
}
static void feed(int cmd,uint8_t *p,int n,int chunk){
 for(int i=0;i<n;i+=chunk)assert(usbFeed(&job,cmd,p+i,n-i>chunk?chunk:n-i));
}
int main(void){
 uint8_t request[63],packet[1024],version[30]={0};
 uint8_t info[21]={2,0,208,7,0,0,4,0,0,0,3,0};
 uint8_t six[6]={136,19,0,208,7,0},four[4]={136,19,208,7};
 for(int i=0;i<256;i++)if(i!=1&&i!=8)assert(!usbRequest(request,i,NULL));
 assert(usbRequest(request,1,NULL)&&!memcmp(request,(uint8_t[]){238,1,2,0,0,15,255},7));
 assert(usbRequest(request,8,NULL)&&!memcmp(request,(uint8_t[]){238,8,2,0,5,3,255},7));
 for(int id=0;id<=1;id++)for(int chunk=1;chunk<70;chunk++){
  reset(id);
  memset(version,0,30);version[4+id]=10;version[5+id]=3;
  int n=mk(packet,1,version,29+id);feed(1,packet,n,chunk);assert(usbComplete(&job,1));
  info[1]=info[20]=1;n=mk(packet,8,info,21);
  memset(packet+n,0,10);n+=10;
  info[1]=info[20]=0;n+=mk(packet+n,8,info,21);
  feed(8,packet,n,chunk);assert(usbComplete(&job,8)&&job.found==2);
  assert(usbRequest(request,9,&job.slots[id]));
  assert(!memcmp(request,(uint8_t[]){238,9,4,0,id,3,0,2-id,255},9));
  for(int x=9;x<63;x++)assert(request[x]==0);
  n=0;for(int x=0;x<3;x++)n+=mk(packet+n,9,id?four:six,id?4:6);
  memcpy(job.wanted,job.slots[id].meta,21);
  feed(9,packet,n-2,chunk);
  assert(job.received>0 && !usbComplete(&job,9));
  usbRestartRead(&job);
  assert(!job.received && !job.used && !job.verified && !usbComplete(&job,8));
  assert(usbAccept(&job,1,version,29+id));
  info[1]=info[20]=1;assert(usbAccept(&job,8,info,21));
  info[1]=info[20]=0;assert(usbAccept(&job,8,info,21));
  assert(usbComplete(&job,8) && !memcmp(job.wanted,job.slots[id].meta,21));
  feed(9,packet,n,chunk);
  assert(usbComplete(&job,9)&&usbCSV(&job,&cancelled));
  assert(strstr(job.csv,"5,2,10,2.5,0.011111,0.002222,4000\r\n"));
  if(chunk==1){
   FILE *out=fopen(id?"usb1.csv":"usb0.csv","wb");assert(out);
   assert(fwrite(job.csv,1,job.csvLength,out)==job.csvLength);fclose(out);
  }
  assert(!usbFeed(&job,9,packet,n));
 }
 reset(0);int n=mk(packet,8,info,21);packet[5]++;assert(!usbFeed(&job,8,packet,n));
 reset(0);info[0]=1;assert(usbInfo(&job,info));assert(usbComplete(&job,8));
 assert(usbAccept(&job,9,six,6));assert(!usbCSV(&job,&cancelled));
 reset(0);info[0]=0;assert(usbInfo(&job,info)&&usbComplete(&job,8)&&!job.found);
 reset(0);info[0]=1;info[1]=3;assert(!usbInfo(&job,info));
 reset(0);assert(!usbAccept(&job,1,(uint8_t[29]){0},29));
 reset(0);version[27]=1;assert(!usbAccept(&job,1,version,30));
 reset(0);info[1]=0;info[10]=info[11]=255;assert(usbInfo(&job,info));
 for(int i=0;i<65535;i++)assert(usbAccept(&job,9,six,6));
 cancelled=1;assert(!usbCSV(&job,&cancelled));free(job.csv);job.csv=NULL;cancelled=0;
 assert(usbCSV(&job,&cancelled));assert(strstr(job.csv,",131068000\r\n"));
 reset(0);puts("USB tests passed, including maximum sample count.");
}
