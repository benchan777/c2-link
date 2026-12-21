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

// Cache projected trace density once per render. Hover scoring stays bounded
// even for a recording with millions of samples.
struct TooltipDensity {
    private var bins = Array(repeating: 0, count: 32 * 16)

    mutating func record(x: Double, y: Double) {
        guard (0...1).contains(x), (0...1).contains(y) else { return }
        bins[min(15, Int(y * 16)) * 32 + min(31, Int(x * 32))] += 1
    }

    func origin(plot: CGSize, box: CGSize, cursor: Double) -> CGPoint {
        let dx = max(0, plot.width - box.width)
        let dy = max(0, plot.height - box.height)
        let inset = min(8, dy / 2)
        // Keep the box away from the inspected transition. Use the less
        // crowded vertical corner on the opposite side of the crosshair.
        let x = cursor <= plot.width / 2 ? dx : 0
        let top = inset, bottom = dy - inset
        var balance = 0
        for row in 0..<16 {
            let cy = (Double(row) + 0.5) * plot.height / 16
            let weight = (cy <= top + box.height ? 1 : 0) - (cy >= bottom ? 1 : 0)
            if weight == 0 { continue }
            for col in 0..<32 {
                let cx = (Double(col) + 0.5) * plot.width / 32
                if cx >= x && cx <= x + box.width { balance += weight * bins[row * 32 + col] }
            }
        }
        return CGPoint(x: x, y: balance > 0 ? bottom : top)
    }
}
