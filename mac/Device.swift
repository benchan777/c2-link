import SwiftUI
import CryptoKit

@_cdecl("archiveSlot")
public func archiveSlot(_ bytes:UnsafeRawPointer,_ length:UInt,_ slot:Int32)->UnsafeMutableRawPointer?{
    do {
        let data=Data(bytes:bytes,count:Int(length))
        func imported(_ path:String)->UnsafeMutableRawPointer {
            let prefs=UserDefaults.standard
            if !(prefs.stringArray(forKey:"C2RecentCSV") ?? []).contains(path){
                let key="c2sync.file."+Data(path.utf8).fingerprint
                // Force a content scan even when the Mac retained the old CSV.
                prefs.removeObject(forKey:key)
                prefs.set(CsvStore.stamp(path),forKey:key+".import")
            }
            return Unmanaged.passRetained(path as NSString).toOpaque()
        }
        let hash=SHA256.hash(data:data).prefix(12).map{String(format:"%02x",$0)}.joined()
        if let existing=UserDefaults.standard.string(forKey:"c2sync.usb."+hash),
           FileManager.default.fileExists(atPath:existing),
           (try? Data(contentsOf:URL(fileURLWithPath:existing)))==data {
            return imported(existing)
        }
        let folder=try FileManager.default.url(for:.applicationSupportDirectory,in:.userDomainMask,appropriateFor:nil,create:true).appendingPathComponent("C2 Link/Recordings")
        try FileManager.default.createDirectory(at:folder,withIntermediateDirectories:true)
        let url=folder.appendingPathComponent("USB Slot \(slot) • \(hash).csv")
        if FileManager.default.fileExists(atPath:url.path){
            guard try Data(contentsOf:url)==data else{return nil}
        }else{try data.write(to:url,options:.atomic)}
        UserDefaults.standard.set(url.path,forKey:"c2sync.usb."+hash)
        return imported(url.path)
    }catch{return nil}
}

struct MeterImportButton:View {
    var compact=false
    var body:some View{
        Button("USB Import…",systemImage:"square.and.arrow.down"){c2action(1)}
            .fixedSize()
            .help("Read saved recordings from a C2 Pro or POWER-Z KM003C over USB.")
    }
}

