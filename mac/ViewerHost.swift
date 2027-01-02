import SwiftUI

// Persist only an opaque key in scene restoration. A restored window must still
// resolve to an existing library entry. Never substitute the current BLE session.
func viewerKey(_ path:String)->String {Data(path.utf8).fingerprint}
func activeGraphPath()->String {
    if !info(16).isEmpty{return info(16)}
    if flag(15){return info(18)}
    return info(17)
}

extension Snapshot {
    static func library(_ path:String)->Snapshot?{
        var bytes:UnsafeMutableRawPointer?,meter:UnsafeMutableRawPointer?
        guard let p=c2librarySnapshot(path,&bytes,&meter) else{return nil}
        let csv=bytes.map{Unmanaged<NSData>.fromOpaque($0).takeRetainedValue() as Data} ?? Data()
        let detail=meter.map{Unmanaged<NSString>.fromOpaque($0).takeRetainedValue() as String} ?? ""
        let url=URL(fileURLWithPath:path)
        let date=(try? url.resourceValues(forKeys:[.contentModificationDateKey]).contentModificationDate?.formatted()) ?? ""
        return Snapshot(p,metadata:(path,timestamp(path,date),detail,ViewerCSV(csv)))
    }
    func growing(_ path:String)throws->Snapshot{
        let reader=try FileHandle(forReadingFrom:URL(fileURLWithPath:path))
        defer{try? reader.close()}
        try reader.seek(toOffset:UInt64(csv.count))
        guard var suffix=try reader.readToEnd(),!suffix.isEmpty else{return self}
        guard let end=suffix.lastIndex(of:10) else{return self}
        suffix=Data(suffix.prefix(through:end))
        guard let header=csv.header else{throw CocoaError(.fileReadCorruptFile)}
        let text=String(decoding:header+suffix,as:UTF8.self)
        guard let p=c2appendSnapshot(ptr,text) else{throw CocoaError(.fileReadCorruptFile)}
        return Snapshot(p,metadata:(path,date,meter,csv.appending(suffix)))
    }
    @MainActor func saveCopy(remember:Bool){
        let panel=NSSavePanel()
        panel.nameFieldStringValue=title+".csv"
        guard panel.runModal() == .OK,let url=panel.url,!CsvStore.active(url.path) else{return}
        Task{
            do{
                try await Task.detached{[csv] in try csv.data.write(to:url,options:.atomic)}.value
                if remember{c2rememberExport(url.path,meter)}
            }catch{NSApp.presentError(error)}
        }
    }
}

// Keep only completed, immutable recordings. Scene selection, zoom and live
// append state remain local to each viewer.
struct MeterGraph:Sendable{
    let source:KMFile
    let pair:[Snapshot]
    let diagnostics:KMCounterDiagnostics?
    init(_ path:String)throws{
        let file=try KMStore.titledSnapshot(path)
        source=file
        let snapshots=[file.csv,file.original].compactMap{csv in
            csv.withCString{ptr in kmSeries(ptr).map{Snapshot($0,km:true,meterTitle:file.displayTitle,imported:file.imported)}}
        }
        guard snapshots.count==2 else{throw CocoaError(.fileReadCorruptFile)}
        pair=snapshots
        diagnostics=(try? KMStore.unpack(file.wire)).flatMap{KMCounterDiagnostics($0,count:snapshots[0].count)}
    }
}

private actor GraphCache{
    static let shared=GraphCache()
    enum Entry:Sendable{
        case meter(MeterGraph)
        case csv(Snapshot)
    }
    private struct Revision:Equatable{
        let file:String
        let snapshot:String?
        let label:String?
    }
    private var recent=[(String,Revision,Entry)]()
    private func revision(_ path:String)->Revision?{
        guard let file=MeterMerge.stamp(path) else{return nil}
        let sidecar=MeterMerge.stamp(path+".snapshot")
        if KMStore.owns(path) && sidecar==nil{return nil}
        return Revision(file:file,snapshot:sidecar,label:Recording.savedLabel(path))
    }
    func load(_ path:String)throws->Entry?{
        let stamp=revision(path)
        if let i=recent.firstIndex(where:{$0.0==path}){
            let old=recent.remove(at:i)
            if old.1==stamp{recent.append(old);return old.2}
        }
        let entry:Entry
        let count:Int
        if KMStore.owns(path){
            let graph=try MeterGraph(path)
            entry = .meter(graph)
            count=graph.pair[0].count
        }else if let file=Snapshot.library(path){
            entry = .csv(file)
            count=file.count
        }else{return nil}
        if let stamp,count<=100000,revision(path)==stamp{
            if recent.count>=3{recent.removeFirst()}
            recent.append((path,stamp,entry))
        }
        return entry
    }
}

