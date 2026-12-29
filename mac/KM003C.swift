import SwiftUI
import Combine
import CryptoKit

struct KMRoute:Decodable,Equatable {
    let bus:String,address:Int,serial:String?
    var args:[String] {
        ["--usb-bus="+bus,"--usb-address=\(address)"] + (serial.map{["--usb-serial="+$0]} ?? [])
    }
}
struct KMEntry:Decodable {
    let key:String,filename:String,sample_count:Int,interval_ms:Int
    let final_energy_uwh:Int
    let max_samples:Int?
    var duration:Int{max(0,sample_count-1)*interval_ms}
    var description:String {
        let duration=clockText(Double(max(0,sample_count-1)*interval_ms))
        return "\(filename) · \(sample_count) samples · " + (interval_ms>0 ? "\(interval_ms/1000)s · "+duration : "Unknown interval · JSON only")
    }
}
struct KMFile:Decodable,Identifiable {
    var id:String{key}
    var notice:CounterNotice?
    var displayTitle="KM003C"
    var imported=""
    enum CodingKeys:String,CodingKey{case wire,key,signed,csv,original,events,uncertain}
    let wire:String
    let key:String,signed:String,csv:String,original:String,events:[Int],uncertain:[Int]
    @MainActor func save(_ json:Bool){
        let panel=NSSavePanel()
        panel.nameFieldStringValue=json ? "KM003C.json":"KM003C.csv"
        if panel.runModal() == .OK,let url=panel.url {
            do{try Data((json ? signed:csv).utf8).write(to:url,options:.atomic)}
            catch{NSApp.presentError(error)}
        }
    }
}
private enum KMFailure:Error,Equatable {case changed,timeout,refused,connection}
private final class KMWorker:@unchecked Sendable {
    private let lock=NSLock()
    private var stopped=false
    private var active:Process?
    func stop(){
        lock.withLock{stopped=true;if let active,active.isRunning{active.terminate()}}
    }
    func run(_ args:[String],key:String="",progress:@escaping @Sendable (String)->Void={_ in}) throws -> Data {
        let task=Process(),out=Pipe()
        let dir=FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at:dir,withIntermediateDirectories:false,attributes:[.posixPermissions:0o700])
        defer{try? FileManager.default.removeItem(at:dir)}
        let log=dir.appendingPathComponent("error"),result=dir.appendingPathComponent("result")
        try Data().write(to:log)
        let err=try FileHandle(forWritingTo:log)
        defer{try? err.close()}
        task.executableURL=Bundle.main.executableURL?.deletingLastPathComponent().appendingPathComponent("offline-log")
        task.environment=["C2_ENTRY":key]
        task.arguments=args+(key.isEmpty ? []:["--output",result.path])
        task.standardOutput=out;task.standardError=err
        try lock.withLock{
            guard !stopped else{throw CancellationError()}
            try task.run();active=task
        }
        var buffer=Data()
        while true {
            let bytes=out.fileHandleForReading.availableData
            if bytes.isEmpty{break}
            buffer.append(bytes)
            if !key.isEmpty {
                while let i=buffer.firstIndex(of:10){
                    let line=String(decoding:buffer[..<i],as:UTF8.self).split(separator:" ")
                    if line.count==3 && line[0]=="KMUSB" {progress("\(line[1]) / \(line[2]) samples")}
                    buffer.removeSubrange(...i)
                }
            }
        }
        task.waitUntilExit()
        if lock.withLock({stopped}){throw CancellationError()}
        guard task.terminationStatus==0 else{
            let message=try String(contentsOf:log,encoding:.utf8)
            if message.contains("KM_STALE|"){throw KMFailure.changed}
            if message.contains("KM_TIMEOUT|"){throw KMFailure.timeout}
            if message.contains("KM_REFUSED|"){throw KMFailure.refused}
            throw KMFailure.connection
        }
        return key.isEmpty ? buffer:try Data(contentsOf:result)
    }
}

private extension KMWorker {var cancelled:Bool{lock.withLock{stopped}}}

