import SwiftUI
import AppKit
@main struct Check {
    @MainActor static func main() throws {
        _ = NSApplication.shared
        seedPlot()
        for width:CGFloat in [860,969,970,1010]{
            let dark = width==860 || width==1010
            let panel=VStack(spacing:16){
                MeterNavigation(selected:.constant(.monitor),compact:width<970)
                ForEach([9.9,10.0,100.0],id:\.self){v in
                    MeterMetricStrip(watts:v,wh:123.456789,volts:20.0134,amps:v/20)
                }
                MeterMetricStrip(watts:nil,wh:nil,volts:nil,amps:nil)
                SignalMeter(db:-101)
                LiveTraces(bits:4,seconds:300).frame(height:148).card()
                HStack{Label("Alientek C2 Pro",systemImage:"cable.connector");Spacer();Text("99,999 samples").readingColumn(112)}.card(tint:aqua)
                Preferences()
            }.padding(12).frame(width:width).foregroundStyle(TileInk.primary)
             .background(dark ? Midnight.window : Color(nsColor:.windowBackgroundColor))
             .environment(\.colorScheme,dark ? .dark:.light)
            let renderer=ImageRenderer(content:panel)
            guard let img=renderer.cgImage,let data=NSBitmapImageRep(cgImage:img).representation(using:.png,properties:[:]) else{fatalError()}
            precondition(img.width==Int(width))
            try data.write(to:URL(fileURLWithPath:"check-\(Int(width)).png"))
        }
    }
}
