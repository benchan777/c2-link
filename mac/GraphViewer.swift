import SwiftUI
import AppKit

// Track ordinary movement independently of SwiftUI drag recognition.
// Only wheel events participate in hit testing, leaving clicks and gestures to SwiftUI.
struct PlotWheel: NSViewRepresentable {
    var inspect: ((Double?) -> Void)? = nil
    var scroll: (NSEvent, Double, Double) -> Void

    final class Receiver: NSView {
        var deliver: ((NSEvent, Double, Double) -> Void)?

        var inspect: ((Double?) -> Void)?
        private var tracking: NSTrackingArea?

        override func updateTrackingAreas() {
            super.updateTrackingAreas()
            if let tracking { removeTrackingArea(tracking) }
            tracking = nil
            guard inspect != nil else { return }
            let area = NSTrackingArea(rect: .zero,
                options: [.activeInKeyWindow, .inVisibleRect, .mouseEnteredAndExited, .mouseMoved],
                owner: self, userInfo: nil)
            addTrackingArea(area)
            tracking = area
        }

        override func mouseEntered(with event: NSEvent) { mouseMoved(with: event) }
        override func mouseExited(with event: NSEvent) { inspect?(nil) }
        override func mouseMoved(with event: NSEvent) {
            let point = convert(event.locationInWindow, from: nil)
            guard let window, window === event.window, window.isKeyWindow,
                  bounds.width > 0, visibleRect.contains(point) else {
                inspect?(nil)
                return
            }
            inspect?((point.x - bounds.minX) / bounds.width)
        }

        override func hitTest(_ point: NSPoint) -> NSView? {
            guard NSApp.currentEvent?.type == .scrollWheel else { return nil }
            return super.hitTest(point)
        }

        override func scrollWheel(with event: NSEvent) {
            let point = convert(event.locationInWindow, from: nil)
            guard let window = self.window, window === event.window, window.isKeyWindow,
                  bounds.width > 0, visibleRect.contains(point), let deliver else {
                super.scrollWheel(with: event)
                return
            }
            deliver(event, (point.x - bounds.minX) / bounds.width, bounds.width)
        }
    }

    func makeNSView(context: Context) -> Receiver { Receiver(frame: .zero) }
    func updateNSView(_ view: Receiver, context: Context) {
        let changed = (view.inspect == nil) != (inspect == nil)
        view.deliver = scroll
        view.inspect = inspect
        if changed { view.updateTrackingAreas() }
    }
}

final class Snapshot:@unchecked Sendable {
    let ptr:UnsafeMutableRawPointer
    let count:Int
    let start:Double
    let duration:Double
    let title:String
    let date:String
    let meter:String,csv:ViewerCSV
    let total:C2Totals
    static func timestamp(_ path:String,_ modified:String)->String{
        if !path.isEmpty,let capture=Recording.capture(path,revision:MeterMerge.stamp(path)),capture.start>0{
            let start=Date(timeIntervalSince1970:Double(capture.start)/1000)
            if capture.kind=="KM003C"{return "Imported "+start.formatted()}
            return (capture.estimated ? "Estimated start ":"Started ")+start.formatted()
        }
        return modified.isEmpty ? "" : "CSV modified "+modified
    }
    init(_ handle:UnsafeMutableRawPointer,km:Bool=false,meterTitle:String="KM003C · USB",imported:String="",metadata:(String,String,String,ViewerCSV)?=nil){
        let stats=c2totals(handle,0,Int32(c2count(handle))-1)
        func resolved(_ path:String)->String{
            guard !path.isEmpty else{return info(1)}
            let prefs=UserDefaults.standard
            let revision=MeterMerge.stamp(path)
            var origin=Recording.capture(path,revision:revision)?.kind
            if origin==nil && path.contains("/C2 Link/Synced/"){
                let key="c2sync.file."+Data(path.utf8).fingerprint
                if prefs.bool(forKey:key+".usb") && prefs.string(forKey:key+".stamp")==revision{origin="USB"}
            }
            return Recording.resolve(Recording.savedLabel(path),fallback:Recording.defaultTitle(path,origin:origin,low:stats.trough,high:stats.peak))
        }
        if let metadata{(title,date,meter,csv)=(resolved(metadata.0),metadata.1,metadata.2,metadata.3)}else{
        meter=km ? "":info(2)
        csv=ViewerCSV(km ? Data():(c2graphData().map{Unmanaged<NSData>.fromOpaque($0).takeRetainedValue() as Data} ?? Data()))
        if km {
            title=meterTitle;date=imported.isEmpty ? "KM003C · USB · Elapsed time":"Imported "+imported+" · Elapsed time"
        }else{
        let path=info(23)
        title=resolved(path)
        date=Self.timestamp(path,info(24))
        }
        }
        ptr=handle
        count=Int(c2count(handle))
        start=c2at(handle,0,6)
        duration=max(1,c2at(handle,Int32(count-1),6)-start)
        total=stats
    }
    deinit{c2free(ptr)}
    func at(_ i:Int,_ k:Int)->Double{c2at(ptr,Int32(i),Int32(k))}
    func nearest(_ t:Double)->Int{Int(c2nearest(ptr,t))}
}

