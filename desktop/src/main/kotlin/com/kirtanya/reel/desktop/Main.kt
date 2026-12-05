package com.kirtanya.reel.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import coil3.compose.AsyncImage
import com.kirtanya.reel.core.tmdb.TitleSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Spike colours: the TV's dark canvas and text (docs/DESIGN_STYLE.md); real tokens come with phase 1. */
private object Spike {
    val canvas = Color(0xFF08080C)
    val text = Color(0xFFF2F2F5)
    val muted = Color(0xFFA7A7B3)
    val card = Color(0xFF17171F)
}

/** A legal, direct HTTP file (Blender's open film on the Internet Archive): no P2P on the work Mac. */
const val SAMPLE_URL = "https://archive.org/download/BigBuckBunny_124/Content/big_buck_bunny_720p_surround.mp4"

fun main(args: Array<String>) = application {
    val state = rememberWindowState(size = DpSize(1200.dp, 760.dp))
    Window(onCloseRequest = ::exitApplication, state = state, title = "One Stream") {
        // --play-sample opens the player at start (lets the spike be checked without clicking).
        var playing by remember { mutableStateOf(if ("--play-sample" in args) SAMPLE_URL else null) }
        Box(Modifier.fillMaxSize().background(Spike.canvas)) {
            val url = playing
            if (url == null) Home(onPlaySample = { playing = SAMPLE_URL })
            else VideoScreen(url, onBack = { playing = null })
        }
    }
}

@Composable
private fun Home(onPlaySample: () -> Unit) {
    var titles by remember { mutableStateOf<List<TitleSummary>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        runCatching { withContext(Dispatchers.IO) { Tmdb.trending() } }
            .onSuccess { titles = it }
            .onFailure { error = it.message ?: it.javaClass.simpleName }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 32.dp)) {
        Text("One Stream", color = Spike.text, fontSize = 28.sp)
        Spacer(Modifier.height(24.dp))
        Text("Trending this week", color = Spike.text, fontSize = 18.sp)
        Spacer(Modifier.height(12.dp))
        when {
            error != null -> Text("Couldn't load TMDB: $error", color = Spike.muted)
            titles == null -> Text("Loading…", color = Spike.muted)
            else -> LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                items(titles!!, key = { it.ref.toString() }) { PosterCard(it) }
            }
        }
        Spacer(Modifier.height(32.dp))
        Box(
            Modifier.clip(RoundedCornerShape(24.dp)).background(Spike.card).clickable(onClick = onPlaySample)
                .padding(horizontal = 24.dp, vertical = 14.dp),
        ) { Text("Play sample (Big Buck Bunny)", color = Spike.text) }
    }
}

@Composable
private fun PosterCard(t: TitleSummary) {
    Column(Modifier.width(160.dp)) {
        AsyncImage(
            model = t.posterPath?.let { "https://image.tmdb.org/t/p/w342$it" },
            contentDescription = t.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(160.dp, 240.dp).clip(RoundedCornerShape(12.dp)).background(Spike.card),
        )
        Spacer(Modifier.height(8.dp))
        Text(t.title, color = Spike.text, fontSize = 14.sp, maxLines = 1)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(listOfNotNull(t.year?.toString(), t.rating?.let { "★ %.1f".format(it) }).joinToString("  ·  "), color = Spike.muted, fontSize = 12.sp)
        }
    }
}
