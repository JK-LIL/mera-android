package io.github.nanomuse.ui.pet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeraNativePolicyTest {
    @Test fun `a panel is asked for its highest rate only when it exceeds 60 Hz`() {
        assertNull(meraHighRefreshRate(emptyList()))
        assertNull(
            meraHighRefreshRate(
                listOf(MeraRefreshMode(60f), MeraRefreshMode(59.94f))
            )
        )
        val highest = meraHighRefreshRate(
            listOf(MeraRefreshMode(60f), MeraRefreshMode(120f), MeraRefreshMode(90f))
        )
        assertEquals(120f, highest ?: 0f, 0f)
    }

    @Test fun `native texture paths allow the mera native webp tree`() {
        assertTrue(meraTextureAssetPathAllowed("mera/native/atlas-0.webp"))
        assertTrue(meraTextureAssetPathAllowed("mera/native/part-face.webp"))
        assertTrue(meraTextureAssetPathAllowed("mera/native/shadow.png"))
    }

    @Test fun `native texture paths reject absolute, empty and traversing names`() {
        assertFalse(meraTextureAssetPathAllowed(""))
        assertFalse(meraTextureAssetPathAllowed("/mera/native/atlas-0.webp"))
        assertFalse(meraTextureAssetPathAllowed("\\mera\\native\\atlas-0.webp"))
        assertFalse(meraTextureAssetPathAllowed("mera//native/atlas-0.webp"))
        assertFalse(meraTextureAssetPathAllowed("mera/native/"))
        assertFalse(meraTextureAssetPathAllowed("mera/./native/atlas-0.webp"))
        assertFalse(meraTextureAssetPathAllowed("mera/../secret.webp"))
    }
}
