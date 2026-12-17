import SwiftUI
import UniformTypeIdentifiers
import Combine

private func info(_ i:Int32)->String { String(cString:c2info(i)) }
private let accents:[Color] = [.mint,.blue,.orange,.purple,.pink,.cyan]

@MainActor final class Stage:NSView {
    override func layout(){
        super.layout()
        if let v = subviews.first, v.frame != bounds {
            v.frame = bounds
            c2layout()
        }
    }
}
struct Instruments:NSViewRepresentable {
    let panel:NSView
    func makeNSView(context:Context)->Stage {
        let stage=Stage(frame:panel.frame)
        stage.addSubview(panel)
        return stage
    }
    func updateNSView(_ view:Stage,context:Context){}
}
@MainActor final class Desk:NSObject, ObservableObject {
    @Published var page:Int32 = 0
    @Published var selected:Int32? = 0
    @Published var state = "Offline"
    @Published var usb = false
    @Published var inspector = false
    @Published var sample:[Double] = []
    @Published var power = ""
    let panel:NSView
    let bar=NSStatusBar.system.statusItem(withLength:NSStatusItem.variableLength)
    weak var window:NSWindow?
    var alarm=false
    init(_ panel:NSView,_ window:NSWindow){
        self.panel=panel
        self.window=window
        super.init()
        bar.button?.target=self
        bar.button?.action=#selector(restore)
        bar.button?.image=NSImage(systemSymbolName:"bolt.fill",accessibilityDescription:"C2 Link")
        bar.button?.imagePosition = .imageLeading
        let timer=Timer(timeInterval:0.15,target:self,selector:#selector(sync),userInfo:nil,repeats:true)
        RunLoop.main.add(timer,forMode:.common)
        let menu=NSApp.mainMenu!.items[0].submenu!
        let item=menu.insertItem(withTitle:"Settings…",action:#selector(settings),keyEquivalent:",",at:0)
        item.target=self
        let edit=NSMenu(title:"Edit")
        NSApp.mainMenu!.addItem(withTitle:"Edit",action:nil,keyEquivalent:"").submenu=edit
        for (name,key) in [("Cut","x"),("Copy","c"),("Paste","v"),("Select All","a")]{
            edit.addItem(withTitle:name,action:NSSelectorFromString(name=="Select All" ? "selectAll:" : name.lowercased()+":"),keyEquivalent:key)
        }
    }
    var preferences:NSWindow?
    @objc func settings(){
        let w=NSWindow(contentViewController:NSHostingController(rootView:Preferences()))
        preferences?.close()
        w.title="C2 Link Settings";w.isReleasedWhenClosed=false;preferences=w;w.center();w.makeKeyAndOrderFront(nil)
    }
    @objc func restore(){window?.makeKeyAndOrderFront(nil); NSApp.activate()}
    func go(_ n:Int32){ c2action(n); sync() }
    @objc func sync(){
        let p=c2page(), origin=c2origin(), status=info(0), found=c2usb() != 0
        if p != page {page=p; inspector=p==5 && (window?.frame.width ?? 0)>1300}
        if selected != origin {selected=origin}
        if state != status {state=status}
        if found != usb {usb=found}
        let w=c2power()
        let text=w.isFinite ? String(format:" %.2f W",w) : ""
        if power != text {power=text;bar.button?.title=text}
        let limit=UserDefaults.standard.double(forKey:"limitW")
        let high=limit>0 && w>=limit
        if high && !alarm {NSSound.beep();NSApp.requestUserAttention(.informationalRequest)}
        alarm=high
        bar.button?.contentTintColor=high ? .systemOrange : nil
        if p==5 {
            let v=(0..<8).map{c2sample(Int32($0))}
            if !v.elementsEqual(sample,by:{$0==$1 || ($0.isNaN && $1.isNaN)}) {sample=v}
        }
    }
    func exportImage(){
        let save=NSSavePanel()
        save.allowedContentTypes=[.png];save.nameFieldStringValue="C2 Link.png"
        guard save.runModal() == .OK,let url=save.url,let bitmap=panel.bitmapImageRepForCachingDisplay(in:panel.bounds) else{return}
        panel.cacheDisplay(in:panel.bounds,to:bitmap)
        do {try bitmap.representation(using:.png,properties:[:])?.write(to:url,options:.atomic)}
        catch {NSApp.presentError(error)}
    }
}
struct Inspector:View {
    let v:[Double]
    @State var ref:[Double]?
    var body:some View {
        ScrollView{
            VStack(alignment:.leading,spacing:14){
                Text("Selected sample").font(.headline)
                if v.count==8 {
                    Text(String(format:"%.3f s",v[7]/1000)).foregroundStyle(.secondary)
                    ForEach(0..<6,id:\.self){i in
                        let unit=["V","A","W","Wh","mAh","Ω"][i]
                        LabeledContent(["Voltage","Current","Power","Energy","Charge","Resistance"][i]){
                            Text(v[i].isFinite ? String(format:i==3 ? "%.6f %@" : "%.4f %@",v[i],unit) : "—")
                        }.foregroundStyle(accents[i])
                    }
                    if v[6]>0 && v[3].isFinite {
                        ProgressView(value:min(1,max(0,v[3]/v[6])))
                        Text(String(format:"%.2f%% of total",100*v[3]/v[6]))
                    }
                    Divider()
                    Button(ref==nil ? "Set reference" : "Clear reference"){ref=ref==nil ? v : nil}
                    if let r=ref {
                        Text(String(format:"Δ %+.3f s\nΔ %+.6f Wh\nΔ %+.4f W",(v[7]-r[7])/1000,v[3]-r[3],v[2]-r[2]))
                    }
                    if !info(2).isEmpty {Text(info(2)).font(.caption)}
                }
            }.monospacedDigit().padding()
        }.frame(minWidth:225)
    }
}
struct Workspace:View {
    @ObservedObject var desk:Desk
    @State var visibility=NavigationSplitViewVisibility.all
    @AppStorage("limitW") var limit=0.0
    var body:some View {
        NavigationSplitView(columnVisibility:$visibility){
            List(selection:Binding(get:{desk.selected},set:{if let n=$0 {if n==3 {desk.settings()}else{desk.go(n)}}})){
                Section("C2 Link"){
                    Label("Monitor",systemImage:"waveform.path.ecg").tag(Int32(0))
                    Label("Recordings",systemImage:"chart.xyaxis.line").tag(Int32(2))
                    Label("Device",systemImage:"cable.connector").tag(Int32(1))
                }
                Section{
                    Label("Settings",systemImage:"gear").tag(Int32(3))
                    Label("Diagnostics",systemImage:"stethoscope").tag(Int32(4))
                }
            }.listStyle(.sidebar).navigationSplitViewColumnWidth(min:158,ideal:185,max:240)
            .safeAreaInset(edge:.bottom){
                VStack(alignment:.leading,spacing:7){
                    Text("Alientek C2 Pro").font(.headline)
                    Text(desk.state).foregroundStyle(.secondary)
                    if desk.usb {Label("USB detected",systemImage:"cable.connector")}
                    if !desk.power.isEmpty {Text(desk.power).font(.title3).monospacedDigit()}
                }.frame(maxWidth:.infinity,alignment:.leading).padding()
            }
        } detail:{
            ZStack {
                Instruments(panel:desk.panel).frame(minWidth:884,minHeight:675).opacity([1,2].contains(desk.page) ? 0 : 1).allowsHitTesting(![1,2].contains(desk.page))
                if desk.page==2 {Library()}
                if desk.page==1 {DevicePage()}
            }
            .inspector(isPresented:$desk.inspector){Inspector(v:desk.sample).inspectorColumnWidth(min:230,ideal:245,max:310)}
            .toolbar{
                ToolbarItemGroup {
                    if desk.page==5 {
                        Button("Axes",systemImage:"slider.horizontal.3"){desk.go(62)}
                        Button("Reset",systemImage:"arrow.counterclockwise"){desk.go(67)}
                        Button("Inspector",systemImage:"sidebar.right"){desk.inspector.toggle()}
                    }
                    Button("Open CSV",systemImage:"folder"){desk.go(20)}.keyboardShortcut("o")
                    if desk.page==0 || desk.page==5 {
                        Button("Export PNG",systemImage:"camera"){desk.exportImage()}
                    }
                }
            }
            .dropDestination(for:URL.self){urls,_ in
                guard let url=urls.first,url.isFileURL,url.pathExtension.lowercased()=="csv" else{return false}
                c2open(url.path);return true
            }
        }
    }
}
@_cdecl("installC2") @MainActor
public func installC2(_ handle:UnsafeMutableRawPointer,_ content:UnsafeMutableRawPointer){
    let w=Unmanaged<NSWindow>.fromOpaque(handle).takeUnretainedValue()
    let p=Unmanaged<NSView>.fromOpaque(content).takeUnretainedValue()
    let desk=Desk(p,w)
    let host=NSHostingController(rootView:Workspace(desk:desk))
    host.sizingOptions=[]
    w.contentViewController=host
    w.toolbarStyle = .unified
    w.setContentSize(NSSize(width:1250,height:810))
}
