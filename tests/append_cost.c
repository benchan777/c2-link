#include <assert.h>
#include <pthread.h>
#include "series.h"

#define HEADER "Voltage(V),Current(A),Power(W),Resistance(R),Energy(Wh),Capacity(Ah),Time(ms)\n"
typedef struct {const Series *base;Series result;int watts;} Worker;
static void *extend(void *arg){
    Worker *w=arg;
    char csv[180];
    snprintf(csv,sizeof(csv),HEADER "5,1,%d,5,1,1,2000\n",w->watts);
    assert(appendSeries(w->base,csv,&w->result));
    return NULL;
}
static void parallelBranches(const Series *first){
    Series base={0};
    assert(appendSeries(first,HEADER "5,1,5,5,1,1,1000\n",&base));
    Worker work[8]={0};
    pthread_t threads[8];
    for(int i=0;i<8;i++){
        work[i].base=&base;work[i].watts=10+i;
        assert(pthread_create(&threads[i],NULL,extend,&work[i])==0);
    }
    int shared=0;
    for(int i=0;i<8;i++){
        assert(pthread_join(threads[i],NULL)==0);
        shared+=work[i].result.v==base.v;
    }
    assert(shared==1);
    releaseSeries(&base);
    for(int i=0;i<8;i++){
        assert(work[i].result.v[2].val[2]==work[i].watts);
        releaseSeries(&work[i].result);
    }
}

int main(void){
    Series first={0},live={0},next={0},branch={0};
    assert(parseCSV(NULL,HEADER "5,1,5,5,0,0,0\n",&first));
    assert(appendSeries(&first,HEADER "5,1,5,5,1,1,1000\n",&live));
    assert(appendSeries(&live,HEADER "5,2,10,5,2,2,2000\n",&next));
    assert(next.v==live.v && live.n==2 && live.peak==0);
    assert(appendSeries(&live,HEADER "5,3,15,5,3,3,3000\n",&branch));
    assert(branch.v!=live.v && next.v[2].val[2]==10 && branch.v[2].val[2]==15);
    parallelBranches(&first);
    releaseSeries(&first);releaseSeries(&branch);releaseSeries(&live);
    live=next;
    long long copies=0,baseline=0;
    for(int i=3;i<100003;i++){
        char csv[180];
        snprintf(csv,sizeof(csv),HEADER "5,1,5,5,1,1,%d\n",i*1000);
        Series grown={0};
        assert(appendSeries(&live,csv,&grown));
        if(grown.v!=live.v)copies+=live.n;
        baseline+=live.n;
        releaseSeries(&live);
        live=grown;
    }
    assert(live.regular && live.peak==2 && live.n==100003 && live.v[100002].t==100002000);
    assert(copies<4*live.n);
    printf("100000 appends: %lld copied prefix samples vs %lld previously\n",copies,baseline);
    releaseSeries(&live);
}
