import SwiftUI
import UniformTypeIdentifiers
import Combine

func info(_ field:Int32)->String {String(cString:c2info(field))}
func flag(_ field:Int32)->Bool {c2flag(field) != 0}
private let chargeInk = adaptive(Midnight.rgb(0xff93b1),0.6,0.15,0.33)
var inks:[Color] { [Ink.voltage,Ink.current,traceInk,Ink.energy,chargeInk,Ink.input] }
let channels=["Voltage","Current","Power","Energy","Charge","Resistance"]
let units=["V","A","W","Wh","mAh","Ω"]
func num(_ n:Double,_ digits:Int=4)->String{n.isFinite ? String(format:"%.*f",digits,n) : "—"}
func clockText(_ milliseconds:Double)->String{
    let n=Int(milliseconds.rounded())
    return String(format:"%02d:%02d:%02d.%03d",n/3600000,n/60000%60,n/1000%60,n%1000)
}
@MainActor func exportPNG<V:View>(_ view:V,size:CGSize){
    let panel=NSSavePanel()
    panel.allowedContentTypes=[.png];panel.nameFieldStringValue="C2 Link.png"
    guard panel.runModal() == .OK,let url=panel.url else{return}
    let renderer=ImageRenderer(content:view.frame(width:size.width,height:size.height).background(surface).environment(\.meterTheme,colorTheme).environment(\.colorScheme,.dark))
    renderer.scale=2
    do{
        guard let image=renderer.cgImage,let data=NSBitmapImageRep(cgImage:image).representation(using:.png,properties:[:]) else{throw CocoaError(.fileWriteUnknown)}
        try data.write(to:url,options:.atomic)
    }catch{NSApp.presentError(error)}
}

