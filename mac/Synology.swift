import SwiftUI
import Security

private struct Login:Codable {
    let password:String
    let device:String
    static func query(_ d:Destination)->[String:Any] {
        [kSecClass as String:kSecClassGenericPassword,kSecAttrService as String:"local.c2link.monitor.FileStation",kSecAttrAccount as String:d.identity+d.pin]
    }
    static func read(_ d:Destination)throws->Login {
        var q=query(d),result:CFTypeRef?
        q[kSecReturnData as String]=true
        guard SecItemCopyMatching(q as CFDictionary,&result)==errSecSuccess,let data=result as? Data else{throw SyncFailure("Unlock Keychain or sign in again.")}
        return try JSONDecoder().decode(Self.self,from:data)
    }
    func save(_ d:Destination)throws {
        let q=Self.query(d)
        let values:[String:Any]=[kSecValueData as String:try JSONEncoder().encode(self),kSecAttrAccessible as String:kSecAttrAccessibleWhenUnlockedThisDeviceOnly]
        var status=SecItemUpdate(q as CFDictionary,values as CFDictionary)
        if status==errSecItemNotFound {status=SecItemAdd(q.merging(values){_,v in v} as CFDictionary,nil)}
        try checkedSync(status==errSecSuccess,"Could not save credentials to Keychain.")
    }
}

