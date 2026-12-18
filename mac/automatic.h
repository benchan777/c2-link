#include "activity.h"
#include <unistd.h>
#include <fcntl.h>
static Activity gate;
static int autoFD=-1,choosingCSV;
static off_t committed;
static long long acceptedRows;
static NSString *autoPath;
static Reading origin,tail;
static int manualHold;
static int detecting(void){return off(@"ActivityEnabled");}
static int armed(void){return !manualHold&&(detecting()||!off(@"SkipArchive")||gate.active);}
#include "checkpoint.h"
static double option(NSString *key,double fallback,double minimum,double maximum){
 id v=[[NSUserDefaults standardUserDefaults]objectForKey:key];
 double n=[v isKindOfClass:[NSNumber class]]?[v doubleValue]:fallback;
 return n>=minimum&&n<=maximum?n:fallback;
}
static Policy policy(void){
 // Negative threshold admits every finite measurement, including zero watts.
 if(!detecting())return (Policy){-1,0,120000,600000,0,1};
 return (Policy){option(@"Threshold",.1,0,30000),
  1000*option(@"Confirm",3,0,300),1000*option(@"Timeout",120,1,3600),
  1000*option(@"Before",5,0,600),1000*option(@"After",5,0,600),!off(@"KeepIdle")};
}
// Retry a partial write at its original offset. Do not advance the gate on failure.
static int saveActivity(const Reading *r){
 if(!r){
  if(autoFD<0)return 1;
  if(fsync(autoFD)||!retireMarker())return 0;
  close(autoFD);autoFD=-1;put(&autoPath,nil);return 1;
 }
 if(autoFD<0){
  extern void *newSessionPath(void);
  NSString *base=newSessionPath();if(!base)return 0;
  NSString *name=fmt:@"Automatic %@.csv",[[NSUUID UUID] UUIDString]];
  NSString *path=[[base stringByDeletingLastPathComponent]stringByAppendingPathComponent:name];
  [base release];
  autoFD=open([path fileSystemRepresentation],O_CREAT|O_EXCL|O_RDWR,0600);
  if(autoFD<0)return 0;
  put(&autoPath,path);origin=*r;committed=0;digest=14695981039346656037ULL;syncTime=0;
 }
 char bytes[512];
 int n=activityRow(bytes,sizeof bytes,r,origin,committed!=0,atkHeader);
 if(n<=0||n>=sizeof bytes||pwrite(autoFD,bytes,n,committed)!=n)return 0;
 if(!committed){if(fsync(autoFD))return 0;remember(autoPath);}
 digest=foldBytes(digest,bytes,n);
 savedWall=[NSDate timeIntervalSinceReferenceDate]-(gate.previous-r->ms)/1000.;
 if(!committed){
  [[NSUserDefaults standardUserDefaults]setObject:[NSDate dateWithTimeIntervalSinceReferenceDate:savedWall] forKey:[@"C2Start." stringByAppendingString:autoPath]];
  savedCoverage=(SavedCoverage){0};
 }
 else{
  long long dt=r->ms-tail.ms;
  if(!r->split)savedCoverage.activeMs+=dt;
  else if(!r->resumed){
   savedCoverage.gaps++;savedCoverage.gapMs+=dt;
   if(r->loss){savedCoverage.losses++;savedCoverage.linkMs+=dt;}
  }
 }
 acceptedRows=committed ? acceptedRows+1:1;
 committed+=n;tail=*r;return 1;
}
static int finishActivity(void){
 if(!activityEnd(&gate,policy(),saveActivity)){
  put(&problem,@"Automatic save failed. Free disk space and retry before leaving.");return 0;
 }
 liveBase=(ActivityBase){0};return 1;
}
static void setArmed(int enabled){
 if(!enabled&&off(@"SkipArchive")&&!finishActivity())return;
 manualHold=0;
 [[NSUserDefaults standardUserDefaults]setBool:enabled forKey:@"ActivityEnabled"];
}
static NSString *activityLabel(void){
 if(gate.failed)return gate.failed==2?@"Buffer full · Stop and rearm":@"Save failed · Free disk space and retry";
 if(recording)return @"Manual CSV";
 if(!armed())return @"";
 if(stats.paused)return @"Automatic · Paused";
 NSString *label=gate.active?(gate.remaining?fmt:@"Idle · %d s remaining",gate.remaining]:(detecting()?@"Recording automatically":@"Continuous")):
  gate.candidate?@"Confirming activity":@"Waiting for activity";
 if(autoFD>=0&&committed)return fmt:@"%@  ·  Saved %.6f Wh  ·  %.3f mAh",label,tail.wh-origin.wh,tail.mah-origin.mah];
 return label;
}
