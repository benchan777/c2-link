import SwiftUI
import CryptoKit

@_cdecl("archiveSlot")
public func archiveSlot(_ bytes:UnsafeRawPointer,_ length:UInt,_ slot:Int32)->UnsafeMutableRawPointer?{
    do {
        let data=Data(bytes:bytes,count:Int(length))
        let hash=SHA256.hash(data:data).prefix(12).map{String(format:"%02x",$0)}.joined()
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
                Text("Imports stay on this Mac. Identical samples from the same slot reuse the saved file. Both originals stay on the meter.").foregroundStyle(.secondary)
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
    func preference(_ title:String,isOn:Binding<Bool>)->some View{
        HStack{
            Text(title)
            Spacer()
            Toggle(title,isOn:isOn).labelsHidden().accessibilityLabel(title)
        }
    }
    var body:some View {
        VStack(alignment:.leading,spacing:16){
            VStack(alignment:.leading,spacing:14){
                Label("Bluetooth",systemImage:"antenna.radiowaves.left.and.right").font(.headline)
                preference("Auto-connect to the last meter",isOn:Binding(get:{!manual},set:{_ in c2action(102)}))
                preference("Retry after signal loss and keep recording",isOn:Binding(get:{!noRetry},set:{_ in c2action(31)}))
                HStack{
                    Text("Sample rate");Spacer()
                    RatePicker()
                }
            }.card()
            VStack(alignment:.leading,spacing:14){
                Label("Alientek C2 Pro",systemImage:"cable.connector").font(.headline)
                preference("Detect USB recordings automatically",isOn:Binding(get:{!usbManual},set:{_ in c2action(30)}))
                HStack{
                    Text("Both offline slots stay on the meter.").foregroundStyle(TileInk.secondary)
                    Spacer()
                    Button("USB recordings"){c2action(1)}
                    Button("Diagnostics"){c2action(4)}
                }
            }.card()
            VStack(alignment:.leading,spacing:12){
                Label("Session recovery",systemImage:"internaldrive").font(.headline)
                preference("Keep a local CSV of each session",isOn:Binding(get:{!temporary},set:{temporary = !$0}))
                Text("Applies to new sessions. Files stay in Application Support until removed in Finder.").foregroundStyle(TileInk.secondary)
            }.card()
            VStack(alignment:.leading,spacing:12){
                Label("Alerts",systemImage:"bell").font(.headline)
                HStack{Text("High power (W)");Spacer();TextField("Watts",value:$limit,format:.number).frame(width:110)}
                Text("Play a sound when power reaches this limit. Set to zero to turn off.").foregroundStyle(TileInk.secondary)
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
