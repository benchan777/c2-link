// Called only after the sink has accepted the transition. The just-drained
// rows remain in the ring until the next input, so replay needs no allocation.
typedef struct {double wh,mah;} ActivityBase;
static void rebuildLive(Session *live,ActivityBase *base,Activity *g,int start,int n,
                        double time,const uint8_t *payload){
 double removed=live->pausedSeconds;
 C2_Sample current=live->current;
 memset(live,0,sizeof *live);live->pausedSeconds=removed;
 Reading first=g->rows[start],lastRow=g->rows[(start+n-1)%PendingLimit];
 base->wh=first.wh;base->mah=first.mah;
 for(int i=0;i<n;i++){
  Reading r=g->rows[(start+i)%PendingLimit];
  if(r.split)live->active=0;
  if(i&&r.loss)linkInterrupted(live);
  live->resumed=r.resumed;
  C2_Sample sample=i==n-1?current:(C2_Sample){r.v,r.a,r.w};
  addReading(live,sample,payload,time-(lastRow.ms-r.ms)/1000.);
 }
 live->wh=lastRow.wh-first.wh;live->mah=lastRow.mah-first.mah;
}
