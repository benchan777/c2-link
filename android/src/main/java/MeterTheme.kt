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
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
val LocalDark = staticCompositionLocalOf { false }
@Composable
fun MeterTheme(dark: Boolean = isSystemInDarkTheme(), wallpaper: Boolean = true, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colors =
        remember(wallpaper, dark, LocalConfiguration.current) {
            if (wallpaper) {
                if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            } else if (dark)
                darkColorScheme(
                    primary = Color(0xff38dce6),
                    background = Color(0xff0d1219),
                    surface = Color(0xff0d1219),
                    surfaceContainer = Color(0xff181f28),
                    surfaceContainerHigh = Color(0xff202b36),
                    surfaceContainerHighest = Color(0xff283746),
                    primaryContainer = Color(0xff004f50),
                    onPrimary = Color(0xff003737),
                    onPrimaryContainer = Color(0xffa2fffa),
                )
            else
                lightColorScheme(
                    primary = Color(0xff006a69),
                    primaryContainer = Color(0xff9af2ee),
                    onPrimaryContainer = Color(0xff002021),
                )
        }
    CompositionLocalProvider(LocalDark provides dark) { MaterialTheme(colorScheme = colors, content = content) }
}
@Composable
fun ink(i: Int) =
    if (LocalDark.current) Color(if (i == 0) 0xff38dce6 else 0xffffc043)
    else Color(if (i == 0) 0xff006965 else 0xff835000)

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
fun outputInk() = if (LocalDark.current) Color(0xff38DCE6) else Color(0xff006270)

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
