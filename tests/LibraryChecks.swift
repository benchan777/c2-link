import Foundation

// Stand-ins for the device bridge and KM archive APIs on the Linux test host.
func info(_ field:Int32)->String { "" }
enum KMStore {
    static func owns(_ p:String)->Bool { false }
    static func archive(_ p:String)throws->Data { fatalError() }
    static func restore(_ bytes:Data,expected:UUID)throws->URL { fatalError() }
}

@main struct LibraryChecks {
    @MainActor static func main() async throws {
        var header=Data(repeating:0,count:21)
        header[10]=125; header[11]=24
        let priorHeader=header.base64EncodedString()
        precondition(slotRestarted(priorHeader,count:61))
        precondition(!slotRestarted(priorHeader,count:6269) && !slotRestarted(priorHeader,count:6270))
        precondition(!slotRestarted("bad",count:61) && !slotRestarted(nil,count:61))
        header[2]=232;header[3]=3
        header[12...19]=Data([0,0,128,63,0,0,122,68])
        let encoded=header.base64EncodedString()
        let prior=SlotSummary(encoded,slot:0)!
        precondition(prior.samples==6269 && prior.period==1000 && prior.mah==1 && prior.wh==1)
        precondition(SlotSummary(encoded,slot:1)==nil && SlotSummary(priorHeader,slot:0)==nil)
        let dir=FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at:dir,withIntermediateDirectories:true)
        defer{try? FileManager.default.removeItem(at:dir)}
        let old=dir.appendingPathComponent("C2-USB-Slot-1.csv")
        let new=dir.appendingPathComponent("moved.csv")
        let store=CsvStore(),prefs=store.prefs
        let ledger=SyncLedger(UUID().uuidString)
        let bytes=Data((Wire.header+"\r\n5,1,5,5,0,0,0\r\n").utf8)
        let uid=try Wire.validate(bytes,usb:true)!
        let id=uid.uuidString.lowercased()
        let key=CsvStore.key(old.path)
        let packet=try Wire.encode(Session(id:uid,usb:true,time:0,csv:bytes))
        ledger.save("key."+id,"c2-"+id+"-"+packet.fingerprint+".bin")
        store.recent=[old.path]
        store.labels=[old.path:"Desk"]
        for name in ["favorites","notes"]{
            prefs.set(try JSONEncoder().encode([old.path:name,"another":"kept"]),forKey:name)
        }
        prefs.set(id,forKey:key)
        prefs.set("old stamp",forKey:key+".stamp")
        prefs.set(true,forKey:key+".usb")
        let missing=Recording(old.path)
        precondition(missing.fileIssue == .unavailable && missing.displayedDate=="Date unavailable")
        func decision(_ row:Recording,protected:Bool=false)->RecordingRemoval {
            RecordingRemoval.decide(row,current:MeterMerge.stamp(row.id),listed:store.recent.contains(row.id),
                protected:protected,syncID:CsvStore.id(row.id),savedRevision:prefs.string(forKey:CsvStore.key(row.id)+".stamp"))
        }
        try await store.scan()
        precondition(store.history.isEmpty && !ledger.deleted(id))
        precondition(decision(missing) == .local)
        guard case .skip=decision(missing,protected:true) else{fatalError()}
        try bytes.write(to:old)
        guard case .skip=decision(missing), case .skip=decision(Recording(old.path)) else{fatalError()}
        try FileManager.default.moveItem(at:old,to:new)
        for bad in [Data(),Data(Wire.header.utf8),Data((Wire.header+"\n5,1,9,5,0,0,0\n").utf8)]{
            try bad.write(to:new)
            if bad.count<=Wire.header.count{precondition(Recording(new.path).fileIssue == .empty)}
            do{try await store.locate(missing,at:new.path,ledger:ledger){false};fatalError()}catch{}
            precondition(store.recent==[old.path] && CsvStore.id(new.path)==nil)
        }
        try bytes.write(to:new)
        do{try await store.locate(missing,at:new.path,ledger:ledger){true};fatalError()}catch{}
        try await store.locate(missing,at:new.path,ledger:ledger){false}
        let row=Recording(new.path)
        precondition(row.fileIssue==nil && row.samples==1 && decision(row) == .synced)
        precondition(store.labels[new.path]=="Desk" && store.recent==[new.path])
        precondition(CsvStore.id(new.path)==id && CsvStore.id(old.path)==nil && !ledger.deleted(id))
        for name in ["favorites","notes"]{
            let values=try JSONDecoder().decode([String:String].self,from:prefs.data(forKey:name)!)
            precondition(values==[new.path:name,"another":"kept"])
        }
        try await store.scan()
        precondition(store.history.count==1 && store.history.first?.id==uid)
        let after=try Data(contentsOf:new)
        precondition(after==bytes)
        func resolve(_ data:Data,_ paths:[String],_ slot:Int32=1)throws->SlotArchive.Result{
            try SlotArchive.resolve(data,slot:slot,paths:paths,directory:dir)
        }
        precondition(row.slotCandidate(samples:1,period:1000,wh:0,mah:0))
        precondition(!row.slotCandidate(samples:2,period:1000,wh:0,mah:0))
        do{_=try SlotArchive.resolve(bytes,slot:1,paths:[],directory:dir,verifyOnly:true);fatalError()}catch{}
        let archive=try resolve(bytes,[])
        let repeatImport=try resolve(bytes,[archive.path])
        precondition(!archive.reused && repeatImport.reused && repeatImport.path==archive.path)
        let formatted=Data((Wire.header+"\n5.0,1,5,5,0,0,0\n").utf8)
        let managed=dir.appendingPathComponent("Private")
        let added=try ExternalCSV.save(bytes,paths:[new.path],root:managed)
        precondition(!added.reused && added.path != new.path)
        let repeated=try ExternalCSV.save(formatted,paths:[added.path],root:managed)
        precondition(repeated.reused && repeated.path==added.path)
        precondition(added.confirmation=="Added to Recordings" && repeated.confirmation=="Already in Recordings")
        let conflicting=Data((Wire.header+"\n5,1,6,5,0,0,0\n").utf8)
        let otherCopy=try ExternalCSV.save(conflicting,paths:[added.path],root:managed)
        precondition(!otherCopy.reused && otherCopy.path != added.path)
        let managedBytes=try Data(contentsOf:URL(fileURLWithPath:added.path))
        precondition(managedBytes==bytes && store.recent==[new.path])
        print("Managed CSV isolation, equivalent rows and distinct totals passed")
        let reused=try resolve(formatted,[new.path],2)
        precondition(reused.reused && reused.path==new.path)
        do{_=try resolve(Data((Wire.header+"\n5,1,9,5,0,0,0\n").utf8),[new.path]);fatalError()}catch{}
        let changed=try resolve(Data((Wire.header+"\n5,2,10,2.5,0,0,0\n").utf8),[new.path])
        precondition(!changed.reused && changed.path != new.path)
        store.recent=[archive.path,new.path]
        precondition(!store.canDeleteRemote(new.path))
        try await CsvStore().scan()
        precondition(store.peers(new.path)==[archive.path] && !store.canDeleteRemote(new.path) && !store.canDeleteRemote(archive.path))
        store.labels=[new.path:"Desk",archive.path:"Other"]
        precondition(!store.preserveDetails(from:new.path,on:archive.path))
        store.labels=[new.path:"Desk"]
        precondition(store.preserveDetails(from:new.path,on:archive.path))
        precondition(store.labels[archive.path]=="Desk")
        for field in ["favorites","notes"]{
            let values=try JSONDecoder().decode([String:String].self,from:prefs.data(forKey:field)!)
            precondition(values[archive.path]==field)
        }
        try FileManager.default.removeItem(atPath:archive.path)
        let restored=try resolve(bytes,[archive.path])
        precondition(restored.path==archive.path && restored.reused)
        store.recent=[new.path]
        precondition(store.canDeleteRemote(new.path) && !ledger.deleted(id))
        let preserved=try Data(contentsOf:new)
        precondition(preserved==bytes && store.labels[new.path]=="Desk")
        print("Repeat imports, alternate formats, conflicting totals, changed readings and shared-ID deletion guards passed")
        print("Missing CSV, removal safeguards, verified relocation and metadata checks passed")
    }
}
