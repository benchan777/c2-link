enum ImportMeter:String,CaseIterable {
    case c2="Alientek C2 Pro"
    case km="POWER-Z KM003C"
}

struct MeterPresentation {
    let c2:Bool
    let km:Bool
    var connected:[ImportMeter] {
        ImportMeter.allCases.filter{$0 == .c2 ? c2:km}
    }
    func showImports(bluetoothBusy:Bool,hasSession:Bool)->Bool {
        (c2 || km) && !bluetoothBusy && !hasSession
    }
    func selected(_ choice:ImportMeter?,c2Busy:Bool,kmBusy:Bool)->ImportMeter {
        if let choice{return choice}
        if c2Busy{return .c2}
        if kmBusy{return .km}
        return connected.first ?? .c2
    }
    func bluetoothLabel(_ status:String)->String {
        (c2 || km) && status=="Failed" ? "Disconnected":status
    }
}

struct USBInventory {
    let connected:Bool
    let busy:Bool
    let count:Int?
    var empty:Bool{connected && !busy && count==0}
    var summary:String {
        guard connected else{return "Disconnected"}
        if busy{return "Connected · USB busy"}
        guard let count else{return "Connected"}
        return "Connected · "+String(count)+(count==1 ? " recording":" recordings")
    }
}
