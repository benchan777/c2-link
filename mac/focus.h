// Tail partition adapted from the supplied Cuktech GraphCore.h.
static int kmCompare(const void *a,const void *b) {
    double x=*(const double *)a,y=*(const double *)b;
    return (x>y)-(x<y);
}
// Only the two tails of the distribution are used to detect isolated
// readings. Partition in place so zooming six traces need not sort all rows.
static void kmPartition(double *v,int n,int k){
    int a=0,b=n-1;
    for(int pass=0;a<b;pass++){
        if(b-a<32 || pass>=28){
            qsort(v+a,b-a+1,sizeof(*v),kmCompare);return;
        }
        double x=v[a],y=v[(a+b)/2],z=v[b];
        double pivot=fmax(fmin(x,y),fmin(fmax(x,y),z));
        int i=a,j=b;
        while(i<=j){
            while(v[i]<pivot)++i;
            while(v[j]>pivot)--j;
            if(i<=j){double t=v[i];v[i++]=v[j];v[j--]=t;}
        }
        if(k<=j)b=j;
        else if(k>=i)a=i;
        else break;
    }
}
static void kmSortTails(double *v,int n,int limit){
    if(n<256){qsort(v,n,sizeof(*v),kmCompare);return;}
    kmPartition(v,n,limit);
    kmPartition(v+limit+1,n-limit-1,n-2*limit-2);
    qsort(v,limit+1,sizeof(*v),kmCompare);
    qsort(v+n-limit-1,limit+1,sizeof(*v),kmCompare);
}
enum {AUTO_RANGE,FIT_RANGE,ZERO_RANGE,NAV_RANGE};
typedef struct {double low,high,lo,hi;int present,active;} Band;
static double value(Series s,int i,int k){
 const Sample *a=s.v+i;return k<3?a->val[k]:k==3?a->wh:k==4?a->ah*1000:a->ohms;
}
static int splitBefore(Series s,int i){return !s.regular&&i>0&&s.v[i].raw-s.v[i-1].raw>1500;}
static double filtered(Series s,int i,int k){
 double sum=value(s,i,k);if(k==3||k==4||!isfinite(sum))return sum;
 int n=1;
 for(int d=-1;d<=1;d+=2)for(int j=i+d;j>=0&&j<s.n&&abs(j-i)<=2;j+=d){
  if(splitBefore(s,d<0?j+1:j))break;
  double a=value(s,j,k);if(!isfinite(a))break;sum+=a;n++;
 }
 return sum/n;
}
static int validBounds(double a,double b){
 return (isnan(a)||fabs(a)<=1e20)&&(isnan(b)||fabs(b)<=1e20)&&
  (isnan(a)||isnan(b)||b-a>=fmax(1e-12,fmax(fabs(a),fabs(b))*1e-12));
}
static Band boundsFor(Series s,int k,int l,int r,int mode,double minY,double maxY,double *scratch,int div){
 int n=0,ordered=1,active=0;double sum=0,lo=INFINITY,hi=-INFINITY;
 for(int i=l;i<r;i++){
  double v=value(s,i,k);if(!isfinite(v))continue;
  if(v!=0)active=1;if(scratch){if(n&&v<scratch[n-1])ordered=0;scratch[n]=v;}
  sum+=v;n++;lo=fmin(lo,v);hi=fmax(hi,v);
 }
 if(!n)return (Band){0,1,0,1,0,0};
 int m=n/50;
 if(mode==AUTO_RANGE&&m&&scratch){
  if(!ordered)kmSortTails(scratch,n,m);
  double core=scratch[n-1-m]-scratch[m],a=lo,b=hi;
  if(core>0)for(int i=1;i<=m;i++){
   if(scratch[i]-scratch[i-1]>1.5*core)a=scratch[i];
   if(scratch[n-i]-scratch[n-i-1]>1.5*core)b=scratch[n-i-1];
  }
  if(b>a&&2*(b-a)<hi-lo){lo=a;hi=b;}
 }
 double a=lo,b=hi;
 if(mode==ZERO_RANGE){a=fmin(0,a);b=fmax(0,b);}
 if(mode==AUTO_RANGE||mode==NAV_RANGE){
  double w=k==0?.5:k==1?fmax(.2,.2*fabs(sum/n)):k==2?fmax(2,.2*fabs(sum/n)):0;
  if(b-a<w){a=fmax(a>=0?0:-INFINITY,(a+b-w)*.5);b=a+w;}
 }
 if(a==b){double pad=fmax(.001,fabs(a)*.05);a-=pad;b+=pad;}
 double step=pow(10,floor(log10((b-a)/div))),pad=(b-a)*.05;
 a=floor((a-pad)/step)*step;b=ceil((b+pad)/step)*step;
 if(lo>=0)a=fmax(0,a);
 if(mode==AUTO_RANGE&&(isfinite(minY)||isfinite(maxY))){
  double w=b-a;
  if(isfinite(minY))a=minY;if(isfinite(maxY))b=maxY;
  if(!validBounds(a,b)){if(isnan(minY))a=b-fmax(w,fabs(b)*.05);else b=a+fmax(w,fabs(a)*.05);}
  lo=a;hi=b;
 }
 return (Band){a,b,lo,hi,1,active};
}
static int side(Band b,double raw){return raw<b.lo?-1:raw>b.hi?1:0;}
static double project(Band b,double raw,double display){
 return raw<b.lo?1:raw>b.hi?0:fmax(0,fmin(1,(b.high-display)/(b.high-b.low)));
}
static int lowerIndex(Series s,double t,int after){
 int a=0,b=s.n;while(a<b){int m=(a+b)/2;if(s.v[m].t<t||(after&&s.v[m].t==t))a=m+1;else b=m;}return a;
}
typedef void (*PlotEmit)(void *,int,int,int,double,double);
static void emitPath(Series s,int k,Band band,int l,int r,double left,double len,int pixels,int smooth,PlotEmit emit,void *ctx){
 int first=1;
 for(int i=l;i<r;){
  double v=value(s,i,k);if(!isfinite(v)){first=1;i++;continue;}
  if(splitBefore(s,i))first=1;
  int begin=i,mi=i,ma=i,col=(int)((s.v[i].t-left)*pixels/len);
  while(++i<r&&!splitBefore(s,i)&&(int)((s.v[i].t-left)*pixels/len)==col){
   double x=value(s,i,k);if(!isfinite(x))break;
   if(x<value(s,mi,k))mi=i;if(x>value(s,ma,k))ma=i;
  }
  int ids[]={begin,mi<ma?mi:ma,mi<ma?ma:mi,i-1};
  for(int j=0;j<4;j++){
   int idn=ids[j];if(j&&ids[j-1]==idn)continue;double raw=value(s,idn,k);
   emit(ctx,idn,first,side(band,raw),s.n==1?.5:(s.v[idn].t-left)/len,project(band,raw,smooth?filtered(s,idn,k):raw));first=0;
  }
 }
}