struct DevicePage:View {
    @Binding var requested:ImportMeter?
    let back:()->Void
    @ObservedObject private var km=KMModel.shared
    private func duration(_ ms:Double)->String{
        let seconds=Int(ms/1000)
        if seconds>=3600{return String(format:"%dh %02dm %02ds",seconds/3600,seconds/60%60,seconds%60)}
        if seconds>=60{return String(format:"%dm %02ds",seconds/60,seconds%60)}
        return String(format:"%.3g s",ms/1000)
    }
    var body:some View {
        TimelineView(.periodic(from:.now,by:0.4)){_ in
            let busy=c2busy() != 0
            let meters=MeterPresentation(c2:c2usb() != 0,km:!km.routes.isEmpty)
            let selected=meters.selected(requested,c2Busy:busy,kmBusy:km.busy)
            VStack(alignment:.leading,spacing:20){
                HStack{
                    Button("Back",systemImage:"chevron.left",action:back).disabled(busy)
                    Label("Import meter recordings",systemImage:"square.and.arrow.down").font(.title2.bold())
                    Spacer()
                    Picker("Meter",selection:Binding(get:{selected},set:{requested=$0})){
                        Text("C2 Pro").tag(ImportMeter.c2)
                        Text("KM003C").tag(ImportMeter.km)
                    }.pickerStyle(.segmented).frame(width:245).disabled(selected == .c2 ? busy && !km.busy : km.busy && !busy)
                }
                if selected == .km {
                    KMPanel()
                } else {
                    VStack(alignment:.leading,spacing:12){
                        HStack {
                            Label("Alientek C2 Pro · USB",systemImage:"cable.connector").font(.headline)
                            Spacer()
                            Button(busy ? "Cancel":"Check slots"){c2action(busy ? 11:10)}.buttonStyle(.glassProminent)
                        }
                        if USBInventory.slots.empty {
                            VStack(spacing:10){
                                Image(systemName:"tray").font(.largeTitle).foregroundStyle(TileInk.secondary)
                                Text("No recordings stored on this meter.").font(.headline)
                            }.frame(maxWidth:.infinity).padding(.vertical,28)
                            if info(3) != "No saved recordings found."{Text(info(3)).foregroundStyle(TileInk.secondary)}
                        }else{
                            HStack{
                                if busy{ProgressView().controlSize(.small)}
                                Text(info(3)).foregroundStyle(TileInk.secondary).lineLimit(2).help(info(3))
                            }.frame(height:36)
                        }
                        if c2device(0,0)>0 || c2device(1,0)>0 {
                            ForEach(0..<2,id:\.self){i in
                                let slot=Int32(i)
                                let count=c2device(slot,0)
                                let period=c2device(slot,1)
                                Group {
                                    HStack{
                                        VStack(alignment:.leading,spacing:8){
                                            Text("Slot \(i+1)").font(.headline)
                                            if count>0{
                                                Text(String(format:"Meter totals    %.6f Wh   ·   %.3f mAh",c2device(slot,2),c2device(slot,3))).font(.title2.bold())
                                                Text(Int(count).formatted()+" samples   ·   "+duration((count-1)*period)+String(format:"   ·   %.3g SPS",1000/max(1,period)))
                                                if c2flag(21)==slot+1{Label("Already imported · Verified",systemImage:"checkmark.circle").foregroundStyle(Ink.efficiency)}
                                            }else{Label(c2usb()==0 ? "Connect the meter via USB" : busy ? "Checking…" : "No recording listed",systemImage:"tray").foregroundStyle(TileInk.secondary)}
                                        }.monospacedDigit()
                                        Spacer()
                                        if count>0{
                                            Button("Save CSV…"){c2action(12+2*slot)}
                                            Button("Import & Open"){c2action(13+2*slot)}.buttonStyle(.glassProminent)
                                        }
                                    }.card(tint:count>0 ? actionInk:.clear).disabled(busy)
                                }
                            }
                            Text("Meter totals may differ from totals calculated from the downloaded samples. Imports are stored locally and included in optional sync. Identical samples from the same slot reuse the saved file. Both originals stay on the meter.").foregroundStyle(TileInk.secondary)
                        }
                    }.card(tint:actionInk)
                }
                Spacer()
            }.padding(12)
        }
    }
}
struct SettingsSummary:View {
    let title:String
    let value:String
    var body:some View {
        switch title {
        case "USB meters", "Diagnostics", "Connection":
            TimelineView(.periodic(from:.now,by:1)){_ in
                if title == "USB meters" {
                    let meters = [c2usb() != 0 ? "C2 Pro":nil, KMModel.shared.routes.isEmpty ? nil:"KM003C"].compactMap{$0}
                    Text(meters.isEmpty ? "Disconnected":meters.joined(separator:" + ")+" connected")
                } else if title == "Diagnostics" {
                    Text("Bluetooth · "+diagnosticTitle(info(20),detail:info(4)))
                } else {
                    Text(value+" · "+requestedRate(c2metric(7,9)))
                }
            }
        default: Text(value)
        }
    }
}

private struct AlertThresholdRow:View {
    let title:String
    let hint:String
    @Binding var active:Double
    @Binding var saved:Double
    private var threshold:AlertThreshold { AlertThreshold(active:active,saved:saved) }
    private func update(_ change:(inout AlertThreshold)->Void){
        var value=threshold
        change(&value)
        saved=value.saved
        active=value.active
    }
    var body:some View {
        HStack(spacing:12){
            SettingTitle(title,hint)
            Spacer()
            TextField(title,value:Binding(get:{threshold.displayed},set:{n in update{$0.edit(n)}}),format:.number)
                .frame(width:116).accessibilityLabel(title+" threshold")
                .help("Enter a positive threshold. Zero turns the alert off. The switch restores the last positive value.")
            Toggle(title,isOn:Binding(get:{threshold.enabled},set:{on in update{$0.setEnabled(on)}}))
                .labelsHidden().controlSize(.small).accessibilityLabel(title+" alert")
        }
    }
}

