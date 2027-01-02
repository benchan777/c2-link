import SwiftUI

private let liveUnits=["V","A","W","Wh","mAh","dBm"]
private let liveDigits=[4,4,3,6,3,0]
private let liveNames=["Voltage","Current","Power","Energy","Charge","Signal"]

// Owned by one synchronous canvas. Cursor position and colors never affect geometry.
private final class LiveGeometry {
    struct Key:Equatable {
        let revision:UInt64
        let size:CGSize
        let start,span,inset:Double
        let bits:Int
        let scale:LiveScale
    }
    struct Shape {let line,fill:Path;let end:CGPoint?}
    var shapes=[Int:Shape]()
    var bounds=[Int:(Double,Double)]()
    var key:Key? {
        didSet{if oldValue != key{shapes.removeAll(keepingCapacity:true);bounds.removeAll(keepingCapacity:true)}}
    }
}
// Live and recording views share cursor geometry, units and reading precision.
enum TraceCursor {
    static func rule(_ context:inout GraphicsContext,x:Double,top:Double,bottom:Double){
        var line=Path()
        line.move(to:CGPoint(x:x,y:top))
        line.addLine(to:CGPoint(x:x,y:bottom))
        context.stroke(line,with:.color(.primary.opacity(0.6)),lineWidth:1)
    }
    static func dot(_ context:inout GraphicsContext,x:Double,y:Double,color:Color,background:Color){
        let point=Path(ellipseIn:CGRect(x:x-4,y:y-4,width:8,height:8))
        context.fill(point,with:.color(color))
        context.stroke(point,with:.color(background),lineWidth:1.5)
    }
    static func tooltip(_ context:inout GraphicsContext,_ size:CGSize,_ x:Double,
                        stamp:String,rows:[Int],compact:Bool=false,value:(Int)->Double){
        let w=compact ? 92.0:196.0
        let h=compact ? 38.0:32.0+Double(rows.count)*19
        let left=compact ? (x<size.width/2 ? size.width-w:0) :
            (x+w+14<size.width ? x+12:max(0,x-w-12))
        let top=(size.height-h)/2
        let box=Path(roundedRect:CGRect(x:left,y:top,width:w,height:h),cornerRadius:compact ? 6:10)
        context.fill(box,with:.color(surface.opacity(0.96)))
        context.stroke(box,with:.color(.secondary.opacity(0.3)))
        if compact,let k=rows.first{
            let center=left+w/2
            context.draw(Text(stamp).font(.caption.monospacedDigit()),at:CGPoint(x:center,y:top+11))
            context.draw(Text(num(value(k),liveDigits[k])+" "+liveUnits[k]).font(.caption.bold().monospacedDigit()).foregroundColor(inks[k]),at:CGPoint(x:center,y:top+26))
            return
        }
        context.draw(Text(stamp).font(.caption.bold()),at:CGPoint(x:left+10,y:top+15),anchor:.leading)
        for (row,k) in rows.enumerated(){
            let v=value(k)
            let label=v.isFinite ? num(v,liveDigits[k])+" "+liveUnits[k]:"—"
            let y=top+34+Double(row)*19
            context.draw(Text(liveNames[k]).font(.caption).foregroundColor(inks[k]),at:CGPoint(x:left+10,y:y),anchor:.leading)
            context.draw(Text(label).font(.caption.monospacedDigit()).foregroundColor(inks[k]),at:CGPoint(x:left+w-10,y:y),anchor:.trailing)
        }
    }
}
struct LiveTraces:View{
    @State private var geometry=LiveGeometry()
    var inset:Double {
        if bits.nonzeroBitCount>1{return 112}
        let font=NSFont.monospacedDigitSystemFont(ofSize:NSFont.smallSystemFontSize,weight:.regular)
        let sample=bits==32 ? "−100":bits & 4 != 0 ? "−0.0001 mW":"−0.000001"
        return ceil((sample as NSString).size(withAttributes:[.font:font]).width)+10
    }
    var pointer:Double? = nil
    var refresh:Date? = nil
    var pinnedEnd:Double? = nil
    private func inspection(_ x:Double?,_ start:Double,_ span:Double,_ width:Double,_ first:Int32,_ last:Int32)->Int32?{
        guard let x, x>=inset, x<=inset+width, first<=last else{return nil}
        let time=start+(x-inset)*span/width
        var a=first,b=last
        while a<b{
            let mid=(a+b)/2
            if c2plot(mid,0,0)<time{a=mid+1}else{b=mid}
        }
        if a>first && time-c2plot(a-1,0,0)<=c2plot(a,0,0)-time{a-=1}
        let tolerance=max(span*8/width,0.55)
        guard abs(time-c2plot(a,0,0))<=tolerance else{return nil}
        return a
    }
    var bits:Int
    var seconds:Double
    var scale:LiveScale = .auto
    private func gaps(_ context:inout GraphicsContext,_ size:CGSize,_ start:Double,_ span:Double,_ width:Double,_ first:Int32,_ last:Int32)->String?{
        guard last>=max(first,1) else{return nil}
        var note:String?
        for i in max(first,1)...last{
            let kind=Int(c2plot(i,0,4))
            guard kind>=2 else{continue}
            let a=c2plot(i-1,0,0),b=c2plot(i,0,5)
            // A historical bucket can contain multiple breaks. Only annotate
            // exact boundaries so a coarse preview never invents missing time.
            guard b>a,c2plot(i,0,0)==b else{continue}
            let left=inset+width*max(0,a-start)/span,right=inset+width*(b-start)/span
            let loss=kind==4
            let rect=CGRect(x:left,y:6,width:max(1,right-left),height:max(0,size.height-34))
            context.fill(Path(rect),with:.color((loss ? Color.red:Color.orange).opacity(0.12)))
            if let x=pointer,x>left,x<right{
                let label=loss ? "Bluetooth interruption":kind==8 ? "Restored gap":"Delayed readings"
                note=label+" · "+num(b-a,3)+" s excluded\n"+clock(c2plot(i-1,0,1))+" – "+clock(c2plot(i,0,1))
            }
        }
        return note
    }
    private func clock(_ t:Double)->String{
        Date(timeIntervalSinceReferenceDate:t).formatted(date:.omitted,time:.standard)
    }
    var body:some View {
        Canvas{[inks, surface] context,size in
            _ = refresh
            let inset=self.inset
            let n=c2plotCount()
            let latest=n>0 ? c2plot(n-1,0,0):0
            let end=min(latest,pinnedEnd ?? latest)
            let span=seconds>0 ? seconds:max(1,n>0 ? end-c2plot(0,0,5):1)
            let start=end-span
            let first=c2plotBound(start,0),last=c2plotBound(end,1)-1
            let width=max(1,Double(size.width)-inset-14)
            geometry.key=LiveGeometry.Key(revision:c2plotRevision(),size:size,start:start,span:span,inset:inset,bits:bits,scale:scale)
            let gap=gaps(&context,size,start,span,width,first,last)
            let selected=gap == nil ? inspection(pointer,start,span,width,first,last):nil
            let cross=selected.map{inset+width*(c2plot($0,0,0)-start)/span} ?? 0
            if selected != nil{
                TraceCursor.rule(&context,x:cross,top:5,bottom:size.height-27)
            }
            let lanes=max(1,bits.nonzeroBitCount)
            let height=(Double(size.height)-22)/Double(lanes)
            var lane=0
            for k in 0..<6 where bits & (1<<k) != 0 {
                let channel=Int32(k)
                let y=height*Double(lane)+9,h=max(1,height-18)
                lane+=1
                var low=Double.infinity,high = -Double.infinity
                if let saved=geometry.bounds[k]{(low,high)=saved}else{
                    for i in first..<(last+1){
                        let l=c2plot(i,channel,2),u=c2plot(i,channel,3)
                        if l.isFinite && u.isFinite{low=min(low,l);high=max(high,u)}
                    }
                    geometry.bounds[k]=(low,high)
                }
                if k==5 && !low.isFinite{
                    context.draw(Text("Waiting for signal readings").foregroundColor(.secondary),at:CGPoint(x:size.width/2,y:y+h/2))
                    continue
                }
                let axis=scale.bounds(low,high,channel:k)
                low=axis.low;high=axis.high
                let step=axis.step
                let milli=k==2 && max(abs(high),abs(low))<1
                func level(_ v:Double)->Double{y+h*(high-v)/(high-low)}
                let steps=lanes==1 ? max(1,Int(((high-low)/step).rounded())):1
                for tick in 0...steps{
                    let v=low+(high-low)*Double(tick)/Double(steps)
                    let z=level(v)
                    var line=Path()
                    line.move(to:CGPoint(x:inset,y:z));line.addLine(to:CGPoint(x:inset+width,y:z))
                    context.stroke(line,with:.color(plotGridInk),style:plotGridStyle)
                    let label=abs(v)<step*1e-7 ? "0":milli ? String(format:"%.4g mW",v*1000):String(format:"%.6g",v)
                    context.draw(Text(label).font(.caption.monospacedDigit()).foregroundColor(.secondary),at:CGPoint(x:inset-7,y:z),anchor:.trailing)
                }
                if lanes>1 {
                    let v=last>=first ? c2plot(last,channel,6):Double.nan
                    let label=liveNames[k]+" ("+liveUnits[k]+")"
                    let point=CGPoint(x:inset-7,y:y+h/2)
                    context.draw(Text(label).font(.caption.bold()).foregroundColor(inks[k]),
                        at:CGPoint(x:point.x,y:point.y-8),anchor:.trailing)
                    context.draw(Text(v.isFinite ? num(v,liveDigits[k]):"—").font(.callout.bold().monospacedDigit()).foregroundColor(inks[k]),
                        at:CGPoint(x:point.x,y:point.y+8),anchor:.trailing)
                }
                let shape:LiveGeometry.Shape
                if let saved=geometry.shapes[k]{shape=saved}else{
                    var path=Path(),band=Path()
                    var previousPoint:CGPoint?
                    for i in first..<(last+1){
                        let x=inset+width*(c2plot(i,channel,0)-start)/span
                        let reading=c2plot(i,channel,6)
                        guard reading.isFinite else{previousPoint=nil;continue}
                        let pt=CGPoint(x:x,y:level(reading))
                        if let prev=previousPoint,c2plot(i,channel,4)==0{
                            band.move(to:prev);band.addLine(to:pt)
                            band.addLine(to:CGPoint(x:x,y:level(max(low,min(0,high)))));band.addLine(to:CGPoint(x:prev.x,y:level(max(low,min(0,high)))))
                            band.closeSubpath()
                        }
                        if previousPoint==nil || c2plot(i,channel,4)>0{path.move(to:pt)}else{path.addLine(to:pt)}
                        if c2plot(i,channel,5)<c2plot(i,channel,0){
                            path.move(to:CGPoint(x:x,y:level(c2plot(i,channel,2))))
                            path.addLine(to:CGPoint(x:x,y:level(c2plot(i,channel,3))))
                            path.move(to:pt)
                        }
                        previousPoint=pt
                    }
                    shape=LiveGeometry.Shape(line:path,fill:band,end:previousPoint)
                    geometry.shapes[k]=shape
                }
                context.fill(shape.fill,with:.linearGradient(Gradient(colors:[inks[k].opacity(0.19),inks[k].opacity(0.015)]),startPoint:CGPoint(x:0,y:y),endPoint:CGPoint(x:0,y:y+h)))
                if let p=shape.end{
                    context.fill(Path(ellipseIn:CGRect(x:p.x-3,y:p.y-3,width:6,height:6)),with:.color(inks[k]))
                }
                context.stroke(shape.line,with:.color(inks[k]),lineWidth:1.7)
                if let selected{
                    let v=c2plot(selected,channel,6)
                    if v.isFinite{
                        TraceCursor.dot(&context,x:cross,y:level(v),color:inks[k],background:surface)
                    }
                }
            }
            if first<=last{
                if let gap{
                    let box=CGRect(x:max(inset,min((pointer ?? inset)-145,size.width-304)),y:12,width:296,height:54)
                    context.fill(Path(roundedRect:box,cornerRadius:9),with:.color(surface.opacity(0.97)))
                    context.draw(Text(gap).font(.callout.monospacedDigit()),at:CGPoint(x:box.midX,y:box.midY))
                }
                if let selected{
                    let stamp=Date(timeIntervalSinceReferenceDate:c2plot(selected,0,1)).formatted(.dateTime.hour().minute().second().secondFraction(.fractional(3)))
                    let rows=(0..<6).filter{bits & (1<<$0) != 0}
                    TraceCursor.tooltip(&context,CGSize(width:size.width,height:size.height-22),cross,stamp:stamp,rows:rows){
                        c2plot(selected,Int32($0),6)
                    }
                }
                for tick in 0...4{
                    let t=start+span*Double(tick)/4
                    let j=min(last,max(first,c2plotBound(t,0)))
                    let stamp=c2plot(j,0,1)+t-c2plot(j,0,0)
                    context.draw(Text(clock(stamp)).font(.caption.monospacedDigit()).foregroundColor(.secondary),at:CGPoint(x:inset+width*Double(tick)/4,y:size.height-7),anchor:tick==4 ? .trailing:tick==0 ? .leading:.center)
                }
            }else{
                context.draw(Text(n>0 ? "No readings in this interval":"Waiting for readings").foregroundColor(.secondary),at:CGPoint(x:size.width/2,y:size.height/2))
            }
        }.accessibilityLabel("Session measurements over the selected time range")
    }
}
private struct MonitorIconStyle:ButtonStyle {
    @Environment(\.isEnabled) private var enabled
    func makeBody(configuration:Configuration)->some View {
        configuration.label
            .font(.system(size:13,weight:.semibold))
            .frame(width:38,height:24)
            .foregroundStyle(enabled ? actionInk : Color.primary.opacity(0.65))
            .background(actionInk.opacity(configuration.isPressed ? 0.18:0.08),in:RoundedRectangle(cornerRadius:6))
            .contentShape(Rectangle())
    }
}

