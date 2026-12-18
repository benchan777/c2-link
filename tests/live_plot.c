#include <math.h>
#include <assert.h>
#include <string.h>
#include "live_plot.h"
int main(void){
 assert(plotBreak(0,0,0)==0 && plotBreak(1,0,0)==2);
 assert(plotBreak(1,1,0)==4 && plotBreak(1,1,1)==1);
 for(int i=0;i<100000;i++){
  double values[]={5,i==135?-1:0,i==206?42:1};
  plotAppend(i*.1,i*.1+300,values,i==23,i*.001,i*.02,i==99999?0:-75);
 }
 int plotCount=c2plotCount();
 assert(plotCount<=PLOT_CAP&&plotCount>=9001);
 assert(c2plot(0,0,5)==0);
 int spike=0,negative=0,gap=0;
 for(int i=0;i<plotCount;i++){
  assert(c2plot(i,0,0)-c2plot(i,0,5)<2);
  if(i)assert(c2plot(i,0,5)>c2plot(i-1,0,0));
  spike+=c2plot(i,2,3)==42;
  negative+=c2plot(i,1,2)==-1;
  gap+=c2plot(i,0,4)!=0;
  if(i>=plotCount-9001)assert(c2plot(i,0,0)==c2plot(i,0,5));
 }
 assert(spike==1&&negative==1&&gap==1);
 assert(fabs(c2plot(plotCount-1,0,1)-10299.9)<1e-6);
 assert(c2plot(plotCount-1,3,6)==99999*.001);
 assert(c2plot(plotCount-1,4,6)==99999*.02);
 assert(c2plot(0,3,2)==0 && c2plot(0,3,3)>0);
 assert(isnan(c2plot(plotCount-1,5,6)));
 assert(c2plot(plotCount-2,5,6)==-75);
 unsigned int epoch=c2plotEpoch();
 unsigned long long revision=c2plotRevision();assert(revision==100000);
 assert(c2plotBound(-1,0)==0&&c2plotBound(10001,1)==plotCount);
 for(int i=0;i<plotCount;i++){
  double t=c2plot(i,0,0);
  assert(c2plotBound(t,0)==i&&c2plotBound(t,1)==i+1);
 }
 c2plotHold(1);
 double end=c2plot(plotCount-1,0,0),v[]={5,1,5};
 for(int i=0;i<PLOT_CAP;i++)plotAppend(10001+i,10001+i,v,0,0,0,-70);
 assert(c2plotCount()==plotCount&&c2plot(plotCount-1,0,0)==end);
 assert(revision==c2plotRevision());
 c2plotHold(0);assert(c2plot(c2plotCount()-1,0,0)>end);
 assert(revision!=c2plotRevision());revision=c2plotRevision();
 c2plotHold(1);
 plotReset();assert(c2plotCount()==0&&isnan(c2plot(0,0,0)));
 assert(revision!=c2plotRevision());
 assert(epoch!=c2plotEpoch()&&c2plotBound(0,1)==0);
}
