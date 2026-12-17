# WorkManager is initialized by Glance before Home starts. Room resolves its
# generated implementation by name and constructs it reflectively.
-keep class androidx.work.impl.WorkDatabase { *; }
-keep class androidx.work.impl.WorkDatabase_Impl { *; }
-keep class app.c2link.monitor.MonitorModel { public <init>(); }
-keepnames class app.c2link.monitor.PowerWidget
-keep class app.c2link.monitor.MeterWidget { *; }
-keep class app.c2link.monitor.MeterTile { *; }
