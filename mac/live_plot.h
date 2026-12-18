// Display-only cache. Keep the newest 9,216 measurements at native resolution
// and coalesce older pairs into envelopes, preserving extrema and breaks.
// 1 is a boundary without missing time (first sample or manual resume).
static inline int plotBreak(int split,int loss,int resumed){
 return !split?0:resumed?1:loss?4:2;
}
typedef struct {
 double first,last,clock,lo[6],hi[6],value[6];
 int gap;
} PlotBucket;
enum { PLOT_CAP=18432, PLOT_HALF=PLOT_CAP/2 };
static PlotBucket plotBuckets[PLOT_CAP];
// A rolling tail feeds a uniformly sampled prefix. Doubling the prefix
// bucket width only when full keeps old events in their original time span.
static int headCount,tailCount,tailStart;
static unsigned long long stride=1,partial;
// Copy only on explicit inspection. The writer continues rolling independently.
static PlotBucket inspected[PLOT_CAP];
static int inspectedCount;
// Only invalidate geometry when the visible display data changes.
static unsigned long long plotRevision;
unsigned long long c2plotRevision(void){return plotRevision;}
static unsigned int plotEpoch;
unsigned int c2plotEpoch(void){return plotEpoch;}
static void plotReset(void){
 inspectedCount=0;plotEpoch++;plotRevision++;
 headCount=tailCount=tailStart=0;
 stride=1;partial=0;
}
static void mergeBucket(PlotBucket *a,PlotBucket b){
 a->gap|=b.gap;a->last=b.last;a->clock=b.clock;
 for(int k=0;k<6;k++){
  a->lo[k]=fmin(a->lo[k],b.lo[k]);
  a->hi[k]=fmax(a->hi[k],b.hi[k]);
  a->value[k]=b.value[k];
 }
}
static void plotAppend(double t,double clock,const double raw[3],int gap,double wh,double mah,int signal){
 if(!inspectedCount)plotRevision++;
 double v[]={raw[0],raw[1],raw[2],wh,mah,signal<0?signal:NAN};
 int next=PLOT_HALF+(tailStart+tailCount)%PLOT_HALF;
 if(tailCount==PLOT_HALF){
  if(!partial&&headCount==PLOT_HALF){
   for(int i=0;i<PLOT_HALF/2;i++){
    plotBuckets[i]=plotBuckets[2*i];
    mergeBucket(&plotBuckets[i],plotBuckets[2*i+1]);
   }
   headCount/=2;stride*=2;
  }
  if(!partial)plotBuckets[headCount++]=plotBuckets[next];
  else mergeBucket(&plotBuckets[headCount-1],plotBuckets[next]);
  partial=(partial+1)%stride;
  tailStart=(tailStart+1)%PLOT_HALF;
 }else tailCount++;
 PlotBucket *bucket=plotBuckets+next;
 bucket->first=bucket->last=t;bucket->clock=clock;bucket->gap=gap;
 for(int k=0;k<6;k++)bucket->lo[k]=bucket->hi[k]=bucket->value[k]=v[k];
}
static PlotBucket *liveBucket(int i){
 return plotBuckets+(i<headCount?i:PLOT_HALF+(tailStart+i-headCount)%PLOT_HALF);
}
void c2plotHold(int hold){
 if(!hold){if(inspectedCount)plotRevision++;inspectedCount=0;return;}
 if(inspectedCount)return;
 inspectedCount=headCount+tailCount;
 for(int i=0;i<inspectedCount;i++)inspected[i]=*liveBucket(i);
}
int c2plotCount(void){return inspectedCount?inspectedCount:headCount+tailCount;}
double c2plot(int i,int k,int field){
 if(i<0||i>=c2plotCount()||k<0||k>5)return NAN;
 PlotBucket *p=inspectedCount?inspected+i:liveBucket(i);
 switch(field){
  case 0:return p->last;
  case 1:return p->clock;
  case 2:return p->lo[k];
  case 3:return p->hi[k];
  case 4:return p->gap;
  case 5:return p->first;
  default:return p->value[k];
 }
}

// Binary search the display cache without changing sampling or recording.
int c2plotBound(double time,int upper){
 int l=0,r=c2plotCount();
 while(l<r){
  int mid=l+(r-l)/2;
  double t=c2plot(mid,0,0);
  if(t<time||(upper&&t==time))l=mid+1;else r=mid;
 }
 return l;
}
