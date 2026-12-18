#include <assert.h>
#include "metrics.h"
#include "activity.h"
static Activity g;
static Session live;
static unsigned char payload[199];
static Reading first,last;
static int rows,fail;
static FILE *csv;
static Policy p={.1,3000,120000,5000,5000,1};
static int collect(const Reading *r){
 if(fail){fail=0;return 0;}
 if(!r)return 1;
 if(!rows)first=*r;
 if(csv){
  char buf[512];int n=activityRow(buf,sizeof buf,r,first,rows,atkHeader);
  assert(n>0&&n<512);fputs(buf,csv);
 }
 last=*r;rows++;return 1;
}
static void feed(int ms,double w,int cut){
 if(cut)live.active=0;
 addReading(&live,(C2_Sample){5,w/5,w},payload,ms/1000.);
 Reading r={ms,5,w/5,w,live.wh,live.mah};
 if(activityInput(&g,p,r,live.points[live.n-1].split))activityFlush(&g,collect);
}
static void end(void){assert(activityEnd(&g,p,collect));rows=0;memset(&live,0,sizeof live);}
int main(void){
 csv=fopen("activity.csv","wb");assert(csv);
 for(int i=0;i<=231;i++){
  feed((i+1)*1000,(i>=50&&i<=65)||(i>=100&&i<=110)?10:0,0);
  if(i==52)assert(!rows);
  if(i==53)assert(rows==9);
  if(i==230)assert(g.remaining==1);
 }
 fclose(csv);csv=NULL;
 assert(!g.active&&rows==71&&last.ms-first.ms==70000);
 assert(fabs(last.wh-first.wh-.075)<1e-10&&fabs(last.mah-first.mah-15)<1e-10);
 rows=0;
 for(int i=232;i<=254;i++)feed((i+1)*1000,i>=251?10:0,0);
 assert(g.active&&rows==9&&first.ms==247000);end();
 feed(1000,.1,0);assert(!g.candidate);feed(2000,10,0);feed(3000,10,1);
 feed(4000,10,0);feed(5000,10,0);assert(!g.active);feed(6000,10,0);assert(g.active);end();
 p.discard=0;for(int i=1;i<=13;i++)feed(i*1000,0,0);assert(rows==7);
 assert(activityEnd(&g,p,collect)&&rows==13);end();
 p.discard=1;p.confirm=0;p.timeout=1000;
 fail=1;feed(1000,-10,0);assert(g.failed&&rows==0);
 assert(activityFlush(&g,collect)&&rows==1);
 assert(!activityInput(&g,p,(Reading){1000},0));
 feed(2500,-10,0);feed(4001,-10,0);feed(5001,-10,1);
 assert(fabs(last.mah-first.mah+3/3.6)<1e-9&&fabs(last.wh-first.wh+15/3600.)<1e-9);
 feed(6001,0,0);feed(7001,10,0);assert(g.active);
 feed(8001,0,0);fail=1;feed(9001,0,0);assert(g.failed&&!g.active&&last.ms==8001);end();
 p.after=0;p.timeout=3600000;
 feed(100,10,0);for(int i=2;i<=36001;i++)feed(i*100,0,0);
 assert(rows==1);feed(3600200,10,0);assert(rows==36002);end();
 // Pre-roll starts inside a session which has already delivered charge.
 p=(Policy){.1,3000,120000,5000,5000,1};
 int rates[]={1000,500,300,200,100};
 for(int i=0;i<5;i++){
  int dt=rates[i];
  for(int t=100;t<=15100;t+=dt)feed(t,t<9100?.05:10,0);
  assert(g.active&&first.ms>=4100&&first.ms<4100+dt);
  assert(first.mah>0&&first.wh>0);
  double seconds=(last.ms-first.ms)/1000.;
  double high=(last.ms-9100+dt/2.)/1000.;
  double ws=10*high+.05*(seconds-high);
  assert(fabs(last.wh-first.wh-ws/3600)<1e-9);
  assert(fabs(last.mah-first.mah-ws/18)<1e-9);
  end();
 }
 // A disconnected low report restarts idle and releases the preceding held rows.
 p=(Policy){.1,0,3000,0,0,1};
 feed(1000,10,0);feed(2000,0,0);assert(rows==1);
 feed(9000,0,1);assert(rows==3&&g.remaining==3);
 feed(10000,0,0);assert(rows==3);end();
 // Manual ownership cancels an unconfirmed burst.
 p.confirm=3000;feed(1000,10,0);assert(g.candidate&&!rows);
 assert(activityEnd(&g,p,collect)&&!rows&&!g.candidate);
 end();p=(Policy){-1,0,120000,600000,0,1};
 for(int i=1;i<=150;i++)feed(i*1000,i==80?-5:0,0);
 assert(g.active&&rows==150&&!g.remaining);end();
 feed(151000,0,0);assert(g.active&&rows==1);end();
 puts("Mac activity replay passed");
}
