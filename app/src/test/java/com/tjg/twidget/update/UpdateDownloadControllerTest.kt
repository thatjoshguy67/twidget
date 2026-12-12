package com.tjg.twidget.update

import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateDownloadControllerTest {
    @After
    fun resetController() {
        UpdateDownloadController.finish()
    }

    @Test
    fun onlyOneDownloadCanBeActive() {
        assertTrue(UpdateDownloadController.tryBegin())
        assertFalse(UpdateDownloadController.tryBegin())

        UpdateDownloadController.finish()

        assertTrue(UpdateDownloadController.tryBegin())
    }

    @Test
    fun stopCancelsActiveDownload() {
        assertTrue(UpdateDownloadController.tryBegin())

        UpdateDownloadController.stop()

        assertFalse(UpdateDownloadController.awaitPermissionToContinue())
    }

    @Test
    fun stopWakesAPausedTransfer() {
        assertTrue(UpdateDownloadController.tryBegin())
        UpdateDownloadController.pause()
        val started = CountDownLatch(1)
        val result = FutureTask {
            UpdateDownloadController.withTransferThread {
                started.countDown()
                UpdateDownloadController.awaitPermissionToContinue()
            }
        }
        Thread(result).start()
        try {
            assertTrue(started.await(2, TimeUnit.SECONDS))
            UpdateDownloadController.stop()
            assertFalse(result.get(2, TimeUnit.SECONDS))
        } finally {
            result.cancel(true)
        }
    }
}
