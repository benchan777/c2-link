import Foundation

// Wall time orders sources. Only elapsed ticks and stored counter deltas enter the CSV.
struct MergeSource:Identifiable,Sendable,Codable {
    let id:String
    let revision:String
    let name:String
    let samples:Int
    var start:Int64
    var uncertain:Bool
    var confirmed=false
    var wallSpan:Int64?
    var identity:String
}
// One immutable presentation per selection, even when reopening the same files.
struct MergeRequest:Identifiable {
    let id=UUID()
    let sources:[MergeSource]
    init?(_ rows:[MergeSource]){
        guard rows.count>=2,Set(rows.map(\.id)).count==rows.count,
              Set(rows.map(\.identity)).count==rows.count,
              rows.allSatisfy({$0.samples>0 && !$0.revision.isEmpty}) else{return nil}
        sources=rows.sorted{$0.start<$1.start}
    }
}
struct MergeSpan:Codable,Sendable {
    let source:String,hash:String
    let start:Int64,end:Int64,firstTick:Int64,offset:Int64
    let row:Int,count:Int,shared:Bool
}
struct MergeMap:Codable,Sendable {
    let id:UUID
    let operation:String,digest:String
    let compressed:Bool
    let spans:[MergeSpan]
    let breaks:[Int]
    let rows:Int
    static func read(_ path:String)->Self?{
        let url=URL(fileURLWithPath:path)
        guard url.lastPathComponent=="Merged.csv",let data=try? Data(contentsOf:url.deletingLastPathComponent().appendingPathComponent("map.json")),
              let map=try? JSONDecoder().decode(Self.self,from:data),map.id.uuidString==url.deletingLastPathComponent().lastPathComponent else{return nil}
        return map
    }
}
struct MergeProduct:Sendable{
    let csv:Data
    let map:MergeMap
    let elapsed:Int64
    let wh:Double,mah:Double
}
enum MeterMerge{
    static let limit=100_000
    static func stamp(_ path:String)->String?{
        guard let a=try? FileManager.default.attributesOfItem(atPath:path),let size=a[.size] as? NSNumber,let date=a[.modificationDate] as? Date else{return nil}
        return "\(size)-\(date.timeIntervalSince1970)"
    }
    static func prepare(_ input:[MergeSource],compact:Bool,progress:@Sendable (Int)->Void={_ in}) throws ->MergeProduct{
        let parts=input.sorted{$0.start==$1.start ? $0.identity<$1.identity:$0.start<$1.start}
        try checkedSync(parts.count>=2 && Set(parts.map(\.identity)).count==parts.count,"Choose at least two different recordings.")
        try checkedSync(parts.allSatisfy{$0.samples>0 && $0.samples<=limit} && parts.reduce(0){$0+$1.samples}<=limit,"Select up to 100,000 complete samples.")
        var result=Data((Wire.header+"\r\n").utf8)
        var elapsed:Int64=0,wallEnd:Int64=0,rows=0
        var energy=Decimal.zero,capacity=Decimal.zero
        var previous=[Double](),breaks=[Int](),spans=[MergeSpan]()
        let locale=Locale(identifier:"en_US_POSIX")
        func formatted(_ n:Decimal)->String{
            let s=NSDecimalNumber(decimal:n).stringValue
            if s.contains("E") || s.contains("e"){return s}
            let count=s.split(separator:".").last?.count ?? 0
            return s.contains(".") ? s+String(repeating:"0",count:max(0,6-count)):s+".000000"
        }
        var key="C2Merge1|\(compact)"
        for (index,part) in parts.enumerated(){
            try Task.checkCancellation()
            try checkedSync(!part.uncertain || part.confirmed,"Confirm each estimated start time.")
            try checkedSync((0...100_000_000_000_000).contains(part.start),"Invalid start date.")
            try checkedSync(stamp(part.id)==part.revision,"A recording changed. Reopen Merge.")
            let url=URL(fileURLWithPath:part.id)
            try checkedSync((try url.resourceValues(forKeys:[.fileSizeKey]).fileSize ?? Int.max) <= Wire.limit,"Source exceeds the sync size limit.")
            let bytes=try Data(contentsOf:url)
            let hash=bytes.fingerprint
            let prior=MergeMap.read(part.id)
            if let prior{try checkedSync(prior.digest==hash,"A merged source was edited outside C2 Link.")}
            let internalBreaks=Set(prior?.breaks ?? [])
            // A first NAS scan may assign a sync UUID after a local merge.
            // Keep retry detection stable across that transition.
            key+="|"+Data(part.id.utf8).fingerprint+"|"+hash+"|"+String(part.start)
            let join=index==0 ? 0:part.start-wallEnd
            try checkedSync(join>=0 && (index==0 || part.start>parts[index-1].start),"Recordings overlap. Check the start times.")
            let shared=index>0 && join==0
            if !compact{elapsed+=join}
            let offset=elapsed,baseRow=rows
            var first:Int64=0,last:Int64=0,count=0
            var lastWh=Decimal.zero,lastAh=Decimal.zero
            var header=false
            func append(_ raw:Data.SubSequence)throws{
                let line=String(decoding:raw,as:UTF8.self).trimmingCharacters(in:CharacterSet(charactersIn:"\r\u{feff}"))
                if !header{try checkedSync(line==Wire.header,"Expected an ATK-C recording.");header=true;return}
                if count%512==0{try Task.checkCancellation()}
                let c=line.split(separator:",",omittingEmptySubsequences:false)
                guard c.count==7,let t=Int64(c[6]),t>=last,t<=100_000_000_000_000,
                      c.prefix(6).allSatisfy({Double($0).map{$0.isFinite && abs($0)<=1e14}==true}),
                      let wh=Decimal(string:String(c[4]),locale:locale),let ah=Decimal(string:String(c[5]),locale:locale) else{
                    throw SyncFailure("Incomplete or unsupported CSV in "+part.name+". All six readings and millisecond times are required.")
                }
                let values=c.prefix(4).compactMap{Double($0)}
                if count==0{
                    first=t
                    if shared{
                        try checkedSync(part.samples>1 && values==previous,"Different readings share a boundary. Check the start times.")
                    }else if index>0{breaks.append(rows)}
                }else{
                    let dt=t-last
                    if dt==0 && (wh != lastWh || ah != lastAh){
                        throw SyncFailure("Counters changed at an identical timestamp. Check "+part.name+".")
                    }
                    elapsed+=dt
                    if internalBreaks.contains(count) || dt==0 || dt>1500{
                        breaks.append(rows)
                    }else{
                        // C2 and USB exports already account for pauses, radio loss and calibration.
                        if (wh<lastWh && previous[2]>=0 && values[2]>=0) || (ah<lastAh && previous[1]>=0 && values[1]>=0){
                            throw SyncFailure("A cumulative counter moved backwards. Check "+part.name+".")
                        }
                        energy+=wh-lastWh;capacity+=ah-lastAh
                    }
                }
                last=t;lastWh=wh;lastAh=ah;previous=values;count+=1
                if count==1 && shared{return}
                try checkedSync(elapsed<=100_000_000_000_000 && count<=part.samples,"Source count or duration changed.")
                try checkedSync(!energy.isNaN && !capacity.isNaN,"Counter precision exceeded.")
                let row=c.prefix(4).joined(separator:",")+","+formatted(energy)+","+formatted(capacity)+",\(elapsed)\r\n"
                result.append(contentsOf:row.utf8)
                try checkedSync(result.count<=Wire.limit,"Merged recording exceeds 16 MiB.")
                rows+=1
            }
            var start=0
            for i in bytes.indices where bytes[i]==10{try append(bytes[start..<i]);start=i+1}
            if start<bytes.count{try append(bytes[start...])}
            try checkedSync(count==part.samples && stamp(part.id)==part.revision,"A source is incomplete or changed.")
            wallEnd=part.start+max(last-first,part.wallSpan ?? 0)
            spans.append(MergeSpan(source:part.identity,hash:hash,start:part.start,end:wallEnd,firstTick:first,offset:offset,row:baseRow-(shared ? 1:0),count:count,shared:shared))
            progress(index+1)
        }
        let id=UUID()
        _=try Wire.encode(Session(id:id,usb:false,time:wallEnd,csv:result))
        let map=MergeMap(id:id,operation:Data(key.utf8).fingerprint,digest:result.fingerprint,compressed:compact,spans:spans,breaks:breaks,rows:rows)
        return MergeProduct(csv:result,map:map,elapsed:elapsed,wh:NSDecimalNumber(decimal:energy).doubleValue,mah:NSDecimalNumber(decimal:capacity).doubleValue*1000)
    }
    static func verify(_ sources:[MergeSource],_ map:MergeMap)throws{
        for (part,span) in zip(sources.sorted{$0.start==$1.start ? $0.identity<$1.identity:$0.start<$1.start},map.spans){
            try Task.checkCancellation()
            try checkedSync(stamp(part.id)==part.revision && part.identity==span.source,"A recording changed during review.")
            let data=try Data(contentsOf:URL(fileURLWithPath:part.id))
            try checkedSync(data.fingerprint==span.hash,"A recording changed during review.")
        }
    }
}
