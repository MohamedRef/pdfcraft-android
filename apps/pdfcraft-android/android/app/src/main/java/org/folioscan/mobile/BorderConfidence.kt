package org.folioscan.mobile

import io.github.artcraftandroid.pdfcraft.core.folioBorderMask
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Keep the forward pass's planar float data in bulk across the native boundary. */
internal object BorderConfidence {
    @JvmStatic fun resize(probabilities: FloatArray, side: Int, width: Int, height: Int, channel: Int): ByteArray {
        val bytes = ByteArray(Math.multiplyExact(probabilities.size, Float.SIZE_BYTES))
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().put(probabilities)
        return folioBorderMask(bytes, side, width, height, channel)
    }
}
