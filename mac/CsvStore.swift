import Foundation

@MainActor final class CsvStore:LocalLibrary {
    let prefs=UserDefaults.standard
    var paths=[UUID:String]()
    var skipped=0
    var history=[SessionHeader]()
    var recent:[String] {
        get {prefs.stringArray(forKey:"C2RecentCSV") ?? []}
        set {prefs.set(newValue,forKey:"C2RecentCSV")}
    }
    nonisolated static func key(_ p:String)->String {"c2sync.file."+Data(p.utf8).fingerprint}
    static func id(_ path:String)->String? { UserDefaults.standard.string(forKey:key(path)) }
    static func active(_ p:String)->Bool {p==info(16)||p==info(17)||p==info(18)}
    nonisolated static func stamp(_ p:String)->String? {
        guard let a=try? FileManager.default.attributesOfItem(atPath:p),let d=a[.modificationDate] as? Date,let size=a[.size] as? NSNumber,size.intValue>Wire.header.count+2 else{return nil}
        return "\(size)-\(d.timeIntervalSince1970)"
    }
    func scan() async throws {
        let files=recent
        let stamps=await Task.detached(priority:.utility){files.map{Self.stamp($0)}}.value
        for (p,stamp) in zip(files,stamps) {
            guard let stamp,!Self.active(p) else{continue}
            if let size=Int(stamp.prefix(while:{$0.isNumber})),size>Wire.limit {
                skipped+=1
                continue
            }
            let k=Self.key(p)
            var id=Self.id(p).flatMap{UUID(uuidString:$0)}
            if id==nil || prefs.string(forKey:k+".stamp") != stamp {
                let usb=prefs.bool(forKey:k+".usb") || URL(fileURLWithPath:p).lastPathComponent.hasPrefix("USB Slot ") || prefs.bool(forKey:"C2USB."+p)
                let prior=id
                id=try await Task.detached(priority:.utility){ () throws -> UUID? in
                    if KMStore.owns(p){
                        let base=try Wire.kmID(KMStore.archive(p))
                        if let prior,Wire.matches(base,prior){return prior}
                        return base
                    }
                    if !usb{return UUID()}
                    let base=try Wire.validate(Data(contentsOf:URL(fileURLWithPath:p)),usb:true)
                    if let prior,let base,Wire.matches(base,prior){return prior}
                    return base
                }.value
                guard recent.contains(p),!Self.active(p),let id else{continue}
                prefs.set(id.uuidString.lowercased(),forKey:k)
                prefs.set(stamp,forKey:k+".stamp")
                prefs.set(usb,forKey:k+".usb")
                prefs.set(Int64((URL(fileURLWithPath:p).fileDate ?? Date()).timeIntervalSince1970*1000),forKey:k+".time")
            }
            guard let id,paths[id]==nil else{continue}
            paths[id]=p
            history.append(SessionHeader(id:id,revision:stamp))
        }
    }
    func freshImport(_ id:UUID)->Bool {
        guard let path=paths[id],let stamp=prefs.string(forKey:Self.key(path)+".import") else{return false}
        return stamp==prefs.string(forKey:Self.key(path)+".stamp")
    }
    func bindImport(_ id:UUID,to replacement:UUID)throws {
        guard let path=paths[id],let index=history.firstIndex(where:{$0.id==id}),
              recent.contains(path),!locked(id),Self.stamp(path)==history[index].revision,
              id==replacement || paths[replacement]==nil else{throw SyncFailure("Import changed during sync. Retry.")}
        let key=Self.key(path)
        prefs.set(replacement.uuidString.lowercased(),forKey:key)
        prefs.removeObject(forKey:key+".import")
        paths.removeValue(forKey:id)
        paths[replacement]=path
        history[index]=SessionHeader(id:replacement,revision:history[index].revision)
    }
    func locked(_ id:UUID)->Bool {
        guard let p=paths[id] else{
            return [Int32(16),17,18].contains{field in
                let path=info(field)
                return !path.isEmpty && Self.id(path)==id.uuidString.lowercased()
            }
        }
        return Self.active(p) || Self.id(p) != id.uuidString.lowercased()
    }
    func load(_ id:UUID) async throws -> Session {
        guard let p=paths[id],!locked(id) else{throw SyncFailure("Recording is busy.")}
        let k=Self.key(p),usb=prefs.bool(forKey:k+".usb"),time=Int64(prefs.integer(forKey:k+".time"))
        let revision=prefs.string(forKey:k+".stamp")
        return try await Task.detached(priority:.utility){
            let url=URL(fileURLWithPath:p)
            guard let size=try url.resourceValues(forKeys:[.fileSizeKey]).fileSize,size<=Wire.limit else{throw SyncFailure("Recording exceeds 16 MiB.")}
            let bytes=try KMStore.owns(p) ? KMStore.archive(p) : Data(contentsOf:url)
            try checkedSync(Self.stamp(p)==revision,"Recording changed during sync. Retry.")
            return Session(id:id,usb:usb,time:time,csv:bytes)
        }.value
    }
    func install(_ s:Session) async throws {
        let url=try await Task.detached(priority:.utility){
            if s.km {return try KMStore.restore(s.csv,expected:s.id)}
            let dir=try FileManager.default.url(for:.applicationSupportDirectory,in:.userDomainMask,appropriateFor:nil,create:true).appendingPathComponent("C2 Link/Synced")
            try FileManager.default.createDirectory(at:dir,withIntermediateDirectories:true)
            let target=dir.appendingPathComponent(s.id.uuidString+".csv")
            if FileManager.default.fileExists(atPath:target.path) {
                try checkedSync(try Data(contentsOf:target)==s.csv,"A local copy differs. Both preserved.")
            } else {
                try s.csv.write(to:target,options:.atomic)
                if s.time>0 {try FileManager.default.setAttributes([.modificationDate:Date(timeIntervalSince1970:Double(s.time)/1000)],ofItemAtPath:target.path)}
            }
            return target
        }.value
        let p=url.path,k=Self.key(p)
        guard let stamp=Self.stamp(p) else{throw SyncFailure("Could not install recording.")}
        prefs.removeObject(forKey:k+".import")
        prefs.set(s.id.uuidString.lowercased(),forKey:k)
        prefs.set(stamp,forKey:k+".stamp")
        prefs.set(s.usb,forKey:k+".usb")
        prefs.set(s.time,forKey:k+".time")
        if s.usb {prefs.set(p,forKey:"c2sync.usb."+String(s.csv.fingerprint.prefix(24)))}
        paths[s.id]=p
        history.append(SessionHeader(id:s.id,revision:stamp))
        if !recent.contains(p){recent=[p]+recent}
    }
    func erase(_ id:UUID) async throws {
        guard let p=paths[id],!locked(id) else{return}
        // Removing from Mac history never unlinks a user's original CSV.
        try checkedSync(Self.stamp(p)==prefs.string(forKey:Self.key(p)+".stamp"),"Local recording changed. Retry.")
        recent=recent.filter{$0 != p}
    }
    var labels:[String:String] {
        get {(try? JSONDecoder().decode([String:String].self,from:prefs.data(forKey:"labels") ?? Data())) ?? [:]}
        set {prefs.set(try? JSONEncoder().encode(newValue),forKey:"labels")}
    }
    func origin(_ id:UUID,original:Bool) async -> CaptureOrigin? {
        guard let p=paths[id],let stamp=prefs.string(forKey:Self.key(p)+".stamp") else{return nil}
        if let cached=Recording.capture(p,revision:stamp){return cached}
        if KMStore.owns(p){
            // Legacy downloads have an explicit zero packet time. Hardware imports
            // registered their stamp without a time, or were indexed with a file date.
            let time=prefs.object(forKey:Self.key(p)+".time") as? NSNumber
            guard original,time?.int64Value != 0,Self.stamp(p)==stamp,
                  let date=URL(fileURLWithPath:p).fileDate else{return nil}
            let ms=Int64((date.timeIntervalSince1970*1000).rounded())
            guard (1...253402300799999).contains(ms) else{return nil}
            return CaptureOrigin(start:ms,kind:"KM003C",estimated:true)
        }
        guard original,!p.contains("/C2 Link/Synced/") else{return nil}
        return await Task.detached(priority:.utility){ () -> CaptureOrigin? in
            let row=Recording(p)
            guard row.revision==stamp,row.samples>0 else{return nil}
            let ms=Int64((row.date.timeIntervalSince1970*1000).rounded())
            guard (1...253402300799999).contains(ms) else{return nil}
            return CaptureOrigin(start:ms,kind:row.origin ?? "CSV",estimated:row.estimated)
        }.value
    }
    func setOrigin(_ info:CaptureOrigin,_ id:UUID)throws{
        guard let p=paths[id] else{return}
        let k=Self.key(p)
        try checkedSync(KMStore.owns(p) == (info.kind=="KM003C"))
        try checkedSync(prefs.bool(forKey:k+".usb") == (info.kind=="USB"))
        prefs.set(info.bytes,forKey:"c2sync.origin."+id.uuidString.lowercased())
    }
    func title(_ id:UUID)->String {labels[paths[id] ?? ""] ?? ""}
    func setTitle(_ text:String,_ id:UUID){if let p=paths[id]{labels[p]=text}}
}
private extension URL {
    var fileDate:Date? {try? resourceValues(forKeys:[.contentModificationDateKey]).contentModificationDate}
}

