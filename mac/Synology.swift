import SwiftUI
import Security
import Network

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
        if status==errSecItemNotFound || status==errSecUserCanceled || status==errSecAuthFailed{throw Login.AccessDenied()}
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
    @Published var automatic=UserDefaults.standard.bool(forKey:"c2nas.auto") {didSet{
        prefs.set(automatic,forKey:"c2nas.auto")
        if !automatic{retire()}
        wake()
    }}
    @Published var last=UserDefaults.standard.object(forKey:"c2nas.last") as? Date
    var ledger:SyncLedger? {target.map{SyncLedger($0.identity)}}
    private var now:Double{ProcessInfo.processInfo.systemUptime}
    private var plan=SyncSchedule()
    private var ready=false
    var visible=false
    private var lastScan=0.0
    private var known:Set<String>?
    private var cached:(Station,RevisionFolder)?
    private var generation=0
    private var probing=false
    private var manual=false
    private var recount:Task<Void,Never>?
    @Published private(set) var pending=0
    private let network=NWPathMonitor()
    func start(){
        guard !ready else{return}
        ready=true
        if target != nil && last==nil{status="Awaiting first sync"}
        network.pathUpdateHandler={ [weak self] path in
            if path.status == .satisfied{Task{@MainActor in self?.wake()}}
        }
        network.start(queue:DispatchQueue(label:"C2Link.sync.path"))
        recountSoon()
    }
    private var audit=CleanAudit()
    func wake(){audit.invalidate();plan.wake(now)}
    private func retire(){
        audit.invalidate();generation+=1
        if probing{probing=false;wake()}
        if let (station,_)=cached{Task{await station.close()}}
        cached=nil
    }
    // Only omit the exact unusable revision from the pending count. A restored
    // or replaced file with a new stamp participates immediately.
    private var unavailable=[String:String]()
    func updateUnavailable(_ rows:[Recording]){
        var next=[String:String]()
        for row in rows{next[row.id]=row.revision ?? ""}
        guard next != unavailable else{return}
        unavailable=next
        recountSoon()
    }
    private func countWork() async ->Int{
        guard let state=ledger else{return 0}
        let paths=completedPaths
        let excluded=unavailable
        let stamps=await Task.detached(priority:.utility){
            paths.compactMap{p->(String,String)? in
                guard let stamp=CsvStore.stamp(p),excluded[p] != stamp,FileManager.default.isReadableFile(atPath:p),let n=Int(stamp.prefix(while:{$0.isNumber})),n<=Wire.limit else{return nil}
                return (p,stamp)
            }
        }.value
        let removed=state.ids("delete.").filter{state.value("delete."+$0)=="pending"}
        return removed.count+stamps.filter{!synced($0.0,revision:$0.1) && !removed.contains(CsvStore.id($0.0) ?? "")}.count
    }
    private func recountSoon(){
        audit.invalidate();recount?.cancel()
        guard target != nil else{pending=0;return}
        let token=generation
        recount=Task{
            try? await Task.sleep(for:.milliseconds(300))
            guard !Task.isCancelled else{return}
            let n=await countWork()
            guard !Task.isCancelled,token==generation else{return}
            audit.finish(n,at:now)
            if n==0 && !busy && status=="\(pending) pending"{status="Ready"}
            pending=n
            if n>0 && !busy && (status=="Up to date" || status.hasSuffix(" pending") || status=="Ready"){
                current=false;status="\(n) pending"
            }
        }
    }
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
        guard let header=verified[path], header.id != failedID, revision==header.revision,
              !CsvStore.active(path), CsvStore.id(path)==header.id.uuidString.lowercased(),
              prefs.string(forKey:CsvStore.key(path)+".stamp")==revision else{return false}
        return ledger?.matchesRemote(header)==true
    }
    private var followUp=false
    private var completedPaths:Set<String> {
        Set(prefs.stringArray(forKey:"C2RecentCSV") ?? []).subtracting([info(16),info(17),info(18)])
    }
    @Published private(set) var current=false
    private func changed(){
        current=false
        if busy{followUp=true}
        else if status=="Up to date" || status.hasSuffix(" pending"){status="Changes pending"}
        plan.edit(now)
        recountSoon()
    }
    func tick(recordings:Bool){
        guard ready,target != nil else{return}
        let t=now
        plan.visibility(revisionInterval(recordings:recordings,minimized:!visible),at:t)
        if !busy && t-lastScan>=0.5{
            lastScan=t
            let paths=completedPaths
            if let known,known != paths{changed()}
            known=paths
        }
        if automatic && !busy && !editingLibrary && !probing && plan.due(t){run(scheduled:true)}
    }
    func renamed(_ path:String){
        if let id=CsvStore.id(path){ledger?.renamed(id)}
        changed()
    }
    func remove(_ path:String)->Bool{
        guard let ledger,let id=CsvStore.id(path),CsvStore().canDeleteRemote(path) else{return false}
        ledger.save("delete."+id,"pending")
        changed()
        return true
    }
    func disconnect(){
        guard let d=target,!busy,!editingLibrary else{return}
        automatic=false;manual=false;known=nil;pending=0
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
    private func beginTransfer(){
        completion="";busy=true;failedID=nil;current=false;status="Connecting…"
    }
    func run(setup:Destination?=nil,password:String="",otp:String="",cleanup:Bool=false,scheduled:Bool=false){
        guard !editingLibrary,!busy,let d=setup?.cleaned() ?? target else{return}
        if probing && setup==nil && !cleanup{manual=true;return}
        if setup != nil || probing{retire();probing=false;manual=false}
        let token=generation
        let pooled=cached
        cached=nil
        let quiet=scheduled && pooled != nil && plan.local==nil
        plan.begin()
        probing=quiet
        if !quiet{beginTransfer()}
        Task{
            var client=pooled?.0
            var success=false,probeOnly=false
            var full = !quiet
            var outcome="Failed"
            defer{
                if let client{Task{await client.close()}}
                if full || token==generation {
                    if setup==nil{plan.finish(success,at:now)}else{wake()}
                    probing=false;busy=false;transferring=nil;followUp=false
                    if !probeOnly{recountSoon()}
                    if manual{manual=false;run()}
                }
            }
            do{
                try d.validate()
                if setup != nil {try checkedSync(!password.isEmpty && (otp.isEmpty || otp.range(of:"^[0-9]{6}$",options:.regularExpression) != nil),"Enter password and optional six-digit code.")}
                if quiet,let pair=pooled{
                    if pending != 0 || !audit.fresh(now){
                        let n=await countWork()
                        guard token==generation else{return}
                        if plan.local==nil{audit.finish(n,at:now)}
                        if pending != n{pending=n}
                    }
                    let n=pending
                    var unchanged=false
                    if n==0 && plan.local==nil{unchanged = try await !pair.1.needsSync()}
                    guard token==generation else{return}
                    if unchanged || editingLibrary{
                        if editingLibrary{wake()}
                        success=true;probeOnly=true;cached=pair;client=nil
                        return
                    }
                    probing=false;full=true;beginTransfer()
                }
                let station:Station
                if let pooled{station=pooled.0}
                else{
                    let login=try await Task.detached{setup == nil ? try Login.read(d):Login(password:password,device:"")}.value
                    station=try Station(d)
                    client=station
                    let device=try await station.open(login.password,otp:otp,device:login.device,enroll:login.device.isEmpty){self.status=$0}
                    if setup != nil {
                    try await station.test{self.status=$0}
                    try await Task.detached{try Login(password:password,device:device).save(d)}.value
                    prefs.set(try JSONEncoder().encode(d),forKey:"c2nas.target")
                    if target?.identity != d.identity{last=nil;prefs.removeObject(forKey:"c2nas.last")}
                    recent=[];clearVerification();target=d;clearVerification();status="Connection verified. Choose Sync now to begin."
                    known=nil;plan=SyncSchedule()
                    }
                }
                if setup==nil {
                    let folder=pooled?.1 ?? RevisionFolder(station)
                    let local=CsvStore(),state=SyncLedger(d.identity)
                    let initialPaths=completedPaths
                    status="Checking local recordings…"
                    try await local.scan()
                    status="Checking Synology File Station…"
                    var report="Up to date"
                    var transfers=Set<UUID>(),uploads=0,downloads=0
                    // Republish the hint if a previous exchange stopped after a file write.
                    let repair=state.value("exchangeOpen")=="1"
                    state.save("exchangeOpen","1")
                    try await folder.exchange(repair:repair){remote in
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
                    state.save("exchangeOpen")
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
                    let checkedPaths=completedPaths
                    known=checkedPaths
                    if !checkedPaths.subtracting(initialPaths).isSubset(of:Set(local.paths.values)){followUp=true}
                    if followUp{plan.edit(now)}
                    last=Date();prefs.set(last,forKey:"c2nas.last")
                    status=followUp ? "Changes pending":report
                    outcome=cleanup ? "Cleanup complete":(completion.isEmpty ? status:completion+" · "+status)
                    if automatic && token==generation{cached=(station,folder);client=nil}
                }
                success=true
            }catch is Login.AccessDenied {
                automatic=false;status="Keychain access denied. Automatic sync paused. Choose Sync now to retry."
            }catch let error as Station.LoginFailure {
                if setup==nil{
                    if automatic{DisconnectAlerts.shared.signIn()}
                    automatic=false
                }
                status="Sign-in required. DSM rejected login (\(error.code)). Sign in again."
            }catch{
                guard full || token==generation else{return}
                failedID=transferring
                if let id=transferring{ledger?.save("revision."+id.uuidString.lowercased())}
                status=error.localizedDescription
            }
            if setup==nil{
                recent.insert(Date().formatted(date:.numeric,time:.standard)+" · "+outcome,at:0)
                recent=Array(recent.prefix(5))
            }
            if followUp && status=="Up to date"{status="Changes pending"}
            current=success && status=="Up to date" && !followUp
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
    // Keep previously revealed account information behind the disclosure on reopening.
    @State private var expanded=(UserDefaults.standard.object(forKey:"c2nas.hideDetails") as? Bool) ?? true
    @AppStorage("c2nas.hideDetails") private var hideDetails=true
    @State private var turningOff=false
    private var syncInfo:some View{
        SettingsInfo(title:"About sync",text:"Use a dedicated folder and back up first. Sync shares completed recordings, names and deletions. Meter slots are never erased.")
    }
    @State private var credentials=false
    private func details(_ t:Destination)->some View{
        DisclosureGroup(isExpanded:$expanded){
            if expanded{
            HStack {
                SettingsText("Hide connection details")
                Spacer()
                Toggle("Hide connection details",isOn:$hideDetails).labelsHidden().controlSize(.small)
            }.frame(maxWidth:.infinity)
            if !hideDetails {
            Grid(alignment:.leading,horizontalSpacing:24,verticalSpacing:7){
                GridRow{Text("Server").foregroundStyle(TileInk.secondary);Text(t.ip+":"+t.port)}
                GridRow{Text("Folder").foregroundStyle(TileInk.secondary);Text(t.folder)}
                GridRow{Text("DSM account").foregroundStyle(TileInk.secondary);Text(t.user)}

            }.textSelection(.enabled).frame(maxWidth:.infinity,alignment:.leading).padding(.top,7)
            }
            HStack(spacing:20){
                SettingsText("Last synced").foregroundStyle(TileInk.secondary)
                Text(sync.last.map{syncTimestamp($0)} ?? "Never")
                Spacer()
            }
            if !sync.recent.isEmpty{
                DisclosureGroup("Recent syncs on this Mac"){
                    ForEach(sync.recent.indices,id:\.self){i in
                        Text(sync.recent[i]).font(.callout).frame(maxWidth:.infinity,alignment:.leading)
                    }
                }
            }
            }
        }label:{
            HStack{
                SettingsText("Synology File Station")
                if !expanded,let last=sync.last{Text("Last synced "+syncTimestamp(last)).foregroundStyle(TileInk.secondary)}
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
                    SettingsText("Automatic sync").bold()
                    HStack(spacing:6){
                        SettingsText("Automatically sync recordings, names and deletions.").font(.callout).foregroundStyle(TileInk.secondary)
                        syncInfo
                    }
                }
                Spacer()
                Toggle("Automatic sync",isOn:$sync.automatic).labelsHidden().toggleStyle(.switch).controlSize(.small)
            }
            HStack(spacing:8){
                Button("Sync now",systemImage:"arrow.triangle.2.circlepath"){sync.run()}.buttonStyle(.borderedProminent)
                Button("Clean up NAS metadata…"){cleanup=true}.buttonStyle(SettingsActionStyle())
                Button("Turn off sync…"){turningOff=true}.buttonStyle(SettingsActionStyle())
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
    private var summary:String {
        if sync.busy {return "Syncing…"}
        guard sync.target != nil else{return "Off"}
        let mode=sync.automatic ? "Automatic":"Manual"
        return mode+" · "+(sync.current ? "Up to date":sync.status)
    }
    var body:some View{
        SettingsSection(title:"Recording sync",icon:"externaldrive.connected.to.line.below",summary:summary){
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
                    Text(sync.status).foregroundStyle(sync.busy ? Color.primary:Color.orange)
                }
            }
        }
    }
}
