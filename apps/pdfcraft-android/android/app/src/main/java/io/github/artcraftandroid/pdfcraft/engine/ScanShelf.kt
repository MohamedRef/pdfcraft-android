package io.github.artcraftandroid.pdfcraft.engine

import org.json.JSONObject
import java.io.File

/**
 * Where a scanned document sits (#1069): its folder (a [DocCategory] id, #560) and whether it is
 * synced. [sync] null follows "Sync new scans". [syncedFolder]/[syncedName]/[syncedAt] say where
 * its copy was last written and from which draft time, so an unchanged scan is not written again
 * and a renamed or moved one has its old copy removed.
 */
data class ScanPlace(
    val folder: String? = null,
    val sync: Boolean? = null,
    val syncedFolder: String? = null,
    val syncedName: String? = null,
    val syncedAt: Long = 0,
)

/** The scanner's folders and sync choices; scan drafts' ids are never given out twice (#1011). */
data class ScanShelfData(
    val places: Map<Long, ScanPlace> = emptyMap(),
    /** Whether a scan with no choice of its own is synced. */
    val syncNew: Boolean = true,
    /** When the last sync finished, and how many copies failed in it. */
    val lastSync: Long = 0,
    val lastFailed: Int = 0,
    /**
     * The sync folder (the picked tree's address) that the places' synced copies are in; null
     * before any copy was recorded with it. Copies recorded for another folder are not ours there.
     */
    val syncRoot: String? = null,
) {
    fun place(id: Long): ScanPlace = places[id] ?: ScanPlace()
    fun folderOf(id: Long): String? = places[id]?.folder
    fun syncs(id: Long): Boolean = places[id]?.sync ?: syncNew

    fun withPlace(id: Long, f: (ScanPlace) -> ScanPlace): ScanShelfData {
        val p = f(place(id))
        return copy(places = if (p == ScanPlace()) places - id else places + (id to p))
    }

    /**
     * The shelf once [tree] is picked as the sync folder; [previous] is the folder sync used
     * until now, if it is still on. The same folder picked again (sync turned off and on) keeps
     * which files are our copies, so none is taken for someone else's and written again as
     * "Name (1).pdf"; every copy is still written again once. Another folder holds none of them.
     */
    fun forFolder(tree: String, previous: String?): ScanShelfData {
        val same = (syncRoot ?: previous) == tree
        val written = places.mapValues { (_, p) ->
            if (same) p.copy(syncedAt = 0) else p.copy(syncedFolder = null, syncedName = null, syncedAt = 0)
        }
        return copy(places = written, lastSync = 0, lastFailed = 0, syncRoot = tree)
    }

    /**
     * The shelf with [copy] recorded as written into [tree]. Nothing changes when the shelf now
     * belongs to another folder: a sync that was still writing into the old folder after a new one
     * was picked must not mark its copies as being in the new one.
     */
    fun recorded(tree: String, copy: ScanCopy): ScanShelfData {
        if (syncRoot != null && syncRoot != tree) return this
        return withPlace(copy.id) { it.copy(syncedFolder = copy.folder, syncedName = copy.name, syncedAt = copy.updated) }
            .copy(syncRoot = tree)
    }

    /** Folders that no longer exist (a category was deleted) fall back to none. */
    fun forgetFolder(id: String): ScanShelfData =
        copy(places = places.mapValues { (_, p) -> if (p.folder == id) p.copy(folder = null) else p })

    fun toJson(): JSONObject = JSONObject().apply {
        put("syncNew", syncNew)
        put("lastSync", lastSync)
        put("lastFailed", lastFailed)
        syncRoot?.let { put("syncRoot", it) }
        put("places", JSONObject().apply {
            for ((id, p) in places) put(id.toString(), JSONObject().apply {
                p.folder?.let { put("folder", it) }
                p.sync?.let { put("sync", it) }
                p.syncedFolder?.let { put("syncedFolder", it) }
                p.syncedName?.let { put("syncedName", it) }
                if (p.syncedAt != 0L) put("syncedAt", p.syncedAt)
            })
        })
    }

    companion object {
        fun fromJson(o: JSONObject): ScanShelfData {
            val places = HashMap<Long, ScanPlace>()
            o.optJSONObject("places")?.let { ps ->
                for (k in ps.keys()) {
                    val id = k.toLongOrNull() ?: continue
                    val p = ps.optJSONObject(k) ?: continue
                    places[id] = ScanPlace(
                        folder = p.optString("folder").takeIf { p.has("folder") && it.isNotEmpty() },
                        sync = if (p.has("sync")) p.optBoolean("sync") else null,
                        syncedFolder = if (p.has("syncedFolder")) p.optString("syncedFolder") else null,
                        syncedName = p.optString("syncedName").takeIf { p.has("syncedName") && it.isNotEmpty() },
                        syncedAt = p.optLong("syncedAt", 0),
                    )
                }
            }
            return ScanShelfData(
                places, o.optBoolean("syncNew", true), o.optLong("lastSync", 0), o.optInt("lastFailed", 0),
                o.optString("syncRoot").takeIf { o.has("syncRoot") && it.isNotEmpty() },
            )
        }
    }
}

