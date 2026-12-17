#include "metrics.h"
#include <assert.h>
int main(){
 Session s={0}; C2_Sample a={.amps=2,.volts=5,.watts=10};uint8_t p[199]={0};
 for(int i=0;i<2;i++){
  acceptSample(&s,a,p,3);setPaused(&s,i,4);
  resetSession(&s,1,6);
  assert(!s.count&&!s.wh&&s.paused&&!s.n);
  assert(!acceptSample(&s,a,p,200));resetSession(&s,0,210);assert(s.paused);
  setPaused(&s,0,240);assert(acceptSample(&s,a,p,300));assert(s.wh==0&&s.seconds==0&&s.count==1);
  Base b={0};char row[512];atkRow(row,sizeof row,&b,&s,s.points[0].time);assert(b.previous==0);
  resetSession(&s,0,400);assert(!s.paused);
 }
 puts("Mac reset tests passed");
}