enum KMStore {
    static let folder=URL.applicationSupportDirectory.appendingPathComponent("C2 Link/KM003C")
    static let library=folder.appendingPathComponent("Library")
    static func owns(_ path:String)->Bool{URL(fileURLWithPath:path).deletingLastPathComponent().path==library.path}
    static func titledSnapshot(_ path:String)throws->KMFile{
        let revision=MeterMerge.stamp(path+".snapshot")
        var file=try snapshot(path)
        file.notice=try NoticeCache.shared.read(path+".snapshot"){
            guard revision==MeterMerge.stamp(path+".snapshot") else{throw KMFailure.changed}
            return CounterNotice.read(file.original,file.events,file.uncertain)
        }
        guard revision==MeterMerge.stamp(path+".snapshot") else{throw KMFailure.changed}
        let row=Recording(path)
        file.displayTitle=Recording.resolve(Recording.savedLabel(path),fallback:row.name)
        if row.date != .distantPast{file.imported=row.date.formatted(date:.abbreviated,time:.shortened)}
        return file
    }
    static func snapshot(_ path:String)throws->KMFile{
        try JSONDecoder().decode(KMFile.self,from:Data(contentsOf:URL(fileURLWithPath:path+".snapshot")))
    }
    static func archive(_ path:String)throws->Data{
        let f=try snapshot(path)
        try checkedSync(try Data(contentsOf:URL(fileURLWithPath:path))==Data(f.csv.utf8),"KM003C projection changed. Original preserved.")
        return try unpack(f.wire)
    }
    static func unpack(_ text:String)throws->Data{
        let bytes=Array(text.utf8)
        guard bytes.count%2==0,bytes.count<2200000 else{throw KMFailure.changed}
        func nibble(_ b:UInt8)throws->UInt8{
            switch b{case 48...57:return b-48;case 97...102:return b-87;default:throw KMFailure.changed}
        }
        var result=Data(capacity:bytes.count/2)
        for i in stride(from:0,to:bytes.count,by:2){result.append(try nibble(bytes[i])*16+nibble(bytes[i+1]))}
        return result
    }
    static func restore(_ bytes:Data,legacy:Bool=false,expected:UUID?=nil)throws->URL{
        let url=FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer{try? FileManager.default.removeItem(at:url)}
        try bytes.write(to:url,options:.withoutOverwriting)
        let data=try KMWorker().run([legacy ? "--upgrade-km":"--restore-km",url.path])
        return try install(data,expected:expected)
    }
    static func install(_ data:Data,expected:UUID?=nil)throws->URL{
        let f=try JSONDecoder().decode(KMFile.self,from:data)
        let binary=try unpack(f.wire)
        let base=try Wire.kmID(binary)
        let identity=expected ?? base
        try checkedSync(Wire.matches(base,identity))
        let id=identity.uuidString.lowercased()
        let url=library.appendingPathComponent("KM-"+id+".csv")
        let fm=FileManager.default
        try fm.createDirectory(at:library,withIntermediateDirectories:true)
        if fm.fileExists(atPath:url.path){
            try checkedSync(try archive(url.path)==binary,"Local KM003C recording differs.")
        }else{
            try data.write(to:URL(fileURLWithPath:url.path+".snapshot"),options:.atomic)
            try Data(f.csv.utf8).write(to:url,options:.atomic)
        }
        let prefs=UserDefaults.standard
        let name=String(decoding:binary[6..<22].prefix(while:{$0 != 0}),as:UTF8.self)
        prefs.set(binary[23]==0,forKey:"km.untimed."+url.path)
        prefs.set(name,forKey:"km.name."+url.path)
        prefs.set(url.path,forKey:"km.entry."+f.key)
        return url
    }
    @MainActor static func register(_ url:URL,hardware:Bool=false) {
        let store=CsvStore(),path=url.path
        if store.recent.contains(path){return}
        let key=CsvStore.key(path)
        if hardware{store.prefs.removeObject(forKey:key+".time")}
        store.prefs.set(hardware ? CsvStore.stamp(path):nil,forKey:key+".import")
        store.prefs.set(String(url.deletingPathExtension().lastPathComponent.dropFirst(3)),forKey:key)
        store.prefs.set(CsvStore.stamp(path),forKey:key+".stamp")
        if !store.recent.contains(path){store.recent=[path]+store.recent}
    }
    @MainActor static func open(_ path:String,_ show:@escaping (KMFile)->Void){
        Task{
            do{
                let f=try await Task.detached{try titledSnapshot(path)}.value
                if f.key.dropFirst(34).prefix(2)=="00"{f.save(true)}else{show(f)}
            }catch{NSApp.presentError(error)}
        }
    }
}

