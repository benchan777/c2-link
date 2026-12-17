import Foundation

enum MergeStore {
    static func root()throws->URL{
        let fm=FileManager.default
        let url=try fm.url(for:.applicationSupportDirectory,in:.userDomainMask,appropriateFor:nil,create:true).appendingPathComponent("C2 Link/Merges")
        try fm.createDirectory(at:url,withIntermediateDirectories:true)
        return url
    }
    static func stage(_ result:MergeProduct,_ sources:[MergeSource])throws->URL{
        let base=try root(),fm=FileManager.default
        let dir=base.appendingPathComponent(".prepare-"+result.map.id.uuidString)
        try fm.createDirectory(at:dir,withIntermediateDirectories:false)
        do{
            let file=dir.appendingPathComponent("Merged.csv")
            try result.csv.write(to:file,options:.atomic)
            try JSONEncoder().encode(result.map).write(to:dir.appendingPathComponent("map.json"),options:.atomic)
            try Data(result.map.digest.utf8).write(to:dir.appendingPathComponent(".pending"),options:.atomic)
            let copy=try Data(contentsOf:file)
            try checkedSync(copy.fingerprint==result.map.digest && copy.filter{$0==10}.count==result.map.rows+1,"Merge verification failed.")
            try MeterMerge.verify(sources,result.map)
            return dir
        }catch{try? fm.removeItem(at:dir);throw error}
    }
    @MainActor static func register(_ dir:URL,_ map:MergeMap)throws{
        let p=dir.appendingPathComponent("Merged.csv").path
        let store=CsvStore(),prefs=UserDefaults.standard,k=CsvStore.key(p)
        guard let stamp=CsvStore.stamp(p) else{throw SyncFailure("Cannot read the new recording.")}
        let id=map.id.uuidString.lowercased()
        guard Synology.shared.ledger?.deleted(id) != true else{throw SyncFailure("Recording previously deleted.")}
        prefs.set(id,forKey:k);prefs.set(stamp,forKey:k+".stamp")
        prefs.set(map.spans.last?.end,forKey:k+".time")
        prefs.set(p,forKey:"merge."+map.operation)
        var labels=store.labels
        if labels[p]==nil{labels[p]="Merged · C2 Pro";store.labels=labels}
        if !store.recent.contains(p){store.recent=[p]+store.recent}
        if prefs.synchronize(){try? FileManager.default.removeItem(at:dir.appendingPathComponent(".pending"))}
        Synology.shared.renamed(p)
    }
    @MainActor static func recover(){
        guard let root=try? root(),let dirs=try? FileManager.default.contentsOfDirectory(at:root,includingPropertiesForKeys:nil) else{return}
        for dir in dirs{
            // Only discard old app-owned, unpublished transaction directories.
            if dir.lastPathComponent.hasPrefix(".prepare-"),
               let id=UUID(uuidString:String(dir.lastPathComponent.dropFirst(9))),
               let attrs=try? dir.resourceValues(forKeys:[.creationDateKey,.isSymbolicLinkKey]),
               attrs.isSymbolicLink==false,let date=attrs.creationDate,date.timeIntervalSinceNow < -86400,
               let data=try? Data(contentsOf:dir.appendingPathComponent("map.json")),
               let journal=try? JSONDecoder().decode(MergeMap.self,from:data),journal.id==id,
               let files=try? FileManager.default.contentsOfDirectory(atPath:dir.path),
               Set(files).isSubset(of:["map.json","Merged.csv",".pending"]){
                try? FileManager.default.removeItem(at:dir)
                continue
            }
            let p=dir.appendingPathComponent("Merged.csv")
            guard UUID(uuidString:dir.lastPathComponent) != nil,FileManager.default.fileExists(atPath:dir.appendingPathComponent(".pending").path),
                let map=MergeMap.read(p.path),(try? Data(contentsOf:p).fingerprint)==map.digest else{continue}
            try? register(dir,map)
        }
    }
}