private struct RenderRequest:Equatable {
    let config:Projection
    let samples:Int
}
private struct Projection:Equatable,Sendable{
    let bits,mode,width,divisions:Int
    let original:Bool
    let smooth:Bool
    let left,span:Double
    let pins:[String]
    var visible:[Int]{(0..<6).filter{bits & (1<<$0) != 0}}
}
// A projection is filled synchronously by the C sampler and immutable after publication.
private final class Traces:@unchecked Sendable {
    let sampleCount:Int
    var lines=Array(repeating:Path(),count:6)
    var edges=Array(repeating:[CGPoint](),count:6)
    var axes=Array(repeating:C2Axis(),count:6)
    var labels=Array(repeating:[String](),count:6)
    var widths=Array(repeating:0.0,count:6)
    func columns(_ stacked:Bool,_ right:Bool)->[Int]{
        let keys=config.visible
        if stacked{return right ? []:keys}
        let n=(keys.count+1)/2
        return right ? Array(keys.dropFirst(n)):Array(keys.prefix(n))
    }
    func margin(_ stacked:Bool,_ right:Bool)->Double{
        if stacked{return right ? 0:94}
        let keys=columns(false,right)
        return keys.isEmpty ? 0:keys.reduce(10.0){$0+widths[$1]}+Double(keys.count-1)*12
    }
    var clipped:Int32=0
    let config:Projection
    init(_ file:Snapshot,_ config:Projection){
        self.config=config
        sampleCount=file.count
        let limits=config.pins.map{Double($0) ?? .nan}
        let ctx=Unmanaged.passUnretained(self).toOpaque()
        var result=axes
        clipped=c2render(file.ptr,Int32(config.bits),Int32(config.mode),limits,config.smooth ? 1:0,config.left,config.span,Int32(config.width*(config.mode==3 ? 1:2)),Int32(config.divisions),&result,{context,index,code,x,y in
            let t=Unmanaged<Traces>.fromOpaque(context!).takeUnretainedValue()
            let k=Int(index),point=CGPoint(x:x,y:y)
            if code>=9{t.lines[k].move(to:point);t.lines[k].addLine(to:point)}else{t.lines[k].addLine(to:point)}
            if code != 0 && code != 10{t.edges[k].append(point)}
        },ctx)
        axes=result
        let n=config.visible.count
        let maxWidth=min(76.0,floor(Double(config.width-326-max(0,n-2)*12)/Double(n)))
        let font=NSFont.monospacedDigitSystemFont(ofSize:12,weight:.medium)
        for k in config.visible{
            let manual=config.mode==0 && (limits[2*k].isFinite || limits[2*k+1].isFinite)
            labels[k]=(0...config.divisions).map{tickLabel(result[k],$0,config.divisions,manual)}
            let measured=(labels[k]+[units[k]]).map{($0 as NSString).size(withAttributes:[.font:font]).width}.max() ?? 0
            widths[k]=max(22,min(maxWidth,ceil(measured)+2))
        }
    }
}
// During continuous zoom skip queued work for superseded viewports.
private actor Projector {
    func render(_ file:Snapshot,_ config:Projection)->Traces?{
        guard !Task.isCancelled else{return nil}
        return Traces(file,config)
    }
}
private var palette:[Color] { inks }
private var panel:Color { colorTheme == .original ? Midnight.rgb(0x181F28) : Midnight.card }
private var pale:Color { colorTheme == .original ? Midnight.rgb(0xB2C0D2) : Midnight.detail }
private func magnitudeText(_ v:Double,_ k:Int)->String{v.isFinite ? (v==0 ? "0":num(v,k==3 ? 6:4)):"—"}
private func metric(_ v:Double,_ k:Int)->String{magnitudeText(v,k)+(v.isFinite ? " "+units[k]:"")}
func durationLabel(_ s:Int)->String{
    if s>=3600{return "\(s/3600)h \(s/60%60)m \(s%60)s"}
    return s>=60 ? "\(s/60)m \(s%60)s":"\(s)s"
}
private struct Times{
    let start,width:Int
    var end:Int{start+width}
    init(_ file:Snapshot,_ range:WindowRange){
        let first=Int((file.start/1000).rounded())
        let last=Int((file.at(file.count-1,6)/1000).rounded())
        width=range.span>=file.duration ? last-first:min(last-first,Int((range.span/1000).rounded()))
        start=range.left+range.span>=file.start+file.duration ? last-width:min(last-width,max(first,Int((range.left/1000).rounded())))
    }
    func divisions(_ w:Double)->Int{min(width,max(2,min(10,Int(w/105))))}
}
private struct TimeLabels:View{
    let times:Times
    var body:some View{
        Canvas{c,s in
            let n=times.divisions(s.width)
            for i in 0...n{
                let t=times.start+(times.width*i+n/2)/max(1,n)
                let label=t>=3600 ? String(format:"%d:%02d:%02d",t/3600,t/60%60,t%60):String(format:"%d:%02d",t/60,t%60)
                let x=n==0 ? s.width/2:s.width*Double(i)/Double(n)
                c.draw(Text(label).font(.system(size:12).monospacedDigit()).foregroundColor(pale),at:CGPoint(x:x,y:9),anchor:n==0 ? .center:i==0 ? .leading:i==n ? .trailing:.center)
            }
        }.frame(height:20)
    }
}
private func tickLabel(_ a:C2Axis,_ i:Int,_ n:Int,_ fixed:Bool)->String{
    let step=(a.max-a.min)/Double(n)
    guard step>0 && step.isFinite else{return "—"}
    var v=i==n ? a.max:a.min+Double(i)*step
    if abs(v)<step*1e-5{v=0}
    if v==0{return "0"}
    var d=0,u=step
    while d<12 && (u<0.999999 || abs(u.rounded()-u)>1e-6){u*=10;d+=1}
    if fixed && i>0 && i<n{
        let f=pow(10.0,min(14,max(0,ceil(-log10(step))+1)))
        v=(v*f).rounded()/f
    }
    var text=num(v,d)
    if fixed || d>6 || text.count>13{
        let digits=Int(min(15,max(6,ceil(log10(abs(v)/step))+2)))
        return String(format:"%.*g",digits,v)
    }
    if d>0{
        while text.last=="0"{text.removeLast()}
        if text.last=="."{text.removeLast()}
    }
    return text
}
private struct AxisLabels:View{
    let traces:Traces
    let stacked,right:Bool
    var body:some View{
        let cols=traces.columns(stacked,right)
        return HStack(spacing:12){
            ForEach(cols,id:\.self){k in
                GeometryReader{g in
                    let steps=traces.config.divisions
                    let row=g.size.height/Double(stacked ? cols.count:1)
                    let offset=stacked ? row*Double(cols.firstIndex(of:k) ?? 0):0
                    let skip=stacked ? max(1,Int(ceil(Double(steps)*16/max(1,row-6)))):1
                    let align:Alignment=right ? .leading:.trailing
                    if !stacked{
                        Text(units[k]).font(.system(size:12,weight:.bold)).frame(width:g.size.width,alignment:align).offset(y:-23)
                    }
                    ForEach(0...steps,id:\.self){j in
                        if j==0 || j==steps || (j%skip==0 && steps-j>=skip){
                            let suffix=stacked && j==steps ? " "+units[k]:""
                            Text(traces.labels[k][j]+suffix).font(.system(size:12,weight:.medium).monospacedDigit())
                                .lineLimit(1).minimumScaleFactor(0.6).frame(width:g.size.width,height:16,alignment:align)
                                .offset(y:offset-5+(row-6)*Double(steps-j)/Double(steps))
                        }
                    }
                }.foregroundStyle(palette[k]).frame(width:stacked ? 84:traces.widths[k])
            }
        }.frame(width:traces.margin(stacked,right),alignment:right ? .trailing:.leading)
    }
}
private struct Plot:View{
    let traces:Traces
    let stacked:Bool
    var ticks=0
    var highlight:Int?=nil
    var single=false
    var values:[Double]=[]
    var cursor:Double?
    var reference:Double?
    var interval:ClosedRange<Double>?
    var body:some View{
        Canvas{[palette,actionInk] c,s in
            let cfg=traces.config,mini=cfg.mode==3,keys=cfg.visible
            let w=Double(s.width),h=Double(s.height)
            func x(_ time:Double)->Double{single ? w/2:(time-cfg.left)*w/cfg.span}
            if let interval{
                let rect=CGRect(x:x(interval.lowerBound),y:0,width:max(1,x(interval.upperBound)-x(interval.lowerBound)),height:h)
                c.fill(Path(rect),with:.color(.mint.opacity(0.16)))
            }
            let order=keys.filter{$0 != highlight}+keys.filter{$0==highlight}
            for k in order{
                let i=keys.firstIndex(of:k) ?? 0
                let row=stacked ? h/Double(keys.count):h
                let y=stacked ? row*Double(i):0.0
                let area=CGRect(x:0,y:y+3,width:w,height:max(1,row-6))
                if !mini && (stacked || i==0){
                    var grid=Path()
                    for j in 1..<max(1,ticks){
                        let a=w*Double(j)/Double(ticks)
                        grid.move(to:CGPoint(x:a,y:area.minY));grid.addLine(to:CGPoint(x:a,y:area.maxY))
                    }
                    for j in 1..<cfg.divisions{
                        let z=area.minY+area.height*Double(j)/Double(cfg.divisions)
                        grid.move(to:CGPoint(x:0,y:z));grid.addLine(to:CGPoint(x:w,y:z))
                    }
                    c.stroke(grid,with:.color(plotGridInk),style:plotGridStyle)
                    c.stroke(Path(area),with:.color(Midnight.rgb(0x435264)))
                }
                let axis=traces.axes[k]
                guard axis.present != 0 else{continue}
                let transform=CGAffineTransform(a:w,b:0,c:0,d:area.height,tx:0,ty:area.minY)
                let opacity=mini ? 0.75:highlight==nil || highlight==k ? 1.0:0.23
                let ink=palette[k].opacity(opacity)
                let weight:Double=mini ? 1:k==3 ? 2.1:keys.count==1 ? 1.8:1.35
                c.stroke(traces.lines[k].applying(transform),with:.color(ink),style:StrokeStyle(lineWidth:weight+(highlight==k ? 1.2:0),lineCap:.round,lineJoin:.round))
                if !mini{
                    if let cursor,values.indices.contains(k),values[k].isFinite {
                        let level=values[k]<axis.low ? 1:values[k]>axis.high ? 0:(axis.max-values[k])/(axis.max-axis.min)
                        let point=CGPoint(x:x(cursor),y:Double(area.minY)+Double(area.height)*min(1,max(0,level)))
                        c.fill(Path(ellipseIn:CGRect(x:point.x-7,y:point.y-7,width:14,height:14)),with:.color(surface))
                        c.fill(Path(ellipseIn:CGRect(x:point.x-5,y:point.y-5,width:10,height:10)),with:.color(ink))
                    }
                    var prior=[-10.0,-10.0]
                    for edge in traces.edges[k]{
                        let p=edge.applying(transform),dy:Double=edge.y==0 ? 1:-1
                        let side=edge.y==0 ? 0:1
                        if p.x-prior[side]<8{continue}
                        prior[side]=p.x
                        var mark=Path()
                        mark.move(to:CGPoint(x:p.x,y:p.y+9*dy));mark.addLine(to:CGPoint(x:p.x-4,y:p.y+2*dy));mark.addLine(to:CGPoint(x:p.x+4,y:p.y+2*dy))
                        c.fill(mark,with:.color(gold))
                    }
                }
            }
            for t in [cursor,reference].compactMap({$0}){
                let a=x(t)
                var guide=Path()
                guide.move(to:CGPoint(x:a,y:0));guide.addLine(to:CGPoint(x:a,y:h))
                c.stroke(guide,with:.color(t==reference ? actionInk:Color.white.opacity(0.88)),style:StrokeStyle(lineWidth:mini ? 2.1:1.6,dash:t==reference ? [5,4]:[]))
            }
        }.background(colorTheme == .original ? Midnight.rgb(traces.config.mode==3 ? 0x1C2836:0x141C25) : (traces.config.mode==3 ? Midnight.raised : Midnight.window)).clipped()
    }
}
private struct WindowRange:Equatable{
    var left,span:Double
}
struct GraphViewer:View {
    let processed:Snapshot,original:Snapshot?
    let live:Bool
    let previewCSV:Bool
    @EnvironmentObject private var desk:Desk
    @State private var addingCSV=false
    @State private var csvResult:ExternalCSV.Copy?
    @State private var csvError=""
    @State private var following=false
    @State private var windowVisible=true
    @State private var resizing=false
    @SceneStorage("recording.viewport.v1") private var savedPosition:Data?
    private var position:ViewerPosition{
        ViewerPosition(start:file.start,left:range.left,span:range.span,following:following)
    }
    private func goLive(){
        following=true;cursor=file.count-1;range=WindowRange(left:file.start,span:file.duration)
        interval=nil;totals=nil
    }
    let close:(()->Void)?
    let events:Set<Int>,uncertain:Set<Int>
    @State private var useOriginal=false
    private var file:Snapshot {useOriginal ? (original ?? processed):processed}
    @AppStorage("GraphMask") private var bits=15
    @AppStorage("GraphStacked") private var stacked=false
    @AppStorage("GraphCustomMask") private var customMask=15
    private let presets=[("Power",12),("Electrical",7),("V/A/W/Wh",15),("Capacity",24),("All traces",63)]
    @State private var solo:Int?
    private var traceMenu:some View{
        Menu{
            ForEach(presets,id:\.1){item in
                Button{
                    if !presets.contains(where:{$0.1==bits}){customMask=bits}
                    bits=item.1;solo=nil;highlight=nil;focused=true
                }label:{
                    if mask==item.1{Label(item.0,systemImage:"checkmark")}else{Text(item.0)}
                }
            }
            Divider()
            Button("Restore custom traces"){bits=customMask;solo=nil;highlight=nil;focused=true}
        }label:{Label(presets.first(where:{$0.1==mask})?.0 ?? "Custom",systemImage:"waveform.path.ecg")}
        .fixedSize().help("Choose a trace preset or restore your last manual selection")
    }
    @State private var highlight:Int?
    @State private var showCounts=false
    @Environment(\.accessibilityReduceTransparency) private var reduced
    @Environment(\.colorSchemeContrast) private var contrast
    @Environment(\.controlActiveState) private var active
    @State private var mode=0
    @AppStorage("GraphSmooth") private var smooth=false
    @State private var limits=Array(repeating:"",count:12)
    @State private var draft=Array(repeating:"",count:12)
    @State private var settings=false
    @State private var detail=false
    @AppStorage("viewerShowSummary") private var showSummary=true
    @AppStorage("viewerCounterMarkers") private var showMarkers=true
    @State private var comparingEnergy=false
    private var graphOptions:some View{
        MoreActions(title:"Graph options"){
            Button("Jump to peak",systemImage:"arrow.up.to.line"){choose(Int(c2peak(file.ptr)))}
            Toggle("Stacked",isOn:$stacked)
            Toggle("Energy and session statistics",isOn:$showSummary)
            if original != nil{
                Section("Counters"){
                    Toggle("Show counter markers",isOn:$showMarkers)
                    Picker("Counters",selection:$useOriginal){
                        Text("Processed").tag(false)
                        Text("Original magnitudes").tag(true)
                    }.pickerStyle(.inline).labelsHidden()
                }
            }
        }
    }
    @State private var showCounters=false
    @Binding private var counterRequest:Int?
    private let counterNotice:CounterNotice?
    private let diagnostics:KMCounterDiagnostics?
    private func counterEvent(_ i:Int,_ raw:Snapshot)->some View{
        let wh=raw.at(i-1,3)-raw.at(i,3)
        let mah=raw.at(i-1,4)-raw.at(i,4)
        // Diagnostic only. A paired drop within one source unit of these
        // scaled boundaries resembles A16.d but cannot establish its cause.
        let boundary=CounterNotice.conversion(wh,mah)
        return VStack(alignment:.leading,spacing:5){
            HStack{
                Text(clockText(raw.at(i,7))+" · Sample "+(i+1).formatted()).bold()
                Spacer()
                Button("Go to sample"){showCounters=false;choose(i)}
            }
            if uncertain.contains(i){
                if diagnostics?.rollover(i)==true{
                    Text("Probable counter rollover").foregroundStyle(gold)
                    Text("The signed Wh counter dropped by about 4.295 Wh as voltage fell. Charge continued normally.")
                }else{Text("Uncertain counter change").foregroundStyle(gold)}
            }
            Text("Voltage   "+num(raw.at(i-1,0),3)+" V → "+num(raw.at(i,0),3)+" V")
            if processed.at(i-1,3)==processed.at(i,3) && wh != 0{
                Text("Recovery held energy at its previous value and skipped this jump.")
            }else{Text("Recovery tracks cumulative changes separately for energy and charge.")}
            if boundary{
                Text("Possible counter conversion issue. Both counters dropped by characteristic amounts. A reset is unconfirmed.").foregroundStyle(gold)
            }
            ForEach([3,4],id:\.self){k in
                let digits=k==3 ? 6:3
                Text(channels[k]+" ("+units[k]+")").bold().foregroundStyle(inks[k])
                let before=diagnostics?.counter(i-1,k) ?? raw.at(i-1,k)
                let after=diagnostics?.counter(i,k) ?? raw.at(i,k)
                Text("Meter   "+num(before,digits)+" → "+num(after,digits))
                Text("Processed   "+num(processed.at(i-1,k),digits)+" → "+num(processed.at(i,k),digits))
            }
        }.monospacedDigit()
    }
    private func counterPanel(_ raw:Snapshot)->some View{
        let indices=events.union(uncertain).filter{$0>0 && $0<min(raw.count,processed.count)}.sorted()
        return VStack(alignment:.leading,spacing:10){
            Text("KM003C counter changes").font(.headline)
            if let counterNotice{Text(counterNotice.level.rawValue).bold()}
            Text(diagnostics==nil ? "Meter values show original magnitudes." : "Meter values retain their original signs. Processed values track cumulative changes. Full session subtracts the first reading from the last.").fixedSize(horizontal:false,vertical:true)
            Text("Processed energy   "+num(processed.at(processed.count-1,3),6)+" Wh").bold()
            Text("First reading   "+num(processed.at(0,3),6)+" Wh")
            ScrollView{
                LazyVStack(alignment:.leading,spacing:10){
                    ForEach(indices,id:\.self){i in
                        Divider()
                        counterEvent(i,raw)
                    }
                }
            }.frame(height:indices.count>1 ? 310:226)
        }.frame(width:395).padding()
    }
    private var subtitle:String{
        guard original != nil else{return file.date}
        var text=file.date
        if useOriginal{text+=" · Original magnitudes"}
        if uncertain.contains(cursor){text += diagnostics?.rollover(cursor)==true ? " · Probable counter rollover" : " · Uncertain counter change"}
        else if events.contains(cursor){text+=" · Counter event"}

        return text
    }
    @State private var cursor=0
    @State private var reference:Int?
    @State private var interval:ClosedRange<Int>?
    @State private var totals:C2Totals?
    @State private var range:WindowRange
    @State private var drag:WindowRange?
    @State private var worker=Projector()
    @Environment(\.dismiss) private var dismiss
    @State private var hover:Double?
    @State private var chart:Traces?
    @State private var overview:Traces?
    @FocusState private var focused:Bool
    init(file:Snapshot,original:Snapshot?=nil,diagnostics:KMCounterDiagnostics?=nil,notice:CounterNotice?=nil,close:(()->Void)?=nil,events:Set<Int> = [],uncertain:Set<Int> = [],live:Bool=false,previewCSV:Bool=false,counterRequest:Binding<Int?> = .constant(nil)){
        _counterRequest=counterRequest
        self.diagnostics=diagnostics
        counterNotice=notice
        self.previewCSV=previewCSV;self.live=live;_following=State(initialValue:live)
        self.processed=file;self.original=original;self.close=close;self.events=events;self.uncertain=uncertain
        _cursor=State(initialValue:live ? file.count-1:Int(c2peak(file.ptr)))
        _range=State(initialValue:WindowRange(left:file.start,span:file.duration))
    }
    private var mask:Int{solo ?? (bits & 63 == 0 ? 15:bits & 63)}
    private func snapped(_ time:Double)->Int{
        var i=file.nearest(time)
        if file.at(i,6)<range.left && i+1<file.count{i+=1}
        if file.at(i,6)>range.left+range.span && i>0{i-=1}
        return i
    }
    private func setRange(_ left:Double,_ span:Double){
        following=false
        guard file.count>1 else{return}
        let n=min(file.duration,max(c2step(file.ptr),span))
        var start=min(file.start+file.duration-n,max(file.start,left))
        let mid=file.at(file.nearest(start+n/2),6)
        start=min(mid,max(start,mid-n))
        range=WindowRange(left:start,span:n)
        cursor=snapped(file.at(cursor,6))
    }
    private var cursorAnchor:Double{file.count==1 ? 0.5:min(1,max(0,(file.at(cursor,6)-range.left)/range.span))}
    private func zoom(_ factor:Double,_ anchor:Double,_ original:WindowRange){
        guard factor>0 && factor.isFinite else{return}
        let span=min(file.duration,max(c2step(file.ptr),original.span*factor))
        setRange(original.left+anchor*(original.span-span),span)
    }
    private func fit(){setRange(file.start,file.duration);interval=nil;totals=nil}
    private func choose(_ i:Int){
        following=false
        cursor=min(file.count-1,max(0,i))
        let t=file.at(cursor,6)
        if t<range.left || t>range.left+range.span{setRange(t-range.span/2,range.span)}
    }
    private func toggle(_ k:Int){
        let bit=1<<k
        if NSEvent.modifierFlags.contains(.option){
            if mask==bit{
                if solo==nil{bits=63}
                solo=nil
            }else{solo=bit}
        }else{
            let next=mask==bit ? mask:mask^bit
            solo=nil;bits=next;customMask=next
        }
        highlight=nil;focused=true
    }
    private func tiles(_ columns:Int)->some View{
        LazyVGrid(columns:Array(repeating:GridItem(.flexible(),spacing:5),count:columns),spacing:5){
            ForEach(0..<6,id:\.self){k in
                let on=mask & (1<<k) != 0
                let color=palette[k]
                Button{toggle(k)}label:{
                    GeometryReader{g in
                        let narrow=g.size.width<124
                        VStack(alignment:.leading,spacing:4){
                            HStack(spacing:5){
                                Image(systemName:on ? "checkmark.square.fill":"square")
                                Text(channels[k])
                            }.font(.system(size:narrow ? 11:12,weight:.semibold)).foregroundStyle(on ? color:pale)
                            let reading=file.at(cursor,k)
                            let size=min(23,g.size.width*0.145)
                            HStack(alignment:.firstTextBaseline,spacing:4){
                                Text(magnitudeText(reading,k)).font(.system(size:size,weight:.bold).monospacedDigit())
                                if reading.isFinite{
                                    Text(units[k]).font(.system(size:max(10,size*0.65),weight:.medium)).fixedSize()
                                }
                            }
                                .foregroundStyle(on ? Color.white:Midnight.rgb(0xDFE7F1))
                                .lineLimit(1).minimumScaleFactor(0.4)
                        }.padding(.horizontal,narrow ? 8:12).frame(width:g.size.width,height:61,alignment:.leading)
                    }.frame(height:61).background(panel,in:RoundedRectangle(cornerRadius:12))
                    .backgroundStyle(panel)
                    .overlay(RoundedRectangle(cornerRadius:12).fill(color.opacity(on ? 0.16:0)).stroke(on ? color.opacity(0.84):Midnight.border,lineWidth:on ? 1.4:1))
                    .contentShape(Rectangle())
                }.buttonStyle(.plain).onHover{inside in highlight=inside && on ? k:nil}
                .accessibilityLabel(channels[k]+" "+metric(file.at(cursor,k),k))
                .accessibilityAddTraits(on ? .isSelected:[])
                .help("Toggle trace or Option-click to isolate")
            }
        }
    }
    private var visible:[Int]{(0..<6).filter{mask & (1<<$0) != 0}}
    private var custom:Bool{visible.contains{!limits[$0*2].isEmpty || !limits[$0*2+1].isEmpty}}
    private func clean(_ s:String)->String{s.trimmingCharacters(in:.whitespacesAndNewlines).replacingOccurrences(of:",",with:".")}
    private var valid:Bool{
        for k in visible{
            let a=clean(draft[k*2]),b=clean(draft[k*2+1])
            for s in [a,b] where !s.isEmpty{guard let v=Double(s),v.isFinite,abs(v)<=1e20 else{return false}}
            if let l=Double(a),let u=Double(b),u-l<max(1,abs(l),abs(u))*1e-12{return false}
        }
        return true
    }
    private func adjust(_ k:Int,_ factor:Double){
        guard let axis=chart?.axes[k] else{return}
        let low=Double(clean(draft[2*k])) ?? axis.min, high=Double(clean(draft[2*k+1])) ?? axis.max
        let span=(high-low)*factor
        let bottom=max(low>=0 ? 0:-Double.infinity,(high+low-span)/2)
        draft[2*k]=String(format:"%.14g",bottom)
        draft[2*k+1]=String(format:"%.14g",bottom+span)
    }
    private var boundsEditor:some View{
        VStack(alignment:.leading,spacing:10){
            Text("Y-axis limits").font(.title2.bold())
            Text("Leave either bound blank to follow the visible readings.").foregroundStyle(pale)
            Grid(alignment:.leading,horizontalSpacing:8,verticalSpacing:9){
                GridRow{Text("Measurement");Text("Minimum");Text("Maximum")}.font(.headline)
                ForEach(visible,id:\.self){k in
                    GridRow{
                        Text(channels[k]+" ("+units[k]+")").foregroundStyle(palette[k]).frame(width:122,alignment:.leading)
                        TextField("Auto",text:$draft[k*2])
                        TextField("Auto",text:$draft[k*2+1])
                        Button("−"){adjust(k,2)}
                        Button("+"){adjust(k,0.5)}
                        Button("Auto"){draft[2*k]="";draft[2*k+1]=""}
                    }.frame(height:31)
                }
            }.monospacedDigit().multilineTextAlignment(.trailing)
            if !valid{Text("Enter finite numbers up to 1e20 with a maximum greater than the minimum.").foregroundStyle(.orange)}
            HStack{
                Button("Auto All"){draft=Array(repeating:"",count:12)}
                Spacer()
                Button("Cancel"){settings=false}.keyboardShortcut(.cancelAction)
                Button("Apply"){limits=draft.map(clean);mode=0;settings=false}.disabled(!valid).keyboardShortcut(.defaultAction)
            }.controlSize(.large)
        }.padding(20).frame(width:632)
    }
    private var times:Times{Times(file,range)}
    private var zoomed:Bool{range.span<file.duration}
    private var scaleControls:some View{
        HStack(spacing:5){
            Menu{
                Button("Auto · focus on typical values"){mode=0;limits=Array(repeating:"",count:12)}
                Button("Fit all · include outliers"){mode=1}
                Button("Zero-based · include zero"){mode=2}
                Button("Restore Limits"){mode=0}.disabled(!custom)
                Divider()
                Button("Edit Limits…"){draft=limits;settings=true}
            }label:{Text(mode==0 ? (custom ? "Custom":"Auto"):mode==1 ? "Fit all":"Zero-based")}
            .menuStyle(.borderlessButton).frame(width:110).popover(isPresented:$settings){boundsEditor}
            Button("−"){zoom(2,cursorAnchor,range)}.disabled(!zoomed).help("Zoom out")
            Button("+"){zoom(0.5,cursorAnchor,range)}.disabled(range.span<=c2step(file.ptr)).help("Zoom in")
            Button("Reset zoom"){fit()}.disabled(!zoomed && interval==nil)
        }.padding(.horizontal,10).frame(height:40).glassEffect()
    }
    private func warning(_ data:Traces)->some View{
        HStack(spacing:8){
            Button("\(data.clipped) off scale",systemImage:"info.circle"){showCounts=true}
                .help("Which measurements are outside the vertical scale?")
            Divider().frame(height:14)
            Button("Fit all"){mode=1}.bold().help("Show all values in this time range")
        }.buttonStyle(.plain).foregroundStyle(Midnight.rgb(0xFFC56B))
            .padding(.horizontal,10).frame(height:28).background(Midnight.rgb(0x49351E),in:Capsule())
            .popover(isPresented:$showCounts){
                VStack(alignment:.leading,spacing:10){
                    Text("Samples outside the scale").font(.headline)
                    Text("Only the vertical view is clipped. Measurements and totals are unchanged.").frame(width:275,alignment:.leading).fixedSize(horizontal:false,vertical:true)
                    ForEach(data.config.visible.filter{data.axes[$0].below+data.axes[$0].above>0},id:\.self){k in
                        Text("\(channels[k])   ↓ \(data.axes[k].below)   ↑ \(data.axes[k].above)").foregroundStyle(palette[k])
                    }
                    Button("Fit all samples"){mode=1;showCounts=false}
                }.padding()
            }
    }
    private var sampleStamp:some View{
        let status = following ? "Live" : hover == nil && drag == nil ? "Selected" : "Inspecting"
        let count = file.count.formatted()
        let time = clockText(file.at(cursor,7))
        // Keep the ViewThatFits breakpoint independent of the cursor.
        return Text("Inspecting   000:00:00.000   ·   Sample "+count+" of "+count)
            .hidden().overlay(alignment:.leading){
                Text(status+"   "+time+"   ·   Sample "+(cursor+1).formatted()+" of "+count)
                    .lineLimit(1).minimumScaleFactor(0.65)
            }.font(.system(size:14,weight:.semibold).monospacedDigit())
    }
    private var controls:some View{
        let values=[durationLabel(times.start),durationLabel(times.end),durationLabel(times.width)]
        return HStack(spacing:9){
            ViewThatFits(in:.horizontal){
                HStack{
                    sampleStamp.fixedSize()
                    Spacer(minLength:10)
                    ForEach(0..<3,id:\.self){k in
                        VStack(alignment:.trailing,spacing:1){
                            Text(["Start","End","Width"][k]).font(.caption).foregroundStyle(pale)
                            Text(values[k]).bold().foregroundStyle(k==2 && zoomed ? Color.mint:Color.primary)
                        }.frame(minWidth:84,alignment:.trailing)
                        .help(clockText([range.left,range.left+range.span,range.span][k]))
                    }
                }
                VStack(alignment:.leading,spacing:2){
                    sampleStamp
                    Text("Start "+values[0]+"   End "+values[1]+"   Width "+values[2]).foregroundStyle(zoomed ? Color.mint:pale)
                }.font(.callout).lineLimit(1).minimumScaleFactor(0.65).frame(maxWidth:.infinity,alignment:.leading)
            }
            if let chart,chart.clipped>0{warning(chart)}
            scaleControls
        }.monospacedDigit().frame(height:40)
    }
    private func plot(_ data:Traces,_ width:Double)->Plot{
        Plot(traces:data,stacked:stacked,ticks:times.divisions(width),highlight:highlight,single:file.count==1,values:(0..<6).map{file.at(cursor,$0)},cursor:file.at(cursor,6),reference:reference.map{file.at($0,6)},interval:interval.map{file.at($0.lowerBound,6)...file.at($0.upperBound,6)})
    }
    private func overviewDrag(_ width:Double)->some Gesture{
        DragGesture(minimumDistance:0).onChanged{v in
            let original=drag ?? range
            drag=original
            let scale=file.duration/width
            let start=file.start+min(width,max(0,v.startLocation.x))*scale
            let end=file.start+min(width,max(0,v.location.x))*scale
            let right=original.left+original.span
            let resize=original.span<file.duration && original.span>20*scale
            if resize && abs(start-original.left)<=5*scale{
                let left=max(file.start,min(right-c2step(file.ptr),end))
                setRange(left,right-left)
            }else if resize && abs(start-right)<=5*scale{
                setRange(original.left,min(file.start+file.duration,end)-original.left)
            }else if original.span<file.duration && start>=original.left-2*scale && start<=right+2*scale{
                setRange(original.left+end-start,original.span)
            }else if abs(end-start)>=3*scale{setRange(min(end,start),abs(end-start))}
        }.onEnded{v in
            defer{drag=nil}
            guard let original=drag,abs(v.translation.width)<3 else{return}
            let t=file.start+file.duration*v.startLocation.x/width
            let pad=5*file.duration/width
            if original.span<file.duration && t>=original.left-pad && t<=original.left+original.span+pad{return}
            setRange(t-original.span/2,original.span);cursor=snapped(t)
        }
    }
    private func pan(_ width:Double)->some Gesture{
        DragGesture().onChanged{v in
            let original=drag ?? range
            drag=original
            if NSEvent.modifierFlags.contains(.shift){
                let a=file.nearest(original.left+original.span*v.startLocation.x/width)
                let b=file.nearest(original.left+original.span*v.location.x/width)
                following=false;interval=min(a,b)...max(a,b);cursor=b;totals=nil
            }else{setRange(original.left-original.span*v.translation.width/width,original.span);cursor=snapped(range.left+range.span*v.location.x/width)}
        }.onEnded{_ in
            drag=nil
            if let interval{totals=c2totals(file.ptr,Int32(interval.lowerBound),Int32(interval.upperBound))}
        }
    }
    private var pinch:some Gesture{
        MagnifyGesture().onChanged{v in
            let initial=drag ?? range
            drag=initial;zoom(1/v.magnification,v.startAnchor.x,initial);cursor=snapped(range.left+range.span*v.startAnchor.x)
        }.onEnded{_ in drag=nil}
    }
    private func tooltip(_ data:Traces,_ size:CGSize)->some View{
        let width=size.width
        let w=min(data.config.visible.contains(3) ? 300:250,max(110,floor(width/2)-16))
        let x=file.count==1 ? width/2:cursorAnchor*width
        let height=48+25*Double(data.config.visible.count)
        let scale=min(1,size.height/height,width/w)
        let box=CGSize(width:w*scale,height:height*scale)
        let origin=tooltipOrigin(plot:size,box:box,cursor:x)
        return VStack(alignment:.leading,spacing:0){
            HStack{
                Text("Elapsed")
                Spacer(minLength:1)
                Text(clockText(file.at(cursor,7))).fontWeight(.medium)
            }.frame(height:33)
            Divider().padding(.bottom,4)
            ForEach(data.config.visible,id:\.self){k in
                let v=file.at(cursor,k)
                let a=data.axes[k]
                let mark=mode != 0 ? "":v<a.low ? "↓ ":v>a.high ? "↑ ":""
                HStack(spacing:3){
                    Text(w<205 ? units[k]:channels[k])
                    Spacer(minLength:1)
                    Text(mark+metric(v,k)).fontWeight(.semibold)
                    if k==3,let share=energyShare{
                        Text("· "+share).fontWeight(.bold)
                    }
                }.frame(height:25).foregroundStyle(palette[k])
            }
        }.font(.system(size:14)).monospacedDigit().lineLimit(1).minimumScaleFactor(0.65)
        .padding(.horizontal,12).padding(.bottom,9).frame(width:w)
        .background(Midnight.rgb(0x080E16).opacity(reduced || contrast == .increased ? 1:0.94),in:RoundedRectangle(cornerRadius:14))
        .overlay(RoundedRectangle(cornerRadius:14).stroke(contrast == .increased ? pale:Midnight.rgb(0x475363)))
        .scaleEffect(scale,anchor:.topLeading).offset(x:origin.x,y:origin.y).allowsHitTesting(false)
    }
    private func mainPlot(_ width:Double)->some View{
        ZStack{
            if let chart{plot(chart,width)}else{ProgressView()}
        }.frame(width:width).frame(maxHeight:.infinity).contentShape(Rectangle())
        .onChange(of: active) { _, state in
            if state == .inactive { hover=nil; drag=nil; NSCursor.arrow.set() }
        }.gesture(pan(width)).simultaneousGesture(pinch)
        .onTapGesture(count:2){p in
            cursor=snapped(range.left+range.span*p.x/width)
            zoom(0.5,cursorAnchor,range)
        }.onTapGesture{focused=true}
        .overlay {
            PlotWheel(inspect: { fraction in
                guard let fraction, !settings else {
                    hover=nil
                    NSCursor.arrow.set()
                    return
                }
                NSCursor.crosshair.set()
                highlight=nil
                following=false;hover=fraction
                if drag == nil { cursor=snapped(range.left + range.span * fraction) }
            }) { event, anchor, width in
                guard !settings, file.count > 1 else { return }
                let x = event.scrollingDeltaX, y = event.scrollingDeltaY
                guard x.isFinite, y.isFinite, x != 0 || y != 0 else { return }
                let precise = event.hasPreciseScrollingDeltas
                if abs(x) > abs(y) {
                    let pixels = x * (precise ? 1 : 18)
                    setRange(range.left - pixels * range.span / width, range.span)
                } else {
                    let delta = y * (precise ? 0.012 : 0.18)
                    zoom(exp(-min(0.8, max(-0.8, delta))), anchor, range)
                }
                hover = anchor
                cursor = snapped(range.left + anchor * range.span)
            }
        }
        .overlay(alignment:.topLeading){
            if let chart,hover != nil,drag==nil,highlight==nil,active != .inactive{
                GeometryReader{proxy in tooltip(chart,proxy.size)}.allowsHitTesting(false)
            }
        }
    }
    private func eventLabel(_ i:Int)->String{
        let kind=diagnostics?.rollover(i)==true ? "Probable counter rollover" :
            uncertain.contains(i) ? "Uncertain counter change":"Counter event"
        return kind+" · "+clockText(file.at(i,7))+" · Sample "+(i+1).formatted()
    }
    private func strip(_ width:Double,_ height:Double)->some View{
        let w=range.span*width/file.duration
        let start=(range.left-file.start)*width/file.duration
        return ZStack(alignment:.leading){
            if let overview{Plot(traces:overview,stacked:false,single:file.count==1,cursor:file.at(cursor,6))}
            if zoomed{
                HStack(spacing:0){
                    Color.black.opacity(0.7).frame(width:max(0,start))
                    RoundedRectangle(cornerRadius:3).fill(actionInk.opacity(0.21)).stroke(colorTheme == .original ? Color.cyan : actionInk,lineWidth:2.5).frame(width:w)
                    Color.black.opacity(0.7).frame(width:max(0,width-start-w))
                }
                ForEach(0..<2,id:\.self){i in
                    RoundedRectangle(cornerRadius:3).fill(colorTheme == .original ? Midnight.rgb(0xB3F5FF) : selectionInk).frame(width:7,height:26)
                        .offset(x:start+Double(i)*w-3.5)
                }
            }
        }.frame(width:width,height:height).clipShape(RoundedRectangle(cornerRadius:5))
        .overlay(RoundedRectangle(cornerRadius:5).stroke(Midnight.rgb(0x49586B)))
        .contentShape(Rectangle()).gesture(overviewDrag(width)).simultaneousGesture(TapGesture(count:2).onEnded{fit()})
        .onContinuousHover{phase in
            if case .active(let p)=phase{
                if zoomed && w>20 && min(abs(p.x-start),abs(p.x-start-w))<=5{NSCursor.resizeLeftRight.set()}
                else if zoomed && p.x>=start && p.x<=start+w{NSCursor.openHand.set()}
                else{NSCursor.crosshair.set()}
            }else{NSCursor.arrow.set()}
        }
    }
    private func graph(_ size:CGSize)->some View{
        let width=max(1,Double(size.width)-20)
        let stripHeight=min(66,max(46,Double(size.height)-184))
        let height=max(60,Double(size.height)-stripHeight-78)
        let div=min(9,max(4,Int(height/55)))
        let config=Projection(bits:mask,mode:mode,width:Int(width),divisions:div,original:useOriginal,smooth:smooth,left:range.left,span:range.span,pins:limits)
        let nav=Projection(bits:mask,mode:3,width:Int(width),divisions:div,original:useOriginal,smooth:false,left:file.start,span:file.duration,pins:Array(repeating:"",count:12))
        let left=chart?.margin(stacked,false) ?? 0
        let right=chart?.margin(stacked,true) ?? 0
        let w=max(1,width-left-right)
        return VStack(spacing:4){
            HStack(spacing:0){
                if let chart{AxisLabels(traces:chart,stacked:stacked,right:false)}
                mainPlot(w)
                if let chart{AxisLabels(traces:chart,stacked:stacked,right:true)}
            }.padding(.top,32)
            TimeLabels(times:times).padding(.leading,left).padding(.trailing,right)
            if let chart,config.visible.allSatisfy({chart.axes[$0].present==0}){
                HStack{
                    Text("No available readings in this range")
                    Button("Show power"){bits=4;solo=nil;fit()}
                }
            }
            strip(width,stripHeight)
                .overlay(alignment:.topLeading){
                    if showMarkers && original != nil{
                        ForEach(events.union(uncertain).sorted(),id:\.self){i in
                            if i>0 && i<file.count{
                                let x=(file.at(i,6)-file.start)*width/max(file.duration,0.001)
                                Button{choose(i)}label:{
                                    Image(systemName:"arrowtriangle.down.fill").foregroundStyle(gold)
                                        .frame(width:16,height:16).contentShape(Rectangle())
                                }.buttonStyle(.plain).help(eventLabel(i)).accessibilityLabel(eventLabel(i))
                                .offset(x:min(max(0,x-8),max(0,width-16)))
                            }
                        }
                    }
                }
        }.padding(10).background(panel,in:RoundedRectangle(cornerRadius:18))
        .overlay(RoundedRectangle(cornerRadius:18).stroke(Midnight.border))
        // Keep the last projection scaled during resize. A nil request cancels
        // queued work and the final dimensions trigger one fresh projection.
        .task(id:windowVisible && !resizing ? RenderRequest(config:config,samples:file.count):nil){
            guard windowVisible && !resizing else{return}
            if chart?.config==config && chart?.sampleCount==file.count{return}
            let result=await worker.render(file,config)
            if !Task.isCancelled{chart=result}
        }.task(id:windowVisible && !resizing ? RenderRequest(config:nav,samples:file.count):nil){
            guard windowVisible && !resizing else{return}
            if overview?.config==nav && overview?.sampleCount==file.count{return}
            let result=await worker.render(file,nav)
            if !Task.isCancelled{overview=result}
        }
    }
    private var energyShare:String?{
        let wh=file.at(cursor,3),sum=file.at(file.count-1,3)
        return energyPercentage(wh,sum)
    }
    private var readout:some View{
        let wh=file.at(cursor,3),sum=file.at(file.count-1,3)
        let share=energyShare
        let m=totals ?? file.total
        let summary=[num(m.wh,6)+" Wh",num(m.mah,3)+" mAh",num(m.avg)+" W sample avg",num(m.peak)+" W peak"].joined(separator:"      ")
        return VStack(alignment:.leading,spacing:3){
            HStack{
                Text("Energy").foregroundStyle(pale)
                Text(num(wh,6)+" Wh").font(.title3.bold()).foregroundStyle(.tint)
                if let share{Text(share+" of total").font(.headline)}
                Spacer()
                if let ref=reference{Text("Δ "+num(wh-file.at(ref,3),6)+" Wh")}
                Button(reference==nil ? "Set reference":"Clear reference"){reference=reference==nil ? cursor:nil}
            }
            .lineLimit(1).minimumScaleFactor(0.65).frame(height:28)
            // Native determinate progress animates independently of the cursor.
            // Reserve the track even when a sample has no energy value.
            GeometryReader{proxy in
                if let share{
                    let fraction=min(1,max(0,wh/sum))
                    Capsule().fill(Color.secondary.opacity(0.22))
                        .overlay(alignment:.leading){
                            Capsule().fill(Ink.energy).frame(width:proxy.size.width*fraction)
                        }
                        .accessibilityLabel("Energy share").accessibilityValue(share)
                }
            }.frame(height:7).transaction{$0.animation=nil;$0.disablesAnimations=true}
            HStack{
                if let interval{
                    Text(clockText(file.at(interval.lowerBound,7))+" – "+clockText(file.at(interval.upperBound,7)))
                    Button("Clear"){self.interval=nil;totals=nil}
                }else{Text("Full session")}
                Spacer()
                if interval==nil || totals != nil{
                    Text(summary).monospacedDigit()
                }
            }.font(.system(size:16,weight:.semibold)).lineLimit(1).minimumScaleFactor(0.7).frame(height:26)
            if let chart,!chart.axes.contains(where:{$0.present != 0}){Text("No readings")}
            if !file.meter.isEmpty{
                Text(file.meter+"   ·   Saved samples  "+num(file.total.wh,6)+" Wh  ·  "+num(file.total.mah,3)+" mAh")
                    .font(.caption).help("Meter totals use the device’s internal counter. Sample totals use the downloaded readings.")
            }
        }.monospacedDigit().padding(.bottom,5)
    }
    private var inspection:some View{
        Form{
            Section("Sample \(cursor+1) of \(file.count)"){
                Text(clockText(file.at(cursor,7)))
                ForEach(0..<6,id:\.self){k in
                    LabeledContent(channels[k],value:num(file.at(cursor,k),6)+" "+units[k])
                    if let reference{Text("Δ "+num(file.at(cursor,k)-file.at(reference,k),6)+" "+units[k]).foregroundStyle(.secondary)}
                }
            }
        }.formStyle(.grouped).inspectorColumnWidth(285)
    }
    var body:some View{
        VStack(spacing:5){
            HStack{
                Image(systemName:"chart.xyaxis.line").foregroundStyle(actionInk)
                VStack(alignment:.leading,spacing:1){
                    Text(file.count.formatted()+" samples · "+durationLabel(Int((file.duration/1000).rounded()))).font(.system(size:15,weight:.semibold)).lineLimit(1).truncationMode(.middle).help(file.title)
                    if !subtitle.isEmpty{Text(subtitle).font(.system(size:12)).foregroundStyle(pale).lineLimit(1).help(subtitle)}
                }.frame(minWidth:165,alignment:.leading)
                if let original,let counterNotice{
                    let count=events.union(uncertain).count
                    Button(count==1 ? "1 counter event":"\(count) counter events",systemImage:counterNotice.level == .tracked ? "checkmark.circle.fill":"exclamationmark.triangle.fill"){showCounters=true}
                        .tint(counterNotice.level == .tracked ? Ink.efficiency : counterNotice.level == .review ? Color.orange : Color.red)
                        .fixedSize().help(counterNotice.level.rawValue+" · Compare original and processed values")
                        .accessibilityValue(counterNotice.level.rawValue)
                        .popover(isPresented:$showCounters){counterPanel(original)}
                }
                Spacer()
                ViewThatFits(in:.horizontal){
                    Picker("Traces",selection:Binding(get:{
                        presets.contains(where:{$0.1==mask}) ? mask:0
                    },set:{chosen in
                        bits=chosen==0 ? customMask:chosen
                        solo=nil;highlight=nil;focused=true
                    })){
                        Text("Power").tag(12)
                        Text("V/A/W").tag(7)
                        Text("V/A/W/Wh").tag(15)
                        Text("Capacity").tag(24)
                        Text("All").tag(63)
                        Text("Custom").tag(0)
                    }.labelsHidden().pickerStyle(.segmented).fixedSize()
                    traceMenu
                }
                Picker("Rendering",selection:$smooth){Text("Raw").tag(false);Text("Smooth").tag(true)}
                    .labelsHidden().pickerStyle(.segmented).frame(width:140)
                    .help("Smooth nearby samples on the plot. Inspection and cumulative measurements stay raw.")
                graphOptions
            }.frame(height:36)
            ViewThatFits(in:.horizontal){
                tiles(6).frame(minWidth:810).frame(height:61)
                tiles(3).frame(height:127)
            }.padding(.horizontal,3)
            controls
            GeometryReader{proxy in
                graph(proxy.size).frame(width:proxy.size.width,height:proxy.size.height).clipped()
            }.frame(minHeight:150)
            DisclosureGroup(interval==nil ? "Energy and session statistics":"Selected range and session statistics",isExpanded:$showSummary){
                ScrollView(.vertical){
                    VStack(alignment:.leading,spacing:4){
                        readout
                        if let diagnostics{
                            DisclosureGroup("Compare energy · full session",isExpanded:$comparingEnergy){
                                KMEnergyComparison(processed:processed.at(processed.count-1,3)-processed.at(0,3),sampled:diagnostics.sampleWh)
                            }
                        }
                    }.frame(maxWidth:.infinity,alignment:.leading)
                }.frame(height:diagnostics != nil ? (comparingEnergy ? 158:96) : file.meter.isEmpty ? 72:96)
            }.font(.callout)
            Text("Option-click to isolate  ·  Hover to inspect  ·  Scroll or pinch to zoom  ·  Shift-drag to measure  ·  Drag below to select a range")
                .font(.system(size:11)).foregroundStyle(pale).lineLimit(1).minimumScaleFactor(0.8)
        }.frame(maxWidth:.infinity,maxHeight:.infinity,alignment:.top)
        .transaction(value:cursor){$0.animation=nil;$0.disablesAnimations=true}
        .padding(.horizontal,14).padding(.top,8).padding(.bottom,12).background(Midnight.window).environment(\.colorScheme,.dark)
        .background(WindowActivity(visible:$windowVisible,resizing:$resizing))
        .navigationTitle("Graph · "+file.title)
        .alert("Could not add recording",isPresented:Binding(get:{!csvError.isEmpty},set:{if !$0{csvError=""}})){
            Button("OK"){csvError=""}
        }message:{Text(csvError)}
        .onChange(of:useOriginal){_,_ in
            if let interval{totals=c2totals(file.ptr,Int32(interval.lowerBound),Int32(interval.upperBound))}
        }
        .task(id:position){
            let current=position
            do{try await Task.sleep(for:.milliseconds(250))}catch{return}
            if !Task.isCancelled{savedPosition=try? JSONEncoder().encode(current)}
        }
        .onChange(of:file.count){_,_ in if following{goLive()}}
        .toolbar{
            ToolbarItem(placement:.navigation){
                Button("Back",systemImage:"chevron.backward"){if let close{close()}else{dismiss()}}.help("Close graph")
            }
            if previewCSV{
                ToolbarItem(placement:.navigation){
                    Text(csvResult == nil ? "Preview":"Saved")
                        .font(.caption.bold()).foregroundStyle(csvResult == nil ? actionInk:Ink.efficiency)
                        .frame(width:64,height:22).background(actionInk.opacity(0.12),in:Capsule())
                        .help(csvResult?.confirmation ?? "Temporary preview · Not saved or synced")
                }.sharedBackgroundVisibility(.hidden)
                ToolbarItem(placement:.primaryAction){
                    Button{
                        guard !addingCSV,csvResult==nil else{return}
                        addingCSV=true
                        Task{
                            csvResult=await desk.addCSV(processed)
                            if csvResult==nil{csvError=desk.problem;desk.problem=""}
                            addingCSV=false
                        }
                    }label:{
                        Label(csvResult?.confirmation ?? (addingCSV ? "Saving…":"Add to Recordings"),
                              systemImage:csvResult == nil ? "tray.and.arrow.down":"checkmark.circle")
                            .labelStyle(.titleAndIcon).lineLimit(1).frame(width:165,height:25)
                            .foregroundStyle(Color.black).background(selectionInk,in:Capsule())
                    }.buttonStyle(.plain).disabled(addingCSV || csvResult != nil)
                }.sharedBackgroundVisibility(.hidden)
            }
            ToolbarItemGroup(placement:.primaryAction){
            if live{
                Button(following ? "Following live":"Return to live"){goLive()}.disabled(following)
            }
            if original==nil{
            Menu("CSV",systemImage:"folder"){CSVActions()}
            Button("Save CSV…",systemImage:"square.and.arrow.up"){file.saveCopy(remember:!previewCSV)}.help("Export recording as CSV")
            }
            Button("Export PNG",systemImage:"photo"){
                if let chart{
                    let w=1260-chart.margin(stacked,false)-chart.margin(stacked,true)
                    let image=VStack{
                        HStack{
                            Text("C2 Link · "+(smooth ? "Smooth":"Raw")).bold()
                            Spacer()
                            Text(clockText(range.left)+" – "+clockText(range.left+range.span)).monospacedDigit()
                        }
                        tiles(6)
                        HStack(spacing:0){
                            AxisLabels(traces:chart,stacked:stacked,right:false)
                            plot(chart,w).frame(width:w)
                            AxisLabels(traces:chart,stacked:stacked,right:true)
                        }.frame(height:630).padding(.top,30)
                        TimeLabels(times:times).frame(width:w).offset(x:(chart.margin(stacked,false)-chart.margin(stacked,true))/2)
                    }.padding()
                    exportPNG(image,size:CGSize(width:1300,height:860))
                }
            }.disabled(chart==nil)
            Toggle("Inspector",systemImage:"sidebar.right",isOn:$detail)
                .toggleStyle(.button).help("Show or hide recording details")
            }
        }.inspector(isPresented:$detail){inspection}
        .focusable().focusEffectDisabled().focused($focused)
        .onChange(of:smooth){_,_ in focused=true}
        .onKeyPress{press in
            if settings{return .ignored}
            switch press.key{
            case .leftArrow:choose(cursor-1)
            case .rightArrow:choose(cursor+1)
            case "0":fit()
            case "+","=":zoom(0.5,cursorAnchor,range)
            case "-":zoom(2,cursorAnchor,range)
            case .escape:if settings{settings=false}else{if let close{close()}else{dismiss()}}
            default:
                guard let n=Int(press.characters),(1...6).contains(n) else{return .ignored}
                toggle(n-1)
            }
            return .handled
        }.onChange(of:counterRequest,initial:true){_,sample in
            guard let sample else{return}
            choose(sample)
            counterRequest=nil
        }.onAppear{
            focused=true
            if let savedPosition,let previous=try? JSONDecoder().decode(ViewerPosition.self,from:savedPosition),
               !previous.following,previous.fits(file.start,file.duration){
                setRange(previous.left,previous.span)
            }
        }
    }
}