@MainActor final class KMModel:ObservableObject {
    static let shared=KMModel()
    @Published var routes=[KMRoute]()
    @Published var route:KMRoute?
    @Published var entries=[KMEntry]()
    @Published private(set) var catalogLoaded=false
    @Published var status="Connect the HID/PC port with a USB data cable."
    @Published var log=[String]()
    @Published var busy=false
    @Published var last:String?
    @Published var batch=""
    @Published var fraction=0.0
    @Published var transferring:Int?
    @Published var rowProgress=0.0
    private var worker:KMWorker?
    private var scanning=false
    func stop(){worker?.stop()}
    func record(_ text:String){
        status=text;log.insert(Date.now.formatted(date:.omitted,time:.standard)+" · "+text,at:0)
        if log.count>100{log.removeLast()}
    }
    func monitor()async{
        let prefs=UserDefaults.standard
        for url in (try? FileManager.default.contentsOfDirectory(at:KMStore.folder,includingPropertiesForKeys:nil)) ?? [] where url.pathExtension=="km"{
            let key="km.upgraded."+url.lastPathComponent
            if prefs.bool(forKey:key){continue}
            do{
                let path=try await Task.detached{
                    let obj=try JSONSerialization.jsonObject(with:Data(contentsOf:url)) as? [String:Any]
                    guard let signed=obj?["signed"] as? String else{throw KMFailure.changed}
                    let target=try KMStore.restore(Data(signed.utf8),legacy:true)
                    if let date=try url.resourceValues(forKeys:[.contentModificationDateKey]).contentModificationDate{
                        try FileManager.default.setAttributes([.modificationDate:date],ofItemAtPath:target.path)
                    }
                    return target
                }.value
                KMStore.register(path);prefs.set(true,forKey:key)
            }catch{record("Upgrade failed · original retained")}
        }
        while !Task.isCancelled{
            refresh()
            do{try await Task.sleep(for:.seconds(5))}catch{return}
        }
    }
    func refresh(){
        guard !scanning && !busy else{return}
        scanning=true
        Task {
            defer{scanning=false}
            do{
                let devices=try await Task.detached{
                    try JSONDecoder().decode([KMRoute].self,from:KMWorker().run(["devices"]))
                }.value
                guard !busy,devices != routes else{return}
                routes=devices;catalogLoaded=false;entries=[];route=nil
                if devices.count==1 {start(devices[0])}
                else{record(devices.isEmpty ? "USB disconnected. Connect the HID/PC port with a USB data cable.":"Choose a KM003C")}
            }catch{if !busy{routes=[];catalogLoaded=false;entries=[];route=nil;record("USB scan failed")}}
        }
    }
    func saved(_ entry:KMEntry)->String?{
        guard let path=UserDefaults.standard.string(forKey:"km.entry."+entry.key),
            CsvStore().recent.contains(path),FileManager.default.fileExists(atPath:path) else{return nil}
        return path
    }
    func start(_ device:KMRoute,_ selection:[Int]?=nil){
        guard !busy,routes.contains(device) else{return}
        let w=KMWorker()
        worker=w;busy=true;route=device;last=nil;fraction=0
        Task { [self] in
            defer{worker=nil;busy=false;batch="";transferring=nil}
            guard let selection else{
                catalogLoaded=false;entries=[];record("Checking catalog")
                do{
                    entries=try await Task.detached{
                        try JSONDecoder().decode([KMEntry].self,from:w.run(device.args+["metadata","--json"]))
                    }.value
                    catalogLoaded=true
                    let count=entries.filter{$0.sample_count>0}.count
                    record(count==0 ? "No recordings on meter":"\(count) recordings on meter")
                    if count>0{status=""} // The panel supplies live import counts.
                }catch{record(w.cancelled ? "Cancelled":"Catalog unavailable · check cable and close other meter apps")}
                return
            }
            var success=0,skipped=0,failed=0
            for (position,index) in selection.enumerated(){
                guard !w.cancelled,entries.indices.contains(index) else{break}
                let entry=entries[index]
                if saved(entry) != nil{skipped+=1;continue}
                transferring=index;rowProgress=0
                fraction=Double(position)/Double(selection.count)
                batch="\(position+1) of \(selection.count)"
                let began=Date()
                record("Downloading · \(entry.sample_count) samples")
                do{
                    let progress:@Sendable (String)->Void={ [weak self] message in
                        Task{@MainActor in
                            guard let self,self.worker === w,self.transferring==index else{return}
                            if message.hasPrefix("Retry"){self.record(message)}
                            else{
                                self.status=message
                                let n=Double(message.split(separator:" ").first ?? "0") ?? 0
                                self.rowProgress=min(1,max(0,n/Double(max(1,entry.sample_count))))
                                self.fraction=(Double(position)+self.rowProgress)/Double(selection.count)
                            }
                        }
                    }
                    let url=try await Task.detached{
                        let args=device.args+["download","--review-counters","--progress","--index","\(index)","--format","json","--expected-name="+entry.filename,"--expected-samples=\(entry.sample_count)","--expected-interval=\(entry.interval_ms)"]
                        let data:Data
                        do{data=try w.run(args+["--block-reads"],key:entry.key,progress:progress)}
                        catch KMFailure.timeout,KMFailure.refused{
                            progress("Retrying once from the beginning")
                            try await Task.sleep(for:.seconds(1))
                            data=try w.run(args,key:entry.key,progress:progress)
                        }
                        guard try JSONDecoder().decode(KMFile.self,from:data).key==entry.key,!w.cancelled else{throw KMFailure.changed}
                        return try KMStore.install(data)
                    }.value
                    KMStore.register(url,hardware:true);last=url.path;success+=1
                    let elapsed=max(0.001,-began.timeIntervalSinceNow)
                    record(String(format:"Verified %d samples · %.2f s · %.1f KB/s",entry.sample_count,elapsed,Double(entry.sample_count)*0.016/elapsed))
                }catch{
                    if w.cancelled{break}
                    failed+=1
                    let reason=(error as? KMFailure).map{String(describing:$0)} ?? "storage or data error"
                    record("Failed · "+reason)
                    if (error as? KMFailure) == .changed {catalogLoaded=false;entries=[];break}
                }
            }
            let remaining=selection.count-success-skipped-failed
            record((w.cancelled ? "Cancelled · ":"")+"\(success) imported · \(skipped+remaining) skipped · \(failed) failed"+(failed>0 ? " · Refresh and reselect":""))
            if failed==0 && !w.cancelled && success>0{
                let completion=log.first
                Task{[weak self] in
                    try? await Task.sleep(for:.seconds(6))
                    guard let self,self.worker==nil,self.log.first==completion else{return}
                    self.status=""
                }
            }
        }
    }
}

