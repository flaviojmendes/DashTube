/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.dashtube.app.remote

import android.content.Context
import android.graphics.Color as AndroidColor
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.dashtube.app.car.CarPlaybackBridge
import com.dashtube.app.iptv.IptvCategory
import com.dashtube.app.iptv.IptvChannel
import com.dashtube.app.iptv.IptvRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PhoneIptvScreen(
    context: Context,
    openAddDialogSignal: Int,
    localPreviewChannel: IptvChannel?,
    onCloseLocalPreview: () -> Unit,
    onSelectChannel: (IptvChannel) -> Unit,
    onImportLocalFile: () -> Unit,
    onStatusMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val playlists by IptvRepository.playlists.collectAsState()
    val channels by IptvRepository.channels.collectAsState()
    val categories by IptvRepository.categories.collectAsState()
    val isRefreshingCategories by IptvRepository.isRefreshingCategories.collectAsState()
    val favoriteUrls by IptvRepository.favoriteUrls.collectAsState()
    val playback by CarPlaybackBridge.playbackState.collectAsState()

    var searchQuery by remember { mutableStateOf("") }
    // null = Categories overview (when categories exist); "__ALL__" = All Channels; "__FAV__" = Favorites; else exact group name
    var activeCategory by remember { mutableStateOf<String?>(null) }
    var showAddUrlDialog by remember { mutableStateOf(false) }
    var showPlaylistsDialog by remember { mutableStateOf(false) }
    var isBusy by remember { mutableStateOf(false) }
    var filteredChannels by remember { mutableStateOf<List<IptvChannel>>(emptyList()) }
    var filteredCategories by remember { mutableStateOf<List<IptvCategory>>(emptyList()) }

    LaunchedEffect(openAddDialogSignal) {
        if (openAddDialogSignal > 0) {
            if (playlists.isEmpty()) {
                showAddUrlDialog = true
            } else {
                showPlaylistsDialog = true
            }
        }
    }

    LaunchedEffect(channels, categories, favoriteUrls, activeCategory, searchQuery) {
        val q = searchQuery.trim()
        if (q.isNotEmpty()) {
            delay(150L)
        }
        val cat = activeCategory
        if (cat == null) {
            if (q.isEmpty()) {
                filteredCategories = categories
                filteredChannels = if (categories.isEmpty()) channels else emptyList()
            } else {
                val (matchedCats, matchedChs) = withContext(Dispatchers.Default) {
                    val cats = categories.filter { it.name.contains(q, ignoreCase = true) }
                    val chs = ArrayList<IptvChannel>(200)
                    for (ch in channels) {
                        if (ch.name.contains(q, ignoreCase = true) || ch.group.contains(q, ignoreCase = true)) {
                            chs.add(ch)
                            if (chs.size >= 250) break
                        }
                    }
                    cats to chs
                }
                filteredCategories = matchedCats
                filteredChannels = matchedChs
            }
        } else {
            filteredCategories = emptyList()
            if (cat == "__ALL__" && q.isEmpty()) {
                filteredChannels = channels
            } else {
                filteredChannels = withContext(Dispatchers.Default) {
                    val out = ArrayList<IptvChannel>(256)
                    for (ch in channels) {
                        val catMatch = when (cat) {
                            "__ALL__" -> true
                            "__FAV__" -> ch.streamUrl in favoriteUrls
                            else -> ch.group == cat
                        }
                        if (!catMatch) continue
                        if (q.isEmpty() || ch.name.contains(q, ignoreCase = true)) {
                            out.add(ch)
                            if (q.isNotEmpty() && out.size >= 300) break
                        }
                    }
                    out
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(horizontal = 12.dp)
    ) {
        if (localPreviewChannel != null) {
            LocalIptvPreviewPlayer(
                context = context,
                channel = localPreviewChannel,
                onClose = onCloseLocalPreview
            )
            Spacer(Modifier.height(8.dp))
        }

        if (playlists.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 24.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(Color(0x26E52D27))
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LiveTv,
                            contentDescription = null,
                            tint = Color(0xFFE52D27),
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "Add IPTV Playlist",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Paste an M3U / M3U8 URL or import a local playlist file. Tap any channel to watch here or on your car display.",
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(22.dp))
                    Button(
                        onClick = { showAddUrlDialog = true },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = Color.Black
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Add M3U URL", fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onImportLocalFile,
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Icon(
                            Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Import .m3u File", color = Color.White)
                    }
                }
            }
        } else {
            Spacer(Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF141417))
                        .border(1.dp, Color.White.copy(alpha = 0.08f), CircleShape)
                        .padding(horizontal = 12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.5f),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(modifier = Modifier.weight(1f)) {
                        if (searchQuery.isEmpty()) {
                            val hint = when (activeCategory) {
                                null -> "Search ${categories.size} categories & ${channels.size} channels..."
                                "__ALL__" -> "Search ${channels.size} channels..."
                                "__FAV__" -> "Search favorites..."
                                else -> "Search in $activeCategory..."
                            }
                            Text(
                                text = hint,
                                color = Color.White.copy(alpha = 0.4f),
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
                            cursorBrush = SolidColor(Color.White),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Clear",
                            tint = Color.White.copy(alpha = 0.6f),
                            modifier = Modifier
                                .size(18.dp)
                                .clickable { searchQuery = "" }
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .height(40.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF1A1A20))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                        .clickable { showPlaylistsDialog = true }
                        .padding(horizontal = 12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "M3U",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (isRefreshingCategories) {
                Spacer(Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF15151B))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    CircularProgressIndicator(
                        color = Color(0xFFE52D27),
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Loading categories from M3U playlist...",
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 12.sp
                    )
                }
            }

            if (activeCategory != null) {
                Spacer(Modifier.height(8.dp))
                val headerLabel = when (activeCategory) {
                    "__ALL__" -> "All Channels"
                    "__FAV__" -> "Favorites"
                    else -> activeCategory.orEmpty()
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF141418))
                        .clickable {
                            activeCategory = null
                            searchQuery = ""
                        }
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Categories",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = headerLabel,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${filteredChannels.size}",
                        color = Color.White.copy(alpha = 0.5f),
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(bottom = 12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                // Level 1: Category folders (default when categories exist)
                if (activeCategory == null && categories.isNotEmpty()) {
                    if (searchQuery.isBlank()) {
                        if (favoriteUrls.isNotEmpty()) {
                            item(key = "__fav_cat__") {
                                CategoryRowItem(
                                    title = "Favorites",
                                    count = favoriteUrls.size,
                                    isFavorite = true,
                                    onClick = { activeCategory = "__FAV__" }
                                )
                            }
                        }
                        item(key = "__all_cat__") {
                            CategoryRowItem(
                                title = "All Channels",
                                count = channels.size,
                                isFavorite = false,
                                onClick = { activeCategory = "__ALL__" }
                            )
                        }
                    }

                    if (filteredCategories.isNotEmpty()) {
                        if (searchQuery.isNotBlank()) {
                            item(key = "__hdr_cats__") {
                                Text(
                                    text = "Categories (${filteredCategories.size})",
                                    color = Color.White.copy(alpha = 0.55f),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                                )
                            }
                        }
                        items(filteredCategories, key = { "cat_${it.name}" }) { cat ->
                            CategoryRowItem(
                                title = cat.name,
                                count = cat.channelCount,
                                isFavorite = false,
                                onClick = {
                                    activeCategory = cat.name
                                    searchQuery = ""
                                }
                            )
                        }
                    }

                    if (searchQuery.isNotBlank() && filteredChannels.isNotEmpty()) {
                        item(key = "__hdr_chs__") {
                            Text(
                                text = "Channels (${filteredChannels.size})",
                                color = Color.White.copy(alpha = 0.55f),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 4.dp, top = 10.dp, bottom = 4.dp)
                            )
                        }
                    }
                }

                // Level 2: Channels inside selected category (or search results / flat list)
                items(filteredChannels, key = { it.id }) { channel ->
                    val isPlayingOnCar = playback.isIptvMode && playback.videoUrl == channel.streamUrl
                    val isPlayingLocal = localPreviewChannel?.streamUrl == channel.streamUrl
                    val isActive = isPlayingOnCar || isPlayingLocal
                    val isFav = channel.streamUrl in favoriteUrls
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (isActive) Color(0x2EE52D27)
                                else Color(0xFF0E0E11)
                            )
                            .border(
                                width = if (isActive) 1.dp else 0.dp,
                                color = if (isActive) Color(0x80E52D27) else Color.Transparent,
                                shape = RoundedCornerShape(12.dp)
                            )
                            .clickable { onSelectChannel(channel) }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isActive) Color(0xFFE52D27)
                                    else Color.White.copy(alpha = 0.1f)
                                )
                        ) {
                            Text(
                                text = channel.name.take(2).uppercase(),
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = channel.name,
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (channel.group.isNotBlank() && activeCategory != channel.group) {
                                Text(
                                    text = channel.group,
                                    color = Color.White.copy(alpha = 0.5f),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        IconButton(
                            onClick = { IptvRepository.toggleFavorite(context, channel.streamUrl) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = if (isFav) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                contentDescription = "Favorite",
                                tint = if (isFav) Color(0xFFFFC107) else Color.White.copy(alpha = 0.4f),
                                modifier = Modifier.size(18.dp)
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
                        onStatusMessage("Added ${pl.name} (${pl.channelCount} channels)")
                    }.onFailure { err ->
                        onStatusMessage(err.message ?: "Failed to load M3U playlist")
                    }
                }
            }
        )
    }

    if (showPlaylistsDialog) {
        AlertDialog(
            onDismissRequest = { if (!isBusy) showPlaylistsDialog = false },
            containerColor = Color(0xFF141418),
            title = {
                Text("M3U Playlists", color = Color.White, fontWeight = FontWeight.SemiBold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    playlists.forEach { pl ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = 0.06f))
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = pl.name,
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${pl.channelCount} channels" + if (pl.sourceUrl == null) " • Local" else "",
                                    color = Color.White.copy(alpha = 0.55f),
                                    fontSize = 11.sp
                                )
                            }
                            if (pl.sourceUrl != null) {
                                IconButton(
                                    enabled = !isBusy,
                                    onClick = {
                                        scope.launch {
                                            isBusy = true
                                            val res = IptvRepository.refreshPlaylist(context, pl.id)
                                            isBusy = false
                                            res.onSuccess { updated ->
                                                onStatusMessage("Updated ${updated.name} (${updated.channelCount})")
                                            }.onFailure { err ->
                                                onStatusMessage(err.message ?: "Refresh failed")
                                            }
                                        }
                                    },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Refresh,
                                        contentDescription = "Refresh",
                                        tint = Color.White.copy(alpha = 0.8f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            IconButton(
                                enabled = !isBusy,
                                onClick = {
                                    scope.launch {
                                        IptvRepository.deletePlaylist(context, pl.id)
                                        activeCategory = null
                                        onStatusMessage("Removed ${pl.name}")
                                    }
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Delete,
                                    contentDescription = "Delete",
                                    tint = Color(0xFFFF6B6B),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            enabled = !isBusy,
                            onClick = {
                                showPlaylistsDialog = false
                                showAddUrlDialog = true
                            },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = Color.Black
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Add URL", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            enabled = !isBusy,
                            onClick = {
                                showPlaylistsDialog = false
                                onImportLocalFile()
                            },
                            shape = CircleShape,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Import File", color = Color.White, fontSize = 12.sp)
                        }
                    }
                    if (isBusy) {
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { if (!isBusy) showPlaylistsDialog = false }) {
                    Text("Done", color = Color.White)
                }
            }
        )
    }
}

@Composable
private fun CategoryRowItem(
    title: String,
    count: Int,
    isFavorite: Boolean,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF101014))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp)
    ) {
        Icon(
            imageVector = if (isFavorite) Icons.Rounded.Star else Icons.Rounded.Folder,
            contentDescription = null,
            tint = if (isFavorite) Color(0xFFFFC107) else Color.White.copy(alpha = 0.65f),
            modifier = Modifier.size(19.dp)
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = title,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = count.toString(),
            color = Color.White.copy(alpha = 0.5f),
            fontSize = 12.sp
        )
        Spacer(Modifier.width(4.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.4f),
            modifier = Modifier.size(18.dp)
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun LocalIptvPreviewPlayer(
    context: Context,
    channel: IptvChannel,
    onClose: () -> Unit
) {
    var errorMsg by remember(channel.streamUrl) { mutableStateOf<String?>(null) }
    var isBuffering by remember(channel.streamUrl) { mutableStateOf(true) }

    val exoPlayer = remember(channel.streamUrl) {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
            .setUserAgent(channel.userAgent?.takeIf { it.isNotBlank() } ?: "DashTube/1.0 (Linux; Android)")
        if (!channel.referrer.isNullOrBlank()) {
            httpFactory.setDefaultRequestProperties(mapOf("Referer" to channel.referrer))
        }
        val mediaSourceFactory = DefaultMediaSourceFactory(DefaultDataSource.Factory(context, httpFactory))
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true
            )
            .build()
            .apply {
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        isBuffering = playbackState == Player.STATE_BUFFERING
                        if (playbackState == Player.STATE_READY) {
                            errorMsg = null
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        isBuffering = false
                        errorMsg = "Stream error (${error.errorCodeName})"
                    }
                })
                setMediaItem(MediaItem.fromUri(channel.streamUrl))
                prepare()
                playWhenReady = true
            }
    }

    DisposableEffect(exoPlayer) {
        onDispose {
            exoPlayer.release()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black)
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    useController = true
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(AndroidColor.BLACK)
                    player = exoPlayer
                }
            },
            update = { pv -> pv.player = exoPlayer },
            modifier = Modifier.fillMaxSize()
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(Color(0x99000000))
                .padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xFFE52D27))
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text("LIVE", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = channel.name,
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onClose, modifier = Modifier.size(28.dp)) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = "Close player",
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        if (isBuffering) {
            CircularProgressIndicator(
                color = Color.White,
                strokeWidth = 2.dp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(28.dp)
            )
        }
        if (errorMsg != null) {
            Text(
                text = errorMsg.orEmpty(),
                color = Color(0xFFFF6B6B),
                fontSize = 12.sp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xCC000000))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
    }
}

@Composable
fun AddM3uUrlDialog(
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onAdd: (name: String, url: String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF141418),
        title = {
            Text("Add M3U Playlist", color = Color.White, fontWeight = FontWeight.SemiBold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name (optional)") },
                    singleLine = true,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("M3U / M3U8 URL") },
                    placeholder = { Text("https://.../playlist.m3u") },
                    singleLine = true,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                )
                if (isBusy) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("Loading playlist...", color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isBusy && url.isNotBlank(),
                onClick = { onAdd(name, url) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = Color.Black
                )
            ) {
                Text("Add")
            }
        },
        dismissButton = {
            TextButton(enabled = !isBusy, onClick = onDismiss) {
                Text("Cancel", color = Color.White.copy(alpha = 0.75f))
            }
        }
    )
}
