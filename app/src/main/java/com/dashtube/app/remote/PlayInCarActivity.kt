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

package com.dashtube.app.remote

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.dashtube.app.R
import com.dashtube.app.car.CarPlaybackBridge

/**
 * Zero-friction share receiver ("Play in Car") allowing the user to tap Share inside the official
 * YouTube app (or any browser) on their phone and immediately play the video on the Android Auto
 * car display via [CarPlaybackBridge].
 */
class PlayInCarActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIntent(intent)
        finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
        finish()
    }

    private fun handleIntent(intent: Intent?) {
        val rawUrl = extractSharedUrl(intent)
        val castUrl = rawUrl?.let { CarPlaybackBridge.playVideoOnCar(it) }
        if (castUrl == null) {
            Toast.makeText(this, R.string.play_in_car_invalid, Toast.LENGTH_SHORT).show()
            return
        }
        val msgRes = if (CarPlaybackBridge.isCarSessionActive.value) {
            R.string.play_in_car_sent
        } else {
            R.string.play_in_car_queued
        }
        Toast.makeText(this, msgRes, Toast.LENGTH_SHORT).show()
    }

    private fun extractSharedUrl(intent: Intent?): String? {
        if (intent == null) return null
        if (intent.action == Intent.ACTION_SEND) {
            CarPlaybackBridge.extractFirstHttpUrl(intent.getStringExtra(Intent.EXTRA_TEXT))?.let { return it }
            CarPlaybackBridge.extractFirstHttpUrl(intent.getStringExtra(Intent.EXTRA_SUBJECT))?.let { return it }
        }
        val data = intent.data?.toString()
        return CarPlaybackBridge.extractFirstHttpUrl(data)
    }
}