struct KMDiagnostics:View {
    @ObservedObject var model=KMModel.shared
    var body:some View{
        DisclosureGroup("KM003C · USB diagnostics"){
            VStack(alignment:.leading,spacing:10){
                let report=model.log.joined(separator:"\n")
                HStack{
                    Text(USBInventory.inventory(for:.km,km:model).summary).bold()
                    Spacer()
                    Button("Copy report"){NSPasteboard.general.clearContents();NSPasteboard.general.setString(report,forType:.string)}
                    ShareLink(item:report)
                }
                if let verified=model.log.first(where:{$0.contains(" · Verified ")}){
                    Text("Last verification · "+verified).monospacedDigit()
                }
                if let batch=model.log.first(where:{$0.contains(" imported · ")}){
                    Text("Last batch · "+batch).monospacedDigit()
                }
                DiagnosticPreview(lines:report,usb:true){model.log=[]}
                Text("Newest first · Up to 100 events since launch or Clear log.").font(.callout).foregroundStyle(TileInk.secondary)
            }.padding(.top,8)
        }
    }
}
struct KMChart:View {
    let graph:MeterGraph
    private var source:KMFile{graph.source}
    let key:String
    @ObservedObject var desk:Desk
    var body:some View{
        let pair=graph.pair
        GraphViewer(file:pair[0],original:pair[1],diagnostics:graph.diagnostics,notice:source.notice,events:Set(source.events),uncertain:Set(source.uncertain),counterRequest:Binding(
            get:{desk.counterRequests[key]},set:{desk.counterRequests[key]=$0}))
            .toolbar{
                ToolbarItem(placement:.primaryAction){
                    Menu("Export",systemImage:"square.and.arrow.up"){
                        Button("Processed CSV…"){source.save(false)}
                        Button("Signed JSON…"){source.save(true)}
                    }
                }
            }
    }
}

