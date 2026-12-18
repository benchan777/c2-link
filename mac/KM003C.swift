import SwiftUI
import Combine
import CryptoKit

private struct KMRoute:Decodable,Equatable {
    let bus:String,address:Int,serial:String?
    var args:[String] {
        ["--usb-bus="+bus,"--usb-address=\(address)"] + (serial.map{["--usb-serial="+$0]} ?? [])
    }
}
private struct KMEntry:Decodable {
    let key:String,filename:String,sample_count:Int,interval_ms:Int
    var description:String {
        let duration=clockText(Double(max(0,sample_count-1)*interval_ms))
        return "\(filename) · \(sample_count) samples · " + (interval_ms>0 ? "\(interval_ms/1000)s · "+duration : "Unknown interval · JSON only")
    }
}
private struct KMFile:Decodable {
    let key:String,signed:String,csv:String,original:String,events:[Int],uncertain:[Int]
    func save(_ json:Bool){
        let panel=NSSavePanel()
        panel.nameFieldStringValue=json ? "KM003C.json":"KM003C.csv"
        if panel.runModal() == .OK,let url=panel.url {
            do{try Data((json ? signed:csv).utf8).write(to:url,options:.atomic)}
            catch{NSApp.presentError(error)}
        }
    }
}
private enum KMFailure:Error {case changed,timeout,refused,connection}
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

@MainActor private final class KMModel:ObservableObject {
    static let shared=KMModel()
    @Published var routes=[KMRoute]()
    @Published var route:KMRoute?
    @Published var entries=[KMEntry]()
    @Published var saved=[URL]()
    @Published var status="Connect the HID/PC port with a USB data cable."
    @Published var log=[String]()
    @Published var worker:KMWorker?
    private let folder=URL.applicationSupportDirectory.appendingPathComponent("C2 Link/KM003C")
    func reload(){
        saved=((try? FileManager.default.contentsOfDirectory(at:folder,includingPropertiesForKeys:nil)) ?? [])
            .filter{$0.pathExtension=="km"}.sorted{$0.lastPathComponent>$1.lastPathComponent}
    }
    func record(_ text:String){
        status=text;log.insert(Date.now.formatted(date:.omitted,time:.standard)+" · "+text,at:0)
        if log.count>100{log.removeLast()}
    }
    func refresh(){
        guard worker==nil else{return}
        Task {
            guard worker==nil else{return}
            let w=KMWorker();worker=w
            defer{worker=nil}
            do{
                let devices=try await Task.detached{
                    try JSONDecoder().decode([KMRoute].self,from:w.run(["devices"]))
                }.value
                if devices != routes {
                    routes=devices;entries=[];route=nil
                    if devices.count==1 {listAfterScan(devices[0])}
                    else{record(devices.isEmpty ? "USB disconnected":"Choose a KM003C")}
                }
            }catch{routes=[];entries=[];route=nil;record("USB scan failed")}
        }
    }
    private func listAfterScan(_ device:KMRoute){Task{self.start(device)}}
    func start(_ device:KMRoute,_ index:Int?=nil){
        guard worker==nil,routes.contains(device) else{return}
        let w=KMWorker(),folder=self.folder
        worker=w;route=device
        let entry=index.map{entries[$0]}
        if entry==nil{entries=[]}
        let began=Date()
        record(entry==nil ? "Checking catalog":"Downloading")
        Task {
            defer{worker=nil}
            do{
                if let entry,let index {
                    let progress:@Sendable (String)->Void={ [weak self] message in
                        Task{@MainActor in if self?.worker === w{self?.status=message}}
                    }
                    let data=try await Task.detached{
                        let args=device.args+["download","--review-counters","--progress","--index","\(index)","--format","json","--expected-name="+entry.filename,"--expected-samples=\(entry.sample_count)","--expected-interval=\(entry.interval_ms)"]
                        do{return try w.run(args+["--block-reads"],key:entry.key,progress:progress)}
                        catch KMFailure.timeout,KMFailure.refused{
                            progress("Retrying from the beginning")
                            try await Task.sleep(for:.seconds(1))
                            return try w.run(args,key:entry.key,progress:progress)
                        }
                    }.value
                    status="Checking recording…"
                    let path=try await Task.detached{
                        let file=try JSONDecoder().decode(KMFile.self,from:data)
                        guard file.key==entry.key else{throw KMFailure.changed}
                        let id=SHA256.hash(data:Data(file.signed.utf8)).map{String(format:"%02x",$0)}.joined()
                        try FileManager.default.createDirectory(at:folder,withIntermediateDirectories:true)
                        return folder.appendingPathComponent(id+".km")
                    }.value
                    guard !w.cancelled else{throw CancellationError()}
                    if !FileManager.default.fileExists(atPath:path.path){try data.write(to:path,options:.atomic)}
                    reload();record("Saved locally · \(entry.sample_count) samples · \(Int(-began.timeIntervalSinceNow))s")
                }else{
                    entries=try await Task.detached{
                        try JSONDecoder().decode([KMEntry].self,from:w.run(device.args+["metadata","--json"]))
                    }.value
                    record(entries.isEmpty ? "No recordings on meter":"\(entries.count) recordings on meter")
                }
            }catch is CancellationError{record("Cancelled")}
            catch KMFailure.changed{entries=[];record("Recording changed. Refresh and select again.")}
            catch{
                entries=[]
                let reason=(error as? KMFailure).map{String(describing:$0)} ?? "storage or data error"
                record("Import failed · "+reason+" · Check cable and close other meter apps.")
            }
        }
    }
}
private extension KMWorker {var cancelled:Bool{lock.withLock{stopped}}}

