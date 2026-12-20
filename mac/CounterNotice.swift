import Foundation

struct CounterNotice:Equatable {
    enum Level:String {
        case tracked="Counter recovery applied"
        case review="Review counter change"
        case missing="Counter sample unavailable"
    }
    let level:Level
    let sample:Int?
    static func conversion(_ wh:Double,_ mah:Double)->Bool {
        abs(wh-21.47483648)<=0.000001 && abs(mah-4294.967296)<=0.001
    }
    static func assess(_ events:Set<Int>,_ uncertain:Set<Int>,count:Int,paired:(Int)->Bool)->Self? {
        let indices=events.union(uncertain).sorted()
        guard !indices.isEmpty else{return nil}
        let valid=indices.filter{$0>0 && $0<count}
        let review=valid.first{uncertain.contains($0) || paired($0)}
        let level:Level=indices.count != valid.count ? .missing : review==nil ? .tracked:.review
        return Self(level:level,sample:review ?? valid.first)
    }
    static func read(_ original:String,_ events:[Int],_ uncertain:[Int])->Self? {
        guard !events.isEmpty || !uncertain.isEmpty else{return nil}
        let rows=original.split(whereSeparator:{$0.isNewline})
        return assess(Set(events),Set(uncertain),count:rows.count-1){i in
            let a=rows[i].split(separator:","),b=rows[i+1].split(separator:",")
            guard a.count==7,b.count==7,let e=Double(a[4]),let f=Double(b[4]),
                  let q=Double(a[5]),let r=Double(b[5]) else{return false}
            return conversion(e-f,(q-r)*1000)
        }
    }
}