private func energyPercentage(_ wh:Double,_ sum:Double)->String?{
        guard sum>0,sum.isFinite,wh.isFinite else{return nil}
        let percent=100*wh/sum
        let share=wh>0 && wh<sum && percent<0.005 ? "<0.01" : wh>0 && wh<sum && percent>=99.995 ? ">99.99" : num(percent,2)
        return share+"%"
}

private struct PairRequest:Equatable {
    let ids:[ObjectIdentifier], times:[ComparisonTimeline], bits:Int, smooth:Bool, energy:Bool
    let range:ComparisonWindow
}

private struct PairDrawing {
    let request:PairRequest
    let traces:[Traces]
    let axes:[C2Axis]
    init(_ request:PairRequest,_ traces:[Traces]){
        self.request=request
        self.traces=traces
        axes=(0..<6).map{k in
            let values=traces.map{$0.axes[k]}.filter{$0.present != 0}
            var axis=C2Axis()
            axis.min=values.map(\.min).min() ?? 0
            axis.max=values.map(\.max).max() ?? 1
            axis.present=values.isEmpty ? 0:1
            return axis
        }
    }
}

struct CSVComparison:View {
    @State private var files:[Snapshot]
    let done:()->Void
    @State private var stacked=false
    @State private var pinned=false
    @FocusState private var plotFocused:Bool
    @State private var bits=4
    @State private var custom=4
    @State private var energyReady=false
    private let presets=[("Power",12),("V/A/W",7),("V/A/W/Wh",15),("Capacity",24),("All",63),("Custom",0)]
    private func recordingInk(_ i:Int)->Color{i==0 ? traceInk:Ink.energy}
    private var normalized:Bool{alignment == .progress || alignment == .energy}
    @State private var smooth=false
    @State private var alignment=ComparisonAlignment.elapsed
    @State private var activeStarts:[Double]?
    @State private var threshold=0.1
    @State private var shown=[true,true]
    @State private var expanded=false
    @State private var loading=false
    @State private var error=""
    @State private var range=ComparisonWindow()
    @State private var drag:ComparisonWindow?
    @State private var hover:Double?
    @State private var position=0.0
    @State private var main:PairDrawing?
    @State private var mini:PairDrawing?
    @State private var worker=Projector()

