#pragma once
#include <stdarg.h>
#include <stdio.h>
#include <string.h>

// Main run loop only. Never store peripheral names, identifiers or payloads.
enum { BLELogCapacity=4096 };
typedef struct {
 double start,tick,firstByte;
 unsigned long long count,polls,replies,gaps,retries,blocked,bad,errors;
 unsigned chunks,bytes;
 char lines[BLELogCapacity][192];
} BLELog;
static BLELog ble;
static void bleEvent(double t,int rssi,double age,const char *format,...) __attribute__((format(printf,4,5)));
static void bleEvent(double t,int rssi,double age,const char *format,...){
 if(!ble.count)ble.start=t;
 char *line=ble.lines[ble.count++ % BLELogCapacity];
 char signal[40]="signal unavailable";
 if(rssi && age>=0)snprintf(signal,sizeof signal,"%d dBm age %.0f ms",rssi,age*1000);
 int n=snprintf(line,sizeof ble.lines[0],"+%09.3f  %-25s  ",t-ble.start,signal);
 if(n<0 || n>=(int)sizeof ble.lines[0])return;
 va_list args;
 va_start(args,format);
 vsnprintf(line+n,sizeof ble.lines[0]-n,format,args);
 va_end(args);
}
static const char *bleLine(unsigned index){
 if(index>=BLELogCapacity || index>=ble.count)return "";
 return ble.lines[(ble.count-1-index)%BLELogCapacity];
}
static void bleClear(void){memset(&ble,0,sizeof ble);}