extension CsvStore {
    // Repoint the local index only. Never overwrite a destination binding or
    // infer ownership of an existing NAS recording from a filename.
    func locate(_ row:Recording,at path:String,ledger:SyncLedger?,blocked:@MainActor ()->Bool) async throws {
        let old=row.id,src=Self.key(old),dest=Self.key(path)
        let id=Self.id(old)
        let usb=id==nil ? prefs.bool(forKey:"C2USB."+old) : prefs.bool(forKey:src+".usb")
        let time=Int64(prefs.integer(forKey:src+".time"))
        let key=id.flatMap{ledger?.value("key."+$0)} ?? ""
        func check()throws {
            guard !blocked(),recent.contains(old),!Self.active(old),!Self.active(path),
                  Self.id(old)==id, MeterMerge.stamp(old)==row.revision,
                  row.fileIssue != nil else{throw SyncFailure("Library changed. Check the library and try again.")}
            guard !recent.contains(path),Self.id(path)==nil,
                  !KMStore.owns(old),!KMStore.owns(path),MergeMap.read(old)==nil,MergeMap.read(path)==nil,
                  !old.hasSuffix("/Merged.csv") else{throw SyncFailure("Choose an unlisted CSV. Restore managed recordings with their original folders.")}
            if let id {
                guard ledger?.deleted(id) != true,!recent.contains(where:{$0 != old && Self.id($0)==id}) else{
                    throw SyncFailure("This recording is already linked or marked for deletion.")
                }
            }
        }
        try check()
        let match=try await Task.detached(priority:.utility){
            try LocatedCSV.verify(path,identity:id,usb:usb,time:time,remoteKey:key)
        }.value
        try check()
        guard MeterMerge.stamp(path)==match.revision else{throw SyncFailure("Selected CSV changed. Try again.")}
        let meter=prefs.string(forKey:match.meterPrefix+old)
        if id==nil,usb,meter==nil{throw SyncFailure("This CSV does not match the original USB export.")}
        var metadata=[String:Data]()
        for field in ["labels","notes","favorites"] {
            guard let bytes=prefs.data(forKey:field) else{continue}
            var values=try JSONDecoder().decode([String:String].self,from:bytes)
            guard values[path]==nil else{throw SyncFailure("The selected path already has recording metadata.")}
            if let value=values.removeValue(forKey:old){
                values[path]=value
                metadata[field]=try JSONEncoder().encode(values)
            }
        }
        for (field,bytes) in metadata{prefs.set(bytes,forKey:field)}
        if let id{
            prefs.set(id,forKey:dest)
            prefs.set(match.revision,forKey:dest+".stamp")
            prefs.set(usb,forKey:dest+".usb")
            prefs.set(time,forKey:dest+".time")
            if let original=prefs.string(forKey:src+".import"),original==prefs.string(forKey:src+".stamp"){
                prefs.set(match.revision,forKey:dest+".import")
            }
            if usb{prefs.set(path,forKey:"c2sync.usb."+String(match.fingerprint.prefix(24)))}
        }
        if let date=prefs.object(forKey:src+".usbImportedAt") as? Date{
            prefs.set(date,forKey:dest+".usbImportedAt")
        }
        if let meter{prefs.set(meter,forKey:match.meterPrefix+path)}
        if usb{prefs.set(true,forKey:"C2USB."+path)}
        if let start=prefs.object(forKey:"C2Start."+old) as? Date{prefs.set(start,forKey:"C2Start."+path)}
        if let source=prefs.dictionary(forKey:"C2Origin."+old)?["source"] as? String,
           let a=try? FileManager.default.attributesOfItem(atPath:path),let date=a[.modificationDate],let size=a[.size] {
            prefs.set(["source":source,"date":date,"size":size],forKey:"C2Origin."+path)
        }
        recent=recent.map{$0==old ? path:$0}
        for suffix in ["",".stamp",".usb",".time",".import",".usbImportedAt"]{prefs.removeObject(forKey:src+suffix)}
    }
}