struct ViewerHost:View {
    let key:String
    let desk:Desk
    @State private var snapshot:Snapshot?
    @State private var second:Snapshot?
    @State private var comparing=false
    @State private var meter:MeterGraph?
    @State private var loadingTitle=""
    @State private var message=""
    @State private var live=false
    @State private var visible=true
    @Environment(\.dismiss) private var dismiss
    var body:some View {
        VStack(spacing:0){
            if !message.isEmpty{Text(message).foregroundStyle(.orange)}
            if let snapshot,let second {
                CSVComparison(a:snapshot,b:second,done:{
                    if key.hasPrefix("pair-"){dismiss()}else{self.second=nil}
                })
            }else if let meter{KMChart(graph:meter,key:key,desk:desk)}
            else if let snapshot{GraphViewer(file:snapshot,close:{dismiss()},live:live,previewCSV:key.hasPrefix("preview-"))}
            else if message.isEmpty{
                VStack(spacing:12){
                    Text(loadingTitle).font(.headline).lineLimit(2)
                    ProgressView("Loading recording…")
                }.frame(maxWidth:.infinity,maxHeight:.infinity)
            }
        }.frame(minWidth:760,minHeight:580).tint(actionInk)
        .overlay(alignment:.bottom){CSVReceipt(desk:desk,route:key)}
        .modifier(CSVDrop(desk:desk))
        .toolbar {
            if let snapshot,!live,meter==nil,second==nil {
                Button("Compare with CSV…",systemImage:"arrow.left.arrow.right"){
                    let panel=NSOpenPanel()
                    panel.allowedContentTypes=[.commaSeparatedText]
                    panel.prompt="Compare"
                    panel.message="Compare with "+snapshot.title+" without importing."
                    guard panel.runModal() == .OK,let url=panel.url else{return}
                    comparing=true
                    Task {
                        defer{comparing=false}
                        if let other=await readCSV(url){
                            desk.preview(snapshot,with:other)
                            message=""
                        }else{message="Could not compare this file. Choose a compatible seven-column CSV."}
                    }
                }.disabled(comparing).help("Compare with CSV…")
            }
        }
        .background(WindowActivity(visible:$visible))
        .task(id:key){
            let path=CsvStore().recent.first{viewerKey($0)==key}
            second=desk.comparisons.removeValue(forKey:key)
            snapshot=desk.pending.removeValue(forKey:key)
            guard let path else{
                if snapshot==nil{message="This recording is no longer available."}
                return
            }
            loadingTitle=desk.loadingName?.key==key ? (desk.loadingName?.title ?? "") : Recording.resolve(Recording.savedLabel(path),fallback:URL(fileURLWithPath:path).deletingPathExtension().lastPathComponent)
            live=activeGraphPath()==path
            if !live && (snapshot==nil || KMStore.owns(path)){
                do{
                    switch try await GraphCache.shared.load(path){
                    case .meter(let result):meter=result;return
                    case .csv(let result):snapshot=result
                    case nil:break
                    }
                }catch{message="Could not read this meter recording.";return}
            }else if snapshot==nil{
                snapshot=await Task.detached{Snapshot.library(path)}.value
            }
            if snapshot==nil{message="Waiting for the first saved sample."}
            while live && !Task.isCancelled {
                do {
                    try await Task.sleep(for:.seconds(1))
                    let current=activeGraphPath()==path
                    if current && !visible{continue}
                    let previous=snapshot
                    let next=try await Task.detached(priority:.utility){
                        if let previous{return try previous.growing(path) as Snapshot?}
                        return Snapshot.library(path)
                    }.value
                    try Task.checkCancellation()
                    if let next,next !== previous {snapshot=next;message=""}
                    if flag(16) && current {message="Save failed. Showing the last saved samples."}
                    if !current{live=false}
                }catch is CancellationError{return}
                catch{message="Could not refresh this recording. Last saved samples retained.";live=false}
            }
            if snapshot==nil{message="No saved samples. Check the recording in Recordings."}
        }
    }
}

