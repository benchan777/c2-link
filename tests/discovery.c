#include "discovery.h"
#include <assert.h>
int main(void){
 assert(!meterRank("C2C615U",0,0));
 assert(!meterRank("AC2",0,0));
 assert(meterRank("ALIENTEK C2 K",0,0)==2);
 assert(meterRank("C2 PRO",1,0)==2);
 assert(meterRank(NULL,1,0)==1);
 assert(meterRank(NULL,0,1)==3);
}
