package com.tjg.twidget.settings

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReportAuthorizationInstrumentedTest {
    @Test fun digestCoversExactMultipartBytesAndBoundary() {
        val type = "multipart/form-data; boundary=abc"
        val fields = mapOf("body" to "Example Ω")
        val files = mapOf("media" to byteArrayOf(0, 1, -1))
        val full = ByteArrayOutputStream().apply {
            write((type + "\n").toByteArray())
            writeReport(this, "abc", fields, files)
        }
        val expected = MessageDigest.getInstance("SHA-256").digest(full.toByteArray())
        val digest = ReportAuthorization.digest(type) { writeReport(it, "abc", fields, files) }
        assertEquals(Base64.encodeToString(expected, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), digest)
    }

    // Opt-in on a physical device. A grant for these synthetic bytes expires unused.
    @Test fun stagingVerifiesDeviceWithoutCreatingAnIssue() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("verifyReportAuthorization") == "true")
        val digest = ReportAuthorization.digest("text/plain") { it.write("verification only".toByteArray()) }
        assertTrue(ReportAuthorization.grant(digest).length == 43)
    }
}
