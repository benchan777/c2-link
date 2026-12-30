import SwiftUI

@MainActor
@_cdecl("beginArchive")
public func beginArchive(_ bytes:UnsafeRawPointer,_ length:UInt,_ slot:Int32){
    let data=Data(bytes:bytes,count:Int(length))
    let store=CsvStore(),nas=Synology.shared
    let files=store.recent,verifyOnly=c2flag(27)==1
    guard !nas.busy,!nas.editingLibrary else{
        c2archiveDone(0,nil,"Library busy. Retry after sync finishes.")
        return
    }
    nas.editingLibrary=true
    Task {
        defer{nas.editingLibrary=false}
        do{
            let result=try await Task.detached(priority:.userInitiated){
                let dir=try FileManager.default.url(for:.applicationSupportDirectory,in:.userDomainMask,appropriateFor:nil,create:true).appendingPathComponent("C2 Link/Recordings")
                return try SlotArchive.resolve(data,slot:slot,paths:files,directory:dir,verifyOnly:verifyOnly)
            }.value
            let path=result.path,prefs=store.prefs
            guard files==store.recent,!CsvStore.active(path),CsvStore.stamp(path)==result.stamp else{
                throw SyncFailure("Library changed. Retry the import.")
            }
            if !files.contains(path){
                let key=CsvStore.key(path)
                prefs.set(Date(),forKey:key+".usbImportedAt")
                prefs.removeObject(forKey:key)
                prefs.set(result.stamp,forKey:key+".import")
            }
            prefs.set(path,forKey:"c2sync.usb."+result.hash)
            let key="slot.last.\(slot)"
            prefs.set(["path":path,"digest":result.digest,"summary":"\(Int(c2device(slot-1,0))) samples · "+String(format:"%.6f Wh",c2device(slot-1,2)),"revision":result.stamp,"meta":String(cString:c2slotKey(slot-1))],forKey:key)
            let message=result.reused ? "Existing recording verified. No copy added." : "Imported and verified · "+Int(c2device(slot-1,0)).formatted()+" samples"
            c2archiveDone(result.reused ? 1:0,path,"Slot \(slot) · "+message)
            nas.wake()
        }catch{c2archiveDone(0,nil,error.localizedDescription)}
    }
}

