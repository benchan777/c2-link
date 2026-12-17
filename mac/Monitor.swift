import SwiftUI

struct LiveTraces:View{
    var bits:Int
    var seconds:Double=60
    var body:some View {
        Canvas{context,size in
            let count=Int(c2flag(6))
            let last=count>0 ? c2point(Int32(count-1),3):0
            let width=Double(size.width)-84
            let height=(Double(size.height)-16)/Double(bits.nonzeroBitCount)
            var lane=0
            for k in 0..<3 where bits & (1<<k) != 0 {
                let y=Double(lane)*height+8,h=height-14
                lane+=1
                var path=Path(),grid=Path()
                var peak=0.001
                for n in 0..<count where c2point(Int32(n),3)>=last-seconds{peak=max(peak,c2point(Int32(n),Int32(k))*1.05)}
                for i in 0...4{
                    let x=76+width*Double(i)/4
                    grid.move(to:CGPoint(x:x,y:y));grid.addLine(to:CGPoint(x:x,y:y+h))
                    if lane==bits.nonzeroBitCount{
                        context.draw(Text(i==4 ? "Now":"−\(Int(Double(4-i)*seconds/4))s").font(.callout).foregroundColor(.secondary),at:CGPoint(x:x,y:size.height-8),anchor:i==4 ? .trailing:.center)
                    }
                }
                for i in 0...2{
                    let z=y+h*Double(i)/2
                    grid.move(to:CGPoint(x:76,y:z));grid.addLine(to:CGPoint(x:76+width,y:z))
                }
                context.stroke(grid,with:.color(.primary.opacity(0.14)))
                context.draw(Text(num(peak,3)+" "+units[k]).font(.callout.monospacedDigit()).foregroundColor(inks[k]),at:CGPoint(x:70,y:y+6),anchor:.trailing)
                var first=true
                for n in 0..<count{
                    let i=Int32(n),t=c2point(i,3)
                    guard last-t<=seconds else{continue}
                    let point=CGPoint(x:76+width*(1-(last-t)/seconds),y:y+h*(1-c2point(i,Int32(k))/peak))
                    if first || c2point(i,4)>0{path.move(to:point);first=false}
                    path.addLine(to:point)
                    if n==count-1 {context.fill(Path(ellipseIn:CGRect(x:point.x-2,y:point.y-2,width:4,height:4)),with:.color(inks[k]))}
                }
                context.stroke(path,with:.color(inks[k]),lineWidth:1.6)
            }
        }.accessibilityLabel("Live measurements over the selected range")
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
    @State var tick=0
    var body:some View{
        let _=tick
        let connected=flag(2)
        HStack{
            Button("Scan",systemImage:"dot.radiowaves.left.and.right"){c2action(103);tick+=1}.disabled(connected || !flag(3))
            Picker("Meter",selection:Binding(get:{c2flag(5)},set:{c2select($0);tick+=1})){
                if c2flag(5)<0{Text("Select C2 Pro").tag(Int32(-1))}
                ForEach(0..<Int(c2flag(4)),id:\.self){i in Text(info(Int32(i+100))).tag(Int32(i))}
            }.labelsHidden().disabled(connected)
            Button(connected ? "Disconnect":"Connect"){c2action(104);tick+=1}.buttonStyle(.borderedProminent).disabled(!connected && (c2flag(5)<0 || !flag(3)))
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
    @State var bits=7
    @State var reset=false
    @State var details=false
    @State var statistics=false
    @AppStorage("showCurve") var curve=true
    @State var seconds=60.0
    @State var zoomBase=60.0
    @State var hover=false
    @State var wheel:Any?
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
                    MeterMetricStrip(watts:c2metric(0,2),wh:flag(6) ? c2metric(4,1):nil,volts:c2metric(0,0),amps:c2metric(0,1))
                    VStack(alignment:.leading,spacing:8){
                        HStack{
                            Label("Alientek C2 Pro",systemImage:"cable.connector").font(.headline).foregroundStyle(aqua)
                            Text(info(4)).lineLimit(2).foregroundStyle(TileInk.secondary)
                            Spacer()
                            if flag(0){Text("Paused").bold()}
                            Text(info(10)).bold()
                            if c2usb() != 0{Button("USB recordings"){c2action(1)}}
                        }
                        if !flag(2){MeterCommands()}
                    }.card(tint:aqua,verticalPadding:12)
                    Fold(label:flag(0) ? "Paused graph" : c2live() != 0 ? "Live graph":"Session graph",open:$curve){
                        HStack{
                            ForEach(0..<3,id:\.self){i in
                                Button{if bits != 1<<i{bits ^= 1<<i}}label:{
                                    Label(channels[i],systemImage:bits & (1<<i)==0 ? "circle":"circle.fill")
                                }.buttonStyle(.plain).foregroundStyle(bits & (1<<i)==0 ? Color.secondary:inks[i])
                            }
                            Spacer()
                            Picker("Range",selection:$seconds){
                                ForEach([15.0,30.0,60.0],id:\.self){n in Text("\(Int(n))s").tag(n)}
                                if ![15.0,30.0,60.0].contains(seconds){Text(num(seconds,1)+"s").tag(seconds)}
                            }.pickerStyle(.segmented).labelsHidden().frame(width:220)
                            Button("Export graph",systemImage:"camera"){exportPNG(LiveTraces(bits:bits,seconds:seconds).padding(),size:CGSize(width:1120,height:480))}.labelStyle(.iconOnly)
                        }
                        LiveTraces(bits:bits,seconds:seconds).id(ctx.date).frame(height:148)
                            .onTapGesture(count:2){seconds=60}
                            .onHover{hover=$0}
                    }
                    HStack{
                        Button(recording ? "Stop CSV":"Record CSV…"){c2action(101)}.buttonStyle(.borderedProminent).disabled(flag(0) && !recording)
                        Button(flag(0) ? "Resume":"Pause"){c2action(100)}.disabled(!flag(0) && !flag(6))
                        Button("Export session…"){c2action(105)}.disabled(!flag(7))
                        RatePicker()
                        Spacer()
                        Button("Reset session"){reset=true}.disabled(recording || !flag(6))
                    }.card(verticalPadding:10)
                    if !info(6).isEmpty{Text(info(6)).foregroundStyle(TileInk.secondary)}
                    if recording{Text("● Recording   "+num(c2metric(5,1),6)+" Wh   ·   "+clockText(c2metric(5,3)*1000)).foregroundStyle(Ink.efficiency)}
                    Fold(label:"USB Power Delivery",open:$details){
                        HStack{
                            ForEach(0..<6,id:\.self){i in
                                VStack{Text(["Protocol","PD power","Source","Position","PD voltage","PD current"][i]).font(.caption);Text(info(Int32(10+i)))}.frame(maxWidth:.infinity)
                            }
                        }
                        HStack{ForEach(0..<4,id:\.self){i in Text(["D+","D−","CC1","CC2"][i]+" "+num(c2metric(6,Int32(i)),3)+" V")}}
                    }
                    Fold(label:"Session statistics",open:$statistics){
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
                    }
                }.padding(.horizontal,12).padding(.top,10).padding(.bottom,20)
            }
        }.onAppear{
            wheel=NSEvent.addLocalMonitorForEvents(matching:.scrollWheel){e in
                guard hover,curve,e.window==NSApp.keyWindow else{return e}
                seconds=min(60,max(2,seconds*exp(-e.scrollingDeltaY*0.015)));return nil
            }
        }.onDisappear{if let wheel{NSEvent.removeMonitor(wheel);self.wheel=nil}}
        .alert("Reset session?",isPresented:$reset){
            Button("Cancel",role:.cancel){}
            Button("Reset",role:.destructive){c2action(106)}
        }message:{Text("The new session stays paused until you select Resume.")}
    }
}
