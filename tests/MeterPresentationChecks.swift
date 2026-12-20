@main struct MeterPresentationChecks {
    static func main(){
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