func receivedRateText(compact:Bool=false)->String{
    rateDescription(c2metric(7,3),paused:flag(0),live:flag(13),status:info(20),compact:compact)
}

struct RatePicker:View{
    var compact = false
    private let choices=["1","2","3.33","5","10"]
    var body:some View{
        TimelineView(.periodic(from:.now,by:1)){_ in
            let rate=Int(c2rate())
            Menu{
                ForEach(choices.indices,id:\.self){i in
                    Button{c2action(Int32(i+110))}label:{
                        let label=choices[i]+" SPS · "+String([1000,500,300,200,100][i])+" ms"
                        if rate==i{Label(label,systemImage:"checkmark")}
                        else{Text(label)}
                    }
                }
            }label:{Text(choices.indices.contains(rate) ? choices[rate]+" SPS":"—")}
            .menuStyle(.button).menuIndicator(.hidden).buttonStyle(SettingMenuStyle(width:compact ? 88:116))
            .accessibilityLabel("Bluetooth sample rate")
            .accessibilityValue(choices.indices.contains(rate) ? choices[rate]+" samples per second":"Unavailable")
            .help("Bluetooth sample rate")
        }
    }
}
struct MeterCommands:View{
    var connected:()->Void = {}
    var body:some View{
        ForEach(0..<Int(c2flag(4)),id:\.self){i in
            HStack{
                let parts=info(Int32(i+100)).components(separatedBy:" · ")
                Label(parts.count>1 ? parts.dropLast().joined(separator:" · "):parts[0],systemImage:"cable.connector")
                Spacer()
                if parts.count>1{Text(parts.last ?? "").monospacedDigit().foregroundStyle(TileInk.secondary)}
                Button("Connect"){c2select(Int32(i));c2action(104);connected()}.disabled(!flag(3))
            }
        }
    }
}
struct GraphTimeRanges:View {
    let seconds:Double
    let choose:(Double)->Void
    var body:some View{
        HStack(spacing:2){
            ForEach([60.0,300,900,0],id:\.self){duration in
                let selected=seconds==duration
                Button{
                    choose(duration)
                }label:{
                    Text(duration==0 ? "All":"\(Int(duration/60)) min")
                        .font(.system(size:12,weight:.semibold)).frame(width:54,height:24)
                        .foregroundStyle(selected ? Color.black:Color.primary)
                        .background(selected ? selectionInk:.clear,in:Capsule())
                        .contentShape(Capsule())
                }.buttonStyle(.plain).accessibilityAddTraits(selected ? .isSelected:[])
            }
        }.padding(3).glassCapsule().fixedSize()
    }
}

