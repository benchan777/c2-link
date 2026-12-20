#include <stdlib.h>
#include <stdio.h>
#include <math.h>
#include <string.h>
typedef struct {double val[3],wh,ah,t,raw,ohms;int boundary;} Sample;
#include <stdatomic.h>
// Published prefixes are immutable. Only one descendant may claim the spare tail.
typedef struct {atomic_int refs,used;int capacity;Sample values[];} SampleBuffer;
typedef struct {Sample *v;int n,peak;double step;int regular;SampleBuffer *buffer;} Series;
static void releaseSeries(Series *s){
 if(!s->buffer)free(s->v);
 else if(atomic_fetch_sub(&s->buffer->refs,1)==1)free(s->buffer);
 *s=(Series){0};
}
static int parseCSV(FILE *fp,const char *text,Series *out){
 char line[1024];int cap=0,n=0,header=0;
 Sample *v=NULL;double step=INFINITY,high=-INFINITY;int peak=0,regular=1;
 for(;;){
  if(fp){if(!fgets(line,sizeof line,fp))break;}
  else{if(!*text)break;size_t l=strcspn(text,"\n");if(l>=sizeof line-1)goto bad;
   memcpy(line,text,l);line[l]=0;text+=l+(text[l]!=0);}
  line[strcspn(line,"\r\n")]=0;if(!*line)continue;
  if(!header){
   char *h=line;if(!strncmp(h,"\xef\xbb\xbf",3))h+=3;
   if(strcmp(h,"Voltage(V),Current(A),Power(W),Resistance(R),Energy(Wh),Capacity(Ah),Time(ms)"))goto bad;
   header=1;continue;
  }
  double a[7];char *p=line;
  for(int i=0;i<7;i++){char *end;if(i<6&&*p==','){a[i]=NAN;p++;continue;}a[i]=strtod(p,&end);
   if(end==p||!isfinite(a[i])||fabs(a[i])>1e14||*end!=(i==6?0:','))goto bad;
   p=end+1;}
  if(a[6]<0||(n&&a[6]<v[n-1].raw)||n>=3000000)goto bad;
  if(n==cap){cap=cap?2*cap:1024;Sample *tmp=realloc(v,cap*sizeof(*v));if(!tmp)goto bad;v=tmp;}
  double t=n?fmax(a[6],v[n-1].t+1):a[6];
  if(n>1&&t-v[n-1].t!=step)regular=0;
  if(n)step=fmin(step,t-v[n-1].t);
  if(a[2]>high){peak=n;high=a[2];}
  v[n++]=(Sample){{a[0],a[1],a[2]},a[4],a[5],t,a[6],a[3]};
 }
 if(!n||(fp&&ferror(fp)))goto bad;
 releaseSeries(out);*out=(Series){v,n,peak,n>1?step:1,n>2&&regular,NULL};return 1;
bad:free(v);return 0;
}
static int nearest(Series s,double time){
 int l=0,r=s.n-1;
 while(l<r){int m=(l+r)/2;if(s.v[m].t<time)l=m+1;else r=m;}
 return l&&time-s.v[l-1].t<=s.v[l].t-time?l-1:l;
}
typedef struct {double wh,peak,avg,mah,trough;} Range;
static Range measures(Series s,int l,int r){
 Sample *v=s.v;double peak=-INFINITY,trough=INFINITY,sum=0;int count=0;
 for(int i=l;i<=r;i++){double w=v[i].val[2];if(!isfinite(w))continue;count++;if(w>peak)peak=w;if(w<trough)trough=w;sum+=w;}
 return (Range){v[r].wh-v[l].wh,count?peak:NAN,count?sum/count:NAN,(v[r].ah-v[l].ah)*1000,count?trough:NAN};
}

// Parse only the accepted suffix. Keep the old contiguous storage valid for in-flight renders.
static int appendSeries(const Series *old,const char *csv,Series *out){
 Series tail={0};
 if(!old || !old->n || !parseCSV(NULL,csv,&tail))return 0;
 int n=old->n;
 if(tail.n>3000000-n || tail.v[0].raw<old->v[n-1].raw){free(tail.v);return 0;}
 int required=n+tail.n,expected=n;
 SampleBuffer *buf=old->buffer;
 if(buf && required<=buf->capacity && atomic_compare_exchange_strong(&buf->used,&expected,required)){
  atomic_fetch_add(&buf->refs,1);
 }else{
  int capacity=required+required/2;
  if(capacity<1024)capacity=1024;
  if(capacity>3000000)capacity=3000000;
  buf=malloc(sizeof(*buf)+capacity*sizeof(Sample));
  if(!buf){free(tail.v);return 0;}
  atomic_init(&buf->refs,1);atomic_init(&buf->used,required);buf->capacity=capacity;
  memcpy(buf->values,old->v,n*sizeof(Sample));
 }
 Sample *v=buf->values;
 *out=*old;out->v=v;out->buffer=buf;
 if(n==1)out->step=INFINITY;
 int regular=n<3 || old->regular;
 for(int i=0;i<tail.n;i++,n++){
  v[n]=tail.v[i];v[n].t=fmax(v[n].raw,v[n-1].t+1);
  double delta=v[n].t-v[n-1].t;
  if(n>1&&delta!=out->step)regular=0;
  out->step=fmin(out->step,delta);
  if(v[n].val[2]>v[out->peak].val[2])out->peak=n;
 }
 out->n=n;out->regular=n>2&&regular;free(tail.v);return 1;
}