/** A scan draft as sync sees it. */
data class ScanDraft(val id: Long, val title: String, val updated: Long, val pages: Int)

/** One copy to write: draft [id] as [name] in [folder] ("" = the picked folder itself). */
data class ScanCopy(val id: Long, val folder: String, val name: String, val updated: Long)

/**
 * A sync's work: old copies of renamed or moved scans to remove first (never a name another scan
 * is written as now), then the copies to write.
 */
data class ScanSyncPlan(val removals: List<Pair<String, String>>, val copies: List<ScanCopy>)

/** What a sync writes (#1069). Pure: no I/O. */
object ScanSync {
    /**
     * The copies to write now. [folderName] gives a folder id's name on disk (null when the
     * folder is gone: the scan goes in the picked folder itself). A scan is written when it is
     * synced, has pages, and changed, was renamed or moved since its last copy. Two scans with
     * the same title in one folder get the newer's number after the name, so neither overwrites
     * the other. A name already in the folder that no scan's copy holds is someone else's file
     * and is never written over: the next number is used. [existing] lists a folder's file names
     * (lower case); it is asked only when a name is not already one of our copies.
     */
    fun plan(
        drafts: List<ScanDraft>, data: ScanShelfData, folderName: (String) -> String?,
        existing: (String) -> Set<String> = { emptySet() },
    ): ScanSyncPlan {
        val wanted = drafts.filter { it.pages > 0 && data.syncs(it.id) }
        // only scans synced now own their copies: a deleted or unsynced scan's copy is left alone
        val owned = wanted.mapNotNull { d -> data.place(d.id).let { p -> p.syncedName?.let { (p.syncedFolder ?: "") to it.lowercase() } } }.toSet()
        val target = HashMap<Long, Pair<String, String>>()
        val used = HashSet<Pair<String, String>>()
        // the oldest keeps the plain name: the copy people already have stays where it is. Names
        // come from one set for every scan, so "A" twice and "A (1)" never share a file.
        for (d in wanted.sortedBy { it.id }) {
            val folder = data.folderOf(d.id)?.let(folderName)?.let(BackupNames::base) ?: ""
            val base = BackupNames.base(d.title.ifBlank { "Scan" })
            var i = 0
            while (true) {
                val name = if (i == 0) "$base.pdf" else "$base ($i).pdf"
                val k = folder to name.lowercase()
                i++
                if (k in used) continue
                if (k !in owned && k.second in existing(folder)) continue
                used += k
                target[d.id] = folder to name
                break
            }
        }
        val taken = target.values.map { (f, n) -> f to n.lowercase() }.toSet()
        val removals = ArrayList<Pair<String, String>>()
        val copies = wanted.mapNotNull { d ->
            val (folder, name) = target.getValue(d.id)
            val p = data.place(d.id)
            val moved = p.syncedName != name || p.syncedFolder != folder
            if (moved && p.syncedName != null) {
                val old = (p.syncedFolder ?: "") to p.syncedName
                if ((old.first to old.second.lowercase()) !in taken) removals += old
            }
            if (!moved && p.syncedAt >= d.updated) null else ScanCopy(d.id, folder, name, d.updated)
        }
        return ScanSyncPlan(removals.distinct(), copies)
    }
}

/** The scanner shelf's file in the app's own storage. */
class ScanShelfStore(private val file: File) {
    @Synchronized fun load(): ScanShelfData =
        runCatching { ScanShelfData.fromJson(JSONObject(file.readText())) }.getOrDefault(ScanShelfData())

    @Synchronized fun update(f: (ScanShelfData) -> ScanShelfData): ScanShelfData {
        val next = f(load())
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(next.toJson().toString())
        if (!tmp.renameTo(file)) { file.writeText(next.toJson().toString()); tmp.delete() }
        return next
    }
}
