package io.github.nanomuse.ui.pet

import android.graphics.Bitmap
import androidx.annotation.Keep

/**
 * The JNI surface of the offline Mera renderer. Every method must be called on the thread that
 * owns the current EGL/GLES 3 context; the host in [MeraNativePetView] enforces that rule.
 * The object is kept in release builds so R8 cannot rename the native entry points.
 */
@Keep
internal object MeraNative {
    init {
        System.loadLibrary("mera_engine")
    }

    external fun create(): Long

    /** AssetManager-relative paths in upload order. */
    external fun textureNames(handle: Long): Array<String>

    external fun upload(handle: Long, index: Int, bitmap: Bitmap): Boolean

    external fun resize(handle: Long, width: Int, height: Int, density: Float)

    external fun touch(handle: Long, action: Int, x: Float, y: Float, timeNanos: Long)

    external fun draw(handle: Long, timeNanos: Long, metrics: LongArray): Boolean

    external fun destroy(handle: Long)
}