func readCSV(_ url:URL) async -> Snapshot? {
    await Task.detached(priority:.userInitiated){
        let accessing=url.startAccessingSecurityScopedResource()
        defer{if accessing{url.stopAccessingSecurityScopedResource()}}
        return Snapshot.library(url.path)
    }.value
}

struct CSVDrop:ViewModifier {
    let desk:Desk
    @State private var targeted=false
    @State private var dropped:(DropSession.ID,CSVIntent)?
    private var intent:CSVIntent {
        let flags=NSEvent.modifierFlags
        return .drop(option:flags.contains(.option),shift:flags.contains(.shift))
    }
    func body(content:Content)->some View{
        content.contentShape(Rectangle())
            .dropDestination(for:URL.self,isEnabled:true){urls,session in
                // Finder can finish transferring URLs after the user releases the keys.
                let action=dropped.flatMap{$0.0==session.id ? $0.1:nil} ?? intent
                desk.receiveCSVs(urls,action)
            }
            .onDropSessionUpdated{session in
                switch session.phase {
                case .entering,.active:targeted=true
                case .ended:
                    dropped=(session.id,intent)
                    targeted=false
                default:targeted=false
                }
            }
            .overlay {
                if targeted {
                    TimelineView(.periodic(from:.now,by:0.1)){_ in
                        VStack(spacing:8){
                            Label(intent.rawValue+" CSV files",systemImage:"doc.badge.plus").font(.title2.bold())
                            Text("Drop to preview   ·   ⌥ Import only   ·   ⇧ Import & open")
                        }.padding(22).background(.regularMaterial,in:RoundedRectangle(cornerRadius:16))
                    }.allowsHitTesting(false)
                }
            }
    }
}

@MainActor extension Desk {
    func importCSV(open:Bool){pickCSV(open ? .saveAndOpen:.save)}

    func pickCSV(_ intent:CSVIntent){
        let panel=NSOpenPanel()
        panel.allowedContentTypes=[.commaSeparatedText]
        panel.allowsMultipleSelection=true
        panel.prompt=intent.rawValue
        switch intent {
        case .compare:panel.message="Select exactly two recordings to compare without saving or syncing."
        case .preview:panel.message="Open each CSV in a separate preview without saving or syncing."
        default:panel.message="Save copies in Recordings. Saved copies are included in optional sync."
        }
        guard panel.runModal() == .OK else{return}
        receiveCSVs(panel.urls,intent)
    }

    func preview(_ file:Snapshot,with other:Snapshot?=nil){
        let key=(other==nil ? "preview-":"pair-")+UUID().uuidString
        pending[key]=file
        comparisons[key]=other
        showGraph?(key)
        Task{[weak self] in
            try? await Task.sleep(for:.seconds(30))
            self?.pending[key]=nil
            self?.comparisons[key]=nil
        }
    }