@MainActor final class Synology:ObservableObject {
    static let shared=Synology()
    private let prefs=UserDefaults.standard
    @Published var target:Destination? = (UserDefaults.standard.data(forKey:"c2nas.target")).flatMap{try? JSONDecoder().decode(Destination.self,from:$0)}
    @Published var busy=false
    @Published var status="Ready"
    @Published var automatic=UserDefaults.standard.bool(forKey:"c2nas.auto") {didSet{prefs.set(automatic,forKey:"c2nas.auto")}}
    @Published var last=UserDefaults.standard.object(forKey:"c2nas.last") as? Date
    var ledger:SyncLedger? {target.map{SyncLedger($0.identity)}}
    private var next=Date.distantPast
    func synced(_ path:String)->Bool{
        guard let id=CsvStore.id(path),let state=ledger else{return false}
        return !state.deleted(id) && !state.value("key."+id).isEmpty && state.number("dirty."+id)==0
    }
    private var followUp=false
    func tick(){
        if automatic && !busy && target != nil && Date()>=next {run()}
    }
    func renamed(_ path:String){
        if let id=CsvStore.id(path){ledger?.renamed(id)}
        if busy{followUp=true}
        next=Date().addingTimeInterval(3)
    }
    func remove(_ path:String){
        if let id=CsvStore.id(path){ledger?.save("delete."+id,"pending")}
        next=Date.distantPast
    }
    func disconnect(){
        guard let d=target,!busy else{return}
        automatic=false
        busy=true
        Task{
            defer{busy=false}
            let result=await Task.detached{SecItemDelete(Login.query(d) as CFDictionary)}.value
            guard result==errSecSuccess || result==errSecItemNotFound else{status="Unlock Keychain and retry.";return}
            target=nil;last=nil;status="Sync off"
            prefs.removeObject(forKey:"c2nas.target");prefs.removeObject(forKey:"c2nas.last")
        }
    }
    func run(setup:Destination?=nil,password:String="",otp:String="",cleanup:Bool=false){
        guard !busy,let d=setup?.cleaned() ?? target else{return}
        busy=true;status="Connecting…"
        Task{
            var client:Station?
            defer{busy=false;next=Date().addingTimeInterval(followUp ? 3 : NSApp.isActive ? 45:120);followUp=false}
            do{
                try d.validate()
                if setup != nil {try checkedSync(!password.isEmpty && (otp.isEmpty || otp.range(of:"^[0-9]{6}$",options:.regularExpression) != nil),"Enter password and optional six-digit code.")}
                let login=try await Task.detached{setup == nil ? try Login.read(d):Login(password:password,device:"")}.value
                let station=try Station(d)
                client=station
                let device=try await station.open(login.password,otp:otp,device:login.device,enroll:login.device.isEmpty){self.status=$0}
                if setup != nil {
                    try await station.test{self.status=$0}
                    try await Task.detached{try Login(password:password,device:device).save(d)}.value
                    prefs.set(try JSONEncoder().encode(d),forKey:"c2nas.target")
                    target=d;status="Connection verified. Choose Sync now to begin."
                } else {
                    let local=CsvStore(),state=SyncLedger(d.identity)
                    status="Syncing recordings…"
                    try await local.scan()
                    var report="Up to date"
                    try await RevisionFolder(station).exchange{remote in
                        try await state.run(remote,local,deferCompaction:cleanup)
                        if cleanup {report=try await state.cleanup(remote).summary}
                    }
                    if local.skipped>0{report+=" · \(local.skipped) over 16 MiB kept local"}
                    last=Date();prefs.set(last,forKey:"c2nas.last");status=report
                }
            }catch let error as Station.LoginFailure {
                automatic=false;status="DSM sign-in rejected (\(error.code)). Sign in again."
            }catch{status=error.localizedDescription}
            await client?.close()
        }
    }
}
struct NasPanel:View {
    @ObservedObject var sync=Synology.shared
    @State private var d=Destination(folder:"/home/C2 Link")
    @State private var password=""
    @State private var otp=""
    @State private var preview=""
    @State private var cleanup=false
    var body:some View{
        VStack(alignment:.leading,spacing:12){
            Label("Recording sync",systemImage:"arrow.triangle.2.circlepath").font(.headline)
            Divider()
            if let t=sync.target{
                Text("Synology File Station · "+t.user+" @ "+t.ip+":"+t.port).bold()
                Text(t.folder).textSelection(.enabled)
                if let date=sync.last{Text("Last synced "+date.formatted())}
                DisclosureGroup("Sign in again"){
                    SecureField("Password",text:$password)
                    SecureField("New one-time code (optional)",text:$otp)
                    Button("Update credentials"){sync.run(setup:t,password:password,otp:otp);password="";otp=""}.disabled(sync.busy)
                }
                Toggle("Automatic sync",isOn:$sync.automatic).toggleStyle(.switch)
                HStack{
                    Button("Sync now"){sync.run()}.buttonStyle(.borderedProminent)
                    Button("Clean up NAS metadata"){cleanup=true}
                    Button("Turn off sync"){sync.disconnect()}
                }.disabled(sync.busy)
                .confirmationDialog("Consolidate deletion history and remove obsolete title revisions?",isPresented:$cleanup){Button("Clean up"){sync.run(cleanup:true)}}
            } else {
                DisclosureGroup("Synology File Station") {
                    Grid(alignment:.leading,verticalSpacing:8){
                        GridRow{Text("Server");TextField("IPv4 address",text:$d.ip);TextField("Port",text:$d.port).frame(width:75)}
                        GridRow{Text("Existing folder");TextField("/home/C2 Link",text:$d.folder)}
                        GridRow{Text("DSM account");TextField("Username",text:$d.user)}
                        GridRow{Text("Password");SecureField("Stored in Keychain",text:$password)}
                        GridRow{Text("One-time code");SecureField("Optional",text:$otp)}
                        GridRow{Text("SHA-256");TextField("Blank uses system HTTPS trust",text:$d.pin)
                            Button("Inspect"){let snapshot=d;Task{do{preview=try await Station(snapshot,preview:true).certificate()}catch{preview=error.localizedDescription}}}}
                    }
                    if !preview.isEmpty{Text("Verify independently before copying into SHA-256\n"+preview).textSelection(.enabled)}
                    Button("Test and save account"){sync.run(setup:d,password:password,otp:otp);password="";otp=""}.disabled(sync.busy)
                }
            }
            Text("Use a dedicated folder. Sync shares completed recordings, names and deletions. Back up first. Meter slots are never erased.").foregroundStyle(.secondary)
            HStack{if sync.busy{ProgressView().controlSize(.small)};Text(sync.status).foregroundStyle(aqua)}
        }.card()
    }
}
