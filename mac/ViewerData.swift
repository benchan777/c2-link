import Foundation

// Immutable snapshot prefixes stay shared with in-flight exports and renders.
// Only copy a bounded tail on append. Flatten once for an atomic export.
struct ViewerCSV:Sendable {
    private var chunks:[Data]
    private(set) var count:Int
    init(_ bytes:Data){chunks=[bytes];count=bytes.count}
    var header:Data?{
        guard let end=chunks[0].firstIndex(of:10) else{return nil}
        return Data(chunks[0].prefix(through:end))
    }
    func appending(_ bytes:Data)->ViewerCSV{
        var result=self
        if let last=chunks.last,last.count+bytes.count<=16384 {
            result.chunks[chunks.count-1].append(bytes)
        }else{result.chunks.append(bytes)}
        result.count+=bytes.count
        return result
    }
    var data:Data{
        if chunks.count==1{return chunks[0]}
        var output=Data(capacity:count)
        for chunk in chunks{output.append(chunk)}
        return output
    }
}

struct ViewerPosition:Codable,Equatable {
    let start,left,span:Double
    let following:Bool
    func fits(_ origin:Double,_ duration:Double)->Bool {
        start==origin && left>=origin && span>0 && left+span<=origin+duration+0.001
    }
}

// Follow the crosshair on the side with more space, including in narrow windows.
func tooltipOrigin(plot: CGSize, box: CGSize, cursor: CGFloat) -> CGPoint {
    let x = cursor <= plot.width / 2 ? cursor + 12 : cursor - 12 - box.width
    return CGPoint(x: max(0, min(x, plot.width - box.width)),
                   y: max(0, min(10, plot.height - box.height)))
}

enum CSVIntent: String, Sendable {
    case preview = "Preview"
    case save = "Import Only"
    case saveAndOpen = "Import & Open"
    case compare = "Compare Two CSVs"

    static func drop(option: Bool, shift: Bool) -> Self {
        shift ? .saveAndOpen : option ? .save : .preview
    }
    static func accepts(_ url: URL) -> Bool {
        url.isFileURL && url.pathExtension.lowercased() == "csv"
    }
}

func comparisonTime(elapsed: Double, first: Double, last: Double) -> Double? {
    guard elapsed >= 0, elapsed <= last-first else { return nil }
    return first+elapsed
}

enum ComparisonAlignment:String,CaseIterable {
    case elapsed="Elapsed time", progress="Duration (%)", active="First active sample", energy="Energy (%)"
}

struct ComparisonWindow:Equatable {
    var left=0.0, span=1.0
    init(_ start:Double=0,_ width:Double=1){
        span=min(1,max(0.0000001,width))
        left=min(1-span,max(0,start))
    }
    func zoom(_ factor:Double,anchor:Double,minimum:Double)->Self {
        let width=min(1,max(minimum,span*factor))
        return Self(left+anchor*(span-width),width)
    }
}

struct ComparisonTimeline:Equatable {
    let start:Double, end:Double, scale:Double
    func time(_ fraction:Double)->Double? {
        if fraction==1 && scale==end-start{return end}
        return comparisonTime(elapsed:fraction*scale,first:start,last:end)
    }
}

func comparisonPercent(_ a:Double,_ b:Double)->Double? {
    guard a.isFinite,b.isFinite,a != 0 else{return nil}
    let result=(b-a)/abs(a)*100
    return result.isFinite ? result:nil
}

func comparisonTick(_ milliseconds:Double,step:Double)->String {
    let ms=Int(milliseconds.rounded())
    let t=step<1000 ? ms/1000:Int((milliseconds/1000).rounded())
    let label=t>=3600 ? String(format:"%d:%02d:%02d",t/3600,t/60%60,t%60):String(format:"%d:%02d",t/60,t%60)
    return step<1000 ? label+String(format:".%03d",ms%1000):label
}

func deltaSign(_ value:Double)->String {
    value>0 ? "+":value<0 ? "−":""
}
