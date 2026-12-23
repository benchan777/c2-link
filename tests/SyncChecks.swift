import Foundation

final class Fixture: SyncFolder {
    var files=[String:Data]()
    var fail=true
    var lists=0, markerReads=0
    func names() async throws -> Set<String> {lists+=1;return Set(files.keys)}
    func put(_ name:String,_ bytes:Data)async throws {
        precondition(name==revisionName || files[name]==nil)
        files[name]=bytes
        if fail {fail=false;throw SyncFailure("Interrupted after PUT")}
    }
    func fetch(_ name:String)async throws -> Data {
        if name.hasSuffix(".deleted"){markerReads+=1}
        try checkedSync(files[name] != nil)
        return files[name]!
    }
    func remove(_ name:String)async throws {files.removeValue(forKey:name)}
}
@MainActor final class Replica:LocalLibrary {
    var sample:Session?
    var imported=false
    func freshImport(_ id:UUID)->Bool {imported && sample?.id==id}
    func bindImport(_ id:UUID,to replacement:UUID)throws {
        let old=sample!
        precondition(old.id==id)
        sample=Session(id:replacement,usb:old.usb,time:old.time,csv:old.csv)
        imported=false
    }
    var label=""
    var active=false
    var info:CaptureOrigin?
    func origin(_ id:UUID,original:Bool) async -> CaptureOrigin? {info}
    func setOrigin(_ value:CaptureOrigin,_ id:UUID)throws{info=value}
    var history:[SessionHeader]{sample.map{[SessionHeader(id:$0.id,revision:"1")]} ?? []}
    func locked(_ id:UUID)->Bool{active}
    func load(_ id:UUID)async throws->Session{sample!}
    func install(_ s:Session)async throws{sample=s}
    func erase(_ id:UUID)async throws{sample=nil}
    func title(_ id:UUID)->String{label}
    func setTitle(_ text:String,_ id:UUID){label=text}
}
@main struct Check {
    @MainActor static func main() async throws {
        do {
            var plan=SyncSchedule()
            plan.visibility(revisionInterval(recordings:true,minimized:false),at:0)
            precondition(plan.due(0))
            plan.begin();plan.finish(true,at:0)
            precondition(!plan.due(4) && plan.due(5))
            plan.visibility(revisionInterval(recordings:false,minimized:false),at:0)
            precondition(!plan.due(29) && plan.due(30))
            plan.visibility(revisionInterval(recordings:true,minimized:true),at:0)
            precondition(!plan.due(59) && plan.due(60))
            plan.edit(0);plan.edit(2)
            precondition(!plan.due(4) && plan.due(5))
            plan.begin();plan.edit(6);plan.finish(true,at:7)
            precondition(!plan.due(8) && plan.due(9))
            var t=9.0
            for wait in [5.0,10,20,40,80,160,300,300]{
                plan.begin();plan.finish(false,at:t);plan.edit(t)
                t+=wait
                precondition(!plan.due(t-1) && plan.due(t))
            }
            plan.begin();plan.finish(true,at:t);plan.begin();plan.finish(false,at:t)
            precondition(plan.due(t+5))
            plan.wake(t);precondition(plan.due(t))
        }
        do {
            let remote=Fixture(),session=RevisionFolder(remote)
            remote.fail=false
            try await session.exchange{_ = try await $0.names()}
            try await session.exchange{_ = try await $0.names()}
            let idle=try await session.needsSync()
            precondition(!idle && remote.lists==2)
            try await session.exchange{folder in
                _ = try await folder.names()
                remote.files[revisionName]=Data(UUID().uuidString.lowercased().utf8)
                try await folder.put("local.bin",Data())
            }
            let changed=try await session.needsSync()
            precondition(changed)
            let before=remote.files[revisionName]
            try await session.exchange(repair:true){_ = try await $0.names()}
            precondition(remote.files[revisionName] != before)
        }
        do {
            var body=Wire.kmHeader+Data(repeating:0,count:64)
            body[24]=1
            let uuid=try Wire.kmID(body),key=uuid.uuidString.lowercased()
            precondition(key=="0c3ac6ce-6d57-ba10-7c97-ac3453d67b49")
            let a=Replica(),b=Replica(),folder=Fixture()
            folder.fail=false
            a.sample=Session(id:uuid,usb:false,time:0,csv:body)
            let first=SyncLedger(UUID().uuidString),second=SyncLedger(UUID().uuidString)
            try await first.run(folder,a)
            precondition(folder.files.keys.contains{$0.hasSuffix(".km")})
            try await second.run(folder,b)
            precondition(b.sample?.csv==body)
            precondition(b.info==nil)
            a.info=CaptureOrigin(start:1797991380000,kind:"KM003C",estimated:true)
            try await first.run(folder,a)
            try await second.run(folder,b)
            precondition(b.info==a.info && folder.files.keys.contains{$0.hasSuffix(".kmtime")})
            precondition(b.sample?.csv==body)
            b.label="KM test";second.renamed(key)
            try await second.run(folder,b);try await first.run(folder,a)
            precondition(a.label==b.label)
            b.active=true
            first.save("delete."+key,"pending")
            try await first.run(folder,a);try await second.run(folder,b)
            precondition(b.sample != nil)
            b.active=false;try await second.run(folder,b)
            precondition(b.sample==nil)
            let restored=try Wire.restored(uuid,1)
            precondition(restored.uuidString.lowercased()=="00011cc6-a4ac-6ad0-e344-2c5cab1dbc16")
            for generation in 1...2 {
                if generation==2 {first.save("delete."+restored.uuidString.lowercased(),"pending")}
                a.sample=Session(id:uuid,usb:false,time:0,csv:body)
                a.imported=true
                if generation==1 {
                    let tomb="c2link-v1-"+key+".deleted"
                    let valid=folder.files[tomb]!
                    folder.files[tomb]=Data()
                    do {try await first.run(folder,a);fatalError("Invalid deletion accepted")} catch {}
                    precondition(a.imported && a.sample?.id==uuid)
                    folder.files[tomb]=valid
                }
                folder.markerReads=0
                try await first.run(folder,a)
                if generation==1 {precondition(folder.markerReads==1)}
                try await second.run(folder,b)
                let expected=try Wire.restored(uuid,generation)
                precondition(a.sample?.id==expected && b.sample?.id==expected && b.sample?.csv==body)
                precondition(folder.files.keys.filter{$0.hasSuffix(".rkm")}.count==1)
            }
        }
        let csv=Data((Wire.header+"\r\n5,1,5,5,0,0,0\r\n5,1,5,5,0.001389,0.000278,1000\r\n").utf8)
        let id=try Wire.validate(csv,usb:true)!
        let key=id.uuidString.lowercased()
        precondition(key=="43a91c6d-912b-b247-de95-f55b9a1bcd1f")
        let a=Replica(),b=Replica(),folder=Fixture()
        a.info=CaptureOrigin(start:1797550000123,kind:"USB",estimated:true)
        a.sample=Session(id:id,usb:true,time:0,csv:csv)
        let bytes=try Wire.encode(a.sample!)
        precondition(bytes.fingerprint=="535b15b32a8fc740b01fc46b226c437ebad3e6413c9871a87df4a5ffbf6972cc")
        let name=UUID().uuidString, prefs=UserDefaults(suiteName:name)!
        defer{prefs.removePersistentDomain(forName:name)}
        do {
            let ledger=SyncLedger("markers",prefs:prefs),client=Replica(),store=Fixture()
            store.fail=false
            let record=Session(id:id,usb:true,time:0,csv:csv)
            client.sample=record
            try await ledger.run(store,client)
            ledger.save("delete."+key,"pending")
            try await ledger.run(store,client,now:1)
            store.markerReads=0
            try await ledger.run(store,client,now:2,progress:{precondition($0==nil)})
            precondition(store.markerReads==0)
            let tomb="c2link-v1-"+key+".deleted"
            let valid=store.files[tomb]!
            client.sample=record
            store.files[tomb]=Data()
            do{try await ledger.run(store,client,now:3);fatalError("Invalid deletion accepted")}catch{}
            precondition(client.sample != nil)
            store.files[tomb]=valid
            try await ledger.run(store,client,now:4)
            precondition(client.sample==nil)
            try await ledger.run(store,client,now:604801)
            precondition(store.files.count==1 && store.files.keys.first!.hasSuffix(".idx"))
            do{_=try Wire.decode(bytes,id:id,name:"wrong.rusb");fatalError("Wrong suffix accepted")}catch{}
        }
        let first=SyncLedger("one",prefs:prefs),second=SyncLedger("two",prefs:prefs)
        do{try await first.run(folder,a);fatalError("Should fail")}catch{}
        precondition(first.value("key."+key).isEmpty)
        try await first.run(folder,a)
        precondition(first.matchesRemote(a.history[0]))
        precondition(!first.matchesRemote(SessionHeader(id:id,revision:"2")))
        precondition(!second.matchesRemote(a.history[0]))
        var events=[String]()
        try await second.run(folder,b,transfer:{up,done in events.append((up ? "up":"down")+(done ? " done":""))})
        precondition(events==["down","down done"])
        precondition(b.sample?.csv==csv && b.info==a.info)
        precondition(folder.files.keys.filter{$0.hasSuffix(".origin")}.count==1)
        b.label="Desk";second.renamed(key)
        precondition(!second.matchesRemote(b.history[0]))
        try await second.run(folder,b)
        try await first.run(folder,a)
        precondition(a.label=="Desk")
        a.label="";first.renamed(key)
        try await first.run(folder,a);try await second.run(folder,b)
        precondition(b.label.isEmpty && b.sample?.csv==csv)
        let conflict="c2link-v1-"+key+"-"+String(repeating:"0",count:64)+".bin"
        folder.files[conflict]=Data()
        do{try await first.run(folder,a);fatalError("Conflict accepted")}catch{}
        precondition(folder.files[conflict] != nil && a.sample?.csv==csv)
        folder.files.removeValue(forKey:conflict)
        first.save("delete."+key,"pending")
        precondition(!first.matchesRemote(a.history[0]))
        try await first.run(folder,a,deferCompaction:true)
        precondition(first.value("seen."+key).isEmpty)
        folder.fail=true
        do{_=try await first.cleanup(folder);fatalError("Interrupted index write accepted")}catch{}
        precondition(folder.files.keys.contains{$0.hasSuffix(".deleted")})
        _=try await first.cleanup(folder)
        try await second.run(folder,b)
        precondition(b.sample==nil && folder.files.count==1)
        let restored=try Wire.restored(id,1)
        precondition(restored.uuidString.lowercased()=="00010075-0cc3-c47e-cc23-5179230fe83c")
        for (client,ledger) in [(a,first),(b,second)] {
            client.sample=Session(id:id,usb:true,time:0,csv:csv)
            client.imported=true
            try await ledger.run(folder,client)
            precondition(client.sample?.id==restored)
        }
        precondition(folder.files.keys.filter{$0.hasSuffix(".rusb")}.count==1)
        let peer=Replica()
        try await SyncLedger("peer",prefs:prefs).run(folder,peer)
        precondition(peer.sample?.id==restored && peer.sample?.csv==csv)
        print("Swift sync fixture passed")
    }
}