// A path, a sync generation and a meter reading are different identities.
// Never use a slot number, the meter totals or a truncated hash as proof.
enum SlotArchive {
    static func equivalent(_ a:Data,_ b:Data)->Bool {
        if a==b{return true}
        let left=a.split(separator:10), right=b.split(separator:10)
        guard left.count==right.count else{return false}
        // Both inputs have passed Wire.validate. Compare derived fields too.
        for (x,y) in zip(left.dropFirst(),right.dropFirst()){
            func fields(_ line:Data.SubSequence)->[Substring]{
                String(decoding:line,as:UTF8.self).trimmingCharacters(in:.newlines).split(separator:",")
            }
            let l=fields(x),r=fields(y)
            guard l.count==7,r.count==7,Int64(l[6])==Int64(r[6]),
                  zip(l.prefix(6),r.prefix(6)).allSatisfy({Double($0)==Double($1)}) else{return false}
        }
        return true
    }
    struct Result:Sendable{
        let path:String,stamp:String,hash:String,digest:String
        let reused:Bool
    }
    static func resolve(_ data:Data,slot:Int32,paths:[String],directory:URL,verifyOnly:Bool=false)throws->Result {
        guard let base=try Wire.validate(data,usb:true) else{throw SyncFailure("Invalid USB recording.")}
        let hash=String(data.fingerprint.prefix(24))
        let url=directory.appendingPathComponent("USB Slot \(slot) • \(hash).csv")
        let prefs=UserDefaults.standard
        var match:Result?
        var unavailable=false
        let prior=prefs.dictionary(forKey:"slot.last.\(slot)") as? [String:String]
        var restoreURL:URL?
        for p in paths {
            let k=CsvStore.key(p)
            let known=prefs.string(forKey:k).flatMap(UUID.init(uuidString:)).map{Wire.matches(base,$0)} ?? false
            guard known || prefs.bool(forKey:k+".usb") || prefs.bool(forKey:"C2USB."+p) ||
                    URL(fileURLWithPath:p).lastPathComponent.hasPrefix("USB Slot ") else{continue}
            let file=URL(fileURLWithPath:p)
            guard let stamp=CsvStore.stamp(p),Int(stamp.prefix(while:{$0.isNumber})) ?? Int.max <= Wire.limit,
                  let existing=try? Data(contentsOf:file),let id=try? Wire.validate(existing,usb:true) else{
                if known && p != url.path{
                    let synced=directory.deletingLastPathComponent().appendingPathComponent("Synced")
                    if prior?["path"]==p,prior?["digest"]==data.fingerprint,
                       [directory.path,synced.path].contains(file.deletingLastPathComponent().path),
                       !FileManager.default.fileExists(atPath:p){restoreURL=file}
                    else{unavailable=true}
                }
                continue
            }
            guard id==base else{
                if known{throw SyncFailure("A linked file changed. Check Recordings before importing.")}
                continue
            }
            guard equivalent(existing,data) else{throw SyncFailure("Matching samples have different totals. Both originals kept. Export CSV to compare.")}
            if match==nil || known{match=Result(path:p,stamp:stamp,hash:hash,digest:existing.fingerprint,reused:true)}
        }
        if let match{return match}
        if verifyOnly{throw SyncFailure("No identical recording found. Nothing imported.")}
        guard !unavailable else{throw SyncFailure("Matching file unavailable. Locate it in Recordings before importing.")}
        let target=restoreURL ?? url
        try FileManager.default.createDirectory(at:target.deletingLastPathComponent(),withIntermediateDirectories:true)
        if !FileManager.default.fileExists(atPath:target.path){try data.write(to:target,options:.withoutOverwriting)}
        guard try Data(contentsOf:target)==data,let stamp=CsvStore.stamp(target.path) else{
            throw SyncFailure("Local CSV differs. Original kept. Export a separate CSV.")
        }
        return Result(path:target.path,stamp:stamp,hash:hash,digest:data.fingerprint,reused:paths.contains(target.path))
    }
}

