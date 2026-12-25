import Foundation

@main struct ReadingTextChecks {
    static func main() {
        precondition(LiveMeasurement.supported(16)==4)
        precondition(LiveMeasurement.supported(12)==(4 | 8))
        precondition(LiveMeasurement.supported(32)==32)
        precondition(LiveMeasurement.titles.keys.allSatisfy{$0 & 16 == 0})
        for places in [2,3,4,6] {
            let decimal=Locale.current.decimalSeparator ?? "."
            precondition(number(0,places)=="0"+decimal+String(repeating:"0",count:places))
        }
        precondition(number(nil,3)=="—" && number(.nan,4)=="—")
        func rate(_ sps:Double = .nan,_ status:String="Connected",paused:Bool=false,compact:Bool=false)->String{
            rateDescription(sps,paused:paused,live:status != "Disconnected",status:status,compact:compact)
        }
        precondition(rate(1)==number(1,2)+" SPS received")
        precondition(rate(1.24,compact:true)==number(1.24,2)+" SPS")
        precondition(rate()=="Waiting for consecutive readings")
        precondition(rate(.nan,compact:true)=="Measuring…")
        precondition(rate(.nan,"Delayed")=="Readings delayed")
        precondition(rate(1,paused:true)=="Paused")
        precondition(rate(1,"Disconnected")=="Waiting for connection")
        precondition(rate(1,"Disconnected",compact:true)=="Disconnected")
        precondition(rateDescription(0,paused:false,live:false,status:"Failed",compact:false)=="Waiting for connection")
        precondition(requestedRate(1)=="1 SPS")
        precondition(requestedRate(3.33)==number(3.33,2)+" SPS")
        print("Reading precision and connected, waiting, delayed, paused and disconnected rate labels passed")
    }
}
