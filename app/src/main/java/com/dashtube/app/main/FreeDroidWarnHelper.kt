/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.dashtube.app.main

import android.app.Activity

/**
 * No-op stub — external warning popups removed for a clean standalone experience.
 */
@Suppress("UNUSED_PARAMETER")
object FreeDroidWarnHelper {
    fun checkAndShow(
        activity: Activity,
        errorColor: Int,
        onNavigate: (String) -> Unit
    ) = Unit
}
