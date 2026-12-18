#include "boundaries.h"
#include <errno.h>
// The archive owns a compact versioned resume marker. Hash the exact CSV
// incrementally. Never truncate a file that changed after the last checkpoint.
static ActivityBase liveBase;
// Statistics follow the committed CSV tail, which can lag behind live readings.
typedef struct {long long activeMs,gapMs,linkMs,gaps,losses;} SavedCoverage;
static SavedCoverage savedCoverage;
static uint64_t digest;
static double syncTime,savedWall;
static NSString *resumePath,*protectedPath;
static int checkedRecovery;
static uint64_t foldBytes(uint64_t h,const char *bytes,size_t len){
 while(len--)h=(h^(uint8_t)*bytes++)*1099511628211ULL;
 return h;
}
static void prepareRecovery(void){
 extern void *newSessionPath(void);
 NSString *base=newSessionPath();
 put(&resumePath,[[base stringByDeletingLastPathComponent]stringByAppendingPathComponent:@".automatic-v1.plist"]);
 [base release];
 NSDictionary *d=[NSDictionary dictionaryWithContentsOfFile:resumePath];
 NSString *name=d[@"name"];
 if([name isKindOfClass:[NSString class]]&&[name hasPrefix:@"Automatic "]&&[name isEqual:name.lastPathComponent]&&[name hasSuffix:@".csv"])
  put(&protectedPath,[[resumePath stringByDeletingLastPathComponent]stringByAppendingPathComponent:name]);
}
static int retireMarker(void){
 if(resumePath&&unlink(resumePath.fileSystemRepresentation)&&errno!=ENOENT)return 0;
 put(&protectedPath,nil);return 1;
}
static int checkpoint(int force){
 if(autoFD<0||!committed||!gate.active||gate.failed)return 1;
 if(force||!syncTime||now()-syncTime>15){
  if(fsync(autoFD))return 0;
  syncTime=now();
 }
 if(!resumePath||!sessionUID)return 0;
 NSDictionary *d=@{@"name":autoPath.lastPathComponent,@"meter":sessionUID,@"bytes":@(committed),
  @"digest":@(digest),@"wall":@(savedWall),@"elapsed":@(tail.ms-origin.ms),
  @"activeMs":@(savedCoverage.activeMs),@"gapMs":@(savedCoverage.gapMs),
  @"linkMs":@(savedCoverage.linkMs),@"gaps":@(savedCoverage.gaps),@"losses":@(savedCoverage.losses),
  @"wh":@(tail.wh-origin.wh),@"mah":@(tail.mah-origin.mah),@"paused":@(stats.paused)};
 return [d writeToFile:resumePath atomically:YES];
}
static void flushSnapshot(void){
 if(!checkpoint(1))gate.failed=1;
}
static void clearLiveFile(void){
 if(historyFile)fclose(historyFile);
 historyFile=NULL;archived=historyError=0;exportedCount=0;sessionBase=(Base){0};
 plotReset();
}
static void restoreActivity(void){
 if(checkedRecovery)return;
 checkedRecovery=1;
 if(!protectedPath)return;
 NSDictionary *d=[NSDictionary dictionaryWithContentsOfFile:resumePath];
 if(!armed()||recording||stats.count||![sessionUID isEqual:d[@"meter"]]){retireMarker();return;}
 int fd=open(protectedPath.fileSystemRepresentation,O_RDWR|O_NOFOLLOW);
 struct stat meta;
 off_t size=[d[@"bytes"] longLongValue];
 long long elapsed=[d[@"elapsed"] longLongValue];
 double wall=[d[@"wall"] doubleValue],wh=[d[@"wh"] doubleValue],mah=[d[@"mah"] doubleValue];
 FILE *copy=NULL;
 if(fd<0||fstat(fd,&meta)||!S_ISREG(meta.st_mode)||meta.st_size!=size||size<=0||elapsed<0||
   !isfinite(wh)||!isfinite(mah)||!isfinite(wall)||wall<=0)goto invalid;
 copy=tmpfile();if(!copy)goto invalid;
 uint64_t hash=14695981039346656037ULL;
 char buf[16384];ssize_t n;off_t total=0;
 while((n=read(fd,buf,sizeof buf))>0){
  if(fwrite(buf,1,n,copy)!=n)goto invalid;
  hash=foldBytes(hash,buf,n);total+=n;
 }
 if(n<0||total!=size||hash!=[d[@"digest"] unsignedLongLongValue]||fseek(copy,0,SEEK_SET))goto invalid;
 if(!fgets(buf,sizeof buf,copy)||strcmp(buf,atkHeader))goto invalid;
 Session restored={0};uint8_t empty[199]={0};
 long long prev=-1;
 double delay=[d[@"paused"] boolValue]?0.001:fmax(.001,[NSDate timeIntervalSinceReferenceDate]-wall);
 double end=now()-delay;
 // Use a positive logical clock even across a reboot.
 double shift=fmax(0,1+elapsed/1000.-end);
 end+=shift;
 restored.pausedSeconds=-shift;
 while(fgets(buf,sizeof buf,copy)){
  C2_Sample s={0};long long ms;
  if(sscanf(buf,"%lf,%lf,%lf,%*[^,],%*[^,],%*[^,],%lld",&s.volts,&s.amps,&s.watts,&ms)!=4||
     ms<=prev||(!restored.count&&ms!=0)||ms>elapsed||!isfinite(s.watts))goto invalid;
  double t=end-(elapsed-ms)/1000.;
  addReading(&restored,s,empty,t);
  Point point=restored.points[restored.n-1];
  plotAppend(t,wall-(elapsed-ms)/1000.,point.v,point.split && prev>=0 ? 8:point.split,restored.wh,restored.mah,0);
  prev=ms;
 }
 if(prev!=elapsed||ferror(copy)||fseek(copy,0,SEEK_END))goto invalid;
 savedCoverage=(SavedCoverage){llround(restored.seconds*1000),llround(restored.excluded*1000),0,restored.gaps,0};
 if(d[@"activeMs"]){
  SavedCoverage c={[d[@"activeMs"] longLongValue],[d[@"gapMs"] longLongValue],[d[@"linkMs"] longLongValue],
                   [d[@"gaps"] longLongValue],[d[@"losses"] longLongValue]};
  if(c.activeMs>=0&&c.activeMs<=elapsed&&c.gapMs>=0&&c.gapMs<=elapsed-c.activeMs&&
     c.linkMs>=0&&c.linkMs<=c.gapMs&&c.gaps>=0&&c.gaps<restored.count&&c.losses>=0&&c.losses<=c.gaps){
   savedCoverage=c;
   restored.seconds=c.activeMs/1000.;restored.excluded=c.gapMs/1000.;restored.linkSeconds=c.linkMs/1000.;
   restored.gaps=c.gaps;restored.losses=c.losses;
  }
 }
 stats=restored;stats.wh=wh;stats.mah=mah;stats.active=0;
 if([d[@"paused"] boolValue])setPaused(&stats,1,now());
 sessionBase=(Base){1,0,0,llround(end*1000)-elapsed,elapsed};
 historyFile=copy;autoFD=fd;acceptedRows=restored.count;committed=size;digest=hash;savedWall=wall;
 origin=(Reading){sessionBase.origin};tail=(Reading){llround(end*1000),0,0,0,wh,mah};
 gate.active=1;gate.previous=gate.power=tail.ms;
 put(&autoPath,protectedPath);remember(autoPath);
 put(&fileNotice,@"Recovered recording · interruption excluded");return;
invalid:
 if(fd>=0)close(fd);
 if(copy)fclose(copy);
 plotReset();retireMarker();
 put(&fileNotice,@"Recovery unavailable · original recording left untouched");
}
