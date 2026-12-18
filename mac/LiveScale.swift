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