@MainActor final class Lifecycle:NSObject,NSApplicationDelegate,ObservableObject {
    @Published var quit=false
    var showWindow:(()->Void)?
    private var queued=[URL]()
    var openFiles:(([URL])->Void)? {
        didSet {
            if let openFiles,!queued.isEmpty {
                let files=queued
                queued.removeAll()
                openFiles(files)
            }
        }
    }
    func application(_ application:NSApplication,open urls:[URL]){
        if let openFiles {openFiles(urls)} else {queued.append(contentsOf:urls)}
    }
    func applicationDidFinishLaunching(_ notification:Notification){DisconnectAlerts.shared.start();c2start()}
    func applicationShouldTerminate(_ sender:NSApplication)->NSApplication.TerminateReply {
        guard let showWindow else{return .terminateNow}
        showWindow()
        DispatchQueue.main.async{self.quit=true}
        return .terminateLater
    }
    func applicationWillTerminate(_ notification:Notification){c2finish()}
}
@MainActor final class PowerLabel:ObservableObject {
    @Published var text=""
}
private struct MenuReading:View {
    @ObservedObject var power:PowerLabel
    var body:some View{
        HStack{Image(systemName:"bolt.fill");if !power.text.isEmpty{Text(power.text).readingColumn(78)}}
    }
}
@MainActor final class Desk:ObservableObject {
    @Published var page:Int32=0
    var storageOrigin:Int32=0
    @Published var importMeter:ImportMeter?
    func openImport(_ meter:ImportMeter){
        importMeter=meter
        go(1)
    }
    var primaryPage:Int32{page==1 ? storageOrigin:page}
    @Published var status="Offline"
    let power=PowerLabel()
    private var heartbeat:AnyCancellable?
    private var cadence:TimeInterval=0
    init(){schedule(0.15)}
    private func schedule(_ interval:TimeInterval){
        guard interval != cadence else{return}
        cadence=interval
        heartbeat=Timer.publish(every:interval,tolerance:interval/10,on:.main,in:.common).autoconnect()
            .sink{[weak self] _ in self?.sync()}
    }
    @Published var usb=false
    @Published var opening=false
    @Published var problem=""
    var pending=[String:Snapshot]()
    var comparisons=[String:Snapshot]()
    var showMain:(()->Void)?
    @Published var csvReceipt:ImportReceipt?
    var libraryFocus:String?
    var showGraph:((String)->Void)?
    @Published var counterRequests=[String:Int]()
    var loadingName:(key:String,title:String)?
    func showRecording(_ path:String,counter:Int?=nil,title:String?=nil){
        let key=viewerKey(path)
        loadingName=title.map{(key,$0)}
        counterRequests[key]=counter
        showGraph?(key)
    }
    var serial:Int32=0
    var alarm=false,lowAlarm=false
    func go(_ n:Int32){c2action(n);sync()}
    func sync(){
        USBStatusLog.shared.observe(info(3))
        Synology.shared.tick(recordings:page==2)
        let p=c2page(),text=info(0),found=c2usb() != 0
        if c2flag(8) != serial,let handle=c2snapshot(){
            serial=c2flag(8)
            let path=info(23)
            let key=path.isEmpty ? UUID().uuidString : (CsvStore().recent.contains(path) ? viewerKey(path):"preview-"+UUID().uuidString)
            let file=Snapshot(handle)
            pending[key]=file
            showGraph?(key)
            Task{[weak self,weak file] in
                try? await Task.sleep(for:.seconds(10))
                if self?.pending[key] === file {self?.pending[key]=nil}
            }
        }
        if page != p {if p==1{storageOrigin=page}else{importMeter=nil};page=p}
        if status != text{status=text}
        if usb != found{usb=found}
        if opening != flag(11){opening=flag(11)}
        if problem.isEmpty && !info(7).isEmpty{problem=info(7);c2action(107)}
        let watts=c2power()
        let label=watts.isFinite ? num(watts,2)+" W":""
        if power.text != label{power.text=label}
        let limit=UserDefaults.standard.double(forKey:"limitW")
        let minimum=UserDefaults.standard.double(forKey:"lowCurrentA")
        // Keep the original alarm and live connection cadence even when minimized.
        let responsive=flag(1) || flag(2) || flag(12) || flag(13) || flag(19) || opening || c2busy() != 0 || minimum>0 || limit>0
        schedule(responsive ? 0.15:0.5)
        let low=minimum>0 && c2live() != 0 && abs(c2metric(0,1))<minimum
        let high=limit>0 && watts.isFinite && watts>=limit
        if (high && !alarm) || (low && !lowAlarm){NSSound.beep();NSApp.requestUserAttention(.informationalRequest)}
        alarm=high;lowAlarm=low
    }
}
@main struct C2App:App{
    @AppStorage("Appearance") var appearance=0
    var theme:ColorScheme?{appearance==1 ? .light:appearance==2 ? .dark:nil}
    @State private var mainVisible=false
    @NSApplicationDelegateAdaptor(Lifecycle.self) var lifecycle
    @StateObject var desk=Desk()
    @Environment(\.openWindow) var openWindow
    var body:some Scene{
        Window("C2 Link",id:"main"){
            Workspace(desk:desk,lifecycle:lifecycle).environment(\.meterTheme,colorTheme).preferredColorScheme(theme)
                .background(WindowActivity(visible:$mainVisible))
                .onChange(of:mainVisible){_,value in Synology.shared.visible=value;if value{Synology.shared.wake();desk.sync()}}
                .onDisappear{Synology.shared.visible=false}
                .onReceive(NotificationCenter.default.publisher(for:NSApplication.didBecomeActiveNotification)){_ in Synology.shared.wake()}
                .onReceive(NSWorkspace.shared.notificationCenter.publisher(for:NSWorkspace.didWakeNotification)){_ in Synology.shared.wake()}
                .onAppear{MergeStore.recover();Synology.shared.start();Synology.shared.visible=mainVisible;DisconnectAlerts.shared.openSync={openWindow(id:"main");desk.go(3);NSApp.activate()};desk.showGraph={openWindow(id:"viewer",value:$0)};lifecycle.showWindow={openWindow(id:"main");NSApp.activate()}
                    desk.showMain=lifecycle.showWindow
                    lifecycle.openFiles={desk.receiveCSVs($0,.preview)}
                }
        }.defaultSize(width:1010,height:820).windowToolbarStyle(.unifiedCompact(showsTitle:false))
        .commands{
            CommandGroup(replacing:.appSettings){
                Button("Settings…"){openWindow(id:"main");desk.go(3)}.keyboardShortcut(",")
            }
            CommandGroup(replacing:.newItem){
                Button("Open CSV (Preview)…"){openWindow(id:"main");desk.pickCSV(.preview)}.keyboardShortcut("o")
                Button("Compare Two CSVs…"){openWindow(id:"main");desk.pickCSV(.compare)}
                Divider()
                Button("Import CSV…"){openWindow(id:"main");desk.importCSV(open:false)}
                Button("Import & Open…"){openWindow(id:"main");desk.importCSV(open:true)}
            }
            CommandGroup(after:.sidebar){
                Button("Monitor"){desk.go(0)}.keyboardShortcut("1")
                Button("Recordings"){desk.go(2)}.keyboardShortcut("2")
                Button("Settings"){desk.go(3)}.keyboardShortcut("3")
                Button("USB Import…"){desk.go(1)}
                Button("Diagnostics"){desk.go(4)}
            }
        }
        WindowGroup("Recording",id:"viewer",for:String.self){ $key in
            if let key{ViewerHost(key:key,desk:desk).environmentObject(desk).environment(\.meterTheme,colorTheme).preferredColorScheme(theme)}
        }.defaultSize(width:1000,height:680).windowToolbarStyle(.unifiedCompact)
        WindowGroup("Power preview",for:[Recording].self){ $items in
            if let items {
                Comparison(rows:items,desk:desk).tint(actionInk).environment(\.meterTheme,colorTheme).preferredColorScheme(theme).padding().frame(minWidth:700,minHeight:380).modifier(CSVDrop(desk:desk))
            }
        }.defaultSize(width:840,height:460).restorationBehavior(.disabled)

        MenuBarExtra{
            Button("Show C2 Link"){openWindow(id:"main");NSApp.activate()}
            Text(desk.status)
            Button("Settings…"){openWindow(id:"main");desk.go(3);NSApp.activate()}
            Button("Quit C2 Link"){NSApp.terminate(nil)}
        }label:{
            MenuReading(power:desk.power)
        }
    }
}
struct SignalMeter:View{
    let db:Int
    var barsOnly=false
    private var quality:String{["Unavailable","Weak","Fair","Good","Strong"][bars]}
    private var hint:String{
        let age=c2signalAge()
        guard db != 0,age>=0 else{return "Waiting for a Bluetooth signal reading"}
        let stamp=Date(timeIntervalSinceNow:-age).formatted(date:.omitted,time:.standard)
        return "\(quality) · \(db) dBm · Measured at \(stamp)"+(bars==1 ? " · Move closer to the meter.":"")
    }
    var bars:Int{db==0 ? 0:db >= -60 ? 4:db >= -70 ? 3:db >= -80 ? 2:1}
    var body:some View{
        HStack(spacing:5){
            HStack(alignment:.bottom,spacing:2){
                ForEach(1...4,id:\.self){i in
                    RoundedRectangle(cornerRadius:1).fill(Color.primary.opacity(i<=bars ? 0.9:0.22)).frame(width:3,height:CGFloat(i*3))
                }
            }
            if !barsOnly && bars>0{Text(quality).font(.caption)}
            if !barsOnly{Text(db==0 ? "— dBm":"\(db) dBm").monospacedDigit().frame(width:db < -99 ? 66:58,alignment:.leading)}
        }.foregroundStyle(bars==1 ? AnyShapeStyle(Color.orange):AnyShapeStyle(TileInk.secondary))
         .fixedSize().help(hint).accessibilityLabel(hint)
    }
}
struct Workspace:View{
    @ObservedObject private var km=KMModel.shared
    @ObservedObject var desk:Desk
    @ObservedObject var lifecycle:Lifecycle
    @Environment(\.colorScheme) var scheme
    @Environment(\.accessibilityReduceMotion) var reduceMotion
    @State private var query=""
    @FocusState private var searchingSettings:Bool
    @State private var settingsWidth:CGFloat?
    @State var settingsPosition=ScrollPosition(edge:.top)
    @State var showUSB=false
    @State var showConnection=false
    @State var compact=false
    var navigation:Binding<Page>{
        Binding(get:{desk.primaryPage==0 ? .monitor : desk.primaryPage==2 ? .history : .details},
                set:{desk.go($0 == .monitor ? 0 : $0 == .history ? 2 : 3)})
    }
    var connection:some View{
        TimelineView(.periodic(from:.now,by:0.5)){_ in
            let saved=UserDefaults.standard.string(forKey:"LastWorkingMeter") != nil
            let linked=flag(2),scanning=flag(12),live=flag(13)
            let hasUSB = !km.routes.isEmpty || desk.usb
            let bluetooth=MeterPresentation(c2:desk.usb,km:!km.routes.isEmpty).bluetoothLabel(info(20))
            HStack(spacing:10){
                if hasUSB{
                    let usbName=km.routes.isEmpty ? "C2 USB" : desk.usb ? "C2 + KM USB":"KM003C USB"
                    Button{showUSB.toggle()}label:{
                        HStack(spacing:4){
                            Image(systemName:"cable.connector")
                            Text(compact ? (desk.usb && !km.routes.isEmpty ? "USB · 2":"USB · 1"):usbName)
                        }.lineLimit(1).fixedSize().foregroundStyle(Ink.efficiency).contentShape(Rectangle())
                    }.buttonStyle(.plain).accessibilityLabel(usbName+" · Show USB meters")
                    .help("View connected USB meters and import recordings")
                    .popover(isPresented:$showUSB){
                        VStack(alignment:.leading,spacing:12){
                            Text("USB meters").font(.headline).foregroundStyle(headingInk)
                            ForEach(MeterPresentation(c2:desk.usb,km:!km.routes.isEmpty).connected,id:\.self){meter in
                                Divider()
                                USBMeterRow(meter:meter){showUSB=false}
                            }
                        }.frame(width:340).padding(16).environmentObject(desk)
                    }.onDisappear{showUSB=false}
                    Divider().frame(height:14)
                }
                Button{showConnection.toggle()}label:{
                    HStack(spacing:5){
                        Circle().fill(bluetooth=="Connection failed" ? (hasUSB ? Color.secondary:Color.red):live && bluetooth=="Connected" ? Ink.efficiency : linked || scanning ? Color.orange : Color.secondary).frame(width:7,height:7)
                        Text(bluetooth=="Connection failed" ? (hasUSB ? (compact ? "BT offline":"C2 Pro BT · Offline") : (compact ? "C2 Pro BT failed":"C2 Pro · Connection failed")) : compact && live ? "C2 Pro" : hasUSB ? (compact ? "BT " : "C2 Pro BT · ")+bluetooth : bluetooth).lineLimit(1).fixedSize()
                        Image(systemName:"chevron.down")
                    }.contentShape(Rectangle())
                }.buttonStyle(.plain).help("C2 Pro Bluetooth · "+bluetooth).popover(isPresented:$showConnection){
                    TimelineView(.periodic(from:.now,by:0.35)){_ in
                        VStack(alignment:.leading,spacing:8){
                            Label("C2 Pro Bluetooth · "+info(20),systemImage:"dot.radiowaves.left.and.right").font(.headline)
                            let message=info(4)
                            if !message.isEmpty && message != info(20) && message != info(20)+"."{
                                Text(message).foregroundStyle(info(20)=="Failed" ? Color.orange:Color.primary).fixedSize(horizontal:false,vertical:true)
                            }
                            if hasUSB && !live{
                                Text("USB import works independently of C2 Pro Bluetooth.").font(.callout)
                            }
                            if !linked && !scanning && saved {
                                Divider()
                                Text("Saved meter").font(.callout).foregroundStyle(TileInk.secondary)
                                Text(UserDefaults.standard.string(forKey:"LastWorkingName") ?? "C2 Pro").bold()
                                Button("Reconnect"){showConnection=false;c2action(119)}.buttonStyle(.borderedProminent).disabled(!flag(3))
                                Button("Scan for another meter…"){showConnection=false;desk.go(0);c2action(103)}.disabled(!flag(3))
                            }
                            if flag(13){
                                Divider()
                                if compact{SignalMeter(db:Int(c2rssi()))}
                                Text(info(5))
                                if c2rssi() < -80{Text("Weak signal · Move closer to the meter").foregroundStyle(.orange)}
                                let firmware=info(29)
                                if !firmware.isEmpty{Text("Firmware "+firmware).lineLimit(2)}
                                let received=c2metric(10,0)
                                if received>0{
                                    let stamp=Date(timeIntervalSinceReferenceDate:received)
                                    Text("Last reading · "+stamp.formatted(date:.omitted,time:.standard))
                                        .monospacedDigit().help(stamp.formatted())
                                }
                                Text(info(22)).font(.callout).foregroundStyle(TileInk.secondary).monospacedDigit()
                                Button("Refresh",systemImage:"arrow.clockwise"){c2action(117)}.disabled(!flag(17))
                            }
                        }.padding(14).frame(width:270,alignment:.leading)
                    }
                }
                if live{SignalMeter(db:Int(c2rssi()),barsOnly:compact)}
                let action=live ? "Disconnect":linked || flag(19) ? "Cancel":scanning ? "Stop":saved ? (flag(20) ? "Retry":hasUSB ? "Connect":"Reconnect"):"Scan"
                Button{
                    showConnection=false
                    if linked{c2action(104)}
                    else if scanning{c2action(108)}
                    else if saved{c2action(119)}
                    else{desk.go(0);c2action(103)}
                }label:{
                    if compact && live{Image(systemName:"power").frame(width:22,height:22)}
                    else{Text(action)}
                }.accessibilityLabel(action).help(action).buttonStyle(.plain).lineLimit(1).fixedSize().disabled(!linked && !flag(3))
            }.font(.system(size:12,weight:.medium)).padding(.horizontal,12).frame(minHeight:30).glassCapsule().fixedSize()
        }
    }
    var body:some View{
        Group{
            switch desk.page{
            case 1:ScrollView{DevicePage(requested:$desk.importMeter){desk.go(desk.storageOrigin)}}
            case 2:Library()
            case 3:
                VStack(alignment:.leading,spacing:2){
                    HStack{
                        Button("Search settings",systemImage:"magnifyingglass"){searchingSettings=true}
                            .labelStyle(.iconOnly).buttonStyle(.plain).keyboardShortcut("f")
                            .help("Search settings (⌘F)").foregroundStyle(TileInk.secondary)
                        TextField("Search settings",text:$query).textFieldStyle(.plain)
                            .focused($searchingSettings)
                            .onExitCommand{query=""}
                        if !query.isEmpty{
                            Button("Clear search",systemImage:"xmark.circle.fill"){query=""}
                                .labelStyle(.iconOnly).buttonStyle(.plain)
                        }
                        Divider().frame(height:16)
                        HStack(spacing:8) {
                            Button("Expand All"){SettingsSearch.setAll(true)}
                            Button("Collapse All"){SettingsSearch.setAll(false)}
                        }.buttonStyle(SettingsActionStyle())
                        .disabled(!query.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty)
                    }.padding(10).background(TileInk.raised,in:RoundedRectangle(cornerRadius:10))
                        .padding(.horizontal,12).padding(.top,8)
                        .frame(maxWidth:settingsWidth)
                    ScrollView{
                        Preferences(search:SettingsSearch(query:query.trimmingCharacters(in:.whitespacesAndNewlines)))
                            .onGeometryChange(for:CGFloat.self){$0.size.width}action:{settingsWidth=$0}
                    }.scrollPosition($settingsPosition)
                     .defaultScrollAnchor(.top,for:.sizeChanges)
                     .onChange(of:query){settingsPosition.scrollTo(edge:.top)}
                }.frame(maxWidth:.infinity)
            case 4:ScrollView{Diagnostics().padding(12)}
            default:MonitorPage()
            }
        }.frame(minWidth:860,maxWidth:.infinity,minHeight:610,maxHeight:.infinity,alignment:.top)
        .clipped()
        .foregroundStyle(TileInk.primary).tint(actionInk)
        .background((scheme == .dark ? Midnight.window : Color(nsColor:.windowBackgroundColor)).ignoresSafeArea())
        .environmentObject(desk)
        .task{await km.monitor()}
        .onGeometryChange(for:Bool.self){$0.size.width<1170}action:{compact=$0}
        .toolbarBackground(scheme == .dark ? Midnight.window : Color(nsColor:.windowBackgroundColor),for:.windowToolbar)
        .toolbarBackgroundVisibility(.visible,for:.windowToolbar)
        .toolbar{
                ToolbarItem(placement:.navigation){
                    HStack(spacing:6){
                        Image(nsImage:NSApplication.shared.applicationIconImage).resizable().scaledToFit().frame(width:26,height:26)
                        Text("C2 Link").font(.system(size:13,weight:.semibold))
                        if !compact{Text((km.routes.isEmpty ? "C2 Pro" : desk.usb || flag(13) ? "C2 Pro + KM003C" : "KM003C")+" · v"+(Bundle.main.object(forInfoDictionaryKey:"CFBundleShortVersionString") as? String ?? "—")).font(.system(size:11)).foregroundStyle(TileInk.secondary)}
                        if desk.opening{ProgressView().controlSize(.small)}
                    }.fixedSize()
                }.sharedBackgroundVisibility(.hidden)
                ToolbarItem(placement:.principal){MeterNavigation(selected:navigation,compact:compact)}.sharedBackgroundVisibility(.hidden)
                ToolbarItem(placement:.primaryAction){connection}.sharedBackgroundVisibility(.hidden)
        }.transaction{if reduceMotion{$0.disablesAnimations=true}}
        .modifier(CSVDrop(desk:desk))
        .alert("Quit C2 Link?",isPresented:$lifecycle.quit){
            Button("Cancel",role:.cancel){NSApp.reply(toApplicationShouldTerminate:false)}
            Button("Quit",role:.destructive){c2action(116);NSApp.reply(toApplicationShouldTerminate:!flag(16))}
        }message:{
            Text("Monitoring will stop and open CSVs will close."+(flag(10) ? " Export first to keep unsaved readings.":"")+(c2busy()==1 ? " The USB transfer will be cancelled.":""))
        }
        .alert("C2 Link",isPresented:Binding(get:{!desk.problem.isEmpty},set:{_ in desk.problem=""})){Button("OK"){desk.problem=""}}message:{Text(desk.problem)}
    }
}
// Keep the user-facing C2 status separate from the full device report.
@MainActor final class USBStatusLog:ObservableObject{
    static let shared=USBStatusLog()
    @Published var entries=[String]()
    private var previous=""
    func observe(_ message:String){
        guard !message.isEmpty,message != previous else{return}
        previous=message
        let line=Date.now.formatted(date:.omitted,time:.standard)+" · "+message
        if message.hasPrefix("Downloading slot"),entries.first?.contains(" · Downloading slot")==true{
            entries[0]=line
        }else{
            entries.insert(line,at:0)
            if entries.count>100{entries.removeLast()}
        }
    }
}