    func receiveCSVs(_ urls:[URL],_ intent:CSVIntent){
        if intent == .compare && urls.count != 2 {
            showMain?()
            problem="Select exactly two CSV files to compare."
            return
        }
        Task {
            let saving=intent == .save || intent == .saveAndOpen
            let nas=Synology.shared
            if saving {
                guard !nas.busy,!nas.editingLibrary else{
                    showMain?()
                    problem="Recordings are busy. Retry after sync finishes."
                    return
                }
                nas.editingLibrary=true
            }
            defer{if saving{nas.editingLibrary=false}}
            var first:Snapshot?
            var failures=[String]()
            var last:ExternalCSV.Copy?
            var saved=0,reused=0
            for url in urls {
                guard CSVIntent.accepts(url) else{failures.append(url.lastPathComponent);continue}
                if intent == .preview,CsvStore().recent.contains(url.path){
                    showRecording(url.path)
                    continue
                }
                guard let file=await readCSV(url) else{failures.append(url.lastPathComponent);continue}
                switch intent {
                case .compare:
                    if let first{preview(first,with:file)}else{first=file}
                case .preview:preview(file)
                case .save,.saveAndOpen:
                    do{
                        let result=try await saveCSV(file)
                        last=result
                        if result.reused{reused+=1}else{saved+=1}
                        if intent == .saveAndOpen{showRecording(result.path)}
                    }catch{failures.append(url.lastPathComponent+" — "+error.localizedDescription)}
                }
            }
            if let last {
                let summary=urls.count==1 ? last.confirmation:"Saved \(saved) · Reused \(reused)"
                csvReceipt=ImportReceipt(route:intent == .save ? "library":viewerKey(last.path),message:summary)
                if intent == .save{showMain?();libraryFocus=last.path;go(2)}
            }
            if !failures.isEmpty{
                showMain?()
                problem="Could not process \(failures.count) file(s). Choose compatible seven-column CSVs.\n"+failures.prefix(5).joined(separator:"\n")
            }
        }
    }

    func addCSV(_ file:Snapshot) async ->ExternalCSV.Copy?{
        let nas=Synology.shared
        guard !nas.busy,!nas.editingLibrary else{problem="Recordings are busy. Retry after sync finishes.";return nil}
        nas.editingLibrary=true
        defer{nas.editingLibrary=false}
        do{return try await saveCSV(file)}
        catch{problem="CSV import failed. "+error.localizedDescription;return nil}
    }

    private func saveCSV(_ file:Snapshot) async throws -> ExternalCSV.Copy{
        let nas=Synology.shared,store=CsvStore()
        let paths=store.recent.filter{!CsvStore.active($0)}
        let root=try FileManager.default.url(for:.applicationSupportDirectory,in:.userDomainMask,appropriateFor:nil,create:true).appendingPathComponent("C2 Link")
        let copy=try await Task.detached(priority:.userInitiated){
            try ExternalCSV.save(file.csv.data,paths:paths,root:root)
        }.value
        guard CsvStore.stamp(copy.path)==copy.stamp,!CsvStore.active(copy.path),
              !copy.reused || store.recent.contains(copy.path) else{throw SyncFailure("Recording changed. Retry the import.")}
        if !copy.reused {
            var labels=store.labels
            labels[copy.path]=file.title
            store.labels=labels
            c2rememberExport(copy.path,file.meter)
            nas.wake()
        }
        return copy
    }
}

struct CSVActions:View {
    @EnvironmentObject private var desk:Desk
    var body:some View{
        Button("Open CSV (Preview)…",systemImage:"eye"){desk.pickCSV(.preview)}.help("Preview without saving or syncing")
        Button("Compare Two CSVs…",systemImage:"arrow.left.arrow.right"){desk.pickCSV(.compare)}
        Divider()
        Button("Import CSV…",systemImage:"tray.and.arrow.down"){desk.importCSV(open:false)}
        Button("Import & Open…",systemImage:"chart.xyaxis.line"){desk.importCSV(open:true)}
    }
}

struct ImportReceipt:Identifiable {
    let id=UUID()
    let route:String
    let message:String
}

struct CSVReceipt:View {
    @ObservedObject var desk:Desk
    let route:String
    var body:some View{
        if let receipt=desk.csvReceipt,receipt.route==route{
            Label(receipt.message,systemImage:"checkmark.circle.fill")
                .font(.callout.bold()).padding(10).background(.regularMaterial,in:Capsule())
                .padding(.bottom,20).allowsHitTesting(false)
                .task(id:receipt.id){
                    do{try await Task.sleep(for:.seconds(3))}catch{return}
                    if desk.csvReceipt?.id==receipt.id{desk.csvReceipt=nil}
                }
                .onDisappear{if desk.csvReceipt?.id==receipt.id{desk.csvReceipt=nil}}
        }
    }
}
