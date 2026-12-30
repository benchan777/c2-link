import Foundation

// The USB slot header stores a little-endian UInt16 at offsets 10–11.
// A growing recording can still be the same session. Always compare samples on import.
func slotRestarted(_ previous:String?,count:Int)->Bool {
    guard let previous,let bytes=Data(base64Encoded:previous),bytes.count==21,count>0 else{return false}
    return count < Int(bytes[10])+256*Int(bytes[11])
}

// Same 21-byte little-endian header validated in usb_records.h.
struct SlotSummary {
    let samples:Int, period:Int, wh:Double, mah:Double
    init?(_ key:String?,slot:Int32){
        guard let key,let data=Data(base64Encoded:key),data.count==21,
              Int32(data[1])==slot else{return nil}
        func word(_ offset:Int)->UInt32{
            UInt32(littleEndian:data.withUnsafeBytes{$0.loadUnaligned(fromByteOffset:offset,as:UInt32.self)})
        }
        samples=Int(data[10])+256*Int(data[11])
        period=Int(word(2))
        wh=Double(Float(bitPattern:word(16)))/1000
        mah=Double(Float(bitPattern:word(12)))
        guard samples>0,(1...86400000).contains(period),wh.isFinite,mah.isFinite,wh>=0,mah>=0 else{return nil}
    }
}

