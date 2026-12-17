import SwiftUI
import CryptoKit

@_cdecl("archiveSlot")
public func archiveSlot(_ bytes:UnsafeRawPointer,_ length:UInt,_ slot:Int32)->UnsafeMutableRawPointer?{
    do {
        let data=Data(bytes:bytes,count:Int(length))
        let hash=SHA256.hash(data:data).prefix(12).map{String(format:"%02x",$0)}.joined()
        if let existing=UserDefaults.standard.string(forKey:"c2sync.usb."+hash),
           FileManager.default.fileExists(atPath:existing),
           (try? Data(contentsOf:URL(fileURLWithPath:existing)))==data {
            return Unmanaged.passRetained(existing as NSString).toOpaque()
        }
        let folder=try FileManager.default.url(for:.applicationSupportDirectory,in:.userDomainMask,appropriateFor:nil,create:true).appendingPathComponent("C2 Link/Recordings")
        try FileManager.default.createDirectory(at:folder,withIntermediateDirectories:true)
        let url=folder.appendingPathComponent("USB Slot \(slot) • \(hash).csv")
        if FileManager.default.fileExists(atPath:url.path){
            guard try Data(contentsOf:url)==data else{return nil}
        }else{try data.write(to:url,options:.atomic)}
        return Unmanaged.passRetained(url.path as NSString).toOpaque()
    }catch{return nil}
}

