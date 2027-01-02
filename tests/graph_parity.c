#include <assert.h>
#include "Bridge.h"
#include "series.h"
#include "focus.h"
static Series series;
#include "Snapshot.h"

typedef struct { int count,starts,edges; double first,last; } Check;
static void sample(void *context,int channel,int code,double x,double y){
    Check *c=context;
    assert(channel>=0 && channel<6);
    assert(x>=0 && x<=1 && y>=0 && y<=1);
    if(!c->count)c->first=x;
    c->last=x;
    c->count++;
    c->starts+=code>=9;
    c->edges+=code!=10 && code!=0;
}
// Expected tick endpoints from the single-meter handoff. C2 stores Ah and displays mAh.
static const double expected[4][6][4]={
 {
  {11.99, 12.01, 11.7, 12.3},
  {1.68, 1.72, 1.5, 1.95},
  {19.9, 20.1, 17.6, 22.4},
  {0, 3, 0, 3.6},
  {0, 240, 0, 360},
  {7.1, 7.1, 6.6, 7.5},
 },
 {
  {11.99, 12.01, 11.988, 12.012},
  {1.68, 1.72, 1.67, 1.73},
  {19.9, 60, 10, 70},
  {0, 3, 0, 3.6},
  {0, 240, 0, 360},
  {7.1, 7.1, 6.6, 7.5},
 },
 {
  {11.99, 12.01, 0, 15},
  {1.68, 1.72, 0, 2.4},
  {19.9, 60, 0, 90},
  {0, 3, 0, 4.5},
  {0, 240, 0, 450},
  {7.1, 7.1, 0, 9},
 },
 {
  {11.99, 12.01, 11.7, 12.3},
  {1.68, 1.72, 1.5, 1.95},
  {19.9, 60, 10, 70},
  {0, 3, 0, 3.6},
  {0, 240, 0, 360},
  {7.1, 7.1, 6.6, 7.5},
 },
};
int main(void){
    const char *header="Voltage(V),Current(A),Power(W),Resistance(R),Energy(Wh),Capacity(Ah),Time(ms)\n";
    char fixture[512]; Series first={0},next={0},invalid={0};
    snprintf(fixture,sizeof fixture,"%s10,1,10,10,0,0,0\n10,1,10,10,0.002778,0.000278,1000\n10,1,10,10,0.005556,0.000556,2000\n",header);
    assert(parseCSV(NULL,fixture,&first));
    snprintf(fixture,sizeof fixture,"%s10,1,10,10,0.008333,0.000833,3000\n",header);
    assert(appendSeries(&first,fixture,&next));
    assert(first.n==3 && next.n==4 && nearest(next,1000)==1);
    assert(next.v[1].val[2]==10 && next.v[3].raw==3000 && next.v[3].wh==0.008333);
    snprintf(fixture,sizeof fixture,"%s0,0,0,,0,0,0\n",header);
    assert(!appendSeries(&next,fixture,&invalid));
    free(first.v);releaseSeries(&next);

 FILE *fp=fopen("parity.csv","r");Series android={0};
 assert(fp && parseCSV(fp,NULL,&android));fclose(fp);
 assert(android.n==601 && isnan(value(android,0,5)));
 for(int i=0;i<android.n;i++){
  assert(filtered(android,i,3)==value(android,i,3));
  assert(filtered(android,i,4)==value(android,i,4));
 }
 for(int div=6;div<=8;div+=2){
  C2Axis axis[6]={0};Check output={0};double pins[12];
  for(int i=0;i<12;i++)pins[i]=NAN;
  c2render(&android,15,0,pins,1,0,600000,800,div,axis,sample,&output);
  double targets[]={24,div==6?3.6:4,div==6?72:80,1.2};
  for(int k=0;k<4;k++)assert(fabs(axis[k].max-targets[k])<1e-8);
 }
 free(android.v);
 Sample v[601]={0};
 Series file={v,601,140,1000,0,NULL};
 for(int i=0;i<601;i++){
  double t=i*1000+(i>=300?10000:0);
  v[i]=(Sample){{12+(i%3-1)*.01,1.7+(i%5-2)*.01,i==140?60:20+(i%5-2)*.05},i*.005,i*.0004,t,t,i==200?NAN:7.1};
 }
 assert(c2nearest(&file,304500)==299);
 Sample active[4]={0};
 Series probe={active,4,0,1000,1,NULL};
 active[0].val[2]=NAN;active[1].val[2]=0.05;active[2].val[2]=-0.1;
 assert(c2firstActive(&probe,0.1)==2 && c2firstActive(&probe,1)==-1);
 assert(c2filtered(&file,300,2)==filtered(file,300,2));
 assert(c2filtered(&file,300,3)==c2at(&file,300,3));
 assert(!c2splitBefore(&file,299) && c2splitBefore(&file,300));
 assert(fabs(filtered(file,300,2)-19.95)<1e-9);
 assert(isnan(filtered(file,200,5)));
 assert(c2at(&file,250,4)==100);
 Sample copy[601];memcpy(copy,v,sizeof v);
 double limits[12];for(int i=0;i<12;i++)limits[i]=NAN;
 // Independent energy origin, plateau, endpoints, gap and invalid axes.
 {
  assert(!c2energyReady(&probe));
  for(int i=0;i<4;i++){active[i].t=active[i].raw=i*1000;active[i].wh=10+(i==3?4:i>0);}
  assert(c2energyReady(&probe));
  assert(c2energyIndex(&probe,0)==0 && c2energyIndex(&probe,1)==3);
  assert(c2energyIndex(&probe,.25)==1 && c2energyIndex(&probe,.8)==3);
  assert(c2energyIndex(&probe,NAN)==-1 && c2energyIndex(&probe,1.01)==-1);
  active[3].boundary=1;
  assert(c2energyIndex(&probe,.8)==-1);
  C2Axis axes[6]={0}; Check out={0};
  c2render(&probe,8,4,limits,0,0,1,800,6,axes,sample,&out);
  assert(out.first==0 && out.last==1 && out.starts==2);
  out=(Check){0};
  c2render(&probe,8,4,limits,1,.125,.25,800,6,axes,sample,&out);
  assert(out.first==.5 && out.last==.5 && out.count==2);
  active[2].wh=10;assert(!c2energyReady(&probe));
  active[2].wh=NAN;assert(!c2energyReady(&probe));
 }
 // A shorter CSV starts at the same origin and stops midway through the
 // comparison. The projection must preserve both ends and the outage.
 {
  C2Axis axes[6]={0};Check out={0};
  c2render(&file,4,1,limits,0,0,1220000,800,6,axes,sample,&out);
  assert(out.first==0 && out.last==.5 && out.starts==2);
  Series shifted={v+10,101,0,1000,1,NULL};
  out=(Check){0};
  c2render(&shifted,4,1,limits,0,10000,200000,800,6,axes,sample,&out);
  assert(out.first==0 && out.last==.5 && out.starts==1);
 }
 for(int mode=0;mode<4;mode++)for(int mask=1;mask<=63;mask++){
  C2Axis axes[6]={0};Check out={0};
  int clipped=c2render(&file,mask,mode,limits,mode==0,0,610000,800,6,axes,sample,&out);
  assert(clipped==(mode==0&&(mask&4)!=0));
  for(int k=0;k<6;k++){
   assert(axes[k].present==((mask>>k)&1));
   if(mask!=63)continue;
   double actual[]={axes[k].low,axes[k].high,axes[k].min,axes[k].max};
   for(int j=0;j<4;j++)assert(fabs(actual[j]-expected[mode][k][j])<1e-8);
  }
 }
 assert(!memcmp(v,copy,sizeof v));
 limits[1]=11;limits[3]=1;
 C2Axis axes[6]={0};Check out={0};
 assert(c2render(&file,3,0,limits,0,0,610000,800,6,axes,sample,&out)==601);
 assert(axes[0].above==601&&axes[1].above==601);
 assert(c2totals(&file,0,600).wh==3);
 puts("24 golden scales, 63 masks in four modes, raw data and unique clipped counts passed");
}
