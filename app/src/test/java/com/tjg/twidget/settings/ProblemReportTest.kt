package com.tjg.twidget.settings

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class ProblemReportTest {
    @Test fun attachmentLimitsUseActualBytes() {
        val data = byteArrayOf(0, -1, 10)
        assertArrayEquals(data, readAttachment(data.inputStream(), 3))
        assertThrows(IllegalArgumentException::class.java) { readAttachment(data.inputStream(), 2) }
        assertThrows(IllegalArgumentException::class.java) { readAttachment(byteArrayOf().inputStream(), 3) }
    }

    @Test fun multipartKeepsUserInputInTheBodyAndPreservesBytes() {
        val output = ByteArrayOutputStream()
        val data = byteArrayOf(0, -1, 10)
        writeReport(output, "boundary", mapOf("title" to "例\nTitle"), mapOf("media" to data))
        val start = "--boundary\r\nContent-Disposition: form-data; name=\"title\"\r\n\r\n例\nTitle\r\n" +
            "--boundary\r\nContent-Disposition: form-data; name=\"media\"; filename=\"media\"\r\n" +
            "Content-Type: application/octet-stream\r\n\r\n"
        assertArrayEquals(start.toByteArray() + data + "\r\n--boundary--\r\n".toByteArray(), output.toByteArray())
    }
}