struct DiagnosticPreview:View{
    let lines:String
    var usb=false
    let clear:()->Void
    @State private var frozen:String?
    @State private var filter=LogFilter.all
    @State private var wrap=true
    @State private var logHeight:CGFloat=38
    var body:some View{
        VStack(alignment:.leading,spacing:8){
            HStack{
                Picker("Events",selection:$filter){
                    ForEach(LogFilter.allCases,id:\.self){item in Text(item.rawValue).tag(item)}
                }.pickerStyle(.segmented).frame(width:280)
                Spacer()
                Toggle("Wrap lines",isOn:$wrap).toggleStyle(.checkbox)
                Button(frozen == nil ? "Freeze view":"Resume view"){
                    frozen=frozen == nil ? lines:nil
                }.help("Only freezes the preview. Logging and exports continue.")
                Button("Clear log"){frozen=nil;clear()}
            }
            preview(frozen ?? lines)
        }
    }
    private func preview(_ lines:String)->some View{
        let rows=lines.split(separator:"\n").map{usb ? LogPreviewRow(usb:$0):LogPreviewRow($0)}.filter{filter == .all || $0.category==filter}
        let showSignal=rows.contains{$0.hasSignal}
        return ScrollView(wrap ? .vertical:[.horizontal,.vertical]){
            VStack(alignment:.leading,spacing:5){
                if rows.isEmpty{Text(lines.isEmpty ? "Waiting for events…":"No matches in the current preview.")}
                ForEach(rows.indices,id:\.self){i in
                    let row=rows[i]
                    HStack(alignment:.top,spacing:12){
                        Text(row.elapsed).frame(minWidth:86,alignment:.leading)
                        if showSignal{Text(row.hasSignal ? row.signal:"—").frame(width:194,alignment:.leading)}
                        Text(row.event).fontWeight(row.category == .all ? .regular:.semibold)
                            .fixedSize(horizontal:!wrap,vertical:true)
                    }
                }
            }.font(.system(size:12,design:.monospaced)).foregroundStyle(TileInk.primary)
             .textSelection(.enabled).padding(8).frame(maxWidth:.infinity,alignment:.leading)
             .onGeometryChange(for:CGFloat.self){min(190,max(34,$0.size.height.rounded(.up)))}action:{logHeight=$0}
        }.frame(height:logHeight).background(Color.primary.opacity(0.05),in:RoundedRectangle(cornerRadius:8))
    }
}