private struct SlotCard:View {
    @EnvironmentObject private var desk:Desk
    let slot:Int32,count:Double,duration:String,busy:Bool
    let imports:[Recording]
    private func badge(_ text:String,_ icon:String,_ tint:Color)->some View{
        Label(text,systemImage:icon).font(.callout.weight(.medium)).foregroundStyle(tint)
            .padding(.horizontal,9).padding(.vertical,4).background(tint.opacity(0.12),in:Capsule())
    }
    @State private var failedPath=""
    @State private var receipt=false
    @State private var comparing=false
    @State private var details=false
    @State private var alertText=""
    private var number:Int32{slot+1}
    private var previous:[String:String]{UserDefaults.standard.dictionary(forKey:"slot.last.\(number)") as? [String:String] ?? [:]}
    private func read(_ open:Bool){c2action(open ? 13+2*slot:16+slot)}
    private func show(_ path:String){desk.libraryFocus=path;desk.go(2)}
    private func verify(_ path:String,_ stamp:String,open:Bool){
        guard CsvStore().recent.contains(path),CsvStore.stamp(path)==stamp else{failedPath=path;alertText="Local file changed. Download again to verify the samples.";return}
        let expected=previous["digest"]
        Task{
            let fingerprint=await Task.detached{(try? Data(contentsOf:URL(fileURLWithPath:path)))?.fingerprint}.value
            guard let fingerprint,fingerprint==expected,CsvStore().recent.contains(path),CsvStore.stamp(path)==stamp else{
                failedPath=path;alertText="Could not verify this copy. Download again to compare with the meter.";return
            }
            failedPath=""
            if open{desk.showRecording(path)}else{alertText="Local CSV verified."}
        }
    }
    private func fields(_ v:SlotSummary)->[String]{
        [String(format:"%.6f Wh",v.wh),String(format:"%.3f mAh",v.mah),
         durationLabel((v.samples-1)*v.period/1000),v.samples.formatted(),String(format:"%.3g SPS",1000/Double(v.period))]
    }
    private let labels=["Meter energy","Meter charge","Duration","Samples","Sample rate"]
    private func comparison(_ old:SlotSummary,_ current:SlotSummary)->some View{
        let a=fields(old),b=fields(current)
        return Grid(alignment:.leading,horizontalSpacing:30,verticalSpacing:5){
            GridRow{Text("Measurement");Text("Previous");Text("Current")}.bold()
            ForEach(labels.indices,id:\.self){i in
                GridRow{Text(labels[i]);Text(a[i]);Text(b[i]).foregroundStyle(a[i]==b[i] ? Color.secondary:actionInk)}
            }
        }.monospacedDigit()
    }
    private func localActions(_ path:String,_ stamp:String)->some View{
        Group{
            Button("Show in Recordings"){show(path)}
            Button("Show CSV in Finder"){NSWorkspace.shared.activateFileViewerSelecting([URL(fileURLWithPath:path)])}
            Button("Verify Local Copy"){verify(path,stamp,open:false)}
        }
    }
    var body:some View{
        let last=previous,path=last["path"] ?? "",stamp=last["revision"] ?? ""
        let key=String(cString:c2slotKey(slot))
        let same=last["meta"]==key
        let verified=c2flag(21)==number
        let failed=c2flag(29)==number
        let listed=CsvStore().recent.contains(path)
        let revision=listed ? CsvStore.stamp(path):nil
        let available=listed && revision==stamp
        let saved=available && same && failedPath != path && !(failed && c2flag(30)==3)
        let changed=listed && !same
        let candidate=imports.first{$0.slotCandidate(samples:Int(count),period:c2device(slot,1),wh:c2device(slot,2),mah:c2device(slot,3))}
        let restarted=changed && candidate==nil && slotRestarted(last["meta"],count:Int(count))
        let working=busy && c2flag(24)==number
        VStack(alignment:.leading,spacing:10){
            HStack{
                Text("Slot \(number)").font(.headline)
                if count==0{Label("Empty",systemImage:"tray").foregroundStyle(TileInk.secondary)}
                Spacer()
                if count>0 && !working{
                    if failed{badge(c2flag(30)==3 ? "Verification failed":"Import failed","exclamationmark.triangle",.red)}
                    else if saved{badge(verified ? "Already imported · Verified":"Already imported","checkmark.circle.fill",Ink.efficiency)}
                    else if same && revision==nil{badge("Local copy missing","exclamationmark.circle",.red)}
                    else if same{badge("Local verification failed","exclamationmark.triangle",.red)}
                    else if candidate != nil{badge("Possible match","magnifyingglass",Ink.input)}
                    else if restarted{badge("Likely new recording","arrow.down.circle",traceInk)}
                    else if changed{badge("Recording changed","arrow.triangle.2.circlepath",.orange)}
                    else{badge("Ready to import","arrow.down.circle",actionInk)}
                }
            }
            if count>0{
                HStack(spacing:12){
                    value("Meter energy",String(format:"%.6f Wh",c2device(slot,2)),Ink.energy)
                    value("Meter charge",String(format:"%.3f mAh",c2device(slot,3)),adaptive(Midnight.rgb(0xFFADC9),0.67,0.12,0.36))
                    value("Duration",duration,.primary)
                    value("Samples",Int(count).formatted(),.primary)
                    value("Sample rate",String(format:"%.3g SPS",1000/max(1,c2device(slot,1))),.primary)
                }
                if !same,let candidate{
                    Text("Possible match · "+Recording.resolve(Recording.savedLabel(candidate.id),fallback:candidate.name)).lineLimit(1)
                }
                if available || changed {
                    let title=Recording.savedLabel(path) ?? URL(fileURLWithPath:path).deletingPathExtension().lastPathComponent
                    let label=title+(Synology.shared.synced(path,revision:revision) ? " · Synced":" · Local copy")
                    if changed{
                        DisclosureGroup("Compare with previous recording",isExpanded:$comparing){
                            VStack(alignment:.leading,spacing:4){
                                Text(label).bold()
                                if let old=SlotSummary(last["meta"],slot:slot),let current=SlotSummary(key,slot:slot){
                                    comparison(old,current)
                                }else{Text(last["summary"] ?? "Saved recording")}
                                if available{HStack{localActions(path,stamp)}}else{Text("Previous file changed or unavailable.")}
                                Text("The previous recording is kept. Matching samples reuse the saved copy.")
                            }.frame(maxWidth:.infinity,alignment:.leading).foregroundStyle(TileInk.secondary)
                        }
                    }else{Text("Saved as: "+label).lineLimit(2)}
                }
                if receipt && verified && saved && !busy{
                    Label(info(3),systemImage:"checkmark.circle.fill").foregroundStyle(Ink.efficiency)
                }
                if working{
                    if c2flag(25)==1{ProgressView("Verifying recording…").controlSize(.small)}
                    else{ProgressView(value:min(count,Double(c2flag(26))),total:count).accessibilityLabel("Downloading slot \(number)")}
                }else{
                    HStack{
                        Button("Export CSV…"){c2action(12+slot*2)}
                        Spacer()
                        if !same && candidate != nil{
                            Button("Verify Match"){c2action(60+slot)}.help("Compare all downloaded samples without importing a new recording.")
                        }
                        if saved{
                            Button("Show in Recordings"){show(path)}
                            Button("Open Recording"){verify(path,stamp,open:true)}.buttonStyle(.glassProminent)
                        }else{
                            Button("Import Only"){read(false)}.help("Keeps the previous recording and reuses matching samples.")
                            Button(same && revision==nil ? "Restore Recording":"Import & Open"){read(true)}.buttonStyle(.glassProminent)
                        }
                        Menu{
                            if saved{
                                localActions(path,stamp)
                                Button("Download Again"){read(false)}
                                Divider()
                            }else if same && listed{
                                Button("Verify Local Copy"){verify(path,stamp,open:false)}
                            }
                            Button("Export CSV…"){c2action(12+slot*2)}
                            Button("View Meter Recording Details"){details=true}
                            Button("Verify Against Saved Recordings"){c2action(60+slot)}
                        }label:{Image(systemName:"ellipsis").frame(width:26,height:20)}.controlSize(.regular).frame(height:24).menuIndicator(.hidden).fixedSize().accessibilityLabel("More slot actions")
                    }
                }
            }
        }.card(tint:count>0 ? actionInk:.clear).disabled(busy)
        .task(id:verified && saved && !busy){
            receipt=verified && saved && !busy
            if receipt{
                try? await Task.sleep(for:.seconds(7))
                if !Task.isCancelled{receipt=false}
            }
        }
        .onChange(of:stamp){failedPath=""}
        .alert("Meter recording · Slot \(number)",isPresented:$details){Button("OK"){}}
            message:{
                if let current=SlotSummary(key,slot:slot){
                    Text(zip(labels,fields(current)).map{$0+" · "+$1}.joined(separator:"\n"))
                }else{Text("Refresh to read this slot.")}
            }
        .alert("Verify local copy",isPresented:Binding(get:{!alertText.isEmpty},set:{if !$0{alertText=""}})){Button("OK"){}}message:{Text(alertText)}
    }
    private func value(_ label:String,_ text:String,_ color:Color)->some View{
        VStack(alignment:.leading,spacing:4){
            Text(label).foregroundStyle(TileInk.secondary)
            Text(text).font(.headline).monospacedDigit().foregroundStyle(color)
        }.frame(maxWidth:.infinity,alignment:.leading)
    }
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
    @EnvironmentObject private var desk:Desk
    @State private var imports=[Recording]()
    @State private var helpShown=false
    @State private var showAll=false
    @Binding var requested:ImportMeter?
    let back:()->Void
    @ObservedObject private var km=KMModel.shared
    private func importDetail(_ r:Recording)->String{
        let name=URL(fileURLWithPath:r.id).lastPathComponent
        let slot=name.hasPrefix("USB Slot 1 ") ? "Slot 1" : name.hasPrefix("USB Slot 2 ") ? "Slot 2" : "USB"
        let date=UserDefaults.standard.object(forKey:CsvStore.key(r.id)+".usbImportedAt") as? Date
        let time=date.map{"Imported "+$0.formatted(date:.abbreviated,time:.shortened)} ?? (r.estimated ? "Estimated start ":"Started ")+r.date.formatted(date:.abbreviated,time:.shortened)
        return slot+" · "+time+(Synology.shared.synced(r.id,revision:r.revision) ? " · Synced":" · Local copy")
    }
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
                            Button("Import help",systemImage:"info.circle"){helpShown=true}.labelStyle(.iconOnly)
                                .popover(isPresented:$helpShown){Text("Import adds recordings to this Mac and optional sync. Import & Open also opens the graph. Export CSV saves a standalone copy. Meter totals may differ from sample totals. Imports compare downloaded samples and leave meter memory unchanged. Refresh after recording new data.").frame(width:300).padding()}
                            if !busy && c2device(0,0)>0 && c2device(1,0)>0{
                                let pending=(0..<2).filter{index in
                                    let last=UserDefaults.standard.dictionary(forKey:"slot.last."+String(index+1)) as? [String:String]
                                    guard let path=last?["path"],let stamp=last?["revision"],CsvStore().recent.contains(path) else{return true}
                                    return last?["meta"] != String(cString:c2slotKey(Int32(index))) || CsvStore.stamp(path) != stamp
                                }.count
                                Text("\(pending) potentially new · 2 to check").foregroundStyle(TileInk.secondary)
                                Button("Import All New"){c2action(18)}.help("Check both slots and skip existing recordings")
                            }
                            Button(busy ? "Cancel":"Refresh",systemImage:busy ? "xmark":"arrow.clockwise"){c2action(busy ? 11:10)}.buttonStyle(.glassProminent).disabled(c2flag(25)==1)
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
                                if c2flag(28)>0{Text("Slot "+String(c2flag(24))+" of 2").bold()}
                                if c2flag(21)==0 || busy{Text(info(3)).foregroundStyle(TileInk.secondary).lineLimit(2).help(info(3))}
                                else{Text("Matching samples reuse the saved recording.").foregroundStyle(TileInk.secondary)}
                                if !busy,c2flag(29)>0{
                                    Button("Retry"){
                                        let i=c2flag(29)-1
                                        if c2device(i,0)==0 || c2flag(31)==0{c2action(10)}
                                        else{c2action(c2flag(30)==3 ? 60+i : c2flag(30)==1 ? 13+2*i : 16+i)}
                                    }
                                }
                            }.frame(height:36)
                        }
                        if c2device(0,0)>0 || c2device(1,0)>0 {
                            ForEach(0..<2,id:\.self){i in
                                let slot=Int32(i)
                                let count=c2device(slot,0)
                                let period=c2device(slot,1)
                                SlotCard(slot:slot,count:count,duration:duration(max(0,count-1)*period),busy:busy,imports:imports)
                            }
                        }
                    }.card(tint:actionInk)
                    if !imports.isEmpty{
                        VStack(alignment:.leading,spacing:10){
                HStack{
                    Text("Recent imports").font(.headline)
                    Spacer()
                    if imports.count>3{Button(showAll ? "Show Less":"View All"){showAll.toggle()}}
                    else{Button("View All Recordings"){desk.go(2)}}
                }
                ForEach(Array(imports.prefix(showAll ? imports.count:3))){r in
                    Divider()
                    Button{desk.showRecording(r.id)}label:{
                        HStack(spacing:16){
                            VStack(alignment:.leading,spacing:4){
                                HStack{
                                    if Synology.shared.synced(r.id,revision:r.revision){
                                        Image(systemName:"checkmark.icloud").foregroundStyle(Ink.efficiency).accessibilityLabel("Synced")
                                    }
                                    Text(Recording.resolve(Recording.savedLabel(r.id),fallback:r.name)).bold().lineLimit(1)
                                    ForEach(0..<2,id:\.self){i in
                                        let last=UserDefaults.standard.dictionary(forKey:"slot.last."+String(i+1)) as? [String:String]
                                        if last?["path"]==r.id && c2device(Int32(i),0)>0 && last?["meta"] != String(cString:c2slotKey(Int32(i))){
                                            Text("Previous · Slot "+String(i+1)).foregroundStyle(actionInk)
                                        }
                                    }
                                }
                                Text(importDetail(r)).font(.callout).foregroundStyle(TileInk.secondary).lineLimit(2)
                                Text(durationLabel(Int(r.seconds))+" · "+r.samples.formatted()+" samples").foregroundStyle(TileInk.secondary)
                            }
                            Spacer()
                            Sparkline(r:r).frame(width:230,height:46)
                            Text(num(r.energy,3)+" Wh").bold().foregroundStyle(metricInk(Ink.energy)).frame(width:110,alignment:.trailing)
                            Image(systemName:"chevron.right")
                        }.contentShape(Rectangle())
                    }.buttonStyle(.plain).help("Open recording graph")
                }
            }
                        .card(tint:actionInk)
                    }
                }
                Spacer()
            }.padding(12)
            .task(id:CsvStore().recent+[String(busy),String(cString:c2slotKey(0)),String(cString:c2slotKey(1))]){
                guard !busy else{return}
                let paths=CsvStore().recent
                let result=await Task.detached(priority:.utility){
                    var rows=[Recording]()
                    let prefs=UserDefaults.standard
                    for path in paths where path.contains("/C2 Link/Recordings/USB Slot ") || prefs.bool(forKey:"C2USB."+path) || prefs.bool(forKey:CsvStore.key(path)+".usb"){
                        let row=await PreviewCache.shared.read(path,revision:MeterMerge.stamp(path),live:false)
                        if row.samples>0 && row.origin=="USB"{rows.append(row)}
                    }
                    func imported(_ r:Recording)->Date{
                        (prefs.object(forKey:CsvStore.key(r.id)+".usbImportedAt") as? Date) ?? r.finish ?? r.date
                    }
                    return rows.sorted{imported($0)>imported($1)}
                }.value
                if !Task.isCancelled{imports=result}
            }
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
