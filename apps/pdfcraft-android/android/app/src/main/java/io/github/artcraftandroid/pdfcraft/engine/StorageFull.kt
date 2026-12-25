package io.github.artcraftandroid.pdfcraft.engine

/**
 * Whether this failure, or one behind it, is the phone running out of room (#1246): the system
 * says `ENOSPC (No space left on device)`, the engine `No space left on device (os error 28)`.
 */
internal fun Throwable.isStorageFull(): Boolean =
    generateSequence(this) { it.cause.takeIf { c -> c !== it } }.take(8).any { e ->
        val m = e.message.orEmpty()
        "ENOSPC" in m || "No space left on device" in m
    }
