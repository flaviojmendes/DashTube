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

package com.dashtube.app.util

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Display
import com.dashtube.app.R

/**
 * Helpers for resolving car / secondary display contexts, preserving display association
 * across configuration wrapping and WebView warmup, unwrapping Activity instances from
 * wrapped contexts, and launching activities safely on the active display under Android 15–17.
 */
object DisplayContextHelper {

    private const val TAG = "DisplayContextHelper"
    private const val MAX_CONTEXT_UNWRAP_DEPTH = 16

    /**
     * Unwraps nested [ContextWrapper] layers to locate the underlying [Activity], if any.
     */
    fun findActivity(context: Context?): Activity? {
        var current = context
        var depth = 0
        while (current != null && depth < MAX_CONTEXT_UNWRAP_DEPTH) {
            if (current is Activity) return current
            current = if (current is ContextWrapper) current.baseContext else null
            depth++
        }
        return null
    }

    /**
     * Resolves the [Display] associated with [context], safely handling non-display contexts
     * (such as Application contexts) by falling back to the default display.
     */
    fun resolveDisplay(context: Context): Display? {
        val attachedDisplay = runCatching { context.display }.getOrNull()
        if (attachedDisplay != null) {
            return attachedDisplay
        }
        val displayManager = context.getSystemService(DisplayManager::class.java)
        return displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
    }

    /**
     * Returns the display ID associated with [context], or [Display.DEFAULT_DISPLAY] if unknown.
     */
    fun getDisplayId(context: Context): Int {
        return resolveDisplay(context)?.displayId ?: Display.DEFAULT_DISPLAY
    }

    /**
     * Returns true when [context] is attached to a secondary display (such as an Android Auto
     * projected head-unit display) rather than the phone's built-in screen.
     */
    fun isCarOrSecondaryDisplay(context: Context): Boolean {
        val displayId = resolveDisplay(context)?.displayId ?: return false
        return isSecondaryDisplayId(displayId)
    }

    internal fun isSecondaryDisplayId(displayId: Int): Boolean {
        return displayId != Display.DEFAULT_DISPLAY && displayId != Display.INVALID_DISPLAY
    }

    /**
     * Creates a [Context] explicitly anchored to the active car/display via [Context.createDisplayContext],
     * avoiding phone-default [Context.getApplicationContext] bindings during WebView initialization
     * and warmup on secondary displays.
     */
    fun createCarDisplayContext(context: Context): Context {
        val display = resolveDisplay(context) ?: return context
        return runCatching {
            context.createDisplayContext(display)
        }.getOrElse {
            Log.w(TAG, "createDisplayContext failed for displayId=${display.displayId}: ${it.message}")
            context
        }
    }

    /**
     * Creates a scaled configuration [Context] while preserving explicit display anchoring when
     * [base] is bound to a display.
     */
    fun createDisplayAnchoredConfigurationContext(base: Context, config: Configuration): Context {
        val display = runCatching { base.display }.getOrNull()
        if (display != null) {
            val anchored = runCatching {
                base.createDisplayContext(display).createConfigurationContext(config)
            }.getOrNull()
            if (anchored != null) {
                return anchored
            }
        }
        return base.createConfigurationContext(config)
    }

    /**
     * Returns a display-consistent UI [Context] suitable for constructing a [android.webkit.WebView].
     *
     * When [context] is already an [Activity] attached to a valid display, it already carries both
     * the car display association (from [Activity.attachBaseContext]) and the Activity window token
     * required for HTML `<select>` dialogs, Autofill, and IMEs. When [context] is not an Activity
     * or lacks a display association, this explicitly builds a themed [Context.createDisplayContext]
     * wrapper so isolated WebView renderers never bind to the phone's Application context.
     */
    fun resolveWebViewContext(context: Context): Context {
        val activity = findActivity(context)
        if (activity != null) {
            val activityDisplay = runCatching { activity.display }.getOrNull()
            if (activityDisplay != null) {
                return context
            }
        }
        val displayContext = createCarDisplayContext(context)
        return ContextThemeWrapper(displayContext, R.style.Theme_DashTube)
    }

    /**
     * Launches [intent] targeting the caller's current display (preserving Android Auto secondary
     * display placement for internal activities) while guarding against Android 17 Background
     * Activity Launch (BAL) [SecurityException]s.
     */
    fun launchActivityOnCurrentDisplay(context: Context, intent: Intent): Boolean {
        val displayId = getDisplayId(context)
        val launchIntent = Intent(intent)
        if (findActivity(context) == null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val options = runCatching {
            ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle()
        }.getOrNull()

        return runCatching {
            if (options != null) {
                context.startActivity(launchIntent, options)
            } else {
                context.startActivity(launchIntent)
            }
            true
        }.onFailure { error ->
            Log.w(TAG, "Failed to launch activity on displayId=$displayId: ${error.message}")
        }.getOrDefault(false)
    }

    /**
     * Launches an external [intent] (e.g., `ACTION_VIEW` for downloads or links) while catching
     * Android 17 Background Activity Launch (BAL) [SecurityException]s and missing handlers.
     * Deliberately does not pin external apps to the restricted Android Auto virtual display.
     */
    fun launchExternalIntentSafely(context: Context, intent: Intent): Boolean {
        val launchIntent = Intent(intent).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(launchIntent)
            true
        }.onFailure { error ->
            Log.w(TAG, "External activity launch blocked or unavailable: ${error.message}")
        }.getOrDefault(false)
    }
}