extension CsvStore {
    // Use the entire unfiltered history, including unavailable and selected peers.
    func peers(_ path:String)->[String] {
        guard let id=Self.id(path)?.lowercased() else{return []}
        return recent.filter{$0 != path && Self.id($0)?.lowercased()==id}
    }
    func canDeleteRemote(_ path:String)->Bool {
        guard let id=Self.id(path),UUID(uuidString:id) != nil,peers(path).isEmpty else{return false}
        let key=Self.key(path)
        guard prefs.bool(forKey:key+".usb") || prefs.bool(forKey:"C2USB."+path) else{return true}
        // A just-imported second path might not have an ID until the next scan.
        return !recent.contains{other in
            guard other != path else{return false}
            let k=Self.key(other)
            guard prefs.bool(forKey:k+".usb") || prefs.bool(forKey:"C2USB."+other) ||
                URL(fileURLWithPath:other).lastPathComponent.hasPrefix("USB Slot ") else{return false}
            guard let stamp=Self.stamp(other) else{return false}
            return Self.id(other)==nil || prefs.string(forKey:k+".stamp") != stamp
        }
    }
}

extension CsvStore {
    // Keep original metadata keyed to the removed path too. Never silently
    // overwrite a different name or note on the surviving recording.
    func preserveDetails(from path:String,on survivor:String)->Bool {
        guard peers(path).contains(survivor),let stamp=Self.stamp(survivor),
              prefs.string(forKey:Self.key(survivor)+".stamp")==stamp else{return false}
        var changes=[String:Data]()
        for name in ["labels","favorites","notes"]{
            guard let data=prefs.data(forKey:name),!data.isEmpty else{continue}
            guard var values=try? JSONDecoder().decode([String:String].self,from:data) else{return false}
            guard let value=values[path],!value.isEmpty else{continue}
            if let other=values[survivor],!other.isEmpty,other != value{return false}
            values[survivor]=value
            guard let encoded=try? JSONEncoder().encode(values) else{return false}
            changes[name]=encoded
        }
        for (name,data) in changes{prefs.set(data,forKey:name)}
        for slot in 1...2 {
            let key="slot.last.\(slot)"
            if let prior=prefs.dictionary(forKey:key),prior["path"] as? String==path{
                prefs.removeObject(forKey:key)
            }
        }
        return true
    }
}

