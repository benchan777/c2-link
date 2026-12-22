package app.c2link.monitor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
val LocalDark = staticCompositionLocalOf { false }
enum class MeterPalette(
    val title:String, val hint:String, val window:Color, val card:Color, val raised:Color,
    val text:Color, val detail:Color, val action:Color, val trace:Color, val daylight:Color,
    val lightTrace:Color, val daySurface:Color
) {
    Neutral("Neutral White","White text · Gold controls",Color(0xff0d131a),Color(0xff171f28),Color(0xff1d2732),
        Color.White,Color(0xffd5d7db),Color(0xffffda91),Color(0xff38dce6),Color(0xff784a00),Color(0xff006270),Color(0xfff4f6fa)),
    Warm("Warm Ivory","Cream text · Amber accents",Color(0xff161412),Color(0xff211f1c),Color(0xff2d2a25),
        Color(0xfffffbf0),Color(0xffe3dbce),Color(0xffffd58c),Color(0xffffda91),Color(0xff803c00),Color(0xff894b00),Color(0xfffff7ea)),
    Contrast("High Contrast","Monochrome values · Lilac controls",Color(0xff101012),Color(0xff1c1c20),Color(0xff28282e),
        Color.White,Color(0xffe1e1e6),Color(0xffd4c3ff),Color(0xfff8f8fa),Color(0xff51318c),Color(0xff101012),Color.White),
    Original("Original","Classic turquoise",Color(0xff0d131a),Color(0xff171f28),Color(0xff1d2732),
        Color(0xffe6ebf0),Color(0xffb7c6d6),Color(0xff38dce6),Color(0xff38dce6),Color(0xff006969),Color(0xff006270),Color(0xfff1f9fa));

    companion object {
        fun saved(key:String?)=entries.firstOrNull { it.name==key } ?: Neutral
    }

    fun scheme(dark:Boolean, dynamic:ColorScheme?=null):ColorScheme {
        val base=if(dark) darkColorScheme() else lightColorScheme()
        val bg=if(dark) window else daySurface
        val fg=if(dark) text else Color(0xff171619)
        val muted=if(dark) detail else Color(0xff444247)
        val button=dynamic?.primary ?: if(dark) action else daylight
        val buttonText=dynamic?.onPrimary ?: if(dark) Color(0xff141316) else Color.White
        val low=if(dark) card else if(this==Contrast) Color(0xfff5f5f7) else Color.White
        val high=if(dark) raised else lerp(bg,fg,.055f)
        val selected=lerp(low,button,if(dark).21f else .14f)
        return base.copy(
            background=bg,onBackground=fg,surface=bg,onSurface=fg,surfaceTint=button,
            surfaceContainerLowest=bg,surfaceContainerLow=low,surfaceContainer=low,
            surfaceContainerHigh=high,surfaceContainerHighest=lerp(high,fg,.05f),
            surfaceVariant=high,onSurfaceVariant=muted,outline=lerp(bg,fg,.55f),
            outlineVariant=lerp(bg,fg,if(this==Contrast).36f else .2f),
            primary=button,onPrimary=buttonText,secondary=button,onSecondary=buttonText,
            primaryContainer=selected,onPrimaryContainer=fg,secondaryContainer=selected,onSecondaryContainer=fg
        )
    }
}

internal val LocalPalette=staticCompositionLocalOf { MeterPalette.Neutral }

@Composable
fun MeterTheme(dark:Boolean=isSystemInDarkTheme(),wallpaper:Boolean=false,
               palette:MeterPalette=MeterPalette.Neutral,content:@Composable ()->Unit) {
    val context=LocalContext.current
    val colors=remember(palette,wallpaper,dark,LocalConfiguration.current) {
        val dynamic=if(!wallpaper) null else if(dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        palette.scheme(dark,dynamic)
    }
    CompositionLocalProvider(LocalDark provides dark,LocalPalette provides palette) {
        MaterialTheme(colorScheme=colors, content=content)
    }
}

@Composable internal fun ThemeChoices(selected:MeterPalette,choose:(MeterPalette)->Unit) {
    Text("Theme",style=MaterialTheme.typography.titleSmall,modifier=Modifier.padding(vertical=10.dp))
    Column(full.selectableGroup(),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        for(item in MeterPalette.entries) {
            val checked=item==selected
            val c=MaterialTheme.colorScheme
            val shape=RoundedCornerShape(16.dp)
            Row(full.clip(shape).background(if(checked)c.secondaryContainer else Color.Transparent)
                .border(1.dp,if(checked)c.primary else Color.Transparent,shape)
                .selectable(checked,role=Role.RadioButton){choose(item)}.padding(10.dp),
                horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.width(48.dp).background(item.card,RoundedCornerShape(10.dp))
                    .border(1.dp,item.detail.copy(alpha=.35f),RoundedCornerShape(10.dp)).padding(8.dp),
                    verticalArrangement=Arrangement.spacedBy(5.dp)) {
                    for((color,width) in listOf(item.text to .72f,item.action to .5f,item.trace to 1f))
                        Box(Modifier.fillMaxWidth(width).height(4.dp).background(color,CircleShape))
                }
                Column(Modifier.weight(1f)){
                    Text(item.title,style=MaterialTheme.typography.titleSmall)
                    Small(item.hint)
                }
                RadioButton(checked,null)
            }
        }
    }
}

