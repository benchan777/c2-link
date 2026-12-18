#include "metrics.h"
#include <assert.h>
int main(void){
 Poll poll={.period=.3,.due=2};
 assert(pollNow(&poll,2,.3));
 assert(!pollNow(&poll,2.31,.3));
 assert(pollNow(&poll,2.76,.3));
 poll.pending=0;
 assert(!pollNow(&poll,2.8,.3));
 assert(pollNow(&poll,3.06,.3));
 Session s={0};uint8_t p[199]={0};
 for(int i=0;i<=6;i++)addReading(&s,(C2_Sample){i,2,2*i},p,i);
 addReading(&s,(C2_Sample){6.5,2,13},p,6.5);
 assert(recentMetric(&s,2)==8 && recentMetric(&s,0)==4);
 assert(recentMetric(&s,1)==2 && fabs(recentMetric(&s,3)-1.1)<1e-8);
 double wh=s.wh,mah=s.mah;
 linkInterrupted(&s);linkInterrupted(&s);s.active=0;
 addReading(&s,s.current,p,7);
 assert(s.losses==1 && s.linkSeconds==0.5 && isnan(recentMetric(&s,2)));
 assert(isnan(recentMetric(&s,3)));
 addReading(&s,s.current,p,9);
 assert(s.gaps==2 && s.excluded==2.5 && s.wh==wh && s.mah==mah);
 setPaused(&s,1,9);setPaused(&s,0,109);
 acceptSample(&s,s.current,p,110);
 assert(s.gaps==2 && s.excluded==2.5 && s.wh==wh);
 acceptSample(&s,s.current,p,111.5);
 assert(s.seconds==8 && recentMetric(&s,2)==13);
 assert(fabs(recentMetric(&s,3)-1.0/1.5)<1e-8);
 resetSession(&s,1,112);
 assert(s.paused&&!s.gaps&&!s.losses&&!s.excluded);
}
