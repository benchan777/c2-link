@main struct MeterPresentationChecks {
    static func main(){
        let row=LogPreviewRow("+00001.234  -79 dBm age 20 ms          Checksum failure on channel 1")
        precondition(row.elapsed=="+00001.234" && row.signal=="-79 dBm age 20 ms" && row.category == .errors)
        precondition(LogPreviewRow("+00001.222  signal unavailable         Retry 1").category == .warnings)
        precondition(LogFilter.category("Reply #1") == .all)
        precondition(row.hasSignal && !LogPreviewRow("+00001.222  signal unavailable         Retry 1").hasSignal)
        precondition(diagnosticTitle("Failed",detail:"Connection timed out. Retry.")=="Connection timed out")
        precondition(diagnosticTitle("Failed",detail:"Other failure")=="Connection failed")
        var alert=AlertThreshold(active:16.735,saved:20)
        precondition(alert.displayed==16.735)
        alert.setEnabled(false)
        precondition(alert.active==0 && alert.displayed==16.735)
        alert.edit(12)
        precondition(alert.active==0 && alert.displayed==12)
        alert.setEnabled(true)
        alert.edit(.nan)
        alert.edit(-2)
        precondition(alert.active==12)
        alert.edit(0)
        precondition(!alert.enabled && alert.displayed==12)
        alert.setEnabled(true)
        precondition(alert.active==12)
        let unchecked=USBInventory(connected:true,busy:false,count:nil)
        precondition(unchecked.countSuffix.isEmpty)
        precondition(!unchecked.empty && unchecked.summary=="Connected")
        let empty=USBInventory(connected:true,busy:false,count:0)
        precondition(empty.empty && empty.summary=="Connected · 0 recordings")
        for count in [0,1,2,16]{
            let busy=USBInventory(connected:true,busy:true,count:count)
            let offline=USBInventory(connected:false,busy:false,count:count)
            precondition(!busy.empty && busy.summary=="Connected · USB busy")
            precondition(!offline.empty && offline.summary=="Disconnected")
            let checked=USBInventory(connected:true,busy:false,count:count)
            precondition(offline.countSuffix.isEmpty)
            precondition(checked.countSuffix==" · "+String(count)+(count==1 ? " recording":" recordings"))
            precondition(checked.empty==(count==0))
            precondition(checked.summary=="Connected · "+String(count)+(count==1 ? " recording":" recordings"))
        }
        print("USB inventory counts, empty, busy, disconnected and unchecked states passed")
        let sorted=Array((0..<16).reversed())
        let saved=[9:"A10",10:"A11",12:"A13",15:"A16"]
        let full=KMImportList(ordered:sorted,saved:saved,newOnly:false,selected:[])
        precondition(full.summary=="16 recordings · 12 new · 4 imported")
        precondition(full.visible==sorted && full.pending==[14,13,11,8,7,6,5,4,3,2,1,0])
        let filtered=KMImportList(ordered:sorted,saved:saved,newOnly:true,selected:[15,11,14])
        precondition(filtered.summary==full.summary && filtered.visible==full.pending)
        precondition(filtered.chosen==[11,14] && filtered.pending==[14,11])
        let done=KMImportList(ordered:[9],saved:saved,newOnly:true,selected:[9])
        precondition(done.summary=="1 recording · 0 new · 1 imported")
        precondition(done.visible.isEmpty && done.pending.isEmpty && done.chosen.isEmpty)
        let deleted=KMImportList(ordered:[9],saved:[:],newOnly:true,selected:[])
        precondition(deleted.visible==[9] && deleted.pending==[9])
        print("KM003C totals, sorted selections, new-only filter and reimport passed")
        for c2 in [false,true] {
            for km in [false,true] {
                let ui=MeterPresentation(c2:c2,km:km)
                precondition(ui.connected.contains(.c2)==c2)
                precondition(ui.connected.contains(.km)==km)
                precondition(ui.showImports(bluetoothBusy:false,hasSession:false)==(c2 || km))
                precondition(!ui.showImports(bluetoothBusy:true,hasSession:false))
                precondition(!ui.showImports(bluetoothBusy:false,hasSession:true))
                precondition(ui.bluetoothLabel("Failed")=="Connection failed")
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
