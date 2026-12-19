import AppKit
import SwiftUI
import Charts

func adaptive(_ dark:Color, _ red:Double,_ green:Double,_ blue:Double) -> Color {
  let night = NSColor(dark)
  let day = NSColor(srgbRed:red,green:green,blue:blue,alpha:1)
  return Color(nsColor:NSColor(name:nil) { look in
    let isDark = look.bestMatch(from:[.darkAqua,.aqua]) == .darkAqua
    let color = isDark ? night : day
    if look.name == .accessibilityHighContrastAqua || look.name == .accessibilityHighContrastDarkAqua {
      return color.blended(withFraction:0.22,of:isDark ? .white : .black) ?? color
    }
    return color
  })
}
let aqua = adaptive(Midnight.rgb(0x38DCE6),0,0.41,0.44)
let gold = adaptive(Midnight.rgb(0xFFC043),0.53,0.34,0)
enum Midnight {
  static func rgb(_ hex:Int) -> Color {
    Color(.sRGB,red:Double(hex >> 16)/255,green:Double(hex >> 8 & 255)/255,blue:Double(hex & 255)/255)
  }
  static let window = rgb(0x0D131A)
  static let card = rgb(0x171F28)
  static let raised = rgb(0x1D2732)
  static let first = rgb(0x12252B)
  static let second = rgb(0x252321)
  static let border = rgb(0x2A3541)
  static let label = rgb(0xE6EBF0)
  static let detail = rgb(0xB7C6D6)
}

let plotGridInk=adaptive(Midnight.rgb(0x415063),0.69,0.73,0.77)
let plotGridStyle=StrokeStyle(lineWidth:0.8,dash:[3,3])

enum TileInk: ShapeStyle {
  case primary, secondary, raised, header
  func resolve(in env:EnvironmentValues) -> some ShapeStyle {
    let dark = env.colorScheme == .dark
    let standard = dark && env.colorSchemeContrast != .increased
    switch self {
    case .primary: return standard ? AnyShapeStyle(Midnight.label) : AnyShapeStyle(Color.primary)
    case .secondary: return standard ? AnyShapeStyle(Midnight.detail) : AnyShapeStyle(HierarchicalShapeStyle.secondary)
    case .raised: return AnyShapeStyle(dark ? Midnight.raised : Color(nsColor:.controlBackgroundColor))
    case .header: return dark ? AnyShapeStyle(Midnight.raised) : AnyShapeStyle(BackgroundStyle())
    }
  }
}

private struct NestedSurface: EnvironmentKey { static let defaultValue = false }
private extension EnvironmentValues {
  var nestedSurface:Bool {
    get { self[NestedSurface.self] }
    set { self[NestedSurface.self] = newValue }
  }
}

struct CardSurface: ViewModifier {
  @Environment(\.colorSchemeContrast) var contrast
  @Environment(\.accessibilityReduceTransparency) var opaque
  @Environment(\.colorScheme) var scheme
  @Environment(\.nestedSurface) private var nested
  let tint: Color
  let verticalPadding: CGFloat
  var horizontalPadding: CGFloat = 18
  private var fill:Color {
    if tint == aqua { return Midnight.first }
    if tint == gold { return Midnight.second }
    return nested ? Midnight.raised : Midnight.card
  }
  func body(content:Content) -> some View {
    let shape = RoundedRectangle(cornerRadius:20,style:.continuous)
    let strong = contrast == .increased
    content.environment(\.nestedSurface,true)
      .padding(.horizontal,horizontalPadding).padding(.vertical,verticalPadding)
      .frame(maxWidth:.infinity,alignment:.leading)
      .background {
        if scheme == .dark {
          shape.fill(fill)
            .overlay(shape.strokeBorder(strong ? Color.white.opacity(0.55) : Midnight.border,lineWidth:strong ? 1.5 : 1))
        } else {
          shape.fill(Color.white.opacity(opaque || strong ? 1 : 0.96))
            .overlay(shape.fill(LinearGradient(colors:[tint.opacity(0.09),.clear],startPoint:.topLeading,endPoint:.bottomTrailing)))
            .overlay(shape.strokeBorder(Color.primary.opacity(strong ? 0.5 : 0.085),lineWidth:strong ? 1.5 : 1))
        }
      }
  }
}
struct CapsuleSurface: ViewModifier {
  @Environment(\.accessibilityReduceTransparency) var opaque
  @Environment(\.colorSchemeContrast) var contrast
  func body(content:Content) -> some View {
    if opaque || contrast == .increased {
      content.background(TileInk.raised,in:Capsule())
        .overlay(Capsule().strokeBorder(Color.primary.opacity(0.55)))
    } else { content.glassEffect(.regular,in:.capsule) }
  }
}
extension View {
  func card(tint:Color = .clear, verticalPadding:CGFloat = 18) -> some View {
    modifier(CardSurface(tint:tint,verticalPadding:verticalPadding))
  }
  func glassCapsule() -> some View { modifier(CapsuleSurface()) }
}
extension View {
  func readingColumn(_ width: CGFloat, alignment: Alignment = .trailing) -> some View {
    self.monospacedDigit().lineLimit(1).minimumScaleFactor(0.75)
      .frame(width:width,alignment:alignment)
  }
}

