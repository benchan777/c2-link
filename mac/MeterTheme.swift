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
private struct MeterPalette {
  let window, card, raised, first, second, border, label, detail: Color
  let action, selection, heading, reading, trace, surface, success: Color

  init(window: Int, card: Int, raised: Int, first: Int, second: Int, border: Int,
       label: Int, detail: Int, action: Int, selection: Int, heading: Int,
       reading: Int, trace: Int, success: Int, daylight: Int, lightTrace: Int) {
    let rgb = Midnight.rgb
    func pair(_ night: Int, _ day: Int) -> Color {
      adaptive(rgb(night), Double(day >> 16)/255, Double(day >> 8 & 255)/255, Double(day & 255)/255)
    }
    self.window = rgb(window)
    self.card = rgb(card)
    self.raised = rgb(raised)
    self.first = rgb(first)
    self.second = rgb(second)
    self.border = rgb(border)
    self.label = rgb(label)
    self.detail = rgb(detail)
    self.selection = rgb(selection)
    self.action = pair(action, daylight)
    self.heading = pair(heading, heading == label ? 0x19181A : daylight)
    self.reading = pair(reading, 0x141316)
    self.trace = pair(trace, lightTrace)
    self.surface = pair(card, 0xFFFFFF)
    self.success = adaptive(rgb(success),0.01,0.42,0.26)
  }

  static let neutral = MeterPalette(
    window:0x0D131A, card:0x171F28, raised:0x1D2732, first:0x19242D, second:0x252321,
    border:0x34414D, label:0xFFFFFF, detail:0xD5D7DB, action:0xFFDA91, selection:0xFFDA91,
    heading:0xFFFFFF, reading:0xFFFFFF, trace:0x38DCE6, success:0x80EDB1, daylight:0x784A00, lightTrace:0x006270)
  static let warm = MeterPalette(
    window:0x161412, card:0x211F1C, raised:0x2D2A25, first:0x30291F, second:0x332922,
    border:0x484239, label:0xFFFBF0, detail:0xE3DBCE, action:0xFFE4B1, selection:0xFFD58C,
    heading:0xFFD58C, reading:0xFFF6DC, trace:0xFFDA91, success:0xADE5A2, daylight:0x803C00, lightTrace:0x894B00)
  static let contrast = MeterPalette(
    window:0x101012, card:0x1C1C20, raised:0x28282E, first:0x282533, second:0x28282E,
    border:0x54545F, label:0xFFFFFF, detail:0xE1E1E6, action:0xD4C3FF, selection:0xD4C3FF,
    heading:0xFFFFFF, reading:0xFFFFFF, trace:0xF8F8FA, success:0x91EFB4, daylight:0x51318C, lightTrace:0x101012)
  static let original = MeterPalette(
    window:0x0D131A, card:0x171F28, raised:0x1D2732, first:0x12252B, second:0x252321,
    border:0x2A3541, label:0xE6EBF0, detail:0xB7C6D6, action:0x38DCE6, selection:0x4DDEE6,
    heading:0x38DCE6, reading:0x38DCE6, trace:0x38DCE6, success:0x66E6AD, daylight:0x006970, lightTrace:0x006270)
}

var colorTheme: ColorTheme { ThemePreferences.shared.selection }
private var colors: MeterPalette { paletteFor(colorTheme) }
private func paletteFor(_ theme: ColorTheme) -> MeterPalette {
  switch theme {
  case .neutral: .neutral
  case .warm: .warm
  case .contrast: .contrast
  case .original: .original
  }
}
var actionInk: Color { colors.action }
var selectionInk: Color { colors.selection }
var headingInk: Color { colors.heading }
var readingInk: Color { colorTheme == .original ? actionInk : colors.reading }
var traceInk: Color { colors.trace }
var surface: Color { colors.surface }

struct MetricLabel: View {
  let title: String
  let color: Color
  init(_ title: String, _ color: Color) { self.title = title; self.color = color }
  var body: some View {
    HStack(spacing:4) {
      if colorTheme == .contrast {
        Circle().fill(color).frame(width:6,height:6).accessibilityHidden(true)
      }
      Text(title)
    }.foregroundStyle(TileInk.secondary)
  }
}

func metricInk(_ color: Color) -> Color {
  colorTheme == .contrast ? readingInk : color
}

let gold = adaptive(Midnight.rgb(0xFFC043),0.53,0.34,0)
enum Midnight {
  static func rgb(_ hex:Int) -> Color {
    Color(.sRGB,red:Double(hex >> 16)/255,green:Double(hex >> 8 & 255)/255,blue:Double(hex & 255)/255)
  }
  static var window: Color { colors.window }
  static var card: Color { colors.card }
  static var raised: Color { colors.raised }
  static var first: Color { colors.first }
  static var second: Color { colors.second }
  static var border: Color { colors.border }
  static var label: Color { colors.label }
  static var detail: Color { colors.detail }
}