// Read the same final cumulative value as the library, without projecting the meter data again.
private struct KMProcessedEnergy:View {
    let path:String?
    @State private var energy:Double?
    var body:some View {
        HStack(spacing:3){
            if let path,energy != nil{KMCounterWarning(path:path)}
            Text(energy.map{num($0,6)+" Wh"} ?? "—").lineLimit(1).minimumScaleFactor(0.85)
        }.foregroundStyle(metricInk(Ink.energy)).frame(width:126,alignment:.trailing)
            .task(id:path){
                energy=nil
                guard let path,!UserDefaults.standard.bool(forKey:"km.untimed."+path) else{return}
                let result=await Task.detached(priority:.utility){ () -> Double? in
                    guard let handle=FileHandle(forReadingAtPath:path) else{return nil}
                    defer{try? handle.close()}
                    guard let end=try? handle.seekToEnd() else{return nil}
                    do{
                        try handle.seek(toOffset:end>512 ? end-512:0)
                        let data=try handle.readToEnd() ?? Data()
                        let fields=String(decoding:data,as:UTF8.self).split(whereSeparator:{$0.isNewline}).last?.split(separator:",")
                        guard let fields,fields.count==7,let wh=Double(fields[4]),wh.isFinite else{return nil}
                        return wh
                    }catch{return nil}
                }.value
                if !Task.isCancelled{energy=result}
            }
    }
}

