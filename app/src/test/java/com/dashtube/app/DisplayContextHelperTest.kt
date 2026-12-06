/*
 * Copyright (C) 2025 AABrowser Contributors (https://github.com/kododake/AABrowser)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://gnu.org>.
 */

package com.dashtube.app

import android.view.Display
import com.dashtube.app.util.DisplayContextHelper
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayContextHelperTest {

    @Test
    fun defaultDisplayIsNotSecondary() {
        assertFalse(DisplayContextHelper.isSecondaryDisplayId(Display.DEFAULT_DISPLAY))
    }

    @Test
    fun invalidDisplayIsNotSecondary() {
        assertFalse(DisplayContextHelper.isSecondaryDisplayId(Display.INVALID_DISPLAY))
    }

    @Test
    fun positiveNonDefaultDisplayIsSecondary() {
        assertTrue(DisplayContextHelper.isSecondaryDisplayId(2))
        assertTrue(DisplayContextHelper.isSecondaryDisplayId(10))
    }

    @Test
    fun findActivityReturnsNullForNullContext() {
        assertNull(DisplayContextHelper.findActivity(null))
    }
}
