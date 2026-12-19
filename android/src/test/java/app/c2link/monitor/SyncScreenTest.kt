package app.c2link.monitor

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk=[37], qualifiers="w412dp-h915dp-night-xhdpi")
class SyncScreenTest {
    @get:Rule val ui=createAndroidComposeRule<Home>()
    @After fun clearAccount(){ui.runOnIdle{Synology.off()}}
    private fun configure(){
        ui.runOnIdle {
            val saved=ui.activity.getSharedPreferences("fixture",0)
            saved.edit().putString("target","""["192.0.2.1","5001","tester","/home/demo",""]""").commit()
            Synology.restoreAccount(saved)
            Synology.status="Up to date · 2 uploaded · 8 downloaded"
            Synology.last=System.currentTimeMillis()
        }
    }

    @Test @Config(qualifiers="w320dp-h720dp-night-xhdpi")
    fun compactFilters(){
        configure()
        ui.onNodeWithText("Recordings").performClick()
        ui.onNodeWithContentDescription("Search and filters").performClick()
        ui.onNodeWithText("Any sync status").performClick()
        ui.onNodeWithText("Synced").assertIsDisplayed()
        ui.onNodeWithText("Unverified").performClick()
        ui.onNodeWithText("Unverified").assertIsDisplayed()
        ui.onNodeWithContentDescription("Clear filters").assertIsDisplayed().performClick()
        ui.onNodeWithText("Any sync status").assertIsDisplayed()
        ui.onNodeWithContentDescription("Clear filters").assertDoesNotExist()
    }

    @Test fun configuredAccount(){
        configure()
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Recording sync").performClick()
        ui.onNodeWithText("Manage Synology").performClick()
        ui.waitUntil(10000){ui.onAllNodesWithText("Hide connection details").fetchSemanticsNodes().isNotEmpty()}
        listOf("Up to date","2 uploaded · 8 downloaded","Last synced · Just now").forEach{
            ui.onNodeWithText(it).assertIsDisplayed()
        }
        ui.onNodeWithText("tester").assertDoesNotExist()
        ui.onNodeWithText("Hide connection details").performClick()
        ui.onNodeWithText("tester").assertIsDisplayed()
        ui.onNodeWithContentDescription("Sync options").performClick()
        ui.onNodeWithText("Sign in again").performClick()
        ui.onNodeWithText("Update credentials").assertIsNotEnabled()
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithText("Update credentials").assertDoesNotExist()
    }
}
