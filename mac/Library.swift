import SwiftUI
import Charts

struct Recording:Identifiable,Sendable,Codable,Hashable {
    let id:String
    var watts:[Double]=[]
    var energy=0.0,seconds=0.0,peak=0.0
    var date=Date.distantPast
    var name:String {
        let base=URL(fileURLWithPath:id).deletingPathExtension().lastPathComponent
        if base.hasPrefix("USB Slot "),base.contains(" • "){return "Meter slot "+String(base.dropFirst(9).prefix(1))+" · USB"}
        if base.hasPrefix("Session "),base.count==31{return "Session · "+date.formatted()}
        return base
    }
    init(_ path:String){
        id=path
        let url=URL(fileURLWithPath:path)
        date=(try? url.resourceValues(forKeys:[.contentModificationDateKey]).contentModificationDate) ?? .distantPast
        guard let data=try? Data(contentsOf:url,options:.mappedIfSafe) else{return}
        var stride=1
        var index=0
        data.withUnsafeBytes { (raw:UnsafeRawBufferPointer) in
            let bytes=raw.bindMemory(to:UInt8.self)
            var start=0
            for i in bytes.indices where bytes[i]==10 {
                defer{start=i+1}
                if Task.isCancelled{return}
                if i-start>512 || i<=start{continue}
                let c=String(decoding:bytes[start..<i],as:UTF8.self).trimmingCharacters(in:.whitespacesAndNewlines).split(separator:",",omittingEmptySubsequences:false)
                guard c.count==7,let w=Double(c[2]),let t=Double(c[6]),w.isFinite,t.isFinite else{continue}
                peak=max(peak,w);seconds=t/1000;energy=Double(c[4]) ?? 0
                if index%stride==0{watts.append(w)}
                if watts.count>=1024 {watts=watts.enumerated().compactMap{$0.offset%2==0 ? $0.element:nil};stride*=2}
                index+=1
            }
        }
    }
}
struct Comparison:View {
    let rows:[Recording]
    var body:some View {
        Chart {
            ForEach(rows){r in
                ForEach(r.watts.indices,id:\.self){i in
                    LineMark(x:.value("Progress (%)",Double(i)*100/Double(max(1,r.watts.count-1))),y:.value("W",r.watts[i]),series:.value("File",r.id))
                        .foregroundStyle(by:.value("Recording",rows.count==1 ? r.name : r.name+" · "+r.date.formatted(date:.numeric,time:.standard)))
                }
            }
        }.chartYScale(domain:.automatic(includesZero:true))
    }
}
struct Library:View {
    @State var rows:[Recording]=[]
    @State var query=""
    @State var favorites=false
    @State var sort=0
    @State var reference:Recording?
    @Environment(\.openWindow) private var openWindow
    @AppStorage("favorites") var stars=Data()
    @AppStorage("notes") var notes=Data()
    @AppStorage("labels") var labels=Data()
    func dictionary(_ data:Data)->[String:String]{(try? JSONDecoder().decode([String:String].self,from:data)) ?? [:]}
    func field(_ binding:Binding<Data>,_ id:String)->Binding<String>{
        Binding(get:{dictionary(binding.wrappedValue)[id] ?? ""},set:{v in
            var m=dictionary(binding.wrappedValue);m[id]=v
            binding.wrappedValue=(try? JSONEncoder().encode(m)) ?? Data()
        })
    }
    func ordered()->[Recording]{
        rows.filter{r in (!favorites || dictionary(stars)[r.id]=="1") && (query.isEmpty || [r.name,dictionary(labels)[r.id] ?? "",dictionary(notes)[r.id] ?? ""].joined().localizedCaseInsensitiveContains(query))}
        .sorted{a,b in switch sort{case 1:return a.energy>b.energy;case 2:return a.seconds>b.seconds;case 3:return a.peak>b.peak;default:return a.date>b.date}}
    }
    var body:some View {
        VStack(alignment:.leading){
            HStack{
                Text("Recordings").font(.title.bold())
                Spacer()
                Toggle("Favorites",isOn:$favorites).toggleStyle(.button)
                Picker("Sort",selection:$sort){
                    Text("Newest").tag(0);Text("Energy").tag(1);Text("Duration").tag(2);Text("Peak").tag(3)
                }.frame(width:170)
                TextField("Search recordings",text:$query).frame(width:185)
                Button("Open CSV"){c2action(20)}.buttonStyle(.glassProminent)
            }.padding()
            if let ref=reference {Button("Clear comparison • "+ref.name){reference=nil}.padding(.leading)}
            List(ordered()){r in
                let star=field($stars,r.id)
                HStack{
                    Button(star.wrappedValue=="1" ? "★":"☆"){star.wrappedValue=star.wrappedValue=="1" ? "":"1"}.buttonStyle(.borderless)
                    VStack(alignment:.leading){
                        TextField(r.name,text:field($labels,r.id)).font(.headline)
                        Text(r.date.formatted()).foregroundStyle(.secondary)
                        Text(num(r.energy,6)+" Wh   ·   "+String(clockText(r.seconds*1000).prefix(8))+"   ·   "+num(r.peak,2)+" W peak").monospacedDigit().font(.headline)
                        TextField("Add notes",text:field($notes,r.id))
                    }.textFieldStyle(.plain)
                    Comparison(rows:[r]).chartXAxis(.hidden).chartYAxis(.hidden).chartLegend(.hidden).frame(width:180,height:74).padding(10).background(surface,in:RoundedRectangle(cornerRadius:12)).chartForegroundStyleScale(range: [inks[2]])
                    Button("Open graph"){c2open(r.id)}.buttonStyle(.glass)
                    Menu("More"){
                        Button("Compare"){reference=r}
                        Button("Open power preview in new window"){
                            var items=[r]
                            if let other=reference,other.id != r.id{items.append(other)}
                            openWindow(value:items)
                        }
                        Button("Show in Finder"){NSWorkspace.shared.activateFileViewerSelecting([URL(fileURLWithPath:r.id)])}
                    }.frame(width:85)
                }.padding(12).background(.quaternary,in:RoundedRectangle(cornerRadius:16)).listRowSeparator(.hidden)
            }.overlay{if rows.isEmpty {ContentUnavailableView("Open or export a CSV",systemImage:"chart.xyaxis.line",description:Text("Your recent recordings appear here."))}}
        }.task{
            let paths=UserDefaults.standard.stringArray(forKey:"C2RecentCSV") ?? []
            for path in paths{
                if Task.isCancelled{return}
                let result=await Task.detached(priority:.utility){Recording(path)}.value
                rows.append(result)
            }
        }
    }
}
