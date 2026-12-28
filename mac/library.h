#include "series.h"
#include "focus.h"
#include <pthread.h>
#include <stdatomic.h>
static int sessionKey;
static int loadToken;
#include <sys/stat.h>
static int page,viewUSB,modal;


static Series series;
static NSString *chartTitle,*recordPath,*destPath;
static NSData *graphBytes;
static NSString *chartMeter,*chartPath,*chartDate;
static void setMeter(NSString *m){[m retain];[chartMeter release];chartMeter=m;}
// Bind local metadata to both the saved path and exact CSV bytes. Never change CSV columns.
static NSString *meterKey(NSString *path){
 FILE *f=fopen([path fileSystemRepresentation],"rb");if(!f)return nil;
 unsigned char bytes[16384];size_t n;unsigned long long h=14695981039346656037ULL;
 while((n=fread(bytes,1,sizeof bytes,f)))for(size_t i=0;i<n;i++)h=(h^bytes[i])*1099511628211ULL;
 int bad=ferror(f);fclose(f);
 return bad?nil:fmt:@"C2Meter-%016llx-%@",h,path];
}
// Store provenance separately from the CSV and from the NAS transfer state.
static void tagCapture(NSString *path,NSString *source){
 if(!path)return;
 NSDictionary *attrs=[[NSFileManager defaultManager] attributesOfItemAtPath:path error:NULL];
 NSDate *date=attrs[NSFileModificationDate];
 NSNumber *size=attrs[NSFileSize];
 if(!date||!size)return;
 NSUserDefaults *defaults=[NSUserDefaults standardUserDefaults];
 [defaults setObject:@{@"source":source,@"date":date,@"size":size} forKey:[@"C2Origin." stringByAppendingString:path]];
 if([source isEqual:@"BLE"])[defaults removeObjectForKey:[@"C2USB." stringByAppendingString:path]];
}
static void storeMeter(NSString *path,NSString *m){
 NSString *key=m?meterKey(path):nil;
 if(m)tagCapture(path,@"USB");
 if(m)[[NSUserDefaults standardUserDefaults]setBool:YES forKey:[@"C2USB." stringByAppendingString:path]];
 if(key)[[NSUserDefaults standardUserDefaults]setObject:m forKey:key];
}
static void navigate(int);
static void openUSB(void);
static NSArray *recent(void){return [[NSUserDefaults standardUserDefaults]arrayForKey:@"C2RecentCSV"];}
static void remember(NSString *path){
 if(!path)return;
 NSArray *old=recent();NSMutableArray *paths=[NSMutableArray arrayWithObject:path];
 for(unsigned i=0;i<[old count];i++){
  id v=[old objectAtIndex:i];if(![v isEqual:path])[paths addObject:v];
 }
 [[NSUserDefaults standardUserDefaults]setObject:paths forKey:@"C2RecentCSV"];
}
static void warnCSV(void){put(&problem,@"Cannot open the recording. Choose a seven-column C2 Link or ATK-C file with up to 3 million samples.");}
static void displayGraph(NSString *title,NSData *data){
 put(&chartTitle,title);[graphBytes release];graphBytes=[data retain];
 sessionKey++;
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
   j->bytes=[[NSData alloc]initWithContentsOfFile:j->path]; FILE *fp=j->bytes?fmemopen((void *)[j->bytes bytes],[j->bytes length],"r"):NULL;
   if(fp){if(parseCSV(fp,NULL,&j->result)){
    if([j->path.lastPathComponent isEqual:@"Merged.csv"]){
     NSString *dir=j->path.stringByDeletingLastPathComponent;
     NSData *meta=[NSData dataWithContentsOfFile:[dir stringByAppendingPathComponent:@"map.json"]];
     id map=meta?[NSJSONSerialization JSONObjectWithData:meta options:0 error:NULL]:nil;
     if([map isKindOfClass:[NSDictionary class]]&&[dir.lastPathComponent isEqual:map[@"id"]]&&
        [map[@"rows"] isEqual:@(j->result.n)]&&[map[@"breaks"] isKindOfClass:[NSArray class]]){
      for(id value in map[@"breaks"])if([value isKindOfClass:[NSNumber class]]){
       NSInteger i=[value integerValue];if(i>0&&i<j->result.n)j->result.v[i].boundary=1;
      }
     }
    }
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
    put(&chartPath,j->path);
    NSDate *date=j->path?[[[NSFileManager defaultManager] attributesOfItemAtPath:j->path error:NULL] fileModificationDate]:nil;
    put(&chartDate,date?[NSDateFormatter localizedStringFromDate:date dateStyle:NSDateFormatterMediumStyle timeStyle:NSDateFormatterShortStyle]:nil);
    if(j->path)remember(j->path);displayGraph(j->title,j->bytes);
   }
  }
  [j->title release];[j->path release];[j->meter release];[j->bytes release];free(j->result.v);free(j);
 }
}
static void openFile(NSString *path){
 if(!path){
  NSOpenPanel *op=[NSOpenPanel openPanel];[op setAllowedContentTypes:@[UTTypeCommaSeparatedText]];
  if([op runModal]!=1)return;path=[[op URL]path];
 }
 NSString *name=[[path lastPathComponent]stringByDeletingPathExtension];
 if([name hasPrefix:@"USB Slot "]&&[name containsString:@" • "])name=[[name componentsSeparatedByString:@" • "]firstObject];
 queueGraph(path,name,nil,nil);
}
static void saveGraph(void){
 NSSavePanel *s=[NSSavePanel savePanel];[s setAllowedContentTypes:@[UTTypeCommaSeparatedText]];[s setNameFieldStringValue:fmt:@"%@.csv",chartTitle]];
 if([s runModal]!=1)return;
 if(chartMeter&&[recent() containsObject:[[s URL]path]]){put(&problem,@"Choose a new CSV filename.");return;}
 if([graphBytes writeToURL:[s URL] atomically:YES]){if(!chartMeter)remember([[s URL]path]);}
 else put(&problem,@"Save failed. Check the destination.");
}
