import Foundation

enum LiveScale:String,CaseIterable{
    case auto="Auto",zero="Zero-based",detail="Detail"

    func bounds(_ minimum:Double,_ maximum:Double,channel:Int)->(low:Double,high:Double,step:Double){
        let signal=channel==5
        let floorSpan=signal ? 4.0 : channel==2 ? 0.04:0.001
        var lo=minimum.isFinite ? minimum:0
        var hi=maximum.isFinite ? maximum:0
        let peak=max(abs(lo),abs(hi))
        if signal && self != .detail{
            lo=min(lo,-100);hi=hi > -20 ? 0:-20
        }else if self == .zero || peak<floorSpan || (self == .auto && hi-lo>=peak*0.4){
            lo=min(0,lo);hi=max(0,hi)
        }else{
            let width=max(floorSpan,peak*(self == .detail ? 0.002:0.08),(hi-lo)*1.2)
            let center=(lo+hi)/2
            lo=center-width/2;hi=center+width/2
        }
        let raw=max(floorSpan,hi-lo)/4
        let base=pow(10.0,floor(log10(raw)))
        let step=([1.0,2,2.5,5,10].first{$0*base>=raw} ?? 10)*base
        let lower=floor(lo/step)*step
        let upper=max(lower+step,ceil(hi/step)*step)
        return (lower,upper-lower<floorSpan ? lower+4*step:upper,step)
    }
}

// Reserve room for the metric strip, graph toolbar and open disclosures.
enum MonitorLayout {
    static func plotHeight(_ height:Double, expanded:Bool, empty:Bool, multiple:Bool,
                           details:Bool, diagnostics:Bool, summary:Bool, sampling:Bool, electrical:Bool)->Double{
        if expanded{return max(320,height-155)}
        if empty{return 120}
        let meter=details ? (diagnostics ? 132.0:90.0):0
        let extra=summary && sampling ? (electrical ? 215.0:82.0):0
        let available=height-345-meter-(summary ? 265:0)-extra
        return min(500,max(multiple ? 250:160,available))
    }
}

struct PowerContract {
    let fields:[String]
    private func number(_ field:Int,_ prefix:String,_ suffix:String)->Double? {
        let raw=fields[field]
        guard raw.hasPrefix(prefix),raw.hasSuffix(suffix) else{return nil}
        let text=String(raw.dropFirst(prefix.count).dropLast(suffix.count)).trimmingCharacters(in:.whitespaces)
        guard text.range(of:#"^[0-9]+(?:\.[0-9]+)?$"#,options:.regularExpression) != nil,
              let n=Double(text),n.isFinite,n>0 else{return nil}
        return n
    }
    var volts:Double?{number(4,"FIX:","V")}
    var amps:Double?{number(5,"","A")}
    var limit:Double?{
        guard let v=volts,let a=amps,(v*a).isFinite else{return nil}
        return v*a
    }
    var standard:String{fields[0].hasPrefix("PD") ? "USB PD "+String(fields[0].dropFirst(2)):fields[0]}
    var reported:String{number(1,"","W").map{String(format:"%.6g W",$0)} ?? fields[1]}
    var voltage:String{volts.map{String(format:"Fixed %.1f V",$0)} ?? fields[4]}
    var current:String{amps.map{String(format:"%.2f A",$0)} ?? fields[5]}
    var profile:String{fields[3].replacingOccurrences(of:"POS:",with:"Profile ")}
    var source:String{fields[2].replacingOccurrences(of:"SRC:",with:"")}
    var summary:String{[standard,voltage,current].filter{$0 != "—" && !$0.isEmpty}.joined(separator:" · ")}
}

// Viewport only. All positions are elapsed seconds in the saved preview.
struct PreviewWindow {
    let full:ClosedRange<Double>
    var length:Double{full.upperBound-full.lowerBound}
    func window(start:Double,width:Double)->ClosedRange<Double>{
        guard width.isFinite,start.isFinite,width<length else{return full}
        let span=min(length,max(min(length,2),width))
        let left=min(full.upperBound-span,max(full.lowerBound,start))
        return left...min(full.upperBound,left+span)
    }
    func zoom(_ current:ClosedRange<Double>,factor:Double,anchor:Double)->ClosedRange<Double>{
        let old=current.upperBound-current.lowerBound
        let span=min(length,max(min(length,2),old*factor))
        return window(start:current.lowerBound+(old-span)*min(1,max(0,anchor)),width:span)
    }
    func activity(_ times:[Double],_ power:[Double],threshold:Double)->ClosedRange<Double>?{
        guard times.count==power.count,let a=power.firstIndex(where:{abs($0)>threshold}),
              let b=power.lastIndex(where:{abs($0)>threshold}) else{return nil}
        let padding=max(1,length/200)
        return window(start:max(full.lowerBound,times[a]-padding),width:min(full.upperBound,times[b]+padding)-max(full.lowerBound,times[a]-padding))
    }
}
