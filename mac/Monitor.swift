import SwiftUI

private let liveUnits=["V","A","W","Wh","mAh","dBm"]
private let liveDigits=[4,4,3,6,3,0]
private let liveNames=["Voltage","Current","Power","Energy","Charge","Signal"]

struct LiveTraces:View{
    var pointer:Double? = nil
    var refresh:Date? = nil
    private func inspection(_ x:Double?,_ start:Double,_ span:Double,_ width:Double,_ first:Int32,_ last:Int32)->Int32?{
        guard let x, x>=58, x<=58+width, first<=last else{return nil}
        let time=start+(x-58)*span/width
        var a=first,b=last
        while a<b{
            let mid=(a+b)/2
            if c2plot(mid,0,0)<time{a=mid+1}else{b=mid}
        }
        if a>first && time-c2plot(a-1,0,0)<c2plot(a,0,0)-time{a-=1}
        let tolerance=max(span*8/width,0.55)
        guard abs(time-c2plot(a,0,0))<=tolerance else{return nil}
        return a
    }
    private func tooltip(_ context:inout GraphicsContext,_ size:CGSize,_ index:Int32,_ x:Double){
        let rows=(0..<6).filter{bits & (1<<$0) != 0}
        let w=196.0,h=32.0+Double(rows.count)*19
        let left=x+w+14<size.width ? x+12:max(0,x-w-12)
        let top=(size.height-22-h)/2
        let box=Path(roundedRect:CGRect(x:left,y:top,width:w,height:h),cornerRadius:10)
        context.fill(box,with:.color(surface.opacity(0.96)))
        context.stroke(box,with:.color(.secondary.opacity(0.3)))
        let stamp=Date(timeIntervalSinceReferenceDate:c2plot(index,0,1)).formatted(.dateTime.hour().minute().second().secondFraction(.fractional(3)))
        context.draw(Text(stamp).font(.caption.bold()),at:CGPoint(x:left+10,y:top+15),anchor:.leading)
        for (row,k) in rows.enumerated(){
            let v=c2plot(index,Int32(k),6)
            let label=v.isFinite ? num(v,liveDigits[k])+" "+liveUnits[k]:"—"
            let y=top+34+Double(row)*19
            context.draw(Text(liveNames[k]).font(.caption).foregroundColor(inks[k]),at:CGPoint(x:left+10,y:y),anchor:.leading)
            context.draw(Text(label).font(.caption.monospacedDigit()).foregroundColor(inks[k]),at:CGPoint(x:left+w-10,y:y),anchor:.trailing)
        }
    }
    var bits:Int
    var seconds:Double
    private func clock(_ t:Double)->String{
        Date(timeIntervalSinceReferenceDate:t).formatted(date:.omitted,time:.standard)
    }
    var body:some View {
        Canvas{context,size in
            _ = refresh
            let n=c2plotCount(),last=Int32(n-1)
            let end=n>0 ? c2plot(last,0,0):0
            let span=seconds>0 ? seconds:max(1,n>0 ? end-c2plot(0,0,5):1)
            let start=end-span
            var first=Int32(0)
            while first<last && c2plot(first,0,0)<start{first+=1}
            let width=max(1,Double(size.width)-72)
            let selected=inspection(pointer,start,span,width,first,last)
            let cross=selected.map{58+width*(c2plot($0,0,0)-start)/span} ?? 0
            if selected != nil{
                var rule=Path()
                rule.move(to:CGPoint(x:cross,y:5))
                rule.addLine(to:CGPoint(x:cross,y:size.height-27))
                context.stroke(rule,with:.color(.primary.opacity(0.6)),lineWidth:1)
            }
            let lanes=max(1,bits.nonzeroBitCount)
            let height=(Double(size.height)-22)/Double(lanes)
            var lane=0
            for k in 0..<6 where bits & (1<<k) != 0 {
                let channel=Int32(k)
                let y=height*Double(lane)+7,h=max(1,height-14)
                lane+=1
                var low=0.0,high=0.0
                for i in first..<Int32(n){
                    let l=c2plot(i,channel,2),u=c2plot(i,channel,3)
                    if l.isFinite && u.isFinite{low=min(low,l);high=max(high,u)}
                }
                if k==5{
                    if low==0{
                        context.draw(Text("Waiting for signal readings").foregroundColor(.secondary),at:CGPoint(x:size.width/2,y:y+h/2))
                        continue
                    }
                    low=min(low,-100);high = -20
                    for i in first..<Int32(n) where c2plot(i,channel,3)>high{high=0;break}
                }
                let raw=max(0.001,high-low)/4
                let base=pow(10.0,floor(log10(raw)))
                let step=([1.0,2,2.5,5,10].first{$0*base>=raw} ?? 10)*base
                low=floor(low/step)*step
                high=max(low+step,ceil(high/step)*step)
                if low==0 && high==step && step<0.001{high=4*step}
                func level(_ v:Double)->Double{y+h*(high-v)/(high-low)}
                let steps=lanes==1 ? Int(((high-low)/step).rounded()):1
                for tick in 0...steps{
                    let v=low+(high-low)*Double(tick)/Double(steps)
                    let z=level(v)
                    var line=Path()
                    line.move(to:CGPoint(x:58,y:z));line.addLine(to:CGPoint(x:58+width,y:z))
                    context.stroke(line,with:.color(.primary.opacity(0.13)),style:StrokeStyle(lineWidth:1,dash:[3,4]))
                    let label=String(format:"%.5g",v)
                    context.draw(Text(label).font(.caption.monospacedDigit()).foregroundColor(.secondary),at:CGPoint(x:51,y:z),anchor:.trailing)
                }
                var path=Path()
                var previousPoint:CGPoint?
                for i in first..<Int32(n){
                    let x=58+width*(c2plot(i,channel,0)-start)/span
                    let reading=c2plot(i,channel,6)
                    guard reading.isFinite else{previousPoint=nil;continue}
                    let pt=CGPoint(x:x,y:level(reading))
                    if let prev=previousPoint,c2plot(i,channel,4)==0{
                        var band=Path()
                        band.move(to:prev);band.addLine(to:pt)
                        band.addLine(to:CGPoint(x:x,y:level(min(0,high))));band.addLine(to:CGPoint(x:prev.x,y:level(min(0,high))))
                        band.closeSubpath();context.fill(band,with:.linearGradient(Gradient(colors:[inks[k].opacity(0.19),inks[k].opacity(0.015)]),startPoint:CGPoint(x:0,y:y),endPoint:CGPoint(x:0,y:y+h)))
                    }
                    if previousPoint==nil || c2plot(i,channel,4)>0{path.move(to:pt)}else{path.addLine(to:pt)}
                    if c2plot(i,channel,5)<c2plot(i,channel,0){
                        path.move(to:CGPoint(x:x,y:level(c2plot(i,channel,2))))
                        path.addLine(to:CGPoint(x:x,y:level(c2plot(i,channel,3))))
                        path.move(to:pt)
                    }
                    previousPoint=pt
                    if i==last{context.fill(Path(ellipseIn:CGRect(x:x-3,y:pt.y-3,width:6,height:6)),with:.color(inks[k]))}
                }
                context.stroke(path,with:.color(inks[k]),lineWidth:1.7)
                if let selected{
                    let v=c2plot(selected,channel,6)
                    if v.isFinite{
                        let dot=Path(ellipseIn:CGRect(x:cross-4,y:level(v)-4,width:8,height:8))
                        context.fill(dot,with:.color(inks[k]))
                        context.stroke(dot,with:.color(surface),lineWidth:1.5)
                    }
                }
            }
            if n>0{
                if let selected{tooltip(&context,size,selected,cross)}
                var j=first
                for tick in 0...4{
                    let t=start+span*Double(tick)/4
                    while j<last && c2plot(j,0,0)<t{j+=1}
                    let stamp=c2plot(j,0,1)+t-c2plot(j,0,0)
                    context.draw(Text(clock(stamp)).font(.caption.monospacedDigit()).foregroundColor(.secondary),at:CGPoint(x:58+width*Double(tick)/4,y:size.height-7),anchor:tick==4 ? .trailing:tick==0 ? .leading:.center)
                }
            }else{
                context.draw(Text("Waiting for readings").foregroundColor(.secondary),at:CGPoint(x:size.width/2,y:size.height/2))
            }
        }.accessibilityLabel("Session measurements over the selected time range")
    }
}
struct RatePicker:View{
    @State private var rate=c2rate()
    var body:some View{
        Picker("Sampling rate",selection:$rate){
            ForEach(Array(["1","2","3.33","5","10"].enumerated()),id:\.offset){i,t in Text(t+" SPS").tag(Int32(i))}
        }.labelsHidden().frame(width:108).onChange(of:rate){_,n in c2action(n+110)}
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
struct Fold<Content:View>:View{
    let label:String
    @Binding var open:Bool
    @ViewBuilder var content:()->Content
    var body:some View{
        if open{
            VStack(alignment:.leading,spacing:12){
                HStack{
                    Button{open=false}label:{Image(systemName:"chevron.down").frame(width:20,height:20)}.buttonStyle(.plain).accessibilityLabel("Collapse "+label)
                    Text(label).font(.headline)
                }
                content()
            }.card()
        }else{
            Button{open=true}label:{
                HStack{Image(systemName:"chevron.right").frame(width:20);Text(label).font(.headline);Spacer()}.card().contentShape(Rectangle())
            }.buttonStyle(.plain)
        }
    }
}
struct MonitorPage:View{
    @AppStorage("liveChannels") var bits=4
    @State var reset=false
    @AppStorage("showPD") var details=false
    @AppStorage("showSampling") var statistics=false
    @AppStorage("showCurve") var curve=true
    @AppStorage("liveRange") var seconds=60.0
    @State var hover=false
    @State private var pointer:Double?
    @State var wheel:Any?
    func summary(_ title:String,_ value:String,_ ink:Color)->some View{
        VStack(alignment:.leading,spacing:5){
            Text(title).foregroundStyle(TileInk.secondary)
            Text(value).font(.headline).foregroundStyle(ink).lineLimit(1).minimumScaleFactor(0.75)
        }.frame(maxWidth:.infinity,alignment:.leading)
    }
    var instrument:some View{
        HStack(spacing:10){
            Label("Alientek C2 Pro",systemImage:"cable.connector").font(.headline).foregroundStyle(aqua)
            Divider().frame(height:14)
            if c2live() != 0{Circle().fill(Ink.efficiency).frame(width:7,height:7)}
            Text(info(4)).lineLimit(2).foregroundStyle(TileInk.secondary)
            Spacer()
            if c2live() != 0 && info(10) != "—"{Text(info(10)).bold().foregroundStyle(aqua)}
            Button("USB recordings"){c2action(1)}
        }.card(tint:aqua,verticalPadding:14)
    }
    var timeRanges:some View{
        HStack(spacing:2){
            ForEach([60.0,300,900,0],id:\.self){duration in
                let selected=seconds==duration
                Button{
                    seconds=duration
                }label:{
                    Text(duration==0 ? "All":"\(Int(duration/60)) min")
                        .font(.system(size:12,weight:.semibold)).frame(width:54,height:24)
                        .foregroundStyle(selected ? Color.black:Color.primary)
                        .background(selected ? Color(red:0.30,green:0.87,blue:0.90):.clear,in:Capsule())
                        .contentShape(Capsule())
                }.buttonStyle(.plain).accessibilityAddTraits(selected ? .isSelected:[])
            }
        }.padding(3).glassCapsule().fixedSize()
    }
    var measurement:some View{
        let titles=[4:"Power (W)",8:"Accumulated energy (Wh)",1:"Voltage (V)",2:"Current (A)",16:"Accumulated charge (mAh)",32:"Bluetooth signal (dBm)",3:"Voltage + current",5:"Voltage + power",6:"Current + power",7:"All traces"]
        return Menu{
            Picker("Measurement",selection:$bits){
                ForEach([4,8,1,2,16,32,3,5,6,7],id:\.self){i in Text(titles[i] ?? "").tag(i)}
            }.pickerStyle(.inline)
        }label:{
            HStack{Text(titles[bits] ?? "Measurement").bold();Spacer(minLength:10);Image(systemName:"chevron.down").font(.caption)}
                .foregroundStyle(aqua).padding(.horizontal,12).frame(minWidth:116,minHeight:24)
                .background(aqua.opacity(0.08),in:RoundedRectangle(cornerRadius:6))
        }.menuStyle(.button).buttonStyle(.plain).menuIndicator(.hidden).fixedSize().help("Choose measurements")
    }
    var activityBadge:some View{
        let running=flag(18) || (flag(1) && c2live() != 0)
        return HStack(spacing:5){
            Circle().fill(running ? Ink.efficiency:Color.secondary).frame(width:7,height:7)
            Text(flag(1) && running ? "Recording CSV":info(21)).foregroundStyle(running ? Ink.efficiency:Color.secondary)
            if flag(15) || flag(1){
                Text(String(clockText(c2metric(flag(1) ? 5:4,3)).prefix(8))).font(.caption).monospacedDigit().foregroundStyle(TileInk.secondary)
            }
        }.fixedSize()
    }
    var actions:some View{
        let recording=flag(1)
        return HStack(spacing:7){
            if flag(14) && !recording{
                Button(flag(16) ? "Retry save and stop":"Stop automatic"){c2action(115)}
            }
            if recording || !flag(15){
                Button(recording ? "Stop CSV":"Record CSV…"){c2action(101)}.buttonStyle(.borderedProminent)
                    .disabled((flag(0) && !recording) || flag(16))
            }
            Button(flag(0) ? "Resume":"Pause",systemImage:flag(0) ? "play.fill":"pause.fill"){c2action(100)}
                .labelStyle(.iconOnly).help(flag(0) ? "Resume":"Pause").disabled(!flag(0) && !flag(6))
            Button("Reset zoom",systemImage:"arrow.counterclockwise"){seconds=60}
                .labelStyle(.iconOnly).help("Reset zoom to 1 minute").disabled(seconds==60)
            Menu{
                Button("Export session…"){c2action(105)}.disabled(!flag(7))
                Button("Export graph…"){exportPNG(LiveTraces(bits:bits,seconds:seconds).padding(),size:CGSize(width:1120,height:480))}
                Divider()
                Menu("Sampling rate"){
                    ForEach(0..<5,id:\.self){i in
                        Button((Int(c2rate())==i ? "✓  ":"")+["1","2","3.33","5","10"][i]+" SPS"){c2action(Int32(i+110))}
                    }
                }
                Button("15 seconds"){seconds=15}
                Button("30 seconds"){seconds=30}
                Divider()
                Button("Reset session…",role:.destructive){reset=true}.disabled(recording || !flag(6))
            }label:{Image(systemName:"ellipsis")}.menuIndicator(.hidden).frame(width:36).accessibilityLabel("Export, sampling rate, short ranges and reset session").help("Export, sampling rate, short ranges and reset session")
        }.fixedSize()
    }
    var graphTitle:some View{
        HStack(spacing:10){
            Button(curve ? "Collapse graph":"Show graph",systemImage:curve ? "chevron.down":"chevron.right"){curve.toggle()}.labelStyle(.iconOnly).buttonStyle(.plain)
            measurement
            ForEach(0..<6,id:\.self){i in
                if bits & (1<<i) != 0{Label(liveUnits[i],systemImage:"circle.fill").foregroundStyle(inks[i]).font(.caption.bold())}
            }
            if ![0.0,60,300,900].contains(seconds){Text(num(seconds,seconds.rounded()==seconds ? 0:1)+" s").monospacedDigit().font(.caption)}
        }.fixedSize()
    }
    func curvePanel(_ date:Date)->some View{
        VStack(alignment:.leading,spacing:10){
            ViewThatFits(in:.horizontal){
                HStack(spacing:12){graphTitle;Spacer();activityBadge;actions;timeRanges}
                VStack(spacing:10){
                    HStack{graphTitle;Spacer();timeRanges}
                    HStack{activityBadge;Spacer();actions}
                }
            }
            if curve{
                LiveTraces(pointer:pointer,refresh:date,bits:bits,seconds:seconds).frame(height:158)
                    .onTapGesture(count:2){seconds=60}
                    .onContinuousHover{phase in
                        switch phase{
                        case .active(let location):hover=true;pointer=Double(location.x)
                        case .ended:hover=false;pointer=nil
                        }
                    }
            }
        }.card()
    }
    func value(_ x:Double,_ places:Int,_ unit:String)->String{
        x.isFinite ? num(x,places)+" "+unit:"—"
    }
    var liveAverage:some View{
        VStack(alignment:.leading,spacing:9){
            Text("Live · 5 s average").font(.headline)
            HStack{
                summary("Power",value(c2metric(7,2),3,"W"),aqua)
                summary("Voltage",value(c2metric(7,0),4,"V"),Ink.voltage)
                summary("Current",value(c2metric(7,1),4,"A"),Ink.current)
            }
        }.monospacedDigit().card(verticalPadding:12).help("Time-weighted averages over up to five seconds of continuous readings.")
    }
    var sessionTotals:some View{
        let duration=c2metric(4,2),energy=c2metric(4,1)
        return VStack(alignment:.leading,spacing:10){
            Text("Session totals").font(.headline)
            HStack{
                summary("Energy",flag(6) ? value(energy,6,"Wh"):"—",Ink.energy)
                summary("Charge",flag(6) ? value(c2metric(4,0),3,"mAh"):"—",Ink.current)
                summary("Average power",duration>0 ? value(3600*energy/duration,3,"W"):"—",aqua)
                summary("Peak power",value(c2metric(3,2),3,"W"),Ink.loss)
                summary("Coverage",value(c2metric(7,4),2,"%"),.primary)
            }
            Divider()
            HStack{
                Text("Excluded time")
                Spacer()
                Text("Bluetooth interruptions").foregroundStyle(TileInk.secondary)
                Text(clockText(c2metric(7,8)*1000)).bold().foregroundStyle(Ink.input)
                Text("All gaps").foregroundStyle(TileInk.secondary).padding(.leading,12)
                Text(clockText(c2metric(7,5)*1000)).bold().foregroundStyle(aqua)
            }
            Text("Coverage excludes manual pauses. Gaps over 1.5 s and connection breaks contribute no energy or charge. Gap times update when readings resume.")
                .font(.caption).foregroundStyle(TileInk.secondary)
        }.monospacedDigit().card(verticalPadding:12)
    }
    var sampling:some View{
        HStack{
            summary("Requested",value(c2metric(7,9),2,"SPS"),.primary)
            summary("Received · 5 s",value(c2metric(7,3),2,"SPS"),aqua)
            summary("Samples",num(c2metric(4,4),0),.primary)
            summary("Missed intervals",num(c2metric(7,6),0),Ink.loss)
            summary("Interruptions",num(c2metric(7,7),0),Ink.input)
        }.monospacedDigit().help("Each excluded interval between readings counts once, regardless of the number of missing samples.")
    }
    func totals(_ g:Int32,_ label:String)->some View{
        GridRow{
            Text(label).fontWeight(.medium)
            Text(num(c2metric(g,0),3)+" mAh")
            Text(num(c2metric(g,1),6)+" Wh")
            Text(String(clockText(c2metric(g,2)*1000).prefix(8)))
            Text(clockText(c2metric(g,3)))
            Text(num(c2metric(g,4),0))
        }
    }
    var body:some View{
        ScrollView{
            TimelineView(.periodic(from:.now,by:0.25)){ctx in
                let recording=flag(1)
                VStack(alignment:.leading,spacing:16){
                    let fresh=c2live() != 0
                    if !flag(2) && !flag(12) && !flag(4) && UserDefaults.standard.string(forKey:"LastWorkingMeter") != nil {
                        HStack{Text(info(4));Spacer();Button("Scan for another meter…"){c2action(103)}.disabled(!flag(3))}
                    }
                    if !flag(2) && !flag(19) && (flag(12) || flag(4)){
                        VStack(alignment:.leading,spacing:10){
                            if flag(4){MeterCommands()}
                            if flag(12){Label("Scanning for C2 Pro",systemImage:"dot.radiowaves.left.and.right").foregroundStyle(TileInk.secondary)}
                        }.card(verticalPadding:12)
                    }
                    MeterMetricStrip(watts:fresh ? c2metric(0,2):nil,wh:flag(6) ? c2metric(4,1):nil,volts:fresh ? c2metric(0,0):nil,amps:fresh ? c2metric(0,1):nil)
                    instrument
                    curvePanel(ctx.date)
                    if flag(14){Text(info(19)).foregroundStyle(flag(16) ? Color.orange : aqua).monospacedDigit()}
                    if !info(6).isEmpty{Text(info(6)).foregroundStyle(TileInk.secondary)}
                    if recording{Text("● Manual CSV   "+num(c2metric(5,1),6)+" Wh   ·   "+num(c2metric(5,0),3)+" mAh   ·   "+clockText(c2metric(5,3))).foregroundStyle(Ink.efficiency)}
                    Fold(label:"USB Power Delivery",open:$details){
                        HStack{
                            ForEach(0..<6,id:\.self){i in
                                VStack{Text(["Protocol","PD power","Source","Position","PD voltage","PD current"][i]).font(.caption);Text(info(Int32(10+i)))}.frame(maxWidth:.infinity)
                            }
                        }
                        HStack{ForEach(0..<4,id:\.self){i in Text(["D+","D−","CC1","CC2"][i]+" "+num(c2metric(6,Int32(i)),3)+" V")}}
                    }
                    VStack(alignment:.leading,spacing:12){
                        Text("Session summary").font(.headline)
                        liveAverage
                        sessionTotals
                        DisclosureGroup("Sampling",isExpanded:$statistics){
                            VStack(alignment:.leading,spacing:10){

                                sampling
                                Grid(alignment:.leading,horizontalSpacing:18,verticalSpacing:6){
                                    GridRow{ForEach(["","Charge","Energy","Active","Elapsed","Samples"],id:\.self){Text($0).foregroundStyle(TileInk.secondary)}}
                                    totals(4,"Session")
                                    if recording || c2metric(5,4)>0{totals(5,recording ? "Recording":"Last CSV")}
                                }.monospacedDigit()
                                ForEach(0..<3,id:\.self){k in
                                    HStack{
                                        Text(channels[k]).foregroundStyle(inks[k]).frame(width:84,alignment:.leading)
                                        ForEach(1...3,id:\.self){i in
                                            Text(["Min ","Avg ","Max "][i-1]+num(c2metric(Int32(i),Int32(k)),k==2 ? 3:4)+" "+units[k]).readingColumn(160)
                                        }
                                    }
                                }
                            }.padding(.top,8)
                        }
                    }.card()
                }.padding(.horizontal,12).padding(.top,10).padding(.bottom,20)
            }
        }.onAppear{
            wheel=NSEvent.addLocalMonitorForEvents(matching:.scrollWheel){e in
                guard hover,curve,e.window==NSApp.keyWindow else{return e}
                let duration=c2plotCount()>1 ? c2plot(c2plotCount()-1,0,0)-c2plot(0,0,5):60
                seconds=min(max(900,duration),max(2,(seconds==0 ? duration:seconds)*exp(-e.scrollingDeltaY*0.015)));return nil
            }
        }.onDisappear{if let wheel{NSEvent.removeMonitor(wheel);self.wheel=nil}}
        .alert("Reset session?",isPresented:$reset){
            Button("Cancel",role:.cancel){}
            Button("Reset",role:.destructive){c2action(106)}
        }message:{Text("The new session stays paused until you select Resume.")}
    }
}
