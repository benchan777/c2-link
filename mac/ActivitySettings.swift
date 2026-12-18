import SwiftUI

private func thresholdText(_ watts:Double)->String {
    let precision=abs(watts*100-(watts*100).rounded())>0.000001 ? 3:2
    return num(watts,precision)+" W"
}

struct ActivityField:View {
    let key:String,title:String,hint:String,choices:[Double],initial:Double,maximum:Double
    @AppStorage var value:Double
    @State var editing=false
    @State var draft=""
    @FocusState private var focused:Bool
    private func finish(){
        guard editing else{return}
        if let n=parsed{value=n}
        editing=false
    }
    init(_ key:String,_ title:String,_ hint:String,_ choices:[Double],_ initial:Double,_ maximum:Double){
        self.key=key;self.title=title;self.hint=hint;self.choices=choices;self.initial=initial;self.maximum=maximum
        _value=AppStorage(wrappedValue:initial,key)
    }
    var parsed:Double? {
        let input=draft.trimmingCharacters(in:.whitespaces).replacingOccurrences(of:",",with:".")
        if key=="Threshold" {
            guard input.range(of:#"^(?:[0-9]+(?:\.[0-9]{1,3})?|\.[0-9]{1,3})$"#, options:.regularExpression) != nil,
                  let w=Double(input),w<=maximum else{return nil}
            return w
        }
        let parts=input.components(separatedBy:":")
        guard parts.count<=2,parts.allSatisfy({!$0.isEmpty && $0.allSatisfy({$0.isASCII && $0.isNumber})}),
              let first=Double(parts[0]),first<=maximum else{return nil}
        var n=first
        if parts.count==2 {
            guard parts[1].count==2,let s=Double(parts[1]),s<60 else{return nil}
            n=first*60+s
        }
        return n<=maximum && (key != "Timeout" || n>0) ? n:nil
    }
    func display(_ n:Double)->String{key=="Threshold" ? thresholdText(n):num(n,0)+"s"}
    private func edit(){draft=String(format:"%.8g",value);editing=true}
    var body:some View{
        HStack(spacing:12){
            SettingTitle(title,hint)
            Spacer()
            if editing{
                if parsed==nil{Text(key=="Threshold" ? "Enter watts, up to 3 decimals":"Enter seconds or m:ss, max \(Int(maximum))s").foregroundStyle(.orange)}
                TextField(title,text:$draft).textFieldStyle(.roundedBorder).frame(width:116)
                    .focused($focused).onAppear{focused=true}
                    .onSubmit{if parsed != nil{finish()}}
                    .onExitCommand{editing=false}
                    .onChange(of:focused){_,active in if !active{finish()}}
                    .onDisappear{finish()}
            }else{
                Menu{
                    ForEach(choices,id:\.self){n in
                        Button{value=n}label:{
                            if n==value{Label(display(n),systemImage:"checkmark")}
                            else{Text(display(n))}
                        }
                    }
                    Divider()
                    Button("Custom…",action:edit)
                }label:{Text(display(value))}
                .menuStyle(.button).menuIndicator(.hidden).buttonStyle(SettingMenuStyle())
                .accessibilityLabel(title).accessibilityValue(display(value))
                Button(action:edit){
                    Image(systemName:"pencil").font(.system(size:12,weight:.medium))
                        .foregroundStyle(TileInk.secondary).frame(width:22,height:24).contentShape(Rectangle())
                }.buttonStyle(.plain).accessibilityLabel("Edit "+title).help("Edit "+title)
            }
        }
    }
}
struct ActivitySettings:View {
    @AppStorage("AdvancedRecording") var advanced=false
    @AppStorage("ActivityEnabled") var enabled=false
    @AppStorage("KeepIdle") var keep=false
    @AppStorage("Threshold") var threshold=0.1
    @AppStorage("Timeout") var timeout=120.0
    @AppStorage("Before") var before=5.0
    @AppStorage("Confirm") var confirm=3.0
    @State private var previous:(Double,Double,Double,Double,Double,Bool)?
    @AppStorage("After") var after=5.0
    var body:some View{
        SettingsSection(title:"Recording activity",icon:"waveform"){
            HStack{
                Text(!enabled ? "Continuous mode":thresholdText(threshold)+" threshold · "+num(timeout,0)+"s idle timeout").foregroundStyle(aqua)
                Spacer()
                if let old=previous{
                    Button("Undo reset"){
                        (threshold,confirm,timeout,before,after,keep)=old
                        previous=nil
                    }
                }
                Menu("Presets"){
                Button("Short sessions"){
                    previous=(threshold,confirm,timeout,before,after,keep)
                    confirm=2;timeout=15
                }.help("Confirm after 2 seconds and finish after 15 idle seconds. Keep threshold and buffers.")
                Button("Restore defaults"){
                    previous=(threshold,confirm,timeout,before,after,keep)
                    threshold=0.1;confirm=3;timeout=120;before=5;after=5;keep=false
                }.help("Restore timing, activity threshold, buffers and idle filtering. Automatic recording stays unchanged.")
                }.fixedSize()
            }
            HStack{
                SettingTitle("Automatic idle detection",flag(1) ? "Stop manual recording to enable this option." : "On records confirmed activity. Off records continuously, including idle time, when local CSV storage is enabled.")
                SettingsInfo(title:"Automatic session reset",text:"After the idle timeout, the recording stays in Recordings and live totals restart at zero. Manual recording runs until you stop it.")
                Spacer()
                Toggle("Automatic idle detection",isOn:Binding(get:{enabled},set:{if $0 != enabled{c2action(109)}})).labelsHidden().controlSize(.small).disabled(flag(1))
            }
            if enabled{
                Divider()
                ActivityField("Threshold","Activity threshold","Start when the magnitude of measured power exceeds this threshold.",[0,0.01,0.05,0.1,0.2,0.5,1],0.1,30000)
                ActivityField("Confirm","Start confirmation","How long power must stay above the threshold. Set to zero for an immediate start.",[0,1,2,3,5,10,30],3,300)
                ActivityField("Timeout","Idle timeout","Stop after power stays idle this long. Shorter pauses stay in the recording.",[1,15,30,60,120,300,600],120,3600)
                Divider()
                Text("Recording buffers").font(.headline)
                ActivityField("Before","Before activity","Include readings leading up to the first active sample.",[0,2,5,10,15],5,600)
                ActivityField("After","After activity","Keep readings after the last active sample.",[0,2,5,10,15],5,600)
                if after>=timeout{Text("The idle timeout takes priority over the after buffer.").foregroundStyle(.orange)}
                Divider()
                HStack{
                    SettingTitle("Discard idle-only recordings","Skip recordings that never reach confirmed activity.")
                    Spacer()
                    Toggle("Discard idle-only recordings",isOn:Binding(get:{!keep},set:{keep = !$0})).labelsHidden().controlSize(.small)
                }
            }
            Divider()
            DisclosureGroup("Advanced recording"){
                if flag(1) || flag(0) || flag(22){
                    HStack{
                        Toggle("Show manual controls and graph export",isOn:$advanced).labelsHidden().disabled(true)
                        Text("Show manual controls and graph export").foregroundStyle(TileInk.secondary)
                    }.help("Finish manual recording or resume the session to change this setting.")
                }else{
                    Toggle("Show manual controls and graph export",isOn:$advanced)
                }
                if advanced || flag(1) || flag(0) || flag(22){
                    Text("Manual recording ends the current session. Resume session recording after stopping. Pause suspends capture.").foregroundStyle(TileInk.secondary)
                    TimelineView(.periodic(from:.now,by:1)){_ in
                        HStack{
                            Button(flag(1) ? "Stop manual recording":"Save and start manual…"){c2action(101)}.disabled((flag(0) && !flag(1)) || flag(16))
                            if flag(22) && !flag(1){Button("Resume session recording"){c2action(115)}}
                            Button(flag(0) ? "Resume":"Pause"){c2action(100)}.disabled(!flag(0) && !flag(6))
                            Button("Export session…"){c2action(105)}.disabled(!flag(7))
                        }
                    }
                }
            }
        }
    }
}
