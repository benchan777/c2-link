#include <assert.h>
#include "bluetooth_log.h"
#include "protocol.h"
int main(void){
 bleEvent(12,0,-1,"Connecting");
 assert(strstr(bleLine(0),"signal unavailable"));
 for(int i=1;i<=BLELogCapacity;i++)bleEvent(12+i,-80,0.2,"poll %d",i);
 assert(strstr(bleLine(0),"-80 dBm age 200 ms"));
 assert(strstr(bleLine(0),"poll 4096"));
 assert(strstr(bleLine(BLELogCapacity-1),"poll 1"));
 assert(!*bleLine(BLELogCapacity));
 bleClear();
 assert(!*bleLine(0)&&!ble.count);
 C2_Frames q={0};
 uint8_t f[6]={0xdf,0,0,4,0,0},out[261];
 for(int i=0;i<6;i++)C2_feed(&q,f[i]);
 assert(!C2_nextFrame(&q,out)&&q.badChecksums==1);
 f[5]=C2_check(f,5);
 for(int i=0;i<6;i++)C2_feed(&q,f[i]);
 assert(C2_nextFrame(&q,out)&&q.badChecksums==1&&!memcmp(out,f,6));
 puts("Bluetooth ring, signal age, clearing and checksum recovery passed");
}