struct KMPanel:View {
    @ObservedObject private var model=KMModel.shared
    @State private var selected=Set<Int>()
    @State private var newOnly=false
    @State private var sort=0
    @EnvironmentObject private var desk:Desk
    private var ordered:[Int] {
        let list=model.entries
        return list.indices.filter{list[$0].sample_count>0}.sorted{a,b in
            if sort==1 && list[a].duration != list[b].duration{return list[a].duration>list[b].duration}
            if sort==2 && list[a].final_energy_uwh != list[b].final_energy_uwh{return abs(list[a].final_energy_uwh)>abs(list[b].final_energy_uwh)}
            return list[a].filename<list[b].filename
        }
    }
    private func row(_ i:Int,_ device:KMRoute,_ path:String?)->some View{
        let entry=model.entries[i]
        return HStack{
            Toggle(entry.filename,isOn:Binding(get:{selected.contains(i)},set:{checked in
                if checked{selected.insert(i)}else{selected.remove(i)}
            })).toggleStyle(.checkbox).frame(maxWidth:.infinity,alignment:.leading)
            VStack(alignment:.trailing,spacing:3){
                Text(entry.sample_count.formatted())
                if let limit=entry.max_samples,limit>0,entry.sample_count<=limit{
                    ProgressView(value:Double(entry.sample_count),total:Double(limit))
                        .help("Capacity · "+limit.formatted()+" samples")
                        .accessibilityLabel("Recording capacity")
                }
            }.frame(width:76,alignment:.trailing)
            Text("\(entry.interval_ms/1000)s").frame(width:50)
            Text(entry.interval_ms==0 ? "JSON only":String(clockText(Double(entry.duration)).prefix(while:{$0 != "."}))).frame(width:110)
            Text(String(format:"%.6f Wh",Double(abs(entry.final_energy_uwh))/1e6)).foregroundStyle(metricInk(Ink.energy)).frame(width:116,alignment:.trailing).help("Meter summary · processed totals may differ")
            KMProcessedEnergy(path:path)
            if let path{
                Label("Imported",systemImage:"checkmark.circle").foregroundStyle(Ink.efficiency).frame(width:100)
                if UserDefaults.standard.bool(forKey:"km.untimed."+path){
                    Button("JSON…"){KMStore.open(path){$0.save(true)}}.frame(width:75)
                }else{
                    HStack(spacing:2){
                        Button("Open"){desk.showRecording(path)}
                        Menu{
                            Button("Show in Recordings"){desk.libraryFocus=path;desk.go(2)}
                            Button("Export CSV…"){KMStore.open(path){$0.save(false)}}
                            Button("Export JSON…"){KMStore.open(path){$0.save(true)}}
                        }label:{Image(systemName:"ellipsis")}.menuIndicator(.hidden).fixedSize().accessibilityLabel("Recording actions")
                    }
                }
            }else{
                if model.transferring==i{
                    ProgressView(value:model.rowProgress).frame(width:183).accessibilityLabel("Importing "+entry.filename)
                }else{
                    Button("Import"){model.start(device,[i])}.frame(width:183,alignment:.trailing)
                }
            }
        }.frame(minHeight:26).monospacedDigit().padding(.vertical,5).background(path==nil ? Color.clear:Ink.efficiency.opacity(0.07),in:RoundedRectangle(cornerRadius:7))
    }
    @ViewBuilder private func catalog(_ d:KMRoute,_ all:[Int])->some View {
        let saved=all.reduce(into:[Int:String]()){paths,i in paths[i]=model.saved(model.entries[i])}
        let list=KMImportList(ordered:all,saved:saved,newOnly:newOnly,selected:selected)
        let indices=list.visible
        HStack{
            Text(list.summary).monospacedDigit()
            Spacer()
            Toggle("Show new only",isOn:$newOnly).toggleStyle(.checkbox).disabled(model.busy)
        }.onChange(of:indices){_,rows in selected.formIntersection(rows)}
        Text("Meter Wh is the last value reported by the meter. Processed Wh shows the saved total after import, including counter recovery. Open the graph to inspect changes.")
            .font(.callout).foregroundStyle(TileInk.secondary).fixedSize(horizontal:false,vertical:true)
        HStack{
            Picker("Sort",selection:$sort){
                Text("Name").tag(0);Text("Duration").tag(1);Text("Meter Wh").tag(2)
            }.frame(width:172)
            Spacer()
            Button(list.chosen.count==indices.count ? "Clear":"Select All"){selected=list.chosen.count==indices.count ? []:Set(indices)}.disabled(indices.isEmpty)
            let pending=list.pending
            Button(list.chosen.isEmpty ? "Import All New":"Import Selected (\(pending.count))"){model.start(d,pending);selected=[]}.buttonStyle(.borderedProminent).disabled(pending.isEmpty)
        }.disabled(model.busy)
        if indices.isEmpty{
            Text("All recordings have been imported.").frame(maxWidth:.infinity).padding()
        }else{
        HStack{
            Text("File").frame(maxWidth:.infinity,alignment:.leading)
            Text("Samples").frame(width:76,alignment:.trailing)
            Text("Step").frame(width:50)
            Text("Duration").frame(width:110)
            Text("Meter Wh").frame(width:116,alignment:.trailing)
            Text("Processed Wh").frame(width:126,alignment:.trailing)
            Text("Status").frame(width:183)
        }.font(.caption.bold()).foregroundStyle(TileInk.secondary)
        ForEach(indices,id:\.self){i in Divider();row(i,d,saved[i]).disabled(model.busy)}
        }
    }
    var body:some View {
        VStack(alignment:.leading,spacing:10){
            HStack{
                Label("POWER-Z KM003C · USB",systemImage:"cable.connector").font(.headline)
                Spacer()
                if model.busy{Text(model.batch);Button("Cancel"){model.stop()}}
                else{Button("Refresh"){if let d=model.route{model.start(d)}else{model.refresh()}}}
            }
            HStack{
                Text(model.status.isEmpty ? (model.entries.isEmpty ? "" : "Select files or import all new recordings."):model.status)
                    .foregroundStyle(TileInk.secondary).lineLimit(2).help(model.status)
                if model.busy && !model.batch.isEmpty{ProgressView(value:model.fraction).frame(width:180)}


                if let path=model.last,!model.busy,CsvStore().recent.contains(path){
                    Button(UserDefaults.standard.bool(forKey:"km.untimed."+path) ? "Export JSON" : "Open graph"){if UserDefaults.standard.bool(forKey:"km.untimed."+path){KMStore.open(path){$0.save(true)}}else{desk.showRecording(path)}}
                }
            }.frame(height:36)
            if model.routes.count>1{
                ForEach(model.routes.indices,id:\.self){i in
                    Button("KM003C · \(model.routes[i].bus) · USB \(model.routes[i].address)"){model.start(model.routes[i])}.disabled(model.busy)
                }
            }
            let all=ordered
            if let d=model.route,!all.isEmpty{catalog(d,all)}
        }.card(tint:actionInk)
        .onChange(of:model.entries.map(\.key)){_,_ in selected=[]}
    }
}

