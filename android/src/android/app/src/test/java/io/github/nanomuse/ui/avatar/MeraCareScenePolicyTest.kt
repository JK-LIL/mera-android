package io.github.nanomuse.ui.avatar

import android.os.Build
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The local software layer is reserved for Android 16's cup-bearing care scene WebView. */
class MeraCareScenePolicyTest {
    @Test fun `only Android 16 selects the software layer`() {
        for (sdk in 26..34) assertFalse("SDK $sdk", meraCareSceneUsesSoftwareLayer(sdk))
        assertFalse("SDK 35", meraCareSceneUsesSoftwareLayer(35))
        assertTrue(
            "Android 16 (API ${Build.VERSION_CODES.BAKLAVA})",
            meraCareSceneUsesSoftwareLayer(Build.VERSION_CODES.BAKLAVA),
        )
        assertFalse("SDK 37", meraCareSceneUsesSoftwareLayer(37))
        for (sdk in 38..40) assertFalse("SDK $sdk", meraCareSceneUsesSoftwareLayer(sdk))
    }
}