struct GraphMeasurementLabel:View{
    let title:String
    var body:some View{
            HStack{Text(title).bold();Spacer(minLength:10);Image(systemName:"chevron.down").font(.caption)}
                .foregroundStyle(actionInk).padding(.horizontal,12).frame(minWidth:116,minHeight:24)
                .background(actionInk.opacity(0.08),in:RoundedRectangle(cornerRadius:6))
    }
}

struct MonitorPage:View{
    @EnvironmentObject private var desk:Desk
    @ObservedObject private var km=KMModel.shared
    @AppStorage("liveScale") var scale:LiveScale = .auto
    @AppStorage("fitBluetoothSignal") private var fitSignal=false
    @AppStorage("liveGraphInspected") private var inspected=false
    private var graphScale:LiveScale{bits==32 ? (fitSignal ? .detail:.auto):scale}
    @AppStorage("liveChannels") private var storedChannels=4
    private var bits:Int{LiveMeasurement.supported(storedChannels)}
    @AppStorage("Threshold") private var threshold=0.1
    private var waiting:Bool{flag(14) && info(21)=="Waiting for activity"}
    @State var reset=false
    @State private var resetEpoch:UInt32=0
    @State private var showSignals=false
    @AppStorage("showPD") var details=false
    @AppStorage("showSampling") var statistics=false
    @AppStorage("showElectricalStatistics") private var electrical=false
    @AppStorage("showCurve") var curve=true
    @AppStorage("liveRange") var seconds=60.0
    @State private var heldFraction:Double?
    @State private var visible=true
    @State private var refreshInterval:Double=0.25
    @State private var pointer:Double?
    @State private var inspecting:Double?
    @State private var pinned:Double?
    @State private var zoomSpan:Double?
    @State private var origin:Double?
    @AppStorage("monitorExpanded") private var expanded=false
    @State private var gapHelp=false
    private var earliest:Double{c2plotCount()>0 ? c2plot(0,0,5):0}
    private var latest:Double{c2plotCount()>0 ? c2plot(c2plotCount()-1,0,0):0}
    private var endpoint:Double?{pinned ?? inspecting}
    private var span:Double{zoomSpan ?? (seconds>0 ? seconds:max(1,(endpoint ?? latest)-earliest))}
    private func follow(){
        c2plotHold(0)
        heldFraction=nil;pinned=nil;zoomSpan=nil;origin=nil;inspecting=nil;pointer=nil
    }
    private func pan(to proposed:Double, width:Double){
        guard c2plotCount()>0 else{return}
        c2plotHold(1);heldFraction=nil;pointer=nil
        pinned=min(latest,max(earliest+width,proposed))
        zoomSpan=width
        seconds=width
    }
    private func navigate(_ event:NSEvent,_ anchor:Double,_ width:Double){
        guard c2plotCount()>1 else{return}
        let x=event.scrollingDeltaX,y=event.scrollingDeltaY
        guard x.isFinite,y.isFinite,x != 0 || y != 0 else{return}
        let old=span,end=endpoint ?? latest
        if abs(x)>abs(y){
            pan(to:end-x*(event.hasPreciseScrollingDeltas ? 1:18)*old/width,width:old)
        }else{
            let d=y*(event.hasPreciseScrollingDeltas ? 0.012:0.18)
            let next=min(max(900,latest-earliest),max(2,old*exp(-min(0.8,max(-0.8,d)))))
            pan(to:end+(1-anchor)*(next-old),width:next)
        }
    }
    private func interactiveGraph(_ date:Date)->some View{
        GeometryReader{geo in
            let inset=LiveTraces(bits:bits,seconds:span,scale:graphScale).inset
            let width=max(1,geo.size.width-inset-14)
            let cursor=heldFraction.map{inset+width*$0} ?? pointer
            LiveTraces(pointer:cursor,refresh:date,pinnedEnd:endpoint,bits:bits,seconds:span,scale:graphScale)
                .contentShape(Rectangle())
                .onTapGesture(count:2){follow()}
                .onTapGesture{p in
                    guard p.x>=inset,p.x<=inset+width,c2plotCount()>0 else{return}
                    heldFraction=heldFraction==nil ? (p.x-inset)/width:nil
                    pointer=p.x
                    if heldFraction != nil{c2plotHold(1);inspecting=endpoint ?? latest}else{follow()}
                }
                .onContinuousHover{phase in
                    guard heldFraction==nil else{return}
                    switch phase{
                    case .active(let p):
                        if p.x>=inset && p.x<=inset+width && c2plotCount()>0 {
                            if !inspected{inspected=true}
                            // Hover tracks live data until a click pins the window.
                            pointer=p.x
                        }else{pointer=nil;inspecting=nil}
                    case .ended:pointer=nil;inspecting=nil
                    }
                }
                .gesture(DragGesture(minimumDistance:4).onChanged{v in
                    let start=origin ?? endpoint ?? latest
                    origin=start
                    pan(to:start-v.translation.width*span/width,width:span)
                }.onEnded{_ in origin=nil})
                .overlay {
                    PlotWheel(scroll:navigate).padding(.leading,inset).padding(.trailing,14).padding(.bottom,22)
                }
                .help("Hover to inspect. Click to hold or release. Scroll to zoom. Drag or scroll sideways to pan. Double-click to return to live.")
        }
    }
    func summary(_ title:String,_ value:String,_ ink:Color)->some View{
        VStack(alignment:.leading,spacing:5){
            MetricLabel(title,ink)
            Text(value).font(.headline).foregroundStyle(metricInk(ink)).lineLimit(1).minimumScaleFactor(0.75)
        }.frame(maxWidth:.infinity,alignment:.leading)
    }
    private func pd(_ i:Int32)->String{c2live() != 0 ? info(i):"—"}
    @AppStorage("showDiagnostics") private var diagnostics=false
    @AppStorage("showSummary") private var showSummary=true
    private var instrument:some View{
        let contract=PowerContract(fields:(10...15).map{pd(Int32($0))})
        let available=contract.fields.contains{!$0.isEmpty && $0 != "—"}
        let details=flag(13) && (available ? self.details:showSignals)
        return VStack(alignment:.leading,spacing:10){
            HStack(spacing:10){
                Button{if available{self.details.toggle()}else{showSignals.toggle()}}label:{
                    HStack(spacing:8){
                        Image(systemName:details ? "chevron.down":"chevron.right").frame(width:16)
                        Label("Alientek C2 Pro",systemImage:"cable.connector").font(.headline).foregroundStyle(headingInk)
                        Divider().frame(height:14)
                        Text(!available ? (flag(13) ? "No PD contract":"Bluetooth offline"):details || contract.summary.isEmpty ? "USB Power Delivery":contract.summary).lineLimit(1)
                    }.contentShape(Rectangle())
                }.buttonStyle(.plain).disabled(!flag(13)).help("Show or hide USB Power Delivery")
                Spacer()
                MeterImportButton()
            }
            if details{
                Divider()
                if available{HStack{
                    summary("Protocol",contract.standard,readingInk)
                    summary("Reported PD power",contract.reported,readingInk)
                    summary("Negotiated limit",contract.limit.map{String(format:"%.6g W",$0)} ?? "—",Ink.input)
                        .help("Fixed profile voltage × current. Live power is measured separately.")
                    summary("PD voltage",contract.voltage,Ink.voltage)
                    summary("PD current",contract.current,Ink.current)
                    summary("Source",contract.source,.primary)
                    summary("Profile",contract.profile,.primary)
                }.monospacedDigit()}
                DisclosureGroup("Advanced diagnostics",isExpanded:$diagnostics){
                    if available{
                        let raw=contract.fields.joined(separator:"  ·  ")
                        HStack{
                            Text("Raw PD data").bold()
                            Text(raw).foregroundStyle(TileInk.secondary).textSelection(.enabled)
                            Spacer()
                            Button("Copy",systemImage:"doc.on.doc"){
                                NSPasteboard.general.clearContents()
                                NSPasteboard.general.setString(raw,forType:.string)
                            }.controlSize(.small)
                        }
                    }
                    HStack{
                        ForEach(0..<4,id:\.self){i in
                            let v=c2live() != 0 ? value(c2metric(6,Int32(i)),3,"V"):"—"
                            summary(["D+","D−","CC1","CC2"][i],v,Ink.voltage)
                        }
                    }.monospacedDigit()
                }
            }
        }.card(tint:actionInk,verticalPadding:10)
    }
    var timeRanges:some View{
        GraphTimeRanges(seconds:seconds){seconds=$0;follow()}
    }
    private func choices(_ keys:[Int])->some View{
        ForEach(keys,id:\.self){key in
            Button{storedChannels=key}label:{
                let title=LiveMeasurement.titles[key] ?? ""
                if bits==key{Label(title,systemImage:"checkmark")}else{Text(title)}
            }
        }
    }
    var measurement:some View{
        Menu{
            Section("Measurements"){choices([4,8,1,2])}
            Section("Combined"){choices([12,3,5,6,7])}
            Section("Diagnostics"){choices([32])}
        }label:{
            GraphMeasurementLabel(title:LiveMeasurement.titles[bits] ?? "Power (W)")
        }.menuStyle(.button).buttonStyle(.plain).menuIndicator(.hidden).fixedSize().help("Choose measurements")
    }
    @ViewBuilder private var recordingControl:some View{
        if flag(13) || flag(15) || flag(1) || flag(16) || flag(0){
            HStack(spacing:5){
                Circle().fill(flag(16) ? Color.red:flag(0) || !flag(13) ? Color.orange:flag(15) || flag(1) ? Ink.efficiency:Color.secondary).frame(width:7,height:7)
                Text(flag(16) ? "Save failed":info(21))
                if flag(15) || flag(1){Text(String(clockText(flag(1) ? c2metric(5,3):c2metric(8,0)).prefix(8))).monospacedDigit()}
            }.fixedSize().help(waiting ? "Activity threshold · "+thresholdText(threshold):info(19))
            .accessibilityHint(waiting ? "Activity threshold "+thresholdText(threshold):"")
        }
    }
    private var rangePicker:some View{
        Picker("Time range",selection:Binding(get:{seconds},set:{seconds=$0;follow()})){
            ForEach([15.0,30,60,300,900,0],id:\.self){t in
                Text(t==0 ? "All":t<60 ? "\(Int(t)) seconds":"\(Int(t/60)) min").tag(t)
            }
        }
    }
    private var options:some View{
        MoreActions(title:"Graph options"){
            if bits==32{
                Toggle("Fit Signal",isOn:$fitSignal)
            }else{
            Picker("Y-axis scale · "+scale.rawValue,selection:$scale){
                ForEach(LiveScale.allCases,id:\.self){mode in Text(mode.rawValue).tag(mode)}
            }
            }
            Divider()
            rangePicker
            if UserDefaults.standard.bool(forKey:"AdvancedRecording"){
                Button("Export graph…",systemImage:"square.and.arrow.up"){exportPNG(LiveTraces(pinnedEnd:endpoint,bits:bits,seconds:span,scale:graphScale).padding(),size:CGSize(width:1120,height:480))}
            }
        }
    }
    var actions:some View{
        HStack(spacing:8){
            let held=pinned != nil || heldFraction != nil
            if held || !inspected || pointer != nil {
            ZStack{
                Button("Return to live"){follow()}.buttonStyle(.borderedProminent)
                    .help("The graph is held. Return to the latest readings without changing recording.")
                    .opacity(held ? 1:0).disabled(!held).accessibilityHidden(!held)
                if !held && c2plotCount()>0{
                    Text(pointer == nil ? "Hover to inspect":"Click to hold")
                        .font(.caption).foregroundStyle(TileInk.secondary)
                }
            }
            }
            if !activeGraphPath().isEmpty {
                Button("Open recording graph",systemImage:"chart.xyaxis.line"){desk.showRecording(activeGraphPath())}
                    .labelStyle(.iconOnly).buttonStyle(MonitorIconStyle()).help("Open the recording in a separate live window")
            }
            Button(flag(16) ? "Retry save and reset":"Save and reset session",systemImage:"arrow.counterclockwise"){
                resetEpoch=c2plotEpoch();reset=true
            }.labelStyle(.iconOnly).buttonStyle(MonitorIconStyle()).help("Save and Reset finishes the session and clears the graph and totals. The meter stays connected.").disabled(flag(1) || (!flag(6) && !flag(16)))
            Button(expanded ? "Restore graph":"Expand graph",systemImage:expanded ? "arrow.down.right.and.arrow.up.left":"arrow.up.left.and.arrow.down.right"){
                expanded.toggle();curve=true
            }.labelStyle(.iconOnly).buttonStyle(MonitorIconStyle()).help(expanded ? "Restore dashboard":"Expand graph")
            options.disabled(c2plotCount()==0 && !flag(13))
        }.fixedSize()
    }
    var graphTitle:some View{
        HStack(spacing:10){
            Button(curve ? "Collapse graph":"Show graph",systemImage:curve ? "chevron.down":"chevron.right"){curve.toggle();expanded=false;follow()}.labelStyle(.iconOnly).buttonStyle(.plain)
            measurement
            if bits==32{
                Toggle("Fit Signal",isOn:$fitSignal).toggleStyle(.button).controlSize(.small)
                    .help("Fit the scale to visible Bluetooth readings. Turn off for the fixed signal range.")
            }
            if c2plotCount()>0 && ![0.0,60,300,900].contains(seconds){Text(num(seconds,seconds.rounded()==seconds ? 0:1)+" s").monospacedDigit().font(.caption)}
        }.fixedSize()
    }
    func curvePanel(_ date:Date,_ height:Double)->some View{
        VStack(alignment:.leading,spacing:10){
            if !curve{
                HStack{
                    Button("Live graph",systemImage:"chevron.right"){curve=true}.buttonStyle(.plain).bold()
                    Spacer()
                    recordingControl
                }
            }else{
            ViewThatFits(in:.horizontal){
                HStack(spacing:10){graphTitle;Spacer(minLength:4);actions;recordingControl;timeRanges.disabled(c2plotCount()==0)}
                HStack(spacing:8){graphTitle;Spacer(minLength:4);actions;recordingControl}
                VStack{HStack{measurement;Spacer();actions};recordingControl}
            }
                let empty=c2plotCount()==0 && !flag(13)
                Group{
                    if empty{
                        VStack(spacing:8){
                            if !km.routes.isEmpty{
                                Text("KM003C connected via USB").bold()
                                Text("Live monitoring requires a C2 Pro.").foregroundStyle(TileInk.secondary)
                                MeterImportButton()
                            }else if flag(12) || flag(2) || flag(19){
                                Text(info(20)).font(.headline)
                                Text("Live readings will appear here once the meter connects.").foregroundStyle(TileInk.secondary)
                            }else{
                                Label("Connect a C2 Pro over Bluetooth",systemImage:"antenna.radiowaves.left.and.right").font(.headline)
                                Text(!flag(3) ? "Enable Bluetooth to start monitoring." : desk.usb ? "USB imports saved recordings. Bluetooth provides live readings." : "Keep the meter nearby with Bluetooth enabled.").foregroundStyle(TileInk.secondary)
                                if flag(3){
                                    let saved=UserDefaults.standard.string(forKey:"LastWorkingMeter") != nil
                                    Button(saved ? "Connect":"Scan for meters"){desk.go(saved ? 119:103)}.buttonStyle(.borderedProminent)
                                }
                            }
                        }.frame(maxWidth:.infinity,maxHeight:.infinity)
                    }else{interactiveGraph(date)}
                }
                    .frame(height:MonitorLayout.plotHeight(height,expanded:expanded,empty:empty,
                        multiple:bits.nonzeroBitCount>1,details:details,diagnostics:diagnostics,
                        summary:showSummary,sampling:statistics,electrical:electrical))
            }
        }.card()
    }
    func value(_ x:Double,_ places:Int,_ unit:String)->String{
        x.isFinite ? number(x,places)+" "+unit:"—"
    }
    var liveAverage:some View{
        VStack(alignment:.leading,spacing:9){
            Text("Live · 5 s average").font(.headline).foregroundStyle(headingInk)
            HStack{
                summary("Power",value(c2metric(7,2),3,"W"),readingInk)
                summary("Voltage",value(c2metric(7,0),4,"V"),Ink.voltage)
                summary("Current",value(c2metric(7,1),4,"A"),Ink.current)
            }
        }.monospacedDigit().card(verticalPadding:12).help("Time-weighted averages over up to five seconds of continuous readings.")
    }
    var sessionTotals:some View{
        let duration=c2metric(4,2),energy=c2metric(4,1)
        return VStack(alignment:.leading,spacing:10){
            HStack{
                Text("Session totals").font(.headline).foregroundStyle(headingInk)
                Spacer()
                if c2metric(7,4).isFinite{
                    Label(c2metric(7,5)>0 ? "Gaps excluded":"No gaps recorded",systemImage:c2metric(7,5)>0 ? "exclamationmark.circle":"checkmark.circle")
                        .font(.callout).foregroundStyle(c2metric(7,5)>0 ? Ink.loss:Ink.efficiency)
                }
            }
            HStack{
                summary("Energy",flag(6) ? value(energy,6,"Wh"):"—",Ink.energy)
                summary("Active avg power",duration>0 ? value(3600*energy/duration,3,"W"):"—",readingInk).help("Time-weighted over active readings")
                summary("Peak power",value(c2metric(3,2),3,"W"),Ink.loss)
                summary("Coverage",value(c2metric(7,4),2,"%"),c2metric(7,5)>0 ? Ink.loss:Ink.efficiency)
            }
            Divider()
            HStack{
                summary("Active",clockText(duration*1000),.primary)
                summary("Elapsed",clockText(c2metric(4,3)),.primary)
                summary("Excluded",clockText(c2metric(7,5)*1000),readingInk)
                summary("Estimated energy","None",.secondary)
                if c2metric(7,8)>0{summary("Bluetooth interruptions",clockText(c2metric(7,8)*1000),Ink.input)}
                if c2metric(7,5)>c2metric(7,8){summary("Other gaps",clockText(max(0,c2metric(7,5)-c2metric(7,8))*1000),Ink.loss)}
                Button("About timing",systemImage:"info.circle"){gapHelp.toggle()}
                    .labelStyle(.iconOnly).buttonStyle(.plain).help("How timing and coverage work")
                    .popover(isPresented:$gapHelp){
                        Text("Coverage is active time divided by active plus excluded time. Manual pauses are omitted. Intervals over 1.5 seconds and connection breaks add no Wh or charge. The app does not estimate missing energy, so lower coverage can understate the total. Excluded time includes Bluetooth interruptions and updates when readings resume.")
                            .frame(width:280,alignment:.leading).fixedSize(horizontal:false,vertical:true).padding()
                    }
            }
        }.monospacedDigit().card(verticalPadding:12)
    }
    var sampling:some View{
        HStack{
            summary("Requested",value(c2metric(7,9),2,"SPS"),.primary)
            summary("Received · 5 s",receivedRateText(compact:true),readingInk)
            summary("Samples",num(c2metric(4,4),0),.primary)
            summary("Excluded intervals",num(c2metric(7,6),0),Ink.loss)
            summary("Link losses",num(c2metric(7,7),0),Ink.input)
        }.font(.callout).monospacedDigit().help("Each excluded interval between readings counts once, regardless of the number of missing samples.")
    }
    private var electricalTable:some View{
        Grid(alignment:.trailing,horizontalSpacing:24,verticalSpacing:8){
            GridRow{
                Text("Measurement").gridColumnAlignment(.leading)
                Text("Minimum")
                Text("Sample mean").help("Arithmetic mean of recorded samples")
                Text("Maximum")
            }.foregroundStyle(TileInk.secondary)
            Divider()
            ForEach(0..<3,id:\.self){k in
                GridRow{
                    Text(channels[k]).foregroundStyle(inks[k])
                    ForEach(1...3,id:\.self){i in
                        Text(value(c2metric(Int32(i),Int32(k)),k==2 ? 3:4,units[k]))
                            .frame(maxWidth:.infinity,alignment:.trailing)
                    }
                }
            }
        }.monospacedDigit()
    }
    func totals(_ g:Int32,_ label:String)->some View{
        GridRow{
            Text(label).fontWeight(.medium)
            Text(num(c2metric(g,1),6)+" Wh")
            Text(String(clockText(c2metric(g,2)*1000).prefix(8)))
            Text(clockText(c2metric(g,3)))
            Text(num(c2metric(g,4),0))
        }
    }
    var body:some View{
        GeometryReader{geo in
            ScrollView{
                WindowActivity(visible:$visible).frame(width:0,height:0)
                TimelineView(.animation(minimumInterval:refreshInterval,paused:!visible)){ctx in
                    let recording=flag(1)
                    let cadence:Double=recording || flag(15) || (flag(13) && !waiting) ? 0.25:1
                    VStack(alignment:.leading,spacing:16){
                        let fresh=c2live() != 0
                        if !flag(2) && !flag(19) && (flag(12) || flag(4)){
                            VStack(alignment:.leading,spacing:10){
                                if flag(4){MeterCommands()}
                                if flag(12){Label("Scanning for C2 Pro",systemImage:"dot.radiowaves.left.and.right").foregroundStyle(TileInk.secondary)}
                            }.card(verticalPadding:12)
                        }
                        let meters=MeterPresentation(c2:c2usb() != 0,km:!km.routes.isEmpty)
                        if meters.showImports(bluetoothBusy:flag(13) || flag(2) || flag(12) || flag(19),
                                              hasSession:recording || flag(6) || c2plotCount()>0) {
                            ForEach(meters.connected,id:\.self){meter in
                                MeterOverview(meter:meter)
                            }
                            HStack{
                                Text("Import saved recordings to view graphs and export data. The originals stay on the meter.")
                                    .foregroundStyle(TileInk.secondary)
                                Spacer()
                                Button("View recordings"){desk.go(2)}
                            }
                            HStack{
                                Label("Live monitoring requires a C2 Pro over Bluetooth.",systemImage:"waveform.path.ecg")
                                Spacer()
                                Button("Connect C2 Pro"){desk.go(UserDefaults.standard.string(forKey:"LastWorkingMeter")==nil ? 103:119)}.disabled(!flag(3))
                            }.card(verticalPadding:12)
                        }else{
                        if !expanded {
                            MeterMetricStrip(watts:fresh ? c2metric(0,2):nil,wh:flag(6) ? c2metric(4,1):nil,volts:fresh ? c2metric(0,0):nil,amps:fresh ? c2metric(0,1):nil)
                        }
                        if !expanded && (km.routes.isEmpty || flag(13) || c2usb() != 0){instrument}
                        curvePanel(ctx.date,geo.size.height)
                            .onDisappear{follow()}
                            .onChange(of:bits){_,_ in follow()}
                            .onChange(of:expanded){_,_ in follow()}
                            .onChange(of:c2plotEpoch()){_,_ in follow()}
                        }
                        if !expanded {
                            if flag(16){Text(info(19)).foregroundStyle(flag(16) ? Color.orange : actionInk).monospacedDigit()}
                            if !info(6).isEmpty{Text(info(6)).foregroundStyle(TileInk.secondary)}
                            if flag(6) || recording || flag(16) || c2metric(5,4)>0 {
                            VStack(alignment:.leading,spacing:12){
                                Button{
                                    showSummary.toggle()
                                }label:{
                                    HStack{
                                        Image(systemName:showSummary ? "chevron.down":"chevron.right")
                                        Text("Session summary").font(.system(size:15,weight:.bold))
                                        Spacer()
                                    }.contentShape(Rectangle())
                                }.buttonStyle(.plain)
                                if showSummary{
                                liveAverage
                                sessionTotals
                                DisclosureGroup("Sampling",isExpanded:$statistics){
                                    VStack(alignment:.leading,spacing:10){

                                        sampling
                                        Divider()
                                        DisclosureGroup("Advanced electrical statistics",isExpanded:$electrical){
                                        VStack(alignment:.leading,spacing:8){
                                        let amps=c2metric(0,1)
                                        let resistance=fresh && amps != 0 ? c2metric(0,0)/amps:Double.nan
                                        Text("Resistance  "+(resistance.isFinite ? value(resistance,4,"Ω"):"—"))
                                        if recording || c2metric(5,4)>0{
                                        Grid(alignment:.leading,horizontalSpacing:18,verticalSpacing:6){
                                            GridRow{ForEach(["","Energy","Active","Elapsed","Samples"],id:\.self){Text($0).foregroundStyle(TileInk.secondary)}}
                                            totals(5,recording ? "Recording":"Last CSV")
                                        }.monospacedDigit()
                                        }
                                        electricalTable
                                        }.frame(maxWidth:.infinity,alignment:.leading).padding(.top,6)
                                        }
                                    }.padding(.top,6)
                                }.tint(actionInk).card(verticalPadding:12)
                                }
                            }.card()
                            }
                        }
                    }.padding(.horizontal,12).padding(.top,10).padding(.bottom,20)
                    .onChange(of:cadence,initial:true){_,value in refreshInterval=value}
                }
            }
        }
        .alert("Save and reset session?",isPresented:$reset){
            Button("Cancel",role:.cancel){}
            Button("Save and Reset"){if resetEpoch==c2plotEpoch(){c2action(106)}}
        }message:{Text("Finish the current recording and clear the graph and totals. Unconfirmed activity and pending idle time may be omitted. Monitoring continues on the same connection.")}
    }
}
