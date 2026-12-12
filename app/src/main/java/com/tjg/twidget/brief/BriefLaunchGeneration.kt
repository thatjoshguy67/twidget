package com.tjg.twidget.brief

import android.content.Context
import com.tjg.twidget.data.TwidgetStore
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/**
 * Owns the first-launch generation independently of either screen. This lets
 * the welcome page begin work immediately, while the Brief spinner can await
 * that exact same request if Continue is tapped before it finishes.
 */
object BriefLaunchGeneration {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private data class Launch(val generation: Long, val route: BriefProviderConfig, val task: Deferred<BriefAiResult>)
    private val jobs = mutableMapOf<String, Launch>()

    private fun matching(context: Context, username: String): Deferred<BriefAiResult>? {
        val key = username.trim().trimStart('@').lowercase(Locale.US)
        val job = jobs[key] ?: return null
        if (TwidgetStore.isCurrentAccount(context, username, job.generation) && job.route.isCurrent(context) &&
            !job.task.isCancelled) return job.task
        jobs.remove(key)
        job.task.cancel()
        return null
    }

    @Synchronized
    fun start(
        context: Context,
        username: String,
        restartIfComplete: Boolean,
        force: Boolean = true,
    ): Deferred<BriefAiResult> {
        val account = username.trim().trimStart('@')
        if (account.isBlank()) {
            return CompletableDeferred<BriefAiResult>().also {
                it.completeExceptionally(IllegalArgumentException("A Brief account is required"))
            }
        }
        val key = account.lowercase(Locale.US)
        val current = matching(context, account)
        if (current != null && (!current.isCompleted || !restartIfComplete)) return current

        val appContext = context.applicationContext
        val generation = TwidgetStore.accountGeneration(context, account)
        val route = BriefProviderConfig.capture(context)
        return scope.async {
            if (force) BriefStore.resetAi(appContext, account, generation)
            val source = BriefEngine.rebuild(appContext, account, force = force)
            if (source.accountGeneration != generation || !source.isCurrentAccount(appContext) || !route.isCurrent(appContext))
                throw kotlinx.coroutines.CancellationException("Brief account or provider changed")
            if (!force && BriefGenerationCadence.isCovered(appContext, source)) {
                return@async BriefAiResult(source,
                    if (source.providerUsed == BriefProviderUsed.LOCAL) BriefLocalStatus.AVAILABLE else BriefLocalStatus.UNAVAILABLE)
            }
            runCatching {
                BriefAiCoordinator.enrich(appContext, source, force = force)
            }.getOrElse {
                if (it is kotlinx.coroutines.CancellationException) throw it
                BriefAiResult(source, BriefLocalStatus.UNAVAILABLE)
            }
        }.also { jobs[key] = Launch(generation, route, it) }
    }

    @Synchronized
    fun current(context: Context, username: String): Deferred<BriefAiResult>? = matching(context, username)
}

enum class BriefContinueDestination { SPINNER, BRIEF }

internal fun briefContinueDestination(generationComplete: Boolean): BriefContinueDestination =
    if (generationComplete) BriefContinueDestination.BRIEF else BriefContinueDestination.SPINNER
