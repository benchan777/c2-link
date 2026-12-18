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
        let names=UserDefaults.standard.data(forKey:"labels").flatMap{try? JSONDecoder().decode([String:String].self,from:$0)}
        let title=names?[path] ?? url.deletingPathExtension().lastPathComponent
        let date=(try? url.resourceValues(forKeys:[.contentModificationDateKey]).contentModificationDate?.formatted()) ?? ""
        return Snapshot(p,metadata:(title,date,detail,ViewerCSV(csv)))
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
        return Snapshot(p,metadata:(title,date,meter,csv.appending(suffix)))
    }
    @MainActor func saveCopy(){
        let panel=NSSavePanel()
        panel.nameFieldStringValue=title+".csv"
        guard panel.runModal() == .OK,let url=panel.url,!CsvStore.active(url.path) else{return}
        Task{
            do{
                try await Task.detached{[csv] in try csv.data.write(to:url,options:.atomic)}.value
                c2rememberExport(url.path,meter)
            }catch{NSApp.presentError(error)}
        }
    }
}

struct ViewerHost:View {
    let key:String
    let desk:Desk
    @State private var snapshot:Snapshot?
    @State private var meter:KMFile?
    @State private var message=""
    @State private var live=false
    @State private var visible=true
    @Environment(\.dismiss) private var dismiss
    var body:some View {
        VStack(spacing:0){
            if !message.isEmpty{Text(message).foregroundStyle(.orange)}
            if let meter{KMChart(source:meter)}
            else if let snapshot{GraphViewer(file:snapshot,close:{dismiss()},live:live)}
            else if message.isEmpty{ProgressView()}
        }.frame(minWidth:760,minHeight:580).tint(aqua)
        .background(WindowActivity(visible:$visible))
        .task(id:key){
            let path=CsvStore().recent.first{viewerKey($0)==key}
            snapshot=desk.pending.removeValue(forKey:key)
            guard let path else{
                if snapshot==nil{message="This recording is no longer available."}
                return
            }
            if KMStore.owns(path){
                do{
                    var source=try await Task.detached{try KMStore.snapshot(path)}.value
                    source.displayTitle=CsvStore().labels[path] ?? UserDefaults.standard.string(forKey:"km.name."+path) ?? "KM003C"
                    meter=source
                }catch{message="Could not read this meter recording."}
                return
            }
            live=activeGraphPath()==path
            if snapshot==nil{snapshot=await Task.detached{Snapshot.library(path)}.value}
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
