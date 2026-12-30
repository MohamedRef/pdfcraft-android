package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import android.os.Bundle
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.UUID

/**
 * Keeps an activity's saved state small. Android passes it through a buffer of about 1 MB shared by
 * the whole app and closes the app when it does not fit. Batch Edit saves every page's marks and
 * recognized text, so a scan of a few dense pages went past it on leaving the app. Texts over
 * [LIMIT] characters in all go to a file in the cache, and the state only names it.
 */
internal object StateTexts {
    const val LIMIT = 50_000
    private const val STAMP = "textsInFile"

    /** [state] with its texts moved to a file when they are long; unchanged when they are short or can't be written. */
    @JvmStatic
    fun slim(context: Context, name: String, state: Bundle): Bundle {
        val texts = LinkedHashMap<String, Array<String?>>()
        val lists = HashSet<String>()
        for (key in state.keySet().toList()) {
            @Suppress("DEPRECATION")
            when (val value = state.get(key)) {
                is String -> texts[key] = arrayOf(value)
                is Array<*> -> if (value.all { it == null || it is String }) {
                    texts[key] = Array(value.size) { value[it] as String? }
                    lists += key
                }
            }
        }
        val length = texts.values.sumOf { list -> list.sumOf { (it?.length ?: 0).toLong() } }
        if (length <= LIMIT) return state
        val stamp = UUID.randomUUID().toString()
        val target = file(context, name)
        try {
            DataOutputStream(target.outputStream().buffered()).use { out ->
                out.writeUTF(stamp)
                out.writeInt(texts.size)
                for ((key, list) in texts) {
                    out.writeUTF(key)
                    out.writeBoolean(key in lists)
                    out.writeInt(list.size)
                    for (text in list) {
                        val bytes = text?.toByteArray()
                        out.writeInt(bytes?.size ?: -1)
                        if (bytes != null) out.write(bytes)
                    }
                }
            }
        } catch (e: java.io.IOException) {
            target.delete()
            android.util.Log.w("PdfCraftScan", "Editing state not moved to a file", e)
            return state
        }
        val slim = Bundle(state)
        for (key in texts.keys) slim.remove(key)
        slim.putString(STAMP, stamp)
        Diag.event(DiagArea.Scan, "editing_state_in_file", "state" to name, "chars" to length)
        return slim
    }

    /** The state [slim] was given; null when its file is gone or belongs to a later state. */
    @JvmStatic
    fun fill(context: Context, name: String, state: Bundle?): Bundle? {
        val stamp = state?.getString(STAMP) ?: return state
        return try {
            DataInputStream(file(context, name).inputStream().buffered()).use { input ->
                if (input.readUTF() != stamp) return null
                val full = Bundle(state)
                full.remove(STAMP)
                repeat(input.readInt()) {
                    val key = input.readUTF()
                    val isList = input.readBoolean()
                    val list = Array(input.readInt()) {
                        val size = input.readInt()
                        if (size < 0) null else ByteArray(size).also(input::readFully).decodeToString()
                    }
                    if (isList) full.putStringArray(key, list) else full.putString(key, list[0])
                }
                full
            }
        } catch (e: java.io.IOException) {
            android.util.Log.w("PdfCraftScan", "Editing state's file unreadable", e)
            null
        }
    }

    private fun file(context: Context, name: String) = File(context.cacheDir, "scan-state-$name.bin")
}
