import SwiftUI
import Charts

struct Recording:Identifiable,Sendable,Codable,Hashable {
    let id:String
    var watts:[Double]=[]
    var samples=0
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
                index+=1;samples=index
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
    @State private var expanded:String?
    @State private var selection=Set<String>()
    @State private var anchor:String?
    @State private var editing:String?
    func locked(_ id:String)->Bool{id==info(16)||id==info(17)}
    func select(_ id:String){
        guard !locked(id) else{return}
        let ids=ordered().map(\.id)
        if NSEvent.modifierFlags.contains(.shift),let anchor,let a=ids.firstIndex(of:anchor),let b=ids.firstIndex(of:id){
            selection.formUnion(ids[min(a,b)...max(a,b)].filter{!locked($0)})
        }else{
            if selection.contains(id){selection.remove(id)}else{selection.insert(id)}
            anchor=id
        }
    }
    private var actions:some View{
        HStack{
            if selection.isEmpty{
                Text("\(ordered().count) recordings").bold()
                Spacer()
                TextField("Search",text:$query).frame(width:132)
                Toggle("★",isOn:$favorites).toggleStyle(.button).help("Favorites")
                Picker("Sort",selection:$sort){
                    Text("Newest").tag(0);Text("Energy").tag(1);Text("Duration").tag(2);Text("Peak").tag(3)
                }.labelsHidden().frame(width:105)
                Button("USB slots"){c2action(1)}
                Button("Open CSV…"){c2action(20)}.buttonStyle(.borderedProminent)
            }else{
                Button("Clear selection",systemImage:"xmark"){selection=[];anchor=nil}.labelStyle(.iconOnly)
                Text("\(selection.count) selected").bold()
                Spacer()
                Button("Compare"){openWindow(value:ordered().filter{selection.contains($0.id)})}.disabled(selection.count<2)
                Button("Favorite"){
                    for id in selection{field($stars,id).wrappedValue="1"}
                    selection=[]
                }
            }
            Button("Select all"){selection=Set(ordered().map(\.id).filter{!locked($0)})}.buttonStyle(.plain).foregroundStyle(aqua)
        }.card(verticalPadding:10)
    }
    func summary(_ r:Recording,_ width:CGFloat,_ preview:CGFloat)->some View{
        HStack(spacing:8){
            VStack(alignment:.leading,spacing:4){
                Text(dictionary(labels)[r.id].flatMap{$0.isEmpty ? nil:$0} ?? r.name).font(.headline).lineLimit(1)
                Text(r.date.formatted()).foregroundStyle(TileInk.secondary).lineLimit(1)
                Text(String(clockText(r.seconds*1000).prefix(8))+" · "+num(r.peak,2)+" W peak").font(.caption).foregroundStyle(aqua)
            }.frame(minWidth:width,maxWidth:.infinity,alignment:.leading)
            Text(String(r.samples)+" samples").readingColumn(112)
            Comparison(rows:[r]).chartXAxis(.hidden).chartYAxis(.hidden).chartLegend(.hidden).chartForegroundStyleScale(range:[aqua]).frame(width:preview,height:36)
            Text(num(r.energy,6)+" Wh").readingColumn(104).foregroundStyle(Ink.energy)
        }.contentShape(Rectangle())
        .onTapGesture(count:2){c2open(r.id)}
        .onTapGesture{
            if !selection.isEmpty || !NSEvent.modifierFlags.intersection([.shift,.command]).isEmpty{select(r.id)}
            else{expanded=expanded==r.id ? nil:r.id}
        }
    }
    func row(_ r:Recording)->some View{
        let open=expanded==r.id
        let selected=selection.contains(r.id)
        let star=field($stars,r.id)
        return VStack(spacing:10){
            HStack(spacing:8){
                if locked(r.id){Image(systemName:"lock.fill").frame(width:20).help("Active recording")}
                else{Toggle("Select "+r.name,isOn:Binding(get:{selected},set:{_ in select(r.id)})).labelsHidden().toggleStyle(.checkbox).frame(width:20)}
                Button(open ? "Collapse":"Expand",systemImage:open ? "chevron.down":"chevron.right"){expanded=open ? nil:r.id}.labelStyle(.iconOnly).buttonStyle(.plain)
                ViewThatFits(in:.horizontal){summary(r,160,120);summary(r,120,64)}
                Button("Rename",systemImage:"pencil"){editing=editing==r.id ? nil:r.id}.labelStyle(.iconOnly)
                Button(star.wrappedValue=="1" ? "★":"☆"){star.wrappedValue=star.wrappedValue=="1" ? "":"1"}
                Button("Open"){c2open(r.id)}
                Menu("More"){
                    Button("Compare"){reference=r}
                    Button("Open power preview in new window"){
                        var items=[r]
                        if let other=reference,other.id != r.id{items.append(other)}
                        openWindow(value:items)
                    }
                    Button("Show CSV in Finder"){NSWorkspace.shared.activateFileViewerSelecting([URL(fileURLWithPath:r.id)])}
                }.frame(width:68)
            }
            if editing==r.id{TextField(r.name,text:field($labels,r.id)).onSubmit{editing=nil}}
            if open{
                Comparison(rows:[r]).chartLegend(.hidden).chartForegroundStyleScale(range:[aqua]).frame(height:190)
                TextField("Add notes",text:field($notes,r.id))
            }
        }.card(tint:open ? aqua:.clear,verticalPadding:10)
        .overlay(RoundedRectangle(cornerRadius:20).strokeBorder(aqua.opacity(selected ? 1:open ? 0.55:0),lineWidth:selected ? 2:1.5))
        .padding(.bottom,open ? 12:0)
    }
    var body:some View{
        VStack(spacing:8){
            actions
            if let ref=reference{Button("Clear comparison · "+ref.name){reference=nil}}
            ScrollView{
                LazyVStack(spacing:8){ForEach(ordered()){r in row(r)}}
            }.overlay{if rows.isEmpty{ContentUnavailableView("Open or export a CSV",systemImage:"chart.xyaxis.line",description:Text("Your recent recordings appear here."))}}
        }.padding(.horizontal,12).padding(.top,10).padding(.bottom,20).task{
            let paths=UserDefaults.standard.stringArray(forKey:"C2RecentCSV") ?? []
            for path in paths{
                if Task.isCancelled{return}
                let result=await Task.detached(priority:.utility){Recording(path)}.value
                rows.append(result)
            }
        }
    }
}
