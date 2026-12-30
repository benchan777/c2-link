import SwiftUI
import Charts
import UniformTypeIdentifiers

// Keep tracking state in the overlay so mouse movement never rebuilds chart marks.
private struct RecordingCursor:View{
    let r:Recording
    let channel:Int
    let domain:ClosedRange<Double>
    let proxy:ChartProxy?
    var sparklineLow=0.0
    var reset:()->Void = {}
    @State private var pointer:Double?
    @State private var held:Double?

    private func sample(_ fraction:Double)->Int?{
        r.previewCursor(fraction:fraction,domain:domain)
    }
    var body:some View{
        GeometryReader{geo in
            let width=max(1,geo.size.width)
            let compact=proxy==nil
            let tracking=Canvas{context,size in
                guard let i=held.flatMap({r.previewSample(at:$0)}) ?? pointer.flatMap(sample),
                      domain.contains(r.ticks[i]) else{return}
                let t=r.ticks[i]
                let value=(channel==0 ? r.voltage:channel==1 ? r.current:r.watts)[i]
                guard value.isFinite else{return}
                let x:Double,y:Double
                if let proxy{
                    guard let px=proxy.position(forX:t),let py=proxy.position(forY:value) else{return}
                    x=px;y=py
                }else{
                    let high=max(0.01,r.peak),low=sparklineLow
                    x=size.width*t/max(0.001,r.seconds)
                    y=1+(size.height-2)*(high-value)/(high-low)
                }
                TraceCursor.rule(&context,x:x,top:0,bottom:size.height)
                TraceCursor.dot(&context,x:x,y:y,color:inks[channel],background:surface)
                let elapsed=clockText(t*1000)
                let stamp=compact ? String(elapsed.dropLast(4)):(held == nil ? "Elapsed  ":"Held  ")+elapsed
                TraceCursor.tooltip(&context,size,x,stamp:stamp,rows:[channel],compact:compact){_ in value}
            }.contentShape(Rectangle()).onContinuousHover{phase in
                guard held==nil else{return}
                if case .active(let point)=phase{pointer=point.x/width}else{pointer=nil}
            }.onDisappear{pointer=nil;held=nil}
            if compact{tracking}else{
                tracking.onTapGesture(count:2){held=nil;pointer=nil;reset()}.onTapGesture{p in
                    if held != nil{held=nil;pointer=nil}
                    else if let i=sample(p.x/width){held=r.ticks[i];pointer=nil}
                }.accessibilityHint("Hover to inspect. Click to hold or release.")
            }
        }
    }
}

struct Sparkline:View{
    let r:Recording
    var body:some View{
        let low=min(0,r.trough ?? r.watts.min() ?? 0)
        Canvas{[traceInk] context,size in
            let high=max(0.01,r.peak)
            var path=Path(),area=Path(),interruptions=Path()
            let zero=1+(size.height-2)*high/(high-low)
            for i in r.ticks.indices{
                let x=size.width*r.ticks[i]/max(0.001,r.seconds)
                let y=1+(size.height-2)*(high-r.watts[i])/(high-low)
                let point=CGPoint(x:x,y:y)
                // Give subpixel dips a visible endpoint without stretching time or joining gaps.
                if i>0 && i+1<r.ticks.count && r.segments[i-1]==r.segments[i] && r.segments[i]==r.segments[i+1] &&
                    abs(r.watts[i]) < min(abs(r.watts[i-1]),abs(r.watts[i+1]))*0.25 {
                    interruptions.addEllipse(in:CGRect(x:x-1.7,y:y-1.7,width:3.4,height:3.4))
                }
                if i==0 || r.segments[i] != r.segments[i-1]{
                    if i+1==r.ticks.count || r.segments[i+1] != r.segments[i]{
                        context.fill(Path(ellipseIn:CGRect(x:x-1.5,y:y-1.5,width:3,height:3)),with:.color(traceInk))
                    }
                    path.move(to:point);area.move(to:CGPoint(x:x,y:zero))
                }else{path.addLine(to:point)}
                area.addLine(to:point)
                if i+1==r.ticks.count || r.segments[i+1] != r.segments[i]{
                    area.addLine(to:CGPoint(x:x,y:zero));area.closeSubpath()
                }
            }
            context.fill(area,with:.linearGradient(Gradient(colors:[traceInk.opacity(0.15),traceInk.opacity(0.05),traceInk.opacity(0.005)]),startPoint:.zero,endPoint:CGPoint(x:0,y:size.height)))
            context.stroke(path,with:.color(r.peak==0 && low==0 ? Color.secondary:traceInk),style:StrokeStyle(lineWidth:1.65,lineCap:.round,lineJoin:.round))
            context.fill(interruptions,with:.color(traceInk))
        }.overlay{
            RecordingCursor(r:r,channel:2,domain:0...max(0.001,r.seconds),proxy:nil,sparklineLow:low)
        }.accessibilityLabel("Power preview")
    }
}
struct Comparison:View {
    let rows:[Recording]
    let desk:Desk
    @AppStorage("labels") private var labels=Data()
    @State private var elapsed=true
    @State private var position:Double?
    private var names:[String:String]{
        (try? JSONDecoder().decode([String:String].self,from:labels)) ?? [:]
    }
    private func title(_ r:Recording)->String{Recording.resolve(names[r.id],fallback:r.name)}
    private func x(_ r:Recording,_ i:Int)->Double{
        let start=r.ticks.first ?? 0
        return (r.ticks[i]-start)*(elapsed ? 1:100/max(0.001,r.seconds-start))
    }
    private func axis(_ value:Double)->String{
        elapsed ? durationLabel(Int(value.rounded())):num(value,1)+"%"
    }
    private func reading(_ r:Recording,_ value:Double)->String{
        let start=r.ticks.first ?? 0
        let time=start+(elapsed ? value:value*max(0.001,r.seconds-start)/100)
        guard let i=r.previewSample(at:time) else{return "—"}
        return num(r.watts[i],3)+" W"
    }
    private func series(_ r:Recording,_ number:Int)->some ChartContent{
        ForEach(r.watts.indices,id:\.self){i in
            LineMark(x:.value("Time",x(r,i)),y:.value("W",r.watts[i]),series:.value("File",r.id+"-"+String(r.segments[i])))
                .foregroundStyle(by:.value("Recording",String(number)))
                .lineStyle(StrokeStyle(lineWidth:1.6))
        }
    }
    private var colors:[Color]{[traceInk,.orange,.green,.purple,.pink,.yellow,.blue,.mint]}
    private var plot:some View{
        Chart{
            ForEach(rows.indices,id:\.self){i in series(rows[i],i)}
            if let position{RuleMark(x:.value("Cursor",position)).foregroundStyle(.white.opacity(0.7))}
        }
        .chartForegroundStyleScale(domain:rows.indices.map{String($0)},range:rows.indices.map{colors[$0%colors.count]})
        .chartLegend(.hidden)
        .chartYScale(domain:.automatic(includesZero:true))
        .chartYAxisLabel("Power (W)")
        .chartXAxis{
            AxisMarks(values:.automatic(desiredCount:5)){v in
                AxisGridLine()
                AxisValueLabel{if let t=v.as(Double.self){Text(axis(t))}}
            }
        }
        .chartOverlay{proxy in
            GeometryReader{geo in
                Color.clear.contentShape(Rectangle()).onContinuousHover{phase in
                    if case .active(let p)=phase,let area=proxy.plotFrame,geo[area].contains(p){
                        position=proxy.value(atX:p.x-geo[area].minX,as:Double.self)
                    }else{position=nil}
                }
            }
        }
        .padding(12).background(Midnight.card,in:RoundedRectangle(cornerRadius:14))
        .environment(\.colorScheme,.dark)
    }
    var body:some View {
        VStack(spacing:10){
            HStack{
                Picker(rows.count>1 ? "Align recordings":"Time axis",selection:$elapsed){
                    Text("Elapsed time").tag(true)
                    Text("Progress").tag(false)
                }.pickerStyle(.segmented).fixedSize().onChange(of:elapsed){_,_ in position=nil}
                Spacer()
                Text(position.map(axis) ?? "Hover to inspect").monospacedDigit()
            }
            plot
            ScrollView(.horizontal){
                HStack(spacing:16){
                    ForEach(rows.indices,id:\.self){i in
                        let r=rows[i]
                        VStack(alignment:.leading,spacing:5){
                            HStack{
                                Circle().fill(colors[i%colors.count]).frame(width:9,height:9)
                                Text(title(r)).bold().lineLimit(1).help(title(r))
                                Spacer()
                                Button("Open full graph"){desk.showRecording(r.id,title:title(r))}
                            }
                            Text(r.displayedDate+" · "+durationLabel(Int(r.seconds)))
                            Text(num(r.energy,6)+" Wh · "+(r.averageWatts.map{num($0,3)+" W avg"} ?? "— W avg")+" · "+num(r.peak,3)+" W peak")
                            Text(position.map{reading(r,$0)} ?? " ").foregroundStyle(colors[i%colors.count])
                        }.frame(width:322,alignment:.leading).monospacedDigit()
                    }
                }
            }.fixedSize(horizontal:false,vertical:true)
        }.navigationTitle(rows.count==1 ? "Power · "+title(rows[0]):"Compare power · "+String(rows.count)+" recordings")
    }
}

