#include "series.h"
#include "focus.h"
#include <pthread.h>
#include <stdatomic.h>
static int axisMode,stacked,smoothing,priorMask,sessionKey,graphRevision;
static double pins[12];
static int loadToken;
#include <sys/stat.h>
static int page,origin,offset,viewUSB,qualityLevel,modal;
static NSView *shell;
static id controller;
static Series series;
static NSString *chartTitle,*recordPath,*destPath;
static NSData *graphBytes;
static int cursor,mask=7,selA,selB;
static double leftT,rightT;
static Range full;
static NSString *chartMeter;
static void setMeter(NSString *m){[m retain];[chartMeter release];chartMeter=m;}
// Bind local metadata to both the saved path and exact CSV bytes. Never change CSV columns.
static NSString *meterKey(NSString *path){
 FILE *f=fopen([path fileSystemRepresentation],"rb");if(!f)return nil;
 unsigned char bytes[16384];size_t n;unsigned long long h=14695981039346656037ULL;
 while((n=fread(bytes,1,sizeof bytes,f)))for(size_t i=0;i<n;i++)h=(h^bytes[i])*1099511628211ULL;
 int bad=ferror(f);fclose(f);
 return bad?nil:fmt:@"C2Meter-%016llx-%@",h,path];
}
static void storeMeter(NSString *path,NSString *m){
 NSString *key=m?meterKey(path):nil;
 if(key)[[NSUserDefaults standardUserDefaults]setObject:m forKey:key];
}
static void navigate(int);
static void openUSB(void);
static NSArray *recent(void){return [[NSUserDefaults standardUserDefaults]arrayForKey:@"C2RecentCSV"];}
static void remember(NSString *path){
 if(!path)return;
 NSArray *old=recent();id paths[100]={path};int count=1;
 for(unsigned i=0;i<[old count]&&count<100;i++){
  id v=[old objectAtIndex:i];if(![v isEqual:path])paths[count++]=v;
 }
 [[NSUserDefaults standardUserDefaults]setObject:[NSArray arrayWithObjects:paths count:count] forKey:@"C2RecentCSV"];offset=0;
}
static void warnCSV(void){
 NSAlert *a=[NSAlert new];[a setMessageText:@"Cannot open recording"];
 [a setInformativeText:@"Choose an accessible C2 Link or ATK-C CSV with at most 3 million samples, the seven standard columns and timestamps in order."];
 [a addButtonWithTitle:@"OK"];[a runModal];[a release];
}
static void fit(void){
 leftT=series.v[0].t;rightT=fmax(leftT+1,series.v[series.n-1].t);
 selA=selB=-1;cursor=series.peak;
}
static void displayGraph(NSString *title,NSData *data){
 [chartTitle release];chartTitle=[title retain];[graphBytes release];graphBytes=[data retain];
 if(page!=5)origin=page;
 mask=(int)[[NSUserDefaults standardUserDefaults]integerForKey:@"GraphMask"]&63;if(!mask)mask=7;
 stacked=[[NSUserDefaults standardUserDefaults]boolForKey:@"GraphStacked"];
 for(int i=0;i<12;i++)pins[i]=NAN;
 sessionKey++;graphRevision++;priorMask=smoothing=axisMode=0;
 fit();full=measures(series,0,series.n-1);navigate(5);
}

typedef struct ParseTask{
 struct ParseTask *next;NSString *path,*title,*meter;NSData *bytes;
 Series result;int token;atomic_int ready;
} ParseTask;
static ParseTask *pending;
static void *readSnapshot(void *arg){
 @autoreleasepool{
  ParseTask *j=arg;
  if(j->path){
   FILE *fp=fopen([j->path fileSystemRepresentation],"rb");
   if(fp){if(parseCSV(fp,NULL,&j->result)){
    NSString *key=meterKey(j->path);if(key)j->meter=[[[NSUserDefaults standardUserDefaults]stringForKey:key]retain];
   }fclose(fp);}
  }else{
   size_t n=[j->bytes length];char *text=malloc(n+1);
   if(text){memcpy(text,[j->bytes bytes],n);text[n]=0;parseCSV(NULL,text,&j->result);free(text);}
  }
  atomic_store(&j->ready,1);
 }return NULL;
}
static void queueGraph(NSString *path,NSString *title,NSString *meter,NSData *bytes){
 ParseTask *j=calloc(1,sizeof(*j));if(!j){warnCSV();return;}
 j->next=pending;pending=j;j->token=++loadToken;
 j->title=[title retain];j->path=[path retain];j->meter=[meter retain];j->bytes=[bytes retain];
 atomic_init(&j->ready,0);pthread_t thread;
 if(pthread_create(&thread,NULL,readSnapshot,j))atomic_store(&j->ready,1);else pthread_detach(thread);
}
static void pollGraph(void){
 ParseTask **link=&pending;
 while(*link){
  ParseTask *j=*link;if(!atomic_load(&j->ready)){link=&j->next;continue;}
  *link=j->next;
  if(j->token==loadToken){
   if(!j->result.n){modal=1;warnCSV();modal=0;}
   else{
    free(series.v);series=j->result;j->result.v=NULL;setMeter(j->meter);
    if(j->path)remember(j->path);displayGraph(j->title,j->bytes);
   }
  }
  [j->title release];[j->path release];[j->meter release];[j->bytes release];free(j->result.v);free(j);
 }
}
static void openFile(NSString *path){
 if(!path){
  NSOpenPanel *op=[NSOpenPanel openPanel];[op setAllowedFileTypes:@[@"csv"]];
  if([op runModal]!=1)return;path=[[op URL]path];
 }
 queueGraph(path,[[path lastPathComponent]stringByDeletingPathExtension],nil,nil);
}
static void saveGraph(void){
 NSSavePanel *s=[NSSavePanel savePanel];[s setAllowedFileTypes:@[@"csv"]];[s setNameFieldStringValue:fmt:@"%@.csv",chartTitle]];
 if([s runModal]!=1)return;
 if([graphBytes writeToURL:[s URL] atomically:YES]){remember([[s URL]path]);storeMeter([[s URL]path],chartMeter);}
 else {NSAlert *a=[NSAlert new];[a setMessageText:@"Save failed. Check the destination."];[a runModal];[a release];}
}