struct Recording:Identifiable,Sendable,Codable,Hashable {
    let id:String
    var watts:[Double]=[]
    var samples=0
    var charge=0.0
    var averageWatts:Double?
    // Accumulate display statistics before preview decimation.
    struct Summary:Hashable,Codable,Sendable {
        var low=0.0,high=0.0,sum=0.0
        var count=0
        mutating func include(_ value:Double?){
            guard let value,value.isFinite else{return}
            low=count==0 ? value:min(low,value)
            high=count==0 ? value:max(high,value)
            sum+=value
            count+=1
        }
        var mean:Double{count>0 ? sum/Double(count):.nan}
    }
    var electrical:[Summary]?
    // Inspect the nearest preview point without bridging a recording gap.
    func previewSample(at seconds:Double)->Int?{
        guard let first=ticks.first,let last=ticks.last,seconds>=first,seconds<=last else{return nil}
        var low=0,high=ticks.count-1
        while low<high{
            let mid=(low+high)/2
            if ticks[mid]<seconds{low=mid+1}else{high=mid}
        }
        if low==0 || ticks[low]==seconds{return low}
        guard segments[low-1]==segments[low] else{return nil}
        return seconds-ticks[low-1]<=ticks[low]-seconds ? low-1:low
    }
    func previewCursor(fraction:Double,domain:ClosedRange<Double>)->Int?{
        guard (0...1).contains(fraction) else{return nil}
        let time=domain.lowerBound+fraction*(domain.upperBound-domain.lowerBound)
        guard let i=previewSample(at:time),domain.contains(ticks[i]) else{return nil}
        return i
    }
    var previewEnd:Double{ticks.last ?? 0}
    func previewDomain(seconds:Int)->ClosedRange<Double>{
        let first=ticks.first ?? 0
        let left=seconds>0 ? max(first,previewEnd-Double(seconds)):first
        return left...(previewEnd>left ? previewEnd:left+1)
    }
    var ticks:[Double]=[]
    var voltage:[Double]=[],current:[Double]=[]
    var energy=0.0,seconds=0.0,peak=0.0
    var date=Date.distantPast
    var fileIssue:FileIssue? = .unavailable
    enum FileIssue:String,Codable,Sendable {
        case unavailable="File unavailable"
        case empty="No readable samples"
    }
    var displayedDate:String {
        date == .distantPast ? "Date unavailable" : date.formatted(date:.abbreviated,time:.shortened)
    }
    var trough:Double?
    var peakMagnitude:Double{max(abs(trough ?? 0),abs(peak))}
    var localOnly:Bool{
        guard let size=revision?.split(separator:"-").first,let bytes=Int(size) else{return false}
        return bytes>Wire.limit
    }
    var estimated=false
    var meterSummary:String?
    var finish:Date?
    static func sessionTitle(low:Double,high:Double,km:Bool=false)->String {
        guard high.isFinite,low.isFinite else{return km ? "Recording":"C2 Pro session"}
        let magnitude=max(abs(low),abs(high))
        if magnitude==0{return "Idle session"}
        // Round the decimal reading half up, choosing precision before rounding.
        let digits=magnitude<10 ? 2:0
        let locale=Locale(identifier:"en_US_POSIX")
        guard var value=Decimal(string:String(magnitude),locale:locale) else{return "Recording"}
        var rounded=Decimal()
        NSDecimalRound(&rounded,&value,digits,.plain)
        var text=NSDecimalNumber(decimal:rounded).stringValue
        if digits==2{
            if !text.contains("."){text+="."}
            while text.split(separator:".",omittingEmptySubsequences:false).last!.count<2{text+="0"}
        }
        return text+(high>0 ? " W charging session":" W session")
    }
    static func defaultTitle(_ id:String,origin:String?,low:Double,high:Double)->String {
        let suggestedName=sessionTitle(low:low,high:high,km:origin=="KM003C")
        let base=URL(fileURLWithPath:id).deletingPathExtension().lastPathComponent
        if origin=="KM003C"{return "KM003C · "+suggestedName}
        if base.hasPrefix("USB Slot "),base.contains(" • "){return "C2 Pro storage · Slot "+String(base.dropFirst(9).prefix(1))}
        if base=="Merged"{return "Merged · C2 Pro"}
        if base.hasPrefix("Automatic "){return suggestedName}
        if base.hasPrefix("Session "),base.count==31{return suggestedName}
        if id.contains("/C2 Link/Synced/"){return origin=="USB" ? "C2 Pro storage · USB":origin=="Merged" ? "Merged · C2 Pro":suggestedName}
        return base
    }
    var name:String {
        Self.defaultTitle(id,origin:origin,low:trough ?? peak,high:samples==0 ? .nan:peak)
    }
    // The library already displays the source next to each recording.
    static func cardTitle(_ label:String?,generated:String,origin:String?)->String{
        let prefix="KM003C · "
        let compact=origin=="KM003C" && generated.hasPrefix(prefix)
            ? String(generated.dropFirst(prefix.count)):generated
        return resolve(label,fallback:compact)
    }
    static func savedLabel(_ path:String)->String?{
        UserDefaults.standard.data(forKey:"labels").flatMap{try? JSONDecoder().decode([String:String].self,from:$0)}?[path]
    }
    static func resolve(_ label:String?,fallback:@autoclosure ()->String)->String{
        let custom=label?.trimmingCharacters(in:.whitespacesAndNewlines) ?? ""
        return custom.isEmpty ? fallback():custom
    }
    var segments:[Int]=[]
    var captureBytes:Data?
    static func capture(_ path:String,revision:String?)->CaptureOrigin?{
        let k="c2sync.file."+Data(path.utf8).fingerprint
        let prefs=UserDefaults.standard
        guard let revision,prefs.string(forKey:k+".stamp")==revision,let id=prefs.string(forKey:k),
              let bytes=prefs.data(forKey:"c2sync.origin."+id) else{return nil}
        return try? CaptureOrigin.decode(bytes)
    }
    var origin:String?
    var revision:String?
    var source:MergeSource{
        let prior=MergeMap.read(id)
        let time=prior?.spans.first?.start ?? Int64((date.timeIntervalSince1970*1000).rounded())
        let span=prior.flatMap{m in m.spans.last.map{$0.end-time}}
        return MergeSource(id:id,revision:revision ?? "",name:name,samples:samples,start:time,uncertain:estimated,wallSpan:span,identity:Data(id.utf8).fingerprint)
    }
    init(_ path:String,activeManual:String?=nil){
        id=path
        revision=MeterMerge.stamp(path)
        let url=URL(fileURLWithPath:path)
        date=(try? url.resourceValues(forKeys:[.contentModificationDateKey]).contentModificationDate) ?? .distantPast
        guard revision != nil, FileManager.default.isReadableFile(atPath:path),
              (try? url.resourceValues(forKeys:[.isRegularFileKey]).isRegularFile)==true,
              let data=try? Data(contentsOf:url) else{return}
        fileIssue = .empty
        let map=MergeMap.read(path)
        let breaks=Set(map?.breaks ?? [])
        let prefs=UserDefaults.standard
        if map != nil {origin="Merged"}
        else if let tag=prefs.dictionary(forKey:"C2Origin."+path){
            if let d=tag["date"] as? Date,let size=tag["size"] as? NSNumber,
               revision=="\(size)-\(d.timeIntervalSince1970)" {origin=tag["source"] as? String}
        }else if path.contains("/C2 Link/Sessions/") && (url.lastPathComponent.hasPrefix("Session ") || url.lastPathComponent.hasPrefix("Automatic ")){
            origin="BLE"
        }else if prefs.bool(forKey:"C2USB."+path) || path.contains("/C2 Link/Recordings/USB Slot "){
            origin="USB"
        }else{
            let key="c2sync.file."+Data(path.utf8).fingerprint
            if prefs.bool(forKey:key+".usb") && prefs.string(forKey:key+".stamp")==revision{origin="USB"}
        }
        // Retain first, extrema and last per elapsed-time bucket, including narrow spikes.
        typealias Point=(i:Int,t:Double,w:Double,v:Double,a:Double,segment:Int)
        var first:Point?,last:Point?,lo:Point?,hi:Point?
        var volts=Summary(),amps=Summary(),power=Summary()
        var column = -1,segment=0,previous = -1.0
        func flush(){
            guard let first,let last,let lo,let hi else{return}
            var before = -1
            for p in [first,lo.i<hi.i ? lo:hi,lo.i<hi.i ? hi:lo,last] where p.i != before{
                ticks.append(p.t);watts.append(p.w);voltage.append(p.v);current.append(p.a)
                segments.append(p.segment);before=p.i
            }
        }
        data.withUnsafeBytes{(raw:UnsafeRawBufferPointer) in
            let b=raw.bindMemory(to:UInt8.self)
            var end=b.count
            while end>0 && (b[end-1]==10 || b[end-1]==13){end-=1}
            var offset=end
            while offset>0 && b[offset-1] != 44 && b[offset-1] != 10{offset-=1}
            let span=Double(String(decoding:b[offset..<end],as:UTF8.self)) ?? 0
            var start=0
            for i in 0...b.count where i==b.count || b[i]==10{
                defer{start=i+1}
                if Task.isCancelled{return}
                if i-start>512 || i<=start{continue}
                let c=String(decoding:b[start..<i],as:UTF8.self).trimmingCharacters(in:.whitespacesAndNewlines).split(separator:",",omittingEmptySubsequences:false)
                guard c.count==7,let w=Double(c[2]),let t=Double(c[6]),w.isFinite,t.isFinite,t>=0,t<=1e14 else{continue}
                if previous>=0 && (t-previous>1500 || t<=previous || breaks.contains(samples)){segment+=1}
                previous=t
                let v=Double(c[0]),a=Double(c[1])
                volts.include(v);amps.include(a);power.include(w)
                trough=min(trough ?? w,w)
                peak=samples==0 ? w:max(peak,w);seconds=t/1000;energy=Double(c[4]) ?? 0
                charge=(Double(c[5]) ?? 0)*1000
                let point:Point=(samples,seconds,w,v ?? 0,a ?? 0,segment)
                let bin=span>0 ? Int(min(255,256*t/span)):0
                if bin != column || last?.segment != segment{flush();first=point;lo=point;hi=point;column=bin}
                if w<(lo?.w ?? w){lo=point}
                if w>(hi?.w ?? w){hi=point}
                last=point;samples+=1
            }
            flush()
        }
        // Match the full viewer. Never average the downsampled sparkline.
        if samples>0{fileIssue=nil;averageWatts=power.mean;electrical=[volts,amps,power]}
        let formatter=DateFormatter()
        formatter.locale=Locale(identifier:"en_US_POSIX")
        formatter.dateFormat="yyyy-MM-dd HH.mm.ss.SSS"
        let base=url.deletingPathExtension().lastPathComponent
        if let start=map?.spans.first?.start {
            date=Date(timeIntervalSince1970:Double(start)/1000)
            if let end=map?.spans.last?.end{finish=Date(timeIntervalSince1970:Double(end)/1000)}
        }else if (origin=="BLE" || path==activeManual),let start=prefs.object(forKey:"C2Start."+path) as? Date{
            finish=date;date=start
        }else if origin=="BLE",path.contains("/C2 Link/Sessions/"),base.hasPrefix("Session "),let d=formatter.date(from:String(base.dropFirst(8))){
            finish=date
            date=d
        }else{
            estimated=true
            if date != .distantPast{finish=date;date=date.addingTimeInterval(-seconds)}
        }
        if let info=Self.capture(path,revision:revision){
            captureBytes=info.bytes
            if map==nil {
                origin=info.kind
                let canonical=Date(timeIntervalSince1970:Double(info.start)/1000)
                if abs(date.timeIntervalSince(canonical))>0.001 {finish=canonical.addingTimeInterval(seconds)}
                date=canonical
                estimated=info.estimated
            }
        }
        if path.contains("/C2 Link/KM003C/Library/"){
            origin="KM003C";estimated=true
            // The shared import date is metadata, never a measured start or finish.
            if captureBytes==nil{date=finish ?? date}
            finish=nil
        }
        if origin=="USB"{
            let hash=data.reduce(UInt64(14695981039346656037)){($0 ^ UInt64($1)) &* 1099511628211}
            meterSummary=prefs.string(forKey:String(format:"C2Meter-%016llx-",hash)+path)
        }
    }
}

