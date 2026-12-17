import SwiftUI

struct LiveTraces:View{
    var bits:Int
    var seconds:Double
    private func clock(_ t:Double)->String{
        Date(timeIntervalSinceReferenceDate:t).formatted(date:.omitted,time:.standard)
    }
    var body:some View {
        Canvas{context,size in
            let n=c2plotCount(),last=Int32(n-1)
            let end=n>0 ? c2plot(last,0,0):0
            let span=seconds>0 ? seconds:max(1,n>0 ? end-c2plot(0,0,5):1)
            let start=end-span
            var first=Int32(0)
            while first<last && c2plot(first,0,0)<start{first+=1}
            let width=max(1,size.width-92)
            let lanes=bits.nonzeroBitCount
            let height=(size.height-22)/Double(lanes)
            var lane=0
            for k in 0..<3 where bits & (1<<k) != 0 {
                let channel=Int32(k)
                let y=height*Double(lane)+7,h=max(1,height-14)
                lane+=1
                var low=0.0,high=0.001
                for i in first..<Int32(n){
                    low=min(low,c2plot(i,channel,2)*1.05)
                    high=max(high,c2plot(i,channel,3)*1.05)
                }
                func level(_ v:Double)->Double{y+h*(high-v)/(high-low)}
                let steps=lanes==1 ? 4:1
                for tick in 0...steps{
                    let v=high-(high-low)*Double(tick)/Double(steps)
                    let z=level(v)
                    var line=Path()
                    line.move(to:CGPoint(x:78,y:z));line.addLine(to:CGPoint(x:78+width,y:z))
                    context.stroke(line,with:.color(.primary.opacity(0.2)),style:StrokeStyle(lineWidth:1,dash:[2,4]))
                    let label=num(v,high-low<0.01 ? 4:3)+" "+units[k]
                    context.draw(Text(label).font(.caption.monospacedDigit()).foregroundColor(.secondary),at:CGPoint(x:71,y:z),anchor:.trailing)
                }
                var path=Path()
                var previousPoint:CGPoint?
                for i in first..<Int32(n){
                    let x=78+width*(c2plot(i,channel,0)-start)/span
                    let pt=CGPoint(x:x,y:level(c2plot(i,channel,6)))
                    if let prev=previousPoint,c2plot(i,channel,4)==0{
                        var band=Path()
                        band.move(to:prev);band.addLine(to:pt)
                        band.addLine(to:CGPoint(x:x,y:level(0)));band.addLine(to:CGPoint(x:prev.x,y:level(0)))
                        band.closeSubpath();context.fill(band,with:.color(inks[k].opacity(0.075)))
                    }
                    previousPoint=pt
                    if i==first || c2plot(i,channel,4)>0{path.move(to:pt)}else{path.addLine(to:pt)}
                    if c2plot(i,channel,5)<c2plot(i,channel,0){
                        path.move(to:CGPoint(x:x,y:level(c2plot(i,channel,2))))
                        path.addLine(to:CGPoint(x:x,y:level(c2plot(i,channel,3))))
                        path.move(to:pt)
                    }
                    if i==last{context.fill(Path(ellipseIn:CGRect(x:x-3,y:pt.y-3,width:6,height:6)),with:.color(inks[k]))}
                }
                context.stroke(path,with:.color(inks[k]),lineWidth:1.5)
            }
            if n>0{
                var j=first
                for tick in 0...4{
                    let t=start+span*Double(tick)/4
                    while j<last && c2plot(j,0,0)<t{j+=1}
                    let stamp=c2plot(j,0,1)+t-c2plot(j,0,0)
                    context.draw(Text(clock(stamp)).font(.caption.monospacedDigit()).foregroundColor(.secondary),at:CGPoint(x:78+width*Double(tick)/4,y:size.height-7),anchor:tick==4 ? .trailing:.center)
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
    @State var wheel:Any?
    func summary(_ title:String,_ value:String,_ ink:Color)->some View{
        VStack(alignment:.leading,spacing:5){
            Text(title).foregroundStyle(TileInk.secondary)
            Text(value).font(.headline).foregroundStyle(ink).lineLimit(1).minimumScaleFactor(0.75)
        }.frame(maxWidth:.infinity,alignment:.leading)
    }
    var instrument:some View{
        VStack(alignment:.leading,spacing:10){
            HStack{
                Label("Alientek C2 Pro",systemImage:"cable.connector").font(.headline).foregroundStyle(aqua)
                Divider().frame(height:14)
                Text(info(4)).lineLimit(2).foregroundStyle(TileInk.secondary)
                Spacer()
                if c2usb() != 0{Button("USB recordings"){c2action(1)}}
            }
            if flag(2){
                HStack{
                    summary("Protocol",info(10),aqua)
                    summary("PD power",info(11),Ink.output)
                    summary("Source",info(12),.primary)
                    summary("PD voltage",info(14),Ink.voltage)
                    summary("PD current",info(15),Ink.current)
                }
            }
        }.card(tint:aqua,verticalPadding:12)
    }
    func curvePanel(_ date:Date)->some View{
        VStack(alignment:.leading,spacing:10){
            if curve{
                HStack(spacing:10){
                    Button("Collapse graph",systemImage:"chevron.down"){curve=false}.labelStyle(.iconOnly).buttonStyle(.plain)
                    Picker("Measurement",selection:$bits){
                        Text("Power (W)").tag(4)
                        Text("Voltage (V)").tag(1)
                        Text("Current (A)").tag(2)
                        Text("Voltage + current").tag(3)
                        Text("Voltage + power").tag(5)
                        Text("Current + power").tag(6)
                        Text("All traces").tag(7)
                    }.labelsHidden().frame(width:148)
                    ForEach(0..<3,id:\.self){i in
                        if bits & (1<<i) != 0{Label(units[i],systemImage:"circle.fill").foregroundStyle(inks[i]).font(.caption.bold())}
                    }
                    Spacer()
                    HStack(spacing:5){
                        Circle().fill(flag(18) ? Ink.efficiency:TileInk.secondary).frame(width:7,height:7)
                        Text(info(21)).lineLimit(1).foregroundStyle(flag(18) ? Ink.efficiency:TileInk.secondary)
                        if flag(15){Text(String(clockText(c2metric(4,3)).prefix(8))).monospacedDigit().foregroundStyle(TileInk.secondary)}
                    }.font(.caption)
                    Picker("Range",selection:$seconds){
                        Text("1 min").tag(60.0);Text("5 min").tag(300.0);Text("15 min").tag(900.0);Text("All").tag(0.0)
                        if ![0.0,60,300,900].contains(seconds){Text(num(seconds,0)+"s").tag(seconds)}
                    }.pickerStyle(.segmented).labelsHidden().frame(width:264)
                    Menu{
                        Button("15 seconds"){seconds=15}
                        Button("30 seconds"){seconds=30}
                        Button("Export graph…"){exportPNG(LiveTraces(bits:bits,seconds:seconds).padding(),size:CGSize(width:1120,height:480))}
                    }label:{Image(systemName:"ellipsis")}.menuIndicator(.hidden).frame(width:36).help("Short ranges and graph export")
                }
                ZStack{LiveTraces(bits:bits,seconds:seconds).id(date)}.frame(height:148)
                    .onTapGesture(count:2){seconds=60}
                    .onHover{hover=$0}
            }else{
                Button{curve=true}label:{
                    HStack{Image(systemName:"chevron.right");Text("Session graph").bold();Spacer()}.contentShape(Rectangle())
                }.buttonStyle(.plain)
            }
        }.card()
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
                    if !flag(2) && (flag(12) || flag(4)){
                        VStack(alignment:.leading,spacing:10){
                            if flag(4){MeterCommands()}
                            if flag(12){Label("Scanning for C2 Pro",systemImage:"dot.radiowaves.left.and.right").foregroundStyle(TileInk.secondary)}
                        }.card(verticalPadding:12)
                    }
                    MeterMetricStrip(watts:fresh ? c2metric(0,2):nil,wh:flag(6) ? c2metric(4,1):nil,volts:fresh ? c2metric(0,0):nil,amps:fresh ? c2metric(0,1):nil)
                    instrument
                    curvePanel(ctx.date)
                    HStack{
                        Button(recording ? "Stop CSV":"Record CSV…"){c2action(101)}.buttonStyle(.borderedProminent).disabled((flag(0) && !recording) || flag(15) || flag(16))
                        Button(flag(0) ? "Resume":"Pause"){c2action(100)}.disabled(!flag(0) && !flag(6))
                        Button("Export session…"){c2action(105)}.disabled(!flag(7))
                        RatePicker()
                        Spacer()
                        Button("Reset session"){reset=true}.disabled(recording || !flag(6))
                    }.card(verticalPadding:10)
                    if flag(14){
                        HStack{
                            Text(info(19)).foregroundStyle(flag(16) ? Color.orange : aqua).monospacedDigit()
                            Spacer()
                            Button(flag(16) ? "Retry save and stop":"Stop automatic"){c2action(115)}
                        }
                    }
                    if !info(6).isEmpty{Text(info(6)).foregroundStyle(TileInk.secondary)}
                    if recording{Text("● Manual CSV   "+num(c2metric(5,1),6)+" Wh   ·   "+num(c2metric(5,0),3)+" mAh   ·   "+clockText(c2metric(5,3)*1000)).foregroundStyle(Ink.efficiency)}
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
                        HStack(spacing:16){
                            summary("Charge",flag(6) ? num(c2metric(4,0),3)+" mAh":"—",Ink.current)
                            summary("Energy",flag(6) ? num(c2metric(4,1),6)+" Wh":"—",Ink.energy)
                            summary("Active",String(clockText(c2metric(4,2)*1000).prefix(8)),.primary)
                            summary("Elapsed",String(clockText(c2metric(4,3)).prefix(8)),.primary)
                            summary("Samples",num(c2metric(4,4),0),aqua)
                        }.monospacedDigit()
                        Divider()
                        DisclosureGroup("Sampling",isExpanded:$statistics){
                            VStack(alignment:.leading,spacing:10){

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
