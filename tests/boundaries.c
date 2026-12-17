#include <assert.h>
#include "metrics.h"
#include "activity.h"
#include "boundaries.h"
static Session live;
static Activity gate;
static ActivityBase base;
static Policy config={.1,3000,120000,5000,5000,1};
static int rows,fail;
static Reading origin,tail;
static int store(const Reading *r){
 if(!r)return !fail;
 if(!rows++)origin=*r;
 tail=*r;return 1;
}
static void step(int sec,double watt){
 uint8_t payload[199]={0};
 double t=sec+1;
 addReading(&live,(C2_Sample){5,watt/5,watt},payload,t);
 Reading r={t*1000,5,watt/5,watt,live.wh+base.wh,live.mah+base.mah,live.points[live.n-1].split};
 assert(activityInput(&gate,config,r,r.split));
 int edge=gate.seal;
 int first=(gate.head+gate.ready)%PendingLimit,count=gate.count-gate.ready;
 if(edge==2){first=(gate.head+gate.count-1)%PendingLimit;count=1;}
 if(activityFlush(&gate,store)&&edge)rebuildLive(&live,&base,&gate,first,count,t,payload);
}
int main(){
 for(int i=0;i<=130;i++)step(i,i<=10?10:.09);
 assert(rows==16&&gate.remaining==1&&fabs(live.wh-115.755/3600)<1e-12&&fabs(tail.wh-origin.wh-105.405/3600)<1e-12);
 step(131,.09);assert(!gate.active&&live.count==1&&live.n==1&&live.wh==0&&live.mah==0&&live.current.watts==.09);
 rows=0;
 for(int i=132;i<=145;i++)step(i,i>=142?10:.09);
 assert(gate.active&&rows==9&&live.count==9&&live.points[0].time==138);
 assert(fabs(live.wh-(tail.wh-origin.wh))<1e-12&&fabs(live.mah-(tail.mah-origin.mah))<1e-12);
 config.timeout=1000;step(146,0);fail=1;step(147,0);
 assert(gate.failed&&live.count==11&&live.wh>0);
 puts("Mac live/committed, automatic rollover, pre-roll and failed final save passed");
}
