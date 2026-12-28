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
    @State private var recent=[Recording]()
    private var latest:Recording?{recent.first}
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
        VStack(alignment:.leading,spacing:14){
            HStack{
                VStack(alignment:.leading,spacing:6){
                    Label(meter.rawValue+" · USB connected",systemImage:"cable.connector")
                        .font(.headline).foregroundStyle(Ink.efficiency)
                    Text(detail).monospacedDigit()
                }
                Spacer()
                if let latest{Button("View latest"){desk.showRecording(latest.id)}}
                Button("Browse meter…"){desk.openImport(meter)}
                if meter == .km,checked,km.catalogLoaded,entries.count>imported,km.routes.count==1,let route=km.route{
                    Button("Import new (\(entries.count-imported))",systemImage:"square.and.arrow.down"){
                        let pending=km.entries.indices.filter{km.entries[$0].sample_count>0 && km.saved(km.entries[$0])==nil}
                        desk.openImport(meter)
                        if !pending.isEmpty{km.start(route,pending)}
                    }.buttonStyle(.borderedProminent).disabled(km.busy)
                }
            }
            if !recent.isEmpty{
                Text("Recent imports").font(.headline)
                ForEach(recent){r in
                    Divider()
                    Button{desk.showRecording(r.id)}label:{
                        HStack(spacing:16){
                            VStack(alignment:.leading,spacing:4){
                                Text(Recording.resolve(Recording.savedLabel(r.id),fallback:r.name)).bold().lineLimit(1)
                                Text(durationLabel(Int(r.seconds))+" · "+r.samples.formatted()+" samples").foregroundStyle(TileInk.secondary)
                            }
                            Spacer()
                            Sparkline(r:r).frame(width:230,height:46)
                            Text(num(r.energy,3)+" Wh").bold().foregroundStyle(metricInk(Ink.energy)).frame(width:110,alignment:.trailing)
                            Image(systemName:"chevron.right")
                        }.contentShape(Rectangle())
                    }.buttonStyle(.plain).help("Open recording graph")
                }
            }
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
                }.sorted{$0.1>$1.1}.prefix(3)
                var previews=[Recording]()
                for (path,_) in newest{
                    let row=await PreviewCache.shared.read(path,revision:MeterMerge.stamp(path),live:false)
                    if row.samples>0{previews.append(row)}
                }
                return (saved.count,previews)
            }.value
            guard !Task.isCancelled else{return}
            imported=result.0
            recent=result.1
            checked=true
        }
    }
}