enum Ink {
  static let output = adaptive(Midnight.rgb(0x38DCE6),0.0/255,98.0/255,112.0/255)
  static let energy = adaptive(Midnight.rgb(0xD5B4FF),103.0/255,53.0/255,162.0/255)
  static let input = adaptive(Midnight.rgb(0x81AFFF),36.0/255,78.0/255,176.0/255)
  static let voltage = adaptive(Midnight.rgb(0x76ED91),0.0/255,101.0/255,59.0/255)
  static let current = adaptive(Midnight.rgb(0xFF974A),133.0/255,73.0/255,0.0/255)
  static let efficiency = adaptive(Color(red:0.40, green:0.90, blue:0.68),0.01,0.42,0.26)
  static let loss = adaptive(Color(red:1, green:0.75, blue:0.38),0.62,0.31,0.01)
}
enum PageLayout {
  static let margin: CGFloat = 12
  static let cardSpacing: CGFloat = 16
}

enum Page: String, CaseIterable {
  case monitor = "Monitor"
  case history = "Recordings"
  case details = "Settings"
  var symbol: String {
    switch self {
    case .monitor: return "waveform.path.ecg"
    case .history: return "clock.arrow.circlepath"
    case .details: return "gearshape"
    }
  }
}
struct MeterNavigation: View {
  @Binding var selected: Page
  let compact: Bool
  @Environment(\.colorScheme) private var scheme
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  var body:some View {
    HStack(spacing:2) {
      ForEach(Page.allCases,id:\.self) { page in
        Button {
          withAnimation(reduceMotion ? nil : .easeInOut(duration:0.16)) { selected = page }
        } label: {
          HStack(spacing:5) {
            Image(systemName:page.symbol).font(.system(size:11,weight:.medium))
            if !compact { Text(page.rawValue).font(.system(size:12,weight:.semibold)) }
          }
            .frame(width:compact ? 41 : 96,height:26).foregroundStyle(selected == page ? Color.black : (scheme == .dark ? Midnight.label : Color.primary))
            .background(selected == page ? Color(red:0.30,green:0.87,blue:0.90) : .clear,in:Capsule())
            .padding(.vertical,2).contentShape(Rectangle())
        }.buttonStyle(.plain)
          .help(page.rawValue)
          .accessibilityLabel(page.rawValue).accessibilityAddTraits(selected == page ? .isSelected : [])
      }
    }.padding(.horizontal,2).glassCapsule().fixedSize()
  }
}
struct MeterMetricStrip: View {
  let watts, wh, volts, amps: Double?
  var body: some View {
    HStack(spacing:12) {
      metric("Power",number(watts,3),Ink.output,"W")
      Divider()
      metric("Session energy",number(wh,6),Ink.energy,"Wh")
      Divider()
      metric("Voltage",number(volts,4),Ink.voltage,"V")
      Divider()
      metric("Current",number(amps,4),Ink.current,"A")
    }.fixedSize(horizontal:false,vertical:true).card()
  }
  func metric(_ label:String,_ value:String,_ color:Color,_ unit:String) -> some View {
    VStack(alignment:.leading,spacing:5) {
      Text(label).font(.headline).foregroundStyle(TileInk.secondary)
        .frame(maxWidth:.infinity,alignment:.leading)
        .lineLimit(1).minimumScaleFactor(0.7)
      HStack(alignment:.firstTextBaseline,spacing:4) {
        Text(value).font(.system(size:26,weight:.bold,design:.rounded))

        Text(unit).font(.system(size:16,weight:.medium,design:.rounded))
      }.foregroundStyle(color)
    }.monospacedDigit().lineLimit(1).minimumScaleFactor(0.62)
      .frame(minWidth:0,maxWidth:.infinity,alignment:.leading)
  }
}

