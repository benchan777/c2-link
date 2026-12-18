#pragma once
#include <stdint.h>
#include <string.h>
typedef struct {uint8_t buf[512]; int n;unsigned badChecksums;} C2_Frames;
typedef struct {double volts,amps,watts,lines[4];char protocol[11];} C2_Sample;
static uint8_t C2_check(const uint8_t *p,int n){
 uint8_t sum=0; while(n--) sum+=*p++; return (uint8_t)(-sum);
}
static int C2_request(uint8_t *p,int cmd){
 if(cmd!=0&&cmd!=1&&cmd!=4)return 0;
 p[0]=0xaf;p[1]=cmd?10:255;p[2]=cmd?3:255;p[3]=cmd;p[4]=0;p[5]=C2_check(p,5);return 6;
}
static void C2_drop(C2_Frames *q,int count){q->n-=count;memmove(q->buf,q->buf+count,q->n);}
static void C2_feed(C2_Frames *q,uint8_t byte){
 if(q->n==512)C2_drop(q,1);
 q->buf[q->n++]=byte;
}
static int C2_nextFrame(C2_Frames *q,uint8_t *out){
 while(q->n){
  if(q->buf[0]!=0xdf){C2_drop(q,1);continue;}
  if(q->n<5)return 0;
  int n=q->buf[4]+6;
  if(q->n<n)return 0;
  if(C2_check(q->buf,n)){q->badChecksums++;C2_drop(q,1);continue;}
  memcpy(out,q->buf,n);C2_drop(q,n);return 1;
 }
 return 0;
}
static unsigned C2_u24(const uint8_t*p){return p[0]+256u*p[1]+65536u*p[2];}
static int C2_decode(const uint8_t*p,int len,C2_Sample *s){
 if(len!=199)return 0;
 s->volts=C2_u24(p+84)/100000.;s->amps=C2_u24(p+114)/100000.;
 s->watts=s->volts*s->amps;
 for(int i=0;i<4;i++){int j=135+i*20;s->lines[i]=(p[j]+256*p[j+1])/1000.;}
 int i=0;while(i<10&&p[i]>=32&&p[i]<127){s->protocol[i]=p[i];i++;}s->protocol[i]=0;
 return 1;
}
