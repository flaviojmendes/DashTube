/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.dashtube.app.ui.compose.components

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dashtube.app.car.CarPlaybackBridge
import com.dashtube.app.iptv.IptvChannel
import com.dashtube.app.iptv.IptvRepository
import com.dashtube.app.remote.AddM3uUrlDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full-screen minimalist Live TV view for the Android Auto head unit.
 * Features an explicit `[ YouTube | Live TV ]` switcher, direct `+ Add M3U` controls,
 * category filter chips, and large car-friendly channel rows.
 */
@Composable
fun CarIptvChannelSheet(
    context: Context,
    onSelectChannel: (IptvChannel) -> Unit,
    onSwitchToYouTube: () -> Unit,
    onImportLocalFile: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val channels by IptvRepository.channels.collectAsState()
    val categories by IptvRepository.categories.collectAsState()
    val favoriteUrls by IptvRepository.favoriteUrls.collectAsState()
    val playback by CarPlaybackBridge.playbackState.collectAsState()

    var activeCategory by remember { mutableStateOf<String?>(null) }
    var showAddUrlDialog by remember { mutableStateOf(false) }
    var isBusy by remember { mutableStateOf(false) }
    var filteredChannels by remember { mutableStateOf<List<IptvChannel>>(emptyList()) }

    LaunchedEffect(channels, categories, favoriteUrls, activeCategory) {
        val cat = activeCategory
        if (cat == null) {
            filteredChannels = if (categories.isEmpty()) channels else emptyList()
            return@LaunchedEffect
        }
        if (cat == "__ALL__") {
            filteredChannels = channels
            return@LaunchedEffect
        }
        filteredChannels = withContext(Dispatchers.Default) {
            when (cat) {
                "__FAV__" -> channels.filter { it.streamUrl in favoriteUrls }
                else -> channels.filter { it.group == cat }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFA09090C))
            .clickable(enabled = false) {}
            .padding(horizontal = 20.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Unmistakable YouTube | Live TV switcher right at the top
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.08f))
                    .border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape)
                    .padding(3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            onDismiss()
                            onSwitchToYouTube()
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.72f),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "YouTube",
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White)
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LiveTv,
                        contentDescription = null,
                        tint = Color.Black,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Live TV",
                        color = Color.Black,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color(0xFFE52D27))
                        .clickable { showAddUrlDialog = true }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "Add M3U",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (playback.isIptvMode) {
                    IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Back to player",
                            tint = Color.White.copy(alpha = 0.85f)
                        )
                    }
                }
            }
        }

        if (channels.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Rounded.LiveTv,
                        contentDescription = null,
                        tint = Color(0xFFE52D27),
                        modifier = Modifier.size(44.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "No IPTV playlist added yet",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Add an M3U URL right here or from DashTube on your phone.",
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(18.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(
                            onClick = { showAddUrlDialog = true },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = Color.Black
                            )
                        ) {
                            Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Add M3U URL", fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = onImportLocalFile,
                            shape = CircleShape
                        ) {
                            Icon(
                                Icons.Rounded.FolderOpen,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Import File", color = Color.White)
                        }
                    }
                }
            }
        } else {
            if (activeCategory != null) {
                Spacer(Modifier.height(12.dp))
                val label = when (activeCategory) {
                    "__ALL__" -> "All Channels"
                    "__FAV__" -> "Favorites"
                    else -> activeCategory.orEmpty()
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .clickable { activeCategory = null }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Categories",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = label,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${filteredChannels.size}",
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 13.sp
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                if (activeCategory == null && categories.isNotEmpty()) {
                    if (favoriteUrls.isNotEmpty()) {
                        item(key = "__car_fav__") {
                            CarCategoryRow(
                                name = "Favorites",
                                count = favoriteUrls.size,
                                isFav = true,
                                onClick = { activeCategory = "__FAV__" }
                            )
                        }
                    }
                    item(key = "__car_all__") {
                        CarCategoryRow(
                            name = "All Channels",
                            count = channels.size,
                            isFav = false,
                            onClick = { activeCategory = "__ALL__" }
                        )
                    }
                    items(categories, key = { "car_cat_${it.name}" }) { cat ->
                        CarCategoryRow(
                            name = cat.name,
                            count = cat.channelCount,
                            isFav = false,
                            onClick = { activeCategory = cat.name }
                        )
                    }
                }

                items(filteredChannels, key = { it.id }) { channel ->
                    val isPlayingThis = playback.isIptvMode && playback.videoUrl == channel.streamUrl
                    val isFav = channel.streamUrl in favoriteUrls
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (isPlayingThis) Color(0x33E52D27)
                                else Color.White.copy(alpha = 0.06f)
                            )
                            .border(
                                width = if (isPlayingThis) 1.dp else 0.dp,
                                color = if (isPlayingThis) Color(0x99E52D27) else Color.Transparent,
                                shape = RoundedCornerShape(12.dp)
                            )
                            .clickable {
                                onSelectChannel(channel)
                                onDismiss()
                            }
                            .padding(horizontal = 16.dp, vertical = 13.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isPlayingThis) Color(0xFFE52D27)
                                    else Color.White.copy(alpha = 0.12f)
                                )
                        ) {
                            Text(
                                text = channel.name.take(2).uppercase(),
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = channel.name,
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (channel.group.isNotBlank()) {
                                Text(
                                    text = channel.group,
                                    color = Color.White.copy(alpha = 0.5f),
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (isFav) {
                            Icon(
                                imageVector = Icons.Rounded.Star,
                                contentDescription = null,
                                tint = Color(0xFFFFC107),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddUrlDialog) {
        AddM3uUrlDialog(
            isBusy = isBusy,
            onDismiss = { if (!isBusy) showAddUrlDialog = false },
            onAdd = { name, url ->
                scope.launch {
                    isBusy = true
                    val result = IptvRepository.addPlaylistFromUrl(context, name, url)
                    isBusy = false
                    result.onSuccess { pl ->
                        showAddUrlDialog = false
                        Toast.makeText(
                            context,
                            "Added ${pl.name} (${pl.channelCount} channels)",
                            Toast.LENGTH_SHORT
                        ).show()
                    }.onFailure { err ->
                        Toast.makeText(
                            context,
                            err.message ?: "Failed to load M3U playlist",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        )
    }
}

@Composable
private fun CarCategoryRow(
    name: String,
    count: Int,
    isFav: Boolean,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Icon(
            imageVector = if (isFav) Icons.Rounded.Star else Icons.Rounded.Folder,
            contentDescription = null,
            tint = if (isFav) Color(0xFFFFC107) else Color.White.copy(alpha = 0.7f),
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = name,
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = count.toString(),
            color = Color.White.copy(alpha = 0.55f),
            fontSize = 13.sp
        )
        Spacer(Modifier.width(4.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.45f),
            modifier = Modifier.size(20.dp)
        )
    }
}
