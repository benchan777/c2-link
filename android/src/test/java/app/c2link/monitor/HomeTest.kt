package app.c2link.monitor

import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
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
    private fun scrollTap(label:String)=ui.onNodeWithText(label).performScrollTo().performClick()
    private fun await(label: String) {
        ui.waitUntil(10000) {
            ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun capture(name: String) {
        ui.waitForIdle()
        val bitmap = ui.runOnIdle {
            val view = if (name=="usb" || name=="compare244") WindowInspector.getGlobalWindowViews().last { it.isShown }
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
        ui.activityRule.scenario.recreate()
        ui.onNodeWithText("5m").assertIsSelected()
        assertEquals(5,ui.activity.prefs.getInt("previewRange",0))
        tap("Recordings")
        ui.onNodeWithText("Search").assertDoesNotExist()
        ui.onNodeWithContentDescription("Search and filters").performClick()
        ui.onNodeWithText("Search").assertIsDisplayed()
        ui.onNodeWithText("Newest").assertIsDisplayed()
        ui.onNodeWithContentDescription("USB recordings & diagnostics").assertIsDisplayed()
        capture("libraryCompact")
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
            ui.onNodeWithContentDescription("Start manual recording").assertDoesNotExist()
            ui.onNodeWithContentDescription("Graph options").performScrollTo().assertIsDisplayed()
            capture("large-controls")
        } finally { RuntimeEnvironment.setFontScale(1f) }
    }

    @Test @Config(qualifiers="w412dp-h915dp-night-xhdpi")
    fun monitorComparison(){
        val meter=ui.runOnIdle{
            val h=ui.activity
            val m=h.s?:org.robolectric.Robolectric.buildService(Monitor::class.java).create().get()
            h.s=m
            m.running=true;m.phase=6;m.rssi=-57;m.last=Monitor.now()
            for(i in 0..60)m.e.accept(Engine.Sample(9.0,2.5-maxOf(0,i-32)*0.05+0.02*kotlin.math.sin(i.toDouble())),m.last-60000L+i*1000L)
            arrayOf("PD3.0","105W","SRC:6","POS:3","FIX:12V","3A").copyInto(m.e.latest.pd)
            h.refresh()
            m
        }
        try{
            tap("Monitor")
            capture("live")
            ui.onNodeWithContentDescription("Inspect power graph").performTouchInput{click(center)}
            await("Return to live")
            tap("Return to live")
            ui.onNodeWithContentDescription("USB Power Delivery").performClick()
            await("Advanced diagnostics")
            ui.onNodeWithText("Source").assertDoesNotExist()
            ui.onNodeWithContentDescription("About PD power").performClick()
            tap("Got it")
            scrollTap("Advanced diagnostics")
            await("Source")
            await("Profile")
            capture("meter")
            scrollTap("Sampling")
            scrollTap("Advanced electrical statistics")
            ui.onNodeWithText("Charge").performScrollTo()
            ui.onNodeWithText("Session summary").performTouchInput{swipeUp(startY=centerY,endY=centerY-1200f)}
            capture("summary")
            await("No gaps recorded")
            await("Excluded time")
            await("Estimated energy")
            ui.onNodeWithContentDescription("Settings").performClick()
            capture("preferences")
        }finally{ui.runOnIdle{meter.running=false}}
    }

    @Test @Config(qualifiers="w412dp-h915dp-night-xhdpi")
    fun libraryComparison(){
        val h=ui.activity
        val data=javaClass.getResourceAsStream("/parity.csv.txt")!!.use{it.readBytes()}
        for(i in 0..8){
            val f=File(Exports.folder(h),"C2-Recording-20261216-1${i}0326-029.csv")
            f.writeBytes(data)
            h.prefs.edit().putString("label:"+f.name,listOf("Desk charger","Tablet","USB-C dock")[i%3]+" "+i).apply()
        }
        tap("Recordings")
        await("9 recordings")
        capture("history")
        ui.onAllNodes(hasText("Desk charger",substring=true) and hasClickAction()).onFirst().performClick()
        await("Session totals")
        capture("inline")
        ui.onNodeWithContentDescription("Inspect power graph",useUnmergedTree=true).performScrollTo().performTouchInput{click(center)}
        await("Fit all")
        ui.onNodeWithText("Elapsed · ",substring=true,useUnmergedTree=true).assertExists()
        capture("inspection")
        tap("Fit all")
        ui.onNodeWithText("Elapsed · ",substring=true,useUnmergedTree=true).assertDoesNotExist()
    }

    @Test fun monitorSettingsAndResetConfirmation() {
        tap("Monitor")
        ui.onNodeWithText("Alientek C2 Pro").assertExists()
        ui.onNodeWithText("Scan").assertExists()
        ui.onNodeWithText("Session energy").assertExists()
        ui.onNodeWithText("Accumulated charge").assertDoesNotExist()
        ui.onNodeWithText("Charge").assertDoesNotExist()
        scrollTap("Sampling")
        ui.onNodeWithText("Samples").assertExists()
        scrollTap("Advanced electrical statistics")
        ui.onNodeWithText("Charge").assertExists()
        scrollTap("Advanced electrical statistics")
        scrollTap("Sampling")
        ui.onAllNodesWithText("Power").onFirst().performScrollTo()
        capture("monitor")
        ui.onNodeWithContentDescription("Start manual recording").assertDoesNotExist()
        ui.onNodeWithContentDescription("Graph options").performClick()
        ui.onNodeWithText("Export session").assertDoesNotExist()
        tap("Time range")
        tap("15s")
        ui.onNodeWithText("15s").assertIsDisplayed()
        ui.runOnIdle{assertEquals(-15,ui.activity.prefs.getInt("previewRange",0))}
        ui.onNodeWithContentDescription("Expand graph").performClick()
        ui.onNodeWithContentDescription("Compact graph").performClick()
        tap("5m")
        ui.onNodeWithText("5m").assertIsSelected()
        ui.onNodeWithContentDescription("Save and reset session").assertIsNotEnabled()
        ui.onNodeWithContentDescription("Settings").performClick()
        capture("drawer")
        scrollTap("Appearance")
        ui.onNodeWithText("Neutral White").assertIsSelected()
        for(theme in MeterPalette.entries){
            scrollTap(theme.title)
            ui.onNodeWithText(theme.title).assertIsSelected()
            ui.runOnIdle { assertEquals(theme.name,ui.activity.prefs.getString("meterPalette",null)) }
        }
        scrollTap("Neutral White")
        ui.onNodeWithText("Wallpaper colors").assertIsOff()
        scrollTap("Wallpaper colors")
        ui.onNodeWithText("Wallpaper colors").assertIsOn()
        scrollTap("Wallpaper colors")
        scrollTap("Dark")
        capture("appearance246")
        ui.runOnIdle {
            assertFalse(ui.activity.prefs.getBoolean("wallpaper",true))
            assertEquals(2,ui.activity.prefs.getInt("theme",0))
        }
        scrollTap("Light")
        ui.runOnIdle { assertEquals(1,ui.activity.prefs.getInt("theme",0)) }
        scrollTap("Recording activity")
        await("Automatic idle detection")
        ui.onNodeWithText("Automatic idle detection").assertIsOn()
    }

    @Test @Config(qualifiers="w412dp-h915dp-night-xhdpi")
    fun preferencesApplyInsideDrawer(){
        ui.onNodeWithContentDescription("Settings").performClick()
        scrollTap("Recording activity")
        ui.onNodeWithText("Save settings").assertDoesNotExist()
        scrollTap("Automatic idle detection")
        scrollTap("Automatic idle detection")
        scrollTap("Short sessions · 2 s start · 15 s idle")
        ui.runOnIdle{
            assertEquals(2,ui.activity.prefs.getInt("Confirm",0))
            assertEquals(15,ui.activity.prefs.getInt("Timeout",0))
        }
        scrollTap("Undo")
        scrollTap("3 s")
        tap("2 s")
        scrollTap("120 s")
        tap("15 s")
        ui.runOnIdle{
            val prefs=ui.activity.prefs
            assertTrue(prefs.getBoolean("ActivityEnabled",false))
            assertEquals(2,prefs.getInt("Confirm",0))
            assertEquals(15,prefs.getInt("Timeout",0))
            assertEquals("",ui.activity.routes.title)
        }
        ui.onNodeWithText("0.1 W · 15 s idle").assertExists()
        ui.onNodeWithText("Recording activity").performScrollTo()
        capture("activity")
        scrollTap("Connection")
        ui.onNodeWithText("Automatic idle detection").assertIsOn()
        scrollTap("Recording activity")
        scrollTap("Keep screen on")
        scrollTap("Notify on unexpected disconnect")
        ui.runOnIdle{
            assertEquals("",ui.activity.routes.title)
            assertFalse(ui.activity.prefs.getBoolean("awake",true))
            assertTrue(ui.activity.prefs.getBoolean("disconnectAlert",false))
        }
        ui.onNodeWithText("Connection").performScrollTo()
        capture("connection")
        scrollTap("Restore defaults")
        ui.onNodeWithText("Keep screen on").assertIsOn()
        scrollTap("Undo")
        ui.onNodeWithText("Keep screen on").assertIsOff()
        scrollTap("Connection")
        scrollTap("Recording activity")
        ui.onNodeWithText("Keep screen on").assertDoesNotExist()
        ui.onNodeWithText("Automatic idle detection").assertIsOn()
        ui.onNodeWithText("2 s").assertExists()
        ui.onNodeWithText("15 s").assertExists()
        scrollTap("Restore defaults")
        ui.onNodeWithText("Automatic idle detection").assertIsOn()
        ui.onNodeWithText("120 s").assertExists()
        scrollTap("Undo")
        ui.onNodeWithText("15 s").assertExists()
        ui.onNodeWithContentDescription("Close settings").performClick()
        ui.activityRule.scenario.recreate()
        ui.onNodeWithContentDescription("Settings").performClick()
        if(ui.onAllNodesWithText("Automatic idle detection").fetchSemanticsNodes().isEmpty())scrollTap("Recording activity")
        ui.onNodeWithText("2 s").assertExists()
        ui.onNodeWithText("15 s").assertExists()
    }

    @Test fun settingsSearchAndAlerts(){
        val prefs=ui.activity.prefs
        prefs.edit().putFloat("w",17.5f).apply()
        ui.onNodeWithContentDescription("Settings").performClick()
        scrollTap("Connection")
        ui.onNode(hasSetTextAction() and hasText("Search settings")).performTextInput("NAS")
        ui.onNodeWithText("Set up Synology").assertExists()
        ui.onNodeWithText("Keep screen on").assertDoesNotExist()
        ui.onNodeWithContentDescription("Clear settings search").performClick()
        ui.onNodeWithText("Keep screen on").assertExists()
        scrollTap("Alerts")
        val power=ui.onNodeWithContentDescription("Enable High power (W)")
        power.performScrollTo().assertIsOn().performClick()
        ui.runOnIdle{
            assertEquals(0f,prefs.getFloat("w",-1f))
            assertEquals(17.5f,prefs.getFloat("savedLimit.w",-1f))
        }
        power.performClick()
        ui.runOnIdle{assertEquals(17.5f,prefs.getFloat("w",-1f))}
        ui.onNodeWithContentDescription("Settings actions").performClick()
        tap("Collapse all")
        ui.onNodeWithText("Keep screen on").assertDoesNotExist()
        ui.onNodeWithContentDescription("Settings actions").performClick()
        tap("Expand all")
        ui.onNodeWithText("Keep screen on").assertExists()
        ui.onNodeWithText("Automatic idle detection").assertExists()
    }

    @Test fun libraryCheckAndRepair(){
        val f=File(Exports.folder(ui.activity),"empty.csv")
        f.writeText(Engine.HEADER)
        tap("Recordings")
        await("No readable samples")
        assertFalse(f.canQueueRecording())
        ui.onNodeWithContentDescription("Search and filters").performClick()
        tap("Check library")
        await("Checked 1 · 1 unavailable · 0 active or protected skipped")
        capture("libraryCheck")
        tap("Review")
        await("No readable samples")
        assertEquals(Engine.HEADER,f.readText())
        f.appendText("5,1,5,5,0,0,0\n")
        tap("Check library")
        await("Checked 1 · 0 unavailable · 0 active or protected skipped")
        ui.onNodeWithContentDescription("Clear filters").performClick()
        await("1 recording")
        ui.onNodeWithText("No readable samples").assertDoesNotExist()
        assertTrue(f.canQueueRecording())
    }

    @Test fun previewAndAddCsv(){
        val h=ui.activity
        val source=File(h.cacheDir,"external.csv")
        val original=Engine.HEADER+"5,1,5,5,0,0,0\n5,1,5,5,0.001389,0.000278,1000\n"
        source.writeText(original)
        val dir=Exports.folder(h)
        fun imports()=dir.listFiles().orEmpty().filter{it.name.startsWith("C2-Import-") && it.extension=="csv"}
        fun pick(mode:Int)=ui.runOnIdle{
            h.onActivityResult(mode,android.app.Activity.RESULT_OK,android.content.Intent().setData(android.net.Uri.fromFile(source)))
        }
        pick(Home.CSV_PREVIEW)
        await("Preview")
        tap("V/A/W/Wh")
        val plot=ui.onNodeWithContentDescription("Measurement plot")
        val bounds=plot.fetchSemanticsNode().boundsInRoot
        assertTrue(imports().isEmpty())
        val snapshot=File(h.cacheDir,h.routes.graphPath)
        source.writeText("changed")
        ui.onNodeWithContentDescription("Add to Recordings").performClick()
        await("Saved")
        ui.onNodeWithContentDescription("Added to Recordings").assertExists()
        assertEquals(bounds,plot.fetchSemanticsNode().boundsInRoot)
        ui.onNodeWithText("Voltage").assertIsSelected()
        assertEquals("Already in Recordings",Home.commitCSV(h,snapshot).confirmation())
        assertEquals(original,imports().single().readText())
        ui.onNodeWithContentDescription("Back").performClick()
        ui.waitUntil(10000){!snapshot.exists()}
        source.writeText(original)
        pick(Home.CSV_OPEN)
        ui.waitUntil(10000){ui.runOnIdle{h.routes.graphPath.isNotEmpty() || h.routes.message.isNotEmpty()}}
        assertEquals(h.routes.message,imports().single().name,h.routes.graphPath)
        ui.onNodeWithContentDescription("Add to Recordings").assertDoesNotExist()
        assertEquals(1,imports().size)
    }

    @Test fun importCsvWithoutOpening(){
        val h=ui.activity
        val source=File(h.cacheDir,"external.csv")
        source.writeText(Engine.HEADER+"5,1,5,5,0,0,0\n5,1,5,5,0.001389,0.000278,1000\n")
        ui.runOnIdle{h.onActivityResult(Home.CSV_IMPORT,android.app.Activity.RESULT_OK,android.content.Intent().setData(android.net.Uri.fromFile(source)))}
        await("1 recording")
        assertEquals("",h.routes.graphPath)
        assertTrue(source.exists())
    }

    @Test fun verifiedUsbCopies(){
        val h=ui.activity
        val dir=Exports.folder(h)
        val a=File(dir,"C2-Recording-first.csv")
        val b=File(dir,"C2-Recording-other.csv")
        val tmp=File(dir,"candidate.tmp")
        val csv=Engine.HEADER+"5,1,5,5,0,0,0\r\n"
        a.writeText(csv)
        tmp.writeText(csv.replace("\r\n","\n").replace("5,1,","5.0,1,"))
        val id=CsvWire.validate(a.readBytes(),true)!!
        h.prefs.edit().putString("sync:"+a.name,id).putBoolean("usb:sync:"+a.name,true).apply()
        assertEquals(a,ImportLibrary.find(tmp,h.prefs,id,"stale.csv"))
        assertEquals(a,ImportLibrary.find(tmp,h.prefs,null,null))
        tmp.writeText(csv.replace(",5,5,",",8,5,"))
        assertTrue(runCatching{ImportLibrary.find(tmp,h.prefs,id,null)}.isFailure)
        b.writeText(csv)
        h.prefs.edit().putString("sync:"+b.name,id).putString("note:"+b.name,"Keep")
            .putBoolean("star:"+b.name,true).apply()
        kotlinx.coroutines.runBlocking{
            val batch=listOf(DeleteRequest(a),DeleteRequest(b))
            batch.forEach{it.capture()}
            assertEquals(id,batch.first().id)
            assertEquals(b,batch.first().peer)
            assertEquals(a,batch.last().peer)
            assertNotNull(removeConfirmed(h,batch))
            assertNotNull(removeConfirmed(h,batch.takeLast(1),true))
            assertTrue(a.exists() && b.exists())
            assertNull(removeConfirmed(h,batch.takeLast(1)))
            assertFalse(b.exists())
            assertEquals(csv,a.readText())
            assertEquals("Keep",h.prefs.getString("note:"+a.name,null))
            assertTrue(h.prefs.getBoolean("star:"+a.name,false))
        }
    }

    @Test fun deletionGuards(){
        val h=ui.activity
        val dir=Exports.folder(h)
        val a=File(dir,"a.csv")
        val b=File(dir,"b.csv")
        val original=Engine.HEADER+"5,1,5,5,0,0,0\n"
        a.writeText(original)
        b.writeText(original)
        val time=b.lastModified()
        kotlinx.coroutines.runBlocking{
            val batch=listOf(DeleteRequest(a),DeleteRequest(b))
            batch.forEach{it.capture()}
            b.writeText(Engine.HEADER+"6,1,6,6,0,0,0\n")
            assertTrue(b.setLastModified(time))
            assertTrue(removeConfirmed(h,batch)!!.contains("changed"))
            assertTrue(a.exists()&&b.exists())
            val fresh=DeleteRequest(a)
            fresh.capture()
            val marker=File(dir,".active-v1")
            java.io.DataOutputStream(marker.outputStream()).use{it.writeUTF(a.name)}
            assertTrue(removeConfirmed(h,listOf(fresh))!!.contains("recovery"))
            assertTrue(a.exists())
            marker.delete()
            assertNull(removeConfirmed(h,listOf(fresh)))
            assertFalse(a.exists())
            assertTrue(removeConfirmed(h,listOf(fresh))!!.contains("no longer exists"))
        }
        val format=java.text.SimpleDateFormat("yyyy",java.util.Locale.US)
        assertEquals("Date unavailable",recordingDate(0,format,"Imported "))
        assertEquals("Date unavailable",recordingDate(Long.MAX_VALUE,format))
        assertEquals("Imported 2024",recordingDate(1720000000000L,format,"Imported "))
    }

    @Test fun displayPolicies(){
        assertTrue(settingsMatches("BLE sps","Device"))
        assertFalse(settingsMatches("NAS","Storage"))
        assertEquals(0,eventLevel("1 imported · 0 failed"))
        assertEquals(0,eventLevel("0 checksum failures · 0 link errors"))
        assertEquals(2,eventLevel("10 checksum failures · 0 link errors"))
        assertEquals(1,eventLevel("Retry transfer"))
        assertEquals(2,eventLevel("Transfer failed"))
        fun p(t:Long,w:Double)=Engine.Point(t,5.0,0.0,w,0.0,0.0,false)
        val points=listOf(p(0,0.0),p(3000,-1.0),p(6000,2.0),p(9000,0.1))
        assertEquals(2000L..7000L,activityWindow(points,0.1))
        assertNull(activityWindow(points,2.0))
    }

    @Test fun syncSetupIsOptIn(){
        ui.onNodeWithContentDescription("Settings").performClick()
        tap("Recording sync")
        scrollTap("Set up Synology")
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
        tap("Compare")
        tap("Done")
        ui.onNodeWithContentDescription("Delete").performClick()
        tap("Remove from this device")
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
        val title="Long recording title for the full screen graph"
        ui.activity.prefs.edit().putString("label:"+file.name,title).apply()
        tap("Recordings")
        await("1 recording")
        ui.onNodeWithContentDescription("Inspect graph").performClick()
        await("Set reference")
        tap(title)
        await("Recording details")
        tap("Done")
        ui.onNodeWithText("Voltage").performTouchInput{longClick()}
        ui.onNodeWithText("Current").assertIsNotSelected()
        ui.onNodeWithText("Voltage").performTouchInput{longClick()}
        ui.onNodeWithText("Current").assertIsSelected()
        tap("Current")
        scrollTap("Capacity")
        ui.onNodeWithText("Charge").assertIsSelected()
        ui.onNodeWithText("Power").assertIsNotSelected()
        scrollTap("Custom")
        ui.onNodeWithText("Current").assertIsNotSelected()
        ui.onNodeWithText("Power").assertIsSelected()
        scrollTap("V/A/W/Wh")
        tap("Smooth")
        ui.runOnIdle {assertTrue(ui.activity.prefs.getBoolean("graphSmooth",false))}
        listOf("Start","End","Width").forEach{ui.onNodeWithText(it).assertIsDisplayed()}
        ui.onAllNodesWithText("1s").onFirst().assertIsDisplayed()
        capture("viewer-dark")
        ui.onNodeWithContentDescription("Viewer options").performClick()
        tap("Precision controls")
        ui.onAllNodesWithText("00:00:01.000").onFirst().assertIsDisplayed()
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
            assertTrue(ui.activity.prefs.getBoolean("ActivityEnabled",false))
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
        ui.onNodeWithContentDescription("Inspect graph").performTouchInput{longClick()}
        ui.onNodeWithContentDescription("Measurement plot").assertDoesNotExist()
        ui.onNodeWithContentDescription("Clear selection").performClick()
        tap("Select")
        tap("Select all")
        ui.onNode(hasText("1 of 1 selected") or hasContentDescription("1 of 1 selected")).assertIsDisplayed()
        ui.onNodeWithContentDescription("Rename").assertIsDisplayed()
        capture("selected")
        ui.onNodeWithContentDescription("Clear selection").performClick()
        ui.onNode(row).performTouchInput { click(androidx.compose.ui.geometry.Offset(width * .15f, centerY)) }
        ui.onNodeWithText("CSV").assertExists()
        await("All")
        ui.onNodeWithText("1m").assertDoesNotExist()
        await("Overall rate")
        ui.onNodeWithText("Sampling").assertDoesNotExist()
        ui.onNodeWithText("Active avg power").assertExists()
        capture("expanded")
        scrollTap("Advanced electrical statistics")
        ui.onNodeWithText("Mean").performScrollTo()
        capture("recording-stats262")
        ui.onNodeWithContentDescription("Recording actions").performScrollTo()
        ui.onNodeWithContentDescription("Recording actions").performClick()
        tap("Rename")
        ui.onNode(hasSetTextAction() and hasText("Default name")).performTextReplacement("Desk charger")
        ui.onNodeWithText("Save").performClick()
        await("Desk charger")
        tap("Open graph")
        await("Set reference")
        tap("›")
        tap("Set reference")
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

    @Test fun tooltipStaysInsidePlot(){
        for(width in listOf(240,412,800))for(x in 0..width){
            val left=tooltipLeft(width,130,x,12)
            assertTrue(left>=0 && left+130<=width)
            if(x+142<=width)assertEquals(x+12,left)
            else if(x>=142)assertEquals(x-142,left)
        }
    }

    @Test fun fixedLimitIsIndependentOfReportedPower(){
        val pd=arrayOf("PD3.0","105W","SRC:7","POS:4","FIX: 15.0V","3.00A")
        assertEquals(45.0,contractLimit(pd)!!,0.00001)
        assertEquals("PD 3.0 · Fixed 15 V · 3 A",pdSummary(pd))
        pd[4]="PPS 15.0V"
        assertNull(contractLimit(pd))
    }

    @Test @Config(qualifiers="w412dp-h915dp-night-xxhdpi")
    fun measuredTraceLayout(){
        val file=File(Exports.folder(ui.activity),"C2-Recording-20261216-233326-029.csv")
        javaClass.getResourceAsStream("/parity.csv.txt")!!.use{file.writeBytes(it.readBytes())}
        val s=Series.load(file,ui.activity.cacheDir,file.length())
        for(n in 1..6)for(div in listOf(6,8)){
            val frame=Focus.Frame(s,(1 shl n)-1,s.first.toDouble(),s.durationMs(),0,DoubleArray(12){Double.NaN},div)
            val area=PlotArea(frame,1164f,if(div==8)1569f else 1194f,3f,div)
            assertTrue(area.span>area.width*.5f)
            assertEquals(n,area.widths.size)
            for(x in listOf(0f,.1f,.5f,.99f,1f))assertEquals(x,area.fraction(area.x(x)),.00001f)
            if(n==4){
                val tops=if(div==8)doubleArrayOf(24.0,4.0,80.0,1.2) else doubleArrayOf(24.0,3.6,72.0,1.2)
                tops.forEachIndexed{i,v->assertEquals(v,frame.axes[i].top,.00001)}
                assertEquals(127f,area.left,1f)
                assertEquals(if(div==8)891f else 904f,area.span,1f)
            }
        }
        tap("Recordings")
        await("1 recording")
        ui.onNodeWithContentDescription("Inspect graph").performClick()
        await("Set reference")
        val plot=ui.onNodeWithContentDescription("Measurement plot")
        // Session line and energy progress take 48 dp. Collapsing it returns that space to the plot.
        plot.assertWidthIsEqualTo(388.dp).assertHeightIsEqualTo(421.dp)
        ui.onNodeWithContentDescription("Viewer options").performClick()
        tap("Hide session statistics")
        plot.assertHeightIsEqualTo(469.dp)
        tap("›  Energy and session statistics")
        plot.assertHeightIsEqualTo(421.dp)
        tap("W/Wh")
        ui.onNodeWithText("Voltage").assertIsNotSelected()
        tap("V/A/W/Wh")
        ui.onNodeWithText("Voltage").assertIsSelected()
        ui.onNodeWithText("Energy").assertIsSelected()
        val four=Focus.Frame(s,15,s.first.toDouble(),s.durationMs(),0,DoubleArray(12){Double.NaN},6)
        val fourArea=PlotArea(four,1164f,421f*3,3f,6)
        val midpoint=fourArea.x(.5f)
        val energyBar=ui.onNodeWithContentDescription("Energy share")
        energyBar.assertIsDisplayed()
        plot.performTouchInput{
            down(androidx.compose.ui.geometry.Offset(midpoint-100f,centerY))
            moveTo(androidx.compose.ui.geometry.Offset(midpoint,centerY))
        }
        ui.onNodeWithText("Inspecting ·",substring=true).assertIsDisplayed()
        ui.onNodeWithText("Elapsed").assertIsDisplayed()
        val tip=ui.onNodeWithText(" · "+s.share(300)).assertIsDisplayed().getUnclippedBoundsInRoot()
        ui.onNodeWithText(s.wh(300)).assertIsDisplayed()
        val bounds=plot.getUnclippedBoundsInRoot()
        val timeLabel=ui.onNodeWithText("Elapsed").getUnclippedBoundsInRoot()
        val cursor=bounds.left+midpoint.dp/3
        assertTrue(tip.right<cursor || timeLabel.left>cursor)
        assertTrue(tip.left>=bounds.left+fourArea.left.dp/3 && tip.right<=bounds.left+fourArea.right.dp/3)
        assertTrue(tip.top>=bounds.top+24.dp && tip.bottom<=bounds.bottom-28.dp)
        capture("drag259")
        plot.assertHeightIsEqualTo(421.dp)
        plot.performTouchInput{up()}
        ui.onNodeWithText("Elapsed").assertDoesNotExist()
        ui.onNodeWithText("Selected ·",substring=true).assertIsDisplayed()
        plot.assertHeightIsEqualTo(421.dp)
        val share=energyBar.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo].current
        assertEquals((s.value(300,3)/s.value(600,3)).toFloat(),share,0.00001f)
        await("Sample 301 of 601")
        capture("four")
        tap("Smooth")
        ui.onNodeWithText("Sample 301 of 601").assertExists()
        tap("Charge")
        tap("Resistance")
        capture("six")
    }
    @Test fun adaptivePlotBounds(){
        assertEquals(.04,previewHigh(true,2,0,0.0),0.0)
        assertEquals(.001,previewHigh(false,2,0,0.0),0.0)
        assertEquals(.001,previewHigh(true,1,0,0.0),0.0)
        assertEquals(.001,previewHigh(true,2,1,0.0),0.0)
        assertEquals(96.0,previewHigh(true,2,0,96.0),0.0)
        assertEquals("0.25 mW",axisTick(2,.00025,.001))
        assertEquals("5 V",axisTick(0,5.0,9.0))
        assertEquals("-60 dBm",axisTick(5,-60.0,80.0))
        assertEquals("0.5 mAh",axisTick(4,.5,.5))
        assertEquals(190,monitorPlotHeight(360,true,true,true,true))
        assertEquals(360,monitorPlotHeight(1400,false,true,false,false))
        assertEquals(230,monitorPlotHeight(840,false,true,false,false))
        assertEquals(190,monitorPlotHeight(840,false,true,true,true))
        assertEquals(300,monitorPlotHeight(840,false,false,true,true))
    }
    @Test @Config(qualifiers="w360dp-h780dp-night-xhdpi")
    fun kmUsbMonitor(){
        tap("Monitor")
        ui.runOnIdle{
            val model=androidx.lifecycle.ViewModelProvider(ui.activity)[KmModel::class.java]
            model.devices=listOf(org.robolectric.shadow.api.Shadow.newInstanceOf(android.hardware.usb.UsbDevice::class.java))
        }
        await("POWER-Z KM003C · USB connected")
        ui.onNodeWithText("Session energy").assertDoesNotExist()
        ui.onNodeWithText("Scan C2 Pro").assertExists()
        ui.onNodeWithText("Import recordings").assertIsDisplayed()
        capture("km231")
        tap("View recordings")
        ui.onNodeWithText("Recordings").assertIsSelected()
        tap("Monitor")
        tap("Import recordings")
        await("Import meter recordings")
    }

    @Test fun verificationOnlyNeverCreatesARecording(){
        val h=ui.activity
        val dir=Exports.folder(h)
        val header=ByteArray(21)
        header[0]=1
        header[2]=232.toByte()
        header[3]=3
        header[10]=2
        val slot=Offline.Slot(header)
        val bytes=byteArrayOf(-120,19,0,-24,3,0,-120,19,0,-24,3,0)
        val transfer=Offline.Transfer(slot,bytes)
        fun names()=dir.list().orEmpty().toSet()
        val before=names()
        assertTrue(Monitor.storeImport(h,transfer,"USB",true).contains("Nothing imported"))
        assertEquals(before,names())
        assertTrue(Monitor.storeImport(h,transfer,"USB").contains("saved in History"))
        val saved=names()
        assertEquals(1,(saved-before).size)
        assertTrue(Monitor.storeImport(h,transfer,"USB",true).contains("already"))
        assertEquals(saved,names())
        bytes[0]=-119
        assertTrue(Monitor.storeImport(h,transfer,"USB",true).contains("Nothing imported"))
        assertEquals(saved,names())
    }

    @Test fun monitorOpensLatestUsbRecording(){
        tap("Monitor")
        val h=ui.activity
        val f=File(Exports.folder(h),"C2-Session-20261216-010000-000.csv")
        f.writeText(Engine.HEADER+"5,1,5,5,0,0,0\n5,1,5,5,0.001389,0.000278,1000\n")
        h.prefs.edit().putString("meter:"+f.name,"USB").putString("label:"+f.name,"USB fixture").apply()
        ui.runOnIdle{
            val m=androidx.lifecycle.ViewModelProvider(h)[KmModel::class.java]
            m.c2=listOf("fixture")
            m.c2Count=1
        }
        await("Alientek C2 Pro · USB connected")
        await("View latest")
        ui.onNodeWithText("USB fixture").assertExists()
        tap("View latest")
        await("USB fixture")
        ui.waitUntil(10000){ui.onAllNodesWithContentDescription("Recording timeline").fetchSemanticsNodes().isNotEmpty()}
    }

    @Test fun kmFilterTracksSavedFiles(){
        val model=ui.runOnIdle{androidx.lifecycle.ViewModelProvider(ui.activity)[KmModel::class.java]}
        // Seed the same application storage used by the USB import worker.
        val app=model.getApplication<android.app.Application>()
        val prefs=app.getSharedPreferences("c2",0)
        val f=File(Exports.folder(app),"C2-Sync-${java.util.UUID.randomUUID()}.csv")
        f.writeText(Engine.HEADER+"5,1,5,5,0,0,0\n5,1,5,5,0.001389,0.000278,1000\n")
        f.kmFolder.mkdirs()
        File(f.kmFolder,"wire").writeBytes(ByteArray(70))
        try{
            ui.runOnIdle{ui.activity.routes.show("KM003C")}
            await("Connect the HID/PC port using a USB data cable.")
            ui.runOnIdle{
                val m=androidx.lifecycle.ViewModelProvider(ui.activity)[KmModel::class.java]
                prefs.edit().putString("km.entry:a",f.name).commit()
                m.devices=listOf(org.robolectric.shadow.api.Shadow.newInstanceOf(android.hardware.usb.UsbDevice::class.java))
                m.catalog=listOf(KmEntry("a","A01.d",4,0,1.0),KmEntry("b","A02.d",3,1000,2.0))
                m.catalogKnown=true
                m.status="2 recordings on meter"
                assertEquals(f,m.saved(m.catalog.first()))
            }
            ui.onNodeWithText("2 recordings · 1 new · 1 imported").assertIsDisplayed()
            tap("Show new only")
            ui.onNodeWithText("✓ Imported · A01.d").assertDoesNotExist()
            tap("Select all")
            await("Import (1)")
            ui.runOnIdle{
                prefs.edit().putString("km.entry:b",f.name).commit()
                androidx.lifecycle.ViewModelProvider(ui.activity)[KmModel::class.java].version++
            }
            await("All recordings have been imported.")
            tap("Show new only")
            await("✓ Imported · A01.d")
            ui.onNodeWithText("Import all new").assertIsNotEnabled()
        }finally{
            prefs.edit().remove("km.entry:a").remove("km.entry:b").commit()
            f.kmFolder.deleteRecursively()
            f.delete()
        }
    }

    @Test fun kmSignedEnergyDiagnostics(){
        val dir=ui.activity.cacheDir.resolve("counter-test").apply{mkdirs()}
        val wire=File(dir,"wire")
        val b=java.nio.ByteBuffer.allocate(86).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("C2KM1\n".toByteArray()).put(23,1).putShort(24,2).position(54)
        b.putInt(12119722).putInt(1581593).putInt(239004).putInt(2896411)
        b.putInt(5166060).putInt(84981).putInt(239028).putInt(-1398432)
        fun read():KmDiagnostics{
            wire.writeBytes(b.array())
            return KmDiagnostics.read(dir,2)!!
        }
        val d=read()
        assertTrue(d.rollover(1))
        assertEquals(-1.398432,d.counter(1,3),1e-9)
        assertEquals((12.119722*1.581593+5.166060*.084981)/7200,d.sampleWh,1e-12)
        val file=File(Exports.folder(ui.activity),"C2-Sync-0c3ac6ce-6d57-ba10-7c97-ac3453d67b49.csv")
        val folder=file.kmFolder
        check(folder.mkdirs())
        try{
            File(folder,"wire").writeBytes(b.array())
            File(folder,"events").writeText("[1]")
            File(folder,"uncertain").writeText("[1]")
            val start=Engine.HEADER+"12.119722,1.581593,19.168,7.66,2.896411,0.239004,0\r\n"
            file.writeText(start+"5.166060,0.084981,0.439,60.78,2.896411,0.239028,1000\r\n")
            File(folder,"Original.csv").writeText(start+"5.166060,0.084981,0.439,60.78,1.398432,0.239028,1000\r\n")
            ui.runOnIdle{ui.activity.routes.graph(file,1)}
            await("Probable counter rollover")
            ui.onNodeWithText("Meter · 2.896411 → -1.398432").assertExists()
            ui.onNodeWithText("Voltage · 12.120 V → 5.166 V").assertExists()
            tap("Close")
            ui.onNodeWithContentDescription("Viewer options").performClick()
            tap("Compare energy")
            await("Energy comparison")
            ui.onNodeWithText("Integrated samples · 0.002723 Wh").assertExists()
        }finally{folder.deleteRecursively();file.delete()}
        b.putInt(70,12119722)
        assertFalse(read().rollover(1))
        b.putInt(70,5166060).putInt(78,0)
        assertFalse(read().rollover(1))
        b.putInt(78,239028).putInt(82,-1100000)
        assertFalse(read().rollover(1))
        assertNull(KmDiagnostics.read(dir,3))
    }

    @Test fun counterWarningOpensAffectedSample(){
        val f=File(Exports.folder(ui.activity),"C2-Sync-0c3ac6ce-6d57-ba10-7c97-ac3453d67b49.csv")
        val dir=f.kmFolder
        check(dir.mkdirs())
        try {
            File(dir,"wire").writeBytes(ByteArray(70).apply{this[23]=1})
            File(dir,"events").writeText("[1]")
            File(dir,"uncertain").writeText("[]")
            val start=Engine.HEADER+"5,1,5,5,21.493610,4.309956,0\r\n"
            f.writeText(start+"5,1,5,5,21.512383,4.324944,1000\r\n")
            File(dir,"Original.csv").writeText(start+"5,1,5,5,0.018773,0.014988,1000\r\n")
            assertEquals(CounterLevel.Review,readCounterNotice(f)?.level)
            tap("Recordings")
            val warning=hasContentDescription("Review counter change · Open counter event")
            ui.waitUntil(10000){ui.onAllNodes(warning).fetchSemanticsNodes().isNotEmpty()}
            ui.onNode(warning).performClick()
            ui.onNodeWithText("Review sample ",substring=true).performClick()
            await("KM003C counter changes")
            ui.onNodeWithText("Possible counter conversion issue",substring=true).assertExists()
            tap("Go to sample")
            await("Set reference")
        }finally{dir.deleteRecursively();f.delete()}
    }

    @Test fun dualUsbMonitorAndMenu(){
        tap("Monitor")
        ui.runOnIdle{
            val m=androidx.lifecycle.ViewModelProvider(ui.activity)[KmModel::class.java]
            m.c2=listOf("fixture")
            m.c2Count=0
            m.devices=listOf(org.robolectric.shadow.api.Shadow.newInstanceOf(android.hardware.usb.UsbDevice::class.java))
        }
        await("Alientek C2 Pro · USB connected")
        await("POWER-Z KM003C · USB connected")
        ui.onNodeWithText("Session energy").assertDoesNotExist()
        ui.onAllNodesWithText("Import recordings").assertCountEquals(2)
        tap("C2 + KM · USB ▾")
        await("USB meters")
        ui.onNodeWithText("Alientek C2 Pro").assertExists()
        ui.onNodeWithText("POWER-Z KM003C").assertExists()
        assertEquals("Connected",usbStatus(null))
        assertEquals("Connected · 0 recordings",usbStatus(0))
    }

    @Test fun compareKeepsFirstReference(){
        val h=ui.activity
        listOf("Alpha","Beta").forEachIndexed{i,name->
            val f=File(Exports.folder(h),"C2-Session-20261216-0${i+1}0000-000.csv")
            f.writeText(Engine.HEADER+"5,1,5,5,0,0,0\n5,1,5,5,0.001389,0.000278,1000\n")
            h.prefs.edit().putString("label:"+f.name,name).apply()
        }
        tap("Recordings")
        await("Alpha")
        tap("Alpha")
        ui.onNodeWithContentDescription("Recording actions").performClick()
        tap("Set as reference")
        await("Reference · Alpha")
        tap("Alpha")
        tap("Beta")
        tap("Compare with reference")
        await("Align by elapsed time")
        ui.onNodeWithContentDescription("Shared power comparison").performTouchInput{click(center)}
        ui.onAllNodes(hasText("Active avg power") and hasAnyAncestor(isDialog())).assertCountEquals(2)
        ui.onAllNodes(hasText("Peak power") and hasAnyAncestor(isDialog())).assertCountEquals(2)
        capture("compare244")
        tap("Done")
        ui.onNodeWithText("Reference · Alpha").assertExists()
    }

    @Test fun cachedGraphsAreIndependent(){
        val dir=ui.activity.cacheDir
        val f=File.createTempFile("graph",".csv",dir)
        try{
            f.writeText(Engine.HEADER+"5,1,5,5,0,0,0\n5,2,10,5,0.01,0.002,1000\n")
            val cache=GraphIndexes()
            val first=cache.open(f,dir,f.length())
            first.at=0
            val next=cache.open(f,dir,f.length())
            assertSame(first.pages[0],next.pages[0])
            assertEquals(1,next.at)
            f.appendText("5,3,15,5,0.03,0.004,2000\n")
            assertEquals(3,cache.open(f,dir,f.length()).size)
            assertEquals(2,first.size)
            val trace=listOf(PreviewPoint(0f,5f,true),PreviewPoint(.3f,10f,false),PreviewPoint(1f,15f,true))
            assertNull(previewWatts(trace,.6f))
            assertNull(previewWatts(trace,1.1f))
            assertEquals(10f,previewWatts(trace,.25f))
            assertEquals(15f,previewWatts(trace,1f))
        }finally{f.delete()}
    }

    @Test fun graphWindowIncludesEndpoints(){
        val points=listOf(0L,10L,10L,20L,30L).map{Engine.Point(it,5.0,1.0,5.0,0.0,0.0,false)}
        assertEquals(points.subList(1,4),visibleSamples(points,10.0,20.0,2))
        assertTrue(visibleSamples(points,1.0,9.0,2).isEmpty())
        assertTrue(visibleSamples(points,0.0,30.0,5).isEmpty())
    }

    @Test fun kmLocalViewer(){
        assertTrue(possibleConversion(21.493610-0.018773,4309.956-14.988))
        assertFalse(possibleConversion(21.474837,0.0))
        assertFalse(possibleConversion(7.5,1500.0))
        val f=File(Exports.folder(ui.activity),"C2-Sync-0c3ac6ce-6d57-ba10-7c97-ac3453d67b49.csv")
        val dir=f.kmFolder
        check(dir.mkdirs())
        try {
            File(dir,"wire").writeBytes(ByteArray(70).apply{this[23]=10})
            ui.activity.prefs.edit().putString("km.name:"+f.name,"Fixture").commit()
            File(dir,"events").writeText("[1]")
            File(dir,"uncertain").writeText("[]")
            for(name in listOf("Original","Processed")){
                val energy=if(name=="Original")"0.001400" else "0.004200"
                val csv=if(name=="Processed")f else File(dir,"$name.csv")
                csv.writeText("Voltage(V),Current(A),Power(W),Resistance(R),Energy(Wh),Capacity(Ah),Time(ms)\r\n5,1,5,5,0,0,0\r\n5,1,5,5,$energy,0.000840,10000\r\n")
                val series=Series.load(csv,ui.activity.cacheDir,csv.length())
                series.knownCadence=true
                assertFalse(series.gap(1))
                assertEquals(10000L,series.end)
                assertEquals("$energy Wh",series.wh(1))
            }
            val trace=Series.load(f,ui.activity.cacheDir,f.length())
            val limits=DoubleArray(12){Double.NaN}.apply{this[4]=6.0;this[7]=0.003}
            val clipped=Focus.Frame(trace,12,0.0,10000.0,0,limits,6)
            assertEquals(2,clipped.clipped)
            assertEquals(2,clipped.below[2])
            assertEquals(1,clipped.above[3])
            assertEquals(0,Focus.Frame(trace,12,0.0,10000.0,1,limits,6).clipped)
            tap("Recordings")
            await("5.00 W charging session")
            capture("library228")
            ui.onNodeWithContentDescription("Search and filters").performClick()
            ui.onNodeWithText("Search").assertIsDisplayed()
            ui.onNode(hasSetTextAction() and hasText("Search")).performTextReplacement("missing")
            ui.onNodeWithText("5.00 W charging session").assertDoesNotExist()
            ui.onNodeWithContentDescription("Clear search").performClick()
            await("5.00 W charging session")
            tap("Newest")
            tap("Oldest")
            await("Oldest")
            tap("All sources")
            tap("KM003C")
            await("5.00 W charging session")
            ui.onNodeWithContentDescription("Inspect graph").performClick()
            await("KM003C · 5.00 W charging session")
            tap("KM003C · 5.00 W charging session")
            await("Recording details")
            tap("Done")
            assertEquals(0.0042,processedWh(f)!!,0.0000001)
            ui.onNodeWithContentDescription("Recording timeline").performScrollTo().performTouchInput{click(centerRight.copy(x=right-2f))}
            await("KM003C counter changes")
            tap("Go to sample")
            ui.onNodeWithContentDescription("Viewer options").performClick()
            tap("Hide counter markers")
            ui.onNodeWithContentDescription("Viewer options").performClick()
            tap("Show counter markers")
            tap("1 counter event")
            await("KM003C counter changes")
            ui.onNodeWithText("Meter · 0.000000 → 0.001400").assertExists()
            tap("Go to sample")
            ui.onNodeWithText("Imported ",substring=true).assertExists()
            ui.onNodeWithContentDescription("Viewer options").performClick()
            tap("Show original magnitudes")
            await("Original magnitudes")
            ui.onNodeWithContentDescription("Viewer options").performClick()
            tap("Use processed counters")
            ui.onNodeWithContentDescription("Viewer options").performClick()
            tap("Hide session statistics")
            await("›  Energy and session statistics")
            capture("collapsed227")
            tap("›  Energy and session statistics")
            await("Set reference")
            ui.onNodeWithText("Imported ",substring=true).assertExists()
        } finally {dir.deleteRecursively();f.delete()}
    }

    @Test fun privateSyncDisclosure(){
        val saved=ui.activity.getSharedPreferences("test-account",0)
        saved.edit().putString("target","[\"192.0.2.1\",\"5001\",\"private-user\",\"/example\",\"\"]").commit()
        ui.runOnIdle{Synology.restoreAccount(saved);ui.activity.routes.show("Recording sync")}
        await("Hide connection details")
        ui.onNodeWithText("private-user").assertDoesNotExist()
        tap("Hide connection details")
        await("private-user")
        ui.runOnIdle{ui.activity.routes.show("")}
        ui.waitForIdle()
        ui.runOnIdle{ui.activity.routes.show("Recording sync")}
        await("private-user")
        tap("Hide connection details")
        ui.onNodeWithText("private-user").assertDoesNotExist()
        ui.runOnIdle{saved.edit().clear().commit();Synology.restoreAccount(saved)}
    }

    @Test fun expandedRecordingFollowsAcceptedSamples(){
        val file=File(Exports.folder(ui.activity),"C2-Recording-20261216-233326-029.csv")
        file.writeText(Engine.HEADER+"10,1,10,10,0,0,0\n10,1,10,10,0.002778,0.000278,1000\n")
        val m=ui.runOnIdle{
            val service=ui.activity.s?:org.robolectric.Robolectric.buildService(Monitor::class.java).create().get()
            ui.activity.s=service
            ui.activity.prefs.edit().putString("label:"+file.name,"Active test").apply()
            service.record.file=file
            service.record.out=java.io.FileOutputStream(file,true)
            service.e.start()
            service.e.rec.count=2
            service
        }
        try{
            tap("Recordings")
            await("Active test")
            tap("Active test")
            await("Session totals")
            ui.runOnIdle{
                m.record.out.write("10,1,10,10,0.005556,0.000556,2000\n".toByteArray())
                m.e.rec.count=3
            }
            ui.mainClock.advanceTimeBy(1000)
            ui.waitUntil(10000){ui.onAllNodesWithText("0.005556 Wh",useUnmergedTree=true).fetchSemanticsNodes().size==2}
            capture("active-preview")
            ui.onNodeWithContentDescription("Inspect power graph",useUnmergedTree=true).performScrollTo().performTouchInput{click(center)}
            await("Return to live")
        }finally{
            ui.runOnIdle{m.record.out.close();m.record.out=null;m.e.recording=false;m.record.file=null}
        }
    }

    @Test fun acceptedSamplesFollowInspectAndRollOver(){
        val a=File(Exports.folder(ui.activity),"C2-Recording-test-a.csv")
        val b=File(Exports.folder(ui.activity),"C2-Recording-test-b.csv")
        a.writeText(Engine.HEADER+"10,1,10,10,0,0,0\n10,1,10,10,0.002778,0.000278,1000\n10,1,10,10,0.005556,0.000556,2000\n")
        val service=ui.runOnIdle{
            val m=ui.activity.s?:org.robolectric.Robolectric.buildService(Monitor::class.java).create().get()
            ui.activity.s=m
            m.record.file=a;m.e.recording=true
            ui.activity.routes.graph(a)
            m
        }
        await("Sample 3 of 3")
        tap("‹")
        await("Return to live")
        a.appendText("10,1,10,10,0.008333,0.000833,3000\n")
        ui.mainClock.advanceTimeBy(1100)
        await("Sample 2 of 4")
        tap("Return to live")
        await("Sample 4 of 4")
        b.writeText(Engine.HEADER+"3,1,3,3,0,0,0\n")
        ui.runOnIdle{service.record.file=b}
        ui.mainClock.advanceTimeBy(1200)
        ui.waitForIdle()
        ui.onNodeWithText("Sample 4 of 4").assertExists()
        ui.runOnIdle{service.e.recording=false;service.record.file=null}
    }
}
