import SwiftUI

struct ActivityField:View {
    let key:String,title:String,hint:String,choices:[Double],initial:Double,maximum:Double
    @AppStorage var value:Double
    @State var editing=false
    @State var draft=""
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
    func display(_ n:Double)->String{String(format:"%.8g",n)+(key=="Threshold" ? " W":" s")}
    var body:some View{
        HStack{
            VStack(alignment:.leading){Text(title);Text(hint).font(.callout).foregroundStyle(TileInk.secondary)}
            Spacer()
            Menu(display(value)){
                ForEach(choices,id:\.self){n in Button(display(n)){value=n}}
                Button("Custom…"){draft=String(format:"%.8g",value);editing=true}
            }.frame(width:110)
            Button("Edit "+title,systemImage:"pencil"){draft=String(format:"%.8g",value);editing=true}
                .buttonStyle(.plain).labelStyle(.iconOnly).frame(width:22,height:22)
        }.alert(title,isPresented:$editing){
            TextField(title,text:$draft)
            Button("Cancel",role:.cancel){}
            Button("Save"){if let n=parsed{value=n}}.disabled(parsed==nil)
        }message:{Text(key=="Threshold" ? "Watts, up to three decimals":"Whole seconds or m:ss, up to \(Int(maximum)) seconds")}
    }
}
struct ActivitySettings:View {
    @AppStorage("ActivityEnabled") var enabled=false
    @AppStorage("KeepIdle") var keep=false
    @AppStorage("Threshold") var threshold=0.1
    @AppStorage("Timeout") var timeout=120.0
    @AppStorage("After") var after=5.0
    var body:some View{
        VStack(alignment:.leading,spacing:12){
            HStack{Image(systemName:"waveform").foregroundStyle(aqua);Text("Recording activity").font(.headline)}
            Divider()
            Text(enabled ? String(format:"%.2f W threshold · %.0fs idle timeout",threshold,timeout) : "Manual CSV and session export available").foregroundStyle(aqua)
            HStack{
                VStack(alignment:.leading,spacing:4){
                    Text("Automatic recording")
                    Text(flag(1) ? "Stop manual CSV to enable." : "Record charging activity and skip long idle periods.").foregroundStyle(TileInk.secondary)
                }
                Spacer()
                Toggle("Automatic recording",isOn:Binding(get:{enabled},set:{if $0 != enabled{c2action(109)}})).labelsHidden().controlSize(.small).disabled(flag(1))
            }
            if enabled{
                Divider()
                ActivityField("Threshold","Activity threshold","Start above this power magnitude.",[0,0.01,0.05,0.1,0.2,0.5,1],0.1,30000)
                ActivityField("Confirm","Start confirmation","Continuous activity required to start.",[0,1,2,3,5,10,30],3,300)
                ActivityField("Timeout","Idle timeout","Shorter pauses stay in the recording.",[1,15,30,60,120,300,600],120,3600)
                Divider()
                Text("Recording buffers").font(.headline)
                ActivityField("Before","Before activity","Include readings leading up to the first active sample.",[0,2,5,10,15],5,600)
                ActivityField("After","After activity","Keep readings after the last active sample.",[0,2,5,10,15],5,600)
                if after>=timeout{Text("The idle timeout takes priority over the after buffer.").foregroundStyle(.orange)}
                Divider()
                HStack{
                    Text("Discard idle-only recordings")
                    Spacer()
                    Toggle("Discard idle-only recordings",isOn:Binding(get:{!keep},set:{keep = !$0})).labelsHidden().controlSize(.small)
                }
                Text("After timeout, the saved recording stays in Recordings and live totals restart at zero.").foregroundStyle(TileInk.secondary)
            }
        }.card()
    }
}