struct DevicePage:View {
    var body:some View {
        TimelineView(.periodic(from:.now,by:0.4)){_ in
            let busy=c2busy() != 0
            VStack(alignment:.leading,spacing:20){
                HStack{
                    Label("USB recordings",systemImage:"cable.connector").font(.title2.bold())
                    Spacer()
                    Button(busy ? "Cancel":"Check slots"){c2action(busy ? 11:10)}.buttonStyle(.glassProminent)
                }
                HStack{
                    if busy{ProgressView().controlSize(.small)}
                    Text(String(cString:c2info(3))).foregroundStyle(.secondary)
                }
                ForEach(0..<2,id:\.self){i in
                    let slot=Int32(i)
                    let count=c2device(slot,0)
                    let period=c2device(slot,1)
                    Group {
                        HStack{
                            VStack(alignment:.leading,spacing:8){
                                Text("Slot \(i+1)").font(.headline)
                                if count>0{
                                    Text(String(format:"%.6f Wh   ·   %.3f mAh",c2device(slot,2),c2device(slot,3))).font(.title2.bold())
                                    Text(String(format:"%.0f samples   ·   %.3f s   ·   %.3g SPS",count,(count-1)*period/1000,1000/max(1,period)))
                                }else{Text(c2usb()==0 ? "Disconnected" : busy ? "Checking…" : "No recording listed").foregroundStyle(.secondary)}
                            }.monospacedDigit()
                            Spacer()
                            if count>0{
                                Button("Save CSV…"){c2action(12+2*slot)}
                                Button("Import and open"){c2action(13+2*slot)}.buttonStyle(.glassProminent)
                            }
                        }.card(tint:count>0 ? aqua:.clear).disabled(busy)
                    }
                }
                Text("Imports are stored locally and included in optional sync. Identical samples from the same slot reuse the saved file. Both originals stay on the meter.").foregroundStyle(.secondary)
                Spacer()
            }.padding(12)
        }
    }
}
struct Preferences:View {
    @AppStorage("limitW") var limit=0.0
    @AppStorage("DisableReconnect") var manual=false
    @AppStorage("SkipArchive") var temporary=false
    @AppStorage("NoRetry") var noRetry=false
    @AppStorage("USBManual") var usbManual=false
    @AppStorage("Appearance") var appearance=0
    func heading(_ title:String,_ symbol:String)->some View{
        VStack(alignment:.leading,spacing:12){
            HStack{Image(systemName:symbol).foregroundStyle(aqua);Text(title).font(.headline)}
            Divider()
        }
    }
    func descriptionRow(_ title:String,_ detail:String)->some View{
        VStack(alignment:.leading,spacing:4){
            Text(title)
            Text(detail).font(.callout).foregroundStyle(TileInk.secondary)
        }
    }
    func preference(_ title:String,_ detail:String,isOn:Binding<Bool>)->some View{
        HStack{
            descriptionRow(title,detail)
            Spacer()
            Toggle(title,isOn:isOn).labelsHidden().accessibilityLabel(title).controlSize(.small)
        }
    }
    var body:some View {
        VStack(alignment:.leading,spacing:16){
            ActivitySettings()
            NasPanel()
            VStack(alignment:.leading,spacing:14){
                heading("Appearance","display")
                HStack{
                    descriptionRow("Theme","Contrast, transparency and motion follow macOS.")
                    Spacer()
                    Picker("Theme",selection:$appearance){
                        Text("System").tag(0);Text("Light").tag(1);Text("Dark").tag(2)
                    }.pickerStyle(.segmented).labelsHidden().frame(width:204)
                }
            }.card()
            VStack(alignment:.leading,spacing:14){
                heading("Storage","internaldrive")
                preference("Keep a local CSV of each session","Applies to new sessions. Manual CSV recordings are saved separately.",isOn:Binding(get:{!temporary},set:{temporary = !$0}))
                HStack{
                    descriptionRow("Local recordings","View sessions and imported USB files in Finder.")
                    Spacer()
                    Button("Show in Finder"){
                        let root=FileManager.default.urls(for:.applicationSupportDirectory,in:.userDomainMask)[0]
                        let folder=root.appendingPathComponent("C2 Link")
                        NSWorkspace.shared.open(FileManager.default.fileExists(atPath:folder.path) ? folder:root)
                    }
                }
            }.card()
            VStack(alignment:.leading,spacing:14){
                heading("Connection","antenna.radiowaves.left.and.right")
                preference("Auto-connect to the last meter","Look for the last working C2 Pro when Bluetooth becomes available.",isOn:Binding(get:{!manual},set:{_ in c2action(102)}))
                preference("Automatically reconnect","Keep the recording open while retrying the same meter after signal loss.",isOn:Binding(get:{!noRetry},set:{_ in c2action(31)}))
                HStack{
                    descriptionRow("Sample rate","Requested Bluetooth readings per second.")
                    Spacer()
                    RatePicker()
                }
            }.card()
            VStack(alignment:.leading,spacing:14){
                heading("Alientek C2 Pro","cable.connector")
                preference("Detect USB recordings automatically","Read the two offline slots when the meter’s PC port connects.",isOn:Binding(get:{!usbManual},set:{_ in c2action(30)}))
                HStack{
                    Text("Imports leave both originals on the meter.").foregroundStyle(TileInk.secondary)
                    Spacer()
                    Button("USB recordings"){c2action(1)}
                    Button("Diagnostics"){c2action(4)}
                }
            }.card()
            VStack(alignment:.leading,spacing:12){
                heading("Alerts","bell")
                HStack{
                    descriptionRow("High power (W)","Play a sound at this limit. Set to zero to turn off.")
                    Spacer()
                    TextField("Watts",value:$limit,format:.number).frame(width:110)
                }
            }.card()
        }.toggleStyle(.switch).padding(.horizontal,12).padding(.top,10).padding(.bottom,20)
    }

}

@_cdecl("newSessionPath")
public func newSessionPath()->UnsafeMutableRawPointer? {
    do {
        let directory=try FileManager.default.url(for:.applicationSupportDirectory,in:.userDomainMask,appropriateFor:nil,create:true).appendingPathComponent("C2 Link/Sessions")
        try FileManager.default.createDirectory(at:directory,withIntermediateDirectories:true)
        let formatter=DateFormatter()
        formatter.locale=Locale(identifier:"en_US_POSIX")
        formatter.dateFormat="yyyy-MM-dd HH.mm.ss.SSS"
        let file=directory.appendingPathComponent("Session "+formatter.string(from:Date())+".csv")
        return Unmanaged.passRetained(file.path as NSString).toOpaque()
    } catch {return nil}
}
