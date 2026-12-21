package io.github.nanomuse.ui.avatar

import android.os.Build
import android.view.View
import android.webkit.WebView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the real WebViews touched by the local Android 16 care-scene workaround. */
@RunWith(AndroidJUnit4::class)
class MeraCareSceneLayerInstrumentedTest {
    private class ResumedOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
        fun resume() { registry.currentState = Lifecycle.State.RESUMED }
    }

    @Test fun careWebViewFactoryUsesSoftwareOnlyOnAndroid16() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val holder = MeraCareSceneHolder("", "", {})
        var layer = -1
        instrumentation.runOnMainSync {
            val owner = ResumedOwner().also { it.resume() }
            val view = createMeraCareSceneWebView(instrumentation.targetContext, owner, holder)
            try {
                layer = view.layerType
            } finally {
                holder.dispose(owner)
            }
        }
        val expected = if (Build.VERSION.SDK_INT == 36) View.LAYER_TYPE_SOFTWARE else View.LAYER_TYPE_NONE
        assertEquals(expected, layer)
    }

    @Test fun sharedSettingsAndOtherApiLevelsLeaveWebViewLayerAlone() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var shared = -1
        var after36 = -1
        var after35 = -1
        var after37 = -1
        instrumentation.runOnMainSync {
            val view = WebView(instrumentation.targetContext)
            try {
                applyMeraAvatarWebViewSettings(view)
                shared = view.layerType
                applyMeraCareSceneLayer(view, 36)
                after36 = view.layerType
                applyMeraCareSceneLayer(view, 35)
                after35 = view.layerType
                applyMeraCareSceneLayer(view, 37)
                after37 = view.layerType
            } finally {
                view.destroy()
            }
        }
        assertEquals(View.LAYER_TYPE_NONE, shared)
        assertEquals(View.LAYER_TYPE_SOFTWARE, after36)
        assertEquals(View.LAYER_TYPE_SOFTWARE, after35)
        assertEquals(View.LAYER_TYPE_SOFTWARE, after37)
    }
}
