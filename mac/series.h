#include <stdlib.h>
#include <stdio.h>
#include <math.h>
#include <string.h>
typedef struct {double val[3],wh,ah,t,raw,ohms;int boundary;} Sample;
typedef struct {Sample *v;int n,peak;double step;int regular;} Series;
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
 free(out->v);*out=(Series){v,n,peak,n>1?step:1,n>2&&regular};return 1;
bad:free(v);return 0;
}
static int nearest(Series s,double time){
 int l=0,r=s.n-1;
 while(l<r){int m=(l+r)/2;if(s.v[m].t<time)l=m+1;else r=m;}
 return l&&time-s.v[l-1].t<=s.v[l].t-time?l-1:l;
}
typedef struct {double wh,peak,avg,mah;} Range;
static Range measures(Series s,int l,int r){
 Sample *v=s.v;double peak=-INFINITY,sum=0;int count=0;
 for(int i=l;i<=r;i++){double w=v[i].val[2];if(!isfinite(w))continue;count++;if(w>peak)peak=w;sum+=w;}
 return (Range){v[r].wh-v[l].wh,count?peak:NAN,count?sum/count:NAN,(v[r].ah-v[l].ah)*1000};
}
