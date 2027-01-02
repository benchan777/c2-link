// Immutable ownership passes to a Swift graph. Background projections retain
// their own snapshot even if another file opens during a zoom.
void *c2snapshot(void){
 if(!series.n)return NULL;
 Series *s=malloc(sizeof(Series));if(!s)return NULL;
 *s=series;series=(Series){0};return s;
}
void c2free(void *p){Series *s=p;releaseSeries(s);free(s);}
int c2count(void *p){return ((Series*)p)->n;}
int c2peak(void *p){return ((Series*)p)->peak;}
double c2step(void *p){return ((Series*)p)->step;}
double c2at(void *p,int index,int k){
 Series s=*(Series*)p;
 return k==6?s.v[index].t:k==7?s.v[index].raw:value(s,index,k);
}
int c2nearest(void *p,double t){return nearest(*(Series*)p,t);}
int c2splitBefore(void *p,int i){return splitBefore(*(Series*)p,i);}
double c2filtered(void *p,int i,int k){return filtered(*(Series*)p,i,k);}
int c2firstActive(void *p,double threshold){
 Series *s=p;
 for(int i=0;i<s->n;i++){double w=s->v[i].val[2];if(isfinite(w)&&fabs(w)>=threshold)return i;}
 return -1;
}
C2Totals c2totals(void *p,int l,int r){
 Range m=measures(*(Series*)p,l,r);
 return (C2Totals){m.wh,m.peak,m.avg,m.mah,m.trough};
}
typedef struct {C2Emit out;void *ctx;int k;} Destination;
static void emitToSwift(void *ptr,int i,int start,int edge,double x,double y){
 Destination *d=ptr;d->out(d->ctx,d->k,start?10+edge:edge,x,y);
}
int c2energyReady(void *p){
 Series s=*(Series*)p;
 if(s.n<2||!(s.v[s.n-1].wh>s.v[0].wh))return 0;
 for(int i=0;i<s.n;i++)
  if(!isfinite(s.v[i].wh)||(i && s.v[i].wh<s.v[i-1].wh))return 0;
 return 1;
}
// Validated immutable series only. Resolve plateaus at their first sample,
// except for the final endpoint. Never read through a recorded interruption.
int c2energyIndex(void *p,double f){
 Series s=*(Series*)p;
 if(!(f>=0 && f<=1))return -1;
 if(f==1)return s.n-1;
 int r=energyBound(s,f,0);
 if(r>=s.n)return -1;
 double high=plotCoordinate(s,r,1);
 if(!r||high==f)return r;
 if(splitBefore(s,r))return -1;
 return f-plotCoordinate(s,r-1,1)<=high-f ? r-1:r;
}
int c2render(void *p,int bits,int mode,const double *pins,int smooth,double left,double span,int width,int div,C2Axis *axes,C2Emit callback,void *ctx){
 Series s=*(Series*)p;
 int energy=mode==4;
 if(energy)mode=FIT_RANGE;
 int l=energy?energyBound(s,left,0):lowerIndex(s,left,0);
 int r=energy?energyBound(s,left+span,1):lowerIndex(s,left+span,1),count=0;
 double *scratch=mode==AUTO_RANGE?malloc(sizeof(double)*(r-l)):NULL;
 unsigned char *seen=mode==AUTO_RANGE?calloc(r-l,1):NULL;
 for(int k=0;k<6;k++)if(bits&(1<<k)){
  Band b=boundsFor(s,k,l,r,mode,pins[k*2],pins[k*2+1],scratch,div,bits);
  axes[k]=(C2Axis){b.low,b.high,b.lo,b.hi,b.present,b.active,0,0};
  if(mode==AUTO_RANGE)for(int i=l;i<r;i++){
   int edge=side(b,value(s,i,k));if(!edge)continue;
   if(edge<0)axes[k].below++;else axes[k].above++;
   if(seen&&!seen[i-l]){seen[i-l]=1;count++;}
  }
  Destination d={callback,ctx,k};
  emitPath(s,energy,k,b,l,r,left,span,width,smooth,mode==AUTO_RANGE&&(isfinite(pins[k*2])||isfinite(pins[k*2+1])),emitToSwift,&d);
 }
 free(seen);free(scratch);return count;
}

void *kmSeries(const char *csv){
 Series *s=calloc(1,sizeof(Series));
 if(!s || !parseCSV(NULL,csv,s)){free(s);return NULL;}
 s->regular=1;
 return s;
}

#ifdef __OBJC__
// Hand each window its own immutable CSV and metadata, including merged boundaries.
void *c2graphData(void){return [graphBytes retain];}
void *c2librarySnapshot(const char *path,void **bytes,void **meter){
 ParseTask task={0};
 task.path=[NSString stringWithUTF8String:path];
 atomic_init(&task.ready,0);
 readSnapshot(&task);
 Series *s=task.result.n?malloc(sizeof(Series)):NULL;
 if(!s){free(task.result.v);[task.bytes release];[task.meter release];return NULL;}
 *s=task.result;*bytes=task.bytes;*meter=task.meter;return s;
}
void c2rememberExport(const char *path,const char *meter){
 NSString *p=[NSString stringWithUTF8String:path];remember(p);
 if(meter&&*meter)storeMeter(p,[NSString stringWithUTF8String:meter]);
}
void *c2appendSnapshot(void *ptr,const char *rows){
 Series *s=malloc(sizeof(Series));
 if(!s)return NULL;
 if(!appendSeries(ptr,rows,s)){free(s);return NULL;}
 return s;
}
#endif
