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
        print("Counter notice checks passed")
    }
}
