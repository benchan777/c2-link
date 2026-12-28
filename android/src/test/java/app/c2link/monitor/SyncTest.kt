package app.c2link.monitor

import java.io.File
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
class SyncTest {
    private val csv=(Engine.HEADER+"5,1,5,5,0,0,0\r\n5,1,5,5,0.001389,0.000278,1000\r\n").toByteArray()
    private val id="43a91c6d-912b-b247-de95-f55b9a1bcd1f"
    private class Folder:SyncFolder{
        val blobs=mutableMapOf<String,ByteArray>()
        var fail=false
        var afterPut:((String)->Unit)?=null
        override fun names()=blobs.keys.toSet()
        var markerReads=0
        override fun fetch(name:String):ByteArray {
            if(name.endsWith(".deleted")) markerReads++
            return blobs.getValue(name)
        }
        override fun put(name:String,bytes:ByteArray){
            check(blobs.putIfAbsent(name,bytes)==null)
            afterPut?.invoke(name)
            if(fail){fail=false;throw java.io.IOException()}
        }
        override fun remove(name:String){blobs.remove(name)}
    }
    private inner class Client(val key:String) {
        val context=RuntimeEnvironment.getApplication()
        val prefs=context.getSharedPreferences(key,0)
        val ledger=context.getSharedPreferences("ledger$key",0)
        var active=false
        val store=CsvStore(context.getDir(key,0),prefs){active}
        val sync=RecordingSync(store,ledger)
        fun seed(hardware:Boolean=false){
            val f=File(store.dir,"C2-Recording-1.csv")
            f.writeBytes(csv)
            if(hardware){
                // Monitor records the capture ID and revision for every new USB save.
                val key="sync:"+f.name
                prefs.edit().putString(key,CsvWire.validate(csv,true))
                    .putString("stamp:$key",f.revision()).putBoolean("usb:$key",true)
                    .putString("imported:$key",f.revision()).commit()
            }
            prefs.edit().putString("meter:"+f.name,"usb").commit()
        }
    }
    @Test fun sharedIdCannotDeleteBoth(){
        val c=Client("duplicate");val folder=Folder()
        c.seed();c.sync.run(folder)
        val duplicate=File(c.store.dir,"C2-Recording-2.csv")
        duplicate.writeBytes(csv)
        c.prefs.edit().putString("meter:"+duplicate.name,"usb").commit()
        c.sync.run(folder)
        assertTrue(c.store.locked(id))
        assertFalse(c.sync.deleteLocal(id))
        assertFalse(c.ledger.contains("delete.$id"))
        assertTrue(duplicate.delete())
        c.sync.run(folder)
        assertTrue(c.store.file(id).exists())
        assertEquals(1,folder.blobs.keys.count{it.endsWith(".bin")})
    }
    @Test fun automaticDeadlines(){
        var now=0L
        val plan=SyncSchedule{now}
        fun change(fg:Boolean,list:Boolean,service:Boolean)=plan.visibility(revisionInterval(fg,list,service))
        change(true,true,false)
        assertEquals(0L,plan.waitMillis())
        plan.begin();plan.finish(true)
        assertEquals(5000L,plan.waitMillis())
        change(true,false,false);assertEquals(30000L,plan.waitMillis())
        change(false,false,true);assertEquals(60000L,plan.waitMillis())
        change(false,false,false);plan.edit();assertNull(plan.waitMillis())
        change(true,false,false);plan.begin();plan.finish(true)
        plan.edit();now+=2000;plan.edit()
        assertEquals(3000L,plan.waitMillis())
        now+=3000;plan.begin();plan.edit();plan.finish(true)
        assertEquals(3000L,plan.waitMillis())
        for(seconds in listOf(5,10,20,40,80,160,300,300)){
            plan.begin();plan.finish(false);plan.edit()
            assertEquals(seconds*1000L,plan.waitMillis())
            now+=seconds*1000
        }
        plan.wake();assertEquals(0L,plan.waitMillis())
        plan.begin();plan.finish(true);plan.begin();plan.finish(false)
        assertEquals(5000L,plan.waitMillis())
    }
    @Test fun editDuringUploadSurvivesAcknowledgment(){
        val a=Client("raceA");val b=Client("raceB");val folder=Folder()
        a.seed();a.sync.run(folder);b.sync.run(folder)
        a.store.setTitle(id,"First");a.sync.rename(id)
        folder.afterPut={name->if(name.endsWith(".name")){
            folder.afterPut=null
            a.store.setTitle(id,"Second");a.sync.rename(id)
        }}
        a.sync.run(folder)
        assertTrue(a.ledger.contains("dirty.$id"))
        a.sync.run(folder);b.sync.run(folder)
        assertEquals("Second",b.store.recordingName(id))
        b.active=true
        a.sync.deleteLocal(id);a.sync.run(folder);b.sync.run(folder)
        assertTrue(File(b.store.dir,"C2-Sync-$id.csv").exists())
        b.active=false;b.sync.run(folder)
        assertFalse(b.store.file(id).exists())
    }
    @Test fun kmArchiveSync(){
        val wire="C2KM1\n".toByteArray()+ByteArray(64).apply{this[18]=1}
        val uuid="0c3ac6ce-6d57-ba10-7c97-ac3453d67b49"
        assertEquals(uuid,KmStore.id(wire))
        assertTrue(runCatching{KmStore.id(wire.copyOf(69))}.isFailure)
        val data=org.json.JSONObject().put("wire",wire.joinToString(""){"%02x".format(it)})
            .put("key","fixture").put("signed","{}").put("original",csv.decodeToString())
            .put("csv",csv.decodeToString()).put("events",org.json.JSONArray()).put("uncertain",org.json.JSONArray())
        val a=Client("km1");val b=Client("km2");val folder=Folder()
        for(client in listOf(a,b)){
            KmStore.install(client.store.dir,client.prefs,data)
            client.sync.run(folder)
        }
        assertArrayEquals(wire,folder.blobs.values.single())
        assertTrue(folder.blobs.keys.single().endsWith(".km"))
        val date="C2Origin1 1797991380000 KM003C 1".toByteArray()
        folder.blobs["$METADATA_DIR/c2link-v1-$uuid-${date.digest()}.kmtime"]=date
        b.sync.run(folder)
        assertEquals(1797991380000L,b.prefs.recorded(b.store.file(uuid)))
        a.store.setTitle(uuid,"Meter");a.sync.rename(uuid);a.sync.run(folder);b.sync.run(folder)
        assertEquals("Meter",b.store.recordingName(uuid))
        val local=b.store.file(uuid)
        assertTrue(a.sync.deleteLocal(uuid));a.sync.run(folder);b.sync.run(folder)
        assertFalse(local.exists() || local.kmFolder.exists())
        val restored="00011cc6-a4ac-6ad0-e344-2c5cab1dbc16"
        for(client in listOf(a,b)){
            val saved=KmStore.install(client.store.dir,client.prefs,data,hardware=true)
            if(client==a){
                val tomb=folder.blobs.keys.single{it.endsWith(".deleted")}
                val valid=folder.blobs.getValue(tomb)
                folder.blobs[tomb]=byteArrayOf()
                assertTrue(runCatching{client.sync.run(folder)}.isFailure)
                assertTrue(saved.exists() && client.store.freshImport(uuid))
                folder.blobs[tomb]=valid
            }
            folder.markerReads=0
            client.sync.run(folder)
            assertEquals(1,folder.markerReads)
            assertEquals(saved,client.store.file(restored))
            assertEquals(saved,KmStore.install(client.store.dir,client.prefs,data,hardware=true))
            assertFalse(client.store.freshImport(restored))
            client.sync.run(folder)
        }
        assertEquals(1,folder.blobs.keys.count{it.endsWith(".rkm")})
        assertTrue(a.sync.deleteLocal(restored))
        KmStore.install(a.store.dir,a.prefs,data,hardware=true)
        a.sync.run(folder)
        assertTrue(a.store.file(UsbIdentity.restored(uuid,2)).exists())
        assertEquals(1,folder.blobs.keys.count{it.endsWith(".rkm")})
    }
    @Test fun golden(){
        assertEquals(id,CsvWire.validate(csv,true))
        val bytes=CsvWire.encode(id,Packet(true,0,csv))
        assertEquals("535b15b32a8fc740b01fc46b226c437ebad3e6413c9871a87df4a5ffbf6972cc",bytes.digest())
        assertArrayEquals(csv,CsvWire.decode(id,bytes).csv)
        assertTrue(runCatching{CsvWire.decode(id,bytes.copyOf(30))}.isFailure)
    }
    @Test fun retryRenameDeleteAndCompaction(){
        val a=Client("one"); val b=Client("two"); val c=Client("offline")
        val folder=Folder()
        a.seed()
        a.active=true;a.sync.run(folder);assertTrue(folder.blobs.isEmpty())
        a.active=false;folder.fail=true
        assertTrue(runCatching{a.sync.run(folder)}.isFailure)
        assertFalse(a.ledger.contains("data.$id"))
        a.sync.run(folder)
        b.sync.run(folder)
        assertArrayEquals(csv,b.store.file(id).readBytes())
        c.seed();c.sync.run(folder)
        assertEquals(1,folder.blobs.keys.count{it.endsWith(".bin")})
        assertEquals(1,folder.blobs.keys.count{it.endsWith(".origin")})
        assertEquals(a.prefs.recorded(a.store.file(id)),b.prefs.recorded(b.store.file(id)))
        assertEquals("USB",b.prefs.capture(b.store.file(id))?.kind)
        a.store.setTitle(id,"Desk");a.sync.rename(id);a.sync.run(folder);b.sync.run(folder)
        assertEquals("Desk",b.store.recordingName(id))
        b.store.setTitle(id,"");b.sync.rename(id);b.sync.run(folder);a.sync.run(folder)
        assertEquals("",a.store.recordingName(id))
        c.store.setTitle(id,"Late");c.sync.rename(id)
        assertTrue(a.sync.deleteLocal(id));a.sync.run(folder)
        folder.fail=true
        assertTrue(runCatching{a.sync.cleanup(folder)}.isFailure)
        assertTrue(folder.blobs.keys.any{it.endsWith(".deleted")})
        a.sync.cleanup(folder);assertTrue(folder.blobs.keys.single().endsWith(".idx"))
        b.sync.run(folder);c.sync.run(folder)
        assertFalse(b.store.file(id).exists());assertFalse(c.store.file(id).exists())
        val restored="00010075-0cc3-c47e-cc23-5179230fe83c"
        b.seed(true);b.sync.run(folder)
        c.seed(true);c.sync.run(folder)
        a.sync.run(folder)
        for(client in listOf(a,b,c))assertArrayEquals(csv,client.store.file(restored).readBytes())
        assertEquals(1,folder.blobs.keys.count{it.endsWith(".rusb")})
        assertTrue(b.sync.deleteLocal(restored))
        b.seed(true);b.sync.run(folder);a.sync.run(folder)
        assertFalse(a.store.file(restored).exists())
        assertArrayEquals(csv,a.store.file(UsbIdentity.restored(id,2)).readBytes())
    }
    @Test fun legacyCaptureGetsOriginalTimeAndBluetoothSource(){
        val a=Client("original");val b=Client("replica");val folder=Folder()
        val file=File(a.store.dir,"C2-Session-20261217-163100-000.csv")
        file.writeBytes(csv)
        a.sync.run(folder)
        val key=a.prefs.getString("sync:"+file.name,null)!!
        val origin=folder.blobs.keys.single{it.endsWith(".origin")}
        folder.blobs.remove(origin)
        b.sync.run(folder)
        val copy=b.store.file(key)
        assertNull(b.prefs.capture(copy))
        assertEquals("Unknown",b.prefs.localKind(copy))
        assertFalse(folder.blobs.containsKey(origin))
        a.sync.run(folder);b.sync.run(folder)
        assertEquals("BLE",b.prefs.capture(copy)?.kind)
        assertEquals(Review.start(file).time,b.prefs.recorded(copy))
        assertArrayEquals(csv,copy.readBytes())
        assertEquals(0,b.sync.downloads)
        assertTrue(runCatching{CaptureOrigin.decode("C2Origin1 0 BLE 0".toByteArray())}.isFailure)
    }
    @Test fun concurrentNamesAndClear(){
        val a=Client("titleA");val b=Client("titleB");val folder=Folder()
        val left=RecordingSync(a.store,a.ledger){1000L}
        val right=RecordingSync(b.store,b.ledger){1000L}
        a.seed();left.run(folder);right.run(folder)
        a.store.setTitle(id,"Mac");left.rename(id)
        b.store.setTitle(id,"Phone");right.rename(id)
        left.run(folder);right.run(folder);left.run(folder)
        assertEquals(a.store.recordingName(id),b.store.recordingName(id))
        b.store.setTitle(id,"");right.rename(id);right.run(folder);left.run(folder)
        assertEquals("",a.store.recordingName(id))
        assertArrayEquals(csv,a.store.file(id).readBytes())
    }
    @Test fun corruptDownloadAndConflictingKeys(){
        val a=Client("good");val b=Client("empty");val folder=Folder()
        a.seed();a.sync.run(folder)
        val key=folder.blobs.keys.single{it.endsWith(".bin")}
        val original=folder.blobs.getValue(key)
        folder.blobs[key]=byteArrayOf(1)
        assertTrue(runCatching{b.sync.run(folder)}.isFailure)
        assertFalse(b.ledger.contains("data.$id") || b.store.file(id).exists())
        folder.blobs[key]=original
        folder.blobs["c2link-v1-$id-"+ "0".repeat(64)+".bin"]=byteArrayOf(2)
        assertTrue(runCatching{a.sync.run(folder)}.isFailure)
        assertEquals(2,folder.blobs.keys.count{it.endsWith(".bin")})
        assertArrayEquals(csv,a.store.file(id).readBytes())
    }
    @Test fun settledDeletionStillCompactsAndRechecksReturningCopies(){
        val a=Client("settled");val f=Folder()
        var time=1000L
        val sync=RecordingSync(a.store,a.ledger){time}
        a.seed();sync.run(f)
        assertTrue(sync.deleteLocal(id));sync.run(f)
        f.markerReads=0
        sync.run(f,progress={assertNull(it)})
        assertEquals(0,f.markerReads)
        val tomb=f.blobs.keys.single{it.endsWith(".deleted")}
        val valid=f.blobs.getValue(tomb)
        a.seed();f.blobs[tomb]=byteArrayOf()
        assertTrue(runCatching{sync.run(f)}.isFailure)
        assertTrue(a.store.file(id).exists())
        f.blobs[tomb]=valid
        sync.run(f)
        time+=604800000L
        sync.run(f)
        assertTrue(f.blobs.keys.single().endsWith(".idx"))
    }
    @Test fun manualCleanupDefersBookkeeping(){
        val a=Client("manual");val f=Folder()
        a.seed();a.sync.run(f)
        assertTrue(a.sync.deleteLocal(id));a.sync.run(f,deferCompaction=true)
        assertFalse(a.ledger.contains("seen.$id"))
        a.sync.cleanup(f)
        assertTrue(f.blobs.keys.single().endsWith(".idx"))
    }
    @Test fun invalidDeletionDoesNotErase(){
        val a=Client("three");val f=Folder()
        a.seed();a.sync.run(f)
        f.blobs["$METADATA_DIR/c2link-v1-$id.deleted"]="invalid".toByteArray()
        assertTrue(runCatching{a.sync.run(f)}.isFailure)
        assertTrue(a.store.file(id).exists())
    }
}
