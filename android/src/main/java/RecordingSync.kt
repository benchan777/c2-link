package app.c2link.monitor

import android.net.ConnectivityManager
import android.net.Network
import android.content.*
import android.util.AtomicFile
import androidx.compose.runtime.*
import java.io.*
import java.security.MessageDigest
import kotlinx.coroutines.*

internal const val MAX_SYNC_BYTES = 16 * 1024 * 1024

internal const val METADATA_DIR = "C2 Link Metadata"

internal interface SyncFolder {
    fun names(): Set<String>

    fun fetch(name: String): ByteArray

    fun put(name: String, bytes: ByteArray)

    fun remove(name: String)
}

internal fun ByteArray.digest() =
    MessageDigest.getInstance("SHA-256").digest(this).hex().lowercase()

private const val GRACE_MS = 7L * 24 * 60 * 60 * 1000
private val indexName = Regex("c2link-deletions-v1-[0-9a-f]{64}[.]idx")
private const val PREFIX = "c2link-v1-"
private const val UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
private val managed =
    Regex("$PREFIX($UUID_PATTERN)(?:-[0-9a-f]{64}[.](?:bin|km|rkm|rusb|origin|kmtime)|-[0-9]{15}-[0-9a-f]{64}[.]name|[.]deleted)")

private fun String.recordingData()=endsWith(".km") || endsWith(".bin") || endsWith(".rkm") || endsWith(".rusb")
private fun String.kmData()=endsWith(".km") || endsWith(".rkm")
private fun String.hashPart() = substringAfterLast('-').substringBefore('.')

private fun marker(id: String) = "C2 Link deletion v1 $id".toByteArray()

internal class MetadataCleanup {
    var markers = 0
    var titles = 0
    var indexes = 0
    var saved = 0L

    fun summary(): String {
        val removed = markers + titles + indexes
        if (removed == 0) return "No redundant metadata found."
        val delta = if (saved < 0) "Metadata increased by ${-saved} bytes." else "Metadata reduced by $saved bytes."
        return "Deletion markers consolidated · $markers\nOld name files removed · $titles\nSuperseded indexes removed · $indexes\n\nFiles removed · $removed\n$delta"
    }
}

private fun verify(ok: Boolean) {
    if (!ok) throw NasError("Recording verification failed. Check the NAS files and retry.")
}

