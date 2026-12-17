package app.c2link.monitor

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import java.io.File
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

    @Test fun monitorSettingsAndResetConfirmation() {
        tap("Monitor")
        ui.onNodeWithText("Alientek C2 Pro").assertExists()
        tap("5m")
        ui.onNodeWithText("5m").assertIsSelected()
        ui.onNodeWithContentDescription("Reset session").performClick()
        ui.onNodeWithText("Close the current CSV", substring = true).assertExists()
        tap("Cancel")
        ui.onNodeWithContentDescription("Settings").performClick()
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

    @Test fun historySelectionRenameAndViewer() {
        val file = File(Exports.folder(ui.activity),"C2-Recording-20261216-230326-029.csv")
        file.writeText(Engine.HEADER + "5,1,5,5,0,0,0\n5,1,5,5,0.001389,0.000278,1000\n5,1,5,5,0.002778,0.000556,2000\n")
        tap("Recordings")
        val row = hasText("Recording") and hasClickAction()
        ui.waitUntil(10000) { ui.onAllNodes(row).fetchSemanticsNodes().size == 1 }
        tap("Select")
        tap("Select all")
        ui.onNodeWithText("1 selected").assertExists()
        ui.onNodeWithContentDescription("Clear selection").performClick()
        ui.onNode(row).performClick()
        ui.onNodeWithText("Export CSV").assertExists()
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
        tap("Chart")
        tap("Raw")
        ui.onNodeWithText("Smooth").assertExists()
        tap("Apply")
        tap("Back")
        ui.onNodeWithContentDescription("USB recordings & diagnostics").performClick()
        await("Check slots")
    }
}
