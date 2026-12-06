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

package com.dashtube.app.service

import android.app.ActivityOptions
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import android.view.Display
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.dashtube.app.R
import com.dashtube.app.remote.PhoneRemoteActivity

/**
 * Foreground service keeping the DashTube process and active WebView projection alive on
 * Android 15–17 when the phone screen locks while the browser is running on an Android Auto
 * head unit.
 *
 * Uses [ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK], which requires only normal
 * install-time permissions (`FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_MEDIA_PLAYBACK`) and
 * avoids the runtime MediaProjection consent token or hardware-permission failures of other FGS
 * types on Android 14–17.
 */
class CarProjectionForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        ensureNotificationChannel()
        val notification = buildNotification()
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } catch (e: ForegroundServiceStartNotAllowedException) {
            Log.w(TAG, "Foreground service start blocked by OS: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        } catch (e: SecurityException) {
            Log.w(TAG, "Missing permission for foreground service: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Unable to enter foreground state: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun stopSelfCleanly() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.car_projection_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.car_projection_channel_description)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openRemoteIntent = Intent(this, PhoneRemoteActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val phoneDisplayOptions = runCatching {
            ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle()
        }.getOrNull()
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openRemoteIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            phoneDisplayOptions
        )

        val stopIntent = Intent(this, CarProjectionForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.public_24px)
            .setContentTitle(getString(R.string.car_projection_notification_title))
            .setContentText(getString(R.string.car_projection_notification_text))
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openPendingIntent)
            .addAction(
                0,
                getString(R.string.car_projection_notification_stop),
                stopPendingIntent
            )
            .build()
    }

    companion object {
        private const val TAG = "CarProjectionFgs"
        private const val CHANNEL_ID = "car_projection_channel"
        private const val NOTIFICATION_ID = 2001

        const val ACTION_START = "com.dashtube.app.action.START_PROJECTION"
        const val ACTION_STOP = "com.dashtube.app.action.STOP_PROJECTION"

        /**
         * Starts the foreground service while the app is in an active foreground lifecycle state.
         * Safely catches Android 14–17 background start restrictions without crashing.
         */
        fun startIfAllowed(context: Context) {
            val intent = Intent(context, CarProjectionForegroundService::class.java).apply {
                action = ACTION_START
            }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: ForegroundServiceStartNotAllowedException) {
                Log.w(TAG, "Deferred FGS start blocked in background: ${e.message}")
            } catch (e: SecurityException) {
                Log.w(TAG, "FGS start denied by security policy: ${e.message}")
            } catch (e: IllegalStateException) {
                Log.w(TAG, "FGS start illegal state: ${e.message}")
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, CarProjectionForegroundService::class.java))
            }
        }
    }
}
