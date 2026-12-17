import SwiftUI
import UniformTypeIdentifiers
import Combine

func info(_ field:Int32)->String {String(cString:c2info(field))}
func flag(_ field:Int32)->Bool {c2flag(field) != 0}
let inks:[Color]=[0x50ddb8,0x70acff,0xffb45c,0xd4adff,0xff93b1,0x56d4e8].map { rgb in
    Color(red:Double(rgb >> 16)/255,green:Double((rgb >> 8)&255)/255,blue:Double(rgb&255)/255)
}
let channels=["Voltage","Current","Power","Energy","Charge","Resistance"]
let units=["V","A","W","Wh","mAh","Ω"]
let surface=Color(red:0.07,green:0.12,blue:0.19)
func num(_ n:Double,_ digits:Int=4)->String{n.isFinite ? String(format:"%.*f",digits,n) : "—"}
func clockText(_ milliseconds:Double)->String{
    let n=Int(milliseconds.rounded())
    return String(format:"%02d:%02d:%02d.%03d",n/3600000,n/60000%60,n/1000%60,n%1000)
}
@MainActor func exportPNG<V:View>(_ view:V,size:CGSize){
    let panel=NSSavePanel()
    panel.allowedContentTypes=[.png];panel.nameFieldStringValue="C2 Link.png"
    guard panel.runModal() == .OK,let url=panel.url else{return}
    let renderer=ImageRenderer(content:view.frame(width:size.width,height:size.height).background(surface).environment(\.colorScheme,.dark))
    renderer.scale=2
    do{
        guard let image=renderer.cgImage,let data=NSBitmapImageRep(cgImage:image).representation(using:.png,properties:[:]) else{throw CocoaError(.fileWriteUnknown)}
        try data.write(to:url,options:.atomic)
    }catch{NSApp.presentError(error)}
}

