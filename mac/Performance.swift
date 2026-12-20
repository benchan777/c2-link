import Foundation

// View-local, main-thread only. Keep the most recent JSON for labels, notes and stars.
final class MetadataMemo {
    private var entries=[(Data,[String:String])]()
    func read(_ data:Data)->[String:String] {
        if let hit=entries.first(where:{$0.0==data}){return hit.1}
        let values=(try? JSONDecoder().decode([String:String].self,from:data)) ?? [:]
        if entries.count==3{entries.removeFirst()}
        entries.append((data,values))
        return values
    }
}

struct LibraryOrder:Equatable {
    let version:Int
    let active:Set<String>
    let source:String
    let sort:Int
    let favorites:Bool
    let stars:Data
}

// Only cache a clean recount. Never trust it after an edit or a session change.
struct CleanAudit {
    private var checked:Double?
    mutating func invalidate(){checked=nil}
    mutating func finish(_ count:Int,at time:Double){checked=count==0 ? time:nil}
    func fresh(_ time:Double)->Bool {
        guard let checked else{return false}
        return time>=checked && time-checked<30
    }
}

// Used on background workers only. Keep verdicts (including no warning), never CSV data.
final class NoticeCache:@unchecked Sendable {
    static let shared=NoticeCache()
    private struct Entry {let stamp:String;let notice:CounterNotice?}
    private let lock=NSLock()
    private var entries=[String:Entry]()
    func read(_ path:String,load:() throws ->CounterNotice?) rethrows ->CounterNotice? {
        func revision()->String? {
            guard let a=try? FileManager.default.attributesOfItem(atPath:path),
                  let date=a[.modificationDate] as? Date,let size=a[.size] as? NSNumber,
                  let inode=a[.systemFileNumber] as? NSNumber else{return nil}
            return "\(inode)-\(size)-\(date.timeIntervalSince1970)"
        }
        guard let stamp=revision() else{return try load()}
        return try lock.withLock {
            if let entry=entries[path],entry.stamp==stamp{return entry.notice}
            let notice=try load()
            if stamp==revision(){
                if entries.count>=512,let key=entries.keys.first{entries.removeValue(forKey:key)}
                entries[path]=Entry(stamp:stamp,notice:notice)
            }
            return notice
        }
    }
}

// Inspect new, active and just-closed files on each pass. Reconcile in-place edits periodically.
struct LibraryAudit {
    private var last=Set<String>()
    private var audit=CleanAudit()
    mutating func candidates(_ paths:[String],active:Set<String>,previous:Set<String>,at time:Double)->[String] {
        let fresh=audit.fresh(time)
        let all=Set(paths)
        defer{last=all}
        if !fresh{audit.finish(0,at:time);return paths}
        let touched=active.union(previous)
        return paths.filter{!last.contains($0) || touched.contains($0)}
    }
}
