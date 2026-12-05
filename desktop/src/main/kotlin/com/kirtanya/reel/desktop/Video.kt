package com.kirtanya.reel.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.embedded.videosurface.CallbackVideoSurface
import uk.co.caprica.vlcj.player.embedded.videosurface.VideoSurfaceAdapters
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.BufferFormat
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.BufferFormatCallbackAdapter
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.RenderCallback
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.format.RV32BufferFormat
import java.io.File
import java.nio.ByteBuffer

/**
 * Finds libVLC. vlcj's own Mac search only looks in /Applications; casks go to ~/Applications on this laptop
 * (no admin), so point JNA there first.
 */
fun findVlc(): Boolean {
    val userVlc = File(System.getProperty("user.home"), "Applications/VLC.app/Contents/MacOS/lib")
    if (userVlc.isDirectory && System.getProperty("jna.library.path") == null) {
        System.setProperty("jna.library.path", userVlc.absolutePath)
    }
    return runCatching { NativeDiscovery().discover() }.getOrDefault(false)
}

/**
 * Plays [url] with libVLC, drawing each frame in Compose (frames come back through a callback surface: macOS can't
 * embed a native video view in a Compose window).
 */
@Composable
fun VideoScreen(url: String, onBack: () -> Unit) {
    val vlc = remember { findVlc() }
    if (!vlc) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("VLC isn't installed (needed for playback): ~/Applications/VLC.app", color = Color.White)
        }
        BackChip(onBack)
        return
    }
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }
    var status by remember { mutableStateOf("Loading…") }
    val player = remember {
        val factory = MediaPlayerFactory()
        val mp = factory.mediaPlayers().newEmbeddedMediaPlayer()
        var info: ImageInfo? = null
        var bytes = ByteArray(0)
        val format = object : BufferFormatCallbackAdapter() {
            override fun getBufferFormat(sourceWidth: Int, sourceHeight: Int): BufferFormat {
                info = ImageInfo(sourceWidth, sourceHeight, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
                bytes = ByteArray(sourceWidth * sourceHeight * 4)
                return RV32BufferFormat(sourceWidth, sourceHeight)
            }
        }
        val render = object : RenderCallback {
            override fun lock(mediaPlayer: MediaPlayer) {}
            override fun unlock(mediaPlayer: MediaPlayer) {}
            override fun display(mediaPlayer: MediaPlayer, nativeBuffers: Array<ByteBuffer>, bufferFormat: BufferFormat, displayWidth: Int, displayHeight: Int) {
                val i = info ?: return
                nativeBuffers[0].rewind()
                nativeBuffers[0].get(bytes)
                // A new Skia image per frame: simple, and fast enough to judge the approach in the spike.
                frame = org.jetbrains.skia.Image.makeRaster(i, bytes, i.width * 4).toComposeImageBitmap()
            }
        }
        mp.videoSurface().set(CallbackVideoSurface(format, render, true, VideoSurfaceAdapters.getVideoSurfaceAdapter()))
        mp.media().play(url)
        factory to mp
    }
    DisposableEffect(Unit) {
        onDispose {
            player.second.controls().stop()
            player.second.release()
            player.first.release()
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            val mp = player.second
            val t = mp.status().time() / 1000
            val len = mp.status().length() / 1000
            status = if (len <= 0) "Loading…" else "%d:%02d / %d:%02d".format(t / 60, t % 60, len / 60, len % 60) +
                if (mp.status().isPlaying) "" else "  (paused)"
            delay(500)
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).clickable { player.second.controls().pause() }) {
        frame?.let { Image(it, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
        Text(status, color = Color.White, modifier = Modifier.align(Alignment.BottomStart).padding(24.dp))
    }
    BackChip(onBack)
}

@Composable
private fun BackChip(onBack: () -> Unit) {
    Box(
        Modifier.padding(20.dp).clip(RoundedCornerShape(20.dp)).background(Color(0x99000000)).clickable(onClick = onBack)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) { Text("← Back", color = Color.White) }
}
