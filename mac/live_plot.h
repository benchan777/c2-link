// Display-only cache. Keep the newest 9,216 measurements at native resolution
// and coalesce older pairs into envelopes, preserving extrema and breaks.
typedef struct {
 double first,last,clock,lo[3],hi[3],value[3];
 int gap;
} PlotBucket;
enum { PLOT_CAP=18432, PLOT_HALF=PLOT_CAP/2 };
static PlotBucket plotBuckets[PLOT_CAP];
static int plotCount;
static void plotAppend(double t,double clock,const double v[3],int gap){
 if(plotCount==PLOT_CAP){
  for(int i=0;i<PLOT_HALF/2;i++){
   PlotBucket a=plotBuckets[2*i],b=plotBuckets[2*i+1];
   b.first=a.first;b.gap|=a.gap;
   for(int k=0;k<3;k++){b.lo[k]=fmin(a.lo[k],b.lo[k]);b.hi[k]=fmax(a.hi[k],b.hi[k]);}
   plotBuckets[i]=b;
  }
  memmove(plotBuckets+PLOT_HALF/2,plotBuckets+PLOT_HALF,PLOT_HALF*sizeof(PlotBucket));
  plotCount=PLOT_HALF+PLOT_HALF/2;
 }
 PlotBucket *bucket=plotBuckets+plotCount++;
 bucket->first=bucket->last=t;bucket->clock=clock;bucket->gap=gap;
 for(int k=0;k<3;k++)bucket->lo[k]=bucket->hi[k]=bucket->value[k]=v[k];
}
int c2plotCount(void){return plotCount;}
double c2plot(int i,int k,int field){
 if(i<0||i>=plotCount||k<0||k>2)return NAN;
 PlotBucket *p=plotBuckets+i;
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
