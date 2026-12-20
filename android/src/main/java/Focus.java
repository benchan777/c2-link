package app.c2link.monitor;
import java.util.*;
import static java.lang.Math.*;

final class Focus {
 static final String[] units={"V","A","W","Wh","mAh","Ω"};
 static final String[] names={"Voltage","Current","Power","Energy","Charge","Resistance"};
 static final String[] modes={"Auto","Fit all","Zero-based"};
 static final int NAV=3;
 static boolean valid(double a,double b){
  return (Double.isNaN(a)||abs(a)<=1e20)&&(Double.isNaN(b)||abs(b)<=1e20)&&
   (Double.isNaN(a)||Double.isNaN(b)||b-a>=max(1e-12,max(abs(a),abs(b))*1e-12));
 }
 static double floorSpan(int k,double mean){return k==0?.5:k==1?max(.2,.2*abs(mean)):k==2?max(2,.2*abs(mean)):0;}
 static void partition(double[] a,int l,int r,int pos){
  while(l<r){
   int i=l,j=r;double pivot=a[(l+r)>>>1];
   while(i<=j){
    while(a[i]<pivot)i++;while(a[j]>pivot)j--;
    if(i<=j){double t=a[i];a[i++]=a[j];a[j--]=t;}
   }
   if(pos<=j)r=j;else if(pos>=i)l=i;else return;
  }
 }
 // Shared Cuktech tick ladder. Fit every channel to the same number of grid rows.
 static final double[] steps={1,1.2,1.5,2,2.5,3,4,5,6,7.5,8,10,12,15,20};
 static class Axis{
  double lo,hi,bottom,top;
  boolean present,active;
  int side(double x){return x<lo?-1:x>hi?1:0;}
  double y(double raw,double display){return raw<lo?1:raw>hi?0:max(0,min(1,(top-display)/(top-bottom)));}
  Axis(Series s,int k,int l,int r,int mode,double[] lim,double[] buf,int div,int mask){
   int n=0;lo=Double.POSITIVE_INFINITY;hi=-lo;double sum=0;
   for(int i=l;i<r;i++){
    double x=s.value(i,k);if(!Double.isFinite(x))continue;
    if(mode==0)buf[n]=x;n++;sum+=x;lo=min(lo,x);hi=max(hi,x);
    if(x!=0)active=true;
   }
   if(n==0){lo=bottom=0;hi=top=1;return;}present=true;
   int m=n/50;
   if(mode==0&&m>0){
    partition(buf,0,n-1,m);partition(buf,m+1,n-1,n-1-m);
    Arrays.sort(buf,0,m+1);Arrays.sort(buf,n-1-m,n);
    double core=buf[n-1-m]-buf[m],a=lo,b=hi;
    if(core>0)for(int i=1;i<=m;i++){
     if(buf[i]-buf[i-1]>1.5*core)a=buf[i];
     if(buf[n-i]-buf[n-i-1]>1.5*core)b=buf[n-i-1];
    }
    if(b>a&&2*(b-a)<hi-lo){lo=a;hi=b;}
   }
   double a=mode==2?min(0,lo):lo,b=mode==2?max(0,hi):hi;
   double w=mode==0||mode==NAV?floorSpan(k,sum/n):0;
   if(b-a<w){double mid=(a+b)*.5;a=max(a>=0?0:-Double.MAX_VALUE,mid-w*.5);b=a+w;}
   boolean positive=a>=0;
   if(b-a<max(1e-18,abs(a)*1e-13)){double p=max(.001,abs(a)*.05);a-=p;b+=p;}
   double span=b-a;
   a-=span*(k==1&&(mask&4)!=0?.15:.05);
   b+=span*(k==4&&(mask&8)!=0?.27:.05);
   if(positive)a=max(0,a);
   double unit=pow(10,floor(log10((b-a)/div)));
   bottom=a;top=b;
   for(double multiple:steps){
    double tick=multiple*unit,base=floor(a/tick)*tick;
    if(base+div*tick<b)continue;
    base-=ceil(floor((base+div*tick-b)/tick)*.5)*tick;
    bottom=positive?max(0,base):base;
    top=bottom+tick*div;
    break;
   }
   if(mode!=0)return;
   double x=lim[2*k],y=lim[2*k+1];if(Double.isNaN(x)&&Double.isNaN(y))return;
   double width=top-bottom;
   if(!Double.isNaN(x))bottom=x;if(!Double.isNaN(y))top=y;
   if(!valid(bottom,top)){
    if(Double.isNaN(x))bottom=top-max(width,abs(top)*.05);
    else top=bottom+max(width,abs(bottom)*.05);
   }
   lo=bottom;hi=top;
  }
 }
 static double smooth(Series s,int i,int k){
  double sum=s.value(i,k);if(k==3||k==4||!Double.isFinite(sum))return sum;
  int n=1;
  for(int dir=-1;dir<=1;dir+=2)for(int j=i+dir;j>=0&&j<s.size&&abs(j-i)<=2;j+=dir){
   if(s.gap(dir<0?j+1:j))break;
   double v=s.value(j,k);if(!Double.isFinite(v))break;sum+=v;n++;
  }
  return sum/n;
 }
 interface Emit {void point(int index,boolean start,int side,double x,double y);}
 static void path(Series s,int k,Axis axis,int l,int r,double left,double span,int pixels,boolean smooth,Emit emit){
  boolean start=true;int[] ids=new int[4];
  for(int i=l;i<r;){
   double val=s.value(i,k);
   if(!Double.isFinite(val)){start=true;i++;continue;}
   if(s.gap(i))start=true;
   int first=i,mi=i,ma=i;double low=val,high=val;
   int bucket=(int)((s.time(i)-left)*pixels/span);
   while(++i<r&&!s.gap(i)&&(int)((s.time(i)-left)*pixels/span)==bucket){
    double x=s.value(i,k);if(!Double.isFinite(x))break;
    if(x<low){low=x;mi=i;}if(x>high){high=x;ma=i;}
   }
   ids[0]=first;ids[1]=min(mi,ma);ids[2]=max(mi,ma);ids[3]=i-1;
   int prev=-1;for(int id:ids){
    if(id==prev)continue;prev=id;double raw=s.value(id,k);
    emit.point(id,start,axis.side(raw),s.size==1?.5:(s.time(id)-left)/span,axis.y(raw,smooth?smooth(s,id,k):raw));start=false;
   }
  }
 }
 static class Frame{
  final int[] below=new int[6],above=new int[6];
  final Axis[] axes=new Axis[6];int clipped;boolean active,present;
  final int l,r,mask;final double left,span;
  Frame(Series s,int mask,double left,double span,int mode,double[] limits,int div){
   this.left=left;this.span=span;this.mask=mask;
   l=s.lower(left);r=s.lower(Math.floor(left+span)+1);
   double[] buf=new double[mode==0?r-l:0];BitSet outside=new BitSet();
   for(int k=0;k<6;k++)if((mask&(1<<k))!=0){
    Axis a=axes[k]=new Axis(s,k,l,r,mode,limits,buf,div,mask);
    active|=a.active;present|=a.present;
    if(mode==0)for(int i=l;i<r;i++){
     int side=a.side(s.value(i,k));
     if(side==0)continue;
     if(side<0)below[k]++;else above[k]++;
     outside.set(i-l);
    }
   }
   clipped=outside.cardinality();
  }
 }
}
