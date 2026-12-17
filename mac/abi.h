// Minimal declarations only for the Linux cross-build. Use Apple's SDK on macOS.
typedef signed char BOOL;
#define YES ((BOOL)1)
#define NO ((BOOL)0)
#define nil ((id)0)
typedef unsigned long NSUInteger;
typedef long NSInteger;
typedef struct {double x,y;} NSPoint;
typedef struct {NSPoint origin; struct {double width,height;} size;} NSRect;
#define NSMakeRect(x,y,w,h) ((NSRect){{x,y},{w,h}})
#define NSMakePoint(x,y) ((NSPoint){x,y})
@protocol NSApplicationDelegate @end
@protocol CBCentralManagerDelegate @end
@protocol CBPeripheralDelegate @end
@interface NSObject {Class isa;}
+(id)alloc; +(id)new; -(id)init; -(id)retain; -(oneway void)release; -(BOOL)isEqual:(id)o;
@end
@interface NSString:NSObject
+(id)stringWithFormat:(NSString*)fmt,...;
-(BOOL)containsString:(id)s; -(id)uppercaseString;
@end
@interface NSArray:NSObject
+(id)arrayWithObjects:(const id*)objects count:(NSUInteger)n;
-(NSUInteger)count; -(id)objectAtIndex:(NSUInteger)n; -(BOOL)containsObject:(id)x;
@end
@interface NSMutableArray:NSArray
-(void)addObject:(id)x; -(void)removeAllObjects;
@end
@interface NSData:NSObject
+(id)dataWithBytes:(const void*)b length:(NSUInteger)l; -(NSUInteger)length; -(const void*)bytes;
@end
@interface NSDate:NSObject
+(double)timeIntervalSinceReferenceDate;
@end
@interface NSTimer:NSObject
+(id)scheduledTimerWithTimeInterval:(double)t target:(id)o selector:(SEL)s userInfo:(id)u repeats:(BOOL)b;
@end
@interface NSURL:NSObject @end
@interface NSError:NSObject
-(id)localizedDescription;
@end
@interface NSNotification:NSObject @end
@interface NSApplication:NSObject
+(id)sharedApplication; -(BOOL)setActivationPolicy:(NSInteger)p; -(void)setDelegate:(id)o; -(void)run; -(void)activateIgnoringOtherApps:(BOOL)b; -(void)setMainMenu:(id)m;
@end
@interface NSMenu:NSObject
-(void)addItem:(id)i; -(id)addItemWithTitle:(id)t action:(SEL)a keyEquivalent:(id)k;
@end
@interface NSMenuItem:NSObject
-(void)setSubmenu:(id)m;
@end
@interface NSWindow:NSObject
-(id)initWithContentRect:(NSRect)r styleMask:(NSUInteger)m backing:(NSUInteger)b defer:(BOOL)d;
-(void)setTitle:(id)t; -(void)center;-(void)makeKeyAndOrderFront:(id)o;-(id)contentView;-(void)setBackgroundColor:(id)c;
@end
@interface NSView:NSObject
-(id)initWithFrame:(NSRect)f;-(void)setNeedsDisplay:(BOOL)b;-(void)addSubview:(id)v;
@end
@interface NSColor:NSObject
+(id)colorWithSRGBRed:(double)r green:(double)g blue:(double)b alpha:(double)a;-(void)setStroke;
@end
@interface NSBezierPath:NSObject
+(id)bezierPath;-(void)moveToPoint:(NSPoint)p;-(void)lineToPoint:(NSPoint)p;-(void)setLineWidth:(double)w;-(void)stroke;
@end
@interface NSFont:NSObject
+(id)monospacedDigitSystemFontOfSize:(double)s weight:(double)w;+(id)systemFontOfSize:(double)s weight:(double)w;
@end
@interface NSTextField:NSView
+(id)labelWithString:(id)s;-(void)setFrame:(NSRect)f;-(void)setStringValue:(id)s;-(void)setTextColor:(id)c;-(void)setFont:(id)f;
@end
@interface NSButton:NSView
+(id)buttonWithTitle:(id)t target:(id)o action:(SEL)s;-(void)setFrame:(NSRect)f;-(void)setEnabled:(BOOL)b;-(void)setTitle:(id)t;
@end
@interface NSPopUpButton:NSButton
-(id)initWithFrame:(NSRect)r pullsDown:(BOOL)b;-(void)removeAllItems;-(void)addItemWithTitle:(id)t;-(NSInteger)indexOfSelectedItem;
@end
@interface CBUUID:NSObject
+(id)UUIDWithString:(id)s;
@end
@interface CBCharacteristic:NSObject
-(NSUInteger)properties;-(BOOL)isNotifying;-(NSData*)value;
@end
@interface CBService:NSObject
-(NSArray*)characteristics;-(id)UUID;
@end
@interface CBPeripheral:NSObject
-(void)setDelegate:(id)o;-(NSString*)name;-(NSArray*)services;-(void)discoverServices:(id)s;-(void)discoverCharacteristics:(id)a forService:(id)s;-(void)setNotifyValue:(BOOL)b forCharacteristic:(id)c;-(void)writeValue:(id)d forCharacteristic:(id)c type:(NSInteger)t;
@end
@interface NSDictionary:NSObject
-(id)objectForKey:(id)k;
@end
@interface NSNumber:NSObject
-(int)intValue;
@end
@interface CBCentralManager:NSObject
-(id)initWithDelegate:(id)o queue:(void*)q;-(NSInteger)state;-(void)scanForPeripheralsWithServices:(id)s options:(id)o;-(void)stopScan;-(void)connectPeripheral:(id)p options:(id)o;-(void)cancelPeripheralConnection:(id)p;
@end
typedef struct {double width,height;} NSSize;
@interface NSWindow (Sizes)
-(void)setContentMinSize:(NSSize)s;
-(void)setDelegate:(id)d;
-(BOOL)setFrameAutosaveName:(id)name;
@end
@interface NSView (Area)
-(NSRect)bounds;
-(void)setFrame:(NSRect)r;
@end
@interface NSColor (Fill)
-(void)setFill;
@end
@interface NSBezierPath (Fill)
+(id)bezierPathWithRoundedRect:(NSRect)r xRadius:(double)x yRadius:(double)y;
-(void)fill;
@end
@interface NSString (Draw)
-(void)drawAtPoint:(NSPoint)p withAttributes:(NSDictionary*)d;
-(NSSize)sizeWithAttributes:(NSDictionary*)d;
+(instancetype)stringWithUTF8String:(const char*)s;
@end
@interface NSDictionary (Labels)
+(instancetype)dictionaryWithObjects:(const id[])objects forKeys:(const id[])keys count:(NSUInteger)cnt;
@end
@interface NSButton (Options)
+(instancetype)checkboxWithTitle:(id)t target:(id)o action:(SEL)s;
-(void)setState:(NSInteger)i;
-(NSInteger)state;
-(void)setContentTintColor:(NSColor*)c;
@end
@interface NSUserDefaults:NSObject
+(instancetype)standardUserDefaults;
-(void)setObject:(id)o forKey:(id)k;
-(id)stringForKey:(id)k;
-(BOOL)boolForKey:(id)k;
-(void)setBool:(BOOL)b forKey:(id)k;
@end
@interface CBPeripheral (Remember)
-(id)identifier;
@end
@interface NSObject (UID)
-(NSString*)UUIDString;
@end
@interface NSURL (Write)
-(const char*)fileSystemRepresentation;
@end
@interface NSSavePanel:NSObject
+(instancetype)savePanel;
-(void)setNameFieldStringValue:(NSString*)name;
-(void)setAllowedFileTypes:(NSArray*)types;
-(NSInteger)runModal;
-(NSURL*)URL;
@end
@interface NSRunLoop:NSObject
+(instancetype)mainRunLoop;
-(void)addTimer:(NSTimer*)t forMode:(NSString*)m;
@end
@interface NSPopUpButton (Selection)
-(void)selectItemAtIndex:(NSInteger)i;
@end
@interface NSAttributedString:NSObject
-(instancetype)initWithString:(NSString*)s attributes:(NSDictionary*)a;
@end
@interface NSButton (LabelColor)
-(void)setAttributedTitle:(NSAttributedString*)s;
@end
@interface NSUserDefaults (Rate)
-(NSInteger)integerForKey:(NSString*)k;
-(void)setInteger:(NSInteger)i forKey:(NSString*)k;
@end
@interface NSButton (Rate)
-(void)setTarget:(id)t;
-(void)setAction:(SEL)a;
@end
@interface NSButton (C2Toggle)
-(void)setTransparent:(BOOL)b;
-(void)performClick:(id)sender;
-(void)setAccessibilityLabel:(NSString*)s;
@end
@interface NSView (C2AX)
-(void)setAccessibilityElement:(BOOL)b;
@end
@interface CBPeripheral (Signal)
-(void)readRSSI;
-(NSInteger)state;
@end
@interface NSApplication (Exit)
-(void)terminate:(id)sender;
@end
@interface NSAlert:NSObject
-(void)setMessageText:(NSString*)title;
-(void)setInformativeText:(NSString*)message;
-(NSButton*)addButtonWithTitle:(NSString*)title;
-(NSInteger)runModal;
@end
@interface NSView (Visibility)
-(void)setHidden:(BOOL)flag;
-(NSPoint)convertPoint:(NSPoint)p fromView:(NSView*)view;
@end
@interface NSWindow (Pointer)
-(NSPoint)mouseLocationOutsideOfEventStream;
@end
@interface NSEvent:NSObject
-(NSPoint)locationInWindow;
-(NSUInteger)modifierFlags;
-(double)scrollingDeltaY;
@end
@interface NSOpenPanel:NSSavePanel
+(instancetype)openPanel;
@end
@interface NSURL (Paths)
-(NSString*)path;
@end
@interface NSString (Paths)
-(NSString*)lastPathComponent;
-(const char*)fileSystemRepresentation;
-(NSString*)stringByDeletingPathExtension;
@end
@interface NSUserDefaults (Recent)
-(NSArray*)arrayForKey:(id)key;
@end
@interface NSData (USBSave)
-(BOOL)writeToURL:(NSURL*)url atomically:(BOOL)useAuxiliaryFile;
@end
@interface NSEvent (Viewer)
-(double)scrollingDeltaX;-(double)magnification;-(NSString*)charactersIgnoringModifiers;
@end
@interface NSString (Viewer)
-(const char*)UTF8String;
@end
@interface NSWindow (Focus)
-(BOOL)makeFirstResponder:(id)target;
@end
@interface NSTextField (Limits)
-(NSString*)stringValue;-(void)setPlaceholderString:(NSString*)text;
@end
@interface NSAlert (Limits)
-(void)setAccessoryView:(NSView*)v;
@end
