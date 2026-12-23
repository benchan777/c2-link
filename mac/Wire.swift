import Foundation

#if os(macOS)
  import CommonCrypto
#else
  @_silgen_name("SHA256") private func hash256(
    _ ptr: UnsafeRawPointer?, _ count: Int, _ result: UnsafeMutablePointer<UInt8>
  ) -> UnsafeMutablePointer<UInt8>?
#endif

struct SyncFailure: LocalizedError {
  let message: String
  var errorDescription: String? { message }
  init(_ text: String) { message = text }
}
func checkedSync(
  _ ok: Bool, _ message: String = "Recording verification failed. Check the files on the NAS."
) throws {
  if !ok { throw SyncFailure(message) }
}
extension Data {
  var fingerprint: String {
    var result = [UInt8](repeating: 0, count: 32)
    withUnsafeBytes { (raw: UnsafeRawBufferPointer) in
      #if os(macOS)
        _ = CC_SHA256(raw.baseAddress, CC_LONG(count), &result)
      #else
        _ = hash256(raw.baseAddress, count, &result)
      #endif
    }
    return result.map { String(format: "%02x", $0) }.joined()
  }
}

struct SessionHeader:Codable { let id:UUID; let revision:String }
struct Session { let id:UUID; let usb:Bool; let time:Int64; let csv:Data
    var km:Bool {csv.starts(with:Wire.kmHeader)}
}
enum Wire {
    // Generation zero is the legacy content UUID. Four hex digits encode the
    // restore generation so a peer can verify the other 112 bits in one hash.
    static func restored(_ base:UUID,_ generation:Int)throws->UUID {
        try checkedSync((1...65535).contains(generation),"Too many restores of this recording.")
        let seed="C2Restore1 "+base.uuidString.lowercased()+" "+String(generation)
        let hex=Array(String(format:"%04x",generation)+Data(seed.utf8).fingerprint.prefix(28))
        return UUID(uuidString:[0..<8,8..<12,12..<16,16..<20,20..<32].map{String(hex[$0])}.joined(separator:"-"))!
    }
    static func matches(_ base:UUID,_ id:UUID)->Bool {
        if base==id{return true}
        guard let n=Int(id.uuidString.prefix(4),radix:16) else{return false}
        return (try? restored(base,n))==id
    }
    static let kmHeader=Data("C2KM1\n".utf8)
    static func kmID(_ body:Data)throws -> UUID {
        try checkedSync(body.starts(with:kmHeader) && body.count>=70)
        let n=Int(body[24])+256*Int(body[25])
        try checkedSync(n>0 && body.count==54+n*16,"Incomplete KM003C recording.")
        let h=Array(body.fingerprint)
        return UUID(uuidString:[0..<8,8..<12,12..<16,16..<20,20..<32].map{String(h[$0])}.joined(separator:"-"))!
    }
    static let limit=16*1024*1024
    static let header="Voltage(V),Current(A),Power(W),Resistance(R),Energy(Wh),Capacity(Ah),Time(ms)"
    // Identity uses measured channels and timestamps, never rounded derived totals.
    static func validate(_ csv:Data,usb:Bool)throws -> UUID? {
        try checkedSync(csv.count <= limit)
        var key=Data("C2USB1\n".utf8)
        var last:Int64 = -1
        var start=0, first=true
        func row(_ end:Int)throws {
            try checkedSync(end-start<512)
            let line=String(decoding:csv[start..<end],as:UTF8.self).trimmingCharacters(in:CharacterSet(charactersIn:"\r\u{feff}"))
            if first { first=false;try checkedSync(line==header);return }
            let parts=line.split(separator:",",omittingEmptySubsequences:false)
            guard parts.count==7,let t=Int64(parts[6]),t>=0,t>=last,
                  parts.prefix(6).allSatisfy({Double($0)?.isFinite==true}) else { throw SyncFailure("Invalid C2 CSV row.") }
            last=t
            if usb {
                for field in parts.prefix(2) {
                    guard let value=Double(field),abs(value)<1000 else {throw SyncFailure("Invalid USB sample.")}
                    key.append(contentsOf:"\(Int64((value*1000000000).rounded())),".utf8)
                }
                key.append(contentsOf:"\(t)\n".utf8)
            }
        }
        for i in csv.indices where csv[i]==10 {try row(i);start=i+1}
        if start<csv.count {try row(csv.count)}
        try checkedSync(last>=0,"No samples in recording.")
        guard usb else{return nil}
        let hex=Array(key.fingerprint)
        return UUID(uuidString:[0..<8,8..<12,12..<16,16..<20,20..<32].map{String(hex[$0])}.joined(separator:"-"))
    }
    static func encode(_ s:Session)throws -> Data {
        try packet(s).bytes
    }
    // The validated identity also determines the extension. Avoid a second CSV scan.
    static func packet(_ s:Session)throws -> (bytes:Data,suffix:String) {
        if s.km {
            let base=try kmID(s.csv)
            try checkedSync(matches(base,s.id))
            return (s.csv,base==s.id ? ".km":".rkm")
        }
        let id=try validate(s.csv,usb:s.usb)
        try checkedSync(!s.usb || id.map{matches($0,s.id)}==true)
        let data=Data("C2LINK1 \(s.usb ? "usb" : "capture") \(s.usb ? 0:s.time)\n".utf8)+s.csv
        try checkedSync(data.count<=limit,"Recording exceeds the 16 MiB sync limit.")
        return (data,s.usb && id != s.id ? ".rusb":".bin")
    }
    static func decode(_ bytes:Data,id:UUID,name:String?=nil)throws -> Session {
        let s:Session
        if bytes.starts(with:kmHeader){
            s=Session(id:id,usb:false,time:0,csv:bytes)
        }else{
            guard let n=bytes.firstIndex(of:10),n<64,bytes.count<=limit else{throw SyncFailure("Invalid C2 Link recording.")}
            let fields=String(decoding:bytes[..<n],as:UTF8.self).split(separator:" ")
            guard fields.count==3,fields[0]=="C2LINK1",["usb","capture"].contains(String(fields[1])),let time=Int64(fields[2]),time>=0 else {throw SyncFailure("Unknown recording format.")}
            s=Session(id:id,usb:fields[1]=="usb",time:time,csv:Data(bytes.dropFirst(n+1)))
        }
        let encoded=try packet(s)
        try checkedSync(encoded.bytes==bytes)
        if let name{try checkedSync(name.hasSuffix(encoded.suffix))}
        return s
    }
    static func equivalent(_ a:Data,_ b:Data,_ id:UUID)throws -> Bool {
        let x=try decode(a,id:id),y=try decode(b,id:id)
        return x.usb && y.usb
    }
}

// Stored separately so older clients can continue verifying C2LINK1 and USB identities.
struct CaptureOrigin:Equatable,Sendable {
    let start:Int64
    let kind:String
    let estimated:Bool
    var bytes:Data {Data("C2Origin1 \(start) \(kind) \(estimated ? 1 : 0)".utf8)}
    static func decode(_ data:Data)throws->Self{
        try checkedSync(data.count<=48)
        let fields=String(decoding:data,as:UTF8.self).components(separatedBy:" ")
        guard fields.count==4,let start=Int64(fields[1]),(1...253402300799999).contains(start),
              ["USB","BLE","CSV","Merged","KM003C"].contains(fields[2]) else{throw SyncFailure("Invalid recording origin.")}
        let info=Self(start:start,kind:fields[2],estimated:fields[3]=="1")
        try checkedSync(info.bytes==data)
        return info
    }
}
