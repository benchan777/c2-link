#include "protocol.h"
#include <stdio.h>
#include <math.h>
#include <time.h>
typedef struct {double time,v[3];int split,loss,resumed;} Point;
typedef struct {
 double low[3],high[3],mean[3],seconds,mah,wh;
 unsigned long long count;
 int active,n,paused,pendingLoss,resumed;
 unsigned long long gaps,losses;
 double excluded,linkSeconds;
 double pauseStart,pausedSeconds;
 Point points[800];
 C2_Sample current;
 char field[6][11];
} Session;
static void unpack(Session *s,const uint8_t *p){
 const int offsets[]={0,10,18,26,34,44,54};
 for(int k=0;k<6;k++){
  char *a=s->field[k]; int n=0;
  for(int j=offsets[k];j<offsets[k+1]&&p[j];j++){
   unsigned x=p[j]; if(x<32||x>126||(!n&&x==32))continue;
   a[n++]=(char)x;
  }
  while(n&&a[n-1]==' ')n--;
  a[n]=0;
  if(!strcmp(a,"---NA---")||!strcmp(a,"NA")||!strcmp(a,"Protocols")||!strcmp(a,"Protocol")||!strcmp(a,"--")||!strcmp(a,"-"))a[0]=0;
 }
}
static void addReading(Session *s,C2_Sample a,const uint8_t *p,double t){
 Point cur={t,{a.volts,a.amps,a.watts},1};
 if(s->active&&s->n){
  Point prev=s->points[s->n-1];double dt=t-prev.time;
  if(dt>0&&dt<=1.5){
   s->mah+=(prev.v[1]+a.amps)*dt/7.2;
   s->wh+=(prev.v[2]+a.watts)*dt/7200.;
   s->seconds+=dt;cur.split=0;
  }
 }
 cur.loss=s->pendingLoss;cur.resumed=s->resumed;
 if(s->n&&cur.split){
  double dt=t-s->points[s->n-1].time;
  if(dt>0&&!cur.resumed){
   s->excluded+=dt;s->gaps++;
   if(cur.loss)s->linkSeconds+=dt;
  }
 }
 s->pendingLoss=s->resumed=0;
 for(int i=0;i<3;i++){
  double x=cur.v[i];
  if(!s->count||x<s->low[i])s->low[i]=x;
  if(!s->count||x>s->high[i])s->high[i]=x;
  s->mean[i]+=(x-s->mean[i])/(double)(s->count+1);
 }
 s->count++;s->active=1;s->current=a;
 if(s->n==800){memmove(s->points,s->points+1,799*sizeof(Point));s->n--;}
 s->points[s->n++]=cur;unpack(s,p);
}
static const char atkHeader[]="Voltage(V),Current(A),Power(W),Resistance(R),Energy(Wh),Capacity(Ah),Time(ms)\r\n";
typedef struct {int started;double wh,mah;long long origin,previous;} Base;
static int atkRow(char *row,size_t cap,Base *base,const Session *s,double time){
 long long ms=(long long)(1000*time+0.5);
 if(!base->started)*base=(Base){1,s->wh,s->mah,ms,-1};
 ms-=base->origin;
 if(ms<=base->previous)ms=base->previous+1;
 base->previous=ms;
 C2_Sample a=s->current;
 double ohms=a.amps>0?(float)a.volts/(float)a.amps:0;
 ohms+=ohms*1e-14; /* Qt rounds a decimal halfway case upward. */
 return snprintf(row,cap,"%.6g,%.6g,%.6g,%.6g,%.6f,%.6f,%lld\r\n",a.volts,a.amps,a.watts,ohms,s->wh-base->wh,(s->mah-base->mah)/1000.,ms);
}
typedef struct {double sent,due,period;int pending;} Poll;
static double intervalFor(long i){
 const double intervals[]={1.0,.5,.3,.2,.1};
 return intervals[(i>=0&&i<5)?i:2];
}
static int pollNow(Poll *p,double t,double period){
 if(period!=p->period){p->period=period;p->due=p->sent+period;}
 if(t+0.001<p->due||(p->pending&&t-p->sent<0.75))return 0;
 p->sent=t;p->pending=1;p->due+=period;
 if(p->due<t+period*0.5)p->due=t+period;
 return 1;
}

typedef struct {
 Base base;
 double activeStart,active,mah,wh;
 unsigned long long rows;
} RecordingTotals;
static int writeReading(FILE *fp,RecordingTotals *rec,const Session *s,double t){
 Base b=rec->base;
 char buf[512];
 int n=atkRow(buf,sizeof buf,&b,s,t);
 if(n<=0||n>=(int)sizeof buf||fputs(buf,fp)<0||fflush(fp))return 0;
 if(!rec->rows)rec->activeStart=s->seconds;
 rec->active=s->seconds-rec->activeStart;
 rec->mah=s->mah-b.mah;rec->wh=s->wh-b.wh;
 rec->base=b;rec->rows++;
 return 1;
}

static void setPaused(Session *s,int value,double wall){
 if(s->paused==value)return;
 if(value)s->pauseStart=wall;
 else{
  if(wall>s->pauseStart)s->pausedSeconds+=wall-s->pauseStart;
  s->active=0;s->resumed=1;
 }
 s->paused=value;
}
static void resetSession(Session *s,int manual,double wall){
 int hold=manual||(s->paused&&!s->count);
 memset(s,0,sizeof *s);
 if(hold)setPaused(s,1,wall);
}
static int acceptSample(Session *s,C2_Sample a,const uint8_t *p,double t){
 if(s->paused)return 0;
 addReading(s,a,p,t-s->pausedSeconds);
 return 1;
}
static int confirmedQuit(long reply){return reply==1001;}

// Count one interruption per signal-loss episode, even across repeated retries.
static void linkInterrupted(Session *s){
 if(s->n&&!s->paused&&!s->pendingLoss){s->pendingLoss=1;s->losses++;}
}
// Integrate only the contiguous tail. Clip the oldest segment at five seconds.
static double recentMetric(const Session *s,int k){
 if(s->n<2||!s->active||s->paused)return NAN;
 double area=0,duration=0;
 double start=s->points[s->n-1].time-5;
 for(int i=s->n-1;i>0;i--){
  const Point *b=&s->points[i],*a=b-1;
  if(b->split||b->time<=start)break;
  double dt=b->time-a->time,used=fmin(dt,b->time-start);
  if(dt<=0)break;
  if(k<3)area+=used*(b->v[k]+(a->v[k]-b->v[k])*used/(2*dt));
  else area+=used/dt;
  duration+=used;
 }
 return duration>0?area/duration:NAN;
}