struct Diagnostics:View{
    var includeUSB=true
    @State private var feedback=""
    @AppStorage("BluetoothLogExpanded") private var logExpanded=true
    private var bluetoothLog:some View {
        DisclosureGroup(isExpanded:$logExpanded){
            VStack(alignment:.leading,spacing:10){
                if logExpanded{
                    let counters=info(26).split(separator:"\n")
                    HStack(alignment:.top,spacing:24){
                        ForEach(counters.indices,id:\.self){i in
                            VStack(alignment:.leading,spacing:3){
                                Text(i==0 ? "Activity":"Interruptions and errors").font(.caption.bold()).foregroundStyle(TileInk.secondary)
                                Text(String(counters[i])).monospacedDigit().fixedSize(horizontal:false,vertical:true)
                            }
                        }
                        Spacer(minLength:0)
                    }
                    DiagnosticPreview(lines:info(27)){c2action(120);feedback="Log cleared"}
                    Text("Newest first · Preview shows up to 80 events. Reports include up to 4,096 events since launch or Clear log. No device IDs, payloads or electrical readings. Clear before reproducing a drop, then save the report.")
                        .font(.callout).foregroundStyle(TileInk.secondary).fixedSize(horizontal:false,vertical:true)
                }
            }.padding(.top,8)
        }label:{
            SettingsText("Bluetooth log").bold()
        }.card(verticalPadding:12)
    }
    private func saveReport(){
        let snapshot=info(28)
        let panel=NSSavePanel()
        panel.allowedContentTypes=[.plainText]
        panel.nameFieldStringValue="C2-Link-Bluetooth.txt"
        panel.begin{result in
            guard result == .OK,let url=panel.url else{return}
            do{try snapshot.write(to:url,atomically:true,encoding:.utf8);feedback="Report saved"}
            catch{feedback="Could not save the report. Check the destination."}
        }
    }
    var body:some View{
        SettingsSection(title:"Diagnostics",icon:"wrench.and.screwdriver"){
            if includeUSB{KMDiagnostics()}
            Group{
                TimelineView(.periodic(from:.now,by:1)){_ in
                    VStack(alignment:.leading,spacing:10){
                        let state=info(20), detail=info(4), signal=info(5)
                        HStack{
                            if state=="Failed"{Circle().fill(.red).frame(width:8,height:8)}
                            Text(diagnosticTitle(state,detail:detail)).bold()
                            if signal.contains("dBm"){Text(signal).foregroundStyle(TileInk.secondary)}
                            Spacer()
                            Button("Copy report"){
                                let report=info(28)
                                NSPasteboard.general.clearContents()
                                feedback=NSPasteboard.general.setString(report,forType:.string) ? "Report copied":"Copy failed"
                            }.buttonStyle(.borderedProminent)
                            Button("Save report…"){saveReport()}
                        }
                        Text(state=="Failed" && detail.hasPrefix("Connection timed out. ") ? String(detail.dropFirst("Connection timed out. ".count)):detail)
                        Text(info(25)).monospacedDigit().foregroundStyle(TileInk.secondary)
                        bluetoothLog
                        if !feedback.isEmpty{Text(feedback).foregroundStyle(actionInk)}
                    }.padding(.top,8)
                }
            }
            if includeUSB{Divider();C2USBDiagnostics()}
        }
    }
}


struct C2USBDiagnostics:View {
    @ObservedObject private var history=USBStatusLog.shared
    var body:some View {
        DisclosureGroup("C2 Pro · USB diagnostics"){
            TimelineView(.periodic(from:.now,by:0.5)){_ in
                let busy=c2busy() != 0
                VStack(alignment:.leading,spacing:10){
                    Text(info(3))
                    if !busy && flag(9){Text(info(8)).monospacedDigit()}
                    HStack{
                        Button(busy ? "Cancel transfer":"Scan USB only"){c2action(busy ? 11:40)}
                        Button("Copy USB report"){c2action(42)}.disabled(!flag(9))
                        Button("Save USB report…"){c2action(41)}.disabled(!flag(9))
                    }
                    DiagnosticPreview(lines:history.entries.joined(separator:"\n"),usb:true){history.entries=[]}
                    Text("Recent status changes · Clearing the preview keeps the USB report.").font(.callout).foregroundStyle(TileInk.secondary)
                    Text("Save before scanning. USB reports include USB identifiers and omit sample values.").foregroundStyle(TileInk.secondary)
                }.frame(maxWidth:.infinity,alignment:.leading).padding(.top,8)
            }
        }
    }
}