// Size the menu label itself so the visible surface and hit target match.
struct MoreActions<Content: View>: View {
  let title: String
  @ViewBuilder let content: () -> Content

  var body: some View {
    Menu(content: content) {
      Image(systemName: "ellipsis")
        .font(.system(size: 13, weight: .semibold))
        .foregroundStyle(aqua)
        .frame(width: 38, height: 24)
        .background(aqua.opacity(0.08), in: RoundedRectangle(cornerRadius: 6))
        .contentShape(Rectangle())
    }
    .menuStyle(.button)
    .buttonStyle(.plain)
    .menuIndicator(.hidden)
    .fixedSize()
    .accessibilityLabel(title)
    .help(title)
  }
}

struct SettingsSection<Content:View>:View {
    let title:String
    let icon:String
    @ViewBuilder let content:()->Content
    @AppStorage private var expanded:Bool
    private var options:AnyView?
    init<Options:View>(title:String,icon:String,@ViewBuilder options:()->Options,@ViewBuilder content:@escaping ()->Content){
        self.init(title:title,icon:icon,content:content)
        self.options=AnyView(options())
    }
    init(title:String,icon:String,@ViewBuilder content:@escaping ()->Content){
        self.title=title;self.icon=icon;self.content=content
        _expanded=AppStorage(wrappedValue:true,"settings.expanded."+title)
    }
    var body:some View {
        VStack(alignment:.leading,spacing:12){
            HStack(spacing:8){
            Button{expanded.toggle()}label:{
                HStack{
                    Label {
                        Text(title).font(.system(size:13,weight:.bold)).foregroundStyle(aqua)
                    } icon:{
                        Image(systemName:icon).font(.system(size:14)).foregroundStyle(aqua).frame(width:18)
                    }
                    Spacer()
                    if !expanded{
                        Text(["Storage":"Recordings and previews","Connection":"Launch and reconnect","Appearance":"Theme","Recording activity":"Timing and buffers","Recording sync":"Synology","Diagnostics":"Logs and reports","Alerts":"Power and current"][title] ?? "Show details").font(.caption).foregroundStyle(TileInk.secondary)
                    }
                    if options != nil{Color.clear.frame(width:38,height:24)}
                    Image(systemName:expanded ? "chevron.down":"chevron.right").font(.system(size:11,weight:.semibold)).foregroundStyle(TileInk.secondary).frame(width:16,height:16)
                }.contentShape(Rectangle())
            }.buttonStyle(.plain).accessibilityValue(expanded ? "Expanded":"Collapsed")
            .overlay(alignment:.trailing){
                if let options{options.padding(.trailing,24)}
            }
            }
            if expanded{
                Divider()
                VStack(alignment:.leading,spacing:12){content()}
            }
        }
        .font(.system(size:13))
        .modifier(CardSurface(tint:.clear,verticalPadding:16,horizontalPadding:16))
    }
}

struct SettingTitle:View {
    let label:String
    let detail:String
    init(_ label:String,_ detail:String){self.label=label;self.detail=detail}
    var body:some View{
        VStack(alignment:.leading,spacing:3){
            Text(label)
            Text(detail).font(.system(size:12)).foregroundStyle(TileInk.secondary)
                .fixedSize(horizontal:false,vertical:true)
        }.accessibilityElement(children:.combine)
    }
}

struct SettingMenuStyle:ButtonStyle {
    @Environment(\.isEnabled) private var enabled
    var width:CGFloat = 116
    func makeBody(configuration:Configuration)->some View{
        HStack(spacing:5){
            configuration.label.monospacedDigit().lineLimit(1).minimumScaleFactor(0.8)
            Spacer(minLength:0)
            Image(systemName:"chevron.down").font(.caption2.bold()).accessibilityHidden(true)
        }
        .padding(.horizontal,10).frame(width:width,height:24)
        .foregroundStyle(enabled ? aqua:adaptive(Midnight.detail,0.33,0.36,0.40))
        .background(aqua.opacity(configuration.isPressed ? 0.18:0.08),in:RoundedRectangle(cornerRadius:6))
        .contentShape(Rectangle())
    }
}

struct SettingsInfo:View{
    let title:String
    let text:String
    @State private var presented=false
    var body:some View{
        Button(title,systemImage:"info.circle"){presented.toggle()}
            .labelStyle(.iconOnly).buttonStyle(.plain).foregroundStyle(TileInk.secondary).help(title)
            .popover(isPresented:$presented){
                Text(text).frame(width:280,alignment:.leading).fixedSize(horizontal:false,vertical:true).padding()
            }
    }
}