// Only validated snapshots enter this path. Keep imports inside Application Support
// so moving or deleting an external document cannot invalidate the saved copy.
enum ExternalCSV {
    struct Copy:Sendable {
        let path:String,stamp:String,reused:Bool
        var confirmation:String{reused ? "Already in Recordings":"Added to Recordings"}
    }
    static func save(_ bytes:Data,paths:[String],root:URL)throws->Copy {
        let directory=root.appendingPathComponent("Recordings")
        let prefix=root.resolvingSymlinksInPath().path+"/"
        // Only parse alternative formatting for files with the same number of rows.
        // An exact byte match also works for large CSVs outside the sync limit.
        lazy var rows=lineCount(bytes)
        lazy var identity=try? Wire.validate(bytes,usb:true)
        for path in paths {
            let url=URL(fileURLWithPath:path)
            guard url.resolvingSymlinksInPath().path.hasPrefix(prefix),
                  url.pathExtension.lowercased()=="csv",let stamp=CsvStore.stamp(path),
                  let size=Int(stamp.prefix(while:{$0.isNumber})),
                  size==bytes.count || (size<=Wire.limit && bytes.count<=Wire.limit) else{continue}
            guard let existing=try? Data(contentsOf:url,options:.mappedIfSafe) else{continue}
            var matches=existing==bytes
            if !matches,existing.count<=Wire.limit,bytes.count<=Wire.limit,
               lineCount(existing)==rows,let identity,
               (try? Wire.validate(existing,usb:true))==identity{
                matches=SlotArchive.equivalent(existing,bytes)
            }
            guard CsvStore.stamp(path)==stamp else{throw SyncFailure("Recording changed. Retry the import.")}
            if matches{return Copy(path:path,stamp:stamp,reused:true)}
        }
        try FileManager.default.createDirectory(at:directory,withIntermediateDirectories:true)
        let url=directory.appendingPathComponent("CSV "+UUID().uuidString+".csv")
        try bytes.write(to:url,options:.withoutOverwriting)
        do{
            guard let stamp=CsvStore.stamp(url.path),try Data(contentsOf:url,options:.mappedIfSafe)==bytes else{
                throw SyncFailure("Could not verify the saved CSV.")
            }
            return Copy(path:url.path,stamp:stamp,reused:false)
        }catch{try? FileManager.default.removeItem(at:url);throw error}
    }
    private static func lineCount(_ bytes:Data)->Int{
        bytes.reduce(bytes.last==10 ? 0:1){$0+($1==10 ? 1:0)}
    }
}