    init(a:Snapshot,b:Snapshot,done:@escaping ()->Void){
        _files=State(initialValue:[a,b])
        self.done=done
    }
    private var keys:[Int]{(0..<6).filter{bits & (1<<$0) != 0}}
    private var ids:[ObjectIdentifier]{files.map{ObjectIdentifier($0)}}
    private var times:[ComparisonTimeline]{
        let starts=alignment == .active ? activeStarts ?? files.map(\.start):files.map(\.start)
        let ends=files.map{$0.at($0.count-1,6)}
        let longest=max(1,ends[0]-starts[0],ends[1]-starts[1])
        return (0...1).map{i in
            ComparisonTimeline(start:starts[i],end:ends[i],scale:alignment == .progress ? max(1,ends[i]-starts[i]):longest)
        }
    }
    private var minimum:Double{min(1,(0...1).map{c2step(files[$0].ptr)/times[$0].scale}.min() ?? 1)}
    private func request(_ viewport:ComparisonWindow)->PairRequest{
        PairRequest(ids:ids,times:times,bits:bits,smooth:smooth,energy:alignment == .energy && energyReady,range:viewport)
    }
    private func render(_ req:PairRequest) async -> PairDrawing? {
        let sources=files
        guard ids==req.ids else{return nil}
        var pair=[Traces]()
        for i in 0...1 {
            let t=req.times[i]
            let config=Projection(bits:req.bits,mode:req.energy ? 4:1,width:2048,divisions:6,original:false,
                smooth:req.smooth,left:req.energy ? req.range.left:t.start+t.scale*req.range.left,
                span:req.energy ? req.range.span:t.scale*req.range.span,
                pins:Array(repeating:"",count:12))
            guard let trace=await worker.render(sources[i],config),!Task.isCancelled else{return nil}
            pair.append(trace)
        }
        return PairDrawing(req,pair)
    }
    private func index(_ i:Int,_ fraction:Double,_ timeline:ComparisonTimeline?=nil)->Int?{
        let file=files[i]
        if alignment == .energy {
            guard energyReady else{return nil}
            let n=c2energyIndex(file.ptr,fraction)
            return n<0 ? nil:Int(n)
        }
        guard let t=(timeline ?? times[i]).time(fraction) else{return nil}
        let n=file.nearest(t), stamp=file.at(n,6)
        let right=stamp<t ? n+1:n
        if abs(stamp-t)>0.000001 && right<file.count && c2splitBefore(file.ptr,Int32(right)) != 0{return nil}
        return n
    }
    private func value(_ i:Int,_ k:Int)->Double{
        guard let n=index(i,position) else{return .nan}
        return files[i].at(n,k)
    }
    private func share(_ i:Int)->String{
        let base=alignment == .energy ? files[i].at(0,3):0
        return energyPercentage(value(i,3)-base,files[i].at(files[i].count-1,3)-base) ?? "—"
    }
    private func stamp(_ f:Double)->String{
        normalized ? num(f*100,range.span<0.01 ? 4:2)+"%":clockText(f*times[0].scale)
    }
    private func change(_ i:Int){
        let panel=NSOpenPanel()
        panel.allowedContentTypes=[.commaSeparatedText]
        panel.prompt="Replace "+(i==0 ? "A":"B")
        guard panel.runModal() == .OK,let url=panel.url else{return}
        loading=true
        Task{
            defer{loading=false}
            guard let file=await readCSV(url) else{error="Choose a compatible seven-column CSV. Both recordings have been kept.";return}
            activeStarts=nil
            energyReady=false
            if alignment == .energy || alignment == .active{alignment = .elapsed}
            files[i]=file
            shown[i]=true
            reset()
        }
    }
    private func reset(){pinned=false;range=ComparisonWindow();position=0;hover=nil;drag=nil}
    private func inspect(_ x:Double){
        guard !pinned else{return}
        hover=min(1,max(0,x))
        position=range.left+range.span*(hover ?? 0)
    }
    private func move(_ next:ComparisonWindow){
        range=next
        if !pinned{position=min(next.left+next.span,max(position,next.left))}
    }
    private func step(_ forward:Bool){
        let timelines=times
        var choices=[Double]()
        for i in 0...1 where shown[i] {
            let file=files[i],t=timelines[i]
            let first=file.at(0,3),gain=file.at(file.count-1,3)-first
            let energy=alignment == .energy
            if let next=adjacentCoordinate(count:file.count,position:position,forward:forward,at:{n in
                energy ? (file.at(n,3)-first)/gain:(file.at(n,6)-t.start)/t.scale
            }){choices.append(next)}
        }
        guard let target=forward ? choices.min():choices.max() else{return}
        position=target
        if target<range.left || target>range.left+range.span{
            range=ComparisonWindow(target-range.span/2,range.span)
        }
    }
    private func zoom(_ factor:Double,_ anchor:Double,_ original:ComparisonWindow){
        move(original.zoom(factor,anchor:anchor,minimum:minimum))
    }
    private func card(_ i:Int)->some View{
        let file=files[i], name=i==0 ? "A ━":"B ┄"
        return VStack(alignment:.leading,spacing:4){
            HStack{
                Text(i==0 ? "A":"B").bold().foregroundStyle(recordingInk(i))
                Canvas{c,s in
                    var line=Path()
                    line.move(to:CGPoint(x:0,y:5))
                    line.addLine(to:CGPoint(x:s.width,y:5))
                    c.stroke(line,with:.color(recordingInk(i)),style:StrokeStyle(lineWidth:2.5,dash:i==0 ? []:[8,5]))
                }.frame(width:35,height:10).accessibilityLabel(i==0 ? "Solid line":"Dashed line")
                Text(file.title).bold().lineLimit(1).truncationMode(.middle).help(file.title)
                Spacer()
                Button("Replace…"){change(i)}.disabled(loading)
                Button(shown[i] ? "Hide":"Show",systemImage:shown[i] ? "eye":"eye.slash"){shown[i].toggle()}
                    .labelStyle(.iconOnly).disabled(!shown[1-i]).help("Toggle trace "+name)
            }
            Text(durationLabel(Int((file.at(file.count-1,6)-file.start)/1000))+" · "+file.count.formatted()+" samples · "+file.date)
                .foregroundStyle(pale).lineLimit(1)
            HStack{
                let base=alignment == .energy ? file.at(0,3):0
                let total=file.at(file.count-1,3)-base
                let ratio=total>0 ? (value(i,3)-base)/total:0
                ProgressView(value:ratio.isFinite ? min(1,max(0,ratio)):0).tint(recordingInk(i))
                Text(metric(value(i,3),3)+" · "+share(i)).foregroundStyle(recordingInk(i)).lineLimit(1)
            }
        }.font(.callout).padding(9).background(panel,in:RoundedRectangle(cornerRadius:12))
    }
    private func tile(_ k:Int)->some View{
        let selected=bits & (1<<k) != 0
        return Button{
            if NSEvent.modifierFlags.contains(.option){bits=1<<k}
            else if bits != 1<<k{bits ^= 1<<k}
            if !presets.contains(where:{$0.1==bits}){custom=bits}
        }label:{
            VStack(alignment:.leading,spacing:3){
                Label(channels[k],systemImage:selected ? "checkmark.square.fill":"square").font(.caption.bold())
                ForEach(0...1,id:\.self){i in
                    HStack(spacing:3){
                        Text(i==0 ? "A":"B").foregroundStyle(recordingInk(i))
                        Spacer(minLength:0)
                        Text(metric(value(i,k),k)).foregroundStyle(selected ? Color.white:pale)
                    }.font(.system(size:15,weight:.bold)).opacity(selected ? 1:0.78)
                }
            }.lineLimit(1).minimumScaleFactor(0.55).frame(maxWidth:.infinity,alignment:.leading)
                .padding(7).foregroundStyle(selected ? palette[k]:pale)
                .background(selected ? palette[k].opacity(0.15):panel,in:RoundedRectangle(cornerRadius:10))
                .overlay(RoundedRectangle(cornerRadius:10).stroke(selected ? palette[k]:plotGridInk))
        }.buttonStyle(.plain).help("Toggle "+channels[k]+" · Option-click to isolate")
    }

