import SwiftUI

struct MergeSheet:View{
    @ObservedObject private var nas=Synology.shared
    @Environment(\.dismiss) private var dismiss
    @State var sources:[MergeSource]
    var finished:(String)->Void
    @State private var compact=false
    @State private var product:MergeProduct?
    @State private var progress=0
    @State private var job:Task<Void,Never>?
    @State private var error=""
    @State private var fresh=false
    private var prior:String?{
        guard let product else{return nil}
        return UserDefaults.standard.string(forKey:"merge."+product.map.operation)
    }
    private var eligible:Bool{
        sources.count>=2 && !sources.contains{$0.uncertain && !$0.confirmed}
    }
    private func check()throws{
        let recent=Set(CsvStore().recent)
        try checkedSync(!nas.busy && c2busy()==0,"Wait for sync and USB transfers to finish.")
        for s in sources{
            try checkedSync(recent.contains(s.id) && !CsvStore.active(s.id) && MeterMerge.stamp(s.id)==s.revision,"A source changed or is protected. Reopen Merge.")
        }
    }
    private func run(){
        guard eligible,job==nil,!nas.editingLibrary else{return}
        let input=sources,trim=compact
        progress=0;error="";nas.editingLibrary=true
        job=Task{
            defer{nas.editingLibrary=false;job=nil}
            do{
                try check()
                if let product{
                    let task=Task.detached(priority:.userInitiated){try MergeStore.stage(product,input)}
                    let dir=try await withTaskCancellationHandler(operation:{try await task.value},onCancel:{task.cancel()})
                    defer{try? FileManager.default.removeItem(at:dir)}
                    try Task.checkCancellation()
                    try check()
                    try checkedSync(prior==nil || fresh,"This merge was already created.")
                    let target=dir.deletingLastPathComponent().appendingPathComponent(product.map.id.uuidString)
                    try FileManager.default.moveItem(at:dir,to:target)
                    try MergeStore.register(target,product.map)
                    finished(target.appendingPathComponent("Merged.csv").path)
                    dismiss()
                }else{
                    let task=Task.detached(priority:.userInitiated){
                        try MeterMerge.prepare(input,compact:trim){n in Task{@MainActor in progress=n}}
                    }
                    let output=try await withTaskCancellationHandler(operation:{try await task.value},onCancel:{task.cancel()})
                    try Task.checkCancellation()
                    try check()
                    product=output
                }
            }catch is CancellationError{error="Cancelled. Originals kept."}
            catch let failure{error=failure.localizedDescription}
        }
    }
    private func editor(_ item:Binding<MergeSource>)->some View{
        let source=item.wrappedValue
        let date=Binding<Date>(get:{Date(timeIntervalSince1970:Double(source.start)/1000)},set:{d in
            item.start.wrappedValue=Int64(floor(d.timeIntervalSince1970/60))*60000+source.start%60000
        })
        let seconds=Binding<Int>(get:{Int(source.start/1000%60)},set:{item.start.wrappedValue=source.start/60000*60000+Int64(min(59,max(0,$0)))*1000+source.start%1000})
        let ms=Binding<Int>(get:{Int(source.start%1000)},set:{item.start.wrappedValue=source.start/1000*1000+Int64(min(999,max(0,$0)))})
        return VStack(alignment:.leading,spacing:6){
            Text(source.name).bold().lineLimit(1)
            HStack{
                DatePicker("Start",selection:date,displayedComponents:[.date,.hourAndMinute])
                TextField("s",value:seconds,format:.number).frame(width:35);Text("s")
                TextField("ms",value:ms,format:.number).frame(width:48)
                Text("ms").foregroundStyle(TileInk.secondary)
                Spacer()
                Text(source.samples.formatted()+" samples").foregroundStyle(TileInk.secondary)
            }
            if source.uncertain{
                Toggle("I’ve checked this estimated start time",isOn:item.confirmed)
            }
            Divider()
        }
    }
    private var inputs:some View{
        VStack(alignment:.leading,spacing:10){
            Text("Check the first sample’s local time. File dates can reflect an export or USB download. Correct estimates before continuing.").foregroundStyle(TileInk.secondary)
            ScrollView{
                VStack(alignment:.leading,spacing:10){
                    ForEach($sources){item in editor(item)}
                }
            }.frame(height:min(330,Double(sources.count)*104))
            Toggle("Remove gaps",isOn:$compact)
            Text("Skip time between recordings. Keep pauses within each recording.").font(.callout).foregroundStyle(TileInk.secondary)
        }
    }
    private func review(_ output:MergeProduct)->some View{
        VStack(alignment:.leading,spacing:10){
            Text(output.map.rows.formatted()+" samples   ·   "+clockText(Double(output.elapsed))).bold()
            Text(num(output.wh,6)+" Wh   ·   "+num(output.mah,3)+" mAh").foregroundStyle(actionInk).font(.title3.bold())
            Text(compact ? "Time between parts removed":"Time between parts preserved")
            ScrollView{
                ForEach(output.map.spans,id:\.source){part in
                    HStack{
                        Text(sources.first{$0.identity==part.source}?.name ?? "").lineLimit(1)
                        Spacer()
                        if part.shared{Text("Shared endpoint").foregroundStyle(TileInk.secondary)}
                        Text(clockText(Double(part.offset))).monospacedDigit()
                    }
                }
            }.frame(height:min(230,Double(sources.count)*28))
            if prior != nil{
                Text("This merge was created before. Its previous copy may have been deleted.").foregroundStyle(.orange)
                Toggle("Create another independent copy",isOn:$fresh)
            }
        }
    }
    var body:some View{
        VStack(alignment:.leading,spacing:16){
            Text("Merge \(sources.count) recordings?").font(.title2.bold())
            Text("Create a new recording in time order. Originals stay saved. Gaps never add energy or charge.")
            Group{if let product{review(product)}else{inputs}}.disabled(job != nil)
            if !error.isEmpty{Text(error).foregroundStyle(.orange)}
            HStack{
                if job != nil{
                    ProgressView().controlSize(.small)
                    Text(product==nil ? "Checked \(progress) of \(sources.count)":"Verifying and saving…")
                }else if product != nil{Button("Back"){product=nil;fresh=false;error=""}}
                Spacer()
                Button("Cancel"){if let job{job.cancel()}else{dismiss()}}.keyboardShortcut(.cancelAction)
                Button(product==nil ? "Preview":"Merge"){run()}.buttonStyle(.glassProminent)
                    .disabled(job != nil || nas.busy || !eligible || (prior != nil && !fresh)).keyboardShortcut(.defaultAction)
            }
        }.padding(24).frame(width:590).interactiveDismissDisabled(job != nil)
    }
}
