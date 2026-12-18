// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.ui.pet

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES30
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the packaged JNI library and Android WebP decoder on a device, without opening a chat. */
@RunWith(AndroidJUnit4::class)
class MeraNativeInstrumentedTest {
    private val width = 384
    private val height = 640

    @Test
    fun drawAndRecreateOnNewEglContext() {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        assertTrue(display != EGL14.EGL_NO_DISPLAY)
        val version = IntArray(2)
        assertTrue(EGL14.eglInitialize(display, version, 0, version, 1))
        try {
            val configAttrs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, 0x40, // EGL_OPENGL_ES3_BIT_KHR
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            assertTrue(EGL14.eglChooseConfig(display, configAttrs, 0, configs, 0, 1, count, 0))
            val config = checkNotNull(configs[0])
            val surfaceAttrs = intArrayOf(EGL14.EGL_WIDTH, width, EGL14.EGL_HEIGHT, height, EGL14.EGL_NONE)
            val contextAttrs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
            repeat(2) {
                val ctx = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, contextAttrs, 0)
                assertTrue(ctx != EGL14.EGL_NO_CONTEXT)
                val surface = EGL14.eglCreatePbufferSurface(display, config, surfaceAttrs, 0)
                try {
                    assertTrue(surface != EGL14.EGL_NO_SURFACE)
                    assertTrue(EGL14.eglMakeCurrent(display, surface, surface, ctx))
                    drawSession()
                } finally {
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                    EGL14.eglDestroyContext(display, ctx)
                }
            }
        } finally {
            EGL14.eglTerminate(display)
        }
    }

    private fun drawSession() {
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        val handle = MeraNative.create()
        assertTrue(handle != 0L)
        try {
            val metrics = LongArray(4)
            val start = 1_000_000_000L
            MeraNative.resize(handle, width, height, 1f)
            assertFalse(MeraNative.draw(handle, start, metrics))
            val names = MeraNative.textureNames(handle)
            assertEquals(15, names.distinct().size)
            val options = BitmapFactory.Options().apply {
                inScaled = false
                inPremultiplied = true
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            for ((index, name) in names.withIndex()) {
                val image = assets.open(name).use { checkNotNull(BitmapFactory.decodeStream(it, null, options)) }
                try {
                    assertTrue(name, MeraNative.upload(handle, index, image))
                    assertFalse(MeraNative.upload(handle, index, image))
                } finally {
                    image.recycle()
                }
            }
            assertTrue(MeraNative.draw(handle, start, metrics))
            assertEquals(12L, metrics[3])
            val pixels = ByteBuffer.allocateDirect(width * height * 4)
            GLES30.glReadPixels(0, 0, width, height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
            assertEquals(0, pixels.get(3).toInt() and 255)
            val opaque = (3 until pixels.capacity() step 4).count { (pixels.get(it).toInt() and 255) > 240 }
            assertTrue("Expected an opaque pet and transparent margins, got $opaque", opaque in 15000..150000)
            MeraNative.touch(handle, 0, 145f, 245f, start + 1L)
            MeraNative.touch(handle, 2, 159f, 257f, start + 7_000_000L)
            assertTrue(MeraNative.draw(handle, start + 9_000_000L, metrics))
            assertTrue(metrics[2] in 1L..2L)
            MeraNative.touch(handle, 1, 159f, 257f, start + 10_000_000L)
            assertTrue(MeraNative.draw(handle, start + 25_000_000L, metrics))
            assertEquals(GLES30.GL_NO_ERROR, GLES30.glGetError())
        } finally {
            MeraNative.destroy(handle)
        }
    }
}
