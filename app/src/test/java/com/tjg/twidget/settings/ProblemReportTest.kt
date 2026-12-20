package com.tjg.twidget.settings

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class ProblemReportTest {
    @Test fun publicDiagnosticsUseTextFieldOnlyWhenIncluded() {
        val report = ProblemReport("id", "Title", "Body", "Dashboard", "Once", null, null, null)
        assertFalse("publicDiagnostics" in report.fields())
        val withLogs = report.copy(diagnostics = """{"schema":1}""")
        assertEquals(withLogs.diagnostics, withLogs.fields()["publicDiagnostics"])
        assertFalse("logs" in withLogs.fields())
    }

    @Test fun receiptsSurviveTeamKeyChanges() {
        assertTrue(isReportReference("TJG-16"))
        assertTrue(isReportReference("THA-16"))
        assertFalse(isReportReference("TJG-16\nUnexpected text"))
        assertFalse(isReportReference("TJG-"))
        assertFalse(isReportReference("https://example.org/TJG-16"))
    }

    @Test fun onlyPublicIssueReceiptsCanBecomeTrackingLinks() {
        assertEquals("987", githubIssueNumber("GH-987"))
        assertTrue(isReportReference("GH-987"))
        for (value in listOf("THA-16", "TJG-16", "GH-0", "GH-001", "GH-1/other", "GH-1\n", "https://example.org/1")) {
            assertNull(githubIssueNumber(value))
        }
    }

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
