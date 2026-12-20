@main struct MeterPresentationChecks {
    static func main(){
        let unchecked=USBInventory(connected:true,busy:false,count:nil)
        precondition(!unchecked.empty && unchecked.summary=="Connected")
        let empty=USBInventory(connected:true,busy:false,count:0)
        precondition(empty.empty && empty.summary=="Connected · 0 recordings")
        for count in [0,1,2,16]{
            let busy=USBInventory(connected:true,busy:true,count:count)
            let offline=USBInventory(connected:false,busy:false,count:count)
            precondition(!busy.empty && busy.summary=="Connected · USB busy")
            precondition(!offline.empty && offline.summary=="Disconnected")
            let checked=USBInventory(connected:true,busy:false,count:count)
            precondition(checked.empty==(count==0))
            precondition(checked.summary=="Connected · "+String(count)+(count==1 ? " recording":" recordings"))
        }
        print("USB inventory counts, empty, busy, disconnected and unchecked states passed")
        for c2 in [false,true] {
            for km in [false,true] {
                let ui=MeterPresentation(c2:c2,km:km)
                precondition(ui.connected.contains(.c2)==c2)
                precondition(ui.connected.contains(.km)==km)
                precondition(ui.showImports(bluetoothBusy:false,hasSession:false)==(c2 || km))
                precondition(!ui.showImports(bluetoothBusy:true,hasSession:false))
                precondition(!ui.showImports(bluetoothBusy:false,hasSession:true))
                precondition(ui.bluetoothLabel("Failed")==((c2 || km) ? "Disconnected":"Failed"))
                for state in ["Scanning","Connected","Delayed","Reconnecting","Disconnected"] {
                    precondition(ui.bluetoothLabel(state)==state)
                }
                precondition(ui.selected(nil,c2Busy:false,kmBusy:false)==(km && !c2 ? .km:.c2))
                precondition(ui.selected(nil,c2Busy:true,kmBusy:true) == .c2)
                precondition(ui.selected(nil,c2Busy:false,kmBusy:true) == .km)
                for requested in ImportMeter.allCases {
                    precondition(ui.selected(requested,c2Busy:false,kmBusy:false)==requested)
                    precondition(ui.selected(requested,c2Busy:true,kmBusy:false)==requested)
                    precondition(ui.selected(requested,c2Busy:false,kmBusy:true)==requested)
                }
            }
        }
        print("USB presence combinations, import routing, session visibility and Bluetooth status passed")
    }
}
