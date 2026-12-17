import SwiftUI

struct LiveTraces:View{
    var bits:Int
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
                for n in 0..<count where c2point(Int32(n),3)>=last-60{peak=max(peak,c2point(Int32(n),Int32(k))*1.05)}
                for i in 0...4{
                    let x=76+width*Double(i)/4
                    grid.move(to:CGPoint(x:x,y:y));grid.addLine(to:CGPoint(x:x,y:y+h))
                    if lane==bits.nonzeroBitCount{
                        context.draw(Text(i==4 ? "Now":"−\((4-i)*15)s").font(.callout).foregroundColor(.secondary),at:CGPoint(x:x,y:size.height-8),anchor:i==4 ? .trailing:.center)
                    }
                }
                for i in 0...2{
                    let z=y+h*Double(i)/2
                    grid.move(to:CGPoint(x:76,y:z));grid.addLine(to:CGPoint(x:76+width,y:z))
                }
                context.stroke(grid,with:.color(.white.opacity(0.14)))
                context.draw(Text(num(peak,3)+" "+units[k]).font(.callout.monospacedDigit()).foregroundColor(inks[k]),at:CGPoint(x:70,y:y+6),anchor:.trailing)
                var first=true
                for n in 0..<count{
                    let i=Int32(n),t=c2point(i,3)
                    guard last-t<=60 else{continue}
                    let point=CGPoint(x:76+width*(1-(last-t)/60),y:y+h*(1-c2point(i,Int32(k))/peak))
                    if first || c2point(i,4)>0{path.move(to:point);first=false}
                    path.addLine(to:point)
                    if n==count-1 {context.fill(Path(ellipseIn:CGRect(x:point.x-2,y:point.y-2,width:4,height:4)),with:.color(inks[k]))}
                }
                context.stroke(path,with:.color(inks[k]),lineWidth:1.6)
            }
        }.accessibilityLabel("Live measurements over sixty seconds")
    }
}
struct MonitorPage:View{
    @State var bits=7
    @State var reset=false
    @State var details=false
    @State var tick=0
    var connection:some View{
        let connected=flag(2)
        return HStack{
            Button("Scan",systemImage:"dot.radiowaves.left.and.right"){c2action(103)}.disabled(connected || !flag(3))
            Picker("Meter",selection:Binding(get:{c2flag(5)},set:{c2select($0);tick+=1})){
                if c2flag(5)<0{Text("Select C2 Pro").tag(Int32(-1))}
                ForEach(0..<Int(c2flag(4)),id:\.self){i in Text(info(Int32(i+100))).tag(Int32(i))}
            }.labelsHidden().disabled(connected)
            Button(connected ? "Disconnect":"Connect"){c2action(104)}.buttonStyle(.glassProminent).disabled(!connected && (c2flag(5)<0 || !flag(3)))
            Spacer()
            Picker("Sampling rate",selection:Binding(get:{c2rate()},set:{c2action($0+110);tick+=1})){
                ForEach(Array(["1","2","3.33","5","10"].enumerated()),id:\.offset){i,t in Text(t+" SPS").tag(Int32(i))}
            }.labelsHidden().frame(width:106)
        }
    }
    func tile(_ k:Int)->some View{
        let i=Int32(k)
        return VStack(alignment:.leading,spacing:6){
            HStack{Circle().fill(inks[k]).frame(width:8,height:8);Text(channels[k]+" / "+units[k]).font(.headline)}
            Text(num(c2metric(0,i),k==2 ? 3:4)).font(.system(size:42,weight:.semibold)).lineLimit(1).minimumScaleFactor(0.65).foregroundStyle(inks[k])
            HStack{
                ForEach(1...3,id:\.self){n in
                    VStack(alignment:.leading){
                        Text(["Min","Avg","Max"][n-1]).foregroundStyle(.secondary)
                        Text(num(c2metric(Int32(n),i),k==2 ? 3:4))
                    }.frame(maxWidth:.infinity,alignment:.leading)
                }
            }.font(.callout)
        }.monospacedDigit().padding(14).background(surface,in:RoundedRectangle(cornerRadius:17)).environment(\.colorScheme,.dark)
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
        TimelineView(.periodic(from:.now,by:0.2)){ctx in
            let _=tick
            let recording=flag(1)
            VStack(alignment:.leading,spacing:12){
                connection
                HStack{Text(info(4));Spacer();Text(info(5))}.foregroundStyle(.secondary)
                HStack(spacing:12){ForEach(0..<3,id:\.self){tile($0)}}.id(ctx.date)
                Grid(alignment:.leading,horizontalSpacing:20,verticalSpacing:5){
                    GridRow{ForEach(["","Charge","Energy","Active","Elapsed","Samples"],id:\.self){Text($0).font(.callout).foregroundStyle(.secondary)}}
                    totals(4,"Session")
                    if recording || c2metric(5,4)>0{totals(5,recording ? "Recording":"Last CSV")}
                }.font(.title3).monospacedDigit().padding(12)
                 .frame(maxWidth:.infinity,alignment:.leading)
                 .background(.quaternary,in:RoundedRectangle(cornerRadius:14))
                VStack{
                    HStack{
                        Text(flag(0) ? "Paused":"Live · 60 seconds").font(.headline)
                        Spacer()
                        ForEach(0..<3,id:\.self){i in
                            Button(channels[i]){if bits != 1<<i {bits ^= 1<<i}}.buttonStyle(.plain).foregroundStyle(bits & (1<<i)==0 ? Color.gray:inks[i])
                        }
                    }
                    LiveTraces(bits:bits).id(ctx.date).frame(minHeight:120)
                }.padding(12).background(surface,in:RoundedRectangle(cornerRadius:18)).environment(\.colorScheme,.dark)
                DisclosureGroup("USB Power Delivery",isExpanded:$details){
                    HStack{
                        ForEach(0..<6,id:\.self){i in
                            VStack{Text(["Protocol","PD power","Source","Position","PD voltage","PD current"][i]).font(.caption);Text(info(Int32(10+i)))}.frame(maxWidth:.infinity)
                        }
                    }
                    HStack{ForEach(0..<4,id:\.self){i in Text(["D+","D−","CC1","CC2"][i]+" "+num(c2metric(6,Int32(i)),3)+" V")}}
                }
                HStack{
                    Button(recording ? "Stop CSV":"Record CSV…"){c2action(101)}.buttonStyle(.glassProminent).disabled(flag(0) && !recording)
                    Button(flag(0) ? "Resume":"Pause"){c2action(100)}.disabled(!flag(0) && !flag(6))
                    Button("Export session…"){c2action(105)}.disabled(!flag(7))
                    Button("Reset session"){reset=true}.disabled(recording || !flag(6))
                    Spacer()
                    Text(info(6)).font(.caption).lineLimit(2)
                }
            }.buttonStyle(.glass).padding(18)
        }.navigationTitle("Monitor")
        .toolbar{Button("Export live graph",systemImage:"camera"){exportPNG(LiveTraces(bits:bits).padding(),size:CGSize(width:1120,height:480))}}
        .alert("Reset session?",isPresented:$reset){
            Button("Cancel",role:.cancel){}
            Button("Reset",role:.destructive){c2action(106)}
        }message:{Text("The new session stays paused until you select Resume.")}
    }
}