    private func difference(_ k:Int)->String{
        let a=value(0,k),b=value(1,k)
        guard (b-a).isFinite else{return "—"}
        let percent=comparisonPercent(a,b).map{deltaSign($0)+num(abs($0),2)+"%"} ?? "—"
        return deltaSign(b-a)+metric(abs(b-a),k)+" ("+percent+")"
    }
    private var lanes:Bool{stacked && keys.count>1}
    private func endpoint(_ i:Int,_ req:PairRequest)->Double{
        let t=req.times[i]
        return ((normalized ? 1:(t.end-t.start)/t.scale)-req.range.left)/req.range.span
    }
    private func placement(_ drawing:PairDrawing,_ size:CGSize,_ box:CGSize,_ x:Double)->CGPoint{
        let req=drawing.request,channels=keys
        let rows=lanes ? channels.count:1
        let h=size.height/Double(rows)
        var points=[CGPoint](),ends=[Double]()
        for i in 0...1 where shown[i]{
            let end=endpoint(i,req)
            if (0...1).contains(end){ends.append(end*size.width)}
            for j in 0...24{
                let f=Double(j)/24
                guard let n=index(i,req.range.left+f*req.range.span,req.times[i]) else{continue}
                for (row,k) in channels.enumerated(){
                    let axis=drawing.axes[k],v=files[i].at(n,k)
                    if axis.max>axis.min && v.isFinite {
                        let y=(axis.max-v)/(axis.max-axis.min)
                        points.append(CGPoint(x:f*size.width,y:h*(Double(lanes ? row:0)+y)))
                    }
                }
            }
        }
        return comparisonTipOrigin(plot:size,box:box,cursor:x,ends:ends,points:points)
    }
    private func tip(_ drawing:PairDrawing,_ size:CGSize,_ x:Double)->some View{
        let w=460.0
        let height=Double(105+keys.count*42)
        let scale=max(0,min(1,size.height/height,(size.width-6)/w))
        let origin=placement(drawing,size,CGSize(width:w*scale,height:height*scale),x)
        return VStack(spacing:3){
            HStack{Text((pinned ? "Pinned · ":"")+alignment.rawValue);Spacer();Text(stamp(position))}
            Divider()
            HStack{
                ForEach(0...1,id:\.self){i in
                    VStack(alignment:.trailing,spacing:4){
                        Text((i==0 ? "A ━  ":"B ┄  ")+files[i].title).truncationMode(.middle)
                        Text(metric(value(i,3),3)+" · "+share(i))
                        if alignment == .energy {
                            Text(index(i,position).map{clockText(files[i].at($0,6)-files[i].start)} ?? "—")
                        }
                        ForEach(keys.filter{$0 != 3},id:\.self){k in
                            Text(metric(value(i,k),k)).foregroundStyle(keys.count==1 ? recordingInk(i):palette[k])
                        }
                    }.foregroundStyle(recordingInk(i)).frame(maxWidth:.infinity,alignment:.trailing)
                }
            }
            Divider()
            ForEach(keys,id:\.self){k in
                HStack{Text("Δ B − A · "+channels[k]);Spacer();Text(difference(k))}
            }.foregroundStyle(Color.white)
        }.font(.system(size:13,weight:.semibold)).lineLimit(1).minimumScaleFactor(0.55)
            .padding(.horizontal,10).frame(width:w,height:height)
            .background(Midnight.rgb(0x080E16).opacity(0.95),in:RoundedRectangle(cornerRadius:12))
            .overlay(RoundedRectangle(cornerRadius:12).stroke(plotGridInk))
            .scaleEffect(scale,anchor:.topLeading).offset(x:origin.x,y:origin.y).allowsHitTesting(false)
    }

