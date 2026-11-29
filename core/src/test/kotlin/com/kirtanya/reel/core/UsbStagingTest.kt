package com.kirtanya.reel.core

import com.kirtanya.reel.core.homedisk.CopyResult
import com.kirtanya.reel.core.homedisk.StagedCopy
import com.kirtanya.reel.core.homedisk.UsbStaging
import com.kirtanya.reel.core.stream.GiB
import com.kirtanya.reel.core.stream.MiB
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class UsbStagingTest {
    @Test fun stagesAFreshDownloadThatFitsAboveTheFloorAndHeadroom() {
        // R4: 3.6 GB free, 1 GiB floor, 512 MiB headroom → about 1.85 GiB can be staged.
        val free = 3_600_000_000L
        assertTrue(UsbStaging.shouldStage(downloaded = 0, wanted = 1800 * MiB, tvFreeBytes = free, otherStagedRemaining = 0))
        assertFalse(UsbStaging.shouldStage(0, 3 * GiB, free, 0), "too big: straight to USB as before")
        assertFalse(UsbStaging.shouldStage(0, 1800 * MiB, free, otherStagedRemaining = 500 * MiB), "another staged download still needs room")
        assertFalse(UsbStaging.shouldStage(downloaded = 1, wanted = 100 * MiB, tvFreeBytes = free, otherStagedRemaining = 0), "data already on USB never moves")
        assertFalse(UsbStaging.shouldStage(0, 0, free, 0), "size unknown")
    }

    @Test fun copiesOnlyWhenFinishedUnreadAndTheTvIsIdle() {
        assertTrue(UsbStaging.mayCopy(finished = true, claimed = false, watching = false, browsing = false))
        assertFalse(UsbStaging.mayCopy(false, false, false, false))
        assertFalse(UsbStaging.mayCopy(true, claimed = true, watching = false, browsing = false))
        assertFalse(UsbStaging.mayCopy(true, false, watching = true, browsing = false))
        assertFalse(UsbStaging.mayCopy(true, false, false, browsing = true))
    }

    private fun tmp(): File = Files.createTempDirectory("stage").toFile()

    private fun write(f: File, size: Int): File {
        f.parentFile.mkdirs()
        f.writeBytes(ByteArray(size) { (it % 251).toByte() })
        return f
    }

    @Test fun copyMovesEveryExistingFileWholeAndSkipsMissingOnes() {
        val from = tmp(); val to = tmp()
        write(File(from, "Film/film.mkv"), StagedCopy.CHUNK * 2 + 17)
        write(File(from, "Film/subs/en.srt"), 10)
        val r = StagedCopy.copy(from, to, listOf("Film/film.mkv", "Film/subs/en.srt", "Film/not-wanted.mkv"))
        assertIs<CopyResult.Done>(r)
        assertEquals(StagedCopy.CHUNK * 2L + 17 + 10, r.bytes)
        assertTrue(File(from, "Film/film.mkv").readBytes().contentEquals(File(to, "Film/film.mkv").readBytes()))
        assertFalse(File(to, "Film/not-wanted.mkv").exists())
        assertTrue(to.walk().none { it.name.endsWith(".part") })
    }

    @Test fun aStoppedCopyLeavesNoHalfFileAndResumesWithWhatIsDone() {
        val from = tmp(); val to = tmp()
        write(File(from, "a.mkv"), 100)
        write(File(from, "b.mkv"), StagedCopy.CHUNK * 3)
        var chunks = 0
        val stopped = StagedCopy.copy(from, to, listOf("a.mkv", "b.mkv")) { chunks++ > 2 }
        assertIs<CopyResult.Stopped>(stopped)
        assertTrue(File(to, "a.mkv").isFile, "the finished file stays")
        assertFalse(File(to, "b.mkv").exists())
        assertFalse(File(to, "b.mkv.part").exists())
        val again = StagedCopy.copy(from, to, listOf("a.mkv", "b.mkv"))
        assertIs<CopyResult.Done>(again)
        assertEquals(StagedCopy.CHUNK * 3L, again.bytes, "a.mkv was not copied twice")
    }

    @Test fun anUnplugFailsTheCopyInsteadOfThrowing() {
        val from = tmp()
        write(File(from, "a.mkv"), 10)
        val gone = File(tmp(), "file-not-dir").apply { writeText("x") }
        assertIs<CopyResult.Failed>(StagedCopy.copy(from, File(gone, "downloads"), listOf("a.mkv")))
    }

    @Test fun deleteSourcesRemovesTheFilesAndTheirEmptyFoldersButNotTheRoot() {
        val root = tmp()
        write(File(root, "Film/subs/en.srt"), 1)
        write(File(root, "Film/film.mkv"), 1)
        write(File(root, "Other/keep.mkv"), 1)
        StagedCopy.deleteSources(root, listOf("Film/film.mkv", "Film/subs/en.srt"))
        assertFalse(File(root, "Film").exists())
        assertTrue(File(root, "Other/keep.mkv").exists())
        assertTrue(root.isDirectory)
    }
}
