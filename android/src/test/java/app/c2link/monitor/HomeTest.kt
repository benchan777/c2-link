package app.c2link.monitor

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import java.io.File
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w412dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeTest {
    @get:Rule val ui = createAndroidComposeRule<Home>()

    private fun tap(label: String) = ui.onNodeWithText(label).performClick()
    private fun await(label: String) {
        ui.waitUntil(10000) {
            ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun capture(name: String) {
        ui.waitForIdle()
        val bitmap = ui.runOnIdle {
            val view = if (name=="usb") WindowInspector.getGlobalWindowViews().last { it.isShown }
                       else ui.activity.window.decorView
            require(view.width>0 && view.height>0)
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also {
                view.draw(Canvas(it))
            }
        }
        try {
            val dir = File("build/compose-screens").apply { mkdirs() }
            File(dir,"$name.png").outputStream().buffered().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
            }
        } finally { bitmap.recycle() }
    }

    @Test @Config(qualifiers="w360dp-h780dp-night-xxhdpi")
    fun compactDark() {
        tap("Monitor")
        tap("5m")
        ui.onNodeWithText("5m").assertIsSelected()
        capture("compact")
    }

    @Test @Config(qualifiers="w864dp-h1872dp-notnight-mdpi")
    fun tablet() {
        tap("Monitor")
        ui.onNodeWithText("Scan").assertExists()
        capture("tablet")
    }

    @Test fun largerText() {
        RuntimeEnvironment.setFontScale(1.4f)
        try {
            ui.activityRule.scenario.recreate()
            tap("Monitor")
            ui.onNodeWithText("Scan").assertExists()
            assertEquals(1.4f,ui.activity.resources.configuration.fontScale,0.01f)
            capture("larger")
        } finally { RuntimeEnvironment.setFontScale(1f) }
    }

    @Test fun monitorSettingsAndResetConfirmation() {
        tap("Monitor")
        ui.onNodeWithText("Alientek C2 Pro").assertExists()
        ui.onNodeWithText("Scan").assertExists()
        capture("monitor")
        tap("5m")
        ui.onNodeWithText("5m").assertIsSelected()
        ui.onNodeWithContentDescription("Reset session").performClick()
        ui.onNodeWithText("Close the current CSV", substring = true).assertExists()
        tap("Cancel")
        ui.onNodeWithContentDescription("Settings").performClick()
        capture("drawer")
        tap("Appearance")
        tap("Wallpaper colors")
        tap("Dark")
        ui.runOnIdle {
            assertFalse(ui.activity.prefs.getBoolean("wallpaper",true))
            assertEquals(2,ui.activity.prefs.getInt("theme",0))
        }
        tap("Light")
        ui.runOnIdle { assertEquals(1,ui.activity.prefs.getInt("theme",0)) }
        tap("Recording activity")
        await("Automatic recording")
        ui.onNodeWithText("Automatic recording").assertIsOff()
    }

    @Test fun syncSetupIsOptIn(){
        ui.onNodeWithContentDescription("Settings").performClick()
        tap("Recording sync")
        await("Synology File Station")
        ui.onNodeWithText("Test and save account").assertExists()
        assertNull(Synology.target)
        assertFalse(Synology.automatic)
    }

    @Test fun mergePreviewAndUndoKeepOriginals(){
        val dir=Exports.folder(ui.activity)
        val csv=Engine.HEADER+"5,1,5,5,0,0,0\n5,1,5,5,0.001389,0.000278,1000\n"
        val sources=listOf("010000","020000").map{File(dir,"C2-Session-20261216-$it-000.csv").apply{writeText(csv)}}
        tap("Recordings")
        await("2 recordings")
        tap("Select")
        tap("Select all")
        capture("multiple")
        ui.onNodeWithContentDescription("Selection actions").performClick()
        tap("Compare")
        tap("Done")
        ui.onNodeWithContentDescription("Delete").performClick()
        tap("Delete selected")
        tap("Undo")
        tap("Merge")
        tap("Preview")
        await("Save merge")
        tap("Save merge")
        await("3 recordings")
        sources.forEach{assertEquals(csv,it.readText())}
    }

    @Test @Config(qualifiers="w412dp-h915dp-night-xhdpi")
    fun directPreviewAndTraceIsolation(){
        val file=File(Exports.folder(ui.activity),"C2-Recording-20261216-233326-029.csv")
        file.writeText(Engine.HEADER+"5,1,5,5,0,0,0\n5,1,5,5,0.001389,0.000278,1000\n")
        tap("Recordings")
        await("1 recording")
        ui.onNodeWithContentDescription("Inspect graph").performClick()
        await("Ref")
        ui.onNodeWithText("Voltage").performTouchInput{longClick()}
        ui.onNodeWithText("Current").assertIsNotSelected()
        ui.onNodeWithText("Voltage").performTouchInput{longClick()}
        ui.onNodeWithText("Current").assertIsSelected()
        tap("Smooth")
        ui.runOnIdle {assertTrue(ui.activity.prefs.getBoolean("graphSmooth",false))}
        listOf("Start","End","Width").forEach{ui.onNodeWithText(it).assertIsDisplayed()}
        ui.onAllNodesWithText("00:00:01.000").onFirst().assertIsDisplayed()
        capture("viewer-dark")
        ui.onNodeWithContentDescription("Back").performClick()
        await("1 recording")
    }

    @Test fun backgroundOptOutPersistsIndependently() {
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Background recording").assertIsOn().performClick()
        ui.runOnIdle {
            assertFalse(ui.activity.prefs.getBoolean("background",true))
            assertTrue(ui.activity.disconnectOnLeave())
            ui.activity.openCsv()
            assertFalse(ui.activity.disconnectOnLeave())
            assertFalse(ui.activity.prefs.getBoolean("ActivityEnabled",false))
        }
        ui.activityRule.scenario.recreate()
        if(ui.onAllNodesWithText("Background recording").fetchSemanticsNodes().isEmpty())
            ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Background recording").assertIsOff()
    }

    @Test fun historySelectionRenameAndViewer() {
        val file = File(Exports.folder(ui.activity),"C2-Recording-20261216-230326-029.csv")
        file.writeText(Engine.HEADER + "5,1,5,5,0,0,0\n5,1,5,5,0.001389,0.000278,1000\n5,1,5,5,0.002778,0.000556,2000\n")
        tap("Recordings")
        val row = hasText("Recording") and hasClickAction()
        ui.waitUntil(10000) { ui.onAllNodes(row).fetchSemanticsNodes().size == 1 }
        tap("Select")
        tap("Select all")
        ui.onNode(hasText("1 of 1 selected") or hasContentDescription("1 of 1 selected")).assertIsDisplayed()
        ui.onNodeWithContentDescription("Rename").assertIsDisplayed()
        capture("selected")
        ui.onNodeWithContentDescription("Clear selection").performClick()
        ui.onNode(row).performTouchInput { click(androidx.compose.ui.geometry.Offset(width * .15f, centerY)) }
        ui.onNodeWithText("Export CSV").assertExists()
        await("All")
        ui.onNodeWithText("1m").assertDoesNotExist()
        capture("expanded")
        tap("Rename")
        ui.onNode(hasSetTextAction()).performTextReplacement("Desk charger")
        ui.onNodeWithText("Save").performClick()
        await("Desk charger")
        tap("Open graph")
        await("Ref")
        tap("›")
        tap("Ref")
        ui.onNodeWithText("Clear").assertExists()
        ui.onNodeWithText("0.001389 Wh · 50.00%").assertExists()
        capture("viewer")
        ui.onNodeWithContentDescription("Viewer options").performClick()
        tap("Chart")
        tap("Raw")
        ui.onNodeWithText("Smooth").assertExists()
        tap("Apply")
        RuntimeEnvironment.setQualifiers("+land")
        ui.activityRule.scenario.recreate()
        await("Clear")
        ui.onNodeWithContentDescription("Viewer options").performClick()
        tap("Expand")
        ui.onNodeWithContentDescription("Viewer options").performClick()
        tap("Restore")
        capture("landscape")
        RuntimeEnvironment.setQualifiers("+port")
        ui.activityRule.scenario.recreate()
        await("Clear")
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithContentDescription("USB recordings & diagnostics").performClick()
        await("Check slots")
        capture("usb")
        ui.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        tap("Monitor")
        ui.onNodeWithText("Scan").assertExists()
    }
}
