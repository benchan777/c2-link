import Foundation

final class Fixture: SyncFolder {
    var files=[String:Data]()
    var fail=true
    func names() async throws -> Set<String> {Set(files.keys)}
    func put(_ name:String,_ bytes:Data)async throws {
        precondition(files[name]==nil)
        files[name]=bytes
        if fail {fail=false;throw SyncFailure("Interrupted after PUT")}
    }
    func fetch(_ name:String)async throws -> Data {try checkedSync(files[name] != nil);return files[name]!}
    func remove(_ name:String)async throws {files.removeValue(forKey:name)}
}
@MainActor final class Replica:LocalLibrary {
    var sample:Session?
    var label=""
    var info:CaptureOrigin?
    func origin(_ id:UUID,original:Bool) async -> CaptureOrigin? {info}
    func setOrigin(_ value:CaptureOrigin,_ id:UUID)throws{info=value}
    var history:[SessionHeader]{sample.map{[SessionHeader(id:$0.id,revision:"1")]} ?? []}
    func locked(_ id:UUID)->Bool{false}
    func load(_ id:UUID)async throws->Session{sample!}
    func install(_ s:Session)async throws{sample=s}
    func erase(_ id:UUID)async throws{sample=nil}
    func title(_ id:UUID)->String{label}
    func setTitle(_ text:String,_ id:UUID){label=text}
}
@main struct Check {
    @MainActor static func main() async throws {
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
            b.label="KM test";second.renamed(key)
            try await second.run(folder,b);try await first.run(folder,a)
            precondition(a.label==b.label)
            first.save("delete."+key,"pending")
            try await first.run(folder,a);try await second.run(folder,b)
            precondition(b.sample==nil)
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
        first.save("delete."+key,"pending")
        precondition(!first.matchesRemote(a.history[0]))
        try await first.run(folder,a)
        _=try await first.cleanup(folder)
        try await second.run(folder,b)
        precondition(b.sample==nil && folder.files.count==1)
        print("Swift sync fixture passed")
    }
}
