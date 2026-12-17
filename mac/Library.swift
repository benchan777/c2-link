import SwiftUI
import Charts
import UniformTypeIdentifiers

struct Recording:Identifiable,Sendable,Codable,Hashable {
    let id:String
    var watts:[Double]=[]
    var samples=0
    var charge=0.0
    var ticks:[Double]=[]
    var voltage:[Double]=[],current:[Double]=[]
    var energy=0.0,seconds=0.0,peak=0.0
    var date=Date.distantPast
    var name:String {
        let base=URL(fileURLWithPath:id).deletingPathExtension().lastPathComponent
        if base.hasPrefix("USB Slot "),base.contains(" • "){return "Meter slot "+String(base.dropFirst(9).prefix(1))+" · USB"}
        if base.hasPrefix("Automatic "){return "Automatic · C2 Pro"}
        if base.hasPrefix("Session "),base.count==31{return "C2 Pro session"}
        if id.contains("/C2 Link/Synced/"){return "Synced recording"}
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
                charge=(Double(c[5]) ?? 0)*1000
                if index%stride==0{
                    ticks.append(seconds);watts.append(w)
                    voltage.append(Double(c[0]) ?? 0);current.append(Double(c[1]) ?? 0)
                }
                if watts.count>=1024 {
                    ticks=ticks.enumerated().compactMap{$0.offset%2==0 ? $0.element:nil}
                    current=current.enumerated().compactMap{$0.offset%2==0 ? $0.element:nil}
                    voltage=voltage.enumerated().compactMap{$0.offset%2==0 ? $0.element:nil}
                    watts=watts.enumerated().compactMap{$0.offset%2==0 ? $0.element:nil};stride*=2}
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
struct SessionPreview:View {
    let r:Recording
    @State private var range=0
    @State private var channel=2
    var values:[Double]{channel==0 ? r.voltage : channel==1 ? r.current:r.watts}
    var start:Double{range==0 ? 0:max(0,r.seconds-Double(range))}
    var body:some View{
        VStack(alignment:.leading,spacing:12){
            Text("Session summary").font(.headline)
            HStack{
                metric("Energy",num(r.energy,6)+" Wh",Ink.energy)
                metric("Charge",num(r.charge,3)+" mAh",Ink.current)
                metric("Peak power",num(r.peak,3)+" W",aqua)
                metric("Elapsed",clockText(r.seconds*1000),.primary)
            }.card(verticalPadding:12)
            DisclosureGroup("Sampling"){
                HStack{Text(r.samples.formatted()+" samples");Spacer()
                    if r.seconds>0{Text(num(Double(max(0,r.samples-1))/r.seconds,2)+" SPS average")}
                }.padding(.top,6)
            }
            VStack{
                HStack{
                    Picker("Trace",selection:$channel){
                        Text("Power (W)").tag(2);Text("Voltage (V)").tag(0);Text("Current (A)").tag(1)
                    }.labelsHidden().frame(width:144)
                    Spacer()
                    Picker("Preview range",selection:$range){
                        Text("1 min").tag(60);Text("5 min").tag(300);Text("15 min").tag(900);Text("All").tag(0)
                    }.labelsHidden().pickerStyle(.segmented).frame(width:264)
                }
                let points=values
                Chart{
                    ForEach(r.ticks.indices.filter{r.ticks[$0]>=start},id:\.self){i in
                        AreaMark(x:.value("Elapsed",r.ticks[i]),y:.value("Reading",points[i])).foregroundStyle(inks[channel].opacity(0.09))
                        LineMark(x:.value("Elapsed",r.ticks[i]),y:.value("Reading",points[i])).foregroundStyle(inks[channel]).lineStyle(StrokeStyle(lineWidth:1.3))
                    }
                }.chartXAxis{
                    AxisMarks(values:.automatic(desiredCount:5)){axis in
                        AxisValueLabel{if let t=axis.as(Double.self){Text(String(clockText(t*1000).prefix(8)))}}
                    }
                }.chartYScale(domain:.automatic(includesZero:true)).frame(height:175)
            }.card(verticalPadding:12)
        }
    }
    func metric(_ label:String,_ value:String,_ color:Color)->some View{
        VStack(alignment:.leading,spacing:4){
            Text(label).foregroundStyle(TileInk.secondary)
            Text(value).foregroundStyle(color).bold().monospacedDigit()
        }.frame(maxWidth:.infinity,alignment:.leading)
    }
}
struct Library:View {
    @ObservedObject var nas=Synology.shared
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
    func locked(_ id:String)->Bool{id==info(16)||id==info(17)||id==info(18)}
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
                Text(ordered().count==1 ? "1 recording":"\(ordered().count) recordings").bold()
                Spacer()
                if nas.target != nil {Button(nas.busy ? "Syncing…" : "Sync now"){nas.run()}.disabled(nas.busy).help(nas.status)}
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
    @State private var removal:Recording?
    func duration(_ t:Double)->String{
        let s=Int(max(0,t))
        return (s>=3600 ? "\(s/3600)h":"")+(s>=60 ? "\(s/60%60)m":"")+"\(s%60)s"
    }
    func copyCSV(_ r:Recording){
        let panel=NSSavePanel()
        let source=URL(fileURLWithPath:r.id)
        panel.nameFieldStringValue=source.lastPathComponent
        panel.allowedContentTypes=[.commaSeparatedText]
        guard panel.runModal() == .OK,let url=panel.url,url.standardizedFileURL != source.standardizedFileURL,!locked(url.path) else{return}
        do{try Data(contentsOf:source).write(to:url,options:.atomic)}
        catch{NSApp.presentError(error)}
    }
    func summary(_ r:Recording,_ width:CGFloat,_ preview:CGFloat)->some View{
        HStack(spacing:12){
            VStack(alignment:.leading,spacing:6){
                HStack(spacing:7){
                    if nas.target != nil && !locked(r.id) {
                        let sent=nas.synced(r.id)
                        Image(systemName:sent ? "checkmark.icloud":"icloud.and.arrow.up").foregroundStyle(TileInk.secondary)
                            .accessibilityLabel(sent ? "Synced":"Pending sync").help(sent ? "Synced":"Pending sync")
                    }
                    Text(dictionary(labels)[r.id].flatMap{$0.isEmpty ? nil:$0} ?? r.name).font(.headline).lineLimit(1)
                    Button("Rename",systemImage:"pencil"){editing=editing==r.id ? nil:r.id}.labelStyle(.iconOnly).buttonStyle(.plain).foregroundStyle(TileInk.secondary)
                    if locked(r.id){
                        Spacer()
                        Text(r.id==info(16)||r.id==info(18) && flag(15) ? "● Recording":"● Session").foregroundStyle(Ink.efficiency).font(.caption)
                    }
                    if field($stars,r.id).wrappedValue=="1"{Image(systemName:"star.fill").foregroundStyle(aqua)}
                }
                Text(r.date.formatted(date:.abbreviated,time:.shortened)+" · "+duration(r.seconds)).lineLimit(1).foregroundStyle(TileInk.secondary)
                HStack{
                    Button{expanded=expanded==r.id ? nil:r.id}label:{
                        Image(systemName:expanded==r.id ? "chevron.down":"chevron.right").frame(width:12,height:22).contentShape(Rectangle())
                    }.accessibilityLabel("Toggle preview").buttonStyle(.plain)
                    Text(num(r.peak,2)+" W peak").foregroundStyle(aqua)
                    Spacer()
                    Text(r.samples.formatted()+" samples").foregroundStyle(TileInk.secondary).readingColumn(112)
                }
            }.frame(minWidth:width,maxWidth:.infinity,alignment:.leading)
            Comparison(rows:[r]).chartXAxis(.hidden).chartYAxis(.hidden).chartLegend(.hidden).chartForegroundStyleScale(range:[aqua]).frame(width:preview,height:36)
            VStack(alignment:.trailing,spacing:4){
                Text("Energy").font(.caption).foregroundStyle(TileInk.secondary)
                Text(num(r.energy,6)+" Wh").bold().foregroundStyle(aqua).readingColumn(104)
            }
        }.contentShape(Rectangle())
        .onTapGesture(count:2){c2open(r.id)}
        .onTapGesture{
            if !selection.isEmpty || !NSEvent.modifierFlags.intersection([.shift,.command]).isEmpty{select(r.id)}
            else{expanded=expanded==r.id ? nil:r.id}
        }
    }
    @ViewBuilder func secondaryActions(_ r:Recording)->some View{
        let star=field($stars,r.id)
        Button(star.wrappedValue=="1" ? "Remove favorite":"Favorite"){star.wrappedValue=star.wrappedValue=="1" ? "":"1"}
        Button("Compare"){reference=r}
        Button("Open power preview in new window"){
            var items=[r]
            if let other=reference,other.id != r.id{items.append(other)}
            openWindow(value:items)
        }
        Button("Show CSV in Finder"){NSWorkspace.shared.activateFileViewerSelecting([URL(fileURLWithPath:r.id)])}
    }
    func row(_ r:Recording)->some View{
        let open=expanded==r.id
        let selected=selection.contains(r.id)
        return VStack(spacing:10){
            HStack(spacing:10){
                if locked(r.id){Image(systemName:"lock.fill").foregroundStyle(Ink.efficiency).frame(width:20).help("Active recording")}
                else{Toggle("Select "+r.name,isOn:Binding(get:{selected},set:{_ in select(r.id)})).labelsHidden().toggleStyle(.checkbox).frame(width:20)}
                ViewThatFits(in:.horizontal){summary(r,260,120);summary(r,210,64)}
                Button("Open graph",systemImage:"chart.xyaxis.line"){c2open(r.id)}.labelStyle(.iconOnly).help("Open graph")
                Button("CSV"){copyCSV(r)}.help("Save CSV copy")
                Button("Remove",systemImage:"trash"){removal=r}.labelStyle(.iconOnly).disabled(locked(r.id) || nas.busy).help("Remove from Recordings")
                Menu{secondaryActions(r)}label:{Image(systemName:"ellipsis")}.menuIndicator(.hidden).frame(width:34)
            }.buttonStyle(.bordered)
            if editing==r.id{TextField(r.name,text:Binding(get:{dictionary(labels)[r.id] ?? ""},set:{field($labels,r.id).wrappedValue=$0;nas.renamed(r.id)})).onSubmit{editing=nil}}
            if open{
                SessionPreview(r:r)
                TextField("Add notes",text:field($notes,r.id))
            }
        }.card(tint:open ? aqua:.clear,verticalPadding:12)
        .overlay(RoundedRectangle(cornerRadius:20).strokeBorder(aqua.opacity(selected ? 1:open ? 0.55:0),lineWidth:selected ? 2:1.5))
        .contextMenu{secondaryActions(r)}
        .padding(.bottom,open ? 12:0)
    }
    var body:some View{
        VStack(spacing:8){
            actions
            if let ref=reference{Button("Clear comparison · "+ref.name){reference=nil}}
            ScrollView{
                LazyVStack(spacing:8){ForEach(ordered()){r in row(r)}}
            }.overlay{if rows.isEmpty{ContentUnavailableView("Open or export a CSV",systemImage:"chart.xyaxis.line",description:Text("Your recent recordings appear here."))}}
        }.padding(.horizontal,12).padding(.top,10).padding(.bottom,20)
        .alert("Remove from Recordings?",isPresented:Binding(get:{removal != nil},set:{if !$0{removal=nil}}),presenting:removal){r in
            Button("Cancel",role:.cancel){}
            Button("Remove",role:.destructive){
                guard !locked(r.id),!nas.busy else{return}
                nas.remove(r.id)
                let key="C2RecentCSV"
                let paths=UserDefaults.standard.stringArray(forKey:key) ?? []
                UserDefaults.standard.set(paths.filter{$0 != r.id},forKey:key)
                rows.removeAll{$0.id==r.id}
                selection.remove(r.id)
                if reference?.id==r.id{reference=nil}
            }
        }message:{r in Text(r.name+(nas.target == nil ? " will leave the list." : " will be removed from synced libraries on the next sync.")+" The original CSV stays on disk.")}
        .task{
            c2action(118)
            var lastLocked=Set<String>()
            while !Task.isCancelled{
              let paths=UserDefaults.standard.stringArray(forKey:"C2RecentCSV") ?? []
              let visible=Set(paths)
              rows.removeAll{!visible.contains($0.id)}
              let active=Set(paths.filter{locked($0)})
              selection.subtract(active)
              let existing=Set(rows.map(\.id))
              for path in paths where active.contains(path) || lastLocked.contains(path) || !existing.contains(path){
                if Task.isCancelled{return}
                let result=await Task.detached(priority:.utility){Recording(path)}.value
                guard (UserDefaults.standard.stringArray(forKey:"C2RecentCSV") ?? []).contains(path) else{continue}
                if existing.contains(path),let i=rows.firstIndex(where:{$0.id==path}){rows[i]=result}else{rows.append(result)}
              }
              lastLocked=active
              try? await Task.sleep(for:.seconds(4))
            }
        }
    }
}