struct Preferences:View {
    @AppStorage("lowCurrentA") var lowCurrent=0.0
    @AppStorage("savedLimitW") private var savedPower=20.0
    @AppStorage("savedLowCurrentA") private var savedCurrent=0.1
    @State private var previousAlerts:(Double,Double,Double,Double)?
    @State private var previousConnection:(Bool,Bool)?
    private func connectionPolicy(_ launchDisabled:Bool,_ retryDisabled:Bool){
        if manual != launchDisabled{c2action(102)}
        if noRetry != retryDisabled{c2action(31)}
    }
    @AppStorage("limitW") var limit=0.0
    @AppStorage("DisableReconnect") var manual=false
    @AppStorage("SkipArchive") var temporary=false
    @AppStorage("NoRetry") var noRetry=false
    @AppStorage("USBManual") var usbManual=false
    @AppStorage("Appearance") var appearance=0
    @State private var clearing=false
    @State private var cacheStatus=""
    @State private var usage:String?
    @State private var localUsage=""

    private func clearPreviews(){
        clearing=true
        cacheStatus="Clearing…"
        Task{
            let count=await PreviewCache.shared.clear()
            cacheStatus=count==0 ? "Cache empty":count==1 ? "1 preview cleared":"\(count) previews cleared"
            usage=await PreviewCache.shared.usage()
            clearing=false
        }
    }
    private func preference(_ title:String,_ hint:String,isOn:Binding<Bool>)->some View{
        HStack{
            SettingsText(title)
            Spacer()
            Toggle(title,isOn:isOn).labelsHidden().accessibilityLabel(title).controlSize(.small)
        }.help(hint)
    }
    private var storage:some View{
        SettingsSection(title:"Storage",icon:"internaldrive",summary:localUsage.isEmpty ? "Local recordings":localUsage){
            HStack{
                SettingTitle("Recording previews",usage ?? "No cached previews").help("Clearing previews keeps recordings and sync settings.")
                Spacer()
                Text(cacheStatus).font(.caption).foregroundStyle(TileInk.secondary)
                Button("Clear Cache",action:clearPreviews).buttonStyle(SettingsActionStyle()).disabled(clearing || usage==nil)
                    .help("Previews will be rebuilt when you open Recordings.")
            }
            Divider()
            HStack{
                SettingTitle("Save continuous sessions locally","Applies to new sessions with idle detection off. Automatic and manual recordings are saved separately.")
                Spacer()
                Toggle("Keep local CSV",isOn:Binding(get:{!temporary},set:{temporary = !$0})).labelsHidden().controlSize(.small)
            }
            Divider()
            HStack{
                SettingTitle("Local recordings",localUsage)
                Spacer()
                Button("Show in Finder"){
                    let root=FileManager.default.urls(for:.applicationSupportDirectory,in:.userDomainMask)[0]
                    let folder=root.appendingPathComponent("C2 Link")
                    NSWorkspace.shared.open(FileManager.default.fileExists(atPath:folder.path) ? folder:root)
                }.buttonStyle(SettingsActionStyle())
            }
        }.task{
            localUsage=await PreviewCache.shared.localUsage()
            usage=await PreviewCache.shared.usage()
        }
    }
    private var connection:some View{
        SettingsSection(title:"Connection",icon:"antenna.radiowaves.left.and.right",summary:noRetry ? "Manual reconnect":"Automatic reconnect",options:{
                MoreActions(title:"Connection options"){
                Button("Restore connection defaults"){
                    previousConnection=(manual,noRetry)
                    connectionPolicy(false,false)
                }.help("Enable automatic connection and reconnection. Leave notifications and sample rate unchanged.")
                if let old=previousConnection{
                    Button("Undo connection reset"){connectionPolicy(old.0,old.1);previousConnection=nil}
                }
            }
            }){
            preference("Connect to the saved meter on launch","Look for the last working C2 Pro when Bluetooth becomes available.",isOn:Binding(get:{!manual},set:{_ in c2action(102)}))
            Divider()
            preference("Automatically reconnect","Keep the recording open while retrying the same meter after signal loss.",isOn:Binding(get:{!noRetry},set:{_ in c2action(31)}))
            Divider()
            DisconnectPreference()
            Divider()
            HStack{
                TimelineView(.periodic(from:.now,by:1)){_ in
                    SettingTitle("Sample rate",requestedRate(c2metric(7,9))+" requested · "+receivedRateText())
                }
                Spacer()
                RatePicker()
            }.help("Received rate uses up to five seconds of consecutive Bluetooth readings.")
        }
    }
    private var alertSummary:String {
        let active=[limit>0 ? "High power":nil,lowCurrent>0 ? "Low current":nil].compactMap{$0}
        return active.isEmpty ? "Disabled":active.joined(separator:" · ")
    }
    let search:SettingsSearch
    var body:some View {
        VStack(alignment:.leading,spacing:16){
            if !search.hasResults {
                ContentUnavailableView.search(text:search.query)
            }
            Group{
                ActivitySettings()
                NasPanel()
            }
            SettingsSection(title:"Appearance",icon:"display",summary:(appearance==1 ? "Light":appearance==2 ? "Dark":"System")+" · "+colorTheme.rawValue){
                HStack(spacing:16){
                    SettingTitle("Mode","Contrast, transparency and motion follow macOS.")
                    Spacer()
                    Picker("Mode",selection:$appearance){
                        Text("System").tag(0);Text("Light").tag(1);Text("Dark").tag(2)
                    }.pickerStyle(.segmented).labelsHidden().fixedSize()
                }
                Divider()
                HStack(spacing:16){
                    SettingTitle("Theme",colorTheme.detail)
                    Spacer()
                    ThemePicker()
                }
            }
            storage
            Group{
                connection
                SettingsSection(title:"USB meters",icon:"cable.connector"){
                    USBMeterRow(meter:.c2)
                    preference("Check slots automatically","Check both recording slots when the C2 Pro connects via USB.",isOn:Binding(get:{!usbManual},set:{_ in c2action(30)}))
                    C2USBDiagnostics()
                    Divider()
                    USBMeterRow(meter:.km)
                    KMDiagnostics()
                    Text("Imported recordings stay on the original meter.").font(.callout).foregroundStyle(TileInk.secondary)
                }
                SettingsSection(title:"Alerts",icon:"bell",summary:alertSummary,options:{
                        MoreActions(title:"Alert options"){
                        Button("Restore alert defaults"){
                            previousAlerts=(limit,lowCurrent,savedPower,savedCurrent)
                            limit=0;lowCurrent=0;savedPower=20;savedCurrent=0.1
                        }
                        if let old=previousAlerts{Button("Undo alert reset"){(limit,lowCurrent,savedPower,savedCurrent)=old;previousAlerts=nil}}
                    }
                }){
                    AlertThresholdRow(title:"High power (W)",hint:"When enabled, play a sound at or above this power.",active:$limit,saved:$savedPower)
                    Divider()
                    AlertThresholdRow(title:"Low current (A)",hint:"When enabled, play a sound below this current magnitude.",active:$lowCurrent,saved:$savedCurrent)
                }
            }
            Group{
                Diagnostics(includeUSB:false)
                SettingsSection(title:"About",icon:"info.circle",summary:Bundle.main.object(forInfoDictionaryKey:"CFBundleShortVersionString") as? String){
                    HStack{
                        SettingTitle("C2 Link","C2 Pro Bluetooth monitoring and USB imports from C2 Pro and KM003C.")
                        Spacer()
                        let version=Bundle.main.object(forInfoDictionaryKey:"CFBundleShortVersionString") as? String ?? "—"
                        let build=Bundle.main.object(forInfoDictionaryKey:"CFBundleVersion") as? String ?? "—"
                        Text("Version "+version+" ("+build+")").foregroundStyle(TileInk.secondary).textSelection(.enabled)
                    }
                }
            }
        }.environment(\.settingsSearch,search).toggleStyle(.switch).padding(.horizontal,12).padding(.top,10).padding(.bottom,20)
    }
}

@_cdecl("newSessionPath")
public func newSessionPath()->UnsafeMutableRawPointer? {
    do {
        let directory=try FileManager.default.url(for:.applicationSupportDirectory,in:.userDomainMask,appropriateFor:nil,create:true).appendingPathComponent("C2 Link/Sessions")
        try FileManager.default.createDirectory(at:directory,withIntermediateDirectories:true)
        let formatter=DateFormatter()
        formatter.locale=Locale(identifier:"en_US_POSIX")
        formatter.dateFormat="yyyy-MM-dd HH.mm.ss.SSS"
        let file=directory.appendingPathComponent("Session "+formatter.string(from:Date())+".csv")
        return Unmanaged.passRetained(file.path as NSString).toOpaque()
    } catch {return nil}
}
