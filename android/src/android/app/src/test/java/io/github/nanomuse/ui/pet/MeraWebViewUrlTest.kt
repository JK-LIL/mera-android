package io.github.nanomuse.ui.pet

import io.github.nanomuse.ui.avatar.MERA_AVATAR_URL
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The WebView fallback explicitly asks for the WebGL2 path and its prebuilt expression atlases;
 * the small avatar embed keeps its independent SVG renderer. Both must stay local assets with
 * the intended theme.
 */
class MeraWebViewUrlTest {
    private fun query(url: String): Map<String, String> {
        val uri = URI(url)
        assertEquals("file", uri.scheme)
        assertEquals("/android_asset/mera/mera.html", uri.path)
        return uri.rawQuery.split("&").associate { pair ->
            pair.substringBefore('=') to pair.substringAfter('=')
        }
    }

    @Test fun `pet page asks for the GPU renderer and prebuilt atlases in both themes`() {
        for ((dark, theme) in listOf(false to "light", true to "dark")) {
            val params = query(meraPetUrl(dark))
            assertEquals("pet", params["embed"])
            assertEquals(theme, params["theme"])
            assertEquals("gpu", params["renderer"])
            assertEquals("prebuilt", params["gpuAtlas"])
            assertEquals(4, params.size)
        }
    }

    @Test fun `avatar keeps its independent SVG renderer`() {
        val params = query(MERA_AVATAR_URL)
        assertEquals("avatar", params["embed"])
        assertEquals("svg", params["renderer"])
        assertEquals(2, params.size)
    }

    @Test fun `prebuilt atlas script stays inside the local pet asset policy`() {
        assertTrue(isLocalPetAsset("file:///android_asset/mera/gpu-atlas-prebuilt.js"))
    }

    @Test fun `pet page blocks remote and unrelated local assets`() {
        val outsideAssets = "/data/data/io.github.jklil.mpet/files/gpu-atlas-prebuilt.js"
        assertFalse(isLocalPetAsset("https://example.com/gpu-atlas-prebuilt.js"))
        assertFalse(isLocalPetAsset("file:///android_asset/other/gpu-atlas-prebuilt.js"))
        assertFalse(isLocalPetAsset("file://$outsideAssets"))
    }
}
