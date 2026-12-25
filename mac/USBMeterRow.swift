import SwiftUI

extension USBInventory {
    @MainActor static func inventory(for meter:ImportMeter,km:KMModel)->USBInventory {
        if meter == .c2{return .slots}
        let count=km.catalogLoaded ? km.entries.filter{$0.sample_count>0}.count:nil
        return USBInventory(connected:!km.routes.isEmpty,busy:km.busy,count:count)
    }
    @MainActor static var slots:USBInventory {
        let count=(0..<2).filter{c2device(Int32($0),0)>0}.count
        return USBInventory(connected:c2usb() != 0,busy:c2busy() != 0,count:flag(23) ? count:nil)
    }
}

// Reuse the existing catalog and slot observations. Opening this view never polls a meter.
struct USBMeterRow:View {
    let meter:ImportMeter
    var dismissMenu:()->Void = {}
    @EnvironmentObject private var desk:Desk
    @ObservedObject private var km=KMModel.shared
    var body:some View {
        TimelineView(.periodic(from:.now,by:1)){_ in
            let inventory=USBInventory.inventory(for:meter,km:km)
            HStack(spacing:12){
                VStack(alignment:.leading,spacing:4){
                    Text(meter.rawValue).font(.headline)
                    Text(inventory.summary).font(.callout)
                        .foregroundStyle(inventory.connected ? Ink.efficiency:Color.secondary)
                    if !inventory.connected {
                        Text(meter == .km ? "Connect the HID/PC port with a USB data cable.":"Connect the PC port with a USB data cable.")
                            .font(.callout).foregroundStyle(TileInk.secondary).fixedSize(horizontal:false,vertical:true)
                    }
                }
                Spacer(minLength:8)
                if inventory.connected{
                    Button("Import recordings…"){
                        dismissMenu()
                        desk.openImport(meter)
                    }.fixedSize().accessibilityLabel("Import recordings from "+meter.rawValue)
                }
            }
        }
    }
}

// Use the existing catalog and local library only. A C2 slot cannot be
// identified reliably until the device verifies it during import.
struct MeterOverview:View{
    let meter:ImportMeter
    @ObservedObject private var km=KMModel.shared
    @EnvironmentObject private var desk:Desk
    @State private var latest:Recording?
    @State private var imported=0
    @State private var checked=false
    private var paths:[String]{CsvStore().recent}
    private var entries:[KMEntry]{meter == .km ? km.entries.filter{$0.sample_count>0}:[]}
    private var detail:String{
        let inventory=USBInventory.inventory(for:meter,km:km)
        if inventory.busy{return "Checking USB meter…"}
        guard let count=inventory.count else{return "Open import to check stored recordings."}
        if count==0{return "No recordings stored on this meter."}
        if meter == .km && checked{
            return "\(count) stored · \(max(0,count-imported)) new · \(imported) imported"
        }
        let slot=c2flag(21)
        if meter == .c2 && slot>0{return "\(count) stored · Slot \(slot) verified as imported"}
        return "\(count) stored"
    }
    var body:some View{
        HStack(spacing:16){
            VStack(alignment:.leading,spacing:6){
                Label(meter.rawValue+" · USB connected",systemImage:"cable.connector")
                    .font(.headline).foregroundStyle(Ink.efficiency)
                Text(detail).monospacedDigit()
                if let latest{
                    let name=Recording.resolve(Recording.savedLabel(latest.id),fallback:latest.name)
                    Text("Latest saved · "+name+" · "+durationLabel(Int(latest.seconds))+" · "+num(latest.energy,3)+" Wh")
                        .foregroundStyle(TileInk.secondary).lineLimit(1).help(name)
                }
            }
            Spacer()
            if let latest{
                Button("View latest"){desk.showRecording(latest.id)}
            }
            Button("Import recordings…",systemImage:"square.and.arrow.down"){
                desk.openImport(meter)
            }.buttonStyle(.borderedProminent).accessibilityLabel("Import recordings from "+meter.rawValue)
        }.card(tint:actionInk)
        .task(id:paths+entries.map(\.key)){
            let files=paths,keys=entries.map(\.key),isKM=meter == .km
            checked=false
            let result=await Task.detached(priority:.utility){
                let prefs=UserDefaults.standard
                let available=Set(files.filter{FileManager.default.fileExists(atPath:$0)})
                let saved=keys.compactMap{prefs.string(forKey:"km.entry."+$0)}.filter{available.contains($0)}
                let candidates=available.filter{path in
                    isKM ? KMStore.owns(path) && !prefs.bool(forKey:"km.untimed."+path) :
                        path.contains("/C2 Link/Recordings/USB Slot ") || prefs.bool(forKey:"C2USB."+path)
                }
                let newest=candidates.compactMap{path -> (String,Date)? in
                    guard let date=try? URL(fileURLWithPath:path).resourceValues(forKeys:[.contentModificationDateKey]).contentModificationDate else{return nil}
                    return (path,date)
                }.max{$0.1<$1.1}
                return (saved.count,newest.map{Recording($0.0)})
            }.value
            guard !Task.isCancelled else{return}
            imported=result.0
            latest=result.1
            checked=true
        }
    }
}
