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
        override fun names()=blobs.keys.toSet()
        override fun fetch(name:String)=blobs.getValue(name)
        override fun put(name:String,bytes:ByteArray){
            check(blobs.putIfAbsent(name,bytes)==null)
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
        fun seed(){
            val f=File(store.dir,"C2-Recording-1.csv")
            f.writeBytes(csv)
            prefs.edit().putString("meter:"+f.name,"usb").commit()
        }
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
        assertEquals(1,folder.blobs.size)
        a.store.setTitle(id,"Desk");a.sync.rename(id);a.sync.run(folder);b.sync.run(folder)
        assertEquals("Desk",b.store.recordingName(id))
        b.store.setTitle(id,"");b.sync.rename(id);b.sync.run(folder);a.sync.run(folder)
        assertEquals("",a.store.recordingName(id))
        c.store.setTitle(id,"Late");c.sync.rename(id)
        assertTrue(a.sync.deleteLocal(id));a.sync.run(folder)
        a.sync.cleanup(folder);assertTrue(folder.blobs.keys.single().endsWith(".idx"))
        b.sync.run(folder);c.sync.run(folder)
        assertFalse(b.store.file(id).exists());assertFalse(c.store.file(id).exists())
    }
    @Test fun invalidDeletionDoesNotErase(){
        val a=Client("three");val f=Folder()
        a.seed();a.sync.run(f)
        f.blobs["$METADATA_DIR/c2link-v1-$id.deleted"]="invalid".toByteArray()
        assertTrue(runCatching{a.sync.run(f)}.isFailure)
        assertTrue(a.store.file(id).exists())
    }
}
