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
        status=="Failed" ? "Connection failed":status
    }
}

struct USBInventory {
    let connected:Bool
    let busy:Bool
    let count:Int?
    var empty:Bool{connected && !busy && count==0}
    var countSuffix:String {
        guard connected,let count else{return ""}
        return " · "+String(count)+(count==1 ? " recording":" recordings")
    }
    var summary:String {
        guard connected else{return "Disconnected"}
        if busy{return "Connected · USB busy"}
        return "Connected"+countSuffix
    }
}

// Keep original catalog indices so a sorted or filtered list imports the right files.
struct KMImportList {
    let visible:[Int]
    let pending:[Int]
    let chosen:Set<Int>
    let summary:String

    init(ordered:[Int],saved:[Int:String],newOnly:Bool,selected:Set<Int>){
        let fresh=ordered.filter{saved[$0]==nil}
        let rows=newOnly ? fresh:ordered
        let selection=selected.intersection(rows)
        visible=rows
        chosen=selection
        pending=selection.isEmpty ? fresh:fresh.filter{selection.contains($0)}
        summary=String(ordered.count)+(ordered.count==1 ? " recording":" recordings")
            + " · \(fresh.count) new · \(ordered.count-fresh.count) imported"
    }
}

enum LogFilter:String,CaseIterable {
    case all="All",warnings="Warnings",errors="Errors"
    static func category(_ event:String)->Self {
        if ["Checksum failure","Decode failed","Connect failed","Write failed","Notification failed","Silence timeout"].contains(where:event.hasPrefix){return .errors}
        if ["Retry ","EXCLUDED ","Long interval","Ignored frame","Slow reading","Timer interval","Delayed ","Write blocked","Expired ","RSSI unavailable","Disconnected"].contains(where:event.hasPrefix){return .warnings}
        return .all
    }
}

func diagnosticTitle(_ state:String,detail:String)->String {
    guard state=="Failed" else{return state}
    return detail.hasPrefix("Connection timed out.") ? "Connection timed out":"Connection failed"
}

struct LogPreviewRow {
    var hasSignal:Bool { !signal.isEmpty && signal != "signal unavailable" }
    let elapsed:String,signal:String,event:String
    let category:LogFilter
    init(_ line:Substring){
        // bleEvent separates the three fields with two or more spaces.
        let words=line.split(separator:" ",omittingEmptySubsequences:false)
        elapsed=String(words.first ?? "")
        let rest=words.dropFirst().drop(while:{$0.isEmpty})
        signal=rest.prefix(while:{!$0.isEmpty}).joined(separator:" ")
        event=rest.drop(while:{!$0.isEmpty}).drop(while:{$0.isEmpty}).joined(separator:" ")
        category=LogFilter.category(event)
    }
}

// Keep the alarm engine's existing convention: only positive active limits fire.
struct AlertThreshold {
    var active:Double
    var saved:Double
    var enabled:Bool { active.isFinite && active>0 }
    var displayed:Double { enabled ? active:saved }
    mutating func setEnabled(_ on:Bool){
        if enabled {saved=active}
        active=on ? saved:0
    }
    mutating func edit(_ value:Double){
        guard value.isFinite,value>=0 else{return}
        if value==0 {setEnabled(false);return}
        if enabled {active=value}
        saved=value
    }
}

extension LogPreviewRow {
    init(usb line:Substring){
        let fields=line.split(separator:"·",maxSplits:1)
        elapsed=fields.count==2 ? String(fields[0]):""
        signal=""
        event=String(fields.last ?? line)
        let lower=event.lowercased()
        let terms=lower.split(separator:" ")
        let failed=terms.indices.contains{i in
            terms[i]=="failed" && (i==0 || terms[i-1] != "0")
        }
        if failed || ["error","could not","unavailable","timeout","timed out","not enough","mismatch"].contains(where:lower.contains){
            category = .errors
        }else if ["retry","disconnect","cancel","check cable","interrupted"].contains(where:lower.contains){
            category = .warnings
        }else{category = .all}
    }
}