let plotGridInk=adaptive(Midnight.rgb(0x415063),0.69,0.73,0.77)
let plotGridStyle=StrokeStyle(lineWidth:0.8,dash:[3,3])

// Explicitly invalidate resolved shape styles when the palette changes.
private struct ThemeKey: EnvironmentKey { static let defaultValue = ColorTheme.neutral }
extension EnvironmentValues {
  var meterTheme: ColorTheme {
    get { self[ThemeKey.self] }
    set { self[ThemeKey.self] = newValue }
  }
}
private struct SettingsScope:EnvironmentKey { static let defaultValue=false }
private extension EnvironmentValues {
    var insideSettings:Bool {
        get { self[SettingsScope.self] }
        set { self[SettingsScope.self]=newValue }
    }
}
enum TileInk: ShapeStyle {
  case primary, secondary, raised, header
  func resolve(in env:EnvironmentValues) -> some ShapeStyle {
    let palette = paletteFor(env.meterTheme)
    let dark = env.colorScheme == .dark
    let standard = dark && env.colorSchemeContrast != .increased
    if standard && env.insideSettings && env.meterTheme == .neutral {
      switch self {
      case .primary: return AnyShapeStyle(Midnight.rgb(0xE6EBF0))
      case .secondary: return AnyShapeStyle(Midnight.rgb(0xA5B2C0))
      default: break
      }
    }
    switch self {
    case .primary: return standard ? AnyShapeStyle(palette.label) : AnyShapeStyle(Color.primary)
    case .secondary:
      if standard { return AnyShapeStyle(palette.detail) }
      if env.meterTheme == .contrast || env.colorSchemeContrast == .increased { return AnyShapeStyle(Color.primary) }
      return AnyShapeStyle(HierarchicalShapeStyle.secondary)
    case .raised: return AnyShapeStyle(dark ? palette.raised : Color(nsColor:.controlBackgroundColor))
    case .header: return dark ? AnyShapeStyle(palette.raised) : AnyShapeStyle(BackgroundStyle())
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
    if tint == actionInk { return Midnight.first }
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
  static var efficiency: Color { colors.success }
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
            .background(selected == page ? selectionInk : .clear,in:Capsule())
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
      metric("Power",number(watts,3),colorTheme == .original ? Ink.output : readingInk,"W")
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
      MetricLabel(label,color).font(.headline)
        .frame(maxWidth:.infinity,alignment:.leading)
        .lineLimit(1).minimumScaleFactor(0.7)
      HStack(alignment:.firstTextBaseline,spacing:4) {
        Text(value).font(.system(size:26,weight:.bold,design:.rounded))

        Text(unit).font(.system(size:16,weight:.medium,design:.rounded))
      }.foregroundStyle(metricInk(color))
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
        .foregroundStyle(actionInk)
        .frame(width: 38, height: 24)
        .background(actionInk.opacity(0.08), in: RoundedRectangle(cornerRadius: 6))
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

struct SettingsText:View {
    let label:String
    init(_ label:String){ self.label=label }
    @Environment(\.settingsSearch) private var search
    private var marked:AttributedString {
        var result=AttributedString(label)
        for match in search.highlights(in:label) {
            if let range=Range(match,in:result) {
                result[range].backgroundColor=actionInk.opacity(0.24)
                result[range].underlineStyle = .single
            }
        }
        return result
    }
    var body:some View { Text(marked) }
}

struct SettingsSection<Content:View>:View {
    let title:String
    let icon:String
    @ViewBuilder let content:()->Content
    @AppStorage private var expanded:Bool
    @Environment(\.settingsSearch) private var search
    @State private var hovered=false
    @State private var collapsedQuery:String?
    @Environment(\.colorScheme) private var scheme
    @Environment(\.colorSchemeContrast) private var contrast
    private var titleColor:Color {
        colorTheme == .neutral && scheme == .dark && contrast == .standard ? Midnight.rgb(0xF2F4F7):headingInk
    }
    private var summary:String?
    private var options:AnyView?
    private var showing:Bool { search.active ? collapsedQuery != search.query : expanded }
    init<Options:View>(title:String,icon:String,summary:String,@ViewBuilder options:()->Options,@ViewBuilder content:@escaping ()->Content){
        self.init(title:title,icon:icon,summary:summary,content:content)
        self.options=AnyView(options())
    }
    init(title:String,icon:String,summary:String?=nil,@ViewBuilder content:@escaping ()->Content){
        self.title=title;self.icon=icon;self.content=content;self.summary=summary
        _expanded=AppStorage(wrappedValue:true,SettingsSearch.expansionKey(title))
    }
    var body:some View {
        if search.matches(title) {
            section.onChange(of:search.query){collapsedQuery=nil}
        }
    }
    private var section:some View {
        VStack(alignment:.leading,spacing:12){
            HStack(spacing:8){
            Button{
                if search.active { collapsedQuery = showing ? search.query:nil }
                else { expanded.toggle() }
            }label:{
                HStack{
                    Label {
                        SettingsText(title).font(.headline).foregroundStyle(titleColor)
                    } icon:{
                        Image(systemName:icon).font(.system(size:14)).foregroundStyle(actionInk).frame(width:18)
                    }
                    Spacer()
                    if !showing {
                        SettingsSummary(title:title,value:summary ?? "")
                            .font(.callout).foregroundStyle(TileInk.secondary).lineLimit(1)
                    }
                    if options != nil{Color.clear.frame(width:38,height:24)}
                    Image(systemName:showing ? "chevron.down":"chevron.right").font(.system(size:11,weight:.semibold)).foregroundStyle(TileInk.secondary).frame(width:16,height:16)
                }.contentShape(Rectangle())
            }.buttonStyle(.plain).accessibilityValue(showing ? "Expanded":"Collapsed")
            .background(RoundedRectangle(cornerRadius:7).fill(actionInk.opacity(hovered ? 0.08:0)).padding(-5))
            .onHover{hovered=$0}
            .overlay(alignment:.trailing){
                if let options{options.padding(.trailing,24)}
            }
            }
            if showing{
                Divider()
                VStack(alignment:.leading,spacing:12){content()}
            }
        }
        .font(.body)
        .foregroundStyle(TileInk.primary)
        .environment(\.insideSettings,true)
        .modifier(CardSurface(tint:.clear,verticalPadding:18))
    }
}

struct SettingTitle:View {
    let label:String
    let detail:String
    init(_ label:String,_ detail:String){self.label=label;self.detail=detail}
    var body:some View{
        VStack(alignment:.leading,spacing:3){
            SettingsText(label)
            SettingsText(detail).font(.callout).foregroundStyle(TileInk.secondary)
                .fixedSize(horizontal:false,vertical:true)
        }.accessibilityElement(children:.combine)
    }
}

struct SettingsActionStyle:ButtonStyle {
    @Environment(\.isEnabled) private var enabled
    func makeBody(configuration:Configuration)->some View{
        configuration.label.padding(.horizontal,12).frame(minHeight:24)
            .foregroundStyle(actionInk)
            .background(actionInk.opacity(configuration.isPressed ? 0.18:0.08),in:RoundedRectangle(cornerRadius:6))
            .opacity(enabled ? 1:0.55)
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
        .foregroundStyle(enabled ? actionInk:adaptive(Midnight.detail,0.33,0.36,0.40))
        .background(actionInk.opacity(configuration.isPressed ? 0.18:0.08),in:RoundedRectangle(cornerRadius:6))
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

private struct SearchKey: EnvironmentKey {
    static let defaultValue = SettingsSearch(query:"")
}
extension EnvironmentValues {
    var settingsSearch:SettingsSearch {
        get { self[SearchKey.self] }
        set { self[SearchKey.self] = newValue }
    }
}

struct ThemePicker:View {
    @State private var open=false
    private func swatches(_ theme:ColorTheme)->some View {
        let sample=paletteFor(theme)
        return HStack(spacing:4){
            ForEach([sample.label,sample.selection,sample.trace].indices,id:\.self){ i in
                Circle().fill([sample.label,sample.selection,sample.trace][i]).frame(width:10,height:10)
            }
        }.padding(5).background(sample.card,in:Capsule()).accessibilityHidden(true)
    }
    var body:some View {
        Button{open.toggle()} label:{
            HStack { swatches(colorTheme); Text(colorTheme.rawValue) }
        }.buttonStyle(SettingMenuStyle(width:220))
        .accessibilityLabel("Theme").accessibilityValue(colorTheme.rawValue)
        .popover(isPresented:$open){
            VStack(spacing:4){
                ForEach(ColorTheme.allCases,id:\.self){ theme in
                    Button{
                        ThemePreferences.shared.selection=theme
                        open=false
                    } label:{
                        HStack{
                            swatches(theme)
                            Text(theme.rawValue)
                            Spacer()
                            if theme==colorTheme {Image(systemName:"checkmark").foregroundStyle(actionInk)}
                        }.padding(8).contentShape(Rectangle())
                    }.buttonStyle(.plain).accessibilityAddTraits(theme==colorTheme ? .isSelected:[])
                }
            }.padding(8).frame(width:236)
        }
    }
}
