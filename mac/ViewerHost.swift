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
        return Snapshot(p,metadata:(path,date,detail,ViewerCSV(csv)))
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
    @State private var meter:MeterGraph?
    @State private var loadingTitle=""
    @State private var message=""
    @State private var live=false
    @State private var visible=true
    @State private var adding=false
    @State private var saved:ExternalCSV.Copy?
    @State private var importError=""
    @Environment(\.dismiss) private var dismiss
    var body:some View {
        VStack(spacing:0){
            if !message.isEmpty{Text(message).foregroundStyle(.orange)}
            if key.hasPrefix("preview-"),let snapshot{
                HStack{
                    if let saved{
                        Label(saved.reused ? "Already in Recordings":"Added to Recordings",systemImage:"checkmark.circle")
                    }else{
                        Text("Preview · Not saved or synced")
                        Spacer()
                        Button("Add to Recordings",systemImage:"tray.and.arrow.down"){
                            adding=true
                            Task{
                                saved=await desk.addCSV(snapshot)
                                if saved==nil{importError=desk.problem;desk.problem=""}
                                adding=false
                            }
                        }.disabled(adding).buttonStyle(.borderedProminent)
                    }
                }.padding(8)
                if !importError.isEmpty && saved==nil{Text(importError).foregroundStyle(.red)}
            }
            if let meter{KMChart(graph:meter,key:key,desk:desk)}
            else if let snapshot{GraphViewer(file:snapshot,close:{dismiss()},live:live,previewCSV:key.hasPrefix("preview-"))}
            else if message.isEmpty{
                VStack(spacing:12){
                    Text(loadingTitle).font(.headline).lineLimit(2)
                    ProgressView("Loading recording…")
                }.frame(maxWidth:.infinity,maxHeight:.infinity)
            }
        }.frame(minWidth:760,minHeight:580).tint(actionInk)
        .background(WindowActivity(visible:$visible))
        .task(id:key){
            let path=CsvStore().recent.first{viewerKey($0)==key}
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

@MainActor extension Desk {
    func importCSV(open:Bool){
        let panel=NSOpenPanel()
        panel.allowedContentTypes=[.commaSeparatedText]
        panel.prompt=open ? "Import & Open":"Import CSV"
        panel.message="Save a copy in Recordings. Saved copies are included in optional sync."
        guard panel.runModal() == .OK,let url=panel.url else{return}
        Task{
            guard let file=await Task.detached(priority:.userInitiated,operation:{Snapshot.library(url.path)}).value else{
                problem="Cannot open this CSV. Choose a compatible seven-column recording."
                return
            }
            if let result=await addCSV(file){
                if open{showRecording(result.path)}
                else{libraryFocus=result.path;go(2)}
            }
        }
    }

    func addCSV(_ file:Snapshot) async ->ExternalCSV.Copy?{
        let nas=Synology.shared,store=CsvStore()
        guard !nas.busy,!nas.editingLibrary else{problem="Recordings are busy. Retry after sync finishes.";return nil}
        nas.editingLibrary=true
        defer{nas.editingLibrary=false}
        do{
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
        }catch{problem="CSV import failed. "+error.localizedDescription;return nil}
    }
}

struct CSVActions:View {
    @EnvironmentObject private var desk:Desk
    var body:some View{
        Button("Open CSV…",systemImage:"eye"){desk.go(20)}.help("Preview without saving or syncing")
        Button("Import CSV…",systemImage:"tray.and.arrow.down"){desk.importCSV(open:false)}
        Button("Import & Open…",systemImage:"chart.xyaxis.line"){desk.importCSV(open:true)}
    }
}