// Decide against the snapshot that was confirmed. Only a verified, readable
// recording can request a remote deletion. Missing paths never create tombstones.
enum RecordingRemoval:Equatable {
    case local, synced, skip(String)
    static func decide(_ row:Recording,current:String?,listed:Bool,protected:Bool,
                       syncID:String?,savedRevision:String?) -> Self {
        guard listed else{return .skip("already removed")}
        guard !protected else{return .skip("active recording or comparison reference")}
        guard current==row.revision else{return .skip("file changed since selection")}
        if row.fileIssue != nil{return .local}
        guard let current else{return .skip("file no longer accessible")}
        guard let id=syncID else{return .local}
        guard UUID(uuidString:id) != nil, savedRevision==current else{return .skip("sync revision differs, sync and retry")}
        return .synced
    }
}

struct LocatedCSV:Sendable {
    let revision:String
    let meterPrefix:String
    let fingerprint:String
    static func verify(_ path:String,identity:String?,usb:Bool,time:Int64,remoteKey:String)throws -> Self {
        let url=URL(fileURLWithPath:path)
        let attrs=try url.resourceValues(forKeys:[.isRegularFileKey,.fileSizeKey])
        guard attrs.isRegularFile==true,let size=attrs.fileSize,size<=Wire.limit,
              let stamp=MeterMerge.stamp(path) else{throw SyncFailure("Choose a regular C2 CSV up to 16 MiB.")}
        let data=try Data(contentsOf:url)
        guard !data.starts(with:Wire.kmHeader) else{throw SyncFailure("Select the original CSV.")}
        if let identity {
            guard let id=UUID(uuidString:identity) else{throw SyncFailure("Invalid sync identity.")}
            let bytes=try Wire.encode(Session(id:id,usb:usb,time:time,csv:data))
            if remoteKey.isEmpty {
                guard usb else{throw SyncFailure("Cannot verify this recording. Restore it at its original path.")}
            }else{
                guard remoteKey.contains("-"+bytes.fingerprint+".") else{throw SyncFailure("This CSV differs from the synced recording.")}
            }
        }else{
            _=try Wire.validate(data,usb:usb)
        }
        guard MeterMerge.stamp(path)==stamp else{throw SyncFailure("CSV changed during verification.")}
        let hash=data.reduce(UInt64(14695981039346656037)){($0 ^ UInt64($1)) &* 1099511628211}
        return Self(revision:stamp,meterPrefix:String(format:"C2Meter-%016llx-",hash),fingerprint:data.fingerprint)
    }
}

extension Recording {
    // A metadata hit can offer verification, never establish sample identity.
    func slotCandidate(samples count:Int,period:Double,wh:Double,mah:Double)->Bool {
        guard count>0,samples==count,abs(seconds*1000-Double(count-1)*period)<0.5 else{return false}
        guard let meterSummary else{return true}
        return meterSummary.contains(String(format:"%.6f Wh",wh)) && meterSummary.contains(String(format:"%.3f mAh",mah))
    }
}
