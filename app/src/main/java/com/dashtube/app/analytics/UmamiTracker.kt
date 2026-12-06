/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.dashtube.app.analytics

import android.content.Context

/**
 * Telemetry disabled — DashTube sends zero analytics or external tracking requests.
 */
@Suppress("UNUSED_PARAMETER")
class UmamiTracker(context: Context) {
    fun trackEvent(eventName: String, eventData: Map<String, String>? = null) = Unit
}