struct KMCounterWarning:View {
    let path:String
    var processed:Double?=nil
    @State private var meterWh:Double?
    @EnvironmentObject private var desk:Desk
    @State private var notice:CounterNotice?
    var body:some View {
        Group {
            if let notice {
                let hint=notice.level.rawValue+(notice.sample.map{" · Inspect sample "+String($0+1)} ?? " · Open graph")
                Button {
                    desk.showRecording(path,counter:notice.sample)
                }label:{
                    HStack{
                    Image(systemName:"exclamationmark.triangle.fill").foregroundStyle(notice.level == .missing ? Color.red:Color.orange)
                        .frame(width:18,height:16).contentShape(Rectangle())
                    if let processed{
                        VStack(alignment:.leading,spacing:3){
                            Text(notice.level.rawValue).bold()
                            Text("Meter · "+(meterWh.map{num($0,6)+" Wh"} ?? "Unavailable")+"    Processed · "+num(processed,6)+" Wh").monospacedDigit()
                            Text(notice.level == .tracked ? "Cumulative changes were tracked across counter interruptions." : "Check the original readings at the counter change.").foregroundStyle(TileInk.secondary)
                        }
                        Spacer()
                        Text(notice.sample.map{"Inspect sample \($0+1) ↗"} ?? "Open graph ↗").foregroundStyle(actionInk)
                    }
                    }
                }.buttonStyle(.plain).accessibilityLabel(hint).help(hint)
            } else { Color.clear.frame(width:0,height:0) }
        }.task(id:path){
            notice=nil;meterWh=nil
            if processed != nil{
                let pair=await Task.detached(priority:.utility){[path] () -> (CounterNotice?,Double?) in
                    guard let f=try? KMStore.snapshot(path) else{return (nil,nil)}
                    let fields=f.original.split(whereSeparator:{$0.isNewline}).last?.split(separator:",")
                    let value=fields.flatMap{$0.count==7 ? Double($0[4]):nil}
                    return (CounterNotice.read(f.original,f.events,f.uncertain),value.map{abs($0)})
                }.value
                if !Task.isCancelled{notice=pair.0;meterWh=pair.1}
                return
            }
            let result=await Task.detached(priority:.utility){[path] () -> CounterNotice? in
                try? NoticeCache.shared.read(path+".snapshot"){
                    let f=try KMStore.snapshot(path)
                    return CounterNotice.read(f.original,f.events,f.uncertain)
                }
            }.value
            if !Task.isCancelled{notice=result}
        }
    }
}

struct KMEnergyComparison:View {
    let processed,sampled:Double
    var body:some View{
        VStack(alignment:.leading,spacing:4){
            HStack(spacing:18){
                Text("Processed meter · "+num(processed,6)+" Wh")
                Text("Integrated samples · "+num(sampled,6)+" Wh")
                Text("Difference · "+num(processed-sampled,6)+" Wh")
            }.monospacedDigit()
            Text("Full session. The difference subtracts the sample estimate from the processed change. The estimate averages adjacent power magnitudes over each interval. Saved totals are unchanged.")
                .font(.caption).foregroundStyle(TileInk.secondary).fixedSize(horizontal:false,vertical:true)
        }
    }
}

struct KMLibraryComparison:View {
    let path:String
    let count:Int
    let energy:Double
    @State private var info:KMCounterDiagnostics?
    var body:some View{
        Group{
            if let info{KMEnergyComparison(processed:energy-info.firstWh,sampled:info.sampleWh)}
            else{Color.clear.frame(height:0)}
        }.task(id:path){
            let result=await Task.detached(priority:.utility){[path,count] in
                (try? KMStore.archive(path)).flatMap{KMCounterDiagnostics($0,count:count)}
            }.value
            if !Task.isCancelled{info=result}
        }
    }
}
