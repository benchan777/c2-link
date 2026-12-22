package app.c2link.monitor

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.*
import org.junit.Test

class PaletteTest {
    @Test fun storedChoices() {
        assertEquals(MeterPalette.Neutral,MeterPalette.saved(null))
        assertEquals(MeterPalette.Neutral,MeterPalette.saved("unknown"))
        for(palette in MeterPalette.entries) assertEquals(palette,MeterPalette.saved(palette.name))
    }

    @Test fun legibleInBothModes() {
        fun checkContrast(fg:Color,bg:Color){
            val a=fg.luminance()+.05f
            val b=bg.luminance()+.05f
            assertTrue("$fg on $bg",maxOf(a,b)/minOf(a,b)>=4.5f)
        }
        for(palette in MeterPalette.entries) for(dark in listOf(true,false)){
            val scheme=palette.scheme(dark)
            checkContrast(scheme.onPrimary,scheme.primary)
            checkContrast(scheme.onPrimaryContainer,scheme.primaryContainer)
            for(bg in listOf(scheme.surface,scheme.surfaceContainer,scheme.surfaceContainerHigh)){
                checkContrast(scheme.onSurface,bg)
                checkContrast(scheme.onSurfaceVariant,bg)
                checkContrast(scheme.primary,bg)
                checkContrast(if(dark)palette.trace else palette.lightTrace,bg)
            }
        }
    }
}
