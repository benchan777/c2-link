#pragma once
#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include <math.h>
// Serialized by the meter callback. Pending rows remain owned until the sink
// acknowledges them. Snapshot the measured integrals, never re-integrate CSV.
typedef struct { double threshold; int confirm,timeout,before,after,discard; } Policy;
typedef struct { int64_t ms; double v,a,w,wh,mah;int split,loss,resumed,rssi; } Reading;
enum { PendingLimit=40000 }; // 1 h at the maximum supported 10 SPS + headroom
typedef struct {
 Reading rows[PendingLimit];
 int head,count,ready,seal,active,remaining,failed;
 int64_t previous,candidate,idle,power;
} Activity;
static int64_t ageOfFirst(Activity *g,int64_t t){return t-g->rows[g->head].ms;}
static void shiftRow(Activity *g){g->head=(g->head+1)%PendingLimit;g->count--;}
static int activityInput(Activity *g,Policy p,Reading r,int interrupted){
 int64_t t=r.ms;
 if(g->failed||!isfinite(r.w)||!isfinite(r.a)||!isfinite(r.v)||t<=g->previous)return 0;
 if(g->count==PendingLimit){g->failed=2;return 0;}
 int gap=interrupted||!g->previous||t-g->previous>2000;
 g->previous=t;
 g->rows[(g->head+g->count++)%PendingLimit]=r;
 int high=fabs(r.w)>p.threshold;
 if(!g->active){
  if(gap||!high)g->candidate=0;
  if(high&&!g->candidate)g->candidate=t;
  int64_t start=g->candidate?g->candidate:t;
  while(g->count&&ageOfFirst(g,start)>p.before){
   if(p.discard)shiftRow(g);
   else {g->ready++;break;}
  }
  if(g->ready)while(g->ready<g->count&&start-g->rows[(g->head+g->ready)%PendingLimit].ms>p.before)g->ready++;
  if(g->candidate&&t-start>=p.confirm){
   g->active=1;g->candidate=0;g->power=t;
   g->seal=1; // finish standby after expired rows, before the start batch
  }
 }else if(high){
  g->idle=g->remaining=0;g->power=t;g->ready=g->count;
 }else{
  if(gap||!g->idle)g->idle=t;
  int64_t left=p.timeout-(t-g->idle);
  if(left<=0){
   g->active=g->idle=g->remaining=0;g->seal=2;
   while(g->count>1&&(!p.discard||ageOfFirst(g,t)>p.before))shiftRow(g);
  }else{
   g->remaining=(int)((left+999)/1000);
   if(gap||t-g->power<=p.after)g->ready=g->count;
  }
 }
 return 1;
}
typedef int (*ActivitySink)(const Reading *); // NULL is a file boundary
static int activityFlush(Activity *g,ActivitySink sink){
 for(;;){
  while(g->ready){
   if(!sink(&g->rows[g->head])){g->failed=1;return 0;}
   shiftRow(g);g->ready--;
  }
  if(!g->seal)break;
  if(!sink(NULL)){g->failed=1;return 0;}
  if(g->seal==1)g->ready=g->count;
  g->seal=0;
 }
 g->failed=0;return 1;
}
static int activityEnd(Activity *g,Policy p,ActivitySink sink){
 if(!activityFlush(g,sink))return 0;
 if(!g->active&&!p.discard)g->ready=g->count;
 g->seal=2;
 if(!activityFlush(g,sink))return 0;
 memset(g,0,sizeof *g);return 1;
}
static int activityRow(char *bytes,size_t capacity,const Reading *r,Reading origin,int committed,const char *atkHeader){
 double resistance=r->a?(float)r->v/(float)r->a:0;
 int n=snprintf(bytes,capacity,"%s%.6g,%.6g,%.6g,%.6g,%.6f,%.6f,%lld\r\n",
   committed?"":atkHeader,r->v,r->a,r->w,resistance*(1+1e-14),r->wh-origin.wh,
   (r->mah-origin.mah)/1000,(long long)(r->ms-origin.ms));
 return n;
}
