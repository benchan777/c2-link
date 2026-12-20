import SwiftUI

extension USBInventory {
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
            let inventory:USBInventory = meter == .c2 ? .slots :
                USBInventory(connected:!km.routes.isEmpty,busy:km.busy,count:km.catalogLoaded ? km.entries.count:nil)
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
