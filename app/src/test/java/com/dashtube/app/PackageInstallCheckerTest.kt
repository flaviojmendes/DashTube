package com.dashtube.app

import android.content.pm.PackageManager
import com.dashtube.app.util.PackageInstallChecker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PackageInstallCheckerTest {

    @Test
    fun isPackageInstalled_returnsTrueWhenPackageExists() {
        val result = PackageInstallChecker.isPackageInstalled("com.dashtube.app") {
            Any()
        }
        assertTrue(result)
    }

    @Test
    fun isPackageInstalled_returnsFalseWhenNameNotFoundExceptionThrown() {
        val result = PackageInstallChecker.isPackageInstalled("com.dashtube.app") {
            throw PackageManager.NameNotFoundException()
        }
        assertFalse(result)
    }

    @Test
    fun isPackageInstalled_returnsFalseWhenLookupReturnsNullOrBlankPackageName() {
        assertFalse(PackageInstallChecker.isPackageInstalled("com.dashtube.app") { null })
        assertFalse(PackageInstallChecker.isPackageInstalled("   ") { Any() })
    }
}
