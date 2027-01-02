#pragma once
void c2start(void);
void c2finish(void);
void c2action(int code);
int c2page(void);

int c2usb(void);
int c2live(void);
double c2power(void);
void c2open(const char *path);
const char *c2info(int field);
double c2device(int index,int field);
int c2busy(void);
int c2rate(void);
int c2flag(int flag);
void c2select(int i);
double c2metric(int group,int k);
double c2point(int index,int k);

typedef struct {double min,max,low,high;int present,active,below,above;} C2Axis;
typedef struct {double wh,peak,avg,mah,trough;} C2Totals;
typedef void (*C2Emit)(void *,int,int,double,double);
void *c2snapshot(void);
void c2free(void *);
int c2count(void *);
int c2peak(void *);
double c2at(void *,int index,int field);
int c2nearest(void *,double);
int c2splitBefore(void *,int);
double c2step(void *);
C2Totals c2totals(void *,int,int);
int c2render(void *,int mask,int mode,const double *pins,int smooth,double left,double span,int width,int divisions,C2Axis *axes,C2Emit callback,void *ctx);

void c2plotHold(int hold);
int c2plotCount(void);
double c2plot(int i,int k,int field);
int c2rssi(void);
unsigned long long c2plotRevision(void);
unsigned int c2plotEpoch(void);
int c2plotBound(double time,int upper);
void *kmSeries(const char *csv);
void *c2graphData(void);
void *c2librarySnapshot(const char *,void **,void **);
void *c2appendSnapshot(void *, const char *);
void c2rememberExport(const char *,const char *);
void c2archiveDone(int reused,const char *path,const char *message);
const char *c2slotKey(int index);
