#include "metrics.h"
#include <assert.h>
int main(){
 Session s={0};RecordingTotals rec={0};Base history={0};FILE *f=fopen("paused.csv","wb");assert(f);fputs(atkHeader,f);
 uint8_t raw[199]={0};C2_Sample a={.volts=5,.amps=2,.watts=10};
 double times[]={0,.5,.7,1.25,1.75,2,4,12.25,12.75,17.75,18.25};
 long long expected[]={0,500,-1,1000,1500,-1,-1,2000,2500,7500,8000};
 for(int i=0;i<11;i++){
  if(i==2)setPaused(&s,1,.6);
  if(i==3)setPaused(&s,0,.85);
  if(i==5)setPaused(&s,1,1.9);
  if(i==7)setPaused(&s,0,11.9);
  Session before=s;
  if(acceptSample(&s,a,raw,times[i])){
   double sample=s.points[s.n-1].time;char buf[512];
   assert(atkRow(buf,sizeof buf,&history,&s,sample)>0);
   assert(writeReading(f,&rec,&s,sample));
   assert(history.previous==expected[i]&&rec.base.previous==expected[i]);
   assert(s.points[s.n-1].split==(i==0||i==3||i==7||i==9));
  }else assert(expected[i]==-1&&memcmp(&s,&before,sizeof s)==0);
 }
 assert(s.count==8&&rec.rows==8&&rec.active==2&&rec.base.previous==8000);
 assert(fabs(rec.wh-20./3600)<1e-10);
 assert(confirmedQuit(1001)&&!confirmedQuit(1000)&&!confirmedQuit(-1000));
 fclose(f);puts("Passed: repeated manual pauses, graph and CSV alignment, real outage retained.");
}
