#include <assert.h>
#include "Bridge.h"
#include "series.h"
#include "focus.h"
static Series series;
#include "Snapshot.h"

typedef struct { int count,starts,edges; } Check;
static void sample(void *context,int channel,int code,double x,double y){
    Check *c=context;
    assert(channel>=0 && channel<6);
    assert(x>=0 && x<=1 && y>=0 && y<=1);
    c->count++;
    c->starts+=code>=9;
    c->edges+=code!=10 && code!=0;
}
int main(void){
    FILE *f=tmpfile();
    assert(f);
    fprintf(f,"Voltage(V),Current(A),Power(W),Resistance(R),Energy(Wh),Capacity(Ah),Time(ms)\n");
    for(int i=0;i<=600;i++){
        fprintf(f,"%d,1,5,5,%.6f,%.6f,%d\n",i==200?40:i%2+5,5*i/3600.,i/3600.,i*1000+(i>=300?3000:0));
    }
    rewind(f);
    assert(parseCSV(f,NULL,&series));
    fclose(f);
    void *file=c2snapshot();
    assert(file && !series.v && !c2snapshot());
    assert(c2count(file)==601 && c2nearest(file,303000)==300 && c2step(file)==1000);
    C2Totals span=c2totals(file,0,300);
    assert(span.wh==0.416667 && span.avg==5 && span.peak==5);
    assert(c2at(file,300,3)==span.wh && fabs(100*span.wh/c2at(file,600,3)-50)<.0001);
    double limits[12];
    for(int i=0;i<12;i++)limits[i]=NAN;
    C2Axis axes[6]={0};
    Check check={0};
    assert(c2render(file,1,0,limits,1,0,603000,120,4,axes,sample,&check)==1);
    assert(check.starts==2 && check.edges==1 && check.count<=4*122);
    assert(c2at(file,200,0)==40 && axes[0].max<40);
    limits[0]=4;
    check=(Check){0};
    c2render(file,63,0,limits,0,100000,2000,100,4,axes,sample,&check);
    assert(check.count==18 && axes[0].min==4);
    check=(Check){0};
    c2render(file,63,3,limits,0,0,603000,120,4,axes,sample,&check);
    assert(check.starts==12 && !check.edges && axes[0].max>=40);
    c2free(file);
    puts("Graph snapshot, split traces, isolated spike, one-sided limit and full overview passed");
}