// Immutable, content-addressed recordings. Titles change independently. An explicit marker
// always wins over a concurrent upload. Missing files alone never mean deletion.
internal class RecordingSync(
    private val app: CsvStore,
    private val ledger: SharedPreferences,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private fun file(id:String) = app.file(id)
    private fun deleted(id:String) = ledger.contains("delete.$id")
    private fun locked(id:String) = app.locked(id)
    private val validId = Regex(UUID_PATTERN)
    private fun candidates() = app.index()
    private fun complete(ids:Set<String>) = ids.filterTo(hashSetOf()){ !locked(it) }

    fun rename(id: String) {
        val previous =
            ledger
                .getString("name.$id", "")
                .orEmpty()
                .substringAfter("$PREFIX$id-")
                .substringBefore('-')
                .toLongOrNull() ?: 0
        ledger
            .edit()
            .putLong("dirty.$id", maxOf(clock(), previous + 1, ledger.getLong("dirty.$id", 0) + 1))
            .apply()
    }

    fun deleteLocal(id: String): Boolean {
        if(locked(id))return false
        // Record intent before unlink, including an upload currently in flight.
        if (!ledger.edit().putBoolean("delete.$id", false).commit()) return false
        if (file(id).delete()) return true
        ledger.edit().remove("delete.$id").commit()
        return false
    }

    private fun <T> main(block: () -> T) = runBlocking(Dispatchers.Main.immediate) { block() }

    private fun SyncFolder.checked(name: String): ByteArray =
        fetch(name).also {
            verify(
                if (name.endsWith(".deleted"))
                    it.contentEquals(marker(name.removePrefix(PREFIX).removeSuffix(".deleted")))
                else it.digest() == name.hashPart()
            )
        }

    private fun SyncFolder.publish(name: String, bytes: ByteArray) {
        require(bytes.size <= MAX_SYNC_BYTES)
        put(name, bytes)
        verify(fetch(name).contentEquals(bytes))
    }

    // Index names are immutable. Concurrent writers can leave multiple snapshots,
    // which the next successful sync unions before retiring only the observed inputs.
    private fun readIndex(remote: SyncFolder, name: String, report: MetadataCleanup? = null): Set<String> {
        val data = remote.checked(name)
        if (report != null) report.saved += data.size
        val text = data.decodeToString(throwOnInvalidSequence = true)
        verify(text.startsWith("C2 Link deletions v1\n") && text.endsWith("\n"))
        val ids = text.dropLast(1).split('\n').drop(1)
        verify(
            ids.isNotEmpty() && ids.all { validId.matches(it) } && ids == ids.distinct().sorted()
        )
        return ids.toSet()
    }

    private fun compact(
        remote: SyncFolder,
        indexes: List<String>,
        archived: Set<String>,
        eligible: Set<String>,
        report: MetadataCleanup?,
        checkActive: () -> Unit,
    ) {
        if (eligible.isEmpty() && indexes.size <= 1) {
            report?.saved = 0
            return
        }
        checkActive()
        val bytes =
            (archived + eligible)
                .sorted()
                .joinToString("\n", "C2 Link deletions v1\n", "\n")
                .toByteArray()
        val target = "c2link-deletions-v1-${bytes.digest()}.idx"
        // Verify each marker again before consolidating deletion history.
        for (id in eligible) {
            checkActive()
            val markerBytes = remote.checked("$PREFIX$id.deleted")
            if (report != null) report.saved += markerBytes.size
        }
        if (target !in indexes) remote.publish(target, bytes)
        else verify(remote.fetch(target).contentEquals(bytes))
        if (report != null) report.saved -= bytes.size
        for (id in eligible) {
            checkActive()
            remote.remove("$PREFIX$id.deleted")
            if (report != null) report.markers++
            ledger.edit().remove("seen.$id").apply()
        }
        for (old in indexes) if (old != target) {
            checkActive()
            remote.remove(old)
            if (report != null) report.indexes++
        }
    }

    // Keep recordings in the root and route only recognized helpers into metadata.
    private class LibraryFolder(val store: SyncFolder) : SyncFolder {
        fun helper(n: String) = indexName.matches(n) || (managed.matches(n) && !n.recordingData())

        fun path(n: String) = if (helper(n)) "$METADATA_DIR/$n" else n

        override fun names(): Set<String> {
            val result = mutableSetOf<String>()
            for (name in store.names()) {
                when {
                    name.startsWith("$METADATA_DIR/") -> {
                        val child = name.removePrefix("$METADATA_DIR/")
                        if (helper(child)) result.add(child)
                    }
                    helper(name) || (name.endsWith(".ref") &&
                        managed.matches(name.removeSuffix(".ref") + ".bin")) ->
                        throw NasError("Incompatible library. Choose a dedicated C2 Link folder.")
                    managed.matches(name) -> result.add(name)
                }
            }
            return result
        }

        override fun put(name: String, bytes: ByteArray) = store.put(path(name), bytes)

        override fun fetch(name: String) = store.fetch(path(name))

        override fun remove(name: String) = store.remove(path(name))
    }

    // Called only after the normal two-way exchange succeeds. A fresh listing
    // includes any markers or title revisions published during that exchange.
    fun cleanup(store: SyncFolder, checkActive: () -> Unit = {}): MetadataCleanup {
        val remote = LibraryFolder(store)
        val snapshot = remote.names()
        val report = MetadataCleanup()
        val indexes = snapshot.filter { indexName.matches(it) }
        val archived = mutableSetOf<String>()
        for (index in indexes) {
            checkActive()
            archived.addAll(readIndex(remote, index, report))
        }
        val groups = snapshot.mapNotNull { n -> managed.matchEntire(n)?.let { it.groupValues[1] to n } }
            .groupBy({ it.first }, { it.second })
        val markers = groups.filter { (id, files) -> "$PREFIX$id.deleted" in files }.keys
        val stale = mutableListOf<String>()
        var titleBytes = 0L
        for ((id, files) in groups) {
            if (id in archived || id in markers || files.count { it.recordingData() } != 1) continue
            val titles = files.filter { it.endsWith(".name") }
            if (titles.size < 2) continue
            val winner = titles.max()
            // Use the same revision and hash tie-break as sync, including title clears.
            for (name in titles) {
                checkActive()
                val bytes = remote.checked(name)
                verify(bytes.size <= 4096 && bytes.decodeToString(throwOnInvalidSequence = true).startsWith("title:"))
                if (name != winner) {
                    stale.add(name)
                    titleBytes += bytes.size
                }
            }
        }
        compact(remote, indexes, archived, markers, report, checkActive)
        for (name in stale) {
            checkActive()
            remote.remove(name)
            report.titles++
        }
        report.saved += titleBytes
        return report
    }

    var uploads=0
        private set
    var downloads=0
        private set
    fun run(store: SyncFolder, deferCompaction: Boolean = false, progress: (String?) -> Unit = {}, checkActive: () -> Unit = {}) {
        uploads=0
        downloads=0
        val remote = LibraryFolder(store)
        val snapshot = remote.names()
        val indexes = snapshot.filter { indexName.matches(it) }
        val archived = mutableSetOf<String>()
        for (name in indexes) {
            checkActive()
            archived.addAll(readIndex(remote, name))
        }
        val eligible = mutableSetOf<String>()
        val groups =
            snapshot
                .mapNotNull { n -> managed.matchEntire(n)?.let { it.groupValues[1] to n } }
                .groupBy({ it.first }, { it.second })
        val deletes =
            ledger.all.keys.filter { it.startsWith("delete.") }.map { it.substringAfter('.') }
        val candidates = candidates()
        val local = main { complete(candidates) }
        // Resolve explicit meter imports once against the verified destination
        // history. Ordinary cached copies and NAS downloads never advance.
        val verifiedImports=mutableSetOf<String>()
        for(base in local.toList()){
            if(!app.freshImport(base))continue
            var next=base
            var generation=0
            while(true){
                checkActive()
                val tomb="$PREFIX$next.deleted"
                if(tomb in groups[next].orEmpty()){
                    remote.checked(tomb)
                    verifiedImports.add(next)
                }
                else if(next !in archived && !deleted(next))break
                next=UsbIdentity.restored(base,++generation)
            }
            checkActive()
            check(!main{locked(base)})
            app.bindImport(base,next)
            if(next!=base){
                local.remove(base)
                local.add(next)
                if(ledger.contains("dirty.$base"))rename(next)
            }
        }
        val time = clock()
        val all=(deletes + groups.keys + local).distinct()
        val (removed,remaining)=all.partition{it in archived || deleted(it) || "$PREFIX$it.deleted" in groups[it].orEmpty()}
        for (id in removed+remaining) {
            checkActive()
            val names = groups[id].orEmpty()
            val tomb = "$PREFIX$id.deleted"
            val marked = tomb in names
            val indexed = id in archived
            val settled = (marked && names.size == 1 || indexed && names.isEmpty()) &&
                id !in local && ledger.getBoolean("delete.$id", false) &&
                !ledger.contains("dirty.$id") && !file(id).exists()
            if (settled && (!marked || deferCompaction)) continue
            val busy = main {
                val active = locked(id)
                if (!active && !settled) progress(id)
                active
            }
            if (busy) continue
            // A confirmed deletion still ages toward automatic compaction. Manual
            // cleanup re-lists all markers and does its own verification.
            if (marked && !deferCompaction) {
                val since = ledger.getLong("seen.$id", 0)
                if (indexed || (since > 0 && time - since >= GRACE_MS)) eligible.add(id)
                else if (since <= 0 || since > time) ledger.edit().putLong("seen.$id", time).apply()
            }
            if (settled) continue
            if (indexed || marked || deleted(id)) {
                if (marked) {
                    // Recheck before removing anything, even if import resolution saw this marker.
                    if (id !in verifiedImports || names.size > 1 || id in local || file(id).exists() || file(id).isKm)
                        remote.checked(tomb)
                } else if (!indexed) {
                    remote.publish(tomb, marker(id))
                    if (!deferCompaction) ledger.edit().putLong("seen.$id", time).apply()
                }
                checkActive()
                main {
                    if (!locked(id)) {
                        if (file(id).exists() && !file(id).delete())
                            throw NasError("Could not remove a deleted recording from the phone.")
                        if(file(id).isKm)file(id).kmFolder.deleteRecursively()
                        app.setTitle(id,"")
                        ledger
                            .edit()
                            .putBoolean("delete.$id", false)
                            .remove("data.$id")
                            .remove("dirty.$id")
                            .remove("name.$id")
                            .apply()

                    }
                }
                for (n in names.filter { it != tomb }) {
                    checkActive()
                    remote.checked(n)
                    remote.remove(n)
                }
                ledger.edit().putBoolean("delete.$id", true).apply()
                continue
            }
            val recordings = names.filter { it.recordingData() }
            if (recordings.size > 1)
                throw NasError("Conflicting copies of one recording. Both preserved.")
            val remoteData = recordings.singleOrNull()
            val f = file(id)
            if (f.exists()) {
                if (remoteData == null || ledger.getString("data.$id", null) != remoteData || ledger.getString("stamp.$id",null)!=app.stamp(f)) {
                    if (f.length() > MAX_SYNC_BYTES)
                        throw NasError("A recording exceeds the 16 MiB sync limit.")
                    val stamp=app.stamp(f)
                    val (bytes,extension) = app.encode(id,f)
                    if(app.stamp(f)!=stamp || main{locked(id)}) continue
                    val key = "$PREFIX$id-${bytes.digest()}" + extension
                    if (remoteData != null) {
                        verify(remoteData.endsWith(extension))
                        verify(CsvWire.equivalent(id,bytes,remote.checked(remoteData)))
                    } else if (!deleted(id)) { remote.publish(key, bytes); uploads++ }
                    if (!deleted(id)) ledger.edit().putString("data.$id", remoteData ?: key).putString("stamp.$id",stamp).apply()
                }
            } else if (remoteData != null) {
                val bytes = remote.checked(remoteData)
                checkActive()
                if(remoteData.kmData()){
                    app.installKm(id,remoteData,bytes){checkActive();main{!locked(id) && !deleted(id)}}
                    downloads++
                    ledger.edit().putString("data.$id",remoteData).putString("stamp.$id",app.stamp(f)).apply()
                }else{
                val decoded=CsvWire.decode(id,bytes)
                verify(remoteData.endsWith(decoded.extension(id)))
                val tmp=File.createTempFile("sync-",".part",f.parentFile)
                try {
                    FileOutputStream(tmp).use{ it.write(decoded.csv); it.fd.sync() }
                    checkActive()
                    main {
                        if (!locked(id) && !deleted(id) && !f.exists()) {
                            app.install(id,tmp,decoded);downloads++
                            ledger.edit().putString("data.$id", remoteData).putString("stamp.$id",app.stamp(f)).apply()
                        }
                    }
                } finally { tmp.delete() }
                }
            } else continue
            if (deleted(id)) continue
            checkActive()
            // Only an original may backfill a legacy recording. Never promote a download date.
            val suffix=if(f.isKm)".kmtime" else ".origin"
            val origin=names.filter{it.endsWith(suffix)}.minOrNull()
            val prefs=app.prefs
            if(f.exists() && !main{locked(id)} && prefs.getString("sync:"+f.name,null)==id){
                val kind=prefs.localKind(f)
                val cached=if(origin!=null || f.isKm) prefs.capture(f) else null
                val info=if(origin!=null){
                    if(cached!=null && cached.bytes().digest()==origin.hashPart())cached
                    else CaptureOrigin.decode(remote.checked(origin))
                }else if(f.isKm && (f.name.endsWith("-import.csv") || cached!=null) ||
                         !f.isKm && !f.name.startsWith("C2-Sync-")){
                    val local=if(f.isKm) cached ?: CaptureOrigin(f.lastModified(),kind,true)
                              else CaptureOrigin(Review.start(f).time,kind,kind=="USB"||kind=="CSV")
                    val data=local.bytes()
                    CaptureOrigin.decode(data)
                    remote.publish("$PREFIX$id-${data.digest()}$suffix",data)
                    local
                }else null
                if(info!=null && !deleted(id)){
                    verify(f.isKm==(info.kind=="KM003C"))
                    verify((kind=="USB")==(info.kind=="USB"))
                    if(info!=cached) prefs.edit().putString("origin:$id",info.bytes().decodeToString()).apply()
                }
            }
            checkActive()
            val title = names.filter { it.endsWith(".name") }.maxOrNull()
            val known = ledger.getString("name.$id", null)
            val (text, dirty) = main {
                val pending=ledger.getLong("dirty.$id", 0)
                (if(pending>0 || title==null) app.recordingName(id) else "") to pending
            }
            if (dirty > 0 || title == null && text.isNotEmpty()) {
                val bytes = ("title:" + text).toByteArray()
                if (bytes.size > 4096) throw NasError("Shorten the recording name to sync it.")
                val revision =
                    maxOf(
                        dirty,
                        known?.substringAfter("$PREFIX$id-")?.substringBefore('-')?.toLongOrNull()
                            ?: 0,
                        1L,
                    )
                val next =
                    "$PREFIX$id-${revision.toString().padStart(15,'0')}-${bytes.digest()}.name"
                if (title == null || next > title) {
                    remote.publish(next, bytes)
                    main {
                        if (ledger.getLong("dirty.$id", 0) == dirty)
                            ledger.edit().putString("name.$id", next).remove("dirty.$id").apply()
                    }
                    continue
                }
            }
            if (title != null && (known != title || dirty > 0)) {
                val bytes = remote.checked(title)
                verify(bytes.size <= 4096)
                val raw = bytes.decodeToString(throwOnInvalidSequence = true)
                verify(raw.startsWith("title:"))
                val newName = raw.removePrefix("title:")
                main {
                    if (!deleted(id) && !locked(id) && ledger.getLong("dirty.$id", 0) == dirty) {
                        app.setTitle(id,newName)
                        ledger.edit().putString("name.$id", title).remove("dirty.$id").apply()

                    }
                }
            }
        }
        main { progress(null) }
        if (!deferCompaction) compact(remote, indexes, archived, eligible, null, checkActive)
    }
}