    private func lines(_ drawing:PairDrawing,_ small:Bool,_ markers:Bool,_ channel:Int?=nil)->some View{
        Canvas{c,s in
            let w=s.width,h=s.height
            let bounds=CGRect(origin:.zero,size:s)
            c.fill(Path(bounds),with:.color(Midnight.window))
            c.clip(to:Path(bounds))
            if !small {
                var grid=Path()
                let n=max(2,min(10,Int(w/115)))
                for i in 0...n{
                    let x=w*Double(i)/Double(n)
                    grid.move(to:CGPoint(x:x,y:0));grid.addLine(to:CGPoint(x:x,y:h))
                }
                let divisions=channel == nil ? 6:2
                for i in 0...divisions{
                    let y=h*Double(i)/Double(divisions)
                    grid.move(to:CGPoint(x:0,y:y));grid.addLine(to:CGPoint(x:w,y:y))
                }
                c.stroke(grid,with:.color(plotGridInk),style:plotGridStyle)
                c.stroke(Path(bounds),with:.color(pale.opacity(0.5)))
            }
            let req=drawing.request
            for k in keys where channel == nil || channel == k {
                let scale=drawing.axes[k], dy=scale.max-scale.min
                guard dy>0 else{continue}
                for i in 0...1 where shown[i] {
                    let trace=drawing.traces[i], axis=trace.axes[k]
                    guard axis.present != 0 else{continue}
                    let ink=keys.count==1 ? (i==0 ? traceInk:Ink.energy):palette[k]
                    let t=CGAffineTransform(a:w,b:0,c:0,d:h*(axis.max-axis.min)/dy,tx:0,ty:h*(scale.max-axis.max)/dy)
                    let path=trace.lines[k].applying(t)
                    if trace.sampleCount==1,let p=path.currentPoint{
                        c.fill(Path(ellipseIn:CGRect(x:-3,y:p.y-3,width:6,height:6)),with:.color(ink))
                    }else{
                        let style=StrokeStyle(lineWidth:small ? 1.3:2,lineCap:.round,dash:i==0 ? []:[8,5])
                        c.stroke(path,with:.color(ink),style:style)
                    }
                    if markers,!small,let n=index(i,position) {
                        let v=req.smooth ? c2filtered(files[i].ptr,Int32(n),Int32(k)):files[i].at(n,k)
                        guard v.isFinite else{continue}
                        let x=(position-req.range.left)*w/req.range.span
                        let y=h*(scale.max-v)/dy
                        let box=CGRect(x:x-5,y:y-5,width:10,height:10)
                        let dot=i==0 ? Path(ellipseIn:box):Path(box)
                        c.fill(dot,with:.color(ink));c.stroke(dot,with:.color(Midnight.window),lineWidth:1.5)
                    }
                }
            }
            if !small {
                for i in 0...1 where shown[i] {
                    let x=w*endpoint(i,req)
                    guard x>=0,x<=w+0.001 else{continue}
                    let color=recordingInk(i)
                    c.fill(Path(CGRect(x:min(x,w-1),y:0,width:1,height:h)),with:.color(color.opacity(0.45)))
                }
            }
            if small{
                let rect=CGRect(x:w*range.left,y:0,width:w*range.span,height:h)
                c.fill(Path(rect),with:.color(actionInk.opacity(0.12)))
                c.stroke(Path(rect),with:.color(actionInk),lineWidth:2)
                for x in [rect.minX,rect.maxX]{
                    let grip=CGRect(x:max(0,min(w-11,x-5.5)),y:h/2-17,width:11,height:34)
                    c.fill(Path(roundedRect:grip,cornerRadius:4),with:.color(actionInk))
                    c.fill(Path(CGRect(x:grip.midX-1,y:h/2-9,width:2,height:18)),with:.color(Midnight.window))
                }
            }
            if markers{
                let x=w*(position-req.range.left)/req.range.span
                c.fill(Path(CGRect(x:x,y:0,width:pinned ? 2:1,height:h)),with:.color(pinned ? actionInk:Color.white.opacity(0.8)))
            }
        }
    }
    private func scales(_ drawing:PairDrawing,_ right:Bool)->some View{
        let split=(keys.count+1)/2
        let cols=right ? Array(keys.dropFirst(split)):Array(keys.prefix(split))
        return HStack(spacing:3){
            ForEach(cols,id:\.self){k in
                let axis=drawing.axes[k]
                GeometryReader{g in
                    let edge:Alignment=right ? .leading:.trailing
                    Text(units[k]).bold().frame(width:g.size.width,alignment:edge).offset(y:-23)
                    ForEach(0...6,id:\.self){j in
                        if j%2==0 || g.size.height>115 {
                            Text(axis.present==0 ? "—":tickLabel(axis,j,6,false))
                                .lineLimit(1).minimumScaleFactor(0.55)
                                .frame(width:g.size.width,height:16,alignment:edge)
                                .offset(y:g.size.height*Double(6-j)/6-8)
                        }
                    }
                }.foregroundStyle(palette[k]).frame(width:54)
            }
        }.font(.system(size:12,weight:.medium))
    }
    private func timeline(_ drawing:PairDrawing)->some View{
        Canvas{c,s in
            let n=max(2,min(10,Int(s.width/115)))
            for j in 0...n {
                let f=Double(j)/Double(n)
                let viewport=drawing.request.range
                let point=viewport.left+f*viewport.span
                let unit=drawing.request.times[0].scale
                let label=normalized ? stamp(point):comparisonTick(point*unit,step:unit*viewport.span/Double(n))
                c.draw(Text(label).font(.system(size:12).monospacedDigit()).foregroundColor(pale),
                       at:CGPoint(x:f*s.width,y:10),anchor:j==0 ? .leading:j==n ? .trailing:.center)
            }
        }.frame(height:20)
    }
    private func plots(_ drawing:PairDrawing,_ markers:Bool)->some View{
        VStack(spacing:0){
            if lanes{
                ForEach(keys,id:\.self){k in lines(drawing,false,markers,k).padding(.vertical,3)}
            }else{lines(drawing,false,markers)}
        }
    }
    private func interactive(_ drawing:PairDrawing)->some View{
        GeometryReader{g in
            let w=max(1,g.size.width)
            plots(drawing,true)
                .contentShape(Rectangle())
                .gesture(DragGesture().onChanged{v in
                    let base=drag ?? range
                    drag=base
                    move(ComparisonWindow(base.left-v.translation.width*base.span/w,base.span))
                }.onEnded{_ in drag=nil})
                .simultaneousGesture(MagnifyGesture().onChanged{v in
                    let base=drag ?? range
                    drag=base
                    zoom(1/v.magnification,v.startAnchor.x,base)
                }.onEnded{_ in drag=nil})
                .onTapGesture(count:2){p in zoom(0.5,p.x/w,range)}
                .onTapGesture{p in
                    pinned=false
                    inspect(p.x/w)
                    pinned=true
                    plotFocused=true
                }
                .overlay{
                    PlotWheel(inspect:{f in
                        if let f,drag==nil{inspect(f)}else{hover=nil}
                    }){event,anchor,width in
                        let x=event.scrollingDeltaX,y=event.scrollingDeltaY
                        guard width>0,x.isFinite,y.isFinite else{return}
                        if abs(x)>abs(y){
                            let dx=x*(event.hasPreciseScrollingDeltas ? 1:18)
                            move(ComparisonWindow(range.left-dx*range.span/width,range.span))
                        }else{
                            let delta=y*(event.hasPreciseScrollingDeltas ? 0.012:0.18)
                            zoom(exp(-min(0.8,max(-0.8,delta))),anchor,range)
                        }
                        inspect(anchor)
                    }
                }
            let f=(position-drawing.request.range.left)/drawing.request.range.span
            if (pinned || hover != nil),drag==nil,(0...1).contains(f){tip(drawing,g.size,f*w)}
        }
    }
    // Reserve a separate strip so labels remain readable even at coincident endpoints.
    private func endings(_ drawing:PairDrawing)->some View{
        GeometryReader{g in
            let width=min(225,g.size.width/2-3)
            let a=endpoint(0,drawing.request),b=endpoint(1,drawing.request)
            ForEach(0...1,id:\.self){i in
                let f=i==0 ? a:b
                if shown[i] && (0...1).contains(f){
                    let other=i==0 ? b:a
                    let both=shown[1-i] && (0...1).contains(other)
                    let first=a<=b ? i==0:i==1
                    let limit=both && first ? g.size.width/2-width:g.size.width-width
                    let start=both && !first ? g.size.width/2:0
                    let file=files[i]
                    let duration=durationLabel(Int((file.at(file.count-1,6)-file.start)/1000))
                    Text((i==0 ? "A  ":"B  ")+duration+" · "+metric(file.at(file.count-1,3),3))
                        .font(.system(size:13,weight:.semibold)).foregroundStyle(recordingInk(i))
                        .lineLimit(1).minimumScaleFactor(0.5).frame(width:width,height:22)
                        .background(recordingInk(i).opacity(0.10),in:RoundedRectangle(cornerRadius:5))
                        .offset(x:max(start,min(limit,f*g.size.width-width)))
                }
            }
        }.frame(height:24)
    }
    private func laneScale(_ drawing:PairDrawing)->some View{
        VStack(spacing:0){
            ForEach(keys,id:\.self){k in
                GeometryReader{g in
                    let axis=drawing.axes[k]
                    VStack(alignment:.trailing,spacing:0){
                        Text(axis.present==0 ? "—":tickLabel(axis,6,6,false))
                        Spacer(minLength:0)
                        Text(units[k]).bold()
                        Spacer(minLength:0)
                        if g.size.height>42{Text(tickLabel(axis,0,6,false))}
                    }.font(.caption).lineLimit(1).minimumScaleFactor(0.6)
                        .foregroundStyle(palette[k]).frame(width:54,height:g.size.height,alignment:.trailing)
                }
            }
        }.frame(width:54)
    }
    private var leftInset:Double{12+57*Double(lanes ? 1:(keys.count+1)/2)}
    private var rightInset:Double{lanes || keys.count==1 ? 8:12+57*Double(keys.count/2)}
    private func chart(_ drawing:PairDrawing,export:Bool)->some View{
        HStack(spacing:7){
            if lanes{laneScale(drawing).padding(.top,30).padding(.bottom,26)}
            else{scales(drawing,false).padding(.top,30).padding(.bottom,26)}
            VStack(spacing:6){
                endings(drawing)
                if export{plots(drawing,false)}else{interactive(drawing)}
                timeline(drawing)
            }
            if !lanes && keys.count>1{scales(drawing,true).padding(.top,30).padding(.bottom,26)}
        }.padding(.top,4).padding(.horizontal,8).padding(.bottom,3)
            .background(panel,in:RoundedRectangle(cornerRadius:12))
    }
    private func overview(_ drawing:PairDrawing)->some View{
        GeometryReader{g in
            lines(drawing,true,true).contentShape(Rectangle())
                .gesture(DragGesture(minimumDistance:1).onChanged{v in
                    let w=max(1,g.size.width)
                    let start=v.startLocation.x/w,end=min(1,max(0,v.location.x/w))
                    let base=drag ?? range
                    drag=base
                    let right=base.left+base.span
                    let dl=abs(start-base.left),dr=abs(start-right)
                    if min(dl,dr)*w<=12 {
                        if dl<=dr {
                            let left=min(right-minimum,end)
                            move(ComparisonWindow(left,right-left))
                        }else{
                            move(ComparisonWindow(base.left,max(minimum,end-base.left)))
                        }
                    }else if base.span<1 && start>=base.left && start<=base.left+base.span{
                        move(ComparisonWindow(base.left+end-start,base.span))
                    }else{
                        move(ComparisonWindow(min(start,end),max(minimum,abs(end-start))))
                    }
                }.onEnded{_ in drag=nil})
                .onTapGesture(count:2){reset()}
        }.frame(height:58).padding(.leading,leftInset).padding(.trailing,rightInset).help("Drag an edge to resize, drag inside to pan, or double-click to reset.")
    }

