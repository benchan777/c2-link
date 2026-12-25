import Foundation

func number(_ x: Double?, _ places: Int = 1) -> String {
  guard let x,x.isFinite else { return "—" }
  return x.formatted(.number.precision(.fractionLength(places)))
}

func requestedRate(_ rate:Double)->String {
    guard rate.isFinite else{return "—"}
    return rate.formatted(.number.precision(.fractionLength(0...2)))+" SPS"
}

func rateDescription(_ sps:Double,paused:Bool,live:Bool,status:String,compact:Bool)->String{
    if paused{return "Paused"}
    guard live else{
        if !compact && (status=="Failed" || status=="Disconnected"){return "Waiting for connection"}
        return status
    }
    if sps.isFinite && sps>0{return number(sps,2)+(compact ? " SPS":" SPS received")}
    if status=="Delayed"{return "Readings delayed"}
    return compact ? "Measuring…":"Waiting for consecutive readings"
}

// Keys match the existing display channels and persisted Monitor preference.
enum LiveMeasurement {
    static let titles=[4:"Power (W)",8:"Accumulated energy (Wh)",1:"Voltage (V)",2:"Current (A)",
                       12:"Power + Energy",3:"Voltage + current",5:"Voltage + power",
                       6:"Current + power",7:"Voltage + current + power",32:"Bluetooth signal (dBm)"]
    static func supported(_ stored:Int)->Int{titles[stored] == nil ? 4:stored}
}