struct SessionPreview:View {
    let r:Recording
    @State private var range=0
    @State private var channel=2
    var values:[Double]{channel==0 ? r.voltage : channel==1 ? r.current:r.watts}
    @AppStorage("Threshold") private var threshold=0.1
    @AppStorage("ShadePreviewIdle") private var shade=false
    @State private var custom:ClosedRange<Double>?
    @State private var dragStart:Double?
    private var viewport:PreviewWindow{PreviewWindow(full:r.previewDomain(seconds:0))}
    private var domain:ClosedRange<Double>{custom ?? r.previewDomain(seconds:range)}
    private var span:Double{domain.upperBound-domain.lowerBound}
    private var active:ClosedRange<Double>?{viewport.activity(r.ticks,r.watts,threshold:threshold)}
    private func choose(_ duration:Double){custom=nil;range=Int(duration);dragStart=nil}
    private func move(_ next:ClosedRange<Double>){
        if next==viewport.full{choose(0)}else{custom=next}
    }
    private func navigate(_ event:NSEvent,_ anchor:Double,_ width:Double){
        let x=event.scrollingDeltaX,y=event.scrollingDeltaY
        guard x.isFinite,y.isFinite,x != 0 || y != 0 else{return}
        if abs(x)>abs(y){
            move(viewport.window(start:domain.lowerBound-x*(event.hasPreciseScrollingDeltas ? 1:18)*span/width,width:span))
        }else{
            let delta=y*(event.hasPreciseScrollingDeltas ? 0.012:0.18)
            move(viewport.zoom(domain,factor:exp(-min(0.8,max(-0.8,delta))),anchor:anchor))
        }
    }
    private var overview:some View{
        GeometryReader{geo in
            let scale=geo.size.width/viewport.length
            Sparkline(r:r).allowsHitTesting(false)
                .overlay(Color.clear.contentShape(Rectangle()))
                .overlay(alignment:.leading){
                    Rectangle().fill(actionInk.opacity(0.13)).border(actionInk)
                        .frame(width:span*scale).offset(x:(domain.lowerBound-viewport.full.lowerBound)*scale)
                }
                .contentShape(Rectangle())
                .gesture(DragGesture(minimumDistance:0).onChanged{v in
                    guard scale>0 else{return}
                    move(viewport.window(start:viewport.full.lowerBound+v.location.x/scale-span/2,width:span))
                })
        }.frame(height:28).help("Drag to move the visible range · Full recording power")
    }
    private func inspection(_ proxy:ChartProxy,_ plot:CGRect)->some View{
        ZStack{
            RecordingCursor(r:r,channel:channel,domain:domain,proxy:proxy,reset:{choose(0)})
                .id(range)
                .simultaneousGesture(DragGesture(minimumDistance:4).onChanged{v in
                    guard plot.width>0,span<viewport.length else{return}
                    if dragStart==nil{dragStart=domain.lowerBound}
                    move(viewport.window(start:(dragStart ?? domain.lowerBound)-v.translation.width*span/plot.width,width:span))
                }.onEnded{_ in dragStart=nil})
            PlotWheel(scroll:navigate)
        }.frame(width:plot.width,height:plot.height).position(x:plot.midX,y:plot.midY)
    }
    private let traces=["Voltage (V)","Current (A)","Power (W)"]
    var body:some View{
        VStack(alignment:.leading,spacing:8){
            VStack(alignment:.leading,spacing:6){
                Text("Session totals").font(.headline).foregroundStyle(headingInk)
                HStack{
                    metric("Energy",num(r.energy,6)+" Wh",Ink.energy)
                    metric("Average power",r.averageWatts.map{number($0,3)+" W"} ?? "—",readingInk)
                        .help("Average across all saved power samples")
                    metric("Peak power",num(r.peak,3)+" W",Ink.loss)
                    metric("Elapsed",clockText(r.seconds*1000),.primary)
                }
            }.card(verticalPadding:10)
            VStack(spacing:8){
                HStack{
                    Menu{
                        Picker("Measurement",selection:$channel){
                            ForEach([2,0,1],id:\.self){k in Text(traces[k]).tag(k)}
                        }.pickerStyle(.inline)
                    }label:{GraphMeasurementLabel(title:traces[channel])}
                    .menuStyle(.button).buttonStyle(.plain).menuIndicator(.hidden).fixedSize()
                    Spacer()
                    Text("Scroll to zoom · Drag to pan").font(.caption).foregroundStyle(TileInk.secondary).lineLimit(1)
                    Button("Fit Active"){if let active{move(active)}}.disabled(active==nil)
                        .help("Frame preview readings above "+thresholdText(threshold)+" in either direction. Totals stay unchanged.")
                    Toggle("Shade idle",isOn:$shade).toggleStyle(.checkbox).help("Shade leading and trailing inactivity outside Fit Active")
                    GraphTimeRanges(seconds:custom==nil ? Double(range):-1,choose:choose)
                }
                let points=values
                let visible=domain
                Chart{
                    ForEach(r.ticks.indices.filter{visible.contains(r.ticks[$0])},id:\.self){i in
                        AreaMark(x:.value("Elapsed",r.ticks[i]),y:.value("Reading",points[i]),series:.value("Span",r.segments[i])).foregroundStyle(inks[channel].opacity(0.09))
                        LineMark(x:.value("Elapsed",r.ticks[i]),y:.value("Reading",points[i]),series:.value("Span",r.segments[i])).foregroundStyle(inks[channel]).lineStyle(StrokeStyle(lineWidth:1.3))
                    }
                }.chartXScale(domain:domain,range:.plotDimension(padding:0))
                .chartXAxis{
                    AxisMarks(values:.automatic(desiredCount:5)){axis in
                        AxisValueLabel{if let t=axis.as(Double.self){Text(String(clockText(t*1000).prefix(8)))}}
                    }
                }.chartYAxis{
                    AxisMarks(position:.leading,values:.automatic(desiredCount:5)){_ in
                        AxisGridLine(stroke:StrokeStyle(lineWidth:1,dash:[3,4]))
                        AxisValueLabel()
                    }
                }.chartYScale(domain:.automatic(includesZero:true))
                .chartOverlay{proxy in
                    GeometryReader{geo in
                        if let frame=proxy.plotFrame{
                            let plot=geo[frame]
                            inspection(proxy,plot)
                        }
                    }
                }.chartBackground{proxy in
                    GeometryReader{geo in
                        if shade,let active,let frame=proxy.plotFrame{
                            let plot=geo[frame]
                            let left=max(0,min(1,(active.lowerBound-visible.lowerBound)/span))
                            let right=max(0,min(1,(visible.upperBound-active.upperBound)/span))
                            HStack(spacing:0){
                                Color.secondary.opacity(0.13).frame(width:left*plot.width)
                                Spacer(minLength:0)
                                Color.secondary.opacity(0.13).frame(width:right*plot.width)
                            }.frame(width:plot.width,height:plot.height).position(x:plot.midX,y:plot.midY)
                        }
                    }
                }.frame(maxWidth:.infinity).frame(height:domain == viewport.full ? 230:194)
                .help("Hover to inspect · Click to hold or release · Double-click for all")
                if domain != viewport.full{overview}
            }.card(verticalPadding:10)
            DisclosureGroup("Sampling"){
                HStack{
                    metric("Samples",r.samples.formatted(),.primary)
                    if r.seconds>0{metric("Overall rate",num(Double(max(0,r.samples-1))/r.seconds,2)+" SPS",readingInk)}
                }.padding(.top,6)
            }.tint(actionInk).card(verticalPadding:9)
            if let stats=r.electrical,stats.count==3,stats[2].count==r.samples{
                DisclosureGroup("Advanced electrical statistics"){
                    Grid(alignment:.trailing,horizontalSpacing:24,verticalSpacing:8){
                        GridRow{
                            Text("Measurement").gridColumnAlignment(.leading)
                            Text("Minimum")
                            Text("Average").help("Arithmetic mean of saved readings")
                            Text("Maximum")
                        }.foregroundStyle(TileInk.secondary)
                        Divider()
                        ForEach(0..<3,id:\.self){k in
                            let stat=stats[k]
                            GridRow{
                                Text(channels[k]).foregroundStyle(inks[k])
                                ForEach(0..<3,id:\.self){i in
                                    let value=[stat.low,stat.mean,stat.high][i]
                                    Text(stat.count>0 && value.isFinite ? num(value,k==2 ? 3:4)+" "+units[k]:"—")
                                        .frame(maxWidth:.infinity,alignment:.trailing)
                                }
                            }
                        }
                    }.monospacedDigit().padding(.top,6)
                    if r.origin=="KM003C"{KMLibraryComparison(path:r.id,count:r.samples,energy:r.energy)}
                }.tint(actionInk).card(verticalPadding:9)
            }
        }
    }
    func metric(_ label:String,_ value:String,_ color:Color)->some View{
        VStack(alignment:.leading,spacing:4){
            MetricLabel(label,color)
            Text(value).foregroundStyle(metricInk(color)).bold().monospacedDigit()
        }.frame(maxWidth:.infinity,alignment:.leading)
    }
}
// Bounded in-memory summaries. Never cache a growing or recovering file.
actor PreviewCache{
    static let shared=PreviewCache()
    private var entries=[String:Recording]()
    func usage()->String?{
        guard !entries.isEmpty else{return nil}
        var bytes=0
        for row in entries.values{
            bytes += (row.watts.count+row.ticks.count+row.voltage.count+row.current.count)*MemoryLayout<Double>.stride
        }
        let size=ByteCountFormatter.string(fromByteCount:Int64(bytes),countStyle:.memory)
        return "\(entries.count) cached "+(entries.count == 1 ? "preview":"previews")+" · "+size+" of sample data"
    }
    func localUsage()->String{
        let paths=Set(UserDefaults.standard.stringArray(forKey:"C2RecentCSV") ?? [])
        let sizes=paths.compactMap{path in (try? URL(fileURLWithPath:path).resourceValues(forKeys:[.fileSizeKey]))?.fileSize}
        let size=ByteCountFormatter.string(fromByteCount:Int64(sizes.reduce(0,+)),countStyle:.file)
        return "\(sizes.count) local recordings · \(size)"
    }
    func clear() -> Int {
        let count=entries.count
        entries.removeAll()
        order.removeAll()
        return count
    }
    private var order=[String]()
    func read(_ path:String,revision:String?,live:Bool,refresh:Bool=false)->Recording{
        if refresh{entries.removeValue(forKey:path);order.removeAll{$0==path}}
        if !live,let cached=entries[path],cached.fileIssue==nil,cached.revision==revision,cached.captureBytes==Recording.capture(path,revision:revision)?.bytes{return cached}
        let row=Recording(path,activeManual:live ? path:nil)
        if !live && row.fileIssue==nil && revision != nil && row.revision==revision{
            entries[path]=row;order.removeAll{$0==path};order.append(path)
            if order.count>64{entries.removeValue(forKey:order.removeFirst())}
        }
        return row
    }
}
private final class LibraryMemo {
    let metadata=MetadataMemo()
    var version=0
    var order:LibraryOrder?
    var displayed=[Recording]()
}
struct Library:View {
    @State private var cacheState=LibraryMemo()
    @State private var windowVisible=true
    @EnvironmentObject private var desk:Desk
    @State private var syncFilter=0
    @State private var sourceFilter="All"
    @State private var auditID=0
    @State private var checking=false
    private func unavailable(_ r:Recording)->Bool{r.fileIssue != nil && !locked(r.id)}
    private func matches(_ r:Recording,_ active:Set<String>)->Bool{
        if sourceFilter=="Unavailable" && !unavailable(r){return false}
        let kind=active.contains(r.id) ? "BLE":r.origin
        if syncFilter != 0 {
            let synced = !unavailable(r) && !locked(r.id) && nas.synced(r.id,revision:r.revision)
            if synced != (syncFilter==1){return false}
        }
        switch sourceFilter{
        case "C2 Pro":return kind=="BLE" || kind=="USB"
        case "Bluetooth":return kind=="BLE"
        case "C2 Pro USB":return kind=="USB"
        case "KM003C":return kind=="KM003C"
        default:return true
        }
    }
    private func openGraph(_ row:Recording){
        if KMStore.owns(row.id) && UserDefaults.standard.bool(forKey:"km.untimed."+row.id){KMStore.open(row.id){$0.save(true)}}
        else{desk.showRecording(row.id,title:title(row))}
    }
    @ObservedObject var nas=Synology.shared
    @State var rows:[Recording]=[]
    @State var query=""
    @FocusState private var searchFocus:Bool
    @State var favorites=false
    @State var sort=0
    @State var reference:Recording?
    @Environment(\.openWindow) private var openWindow
    @AppStorage("favorites") var stars=Data()
    @AppStorage("notes") var notes=Data()
    @AppStorage("labels") var labels=Data()
    func dictionary(_ data:Data)->[String:String]{cacheState.metadata.read(data)}
    func field(_ binding:Binding<Data>,_ id:String)->Binding<String>{
        Binding(get:{dictionary(binding.wrappedValue)[id] ?? ""},set:{v in
            var m=dictionary(binding.wrappedValue);m[id]=v
            binding.wrappedValue=(try? JSONEncoder().encode(m)) ?? Data()
        })
    }
    func ordered()->[Recording]{
        let active=Set([info(16),info(17),info(18)])
        // Search also depends on external meter aliases. Sync status can change independently.
        let reusable=query.isEmpty && syncFilter==0
        let key=LibraryOrder(version:cacheState.version,active:active,source:sourceFilter,sort:sort,favorites:favorites,stars:favorites ? stars:Data())
        if reusable && cacheState.order==key{return cacheState.displayed}
        let star=dictionary(stars),names=dictionary(labels),memo=dictionary(notes)
        let result=rows.filter{r in matches(r,active) && (!favorites || star[r.id]=="1") && (query.isEmpty || [r.name,UserDefaults.standard.string(forKey:"km.name."+r.id) ?? "",names[r.id] ?? "",memo[r.id] ?? "",r.origin ?? "CSV",r.origin=="BLE" ? "Bluetooth":"",r.displayedDate,r.fileIssue?.rawValue ?? ""].joined(separator:" ").localizedCaseInsensitiveContains(query))}
        .sorted{a,b in
            if active.contains(a.id) != active.contains(b.id){return active.contains(a.id)}
            switch sort{
            case 4 where a.date != b.date:return a.date<b.date
            case 1 where a.energy != b.energy:return a.energy>b.energy
            case 2 where a.seconds != b.seconds:return a.seconds>b.seconds
            case 3 where a.peakMagnitude != b.peakMagnitude:return a.peakMagnitude>b.peakMagnitude
            default:
                if a.date != b.date{return a.date>b.date}
                return (CsvStore.id(a.id) ?? a.id)<(CsvStore.id(b.id) ?? b.id)
            }
        }
        if reusable{cacheState.order=key;cacheState.displayed=result}
        return result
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
            anchor=selection.contains(id) ? id:nil
        }
    }
    @State private var draft=""
    @FocusState private var focus:String?
    @State private var mergeRequest:MergeRequest?
    @State private var targets:[Recording]=[]
    @State private var deleting=false
    @State private var removalScope:String?
    @State private var remoteTargets=[String:String]()
    @State private var linkedTargets=Set<String>()
    @State private var removalNotice=UUID()
    @State private var notice=""
    @State private var scrollTo:String?
    @State private var usbWorking=false
    private var blockReason:String?{
        if checking{return "Checking library…"}
        if nas.busy{return "Waiting for sync to finish."}
        if nas.editingLibrary{return "Updating recordings…"}
        if usbWorking || c2busy() != 0{return "Waiting for USB transfer to finish."}
        return nil
    }
    private var disabled:Bool{blockReason != nil}
    private func protected(_ id:String)->Bool{locked(id) || reference?.id==id}
    private func title(_ r:Recording)->String{Recording.resolve(dictionary(labels)[r.id],fallback:r.name)}
    private func rename(_ r:Recording){
        commit()
        draft=title(r);editing=r.id;scrollTo=r.id
        DispatchQueue.main.async{focus=r.id}
    }
    private func commit(){
        defer{editing=nil}
        guard let id=editing,let r=rows.first(where:{$0.id==id}) else{return}
        let new=draft.trimmingCharacters(in:.whitespacesAndNewlines)
        if new==title(r){return}
        field($labels,id).wrappedValue=new==r.name ? "":new
        nas.renamed(id)
    }
    private func merge(){
        guard !disabled else{return}
        commit()
        let chosen=ordered().filter{selection.contains($0.id)}
        guard chosen.count>=2,chosen.allSatisfy({!protected($0.id) && $0.samples>0}) else{
            notice="Choose complete recordings and clear any comparison reference first.";return
        }
        guard chosen.reduce(0,{ $0+$1.samples })<=MeterMerge.limit else{
            notice="Choose recordings totalling at most 100,000 samples.";return
        }
        let inputs=chosen.map{r in
            let s=r.source
            return MergeSource(id:s.id,revision:s.revision,name:title(r),samples:s.samples,start:s.start,uncertain:s.uncertain,wallSpan:s.wallSpan,identity:CsvStore.id(s.id) ?? s.identity)
        }
        guard let request=MergeRequest(inputs) else{notice="Select distinct, complete recordings and try again.";return}
        mergeRequest=request
    }
    private func requestDelete(_ ids:Set<String>){
        guard !disabled else{return}
        commit()
        targets=rows.filter{ids.contains($0.id)}
        guard !targets.isEmpty else{notice="The selected recordings are no longer listed.";return}
        if targets.contains(where:{locked($0.id)}){notice="Deselect the active recording before removing entries.";return}
        if targets.contains(where:{reference?.id==$0.id}){notice="Clear the comparison reference before removing it.";return}
        let store=CsvStore()
        remoteTargets=[:];linkedTargets=[]
        for r in targets where r.fileIssue==nil{
            if !store.peers(r.id).isEmpty{linkedTargets.insert(r.id)}
            else if nas.target != nil,let id=CsvStore.id(r.id),store.canDeleteRemote(r.id){
                remoteTargets[r.id]=id
            }
        }
        removalScope=nas.target?.identity
        deleting=true
    }
    private var warning:String{
        let marked=targets.filter{dictionary(stars)[$0.id]=="1" || !(dictionary(notes)[$0.id] ?? "").isEmpty}.count
        var scope="Local removal keeps original files, meter data and synced copies. Synced recordings may return."
        if !linkedTargets.isEmpty{scope+=" Shared recordings are local only. Keep at least one entry for each shared recording."}
        if !remoteTargets.isEmpty{scope+=" Delete from Sync will also remove \(remoteTargets.count) unique recording(s) from synced libraries. Other entries are local only."}
        return scope+" \(marked) with favorites or notes."
    }
    private func remove(sync:Bool=false){
        guard nas.target?.identity==removalScope else{notice="Sync account changed. Nothing removed.";return}
        guard !disabled else{notice=blockReason ?? "Library busy.";return}
        var recent=CsvStore().recent
        var removed=Set<String>()
        var skipped=[String]()
        for r in targets{
            let current=MeterMerge.stamp(r.id)
            if r.fileIssue==nil && !FileManager.default.isReadableFile(atPath:r.id){
                skipped.append(title(r)+" — file no longer accessible, check the library");continue
            }
            let peers=CsvStore().peers(r.id)
            if r.fileIssue==nil && !peers.isEmpty && !peers.contains(where:{!removed.contains($0) && CsvStore.stamp($0) != nil}){
                skipped.append(title(r)+" — retained last available shared copy");continue
            }
            let remote=sync ? remoteTargets[r.id]:nil
            if let remote,remote != CsvStore.id(r.id){
                skipped.append(title(r)+" — sync identity changed");continue
            }
            let action=RecordingRemoval.decide(r,current:current,listed:recent.contains(r.id),
                protected:protected(r.id),syncID:remote,
                savedRevision:UserDefaults.standard.string(forKey:CsvStore.key(r.id)+".stamp"))
            switch action{
            case .skip(let why):skipped.append(title(r)+" — "+why);continue
            case .synced:
                guard nas.remove(r.id) else{skipped.append(title(r)+" — shared or unverified copy");continue}
            case .local:
                if r.fileIssue==nil,!peers.isEmpty{
                    guard let survivor=peers.first(where:{!removed.contains($0) && CsvStore.stamp($0) != nil}),
                          CsvStore().preserveDetails(from:r.id,on:survivor) else{
                        skipped.append(title(r)+" — check conflicting names, notes or file changes");continue
                    }
                }
            }
            removed.insert(r.id)
        }
        recent.removeAll{removed.contains($0)}
        CsvStore().recent=recent
        selection.subtract(removed);cacheState.version+=1;rows.removeAll{removed.contains($0.id)}
        anchor=nil
        removalNotice=UUID()
        if let expanded,removed.contains(expanded){self.expanded=nil}
        let reasons=skipped.prefix(3).joined(separator:" · ")
        notice="Removed \(removed.count) of \(targets.count) recordings. Originals kept."
        if !skipped.isEmpty{notice+=" \(skipped.count) skipped. "+reasons}
    }
    private func locate(_ r:Recording){
        guard !disabled,!protected(r.id) else{return}
        let panel=NSOpenPanel()
        panel.allowedContentTypes=[.commaSeparatedText]
        panel.prompt="Reconnect"
        panel.message="Choose the original CSV for "+title(r)+". Its notes and favorite will follow the new path. For an unverified local file, confirm you have the correct recording."
        guard panel.runModal() == .OK,let url=panel.url,!disabled else{return}
        let path=url.standardizedFileURL.path
        if path==r.id{checking=true;auditID+=1;return}
        let account=nas.target?.identity
        nas.editingLibrary=true
        Task{
            defer{nas.editingLibrary=false}
            do{
                try await CsvStore().locate(r,at:path,ledger:nas.ledger){
                    protected(r.id) || protected(path) || nas.busy || nas.target?.identity != account || c2busy() != 0
                }
                selection.remove(r.id);clearFilters();auditID+=1
                notice="Reconnected "+url.lastPathComponent+". Original files kept."
            }catch{notice="Could not reconnect. "+error.localizedDescription}
        }
    }
    @ViewBuilder private var fileActions:some View{
        if nas.target != nil{
            Button{nas.run()}label:{
                HStack(spacing:5){
                    if nas.busy{ProgressView().controlSize(.mini)}else{Image(systemName:"arrow.triangle.2.circlepath")}
                    Text(nas.busy ? "Syncing…":"Sync now")
                }
            }.buttonStyle(.borderedProminent).disabled(nas.busy || nas.editingLibrary).help(nas.status)
        }
        Menu("CSV…",systemImage:"folder"){CSVActions()}.fixedSize()
    }
    private func selectAllButton(_ displayed:[Recording])->some View{
        let eligible=Set(displayed.map(\.id).filter{!locked($0)})
        return Button("Select All"){selection=eligible;anchor=nil}.disabled(eligible.isSubset(of:selection)).help("Select all available recordings")
    }
    private var filtered:Bool{!query.isEmpty || favorites || sourceFilter != "All" || syncFilter != 0}
    private func clearFilters(){
        query="";favorites=false;sourceFilter="All";syncFilter=0
        selection=[];anchor=nil
    }
    private var filters:some View{
        HStack(spacing:5){filterControls}
            .padding(4).background(Color.primary.opacity(0.055),in:RoundedRectangle(cornerRadius:9))
    }
    @ViewBuilder private var filterControls:some View{
        HStack(spacing:5){
            Button("Search",systemImage:"magnifyingglass"){searchFocus=true}
                .labelStyle(.iconOnly).buttonStyle(.plain).keyboardShortcut("f").help("Search recordings (⌘F)")
            TextField("Search",text:$query).textFieldStyle(.plain).focused($searchFocus)
                .onExitCommand{query="";searchFocus=false}
            if !query.isEmpty{
                Button("Clear search",systemImage:"xmark.circle.fill"){query="";searchFocus=true}
                    .labelStyle(.iconOnly).buttonStyle(.plain)
            }
        }.padding(.horizontal,8).frame(minWidth:125,idealWidth:180,maxWidth:230,minHeight:24)
        .background(Color.primary.opacity(0.06),in:Capsule())
        Menu{
            Section("Recording source"){
                Picker("Source",selection:$sourceFilter){
                    ForEach(["All","C2 Pro","Bluetooth","C2 Pro USB","KM003C","Unavailable"],id:\.self){Text($0)}
                }.pickerStyle(.inline).labelsHidden()
            }
            Button(checking ? "Checking library…":"Check Library"){
                checking=true;auditID+=1
            }.disabled(checking || disabled)
            Section("Sync status"){
                Picker("Sync status",selection:$syncFilter){
                    Text("Any status").tag(0);Text("Synced").tag(1);Text("Unverified").tag(2)
                }.pickerStyle(.inline).labelsHidden()
            }
        }label:{
            HStack(spacing:4){
                Image(systemName:sourceFilter=="All" && syncFilter==0 ? "line.3.horizontal.decrease.circle":"line.3.horizontal.decrease.circle.fill")
                if sourceFilter != "All"{Text(sourceFilter)}
                if syncFilter != 0{Text(syncFilter==1 ? "Synced":"Unverified")}
            }.foregroundStyle(sourceFilter=="All" && syncFilter==0 ? Color.primary:actionInk)
        }.help("Filter by recording source and sync status").accessibilityLabel("Recording filters")
        .onChange(of:syncFilter){_,_ in selection=[];anchor=nil}
        .onChange(of:sourceFilter){_,_ in selection=[];anchor=nil}
        Toggle("Favorites",systemImage:favorites ? "star.fill":"star",isOn:$favorites)
            .labelStyle(.iconOnly).toggleStyle(.button).help("Favorites only")
        if filtered{
            Button("Clear filters",systemImage:"xmark.circle.fill"){clearFilters()}
                .labelStyle(.iconOnly).help("Clear search, source, sync status and favorites filters")
        }
        Divider().frame(height:16)
        Menu{
            Picker("Sort",selection:$sort){
                Text("Newest").tag(0);Text("Energy").tag(1);Text("Duration").tag(2);Text("Peak").tag(3);Text("Oldest").tag(4)
            }.pickerStyle(.inline)
        }label:{Label(["Newest","Energy","Duration","Peak","Oldest"][sort],systemImage:"arrow.up.arrow.down").labelStyle(.titleAndIcon)}
            .menuStyle(.button).fixedSize()
            .help("Sort by "+["newest","energy","duration","peak","oldest"][sort])
            .accessibilityLabel("Sort recordings")
    }
    @ViewBuilder private var syncBadge:some View{
        if nas.target != nil{
            let pending=max(nas.pending,rows.filter{!locked($0.id) && $0.samples>0 && !$0.localOnly && !nas.synced($0.id,revision:$0.revision)}.count)
            let status=pending>0 && nas.status=="Up to date" ? "Changes pending":nas.status
            let last=nas.last.map{syncTimestamp($0)} ?? "Never"
            let detail=[status,nas.completion,"Last sync "+last].filter{!$0.isEmpty}.joined(separator:" · ")
            if nas.busy || pending>0 || (!nas.current && nas.status != "Ready"){
            HStack(spacing:5){
                if nas.busy{ProgressView().controlSize(.small)}
                Text(status).lineLimit(1).truncationMode(.tail)
                if pending>0 && !status.hasSuffix(" pending"){Text("\(pending) pending").foregroundStyle(Ink.loss).fixedSize()}
            }.frame(maxWidth:205,alignment:.leading).font(.callout).foregroundStyle(TileInk.secondary)
             .help(detail).accessibilityLabel(detail)
            }
        }
    }
    private func actions(_ displayed:[Recording])->some View{
        let selectAll=selectAllButton(displayed)
        let recordingCount=countLabel(displayed.count)
        return VStack(spacing:10){
            if selection.isEmpty{
                ViewThatFits(in:.horizontal){
                    HStack(spacing:10){
                        recordingCount;filters;Spacer();syncBadge;MeterImportButton(compact:true);fileActions;selectAll
                    }
                    VStack(spacing:10){
                        HStack(spacing:8){recordingCount;Spacer(minLength:4);filters}
                        HStack(spacing:8){syncBadge;Spacer(minLength:4);MeterImportButton(compact:true);fileActions;selectAll}
                    }
                    VStack(spacing:6){
                        HStack{recordingCount;Spacer();syncBadge}
                        filters
                        HStack{MeterImportButton(compact:true);Spacer();fileActions;selectAll}
                    }
                }
            }else{
                HStack(spacing:10){
                Button("Clear selection",systemImage:"xmark.circle.fill"){selection=[];anchor=nil}.labelStyle(.iconOnly).buttonStyle(.plain).font(.system(size:16)).foregroundStyle(TileInk.secondary)
                Text("\(selection.count) of \(displayed.count) selected").bold().monospacedDigit().lineLimit(1).minimumScaleFactor(0.85)
                Spacer()
                syncBadge
                selectAll
                if displayed.contains(where:{selection.contains($0.id) && unavailable($0)}){
                    Image(systemName:"exclamationmark.triangle").help("Unavailable entries are removed locally only.")
                }else if selection.count==1,let r=rows.first(where:{selection.contains($0.id)}){
                    Button("Rename",systemImage:"pencil"){rename(r)}.labelStyle(.iconOnly).keyboardShortcut("r")
                }else{
                    Button("Merge",systemImage:"arrow.triangle.merge"){merge()}.keyboardShortcut("m",modifiers:[.command,.shift]).disabled(disabled)
                    Button("Compare"){openWindow(value:displayed.filter{selection.contains($0.id)})}.help("Compare selected recordings")
                }
                Button("Delete Selected",systemImage:"trash",role:.destructive){requestDelete(selection)}.keyboardShortcut(.delete,modifiers:.command).disabled(disabled)
                MoreActions(title:"More selection actions"){
                    fileActions
                    Divider()
                    Button("Favorite"){for id in selection{field($stars,id).wrappedValue="1"};selection=[]}
                }

                }
            }
        }.frame(minHeight:25).padding(12).background(TileInk.header,in:RoundedRectangle(cornerRadius:16))
    }
    private func countLabel(_ count:Int)->some View{
        let total=rows.count
        let label=total==1 ? "1 recording":"\(total) recordings"
        return Text(filtered ? "\(count) of "+label:label).bold().fixedSize()
    }
    func duration(_ t:Double)->String{
        durationLabel(Int(max(0,t)))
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
    private func sourceBadge(_ r:Recording)->some View{
        let source=locked(r.id) ? "BLE":r.origin
        let icon:String, label:String, hint:String, color:Color
        switch source{
        case "BLE":(icon,label,hint,color)=("antenna.radiowaves.left.and.right","Bluetooth","Recorded with C2 Pro over Bluetooth",Ink.input)
        case "KM003C":(icon,label,hint,color)=("externaldrive","KM003C · USB","POWER-Z offline recording",Ink.energy)
        case "USB":(icon,label,hint,color)=("cable.connector","C2 Pro · USB","Imported from C2 Pro storage over USB",actionInk)
        case "Merged":(icon,label,hint,color)=("arrow.triangle.merge","Merged","Merged recording",Ink.energy)
        case "CSV":(icon,label,hint,color)=("doc","CSV","Imported CSV",Color.secondary)
        default:(icon,label,hint,color)=("questionmark.circle","Unknown","Original capture method unknown",Color.secondary)
        }
        return Label(label,systemImage:icon).labelStyle(.titleAndIcon).font(.callout.bold())
            .foregroundStyle(color).fixedSize().help(hint).accessibilityLabel(hint)
    }
    private func badge(_ r:Recording)->some View{
        let id=CsvStore.id(r.id).flatMap{UUID(uuidString:$0)}
        let sent=nas.synced(r.id,revision:r.revision)
        let sending=id != nil && nas.transferring==id
        let failure=id != nil && nas.failedID==id
        let symbol=locked(r.id) ? "circle.fill":sending ? "arrow.triangle.2.circlepath":failure ? "exclamationmark.icloud":sent ? "checkmark.icloud":"arrow.up.circle"
        let hint=locked(r.id) ? "Waiting for recording to finish":sending ? "Syncing":failure ? nas.status:sent ? "Verified at last sync · "+(nas.last?.formatted() ?? ""):"Sync pending or unverified. Choose Sync now."
        let tint:Color=locked(r.id) ? Ink.efficiency:sending ? actionInk:failure ? .red:sent ? Ink.efficiency:.orange
        return Image(systemName:symbol).font(locked(r.id) ? .system(size:7):.body).symbolEffect(.pulse,isActive:sending).foregroundStyle(tint).frame(width:20,height:16).help(hint).accessibilityLabel(hint)
    }
    private func recordingHeading(_ r:Recording)->some View{
        HStack(spacing:7){
            if nas.target != nil{
                if r.localOnly && !locked(r.id){
                    Image(systemName:"internaldrive").frame(width:20,height:16)
                        .help("Local only · over the 16 MiB sync limit").accessibilityLabel("Local only")
                }else{badge(r)}
            }
            if editing==r.id{
                TextField("Recording name",text:$draft).textFieldStyle(.roundedBorder).frame(minWidth:140,maxWidth:305).focused($focus,equals:r.id).onSubmit{commit()}.onExitCommand{editing=nil}
                Button("Save name",systemImage:"checkmark"){commit()}.buttonStyle(.borderedProminent).labelStyle(.iconOnly)
                Button("Cancel",systemImage:"xmark"){editing=nil}.labelStyle(.iconOnly)
            }else{
                Text(Recording.cardTitle(dictionary(labels)[r.id],generated:r.name,origin:r.origin)).font(.headline).lineLimit(1).help(title(r)==r.name ? r.name:title(r)+" · "+r.name)
                Button("Rename",systemImage:"pencil"){rename(r)}.labelStyle(.iconOnly).buttonStyle(.plain).foregroundStyle(TileInk.secondary)
            }
            if !(dictionary(notes)[r.id] ?? "").isEmpty{Image(systemName:"note.text").help("Has notes")}
            if locked(r.id){
                Spacer()
                Text(r.id==info(16)||r.id==info(18) && flag(15) ? "Recording":"Session").foregroundStyle(Ink.efficiency).font(.caption)
            }
            if field($stars,r.id).wrappedValue=="1"{Image(systemName:"star.fill").foregroundStyle(actionInk)}
        }
    }
    private func recordingStats(_ r:Recording)->some View{
        HStack{
            Button{expanded=expanded==r.id ? nil:r.id}label:{
                Image(systemName:expanded==r.id ? "chevron.down":"chevron.right").frame(width:12,height:22).contentShape(Rectangle())
            }.accessibilityLabel("Toggle preview").buttonStyle(.plain)
            Text(num(r.peak,2)+" W peak").foregroundStyle(readingInk).frame(width:135,alignment:.leading)
            Spacer().frame(maxWidth:130)
            Text(r.samples.formatted()+" samples").monospacedDigit().foregroundStyle(TileInk.secondary).readingColumn(115,alignment:.leading)
        }
    }
    private func recordingTime(_ r:Recording)->String{
        if r.date == .distantPast{return "Date unavailable · "+duration(r.seconds)}
        let day=r.date.formatted(date:.abbreviated,time:.omitted)
        let time=r.date.formatted(date:.omitted,time:.shortened)
        return (r.origin=="KM003C" ? "Imported " : r.estimated ? "≈ ":"")+[day,time,duration(r.seconds)].joined(separator:" · ")
    }
    private func previewHelp(_ r:Recording)->String{
        [duration(r.seconds),num(r.peak,2)+" W peak",num(r.energy,6)+" Wh"].joined(separator:" · ")
    }
    func summary(_ r:Recording,_ compact:Bool,_ preview:CGFloat)->some View{
        HStack(spacing:12){
            VStack(alignment:.leading,spacing:8){
                recordingHeading(r)
                HStack(spacing:8){
                    sourceBadge(r)
                    Text(compact ? (r.date == .distantPast ? "Date unavailable":(r.estimated ? "≈ ":"")+r.date.formatted(date:.numeric,time:.shortened)):recordingTime(r))
                        .font(.callout).lineLimit(1).foregroundStyle(TileInk.secondary).help(recordingTime(r))
                    if compact{Text(duration(r.seconds)).font(.callout).foregroundStyle(TileInk.secondary).fixedSize()}
                }
                recordingStats(r)
            }.frame(minWidth:0,maxWidth:.infinity,alignment:.leading)
            Button{
                if !selection.isEmpty || !NSEvent.modifierFlags.intersection([.shift,.command]).isEmpty{select(r.id)}
                else if editing==nil{openGraph(r)}
            }label:{Sparkline(r:r).frame(width:preview,height:42).contentShape(Rectangle())}
                .buttonStyle(.plain).accessibilityLabel("Open graph")
                .accessibilityValue(previewHelp(r)).padding(.trailing,6)
            VStack(alignment:.trailing,spacing:4){
                HStack(spacing:3){
                    if r.origin=="KM003C" && !UserDefaults.standard.bool(forKey:"km.untimed."+r.id){
                        KMCounterWarning(path:r.id)
                    }
                    Text("Energy").font(.callout.weight(.medium)).foregroundStyle(TileInk.secondary)
                }.frame(height:16)
                Text(num(r.energy,3)+" Wh").help(num(r.energy,6)+" Wh").font(.system(size:14,weight:.bold)).foregroundStyle(metricInk(Ink.energy)).readingColumn(105)
            }
        }.contentShape(Rectangle())
        .onTapGesture{
            guard editing==nil else{return}
            // Act on the first click without waiting for the double-click interval.
            if let event=NSApp.currentEvent,
               event.type == .leftMouseUp || event.type == .leftMouseDown,
               event.clickCount > 1 {return}
            if !selection.isEmpty || !NSEvent.modifierFlags.intersection([.shift,.command]).isEmpty{select(r.id)}
            else{expanded=expanded==r.id ? nil:r.id}
        }
    }
    @ViewBuilder func secondaryActions(_ r:Recording)->some View{
        if r.origin=="KM003C"{Button("Export signed JSON…"){KMStore.open(r.id){$0.save(true)}}}
        Button("Rename"){rename(r)}
        if !CsvStore().peers(r.id).isEmpty{
            Button("Remove Duplicate Reference…"){requestDelete([r.id])}.disabled(disabled || protected(r.id))
        }
        if !locked(r.id){
            Button("Merge Selected…"){merge()}.disabled(disabled || !selection.contains(r.id) || selection.count<2)
            Button(selection.contains(r.id) ? "Delete Selected…":"Delete Recording…",role:.destructive){requestDelete(selection.contains(r.id) ? selection:[r.id])}.disabled(disabled)
        }
        Divider()
        let star=field($stars,r.id)
        Button(star.wrappedValue=="1" ? "Remove favorite":"Favorite"){star.wrappedValue=star.wrappedValue=="1" ? "":"1"}
        if let other=reference,other.id != r.id{
            Button("Compare with "+title(other)){openWindow(value:[other,r])}
        }
        Button("Set comparison reference"){reference=r}
        Button("Open power preview in new window"){
            var items=[r]
            if let other=reference,other.id != r.id{items.append(other)}
            openWindow(value:items)
        }
        Button("Show CSV in Finder"){NSWorkspace.shared.activateFileViewerSelecting([URL(fileURLWithPath:r.id)])}
    }
    func row(_ r:Recording,width:CGFloat)->some View{
        let compact=width<1030
        let preview=compact ? min(180,max(110,width-740)):min(270,width-820)
        let untimed=r.origin=="KM003C" && UserDefaults.standard.bool(forKey:"km.untimed."+r.id)
        let open=expanded==r.id
        let selected=selection.contains(r.id)
        return VStack(spacing:8){
            HStack(spacing:10){
                if locked(r.id){Image(systemName:"lock.fill").foregroundStyle(Ink.efficiency).frame(width:20).help("Active recording")}
                else{Toggle("Select "+title(r),isOn:Binding(get:{selected},set:{_ in select(r.id)})).labelsHidden().toggleStyle(.checkbox).frame(width:20)}
                if unavailable(r){
                    Image(systemName:"exclamationmark.triangle").foregroundStyle(.orange)
                    VStack(alignment:.leading,spacing:4){
                        Text(title(r)).bold().lineLimit(1)
                        Text((r.fileIssue?.rawValue ?? "File unavailable")+" · "+r.displayedDate)
                            .foregroundStyle(TileInk.secondary)
                        Text(r.id).font(.caption).lineLimit(1).truncationMode(.middle).textSelection(.enabled)
                    }.frame(maxWidth:.infinity,alignment:.leading)
                    Button("Locate CSV…"){locate(r)}.disabled(disabled || protected(r.id))
                    Button("Remove from History"){requestDelete([r.id])}.disabled(disabled || protected(r.id))
                }else{
                summary(r,compact,preview)
                if untimed{
                    Button("Export JSON",systemImage:"square.and.arrow.up"){openGraph(r)}.labelStyle(.iconOnly).help("Export JSON")
                }else{
                Button("Open graph",systemImage:"chart.xyaxis.line"){openGraph(r)}.labelStyle(.iconOnly).buttonStyle(.bordered).disabled(r.samples==0).help("Open graph")
                if !compact{Button("CSV"){copyCSV(r)}.help("Save CSV copy")}
                }
                if !compact{Button("Remove",systemImage:"trash"){requestDelete([r.id])}.labelStyle(.iconOnly).disabled(locked(r.id) || disabled).opacity(locked(r.id) ? 0:1).help("Remove from Recordings")}
                MoreActions(title:"More recording actions"){
                    if compact && !untimed{Button("Save CSV copy…"){copyCSV(r)}}
                    secondaryActions(r)
                }
                }
            }.buttonStyle(.bordered).tint(TileInk.secondary)
            if open && !unavailable(r){
                HStack{
                    if r.origin=="KM003C"{Text(UserDefaults.standard.string(forKey:"km.name."+r.id) ?? "").foregroundStyle(TileInk.secondary)}
                    Text(r.origin=="KM003C" ? "Imported" : r.estimated ? "Estimated start":"Started")
                    Text(r.date == .distantPast ? "Date unavailable":r.date.formatted(date:.abbreviated,time:.standard))
                    if let end=r.finish,end != .distantPast{Text(locked(r.id) ? "Updated":"Ended");Text(end.formatted(date:.abbreviated,time:.standard))}
                }.foregroundStyle(TileInk.secondary).frame(maxWidth:.infinity,alignment:.leading)
                if let meter=r.meterSummary{
                    Text(String(meter.prefix(while:{$0 != "·"}))).bold()
                    Text("Sample energy  "+num(r.energy,6)+" Wh")
                    Text("The meter tracks its own totals. C2 Link integrates saved readings between sample times.").foregroundStyle(TileInk.secondary)
                }
                if r.origin=="KM003C"{KMCounterWarning(path:r.id,processed:r.energy)}
                SessionPreview(r:r)
                TextField("Add notes",text:field($notes,r.id))
            }
        }.card(tint:locked(r.id) ? Ink.efficiency:open ? actionInk:.clear,verticalPadding:10)
        .overlay(RoundedRectangle(cornerRadius:20).strokeBorder(actionInk.opacity(selected ? 1:editing==r.id ? 0.8:open ? 0.55:0),lineWidth:selected ? 2:1.5))
        .contextMenu{secondaryActions(r)}
        .padding(.bottom,open ? 12:0)
    }
    var body:some View{
        let displayed=ordered()
        return VStack(spacing:8){
            actions(displayed)

            if !selection.isEmpty,let reason=blockReason {
                Text(reason).font(.caption).foregroundStyle(TileInk.secondary)
            }
            if let ref=reference{Button("Clear comparison · "+title(ref)){reference=nil}}
            if checking{Text("Checking local recording files…")}
            if !notice.isEmpty{
                HStack{Text(notice);Spacer();Button("Dismiss",systemImage:"xmark"){notice=""}.labelStyle(.iconOnly)}
                    .task(id:removalNotice){
                        let message=notice
                        guard message.hasPrefix("Removed "),!message.contains("skipped") else{return}
                        do{try await Task.sleep(for:.seconds(3))}catch{return}
                        if !Task.isCancelled && notice==message{notice=""}
                    }
            }
            GeometryReader{bounds in
            ScrollViewReader{proxy in
                ScrollView{
                    LazyVStack(spacing:12){ForEach(displayed){r in row(r,width:bounds.size.width).id(r.id)}}.padding(.vertical,8)
                }.onChange(of:scrollTo){_,path in if let path{proxy.scrollTo(path);scrollTo=nil}}
                .overlay{
                    if rows.isEmpty{ContentUnavailableView("No saved sessions",systemImage:"chart.xyaxis.line",description:Text("Open a CSV or import a USB recording."))}
                    else if filtered && displayed.isEmpty{
                        ContentUnavailableView{Label("No matching recordings",systemImage:"magnifyingglass")} actions:{
                            Button("Clear filters"){clearFilters()}
                        }
                    }
                }
            }
            }
        }.padding(.horizontal,12).padding(.top,10).padding(.bottom,20)
        .onChange(of:focus){old,new in if let old,old==editing,new==nil{commit()}}
        .overlay(alignment:.bottom){CSVReceipt(desk:desk,route:"library")}
        .onChange(of:desk.csvReceipt?.id,initial:true){_,_ in
            guard let target=desk.libraryFocus else{return}
            clearFilters()
            if displayed.contains(where:{$0.id==target}){
                desk.libraryFocus=nil;expanded=target;scrollTo=target
            }
        }
        .onDisappear{commit();desk.libraryFocus=nil}
        .onChange(of:displayed.map(\.id)){_,ids in
            if let target=desk.libraryFocus,ids.contains(target){
                desk.libraryFocus=nil;expanded=target;scrollTo=target
            }
            selection.formIntersection(ids.filter{!locked($0)})
            if let anchor,!selection.contains(anchor){self.anchor=nil}
        }
        .onExitCommand{if editing != nil{editing=nil}else{selection=[];anchor=nil}}
        .sheet(item:$mergeRequest){request in
            MergeSheet(sources:request.sources){path in
                selection=[];anchor=nil;query="";favorites=false;sourceFilter="All";syncFilter=0
                notice="Merged \(request.sources.count) recordings. Originals kept."
                Task{
                    let r=await Task.detached{Recording(path)}.value
                    if !rows.contains(where:{$0.id==path}){cacheState.version+=1;rows.append(r)}
                    scrollTo=path
                }
            }
        }
        .confirmationDialog(targets.allSatisfy{$0.fileIssue != nil} ? "Remove from local history?" : "Delete \(targets.count) recording(s)?",isPresented:$deleting,titleVisibility:.visible){
            Button("Remove from This Mac’s History"){remove()}
            if !remoteTargets.isEmpty{
                Button("Delete from Sync and Remove Locally",role:.destructive){remove(sync:true)}
            }
            Button("Cancel",role:.cancel){}
        }message:{Text(warning)}
        .background(WindowActivity(visible:$windowVisible))
        .task(id:windowVisible){
            guard windowVisible else{return}
            while !Task.isCancelled {
                let path=activeGraphPath()
                if !path.isEmpty,let i=rows.firstIndex(where:{$0.id==path}){
                    var r=rows[i]
                    if path==info(18) && flag(15){
                        r.samples=Int(c2metric(9,0));r.charge=c2metric(9,1)
                        r.seconds=c2metric(8,0)/1000;r.energy=c2metric(8,1)
                    }else{
                        let g:Int32=path==info(16) ? 5:4
                        r.samples=Int(c2metric(g,4));r.charge=c2metric(g,0)
                        r.seconds=c2metric(g,3)/1000;r.energy=c2metric(g,1)
                    }
                    if r.samples>0 && r.samples != rows[i].samples{cacheState.version+=1;rows[i]=r}
                }
                let busy=c2busy() != 0
                if usbWorking != busy {usbWorking=busy}
                try? await Task.sleep(for:.milliseconds(300))
            }
        }
        .task(id:auditID){
            let manual=checking
            if !manual{c2action(118)}
            var force=manual
            var lastLocked=Set<String>()
            var audit=LibraryAudit()
            while !Task.isCancelled{
              if !windowVisible{try? await Task.sleep(for:.seconds(1));continue}
              let paths=UserDefaults.standard.stringArray(forKey:"C2RecentCSV") ?? []
              let visible=Set(paths)
              if rows.contains(where:{!visible.contains($0.id)}){cacheState.version+=1;rows.removeAll{!visible.contains($0.id)}}
              let active=Set([info(16),info(17),info(18)]).intersection(visible)
              let now=ProcessInfo.processInfo.systemUptime
              let checks=audit.candidates(paths,active:active,previous:lastLocked,at:now).filter{!force || !active.contains($0)}
              let allowed=selection.intersection(visible.subtracting(active))
              if selection != allowed{selection=allowed}
              if let editing,!visible.contains(editing){self.editing=nil}
              if let reference,!visible.contains(reference.id){self.reference=nil}
              if checks.isEmpty && !force{
                  lastLocked=active
                  try? await Task.sleep(for:.seconds(4));continue
              }
              let existing=Set(rows.map(\.id))
              let revisions=await Task.detached(priority:.utility){checks.map{MeterMerge.stamp($0)}}.value
              var batch=[Recording]()
              @MainActor func flush(){
                  guard !batch.isEmpty else{return}
                  let current=Set(UserDefaults.standard.stringArray(forKey:"C2RecentCSV") ?? [])
                  var updated=rows
                  var indices=Dictionary(uniqueKeysWithValues:updated.indices.map{(updated[$0].id,$0)})
                  for result in batch where current.contains(result.id){
                      if let i=indices[result.id]{updated[i]=result}
                      else{indices[result.id]=updated.count;updated.append(result)}
                  }
                  cacheState.version+=1;rows=updated;batch.removeAll()
              }
              let cache=Dictionary(uniqueKeysWithValues:rows.map{($0.id,$0.revision)})
              let origins=Dictionary(uniqueKeysWithValues:rows.map{($0.id,$0.captureBytes)})
              let retry=Set(rows.filter{$0.fileIssue != nil}.map(\.id))
              for (i,path) in checks.enumerated() where force || retry.contains(path) || (origins[path] ?? nil) != Recording.capture(path,revision:revisions[i])?.bytes || (lastLocked.contains(path) && !active.contains(path)) || !existing.contains(path) || (cache[path] ?? nil) != revisions[i]{
                if Task.isCancelled{return}
                let result=await PreviewCache.shared.read(path,revision:revisions[i],live:active.contains(path),refresh:force || retry.contains(path))
                if Task.isCancelled{return}
                batch.append(result)
                if batch.count>=32 || rows.isEmpty{flush()}
              }
              flush()
              nas.updateUnavailable(rows.filter{unavailable($0)})
              if force{
                  guard !Task.isCancelled else{return}
                  force=false;checking=false
                  let issues=rows.filter{unavailable($0)}.count
                  notice="Checked \(visible.subtracting(active).count) saved recordings. \(issues) unavailable. Active sessions skipped. No files changed."
                  if issues>0{clearFilters();sourceFilter="Unavailable"}
              }
              lastLocked=active
              try? await Task.sleep(for:.seconds(4))
            }
        }
    }
}
