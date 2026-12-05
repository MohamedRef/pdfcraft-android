package org.folioscan.mobile

import android.content.Context
import android.content.res.AssetManager
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest

/** Selects imported asset files for scanner inference and retains packaged comparison assets as fallback. */
internal object ScanModelAssets {
    data class Source(val assets: AssetManager, val path: String, val file: File?) {
        fun read(): ByteArray? {
            if (file != null) return file.readBytes()
            return try {
                assets.open(path).use { it.readBytes() }
            } catch (_: FileNotFoundException) {
                null
            }
        }
    }

    private data class Selection(val stored: String?, val enabled: Boolean)
    @Volatile private var selection: Selection? = null

    @JvmStatic fun enableImported(context: Context): Boolean {
        val stored = context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)
        selection?.takeIf { it.stored == stored }?.let { return it.enabled }
        return ScanLab.decode(stored).useImportedScanPack.also { selection = Selection(stored, it) }
    }

    @JvmStatic
    fun source(context: Context, path: String): Source {
        val app = context.applicationContext ?: context
        return Source(app.assets, path, if (enableImported(app)) LocalScanPack.file(app, path) else null)
    }

    data class Route(val packSource: String, val packRevision: String?) {
        val learned get() = packSource != "portable"
    }

    @JvmStatic fun route(context: Context): Route {
        val revision = LearnedCorners.importedPackVersion(context)
        if (revision != null) return Route("imported", revision)
        return Route(if (LearnedCorners.embeddedAvailable(context)) "embedded" else "portable", null)
    }

    /** The importer pins all contents; reinstalling the same pack can reuse its rendered results. */
    @JvmStatic fun renderRecipe(context: Context): String =
        LearnedCorners.importedPackVersion(context)?.let { "|imported-scanner-pack-$it" }.orEmpty() +
            MagicProFinishOption.recipe(context)

    /** Memoizes within one source. Installing a pack changes the source even after a cached miss. */
    class Graph<T : Any>(private val name: String, private val sha: String, private val create: (ByteArray) -> T) {
        private val path = "pro-graphs/$name.onnx"
        private var checked: Source? = null
        private var loaded: T? = null

        @Synchronized
        fun get(context: Context): T? {
            val source = source(context, path)
            if (checked == source) return loaded
            val model = source.read()?.let { data ->
                val digest = MessageDigest.getInstance("SHA-256").digest(data)
                    .joinToString("") { "%02x".format(it) }
                check(digest == sha) { "Unrecognized local scanner graph: $path" }
                create(data).also {
                    val revision = source.file?.parentFile?.parentFile?.name
                    Diag.event(DiagArea.Scan, "scanner_graph_loaded", "graph" to name,
                        "pack_source" to (if (revision != null) "imported" else "embedded"),
                        "pack_revision" to revision)
                }
            }
            // An unexpected read or constructor failure must remain retryable.
            loaded = model
            checked = source
            return model
        }
    }
}