@Composable internal fun headingInk() = when(LocalPalette.current) {
    MeterPalette.Warm, MeterPalette.Original -> if(LocalDark.current) LocalPalette.current.action else LocalPalette.current.daylight
    else -> MaterialTheme.colorScheme.onSurface
}

@Composable internal fun metricInk(color:Color):Color {
    val palette=LocalPalette.current
    return when {
        palette==MeterPalette.Contrast -> MaterialTheme.colorScheme.onSurface
        color!=outputInk() || palette==MeterPalette.Original -> color
        palette==MeterPalette.Warm && LocalDark.current -> Color(0xfffff6dc)
        else -> MaterialTheme.colorScheme.onSurface
    }
}

@Composable internal fun MetricLabel(label:String,color:Color) {
    if(LocalPalette.current==MeterPalette.Contrast && color!=MaterialTheme.colorScheme.onSurface)
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
            Box(Modifier.size(7.dp).background(color,CircleShape))
            Small(label)
        }
    else Small(label)
}

val full = Modifier.fillMaxWidth()

@Composable
fun Small(s: String, modifier: Modifier = Modifier) =
    Text(
        s,
        modifier,
        style = MaterialTheme.typography.bodySmall.copy(fontSize=13.sp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

@Composable
fun Title(s: String, modifier: Modifier = Modifier) =
    Text(
        s,
        modifier,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
    )

@Composable
fun Panel(
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    compact: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(color = color, shape = RoundedCornerShape(24.dp), modifier = full) {
        Column(
            Modifier.padding(horizontal=16.dp,vertical=if(compact)8.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(if(compact)2.dp else 10.dp),
            content = content,
        )
    }
}

@Composable
fun Line(content: @Composable RowScope.() -> Unit) =
    Row(
        full,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )

@Composable
fun outputInk() = if (LocalDark.current) LocalPalette.current.trace else LocalPalette.current.lightTrace

@Composable
fun energyInk() = if (LocalDark.current) Color(0xffD5B4FF) else Color(0xff6735A2)

@Composable fun inputInk() = if (LocalDark.current) Color(0xff81AFFF) else Color(0xff244EB0)

@Composable
fun voltageInk() = if (LocalDark.current) Color(0xff76ED91) else Color(0xff00653B)

@Composable
fun currentInk() = if (LocalDark.current) Color(0xffFF974A) else Color(0xff854900)

// Size numeric slots from scaled text units. Changing the sample never changes the slot.
@Composable
fun Reading(
    value: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodySmall,
    color: Color = LocalContentColor.current,
    align: TextAlign = TextAlign.End,
) {
    BasicText(
        value,
        modifier,
        style = style.copy(color = color, fontFeatureSettings = "tnum", textAlign = align),
        maxLines = 1,
        softWrap = false,
        autoSize =
            TextAutoSize.StepBased(
                minFontSize = (style.fontSize.value * 0.72f).sp,
                maxFontSize = style.fontSize,
                stepSize = 0.5.sp,
            ),
    )
}

@Composable fun scaled(n: Int) = with(LocalDensity.current) { n.sp.toDp() }

@Composable
fun MeterSummary(watts: String, energy: String, volts: String, amps: String) {
    Panel {
        Line {
            Reading(watts, Modifier.weight(1f), MaterialTheme.typography.headlineSmall, outputInk(), TextAlign.Start)
            Reading(volts, Modifier.width(scaled(88)), MaterialTheme.typography.titleMedium, voltageInk())
        }
        Line {
            Reading(energy, Modifier.weight(1f), MaterialTheme.typography.titleMedium, energyInk(), TextAlign.Start)
            Reading(amps, Modifier.width(scaled(88)), MaterialTheme.typography.titleMedium, currentInk())
        }
    }
}

@Composable internal fun chargeInk()=if(LocalDark.current)Color(0xffffa5cd) else Color(0xff9c245e)