internal fun revisionInterval(foreground: Boolean, recordings: Boolean, recording: Boolean): Long =
    when {
        foreground && recordings -> 5_000L
        foreground -> 30_000L
        recording -> 60_000L
        else -> 0L
    }

internal fun requiresNasSignIn(code:Int)=code in 400..499
internal fun ByteArray.hex()=joinToString(""){"%02x".format(it)}

// All deadlines use elapsed time. An edit arriving after begin() belongs to the next run.
internal class SyncSchedule(private val now:()->Long) {
    private var poll=0L
    private var retry=0L
    private var delay=5_000L
    private var local:Long?=null
    var interval=0L
        private set
    val pending get()=local!=null
    fun visibility(ms:Long){
        if(ms==interval)return
        poll=if(interval==0L || ms<interval)now() else now()+ms
        interval=ms
    }
    fun wake(){poll=now();retry=0}
    fun edit(){local=now()+3_000}
    fun waitMillis():Long?=if(interval==0L)null else
        (maxOf(retry,minOf(poll,local?:Long.MAX_VALUE))-now()).coerceAtLeast(0)
    fun begin(){local=null;poll=Long.MAX_VALUE}
    fun finish(success:Boolean){
        val t=now()
        poll=minOf(poll,t+interval)
        if(success){retry=0;delay=5_000}
        else{
            retry=t+delay
            delay=minOf(delay*2,300_000)
            poll=retry
        }
    }
}
