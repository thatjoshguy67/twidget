package com.tjg.twidget.main

import com.tjg.twidget.core.HttpTransport.HttpException
import com.tjg.twidget.main.DashboardDataSource.*
import com.tjg.twidget.main.DashboardRefreshFailure.Reason
import org.junit.Assert.*
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class DashboardRefreshFailureTest {
    @Test fun unavailableOrDisabledSectionsDoNotReportErrors() {
        assertNull(DashboardRefreshFailure.from(DashboardDataSource.entries.associateWith { Result.success(false) }))
        assertNull(DashboardRefreshFailure.from(DashboardDataSource.entries.associateWith { Result.success(true) }))
    }

    @Test fun onlyFailuresAreIncludedAndNoProviderTextSurvives() {
        val error = DashboardRefreshFailure.from(mapOf(
            PROFILE to Result.success(true), POSTS to Result.success(true),
            ACTIVITY to Result.failure(HttpException(429, "private response")),
            TOP_FOLLOWERS to Result.success(false),
        ))
        assertEquals(mapOf(ACTIVITY to Reason.RATE_LIMIT), error?.failures)
    }

    @Test fun aFailedRefreshKeepsEverySectionAndItsOwnCause() {
        val error = DashboardRefreshFailure.from(mapOf(
            PROFILE to Result.failure(UnknownHostException("private host")),
            POSTS to Result.failure(HttpException(503, "private response")),
            ACTIVITY to Result.failure(SocketTimeoutException()),
            TOP_FOLLOWERS to Result.failure(IllegalStateException("private details")),
        ))
        assertEquals(mapOf(PROFILE to Reason.CONNECTION, POSTS to Reason.SERVICE,
            ACTIVITY to Reason.TIMEOUT, TOP_FOLLOWERS to Reason.UNKNOWN), error?.failures)
    }
}
