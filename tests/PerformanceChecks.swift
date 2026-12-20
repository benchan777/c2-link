import Foundation

@main struct PerformanceChecks {
    static func main()throws {
        let memo=MetadataMemo()
        let labels=Dictionary(uniqueKeysWithValues:(0..<5000).map{(String($0),"Session \($0)")})
        let data=try JSONEncoder().encode(labels)
        let start=Date()
        for i in 0..<5000{precondition(memo.read(data)[String(i)]==labels[String(i)])}
        print("5000 metadata lookups, 5000 labels:",Date().timeIntervalSince(start),"seconds")
        precondition(memo.read(Data("{}".utf8)).isEmpty)
        precondition(memo.read(data)["1"]=="Session 1")
        var audit=CleanAudit()
        precondition(!audit.fresh(0))
        audit.finish(0,at:1)
        precondition(audit.fresh(6) && !audit.fresh(31))
        audit.invalidate()
        precondition(!audit.fresh(7))
        audit.finish(1,at:8)
        precondition(!audit.fresh(9))
        var library=LibraryAudit()
        let paths=(0..<5000).map{String($0)}
        precondition(library.candidates(paths,active:[],previous:[],at:0).count==5000)
        precondition(library.candidates(paths,active:[],previous:[],at:4).isEmpty)
        precondition(library.candidates(paths+["new"],active:["1"],previous:["2"],at:8)==["1","2","new"])
        precondition(library.candidates(paths,active:[],previous:["1"],at:12)==["1"])
        precondition(library.candidates(paths,active:[],previous:[],at:32).count==5000)
        let url=FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer{try? FileManager.default.removeItem(at:url)}
        let cache=NoticeCache()
        var loads=0
        for i in 0..<2 {
            try Data([UInt8(i)]).write(to:url,options:.atomic)
            let expected:CounterNotice?=i==0 ? nil:CounterNotice(level:.review,sample:1)
            for _ in 0..<1000{
                let n=cache.read(url.path){loads+=1;return expected}
                precondition(n==expected)
            }
        }
        precondition(loads==2)
        print("2000 counter requests across 2 revisions:",loads,"loads")
    }
}
