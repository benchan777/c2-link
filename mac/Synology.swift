import SwiftUI
import Security

private struct Login:Codable {
    struct AccessDenied:Error{}
    let password:String
    let device:String
    static func query(_ d:Destination)->[String:Any] {
        [kSecClass as String:kSecClassGenericPassword,kSecAttrService as String:"local.c2link.monitor.FileStation",kSecAttrAccount as String:d.identity+d.pin]
    }
    static func read(_ d:Destination)throws->Login {
        var q=query(d),result:CFTypeRef?
        q[kSecReturnData as String]=true
        let status=SecItemCopyMatching(q as CFDictionary,&result)
        if status==errSecUserCanceled || status==errSecAuthFailed{throw Login.AccessDenied()}
        guard status==errSecSuccess,let data=result as? Data else{throw SyncFailure("Unlock Keychain or sign in again.")}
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
    @Published var editingLibrary=false
    @Published var transferring:UUID?
    @Published var failedID:UUID?
    @Published var busy=false
    @Published var status="Ready"
    @Published var automatic=UserDefaults.standard.bool(forKey:"c2nas.auto") {didSet{prefs.set(automatic,forKey:"c2nas.auto")}}
    @Published var last=UserDefaults.standard.object(forKey:"c2nas.last") as? Date
    var ledger:SyncLedger? {target.map{SyncLedger($0.identity)}}
    private var next=Date.distantPast
    // A cached upload ID is not proof that this file revision is on this NAS.
    @Published private var verified = [String:SessionHeader]()
    @Published private(set) var recent=[String]()
    @Published var completion=""
    private var verificationKey:String?{
        target.map{"c2nas.verified."+Data(($0.identity+$0.pin).utf8).fingerprint}
    }
    init(){
        if let key=verificationKey,let bytes=prefs.data(forKey:key),
           let prior=try? JSONDecoder().decode([String:SessionHeader].self,from:bytes){
            verified=prior
        }
    }
    private func clearVerification(){
        verified.removeAll()
        if let key=verificationKey{prefs.removeObject(forKey:key)}
    }
    func synced(_ path:String, revision:String?)->Bool{
        guard let header=verified[path], revision==header.revision,
              !CsvStore.active(path), CsvStore.id(path)==header.id.uuidString.lowercased(),
              prefs.string(forKey:CsvStore.key(path)+".stamp")==revision else{return false}
        return ledger?.matchesRemote(header)==true
    }
    private var followUp=false
    private var completedPaths:Set<String> {
        Set((prefs.stringArray(forKey:"C2RecentCSV") ?? []).filter{!CsvStore.active($0)})
    }
    private var checkedPaths=Set<String>()
    @Published private(set) var current=false
    private func changed(){
        current=false
        if busy{followUp=true}
        else if status=="Up to date"{status="Changes pending"}
    }
    func tick(){
        if current && !busy && completedPaths != checkedPaths{changed()}
        if automatic && !busy && target != nil && Date()>=next {run()}
    }
    func renamed(_ path:String){
        if let id=CsvStore.id(path){ledger?.renamed(id)}
        changed()
        next=Date().addingTimeInterval(3)
    }
    func remove(_ path:String){
        if let id=CsvStore.id(path){ledger?.save("delete."+id,"pending")}
        changed()
        next=Date.distantPast
    }
    func disconnect(){
        guard let d=target,!busy,!editingLibrary else{return}
        automatic=false
        current=false
        busy=true
        Task{
            defer{busy=false}
            let result=await Task.detached{SecItemDelete(Login.query(d) as CFDictionary)}.value
            guard result==errSecSuccess || result==errSecItemNotFound else{status="Unlock Keychain and retry.";return}
            recent=[];clearVerification();target=nil;last=nil;status="Sync off"
            prefs.removeObject(forKey:"c2nas.target");prefs.removeObject(forKey:"c2nas.last")
        }
    }
    func run(setup:Destination?=nil,password:String="",otp:String="",cleanup:Bool=false){
        guard !editingLibrary,!busy,let d=setup?.cleaned() ?? target else{return}
        completion="";busy=true;failedID=nil;current=false;status="Connecting…"
        Task{
            var client:Station?
            var outcome="Failed"
            defer{busy=false;transferring=nil;next=Date().addingTimeInterval(followUp ? 3 : NSApp.isActive ? 45:120);followUp=false}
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
                    if target?.identity != d.identity{last=nil;prefs.removeObject(forKey:"c2nas.last")}
                    recent=[];clearVerification();target=d;clearVerification();status="Connection verified. Choose Sync now to begin."
                } else {
                    let local=CsvStore(),state=SyncLedger(d.identity)
                    status="Checking local recordings…"
                    try await local.scan()
                    status="Checking Synology File Station…"
                    var report="Up to date"
                    var transfers=Set<UUID>(),uploads=0,downloads=0
                    try await RevisionFolder(station).exchange{remote in
                        try await state.run(remote,local,deferCompaction:cleanup,transfer:{upload,finished in
                            if finished{
                                if upload{uploads+=1}else{downloads+=1}
                            }else{
                                self.status=upload ? "Uploading recording \(uploads+1)…":"Downloading recording \(downloads+1)…"
                            }
                        }){id in
                            self.transferring=id
                            if let id{
                                transfers.insert(id)
                                self.status="Syncing recording "+String(transfers.count)+"…"
                            }else{self.status=cleanup ? "Cleaning up metadata…":"Finishing sync…"}
                        }
                        if cleanup {report=try await state.cleanup(remote).summary}
                    }
                    var confirmed=[String:SessionHeader]()
                    for header in local.history where state.matchesRemote(header) {
                        if let path=local.paths[header.id], !local.locked(header.id) {
                            confirmed[path]=header
                        }
                    }
                    verified=confirmed
                    if let key=verificationKey{prefs.set(try JSONEncoder().encode(confirmed),forKey:key)}
                    completion=[uploads>0 ? "\(uploads) uploaded":nil,downloads>0 ? "\(downloads) downloaded":nil].compactMap{$0}.joined(separator:" · ")
                    if local.skipped>0{report+=" · \(local.skipped) over 16 MiB kept local"}
                    checkedPaths=completedPaths
                    if !checkedPaths.isSubset(of:Set(local.paths.values)) && local.skipped==0 {
                        let newPaths=checkedPaths.subtracting(local.paths.values)
                        if newPaths.contains(where:{CsvStore.id($0)==nil && CsvStore.stamp($0) != nil}){followUp=true}
                    }
                    last=Date();prefs.set(last,forKey:"c2nas.last")
                    status=followUp ? "Changes pending":report
                    outcome=cleanup ? "Cleanup complete":(completion.isEmpty ? status:completion+" · "+status)
                }
            }catch is Login.AccessDenied {
                clearVerification()
                automatic=false;status="Keychain access denied. Automatic sync paused. Choose Sync now to retry."
            }catch let error as Station.LoginFailure {
                clearVerification()
                automatic=false;status="DSM sign-in rejected (\(error.code)). Sign in again."
            }catch{clearVerification();failedID=transferring;status=error.localizedDescription}
            if setup==nil{
                recent.insert(Date().formatted(date:.numeric,time:.standard)+" · "+outcome,at:0)
                recent=Array(recent.prefix(5))
            }
            await client?.close()
            if followUp && status=="Up to date"{status="Changes pending"}
            current=status=="Up to date" && !followUp
        }
    }
}
func syncTimestamp(_ date:Date)->String{
    let calendar=Calendar.current
    let day=calendar.isDateInToday(date) ? "Today":calendar.isDateInYesterday(date) ? "Yesterday":date.formatted(date:.abbreviated,time:.omitted)
    return day+" at "+date.formatted(date:.omitted,time:.shortened)
}

