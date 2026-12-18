// Immutable ownership passes to a Swift graph. Background projections retain
// their own snapshot even if another file opens during a zoom.
void *c2snapshot(void){
 if(!series.n)return NULL;
 Series *s=malloc(sizeof(Series));if(!s)return NULL;
 *s=series;series=(Series){0};return s;
}
void c2free(void *p){Series *s=p;free(s->v);free(s);}
int c2count(void *p){return ((Series*)p)->n;}
int c2peak(void *p){return ((Series*)p)->peak;}
double c2step(void *p){return ((Series*)p)->step;}
double c2at(void *p,int index,int k){
 Series s=*(Series*)p;
 return k==6?s.v[index].t:k==7?s.v[index].raw:value(s,index,k);
}
int c2nearest(void *p,double t){return nearest(*(Series*)p,t);}
C2Totals c2totals(void *p,int l,int r){
 Range m=measures(*(Series*)p,l,r);
 return (C2Totals){m.wh,m.peak,m.avg,m.mah};
}
typedef struct {C2Emit out;void *ctx;int k;} Destination;
static void emitToSwift(void *ptr,int i,int start,int edge,double x,double y){
 Destination *d=ptr;d->out(d->ctx,d->k,start?10+edge:edge,x,y);
}
int c2render(void *p,int bits,int mode,const double *pins,int smooth,double left,double span,int width,int div,C2Axis *axes,C2Emit callback,void *ctx){
 Series s=*(Series*)p;
 int l=lowerIndex(s,left,0),r=lowerIndex(s,left+span,1),count=0;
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
  emitPath(s,k,b,l,r,left,span,width,smooth,mode==AUTO_RANGE&&(isfinite(pins[k*2])||isfinite(pins[k*2+1])),emitToSwift,&d);
 }
 free(seen);free(scratch);return count;
}

void *kmSeries(const char *csv){
 Series *s=calloc(1,sizeof(Series));
 if(!s || !parseCSV(NULL,csv,s)){free(s);return NULL;}
 s->regular=1;
 return s;
}
