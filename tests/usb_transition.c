// Exercise C2 Pro slot decoding through the same raw projection used by GraphViewer.
#include <assert.h>
#include "metrics.h"
#include "usb_records.h"
#include "Bridge.h"
#include "series.h"
#include "focus.h"
static Series series;
#include "Snapshot.h"

static USBJob job;
static atomic_int cancelled;
static void probe(void *context,int channel,int code,double x,double y){
    if(channel==2 && y>=.9999) (*(int *)context)++;
}

int main(void){
    for(int dip=0;dip<2;dip++){
        job.slots[0]=(MeterSlot){.n=1741,.width=4,.ms=1000};
        job.received=1741*4;
        for(int i=0;i<1741;i++){
            int mv=i<455?9170:4984,ma=i<455?2088:2373;
            if(i==454 && dip)ma=0;
            unsigned char *p=job.samples+i*4;
            p[0]=mv;p[1]=mv>>8;p[2]=ma;p[3]=ma>>8;
        }
        assert(usbCSV(&job,&cancelled));
        assert(parseCSV(NULL,job.csv,&series));
        free(job.csv);
        void *s=c2snapshot();
        assert(s && c2count(s)==1741);
        assert((c2at(s,454,2)==0)==dip);
        double limits[12];
        for(int i=0;i<12;i++)limits[i]=NAN;
        C2Axis axes[6]={0};
        for(int width=300;width<=2400;width*=2){
            int hits=0;
            c2render(s,13,0,limits,0,0,1740000,width,9,axes,probe,&hits);
            assert(hits==dip);
        }
        c2free(s);
    }
    puts("C2 Pro raw voltage transition with and without a zero-current sample passed");
}
