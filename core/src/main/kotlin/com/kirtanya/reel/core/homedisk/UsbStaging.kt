package com.kirtanya.reel.core.homedisk

import com.kirtanya.reel.core.stream.CachePolicy
import com.kirtanya.reel.core.stream.FormFactor
import com.kirtanya.reel.core.stream.MiB
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Download to the TV first, then copy to the USB disk (docs/HOME_DISK.md §24.11). On the R4, libtorrent's POSIX backend
 * opens the file for every 16 KiB block; on the USB disk each open goes through Android's FUSE layer (~24 requests a
 * block), which kept MediaProvider at 85 % of a core for 0.8 MB/s and made the whole TV lag. Internal storage is a
 * plain bind mount, so the download runs there and one sequential 1 MiB-chunk copy moves it at the end.
 */
object UsbStaging {
    /** Room a stream still needs to start while a staged download sits on the TV, on top of the TV's floor. */
    const val HEADROOM = 512 * MiB

    /**
     * At metadata, for a download placed on USB that fits FAT ([DownloadPlacement.afterMetadata] said Keep): stage it on
     * the TV when nothing is written yet and its wanted bytes, plus what other staged downloads still have to fetch,
     * fit in the TV's free space above the floor and [HEADROOM]. Otherwise it is written straight to USB, as before.
     */
    fun shouldStage(downloaded: Long, wanted: Long, tvFreeBytes: Long, otherStagedRemaining: Long): Boolean =
        downloaded == 0L && wanted > 0 &&
            tvFreeBytes - CachePolicy.hardFloor(FormFactor.TV) - HEADROOM - otherStagedRemaining.coerceAtLeast(0) >= wanted

    /**
     * When a finished staged download may be copied: not while a player reads it (its files are about to move), and
     * not while something is watched or the user moves around the screens (the copy would take CPU and disk from them).
     */
    fun mayCopy(finished: Boolean, claimed: Boolean, watching: Boolean, browsing: Boolean): Boolean =
        finished && !claimed && !watching && !browsing
}

/** How a [StagedCopy.copy] ended. */
sealed interface CopyResult {
    data class Done(val bytes: Long, val written: List<File>) : CopyResult
    /** Asked to stop (playback started, the user came back): files already complete are kept and skipped next time. */
    data class Stopped(val written: List<File>) : CopyResult
    data class Failed(val reason: String, val written: List<File>) : CopyResult
}

/**
 * Copies a torrent's files from the TV's folder to the USB folder in big chunks: each file goes to `<name>.part` and is
 * renamed once its size matches, so a half copy is never taken for a whole one. A destination that already has the
 * right size is skipped (a copy stopped earlier, or a restart). Pure java.io, so it is unit-tested on the JVM.
 */
object StagedCopy {
    const val CHUNK = 1 * 1024 * 1024

    /**
     * [relPaths] are paths relative to both folders; those missing in [from] are skipped (a file nobody wanted).
     * [shouldStop] is asked between chunks.
     */
    fun copy(from: File, to: File, relPaths: List<String>, shouldStop: () -> Boolean = { false }): CopyResult {
        val written = mutableListOf<File>()
        var bytes = 0L
        val buf = ByteArray(CHUNK)
        for (rel in relPaths.distinct()) {
            val src = File(from, rel)
            if (!src.isFile) continue
            val dst = File(to, rel)
            val size = src.length()
            if (dst.isFile && dst.length() == size) continue
            val part = File(dst.parentFile, dst.name + ".part")
            try {
                dst.parentFile?.mkdirs()
                if (dst.parentFile?.isDirectory != true) return CopyResult.Failed("no-dir", written)
                FileInputStream(src).use { input ->
                    FileOutputStream(part).use { out ->
                        while (true) {
                            if (shouldStop()) {
                                out.close()
                                part.delete()
                                return CopyResult.Stopped(written)
                            }
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            bytes += n
                        }
                        out.fd.sync()
                    }
                }
                if (part.length() != size) {
                    part.delete()
                    return CopyResult.Failed("size", written)
                }
                if (dst.exists()) dst.delete()
                if (!part.renameTo(dst)) {
                    part.delete()
                    return CopyResult.Failed("rename", written)
                }
                written += dst
            } catch (e: java.io.IOException) {
                part.delete()
                return CopyResult.Failed("io", written)
            }
        }
        return CopyResult.Done(bytes, written)
    }

    /** After the torrent points at the USB copy: delete the TV copies and the folders they leave empty, up to [root]. */
    fun deleteSources(root: File, relPaths: List<String>) {
        for (rel in relPaths.distinct()) {
            val f = File(root, rel)
            f.delete()
            var dir = f.parentFile
            val stop = root.canonicalFile
            while (dir != null && dir.canonicalFile != stop && dir.list()?.isEmpty() == true) {
                dir.delete()
                dir = dir.parentFile
            }
        }
    }
}
