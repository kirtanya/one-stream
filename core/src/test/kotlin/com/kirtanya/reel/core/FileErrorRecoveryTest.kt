package com.kirtanya.reel.core

import com.kirtanya.reel.core.library.FileErrorRecovery
import com.kirtanya.reel.core.library.FileErrorRecovery.Action
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FileErrorRecoveryTest {
    @Test
    fun aMissingFileIsRecheckedOnceByItself() {
        // The TV's Dhindora S02 E06 row: libtorrent's ENOENT text.
        val msg = "No such file or directory"
        assertTrue(FileErrorRecovery.missingFile(msg))
        assertEquals(Action.RECHECK, FileErrorRecovery.decide(msg, autoRechecksThisRun = 0))
        assertEquals(Action.SHOW, FileErrorRecovery.decide(msg, autoRechecksThisRun = 1))
    }

    @Test
    fun otherErrorsAreShownAsTheyAre() {
        assertFalse(FileErrorRecovery.missingFile("No space left on device"))
        assertFalse(FileErrorRecovery.missingFile(null))
        assertEquals(Action.SHOW, FileErrorRecovery.decide("Permission denied", 0))
        assertEquals("Permission denied", FileErrorRecovery.shown("Permission denied"))
    }

    @Test
    fun theRowSaysItPlainly() {
        assertEquals(FileErrorRecovery.MISSING_MESSAGE, FileErrorRecovery.shown("no such file or directory"))
    }

    @Test
    fun logsNameOnlyTheFile() {
        assertEquals("Dhindora S02 E06.mkv", FileErrorRecovery.fileLabel("/storage/37EE-1DEE/Android/data/x/files/downloads/Pack/Dhindora S02 E06.mkv"))
        assertEquals(".abc.parts", FileErrorRecovery.fileLabel("Pack/.abc.parts"))
        assertEquals("", FileErrorRecovery.fileLabel(null))
    }
}
