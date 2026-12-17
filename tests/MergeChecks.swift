import Foundation

@main struct MergeChecks{
    static func main()throws{
        let fm=FileManager.default
        let dir=fm.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try fm.createDirectory(at:dir,withIntermediateDirectories:true)
        defer{try? fm.removeItem(at:dir)}
        func source(_ name:String,_ start:Int64,_ body:[String])throws->MergeSource{
            let url=dir.appendingPathComponent(name+".csv")
            let bytes=Data(([Wire.header]+body+[""]).joined(separator:"\r\n").utf8)
            try bytes.write(to:url)
            return MergeSource(id:url.path,revision:MeterMerge.stamp(url.path)!,name:name,samples:body.count,start:start,uncertain:false,identity:name)
        }
        func reject(_ input:[MergeSource])throws{
            do{_=try MeterMerge.prepare(input,compact:false);fatalError("Invalid input accepted")}catch is SyncFailure{}
        }
        let a=try source("A",0,["10,1,10,10,1,2,0","10,1,10,10,1.002778,2.000278,1000","10,1,10,10,1.005556,2.000556,2000"])
        var b=try source("B",3000,["10,2,20,5,0,0,0","10,2,20,5,0.005556,0.000556,1000"])
        let left=try Data(contentsOf:URL(fileURLWithPath:a.id))
        let r=try MeterMerge.prepare([b,a],compact:false)
        let other=try MeterMerge.prepare([a,b],compact:false)
        precondition(r.map.id != other.map.id && r.map.operation==other.map.operation && r.csv==other.csv)
        precondition(r.map.breaks==[3] && r.elapsed==4000 && r.map.rows==5)
        precondition(abs(r.wh-0.011112)<1e-12 && abs(r.mah-1.112)<1e-10)
        let wire=try Wire.encode(Session(id:r.map.id,usb:false,time:4000,csv:r.csv))
        let decoded=try Wire.decode(wire,id:r.map.id)
        precondition(decoded.csv==r.csv)
        let trim=try MeterMerge.prepare([a,b],compact:true)
        precondition(trim.elapsed==3000 && trim.wh==r.wh && trim.map.breaks==[3])
        precondition(String(decoding:trim.csv,as:UTF8.self).contains("20,5,0.005556,0.000556,2000"))
        b.start=3602000
        let idle=try MeterMerge.prepare([a,b],compact:false)
        precondition(idle.wh==r.wh && idle.elapsed==3603000)
        b.start=2000;try reject([a,b])
        b.start=1999;try reject([b,a]);try reject([a,a])
        let shared=try source("C",2000,["10,1,10,10,0,0,0","10,1,10,10,0.000694,0.000069,250"])
        let match=try MeterMerge.prepare([a,shared],compact:true)
        precondition(match.map.rows==4 && match.map.breaks.isEmpty && match.elapsed==2250)
        let threshold=try source("D",2001,["5,1,5,5,0,0,0","5,1,5,5,0.0020833333,0.00041667,1500","5,1,5,5,0.00416667,0.00083334,3001"])
        let edge=try MeterMerge.prepare([threshold,a],compact:true)
        precondition(edge.map.breaks==[3,5] && edge.elapsed==5001 && abs(edge.wh-0.0076393333)<1e-12)
        let zero=try source("E",9000,["0,0,0,0,0,0,0"])
        let z=try MeterMerge.prepare([zero,a],compact:true)
        precondition(z.wh==0.005556 && z.elapsed==2000)
        let bad=try source("F",3000,["5,1,5,5,1,0,0","5,1,5,5,0,0,500"])
        try reject([a,bad])
        let single=try source("G",2000,["10,1,10,10,0,0,0"])
        try reject([a,single])
        let nestedDir=dir.appendingPathComponent(trim.map.id.uuidString)
        try fm.createDirectory(at:nestedDir,withIntermediateDirectories:true)
        let url=nestedDir.appendingPathComponent("Merged.csv")
        try trim.csv.write(to:url)
        try JSONEncoder().encode(trim.map).write(to:nestedDir.appendingPathComponent("map.json"))
        let nested=MergeSource(id:url.path,revision:MeterMerge.stamp(url.path)!,name:"Merged",samples:5,start:0,uncertain:false,wallSpan:4000,identity:"nested")
        let again=try MeterMerge.prepare([nested,zero],compact:false)
        precondition(again.map.breaks==[3,5] && again.elapsed==8000 && again.wh==r.wh)
        let many=(0..<18000).map{"5,1,5,5,\(Double($0)*5/3600),\(Double($0)/3600),\($0*1000)"}
        let longA=try source("longA",0,many)
        let longB=try source("longB",18000000,many)
        let long=try MeterMerge.prepare([longB,longA],compact:false)
        precondition(long.map.rows==36000 && long.elapsed==35999000 && long.map.breaks==[18000])
        precondition(abs(long.wh-35998.0*5/3600)<1e-9)
        let huge=MergeSource(id:longA.id,revision:longA.revision,name:"large",samples:100000,start:0,uncertain:false,identity:"large")
        try reject([huge,longB])
        var uncertain=longB;uncertain.uncertain=true
        try reject([longA,uncertain])
        let original=try Data(contentsOf:URL(fileURLWithPath:a.id))
        precondition(original==left)
        try Data("changed".utf8).write(to:URL(fileURLWithPath:a.id))
        do{try MeterMerge.verify([a,zero],z.map);fatalError("Stale input")}catch is SyncFailure{}
        print("Independent recording merge, stored counters, 1500 ms boundary, shared endpoints, nested gaps, stale inputs and C2LINK1 passed")
    }
}
