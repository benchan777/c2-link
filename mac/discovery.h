#include <string.h>
static int meterRank(const char *name,int service,int remembered){
 if(remembered)return 3;
 if(!name)return service?1:0;
 if(!strncmp(name,"ALIENTEK ",9)){name+=9;while(*name==' ')name++;}
 if(!strcmp(name,"C2")||!strncmp(name,"C2 ",3)||!strncmp(name,"C2-",3)||
    !strcmp(name,"C2PRO")||!strncmp(name,"C2PRO ",6))return 2;
 return service?1:0;
}
