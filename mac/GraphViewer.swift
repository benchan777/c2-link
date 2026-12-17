import SwiftUI

final class Snapshot:@unchecked Sendable {
    let ptr:UnsafeMutableRawPointer
    let count:Int
    let start:Double
    let duration:Double
    let total:C2Totals
    init(_ handle:UnsafeMutableRawPointer){
        ptr=handle
        count=Int(c2count(handle))
        start=c2at(handle,0,6)
        duration=max(1,c2at(handle,Int32(count-1),6)-start)
        total=c2totals(handle,0,Int32(count-1))
    }
    deinit{c2free(ptr)}
    func at(_ i:Int,_ k:Int)->Double{c2at(ptr,Int32(i),Int32(k))}
    func nearest(_ t:Double)->Int{Int(c2nearest(ptr,t))}
}

private struct Projection:Equatable,Sendable{
    let bits,mode,width:Int
    let smooth:Bool
    let left,span:Double
    let pins:[String]
    var visible:[Int]{(0..<6).filter{bits & (1<<$0) != 0}}
}
// A projection is filled synchronously by the C sampler and immutable after publication.
private final class Traces:@unchecked Sendable {
    var lines=Array(repeating:Path(),count:6)
    var edges=Array(repeating:[CGPoint](),count:6)
    var axes=Array(repeating:C2Axis(),count:6)
    var clipped:Int32=0
    let config:Projection
    init(_ file:Snapshot,_ config:Projection){
        self.config=config
        let limits=config.pins.map{Double($0) ?? .nan}
        let ctx=Unmanaged.passUnretained(self).toOpaque()
        var result=axes
        clipped=c2render(file.ptr,Int32(config.bits),Int32(config.mode),limits,config.smooth ? 1:0,config.left,config.span,Int32(config.width),&result,{context,index,code,x,y in
            let t=Unmanaged<Traces>.fromOpaque(context!).takeUnretainedValue()
            let k=Int(index),point=CGPoint(x:x,y:y)
            if code>=9{t.lines[k].move(to:point);t.lines[k].addLine(to:point)}else{t.lines[k].addLine(to:point)}
            if code != 0 && code != 10{t.edges[k].append(point)}
        },ctx)
        axes=result
    }
}
// During continuous zoom skip queued work for superseded viewports.
private actor Projector {
    func render(_ file:Snapshot,_ config:Projection)->Traces?{
        guard !Task.isCancelled else{return nil}
        return Traces(file,config)
    }
}
private struct AxisLabels:View{
    let traces:Traces
    let stacked:Bool
    var body:some View{
        Canvas{c,size in
            let keys=traces.config.visible
            let height=Double(size.height)
            let row=height/Double(keys.count)
            for (i,k) in keys.enumerated(){
                let axis=traces.axes[k]
                guard axis.present != 0 else{continue}
                let y=Double(i)*row
                let gap=min(17,(height-4)/(2*Double(keys.count)))
                let top=stacked ? y+10 : 10+Double(i)*gap
                let bottom=stacked ? y+row-10 : height-10-Double(keys.count-i-1)*gap
                for (value,pos) in [(axis.max,top),(axis.min,bottom)]{
                    let text=String(format:"%.6g",value)+" "+units[k]
                    c.draw(Text(text).font(.callout.monospacedDigit()).foregroundColor(inks[k]),at:CGPoint(x:size.width-8,y:pos),anchor:.trailing)
                }
            }
        }.frame(width:102).background(surface)
    }
}
private struct Plot:View{
    let traces:Traces
    let stacked:Bool
    var values:[Double]=[]
    var cursor:Double?
    var reference:Double?
    var interval:ClosedRange<Double>?
    var body:some View{
        Canvas{c,s in
            let cfg=traces.config,mini=cfg.mode==3,keys=cfg.visible
            let w=Double(s.width),h=Double(s.height)
            func x(_ time:Double)->Double{(time-cfg.left)*w/cfg.span}
            if let interval{
                let rect=CGRect(x:x(interval.lowerBound),y:0,width:max(1,x(interval.upperBound)-x(interval.lowerBound)),height:h)
                c.fill(Path(rect),with:.color(.mint.opacity(0.16)))
            }
            for (i,k) in keys.enumerated(){
                let row=stacked ? h/Double(keys.count):h
                let y=stacked ? row*Double(i):0.0
                let area=CGRect(x:0,y:y+3,width:w,height:max(1,row-6))
                if !mini && (stacked || i==0){
                    var grid=Path(area)
                    for j in 1...3{
                        let a=w*Double(j)/4
                        grid.move(to:CGPoint(x:a,y:area.minY));grid.addLine(to:CGPoint(x:a,y:area.maxY))
                    }
                    c.stroke(grid,with:.color(.primary.opacity(0.14)))
                }
                let axis=traces.axes[k]
                guard axis.present != 0 else{continue}
                let transform=CGAffineTransform(a:w,b:0,c:0,d:area.height,tx:0,ty:area.minY)
                c.stroke(traces.lines[k].applying(transform),with:.color(inks[k]),style:StrokeStyle(lineWidth:mini ? 1:1.5,lineCap:.round))
                if !mini{
                    if let cursor,values.indices.contains(k),values[k].isFinite {
                        let level=(axis.max-values[k])/(axis.max-axis.min)
                        let point=CGPoint(x:x(cursor),y:Double(area.minY)+Double(area.height)*min(1,max(0,level)))
                        c.fill(Path(ellipseIn:CGRect(x:point.x-6,y:point.y-6,width:12,height:12)),with:.color(surface))
                        c.fill(Path(ellipseIn:CGRect(x:point.x-4,y:point.y-4,width:8,height:8)),with:.color(inks[k]))
                    }
                    for edge in traces.edges[k]{
                        let p=edge.applying(transform),dy:Double=edge.y==0 ? 5:-5
                        var mark=Path()
                        mark.move(to:p);mark.addLine(to:CGPoint(x:p.x-3,y:p.y+dy));mark.addLine(to:CGPoint(x:p.x+3,y:p.y+dy))
                        c.fill(mark,with:.color(inks[k]))
                    }
                }
            }
            for t in [cursor,reference].compactMap({$0}){
                let a=x(t)
                var guide=Path()
                guide.move(to:CGPoint(x:a,y:0));guide.addLine(to:CGPoint(x:a,y:h))
                c.stroke(guide,with:.color(t==reference ? aqua:.primary),style:StrokeStyle(lineWidth:1.2,dash:t==reference ? [5,4]:[]))
            }
        }.background(surface)
    }
}
private struct WindowRange:Equatable{
    var left,span:Double
}
struct GraphViewer:View {
    let file:Snapshot
    @AppStorage("GraphMask") private var bits=7
    @AppStorage("GraphStacked") private var stacked=true
    @State private var previous=7
    @State private var mode=0
    @State private var smooth=false
    @State private var limits=Array(repeating:"",count:12)
    @State private var draft=Array(repeating:"",count:12)
    @State private var settings=false
    @State private var detail=false
    @State private var cursor=0
    @State private var reference:Int?
    @State private var interval:ClosedRange<Int>?
    @State private var totals:C2Totals?
    @State private var range:WindowRange
    @State private var drag:WindowRange?
    @State private var worker=Projector()
    @State private var wheel:Any?
    @Environment(\.dismissWindow) private var dismissWindow
    @State private var hover:Double?
    @State private var chart:Traces?
    @State private var overview:Traces?
    @FocusState private var focused:Bool
    init(file:Snapshot){
        self.file=file
        _cursor=State(initialValue:Int(c2peak(file.ptr)))
        _range=State(initialValue:WindowRange(left:file.start,span:file.duration))
    }
    private var mask:Int{bits & 63 == 0 ? 7:bits & 63}
    private func setRange(_ left:Double,_ span:Double){
        let n=min(file.duration,max(c2step(file.ptr),span))
        range=WindowRange(left:min(file.start+file.duration-n,max(file.start,left)),span:n)
        let t=file.at(cursor,6)
        if t<range.left || t>range.left+n{cursor=file.nearest(min(range.left+n,max(range.left,t)))}
    }
    private var cursorAnchor:Double{min(1,max(0,(file.at(cursor,6)-range.left)/range.span))}
    private func zoom(_ factor:Double,_ anchor:Double,_ original:WindowRange){
        let span=min(file.duration,max(c2step(file.ptr),original.span*factor))
        setRange(original.left+anchor*(original.span-span),span)
    }
    private func fit(){setRange(file.start,file.duration);interval=nil;totals=nil}
    private func choose(_ i:Int){
        cursor=min(file.count-1,max(0,i))
        let t=file.at(cursor,6)
        if t<range.left || t>range.left+range.span{setRange(t-range.span/2,range.span)}
    }
    private func toggle(_ k:Int){
        let bit=1<<k
        if NSEvent.modifierFlags.contains(.option){
            if mask==bit{bits=previous}else{previous=mask;bits=bit}
        }else if mask != bit{bits=mask^bit}
    }
    private var tiles:some View{
        HStack{
            ForEach(0..<6,id:\.self){k in
                Button{toggle(k)}label:{
                    VStack(alignment:.leading){
                        Label(channels[k],systemImage:mask & (1<<k) != 0 ? "checkmark.circle.fill":"circle")
                            .foregroundStyle(mask & (1<<k) != 0 ? inks[k]:Color.secondary)
                        Text(num(file.at(cursor,k),k==3 ? 6:4)+" "+units[k]).monospacedDigit().lineLimit(1).minimumScaleFactor(0.6)
                    }.padding(8).frame(maxWidth:.infinity,alignment:.leading).background(mask & (1<<k) != 0 ? inks[k].opacity(0.09) : surface,in:RoundedRectangle(cornerRadius:12)).overlay(RoundedRectangle(cornerRadius:12).stroke(inks[k].opacity(mask & (1<<k) != 0 ? 0.45:0.08)))
                }.buttonStyle(.plain).help("Toggle trace or Option-click to isolate")
            }
        }
    }
    private var valid:Bool{
        for k in 0..<6{
            let a=draft[k*2],b=draft[k*2+1]
            for s in [a,b] where !s.isEmpty{guard let v=Double(s),v.isFinite,abs(v)<1e12 else{return false}}
            if let l=Double(a),let u=Double(b),u-l<max(1,abs(l),abs(u))*1e-12{return false}
        }
        return true
    }
    private var boundsEditor:some View{
        VStack{
            Text("Adaptive scale limits").font(.headline)
            Text("Leave either bound blank for automatic scaling.").font(.caption)
            Grid(alignment:.leading){
                ForEach(0..<6,id:\.self){k in
                    GridRow{
                        Text(channels[k])
                        TextField("Minimum",text:$draft[k*2])
                        TextField("Maximum",text:$draft[k*2+1])
                    }
                }
            }
            HStack{
                Button("Clear"){draft=Array(repeating:"",count:12)}
                Spacer()
                Button("Apply"){limits=draft;mode=0;settings=false}.disabled(!valid)
            }
        }.padding().frame(width:360)
    }
    private var controls:some View{
        HStack{
            Picker("Scale",selection:$mode){Text("Auto").tag(0);Text("Fit all").tag(1);Text("Zero-based").tag(2)}.labelsHidden().pickerStyle(.segmented).frame(width:205)
            Button("Limits"){draft=limits;settings=true}.popover(isPresented:$settings){boundsEditor}
            Toggle("Stacked",isOn:$stacked)
            Toggle("Smooth",isOn:$smooth)
            Spacer()
            Button("Peak"){choose(Int(c2peak(file.ptr)))}
            Button("Zoom out",systemImage:"minus.magnifyingglass"){zoom(2,cursorAnchor,range)}.labelStyle(.iconOnly)
            Button("Zoom in",systemImage:"plus.magnifyingglass"){zoom(0.5,cursorAnchor,range)}.labelStyle(.iconOnly)
            Button("Reset"){fit()}.buttonStyle(.glass)
        }
    }
    private func plot(_ data:Traces)->Plot{
        Plot(traces:data,stacked:stacked,values:(0..<6).map{file.at(cursor,$0)},cursor:file.at(cursor,6),reference:reference.map{file.at($0,6)},interval:interval.map{file.at($0.lowerBound,6)...file.at($0.upperBound,6)})
    }
    private func overviewDrag(_ width:Double)->some Gesture{
        DragGesture().onChanged{v in
            let original=drag ?? range
            drag=original
            let scale=file.duration/width
            let start=file.start+v.startLocation.x*scale
            let end=file.start+v.location.x*scale
            let right=original.left+original.span
            if abs(start-original.left)<10*scale{
                let left=max(file.start,min(right-c2step(file.ptr),end))
                setRange(left,right-left)
            }else if abs(start-right)<10*scale{
                setRange(original.left,min(file.start+file.duration,end)-original.left)
            }else if original.span<file.duration && start>original.left && start<right{
                setRange(original.left+end-start,original.span)
            }else{setRange(min(end,start),abs(end-start))}
        }.onEnded{_ in drag=nil}
    }
    private func pan(_ width:Double)->some Gesture{
        DragGesture().onChanged{v in
            let original=drag ?? range
            drag=original
            if NSEvent.modifierFlags.contains(.shift){
                let a=file.nearest(original.left+original.span*v.startLocation.x/width)
                let b=file.nearest(original.left+original.span*v.location.x/width)
                interval=min(a,b)...max(a,b);cursor=b;totals=nil
            }else{setRange(original.left-original.span*v.translation.width/width,original.span)}
        }.onEnded{_ in
            drag=nil
            if let interval{totals=c2totals(file.ptr,Int32(interval.lowerBound),Int32(interval.upperBound))}
        }
    }
    private var pinch:some Gesture{
        MagnifyGesture().onChanged{v in
            let initial=drag ?? range
            drag=initial;zoom(1/v.magnification,v.startAnchor.x,initial)
        }.onEnded{_ in drag=nil}
    }
    private func graph(_ width:Double)->some View{
        let config=Projection(bits:mask,mode:mode,width:Int(width),smooth:smooth,left:range.left,span:range.span,pins:limits)
        let nav=Projection(bits:mask,mode:3,width:Int(width),smooth:false,left:file.start,span:file.duration,pins:Array(repeating:"",count:12))
        return VStack(spacing:4){
            ZStack{
                if let chart{plot(chart)}else{ProgressView()}
            }.frame(maxWidth:.infinity,maxHeight:.infinity).contentShape(Rectangle())
            .onContinuousHover{phase in
                switch phase{
                case .active(let p):
                    hover=min(1,max(0,p.x/width))
                    if drag==nil{cursor=file.nearest(range.left+range.span*p.x/width)}
                case .ended:hover=nil
                }
            }.gesture(pan(width)).simultaneousGesture(pinch)
            .onTapGesture(count:2){fit()}.onTapGesture{focused=true}
            .task(id:config){
                let result=await worker.render(file,config)
                if !Task.isCancelled{chart=result}
            }
            .overlay(alignment:.topLeading){
                if let hover,drag==nil{
                    VStack(alignment:.leading,spacing:4){
                        Text(clockText(file.at(cursor,7))).bold()
                        ForEach(config.visible,id:\.self){k in
                            HStack{
                                Text(channels[k]);Spacer()
                                Text(num(file.at(cursor,k),k==3 ? 6:4)+" "+units[k])
                            }.foregroundStyle(inks[k])
                        }
                    }.font(.callout.monospacedDigit()).frame(width:175).padding(10)
                     .background(surface,in:RoundedRectangle(cornerRadius:12))
                     .overlay(RoundedRectangle(cornerRadius:12).stroke(Color.primary.opacity(0.2)))
                     .offset(x:hover>0.5 ? 10 : width-205,y:10).allowsHitTesting(false)
                }
            }
            .overlay(alignment:.leading){
                if let chart{AxisLabels(traces:chart,stacked:stacked).offset(x:-102).allowsHitTesting(false)}
            }
            HStack{
                Text(clockText(range.left))
                Spacer()
                if let data=chart{
                    if !data.axes.contains(where:{$0.present != 0}){Text("No readings")}
                    else if !data.axes.contains(where:{$0.active != 0}){Text("No activity here")}
                    else if data.clipped>0{Text("\(data.clipped) outside scale").foregroundStyle(.orange)}
                    else if mode==0 && limits.contains(where:{!$0.isEmpty}){Text("Manual limits active")}
                }
                Spacer()
                Text(clockText(range.left+range.span))
            }.font(.callout.monospacedDigit())
            ZStack{
                if let overview{Plot(traces:overview,stacked:false)}
                let w=range.span*width/file.duration
                let start=(range.left-file.start)*width/file.duration
                HStack(spacing:0){
                    Color.black.opacity(0.4).frame(width:max(0,start))
                    RoundedRectangle(cornerRadius:4).strokeBorder(aqua,lineWidth:2).frame(width:w)
                    Color.black.opacity(0.4).frame(width:max(0,width-start-w))
                }.allowsHitTesting(false)
            }.frame(maxWidth:.infinity).frame(height:52).contentShape(Rectangle())
            .gesture(overviewDrag(width)).onTapGesture(count:2){fit()}
            .task(id:nav){
                let result=await worker.render(file,nav)
                if !Task.isCancelled{overview=result}
            }
        }
    }
    private var readout:some View{
        let wh=file.at(cursor,3),sum=file.at(file.count-1,3)
        let percent=100*wh/sum
        let share=wh>0 && wh<sum && percent<0.005 ? "<0.01" : wh>0 && wh<sum && percent>=99.995 ? ">99.99" : num(percent,2)
        let m=totals ?? file.total
        let summary=[num(m.wh,6)+" Wh",num(m.mah,3)+" mAh",num(m.avg)+" W avg",num(m.peak)+" W peak"].joined(separator:"   ")
        return VStack(alignment:.leading,spacing:7){
            HStack{
                Text(clockText(file.at(cursor,7))).bold()
                Text(num(wh,6)+" Wh").font(.title3.bold()).foregroundStyle(.tint)
                if sum>0 && wh.isFinite{Text(share+"% of total").font(.headline)}
                Spacer()
                if let ref=reference{Text("Δ "+num(wh-file.at(ref,3),6)+" Wh")}
                Button(reference==nil ? "Set reference":"Clear reference"){reference=reference==nil ? cursor:nil}
            }
            if sum>0 && wh.isFinite{ProgressView(value:min(1,max(0,wh/sum))).tint(.mint)}
            HStack{
                if let interval{
                    Text(clockText(file.at(interval.lowerBound,7))+" – "+clockText(file.at(interval.upperBound,7)))
                    Button("Clear"){self.interval=nil;totals=nil}
                }else{Text("Full session")}
                Spacer()
                if interval==nil || totals != nil{
                    Text(summary)
                }
            }.font(.callout)
            if !info(2).isEmpty{Text(info(2)).font(.caption)}
        }.monospacedDigit()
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
        VStack{
            tiles
            controls
            GeometryReader{proxy in graph(max(1,proxy.size.width-102)).padding(.leading,102)}
            readout
            Text("Hover to inspect • Scroll or pinch to zoom • Drag to pan • Shift-drag to measure • Option-click to isolate").font(.caption).foregroundStyle(.secondary)
        }.padding().navigationTitle(info(1))
        .toolbar{
            ToolbarItem(placement:.navigation){Button("Close viewer",systemImage:"xmark"){dismissWindow(id:"viewer")}}
            ToolbarItemGroup(placement:.primaryAction){
            Button("Save CSV",systemImage:"square.and.arrow.down"){c2action(51)}
            Button("Export PNG",systemImage:"photo"){
                if let chart{
                    let image=VStack{tiles;HStack(spacing:0){AxisLabels(traces:chart,stacked:stacked);plot(chart)}.frame(height:680);Text(clockText(range.left)+" – "+clockText(range.left+range.span))}.padding()
                    exportPNG(image,size:CGSize(width:1300,height:820))
                }
            }.disabled(chart==nil)
            Button("Inspector",systemImage:"sidebar.right"){detail.toggle()}
            }
        }.inspector(isPresented:$detail){inspection}
        .focusable().focusEffectDisabled().focused($focused)
        .onKeyPress{press in
            switch press.key{
            case .leftArrow:choose(cursor-1)
            case .rightArrow:choose(cursor+1)
            case "0":fit()
            default:
                guard let n=Int(press.characters),(1...6).contains(n) else{return .ignored}
                toggle(n-1)
            }
            return .handled
        }.onAppear{
            focused=true
            wheel=NSEvent.addLocalMonitorForEvents(matching:.scrollWheel){event in
                guard let anchor=hover,event.window==NSApp.keyWindow,!settings else{return event}
                if abs(event.scrollingDeltaX)>abs(event.scrollingDeltaY){
                    setRange(range.left-event.scrollingDeltaX*range.span/800,range.span)
                }else{zoom(exp(-event.scrollingDeltaY*0.015),anchor,range)}
                return nil
            }
        }.onDisappear{if let wheel{NSEvent.removeMonitor(wheel);self.wheel=nil}}
    }
}