@MainActor final class Lifecycle:NSObject,NSApplicationDelegate,ObservableObject {
    @Published var quit=false
    var showWindow:(()->Void)?
    func applicationDidFinishLaunching(_ notification:Notification){c2start()}
    func applicationShouldTerminate(_ sender:NSApplication)->NSApplication.TerminateReply {
        guard let showWindow else{return .terminateNow}
        showWindow()
        DispatchQueue.main.async{self.quit=true}
        return .terminateLater
    }
    func applicationWillTerminate(_ notification:Notification){c2finish()}
}
@MainActor final class Desk:ObservableObject {
    @Published var page:Int32=0
    @Published var status="Offline"
    @Published var power=""
    @Published var usb=false
    @Published var opening=false
    @Published var problem=""
    @Published var graph:Snapshot?
    var serial:Int32=0
    var alarm=false
    func go(_ n:Int32){c2action(n);sync()}
    func sync(){
        let p=c2page(),text=info(0),found=c2usb() != 0
        if c2flag(8) != serial,let handle=c2snapshot(){
            serial=c2flag(8)
            graph=Snapshot(handle)
        }
        if page != p {page=p;if p != 5{graph=nil}}
        if status != text{status=text}
        if usb != found{usb=found}
        if opening != flag(11){opening=flag(11)}
        if problem.isEmpty && !info(7).isEmpty{problem=info(7);c2action(107)}
        let watts=c2power()
        let label=watts.isFinite ? num(watts,2)+" W":""
        if power != label{power=label}
        let limit=UserDefaults.standard.double(forKey:"limitW")
        let high=limit>0 && watts>=limit
        if high && !alarm{NSSound.beep();NSApp.requestUserAttention(.informationalRequest)}
        alarm=high
    }
}
@main struct C2App:App{
    @NSApplicationDelegateAdaptor(Lifecycle.self) var lifecycle
    @StateObject var desk=Desk()
    @Environment(\.openWindow) var openWindow
    var body:some Scene{
        Window("C2 Link",id:"main"){
            Workspace(desk:desk,lifecycle:lifecycle)
                .onAppear{lifecycle.showWindow={openWindow(id:"main");NSApp.activate()}}
        }.defaultSize(width:1260,height:830)
        .commands{
            CommandGroup(replacing:.newItem){
                Button("Open CSV…"){openWindow(id:"main");desk.go(20)}.keyboardShortcut("o")
            }
            CommandGroup(after:.sidebar){
                Button("Monitor"){desk.go(0)}.keyboardShortcut("1")
                Button("Recordings"){desk.go(2)}.keyboardShortcut("2")
                Button("Device"){desk.go(1)}.keyboardShortcut("3")
            }
        }
        WindowGroup("Power • relative sample position",for:[Recording].self){ $items in
            if let items {
                Comparison(rows:items).padding().frame(minWidth:700,minHeight:380)
            }
        }.defaultSize(width:840,height:460).restorationBehavior(.disabled)
        Settings{Preferences()}.defaultPosition(.center)
        MenuBarExtra{
            Button("Show C2 Link"){openWindow(id:"main");NSApp.activate()}
            Text(desk.status)
            SettingsLink()
            Button("Quit C2 Link"){NSApp.terminate(nil)}
        }label:{
            HStack{Image(systemName:"bolt.fill");if !desk.power.isEmpty{Text(desk.power).monospacedDigit()}}
            .onReceive(Timer.publish(every:0.25,on:.main,in:.common).autoconnect()){_ in desk.sync()}
        }
    }
}
struct Workspace:View{
    @ObservedObject var desk:Desk
    @ObservedObject var lifecycle:Lifecycle
    var body:some View{
        NavigationSplitView{
            List(selection:Binding<Int32?>(get:{desk.page==5 ? c2origin():desk.page},set:{if let n=$0{desk.go(n)}})){
                Section("C2 Link"){
                    Label("Monitor",systemImage:"waveform.path.ecg").tag(Int32(0))
                    Label("Recordings",systemImage:"chart.xyaxis.line").tag(Int32(2))
                    Label("Device",systemImage:"cable.connector").tag(Int32(1))
                }
                Section{Label("Diagnostics",systemImage:"stethoscope").tag(Int32(4))}
            }.listStyle(.sidebar).navigationSplitViewColumnWidth(min:160,ideal:190,max:255)
            .safeAreaInset(edge:.bottom){
                VStack(alignment:.leading,spacing:8){
                    Text("Alientek C2 Pro").font(.headline)
                    Text(desk.status).foregroundStyle(.secondary)
                    if desk.usb{Label("USB detected",systemImage:"cable.connector")}
                    Text(desk.power).font(.title3.monospacedDigit())
                    SettingsLink{Label("Settings",systemImage:"gear")}.buttonStyle(.glass)
                }.frame(maxWidth:.infinity,alignment:.leading).padding(14).glassEffect(.regular,in:RoundedRectangle(cornerRadius:20)).padding(10)
            }
        }detail:{
            Group{
                switch desk.page{
                case 1:DevicePage()
                case 2:Library()
                case 4:Diagnostics()
                case 5:if let file=desk.graph{GraphViewer(file:file).id(desk.serial)}
                default:MonitorPage()
                }
            }.frame(minWidth:780,minHeight:590)
             .toolbar{
                if desk.opening{ProgressView().controlSize(.small)}
                Button("Open CSV",systemImage:"folder"){desk.go(20)}
             }
             .dropDestination(for:URL.self){urls,_ in
                guard let url=urls.first,url.isFileURL,url.pathExtension.lowercased()=="csv" else{return false}
                c2open(url.path);return true
             }
        }.onReceive(Timer.publish(every:0.15,on:.main,in:.common).autoconnect()){_ in desk.sync()}
        .alert("Quit C2 Link?",isPresented:$lifecycle.quit){
            Button("Cancel",role:.cancel){NSApp.reply(toApplicationShouldTerminate:false)}
            Button("Quit",role:.destructive){NSApp.reply(toApplicationShouldTerminate:true)}
        }message:{
            Text("Monitoring will stop and open CSVs will close."+(flag(10) ? " Export first to keep unsaved readings.":"")+(c2busy()==1 ? " The USB transfer will be cancelled.":""))
        }
        .alert("C2 Link",isPresented:Binding(get:{!desk.problem.isEmpty},set:{_ in desk.problem=""})){Button("OK"){desk.problem=""}}message:{Text(desk.problem)}
    }
}
struct Diagnostics:View{
    var body:some View{
        TimelineView(.periodic(from:.now,by:0.4)){_ in
            let busy=c2busy() != 0
            Form{
                Section("USB connection"){
                    Text(info(3))
                    if !busy && flag(9){Text(info(8)).monospacedDigit()}
                    HStack{
                        Button(busy ? "Cancel transfer":"Scan USB only"){c2action(busy ? 11:40)}
                        Button("Copy report"){c2action(42)}.disabled(!flag(9))
                        Button("Save report…"){c2action(41)}.disabled(!flag(9))
                    }
                    Text("Save the current report before scanning. Reports include USB identifiers and omit sample values.").foregroundStyle(.secondary)
                }
                Section("Bluetooth"){Text(info(4));Text(info(5))}
            }.formStyle(.grouped)
        }.navigationTitle("Diagnostics")
    }
}
