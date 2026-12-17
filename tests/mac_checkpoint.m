// Exercise the production CSV writer and Foundation marker on a Mac runner.
#import <Foundation/Foundation.h>
#include <sys/stat.h>
#include <assert.h>
#define Point C2TracePoint
#include "metrics.h"
#include "live_plot.h"
#define fmt [NSString stringWithFormat
static Session stats;
static Base sessionBase;
static int archived,historyError;
static unsigned long long exportedCount;
static FILE *historyFile,*recording;
static NSString *sessionUID=@"C2 synthetic",*problem,*fileNotice,*directory;
static double clockValue=200;
static double now(void){return clockValue;}
static void put(NSString **slot,NSString *s){NSString *old=*slot;*slot=[s copy];[old release];}
static void remember(NSString *p){}
static BOOL off(NSString *key){return [key isEqual:@"ActivityEnabled"];}
void *newSessionPath(void){return [[directory stringByAppendingPathComponent:@"session.csv"] copy];}
#include "automatic.h"
static void abandon(void){
 assert(autoFD>=0);close(autoFD);autoFD=-1;
 put(&autoPath,nil);put(&protectedPath,nil);memset(&gate,0,sizeof gate);
 stats=(Session){0};checkedRecovery=0;committed=0;syncTime=0;
 clearLiveFile();prepareRecovery();
}
int main(void){
 @autoreleasepool{
  directory=[NSTemporaryDirectory() stringByAppendingPathComponent:NSUUID.UUID.UUIDString];
  assert([[NSFileManager defaultManager]createDirectoryAtPath:directory withIntermediateDirectories:YES attributes:nil error:NULL]);
  prepareRecovery();
  gate.active=1;
  for(int i=0;i<100;i++){
   Reading r={100000+i*1000,5,2,10,10*i/3600.,2*i/3.6};
   if(i==50)r.split=r.loss=1;
   gate.previous=r.ms;
   assert(saveActivity(&r));
  }
  assert(checkpoint(1));abandon();clockValue+=2;
  assert(protectedPath);restoreActivity();
  assert(gate.active&&autoFD>=0&&stats.count==100&&!stats.active&&stats.n==100);
  assert(stats.seconds==98&&stats.excluded==1&&stats.gaps==1&&stats.linkSeconds==1&&stats.losses==1);
  double wh=stats.wh,mah=stats.mah;
  assert(fabs(wh-.275)<1e-12&&fabs(mah-55)<1e-12);
  uint8_t payload[199]={0};
  acceptSample(&stats,(C2_Sample){5,2,10},payload,clockValue);
  assert(stats.wh==wh&&stats.mah==mah&&stats.points[stats.n-1].split);
  assert(checkpoint(1));abandon();
  NSString *original=[protectedPath copy];
  sessionUID=@"Other meter";restoreActivity();
  assert(autoFD<0&&!gate.active&&[[NSFileManager defaultManager]fileExistsAtPath:original]);
  gate.active=1;
  Reading r={203000,5,2,10,0,0};gate.previous=r.ms;
  assert(saveActivity(&r)&&checkpoint(1));abandon();
  int fd=open(protectedPath.fileSystemRepresentation,O_WRONLY);assert(fd>=0);
  assert(pwrite(fd,"!",1,2)==1);close(fd);restoreActivity();
  assert(autoFD<0&&!gate.active);
  puts("Mac checkpoint restore, interrupted interval, meter isolation and CSV checksum passed.");
 }
}
