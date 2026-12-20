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
                }
                Spacer(minLength:8)
                Button("Import recordings…"){
                    dismissMenu()
                    desk.openImport(meter)
                }.fixedSize().accessibilityLabel("Import recordings from "+meter.rawValue)
            }
        }
    }
}