private struct KMSaved:View {
    let url:URL
    @ObservedObject var model:KMModel
    @State private var file:KMFile?
    @State private var name="KM003C"
    @State private var timed=false
    @State private var graph=false
    @State private var remove=false
    var body:some View{
        HStack{
            Text(name).lineLimit(1)
            Spacer()
            if let file {
                if timed {
                    Button("Graph"){graph=true}.buttonStyle(.borderedProminent)
                    Button("CSV"){file.save(false)}
                }
                Button("JSON"){file.save(true)}
            }
            Button("Delete",systemImage:"trash"){remove=true}.labelStyle(.iconOnly)
        }.task(id:url){
            do{
                let f=try await Task.detached{[url] in try JSONDecoder().decode(KMFile.self,from:Data(contentsOf:url))}.value
                let meta=(try JSONSerialization.jsonObject(with:Data(f.signed.utf8)) as? [String:Any])?["metadata"] as? [String:Any]
                timed=(meta?["interval_ms"] as? Int ?? 0)>0
                let date=try url.resourceValues(forKeys:[.creationDateKey]).creationDate
                name=(meta?["filename"] as? String ?? "KM003C")+" · Imported "+(date?.formatted() ?? "—")
                file=f
            }catch{name="Unable to read local recording"}
        }.confirmationDialog("Delete local KM003C recording?",isPresented:$remove){
            Button("Delete",role:.destructive){do{try FileManager.default.removeItem(at:url);model.reload()}catch{NSApp.presentError(error)}}
        }.sheet(isPresented:$graph){
            if let file{KMChart(source:file,close:{graph=false}).frame(minWidth:900,minHeight:650)}
        }
    }
}
private struct KMChart:View {
    let source:KMFile,close:()->Void
    @State private var pair=[Snapshot]()
    @State private var failed=false
    var body:some View{
        VStack{
            HStack{
                Button("Back",action:close)
                Text("KM003C · USB · \(source.events.count) counter events · \(source.uncertain.count) uncertain")
                Spacer()
                Button("Processed CSV"){source.save(false)}
                Button("Signed JSON"){source.save(true)}
            }.padding(8)
            if pair.count==2{GraphViewer(file:pair[0],original:pair[1],close:close,events:Set(source.events),uncertain:Set(source.uncertain))}
            else if failed{Text("Invalid recording")}else{ProgressView()}
        }.task{
            pair=await Task.detached{[source] in
                [source.csv,source.original].compactMap{ (csv:String) -> Snapshot? in
                    csv.withCString{ptr in kmSeries(ptr).map{Snapshot($0,km:true)}}
                }
            }.value
            failed=pair.count != 2
        }
    }
}

struct KMPanel:View {
    @ObservedObject private var model=KMModel.shared
    var body:some View{
        VStack(alignment:.leading,spacing:10){
            HStack{
                Label("POWER-Z KM003C · USB",systemImage:"cable.connector").font(.headline)
                Spacer()
                if let w=model.worker{ProgressView().controlSize(.small);Button("Cancel"){w.stop()}}
                else{Button("Refresh"){if let route=model.route{model.start(route)}else{model.refresh()}}}
            }
            Text(model.status).foregroundStyle(.secondary)
            if model.routes.count>1 {
                ForEach(model.routes.indices,id:\.self){i in
                    Button("KM003C · USB \(model.routes[i].bus) · address \(model.routes[i].address)"){model.start(model.routes[i])}
                }
            }
            if let route=model.route{
                ForEach(model.entries.indices,id:\.self){i in
                    let e=model.entries[i]
                    HStack{Text(e.description);Spacer();Button("Import"){model.start(route,i)}.disabled(e.sample_count==0 || model.worker != nil)}
                }
            }
            Text("Saved locally · Excluded from sync").font(.subheadline)
            LazyVStack{ForEach(model.saved,id:\.self){url in KMSaved(url:url,model:model)}}
            DisclosureGroup("USB diagnostics"){
                Text(model.log.joined(separator:"\n")).textSelection(.enabled).font(.caption.monospaced())
            }
        }.padding().background(surface,in:RoundedRectangle(cornerRadius:16))
        .task{
            model.reload()
            while !Task.isCancelled {model.refresh();do{try await Task.sleep(for:.seconds(4))}catch{return}}
        }
    }
}
