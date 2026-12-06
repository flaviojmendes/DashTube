/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.dashtube.app.iptv

data class IptvPlaylist(
    val id: String,
    val name: String,
    val sourceUrl: String?,
    val lastUpdatedMs: Long,
    val channelCount: Int
)

data class IptvChannel(
    val id: String,
    val playlistId: String,
    val name: String,
    val streamUrl: String,
    val group: String = "",
    val logoUrl: String? = null,
    val userAgent: String? = null,
    val referrer: String? = null
)

data class IptvCategory(
    val name: String,
    val channelCount: Int
)
