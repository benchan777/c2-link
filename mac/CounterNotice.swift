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

// Diagnostic view of the original C2KM1 samples. Never feeds the projection.
struct KMCounterDiagnostics:Sendable {
    private struct Row:Sendable {
        let volts,amps,charge,energy:Double
        var watts:Double{abs(volts*amps)}
    }
    private let rows:[Row]
    let sampleWh:Double
    var firstWh:Double{abs(rows[0].energy)/1e6}
    init?(_ data:Data,count:Int){
        guard (2...65535).contains(count),data.count==54+16*count,
              data.starts(with:"C2KM1\n".utf8),data[23]>0,
              Int(data[24])+256*Int(data[25])==count else{return nil}
        let samples:[Row]=data.withUnsafeBytes{(bytes:UnsafeRawBufferPointer) in
            (0..<count).map{i in
                func value(_ k:Int)->Double{
                    Double(Int32(littleEndian:bytes.loadUnaligned(fromByteOffset:54+16*i+4*k,as:Int32.self)))
                }
                return Row(volts:value(0)/1e6,amps:value(1)/1e6,charge:value(2),energy:value(3))
            }
        }
        var sum=0.0
        for i in 1..<count{sum+=samples[i-1].watts+samples[i].watts}
        sampleWh=sum*Double(data[23])/7200
        rows=samples
    }
    func counter(_ i:Int,_ k:Int)->Double{
        k==3 ? rows[i].energy/1e6 : rows[i].charge/1e3
    }
    // A20 signature. After a 2^32 nWh step the residual must agree with
    // the independent charge increment at the lower voltage, within 15 µWh.
    func rollover(_ i:Int)->Bool{
        guard i>0,i<rows.count else{return false}
        let a=rows[i-1],b=rows[i],dq=b.charge-a.charge
        let residual=b.energy-a.energy+4294967.296
        return a.energy>0 && b.energy<0 && b.volts>=3 && a.volts-b.volts>=3 &&
            (0...200).contains(dq) && (-2...1000).contains(residual) && abs(residual-dq*b.volts)<=15
    }
}
