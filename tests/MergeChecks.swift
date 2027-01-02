import Foundation

@main struct MergeChecks{
    static func main()throws{
        func height(_ h:Double,details:Bool=false,sampling:Bool=false,electrical:Bool=false,expanded:Bool=false)->Double{
            MonitorLayout.plotHeight(h,expanded:expanded,empty:false,multiple:false,details:details,
                diagnostics:details,summary:true,sampling:sampling,electrical:electrical)
        }
        precondition(height(650)==160 && height(1060)==450 && height(1500)==500)
        precondition(height(1060,details:true)==318 && height(1060,sampling:true)==368)
        precondition(height(1060,sampling:true,electrical:true)==235 && height(1060,expanded:true)==905)
        let viewport=PreviewWindow(full:10...110)
        precondition(viewport.zoom(viewport.full,factor:0.5,anchor:0.25)==22.5...72.5)
        precondition(viewport.window(start:-1,width:20)==10...30)
        precondition(viewport.window(start:108,width:20)==90...110)
        precondition(viewport.window(start:33,width:200)==viewport.full)
        precondition(viewport.activity([10,11,30,80],[0,-2,1,0],threshold:0.1)==10...31)
        precondition(viewport.activity([10,11],[0.1,-0.1],threshold:0.1)==nil)
        precondition(viewport.activity([40],[1],threshold:0.1)==39...41)
        precondition(viewport.zoom(10...12,factor:0.1,anchor:1)==10...12)
        var comparison=Recording("/tmp/C2 Link/preview-test.csv")
        comparison.ticks=[2,3,6,7]
        comparison.segments=[0,0,1,1]
        precondition(comparison.previewSample(at:1)==nil && comparison.previewSample(at:8)==nil)
        precondition(comparison.previewSample(at:2.8)==1 && comparison.previewSample(at:4)==nil)
        precondition(comparison.previewSample(at:6)==2 && comparison.previewSample(at:7)==3)
        precondition(comparison.previewCursor(fraction:0.2,domain:2...7)==1)
        precondition(comparison.previewCursor(fraction:0.5,domain:2...7)==nil)
        precondition(comparison.previewCursor(fraction:1,domain:6...7)==3)
        precondition(comparison.previewCursor(fraction:0,domain:6.2...7)==nil)
        precondition(comparison.previewCursor(fraction:-0.1,domain:2...7)==nil)
        let names:[(Double,Double,String)]=[
            (0,0,"Idle session"),
            (0,0.001,"0.00 W charging session"),
            (2,3.5,"3.50 W charging session"),
            (1,1.005,"1.01 W charging session"),
            (0,9.999,"10.00 W charging session"),
            (0,10,"10 W charging session"),
            (0,26.5,"27 W charging session"),
            (-12.2,0,"12 W session"),
            (-12.2,3,"12 W charging session")
        ]
        for (low,high,expected) in names {
            precondition(Recording.sessionTitle(low:low,high:high)==expected)
            let title=Recording.defaultTitle("A01.d",origin:"KM003C",low:low,high:high)
            precondition(title=="KM003C · "+expected)
            precondition(Recording.cardTitle(nil,generated:title,origin:"KM003C")==expected)
            precondition(Recording.cardTitle("KM003C · Custom",generated:title,origin:"KM003C")=="KM003C · Custom")
            precondition(Recording.cardTitle(nil,generated:title,origin:"C2 Pro")==title)
            precondition(Recording.resolve("  Desk  ",fallback:title)=="Desk")
            precondition(Recording.resolve(" ",fallback:title)==title)
        }
        precondition(Recording.sessionTitle(low:.nan,high:.nan)=="C2 Pro session")
        precondition(Recording.sessionTitle(low:.nan,high:.nan,km:true)=="Recording")
        let fixed=PowerContract(fields:["PD3.0","105W","SRC:7","POS:4","FIX: 15.0V","3.00A"])
        precondition(fixed.limit==45 && fixed.reported=="105 W" && fixed.profile=="Profile 4")
        precondition(fixed.summary=="USB PD 3.0 · Fixed 15.0 V · 3.00 A")
        for voltage in ["PPS: 15V","FIX: -5V","FIX: NaNV","FIX: 9V?","—"]{
            precondition(PowerContract(fields:["","","","",voltage,"3A"]).limit==nil)
        }
        precondition(PowerContract(fields:Array(repeating:"—",count:6)).summary.isEmpty)
        var imported=Recording("/tmp/C2 Link/Synced/a.csv")
        imported.samples=1;imported.peak=57
        precondition(imported.name=="57 W charging session")
        imported.origin="USB"
        precondition(imported.name=="C2 Pro storage · USB")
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
        precondition(MergeRequest([])==nil && MergeRequest([a])==nil && MergeRequest([a,a])==nil)
        let trace=try source("Preview",0,(0..<2000).map{ i in
            let time=i*1000+(i>=1000 ? 3000:0)
            return "10,1,\(i==52 ? 100:0),10,1,2,\(time)"
        })
        let preview=Recording(trace.id)
        precondition(preview.samples==2000 && preview.watts.count<preview.samples)
        precondition(preview.averageWatts==0.05 && preview.peak==100)
        precondition(preview.electrical?.map { $0.count } == [2000,2000,2000])
        precondition(preview.electrical?.map { $0.mean } == [10,1,0.05])
        precondition(preview.electrical?[2].low==0 && preview.electrical?[2].high==100)
        precondition(preview.charge==2000 && preview.energy==1)
        precondition(Set(preview.segments).count==2)
        precondition(preview.previewDomain(seconds:0)==0...2002)
        precondition(preview.previewDomain(seconds:60)==1942...2002)
        precondition(Recording(a.id).previewDomain(seconds:900)==0...2)
        let singlePreview=try source("Single",0,["10,1,10,10,0,0,3000"])
        precondition(Recording(singlePreview.id).previewDomain(seconds:0)==3...4)
        print("Full-sample average, preview bounds, retained charge and segment breaks passed")
        let first=MergeRequest([b,a])!
        let reopened=MergeRequest([a,b])!
        precondition(first.sources.map(\.id)==[a.id,b.id] && reopened.id != first.id)
        let sessions=dir.appendingPathComponent("C2 Link/Sessions")
        try fm.createDirectory(at:sessions,withIntermediateDirectories:true)
        let live=sessions.appendingPathComponent("Session 2026-12-17 16.06.44.000.csv")
        try fm.copyItem(atPath:a.id,toPath:live.path)
        let active=Recording(live.path)
        try fm.setAttributes([.modificationDate:Date().addingTimeInterval(120)],ofItemAtPath:live.path)
        let updated=Recording(live.path)
        precondition(!updated.estimated && active.date==updated.date && active.finish != updated.finish)
        precondition(active.name=="10 W charging session" && active.source.start==updated.source.start)
        precondition(Recording(a.id).estimated)
        do {
            let prefs=UserDefaults.standard
            let key="c2sync.file."+Data(a.id.utf8).fingerprint
            let id=UUID().uuidString.lowercased()
            defer{for k in [key,key+".stamp","c2sync.origin."+id]{prefs.removeObject(forKey:k)}}
            prefs.set(id,forKey:key)
            prefs.set(a.revision,forKey:key+".stamp")
            prefs.set(Data("C2Origin1 1797550000123 BLE 0".utf8),forKey:"c2sync.origin."+id)
            let synced=Recording(a.id)
            precondition(synced.origin=="BLE" && !synced.estimated && synced.source.start==1797550000123)
            prefs.set("changed",forKey:key+".stamp")
            precondition(Recording(a.id).captureBytes==nil)
        }
        let signal=LiveScale.auto.bounds(-84,-76,channel:5)
        let fitted=LiveScale.detail.bounds(-84,-76,channel:5)
        precondition(signal.low == -100 && signal.high == -20)
        precondition(fitted.low <= -84 && fitted.high >= -76 && fitted.high-fitted.low<40)
        let idleAxis=LiveScale.auto.bounds(0,0,channel:2)
        precondition(idleAxis.low==0 && idleAxis.high>0 && idleAxis.step>0)
        let detail=LiveScale.detail.bounds(57.01,57.09,channel:2)
        let auto=LiveScale.auto.bounds(57.01,57.09,channel:2)
        precondition(auto.low>0 && detail.high-detail.low<auto.high-auto.low)
        for mode in LiveScale.allCases{
            for (lo,hi) in [(-3.0,-2.99),(-5.0,5.0),(0.0,0.0),(57.01,57.09)]{
                let axis=mode.bounds(lo,hi,channel:2)
                precondition(axis.low<=lo && axis.high>=hi && axis.step>0)
                if mode == .zero{precondition(axis.low<=0 && axis.high>=0)}
            }
        }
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