struct NasPanel:View {
    @ObservedObject var sync=Synology.shared
    @State private var d=Destination(folder:"/home/C2 Link")
    @State private var password=""
    @State private var otp=""
    @State private var preview=""
    @State private var cleanup=false
    @State private var expanded=true
    @State private var turningOff=false
    private var syncInfo:some View{
        SettingsInfo(title:"About sync",text:"Use a dedicated folder and back up first. Sync shares completed recordings, names and deletions. Meter slots are never erased.")
    }
    @State private var credentials=false
    private func details(_ t:Destination)->some View{
        DisclosureGroup(isExpanded:$expanded){
            Grid(alignment:.leading,horizontalSpacing:24,verticalSpacing:7){
                GridRow{Text("Server").foregroundStyle(TileInk.secondary);Text(t.ip+":"+t.port)}
                GridRow{Text("Folder").foregroundStyle(TileInk.secondary);Text(t.folder)}
                GridRow{Text("DSM account").foregroundStyle(TileInk.secondary);Text(t.user)}
                GridRow{Text("Last synced").foregroundStyle(TileInk.secondary);if let last=sync.last{Text(syncTimestamp(last)).help(last.formatted(date:.abbreviated,time:.standard))}else{Text("Never")}}
            }.textSelection(.enabled).frame(maxWidth:.infinity,alignment:.leading).padding(.top,7)
            if !sync.recent.isEmpty{
                DisclosureGroup("Recent syncs on this Mac"){
                    ForEach(sync.recent.indices,id:\.self){i in
                        Text(sync.recent[i]).font(.callout).frame(maxWidth:.infinity,alignment:.leading)
                    }
                }
            }
        }label:{
            HStack{
                Text("Synology File Station").bold()
                Spacer()
                if sync.current && !sync.busy{
                    Label("Up to date",systemImage:"checkmark.circle").foregroundStyle(Ink.efficiency)
                }
            }
        }
    }
    private func controls(_ t:Destination)->some View{
        VStack(alignment:.leading,spacing:10){
            details(t)
            Divider()
            HStack{
                VStack(alignment:.leading,spacing:4){
                    Text("Automatic sync").bold()
                    HStack(spacing:6){
                        Text("Automatically sync recordings, names and deletions.").font(.system(size:12)).foregroundStyle(TileInk.secondary)
                        syncInfo
                    }
                }
                Spacer()
                Toggle("Automatic sync",isOn:$sync.automatic).labelsHidden().toggleStyle(.switch).controlSize(.small)
            }
            HStack(spacing:8){
                Button("Sync now",systemImage:"arrow.triangle.2.circlepath"){sync.run()}.buttonStyle(.borderedProminent)
                Button("Clean up NAS metadata"){cleanup=true}
                Button("Turn off sync"){turningOff=true}
                    .confirmationDialog("Turn off sync and remove saved credentials from this Mac?",isPresented:$turningOff){
                        Button("Turn off sync",role:.destructive){sync.disconnect()}
                        Button("Cancel",role:.cancel){}
                    }message:{Text("Recordings on the Mac and NAS will be kept.")}
                MoreActions(title:"More sync options"){
                    Button("Sign in again…"){credentials=true}

                }
            }.disabled(sync.busy || sync.editingLibrary)
            .confirmationDialog("Consolidate deletion history and remove obsolete title revisions?",isPresented:$cleanup){Button("Clean up"){sync.run(cleanup:true)}}
            .sheet(isPresented:$credentials,onDismiss:{password="";otp=""}){
                VStack(alignment:.leading,spacing:14){
                    Text("Sign in again").font(.headline)
                    Text(t.user+" @ "+t.ip+":"+t.port)
                    SecureField("Password",text:$password)
                    SecureField("New one-time code (optional)",text:$otp)
                    HStack{
                        Spacer()
                        Button("Cancel"){credentials=false}.keyboardShortcut(.cancelAction)
                        Button("Update credentials"){
                            sync.run(setup:t,password:password,otp:otp)
                            credentials=false
                        }.disabled(sync.busy || password.isEmpty).keyboardShortcut(.defaultAction)
                    }
                }.padding(22).frame(width:390)
            }
        }
    }
    var body:some View{
        SettingsSection(title:"Recording sync",icon:"externaldrive.connected.to.line.below"){
            if let t=sync.target{
                controls(t)
            } else {
                HStack{Text("Connect a dedicated folder to share completed recordings.").foregroundStyle(TileInk.secondary);syncInfo}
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
                    Button("Test and save account"){sync.run(setup:d,password:password,otp:otp);password="";otp=""}.disabled(sync.busy || sync.editingLibrary)
                }
            }
            if sync.busy || (!sync.current && sync.status != "Ready"){
                HStack{
                    if sync.busy{ProgressView().controlSize(.small)}
                    Text(sync.status).foregroundStyle(aqua)
                }
            }
        }
    }
}