    private func row(_ name:String,_ a:Double,_ b:Double,_ format:@escaping (Double)->String)->some View{
        HStack{
            Text(name).frame(maxWidth:.infinity,alignment:.leading)
            ForEach(0...2,id:\.self){i in
                let v=[a,b,b-a][i]
                Text(v.isFinite ? (i==2 ? deltaSign(v)+format(abs(v)):format(v)):"—").frame(maxWidth:.infinity,alignment:.trailing)
            }
        }
    }
    private var summary:some View{
        let a=files[0],b=files[1]
        let dt=(b.at(b.count-1,6)-b.start)-(a.at(a.count-1,6)-a.start)
        func delta(_ v:Double,_ k:Int)->String{v.isFinite ? deltaSign(v)+metric(abs(v),k):"—"}
        let values=[deltaSign(dt)+clockText(abs(dt)),
                delta(b.total.wh-a.total.wh,3),delta(b.total.avg-a.total.avg,2),delta(b.total.peak-a.total.peak,2)]
        return HStack{
            Text("Full session Δ B − A").bold()
            ForEach(0..<4,id:\.self){i in
                Divider().frame(height:24)
                VStack(spacing:2){
                    Text(["Duration","Energy","Average power","Peak power"][i]).foregroundStyle(pale)
                    Text(values[i]).bold()
                }.frame(maxWidth:.infinity)
            }
        }.font(.system(size:13)).lineLimit(1).minimumScaleFactor(0.7)
            .padding(6).background(panel,in:RoundedRectangle(cornerRadius:8))
    }
    private var statistics:some View{
        let a=files[0],b=files[1]
        return VStack(spacing:3){
            HStack{
                ForEach(["Full session","A","B","Δ B − A"],id:\.self){s in
                    Text(s).bold().frame(maxWidth:.infinity,alignment:s=="Full session" ? .leading:.trailing)
                }
            }
            row("Duration",a.at(a.count-1,6)-a.start,b.at(b.count-1,6)-b.start){($0<0 ? "−":"")+clockText(abs($0))}
            row("Energy",a.total.wh,b.total.wh){metric($0,3)}
            row("Charge",a.total.mah,b.total.mah){num($0,3)+" mAh"}
            row("Sample average",a.total.avg,b.total.avg){metric($0,2)}
            row("Peak power",a.total.peak,b.total.peak){metric($0,2)}
        }.font(.callout).lineLimit(1).minimumScaleFactor(0.65).padding(8).background(panel,in:RoundedRectangle(cornerRadius:10))
    }
    private func save(_ drawing:PairDrawing){
        let image=VStack(alignment:.leading,spacing:12){
            Text("C2 Link · "+alignment.rawValue+" · "+(smooth ? "Smooth":"Raw")).font(.headline)
            ForEach(0...1,id:\.self){i in
                Text((i==0 ? "A ━  ":"B ┄  ")+files[i].title+(shown[i] ? "":" (hidden)")).lineLimit(1)
            }
            chart(drawing,export:true)
            statistics
        }.monospacedDigit().foregroundStyle(.white).padding().background(Midnight.window)
        exportPNG(image,size:CGSize(width:1400,height:930))
    }
    private var controls:some View{
        HStack{
            Picker("Align",selection:$alignment){
                ForEach(ComparisonAlignment.allCases,id:\.self){mode in
                    Text(mode.rawValue).tag(mode).disabled((mode == .active && activeStarts==nil) || (mode == .energy && !energyReady))
                }
            }.fixedSize().help("First active sample uses power magnitude ≥ "+thresholdText(threshold)+" in both files. Energy (%) aligns the Wh gained since each first sample. Both files need nondecreasing energy with a positive gain.")
            Picker("Display",selection:$smooth){Text("Raw").tag(false);Text("Smooth").tag(true)}
                .pickerStyle(.segmented).labelsHidden().frame(width:135)
            Spacer()
            if pinned{
                Button("Unpin",systemImage:"pin.slash"){pinned=false;hover=nil}
                    .help("Resume hover inspection (Esc)")
            }
            Text(stamp(position)).bold()
            if keys.count==1{
                Text("Δ B − A  "+difference(keys[0])).lineLimit(1).minimumScaleFactor(0.65)
            }
            Spacer()
            Button("−"){zoom(2,0.5,range)}.disabled(range.span>=1)
            Button("+"){zoom(0.5,0.5,range)}.disabled(range.span<=minimum)
            Button("Reset zoom"){reset()}
        }.controlSize(.small).lineLimit(1)
    }
    var body:some View{
        let req=request(range),nav=request(ComparisonWindow())
        VStack(spacing:7){
            controls
            HStack{
                Picker("Measurements",selection:Binding(get:{
                    presets.contains(where:{$0.1==bits}) ? bits:0
                },set:{bits=$0==0 ? custom:$0})){
                    ForEach(presets,id:\.1){p in Text(p.0).tag(p.1)}
                }.pickerStyle(.segmented).labelsHidden().help("Custom restores your last manual trace combination.")
                Spacer()
                ViewThatFits(in:.horizontal){
                    Text("Click to pin · ← → step · Esc to resume").font(.caption).foregroundStyle(pale).fixedSize()
                    Color.clear.frame(width:0,height:1)
                }
                Picker("Layout",selection:$stacked){
                    Text("Overlay").tag(false)
                    Text("Stacked").tag(true)
                }.pickerStyle(.segmented).labelsHidden().frame(width:160)
            }.controlSize(.small).tint(actionInk)
            HStack{
                card(0)
                Button("Swap",systemImage:"arrow.left.arrow.right"){
                    files.swapAt(0,1)
                    activeStarts?.swapAt(0,1)
                    shown.swapAt(0,1)
                }.labelStyle(.iconOnly).help("Swap A and B").disabled(loading)
                card(1)
            }
            HStack(spacing:5){ForEach(0..<6,id:\.self){k in tile(k)}}
            if let main,main.request.ids==ids,main.request.bits==bits,main.request.energy==req.energy{
                chart(main,export:false)
            }else{ProgressView().frame(maxWidth:.infinity,maxHeight:.infinity)}
            if let mini,mini.request==nav{overview(mini)}
            DisclosureGroup("Session comparison",isExpanded:$expanded){statistics}
            if !expanded{
                summary
            }
        }.monospacedDigit().padding(10).background(Midnight.window).environment(\.colorScheme,.dark)
        .focusable().focusEffectDisabled().focused($plotFocused)
        .onKeyPress{press in
            guard pinned else{return .ignored}
            switch press.key{
            case .leftArrow:step(false)
            case .rightArrow:step(true)
            case .escape:pinned=false;hover=nil
            default:return .ignored
            }
            return .handled
        }
        .navigationTitle("Compare CSVs")
        .toolbar{
            Button("Export PNG",systemImage:"photo"){if let main{save(main)}}.disabled(main?.request != req)
            Button("Done",action:done)
        }
        .alert("Could not replace CSV",isPresented:Binding(get:{!error.isEmpty},set:{_ in error=""})){
            Button("OK"){error=""}
        } message:{Text(error)}
        .onChange(of:alignment){_,_ in reset()}
        .task(id:ids){
            let pair=files
            let limit=UserDefaults.standard.object(forKey:"Threshold") as? Double ?? 0.1
            threshold=limit
            let starts=await Task.detached{
                pair.compactMap{file -> Double? in
                    let n=c2firstActive(file.ptr,limit)
                    return n<0 ? nil:file.at(Int(n),6)
                }
            }.value
            let ready=await Task.detached{pair.allSatisfy{c2energyReady($0.ptr) != 0}}.value
            guard !Task.isCancelled else{return}
            energyReady=ready
            if !ready && alignment == .energy{alignment = .elapsed}
            activeStarts=starts.count==2 ? starts:nil
            if starts.count<2 && alignment == .active{alignment = .elapsed}
        }
        .task(id:req){
            if req==nav{main=mini?.request==req ? mini:nil}
            else if let result=await render(req),!Task.isCancelled{main=result}
        }
        .task(id:nav){
            if let result=await render(nav),!Task.isCancelled{
                mini=result
                if range==nav.range{main=result}
            }
        }
    }
}
