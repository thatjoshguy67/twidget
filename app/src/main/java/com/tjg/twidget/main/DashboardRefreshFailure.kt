package com.tjg.twidget.main

import android.content.Context
import android.icu.text.ListFormatter
import androidx.annotation.StringRes
import com.tjg.twidget.R
import com.tjg.twidget.core.HttpTransport
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Keep provider messages, account names and request URLs out of both the snackbar and public draft. */
internal class DashboardRefreshFailure private constructor(val failures: Map<DashboardDataSource, Reason>) {
    enum class Reason(@param:StringRes val label: Int) {
        RATE_LIMIT(R.string.refresh_rate_limit),
        TIMEOUT(R.string.refresh_timeout),
        CONNECTION(R.string.refresh_connection),
        SERVICE(R.string.refresh_service),
        UNKNOWN(R.string.refresh_failed),
    }

    fun message(context: Context): String {
        val formatter = ListFormatter.getInstance(context.resources.configuration.locales[0])
        return failures.keys.groupBy { failures.getValue(it) }.entries.joinToString("\n") { (reason, sources) ->
            val sections = sources.map { source ->
                context.getString(when (source) {
                    DashboardDataSource.PROFILE -> R.string.refresh_profile
                    DashboardDataSource.POSTS -> R.string.posts
                    DashboardDataSource.ACTIVITY -> R.string.dashboard_tweet_streak
                    DashboardDataSource.TOP_FOLLOWERS -> R.string.top_followers
                })
            }
            context.getString(reason.label, formatter.format(sections))
        }
    }

    companion object {
        fun from(outcomes: Map<DashboardDataSource, Result<Boolean>>): DashboardRefreshFailure? {
            val failures = outcomes.mapNotNull { (source, result) ->
                val error = result.exceptionOrNull() ?: return@mapNotNull null
                source to when (error) {
                    is HttpTransport.HttpException -> when (error.code) {
                        429 -> Reason.RATE_LIMIT
                        408, 504 -> Reason.TIMEOUT
                        in 500..599 -> Reason.SERVICE
                        else -> Reason.UNKNOWN
                    }
                    is SocketTimeoutException -> Reason.TIMEOUT
                    is UnknownHostException, is ConnectException, is NoRouteToHostException -> Reason.CONNECTION
                    else -> Reason.UNKNOWN
                }
            }.toMap()
            return if (failures.isEmpty()) null else DashboardRefreshFailure(failures)
        }
    }
}
