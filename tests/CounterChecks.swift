import Foundation

@main struct CounterChecks {
    static func main() throws {
        let csv="header\r\n5,1,5,5,21.493610,4.309956,0\r\n5,1,5,5,0.018773,0.014988,1000\r\n"
        precondition(CounterNotice.read(csv,[],[])==nil)
        precondition(CounterNotice.read(csv,[1],[]) == CounterNotice(level:.review,sample:1))
        let normal=csv.replacingOccurrences(of:"21.493610",with:"7.5")
        precondition(CounterNotice.read(normal,[1],[])?.level == .tracked)
        precondition(CounterNotice.read(normal,[],[1])?.level == .review)
        precondition(CounterNotice.read(normal,[2],[])?.level == .missing)
        if let path=CommandLine.arguments.dropFirst().first {
            let raw=try String(contentsOfFile:path,encoding:.utf8)
            precondition(CounterNotice.read(raw,[5337],[]) == CounterNotice(level:.review,sample:5337))
            print("A16.d review at sample 5338")
        }
        var packet=Data("C2KM1\n".utf8)+Data(repeating:0,count:48)
        packet[23]=1
        packet[24]=2
        for value:Int32 in [12119722,1581593,239004,2896411,5166060,84981,239028,-1398432]{
            withUnsafeBytes(of:value.littleEndian){packet.append(contentsOf:$0)}
        }
        let d=KMCounterDiagnostics(packet,count:2)!
        precondition(d.rollover(1) && !d.rollover(0))
        precondition(d.counter(1,3) == -1.398432)
        let expected=(12.119722*1.581593+5.166060*0.084981)/7200
        precondition(abs(d.sampleWh-expected)<1e-12)
        packet.replaceSubrange(70..<74,with:packet[54..<58])
        precondition(!KMCounterDiagnostics(packet,count:2)!.rollover(1))
        precondition(KMCounterDiagnostics(packet,count:3)==nil)
        print("Counter notice checks passed")
    }
}
