#pragma once
#include <stdint.h>
#include <stdio.h>
#include <math.h>
#include <string.h>
#include <stdlib.h>
#include <stdarg.h>
#include <stdatomic.h>

typedef struct {
 uint8_t meta[21];
 unsigned n,ms,seconds,width;
 float mah,mwh;
} MeterSlot;
typedef struct {
 MeterSlot slots[2];
 int expected,found,verified,selected;
 uint8_t frame[256],samples[65535*6],wanted[21];
 unsigned used,received,frames,other;
 char report[131072];
 unsigned reportLen,devices,interfaces,candidates,added,removed,requests;
 int compared;
 const char *error;
 char *csv;
 size_t csvLength;
} USBJob;
static void usbLog(USBJob *j,const char *pattern,...){
 size_t len=j->reportLen;
 if(len>=sizeof(j->report)-1)return;
 va_list ap;va_start(ap,pattern);
 int written=vsnprintf(j->report+len,sizeof(j->report)-len,pattern,ap);
 va_end(ap);
 if(written>0)j->reportLen+=(size_t)written>=sizeof(j->report)-len?sizeof(j->report)-len-1:(unsigned)written;
}
static int usbFail(USBJob *j,const char *s){j->error=s;return 0;}
// Preserve the requested identity and diagnostics, never concatenate two reads.
static void usbRestartRead(USBJob *j){
 memset(j->slots,0,sizeof(j->slots));
 j->expected=-1;j->found=j->verified=0;
 j->received=j->used=0;j->error=NULL;
}
static unsigned u16le(const uint8_t *b){return b[0]+256u*b[1];}
static unsigned u32le(const uint8_t *b){return u16le(b)+65536u*u16le(b+2);}
static int usbRequest(uint8_t p[63],int cmd,const MeterSlot *slot){
 if((cmd!=1&&cmd!=8&&cmd!=9)||((cmd==9)!=(slot!=NULL)))return 0;
 memset(p,0,63);p[0]=0xee;p[1]=cmd;p[2]=cmd==9?4:2;
 if(cmd==8)p[4]=5;
 if(cmd==9){
  if(!slot->n||slot->meta[1]>1)return 0;
  p[4]=slot->meta[1];p[5]=slot->n;p[6]=slot->n>>8;
 }
 int k=p[2]+3;
 for(int i=0;i<k;i++)p[k]-=p[i];
 p[k+1]=255;
 return 1;
}
static int usbInfo(USBJob *j,const uint8_t *p){
 if(p[0]>2||(j->expected>=0&&p[0]!=j->expected))return usbFail(j,"Conflicting recording count. Check again.");
 j->expected=p[0];
 if(!p[0])return 1;
 if(p[1]>1||p[20]>1)return usbFail(j,"Unknown recording format. Save the report.");
 MeterSlot *s=&j->slots[p[1]];
 if(s->n){
  if(memcmp(s->meta,p,21))return usbFail(j,"Slot changed. Check again.");
  return 1;
 }
 memcpy(s->meta,p,21);s->width=p[20]?4:6;s->ms=u32le(p+2);
 s->seconds=u32le(p+6);s->n=u16le(p+10);
 memcpy(&s->mah,p+12,4);memcpy(&s->mwh,p+16,4);
 if(!s->ms||s->ms>86400000||!s->n||!isfinite(s->mah)||!isfinite(s->mwh)||s->mah<0||s->mwh<0)
  return usbFail(j,"Invalid slot details. Save the report.");
 usbLog(j,"Slot %d, %u samples, %u ms, type %d\n",p[1]+1,s->n,s->ms,p[20]);
 if(++j->found>j->expected)return usbFail(j,"Inconsistent slot list. Retry.");
 return 1;
}
static int usbAccept(USBJob *j,int cmd,const uint8_t *p,unsigned n){
 j->frames++;
 if(cmd==1){
  if(n!=29&&n!=30)return usbFail(j,"Unknown USB version reply.");
  unsigned model=u16le(p+4+(n-29));usbLog(j,"Model %u, version bytes %u\n",model,n);
  if(model!=778&&model!=2)return usbFail(j,"Device did not identify as a C2.");
  if(p[26+(n-29)]==1)return usbFail(j,"Exit firmware update mode first.");
  j->verified=1;return 1;
 }
 if(cmd==8){
  if(n!=21&&n!=42)return usbFail(j,"Unexpected slot list length.");
  return usbInfo(j,p)&&(n==21||usbInfo(j,p+21));
 }
 if(cmd!=9||j->selected<0||j->selected>1)return usbFail(j,"Invalid transfer.");
 MeterSlot *s=&j->slots[j->selected];
 if(!n||j->received+n>s->n*s->width)return usbFail(j,"Unexpected sample count. No file saved.");
 memcpy(j->samples+j->received,p,n);j->received+=n;
 return 1;
}
static int usbFeed(USBJob *j,int cmd,const uint8_t *bytes,unsigned size){
 for(unsigned i=0;i<size;i++){
  if(!j->used&&bytes[i]!=0xee)continue;
  j->frame[j->used++]=bytes[i];
  if(j->used<3)continue;
  unsigned n=j->frame[2];
  if(n>251)return usbFail(j,"Invalid USB frame length.");
  if(j->used<n+4)continue;
  uint8_t sum=0;for(unsigned k=0;k<j->used;k++)sum+=j->frame[k];
  if(sum)return usbFail(j,"Checksum failed. Please retry.");
  if(j->frame[1]!=cmd)j->other++;
  else if(!usbAccept(j,cmd,j->frame+3,n))return 0;
  j->used=0;
 }
 return 1;
}
static int usbComplete(USBJob *j,int cmd){
 if(cmd==1)return j->verified;
 if(cmd==8)return j->found==j->expected;
 MeterSlot *s=&j->slots[j->selected];return j->received==s->n*s->width;
}
static double rawChannel(const uint8_t *p,unsigned w){
 return (w==6?u16le(p)+65536u*(p[2]&127):(u16le(p)&32767))/1000.;
}
static int usbCSV(USBJob *j,atomic_int *cancel){
 MeterSlot *s=&j->slots[j->selected];
 if(!s->n||!usbComplete(j,9))return usbFail(j,"Incomplete recording.");
 size_t cap=128u*s->n+sizeof(atkHeader);
 j->csv=malloc(cap);
 if(!j->csv)return usbFail(j,"Not enough memory for CSV.");
 memcpy(j->csv,atkHeader,sizeof(atkHeader)-1);
 size_t used=sizeof(atkHeader)-1;
 double oldA=0,oldW=0,wh=0,ah=0;
 for(unsigned row=0;row<s->n;row++){
  if(atomic_load(cancel))return usbFail(j,"Cancelled.");
  const uint8_t *p=j->samples+row*s->width;
  double v=rawChannel(p,s->width),a=rawChannel(p+s->width/2,s->width),w=v*a;
  if(v>65||a>25)return usbFail(j,"Unexpected sample scale. No file saved.");
  if(row){wh+=(oldW+w)*s->ms/7200000.;ah+=(oldA+a)*s->ms/7200000.;}
  double r=a?(float)v/(float)a:0;
  int amount=snprintf(j->csv+used,cap-used,"%.6g,%.6g,%.6g,%.6g,%.6f,%.6f,%llu\r\n",
                       v,a,w,r,wh,ah,(unsigned long long)row*s->ms);
  if(amount<1||(size_t)amount>=cap-used)return usbFail(j,"CSV conversion failed.");
  used+=amount;oldA=a;oldW=w;
 }
 j->csvLength=used;usbLog(j,"CSV: %u rows, %.6f Wh, %.6f Ah\n",s->n,wh,ah);return 1;
}
