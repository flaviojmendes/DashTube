/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.dashtube.app

import com.dashtube.app.ui.compose.screens.version.VersionFetcher
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionFetcherTest {

    @Test
    fun detectsNewerSemanticVersions() {
        assertTrue(VersionFetcher.isNewerVersion("v1.0.1", "1.0.0"))
        assertTrue(VersionFetcher.isNewerVersion("v1.1.0", "1.0.9"))
        assertTrue(VersionFetcher.isNewerVersion("2.0", "1.9.9"))
    }

    @Test
    fun ignoresSameOrOlderVersions() {
        assertFalse(VersionFetcher.isNewerVersion("v1.0.0", "1.0.0"))
        assertFalse(VersionFetcher.isNewerVersion("v1.0", "1.0.0"))
        assertFalse(VersionFetcher.isNewerVersion("v0.9.9", "1.0.0"))
    }
}
