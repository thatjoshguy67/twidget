package com.tjg.twidget.brief

import android.content.Context
import com.tjg.twidget.R
import com.tjg.twidget.analytics.AnalyticsClient
import com.tjg.twidget.analytics.ImportedAnalyticsStore
import com.tjg.twidget.analytics.PostAgeComparison
import com.tjg.twidget.analytics.PostAnalytics
import com.tjg.twidget.analytics.PostSummary
import com.tjg.twidget.analytics.TweetPerformanceDirection
import com.tjg.twidget.analytics.TweetPerformanceExplainer
import com.tjg.twidget.core.AppLocales
import com.tjg.twidget.data.DailyStreakStore
import com.tjg.twidget.data.HistorySample
import com.tjg.twidget.data.ProfileStats
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.followers.TopFollower
import com.tjg.twidget.followers.TopFollowersState
import com.tjg.twidget.followers.TopFollowersStore
import com.tjg.twidget.main.MilestoneCopyFactory
import com.tjg.twidget.main.MilestoneGoalStore
import com.tjg.twidget.main.MilestoneMetric
import com.tjg.twidget.main.MilestoneMetricResolver
import com.tjg.twidget.main.MilestonePerformanceState
import com.tjg.twidget.main.MilestonePolicy
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

object BriefEngine {
    private const val DAY_MS = 24 * 60 * 60 * 1000L
    private const val ENGINE_VERSION = 29

    fun rebuild(context: Context, username: String, force: Boolean = false, reuseNarrative: Boolean = true): BriefSnapshot {
        val clean = username.trim().trimStart('@')
        val generation = TwidgetStore.accountGeneration(context, clean)
        val account = TwidgetStore.accountSnapshot(context, clean)
        val stats = account.stats
        val analytics = AnalyticsClient.cached(context, clean)
        val followerState = TopFollowersStore.read(context, clean)
        val content = BriefSettingsStore.enabledContent(context)
        val previous = BriefStore.read(context, clean)
        val strings = BriefStrings.from(context)
        val fingerprint = contextFingerprint(context, clean, strings)
        if (!force && reuseNarrative && previous != null &&
            previous.accountGeneration == generation && previous.engineVersion == ENGINE_VERSION &&
            BriefAiCachePolicy.isFresh(previous) &&
            previous.contextFingerprint == fingerprint &&
            previous.username.equals(clean, ignoreCase = true) &&
            previous.sourceSyncedAt == stats.syncedAt &&
            previous.analyticsCachedAt == (analytics?.cachedAt ?: 0L) &&
            previous.followerScanCompletedAt == followerState.completedAt
        ) {
            if (TwidgetStore.debugMenuUnlocked(context)) {
                BriefDebugLog.record(context, "cache hit", inspect(context, clean))
            }
            return previous
        }

        val evaluation = evaluate(context, clean, account, analytics, followerState, previous, emptyList(), strings)

        val editorial = BriefEditorialSummary.from(
            cards = evaluation.selected,
            strings = strings,
            followersToday = evaluation.report.followersToday,
            followersWeek = evaluation.report.followersWeek,
            upcomingTweets = 0,
        ).let { summary ->
            if (stats.followerContext?.overlapsDecline(stats, stats.history) == true) {
                val caveat = strings.text(R.string.follower_event_caveat)
                summary.copy(title = strings.text(R.string.follower_event_context_needed),
                    body = summary.body + if (summary.body.contains(caveat)) "" else " " + caveat,
                    shortDescription = strings.text(R.string.follower_event_context_needed))
            } else summary
        }
        val measured = BriefSnapshot(
            username = clean,
            accountGeneration = generation,
            generatedAt = System.currentTimeMillis(),
            sourceSyncedAt = stats.syncedAt,
            analyticsCachedAt = analytics?.cachedAt ?: 0L,
            followerScanCompletedAt = followerState.completedAt,
            followers = stats.followersCount,
            following = stats.followingsCount,
            posts = stats.statusesCount,
            followersToday = evaluation.report.followersToday,
            followersWeek = evaluation.report.followersWeek,
            cards = evaluation.selected,
            headline = editorial.title,
            subheading = editorial.body,
            shortDescription = editorial.shortDescription,
            upcomingTweets = emptyList(),
            topFollowerRanks = evaluation.currentRanks,
            engineVersion = ENGINE_VERSION,
            contextFingerprint = fingerprint,
            contentSettingsFingerprint = BriefSettingsStore.contentFingerprint(context),
            providerMessage = strings.text(R.string.brief_provider_note_template),
            language = strings.languageTag,
        )
        val scope = listOf(BriefSettingsStore.provider(context), BriefAiCoordinator.nanoModelMode(context),
            BriefOpenAi.method(context), BriefOpenAi.selectedModel(context, false),
            BriefModelPolicy.geminiModel(context, false)).joinToString("|")
        val rebuilt = BriefIncrementalPolicy.prepare(measured, strings, scope)
        val snapshot = if (reuseNarrative && evaluation.report.followersToday >= 0L && evaluation.report.followersWeek >= 0L &&
            stats.followerContext?.overlapsDecline(stats, stats.history) != true) BriefStore.cachedRun(context, rebuilt)
            ?: BriefAiCachePolicy.retain(previous, rebuilt, strings) else rebuilt
        BriefStore.write(context, snapshot)
        BriefDebugLog.record(context, if (force) "forced rebuild" else "rebuild", evaluation.report)
        return snapshot
    }

    fun inspect(context: Context, username: String): BriefEngineReport {
        val clean = username.trim().trimStart('@')
        val content = BriefSettingsStore.enabledContent(context)
        return evaluate(
            strings = BriefStrings.from(context),
            context = context,
            username = clean,
            account = TwidgetStore.accountSnapshot(context, clean),
            analytics = AnalyticsClient.cached(context, clean),
            followerState = TopFollowersStore.read(context, clean),
            previous = BriefStore.read(context, clean),
            upcomingTweets = emptyList(),
        ).report
    }

    internal fun inputsMatch(context: Context, source: BriefSnapshot): Boolean =
        source.sourceSyncedAt == TwidgetStore.currentStats(context, source.username).syncedAt &&
            source.analyticsCachedAt == (AnalyticsClient.cached(context, source.username)?.cachedAt ?: 0L) &&
            source.followerScanCompletedAt == TopFollowersStore.read(context, source.username).completedAt &&
            source.contextFingerprint == contextFingerprint(context, source.username, BriefStrings.from(context))

    private data class Evaluation(
        val report: BriefEngineReport,
        val selected: List<BriefCard>,
        val currentRanks: Map<String, Int>,
    )

    private fun evaluate(
        context: Context,
        username: String,
        account: TwidgetStore.AccountSnapshot,
        analytics: PostAnalytics?,
        followerState: TopFollowersState,
        previous: BriefSnapshot?,
        upcomingTweets: List<BriefUpcomingTweet>,
        strings: BriefStrings,
    ): Evaluation {
        val stats = account.stats
        val history = account.history
            .filterNot { it.estimated }
            .sortedBy { it.timestamp }
        val todayDelta = account.todayDelta({ it.followersKnown }) { it.followers }
        val weekDelta = BriefContextPolicy.weeklyFollowerDelta(stats, history) ?: 0L
        val currentRanks = followerState.top.take(100).mapIndexed { index, follower ->
            followerKey(follower) to index + 1
        }.toMap()
        val activity = DailyStreakStore.snapshot(context, username)
        val content = BriefSettingsStore.enabledContent(context)
        val now = System.currentTimeMillis()
        val candidates = mutableListOf<BriefCard>()

        if (BriefContentCategory.FOLLOWERS in content && stats.followersKnown) {
            val changes = listOfNotNull(
                growthCard(stats.followersCount, todayDelta, weekDelta, strings),
                slowdownCard(history, stats.followersCount, todayDelta, strings),
            )
            candidates += changes
            if (changes.isEmpty()) {
                BriefContextPolicy.followerCard(stats, history, strings, now)?.let(candidates::add)
            }
        }
        if (BriefContentCategory.TOP_TWEET in content) {
            val standout = standoutPostCard(analytics, stats.followersCount, strings)
            (standout ?: BriefContextPolicy.postCard(analytics, strings, now))?.let(candidates::add)
        }
        if (BriefContentCategory.WORST_TWEET in content) {
            worstPostCard(analytics, strings)?.let(candidates::add)
        }
        if (BriefContentCategory.ACCOUNT_GOALS in content) {
            candidates += milestoneCards(context, username, stats, history, analytics, todayDelta, weekDelta, strings)
        }
        if (BriefContentCategory.TWEET_ACTIVITY in content) {
            activityCard(context, username, upcomingTweets, now, strings)?.let(candidates::add)
        }
        if (BriefContentCategory.TOP_FOLLOWERS in content) {
            topFollowerCard(followerState.top, previous, followerState.completedAt, strings)?.let(candidates::add)
        }

        if (BriefContentCategory.POSTING_GUIDANCE in content) {
            BriefGuidePolicy.postingCard(analytics, strings, now)?.let(candidates::add)
        }

        if (BriefContentCategory.CONVERSATIONS in content) BriefInsightPolicy.conversation(analytics, strings, now)?.let(candidates::add)
        if (BriefContentCategory.CONTENT_PATTERNS in content) BriefInsightPolicy.contentPattern(analytics, strings, now)?.let(candidates::add)
        if (BriefContentCategory.AUDIENCE_MOMENTUM in content) BriefInsightPolicy.momentum(stats, history, strings, now)?.let(candidates::add)
        if (BriefContentCategory.WEEKLY_RECAP in content) BriefInsightPolicy.recap(stats, history, analytics, strings, now)?.let(candidates::add)

        if (BriefContentCategory.TOPICS in content) BriefInsightPolicy.topic(analytics, strings, now)?.let(candidates::add)
        if (BriefContentCategory.EXPERIMENTS in content) BriefInsightPolicy.experiment(analytics, strings, now)?.let(candidates::add)

        if (candidates.isEmpty() && BriefContentCategory.FOLLOWERS in content && stats.followersKnown) {
            candidates += BriefCard(
                id = "summary-steady",
                type = BriefCardType.SUMMARY,
                title = strings.text(R.string.brief_card_steady_title),
                body = strings.text(R.string.brief_card_steady_body, strings.followers(stats.followersCount)),
                score = 50,
                rankSignals = BriefRankSignals(contextRelevance = 0.35, timeRelevance = 0.35),
            )
        }
        val ranked = BriefRankingPolicy.order(
            candidates,
            BriefRankingPolicy.Context(now, previous?.cards?.map(BriefCard::id).orEmpty()),
        )
        // Eligibility rules decide whether a card belongs in the Brief. Do not
        // discard a relevant card merely because several other signals fired.
        val selected = ranked
        return Evaluation(
            report = BriefEngineReport(
                username = username,
                generatedAt = System.currentTimeMillis(),
                followers = stats.followersCount,
                following = stats.followingsCount,
                posts = stats.statusesCount,
                followersToday = todayDelta,
                followersWeek = weekDelta,
                historySamples = history.size,
                analyticsCachedAt = analytics?.cachedAt ?: 0L,
                standoutPostViews = candidates.firstOrNull { it.type == BriefCardType.POST }
                    ?.let { resolveBriefPost(it, analytics)?.views },
                quietPostViews = candidates.firstOrNull { it.type == BriefCardType.WORST_POST }
                    ?.let { resolveBriefPost(it, analytics)?.views },
                postingStreak = activity.streak,
                originalActivityComplete = activity.activityComplete,
                upcomingTweets = 0,
                followerScanCompletedAt = followerState.completedAt,
                followersScanned = followerState.scanned,
                rankedCandidates = ranked,
                selectedIds = selected.mapTo(linkedSetOf(), BriefCard::id),
            ),
            selected = selected,
            currentRanks = currentRanks,
        )
    }

    private fun growthCard(followers: Long, today: Long, week: Long, strings: BriefStrings): BriefCard? {
        val weeklyPercent = if (followers - week > 0) week * 100.0 / (followers - week) else 0.0
        if (today < 5 && week < 15 && weeklyPercent < 2.0) return null
        val headline = strings.text(
            when {
                today >= 25 -> R.string.brief_card_growth_title_attention
                weeklyPercent >= 5.0 -> R.string.brief_card_growth_title_taking_off
                else -> R.string.brief_summary_title_momentum
            },
        )
        val body = when {
            today > 0 && week >= today -> strings.text(
                R.string.brief_card_growth_body_today_week,
                strings.followers(today),
                strings.followers(week.coerceAtLeast(today)),
            )
            today > 0 -> strings.text(R.string.brief_followers_gained_today, strings.followers(today))
            else -> strings.text(R.string.brief_card_growth_body_week, strings.followers(week))
        }
        val score = BriefRankingPolicy.growth(today, week, weeklyPercent)
        return BriefCard(
            "growth",
            BriefCardType.GROWTH,
            headline,
            body,
            score,
            rankSignals = BriefRankSignals(contextRelevance = 0.9, timeRelevance = 0.95),
        )
    }

    internal fun standoutPostCard(
        analytics: PostAnalytics?,
        followers: Long,
        strings: BriefStrings,
        now: Long = System.currentTimeMillis(),
    ): BriefCard? {
        analytics ?: return null
        if (analytics.cachedAt !in 1..now || now - analytics.cachedAt > 2 * DAY_MS) return null
        // Preserve absolute breakout replies, while allowing ordinary original
        // posts to qualify through measured performance against their age peers.
        val absolute = analytics.best?.takeIf { post ->
            post.views >= maxOf(10_000L, followers * 2) || post.likes >= maxOf(100L, followers / 50)
        }
        val post = absolute ?: BriefContextPolicy.relativeStandout(analytics) ?: return null
        return BriefCard(
            id = "post-${post.timestamp.takeIf { it > 0L } ?: post.url.hashCode()}",
            type = BriefCardType.POST,
            title = strings.text(if (absolute == null) R.string.brief_context_relative_title else R.string.tweet_performance_strong_title),
            action = BriefCardAction.OPEN_POST,
            actionData = post.url,
            body = "${standoutPostBody(post, strings)} ${TweetPerformanceExplainer.explain(post, analytics, TweetPerformanceDirection.STRONG, strings).body}",
            score = if (absolute == null) 82 else BriefRankingPolicy.post(post, followers),
            rankSignals = BriefRankSignals(
                contextRelevance = 0.78,
                timeRelevance = 0.35,
                occurredAt = post.timestamp,
                freshForMillis = analytics.windowDays * DAY_MS,
            ),
        )
    }

    internal fun worstPostCard(
        analytics: PostAnalytics?,
        strings: BriefStrings,
        now: Long = System.currentTimeMillis(),
    ): BriefCard? {
        analytics ?: return null
        // The raw weekly minimum may just be the newest post. Select only
        // mature posts with measured underperformance against age peers.
        val post = analytics.recentPosts
            .filter { TweetPerformanceExplainer.quietTweetEligible(it, analytics, now) }
            .minByOrNull { it.engagements } ?: return null
        val explanation = TweetPerformanceExplainer.explain(post, analytics, TweetPerformanceDirection.QUIET, strings)
        return BriefCard(
            id = "worst-post-${post.timestamp.takeIf { it > 0L } ?: post.url.hashCode()}",
            type = BriefCardType.WORST_POST,
            action = BriefCardAction.OPEN_POST,
            actionData = post.url,
            title = explanation.title,
            body = explanation.body,
            score = BriefRankingPolicy.worstPost(post, analytics),
            rankSignals = BriefRankSignals(
                contextRelevance = 0.7,
                timeRelevance = 0.3,
                occurredAt = post.timestamp,
                freshForMillis = analytics.windowDays * DAY_MS,
            ),
        )
    }

    private fun standoutPostBody(post: PostSummary, strings: BriefStrings): String {
        val views = strings.compactNumber(post.views)
        val likes = strings.compactNumber(post.likes)
        return when {
            post.views > 0 && post.likes > 0 -> strings.text(R.string.brief_card_post_views_likes, views, likes)
            post.views > 0 -> strings.text(R.string.brief_card_post_views, views)
            else -> strings.text(R.string.brief_card_post_likes, likes)
        }
    }

    private fun slowdownCard(history: List<HistorySample>, followers: Long, today: Long, strings: BriefStrings): BriefCard? {
        val recent = deltaSince(history, followers, 3, HistorySample::followers)
        val priorEnd = history.lastOrNull { it.timestamp <= System.currentTimeMillis() - 3 * DAY_MS } ?: return null
        val prior = deltaSince(history.filter { it.timestamp <= priorEnd.timestamp }, priorEnd.followers, 3, HistorySample::followers)
        if (today >= 0 && (prior <= 5 || recent >= prior / 2)) return null
        return BriefCard(
            "slowdown",
            BriefCardType.SLOWDOWN,
            strings.text(R.string.brief_card_slowdown_title),
            strings.text(R.string.brief_card_slowdown_body, strings.followers(abs(prior - recent))),
            BriefRankingPolicy.slowdown(recent, prior, today),
            rankSignals = BriefRankSignals(contextRelevance = 0.92, timeRelevance = 0.95),
        )
    }

    private fun milestoneCards(
        context: Context,
        username: String,
        stats: ProfileStats,
        history: List<HistorySample>,
        analytics: PostAnalytics?,
        todayDelta: Long,
        weekDelta: Long,
        strings: BriefStrings,
    ): List<BriefCard> {
        val localized = AppLocales.wrap(context)
        val imported = ImportedAnalyticsStore.all(context, username)
        val goals = MilestoneGoalStore.readAll(context, username)
        if (goals.isEmpty()) {
            return listOf(BriefCard(
                id = "milestone-setup",
                type = BriefCardType.MILESTONE,
                title = strings.text(R.string.milestone_account_goals),
                body = strings.text(R.string.milestone_setup_hint),
                score = 74,
                actionData = BRIEF_MILESTONE_SETUP_ACTION,
                rankSignals = BriefRankSignals(
                    contextRelevance = 0.72,
                    timeRelevance = 0.35,
                ),
            ))
        }
        return goals.mapNotNull { settings ->
            if (!settings.configured || settings.target <= 0.0) return@mapNotNull null
            val snapshot = MilestoneMetricResolver.resolve(
                context = context,
                account = username,
                metric = settings.metric,
                stats = stats,
                history = history,
                analytics = analytics,
                imported = imported,
            )
            // A goal remains useful while its backing scan or analytics import
            // is temporarily unavailable. Start it at zero until data arrives.
            val value = snapshot.value ?: 0.0
            val progress = MilestonePolicy.progress(value, settings.target) ?: return@mapNotNull null
            val state = MilestonePolicy.performanceState(snapshot.history)
            val target = formatGoal(settings.metric, settings.target, strings)
            val message = MilestoneCopyFactory.message(
                localized,
                "$username:${settings.metric.storageId}",
                state,
                progress,
                target,
                briefGoalNoun(settings.metric, localized),
            )
            val preciseBody = if (progress in 75..99) {
                BriefGoalCopy.remainingBody(settings.metric, value, settings.target, strings)
            } else {
                message.body
            }
            BriefCard(
                id = "milestone-${settings.metric.storageId}-${settings.target}",
                type = BriefCardType.MILESTONE,
                title = message.title,
                body = preciseBody,
                score = BriefRankingPolicy.milestone(progress, state),
                actionData = settings.metric.storageId,
                metrics = buildList {
                    snapshot.value?.let { add(BriefMetric(strings.text(R.string.brief_goal_current_value),
                        BriefGoalCopy.value(settings.metric, it, strings))) }
                    add(BriefMetric(strings.text(R.string.brief_goal_target_value), target))
                    if (snapshot.value != null) add(BriefMetric(strings.text(R.string.brief_goal_progress_value), "$progress%"))
                },
                rankSignals = BriefRankSignals(
                    contextRelevance = when {
                        progress >= 100 -> 1.0
                        state == MilestonePerformanceState.DECELERATING && todayDelta < 0L && weekDelta <= 0L -> 0.9
                        todayDelta > 0L || weekDelta > 0L || state == MilestonePerformanceState.ACCELERATING -> 0.65
                        else -> 0.55
                    },
                    timeRelevance = if (progress >= 100) 1.0 else 0.45,
                ),
            )
        }
    }

    private fun activityCard(
        context: Context,
        username: String,
        upcomingTweets: List<BriefUpcomingTweet>,
        now: Long,
        strings: BriefStrings,
    ): BriefCard? {
        val streak = DailyStreakStore.snapshot(context, username)
        val endOfDay = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
            .toLocalDate().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val urgency = dailyUrgency(now)
        if (streak.streak <= 0 && !BriefActivityPolicy.shouldStart(streak)) return null
        if (streak.streak <= 0) {
            val body = strings.text(R.string.brief_card_streak_start_idle)
            return BriefCard(
                "start-streak",
                BriefCardType.STREAK,
                strings.text(R.string.brief_card_streak_start_title),
                body,
                84,
                rankSignals = BriefRankSignals(
                    contextRelevance = 0.82,
                    timeRelevance = urgency,
                    maintainUntil = endOfDay,
                ),
            )
        }
        return BriefCard(
            "streak",
            BriefCardType.STREAK,
            strings.quantityText(R.plurals.brief_card_streak_title, streak.streak, streak.streak),
            when {
                streak.activeToday -> strings.text(R.string.brief_card_streak_kept_today)
                else -> strings.quantityText(R.plurals.brief_card_streak_tweet_today, streak.streak, streak.streak)
            },
            BriefRankingPolicy.streak(streak.streak, streak.activeToday),
            rankSignals = BriefRankSignals(
                contextRelevance = if (streak.activeToday) 0.15 else 0.98,
                timeRelevance = if (streak.activeToday) 0.15 else urgency,
                maintainUntil = if (streak.activeToday) 0L else endOfDay,
            ),
        )
    }

    private fun dailyUrgency(now: Long): Double {
        val hour = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).hour
        return (0.25 + hour / 24.0 * 0.75).coerceIn(0.25, 1.0)
    }

    private fun topFollowerCard(
        top: List<TopFollower>,
        previous: BriefSnapshot?,
        completedAt: Long,
        strings: BriefStrings,
    ): BriefCard? {
        val follower = top.firstOrNull() ?: return null
        val oldRank = previous?.topFollowerRanks?.get(followerKey(follower))
        val newScan = previous != null && completedAt > previous.followerScanCompletedAt
        val title = strings.text(
            when {
                newScan && oldRank == null -> R.string.brief_card_top_follower_new
                oldRank != null && oldRank > 1 -> R.string.brief_card_top_follower_moved
                previous == null -> R.string.brief_card_top_follower_title
                else -> return null
            },
        )
        val movement = oldRank?.takeIf { it > 1 }
            ?.let { " " + strings.text(R.string.brief_card_top_follower_movement, it) }
            .orEmpty()
        val name = follower.name.ifBlank { "@${follower.username}" }
        return BriefCard(
            "top-follower-${followerKey(follower)}",
            BriefCardType.TOP_FOLLOWER,
            title,
            strings.text(R.string.brief_card_top_follower_body, name, strings.followers(follower.followers)) + movement,
            if (newScan && oldRank == null) 92 else 76,
            rankSignals = BriefRankSignals(
                contextRelevance = if (newScan) 0.85 else 0.55,
                timeRelevance = 0.4,
                occurredAt = completedAt,
                freshForMillis = 7 * DAY_MS,
                maintainUntil = completedAt + 12 * 60 * 60 * 1000L,
            ),
        )
    }

    private fun deltaSince(
        history: List<HistorySample>,
        current: Long,
        days: Int,
        selector: (HistorySample) -> Long,
    ): Long {
        val threshold = System.currentTimeMillis() - days * DAY_MS
        val baseline = history.lastOrNull { it.timestamp <= threshold } ?: history.firstOrNull() ?: return 0L
        return current - selector(baseline)
    }

    private fun followerKey(follower: TopFollower): String =
        follower.id.ifBlank { follower.username.lowercase(Locale.US) }

    private fun contextFingerprint(context: Context, username: String, strings: BriefStrings): String {
        val goals = MilestoneGoalStore.readAll(context, username)
        val streak = DailyStreakStore.snapshot(context, username)
        val now = System.currentTimeMillis()
        return listOf(
            goals.joinToString(";") { goal ->
                "${goal.metric.storageId}:${goal.target}:${goal.autoAdjust}"
            },
            streak.streak,
            streak.activeToday,
            streak.lastActiveDay,
            streak.activityCheckedAt,
            "${Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()}:${BriefRankingPolicy.contextBucket(now)}",
            BriefSettingsStore.contentFingerprint(context),
            "${BriefSettingsStore.provider(context).storageId}:${BriefOpenAi.method(context)}:" +
                "${BriefOpenAi.selectedModel(context, false)}:${BriefModelPolicy.geminiModel(context, false)}",
            BriefAiCoordinator.nanoModelMode(context).storageId,
            strings.languageTag,
        ).joinToString("|")
    }

    private fun formatGoal(metric: MilestoneMetric, target: Double, strings: BriefStrings): String =
        BriefGoalCopy.value(metric, target, strings)

    private fun briefGoalNoun(metric: MilestoneMetric, context: Context): String = when (metric) {
        MilestoneMetric.VERIFIED_FOLLOWERS -> context.getString(R.string.brief_goal_noun_verified_follower)
        else -> metric.goalNoun(context)
    }
}

internal object BriefGoalCopy {
    fun value(metric: MilestoneMetric, value: Double, strings: BriefStrings): String =
        if (metric == MilestoneMetric.ENGAGEMENT_RATE) NumberFormat.getPercentInstance(strings.locale).apply {
            maximumFractionDigits = 1
        }.format(value) else strings.number(value.toLong())

    fun cardDetail(metric: MilestoneMetric, current: Double?, target: Double, strings: BriefStrings): String {
        val label = when (metric) {
            MilestoneMetric.FOLLOWERS -> strings.followers(target.toLong())
            MilestoneMetric.VERIFIED_FOLLOWERS -> count(target, R.plurals.brief_goal_unit_verified_followers, strings)
            MilestoneMetric.IMPRESSIONS -> count(target, R.plurals.brief_goal_unit_impressions, strings)
            MilestoneMetric.ENGAGEMENT_RATE -> "${value(metric, target, strings)} ${strings.text(metric.goalNounRes)}"
        }
        val progress = MilestonePolicy.progress(current, target)
        return if (current == null || progress == null) strings.text(R.string.brief_goal_card_unknown, label)
            else strings.text(R.string.brief_goal_card_progress, value(metric, current, strings), label, progress)
    }

    fun remainingBody(metric: MilestoneMetric, current: Double, target: Double, strings: BriefStrings): String {
        val remaining = (target - current).coerceAtLeast(0.0)
        val amount = when (metric) {
            MilestoneMetric.FOLLOWERS -> strings.followers(kotlin.math.ceil(remaining).toLong())
            MilestoneMetric.VERIFIED_FOLLOWERS -> count(remaining, R.plurals.brief_goal_unit_verified_followers, strings)
            MilestoneMetric.IMPRESSIONS -> count(remaining, R.plurals.brief_goal_unit_impressions, strings)
            MilestoneMetric.ENGAGEMENT_RATE -> {
                val points = remaining * 100.0
                val formatted = NumberFormat.getNumberInstance(strings.locale).apply {
                    maximumFractionDigits = 1
                    minimumFractionDigits = 0
                }.format(points)
                strings.quantityText(
                    R.plurals.brief_goal_unit_points,
                    if (points == 1.0) 1 else BriefStrings.quantity(kotlin.math.ceil(points).toLong()).coerceAtLeast(2),
                    formatted,
                )
            }
        }
        val targetLabel = if (metric == MilestoneMetric.ENGAGEMENT_RATE) {
            "${(target * 100).toInt()}%"
        } else {
            strings.number(target.toLong())
        }
        val goalNoun = if (metric == MilestoneMetric.VERIFIED_FOLLOWERS) {
            strings.text(R.string.brief_goal_noun_verified_follower)
        } else {
            strings.text(metric.goalNounRes)
        }
        return strings.text(R.string.brief_goal_remaining_body, amount, targetLabel, goalNoun)
    }

    private fun count(value: Double, pluralRes: Int, strings: BriefStrings): String {
        val roundedUp = kotlin.math.ceil(value).toLong()
        return strings.quantityText(pluralRes, BriefStrings.quantity(roundedUp), strings.number(roundedUp))
    }
}

internal object BriefRankingPolicy {
    private const val THEME_EXPOSURE_PENALTY = 5
    private const val CONSECUTIVE_THEME_PENALTY = 3

    internal data class Context(
        val now: Long = System.currentTimeMillis(),
        val previousOrder: List<String> = emptyList(),
    )

    private enum class Theme { PROGRESS, LEARN, PEOPLE, RHYTHM, PLAN }

    /**
     * Rank every eligible card without imposing a card-count limit. Importance is only half
     * the result; the rest describes whether the card is timely and useful in this session.
     */
    fun order(cards: List<BriefCard>, context: Context = Context()): List<BriefCard> {
        val previousPositions = context.previousOrder.withIndex().associate { it.value to it.index }
        val previousLead = context.previousOrder.firstOrNull()
        val remaining = cards.asSequence()
            .filter { it.rankSignals.validUntil <= 0L || context.now <= it.rankSignals.validUntil }
            .map { card ->
                val time = timeRelevance(card.rankSignals, context.now)
                val contextual = (
                    card.rankSignals.contextRelevance.coerceIn(0.0, 1.0) * 0.75 +
                        dayPartRelevance(theme(card.type), context.now) * 0.25 +
                        if (card.action != BriefCardAction.NONE) 0.08 else 0.0
                    ).coerceIn(0.0, 1.0)
                val maintained = card.id == previousLead && card.rankSignals.maintainUntil > context.now
                val result = (
                    card.score.coerceIn(0, 100) / 100.0 * 0.5 +
                        time * 0.25 +
                        contextual * 0.25 +
                        if (maintained) 0.04 else 0.0
                    ).coerceIn(0.0, 1.0)
                card.copy(rankingScore = (result * 100).roundToInt())
            }
            .toMutableList()
        val output = ArrayList<BriefCard>(remaining.size)
        val themeExposure = mutableMapOf<Theme, Int>()

        while (remaining.isNotEmpty()) {
            val lastTheme = output.lastOrNull()?.let { theme(it.type) }
            val next = remaining.sortedWith(
                compareByDescending<BriefCard> { card ->
                    val cardTheme = theme(card.type)
                    card.rankingScore -
                        themeExposure.getOrDefault(cardTheme, 0) * THEME_EXPOSURE_PENALTY -
                        if (cardTheme == lastTheme) CONSECUTIVE_THEME_PENALTY else 0
                }.thenBy { previousPositions[it.id] ?: Int.MAX_VALUE }
                    .thenByDescending { it.rankSignals.occurredAt }
                    .thenBy(BriefCard::id),
            ).first()
            remaining.remove(next)
            val nextTheme = theme(next.type)
            val effectiveScore = next.rankingScore -
                themeExposure.getOrDefault(nextTheme, 0) * THEME_EXPOSURE_PENALTY -
                if (nextTheme == lastTheme) CONSECUTIVE_THEME_PENALTY else 0
            output += next.copy(rankingScore = effectiveScore.coerceIn(0, 100))
            themeExposure[nextTheme] = themeExposure.getOrDefault(nextTheme, 0) + 1
        }
        return output
    }

    fun contextBucket(now: Long = System.currentTimeMillis()): String {
        val hour = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).hour
        return when (hour) {
            in 5..10 -> "morning"
            in 11..16 -> "afternoon"
            in 17..21 -> "evening"
            else -> "night"
        }
    }

    private fun timeRelevance(signals: BriefRankSignals, now: Long): Double {
        val configured = signals.timeRelevance.coerceIn(0.0, 1.0)
        if (signals.occurredAt <= 0L || signals.freshForMillis <= 0L) return configured
        val age = (now - signals.occurredAt).coerceAtLeast(0L)
        val freshness = (1.0 - age.toDouble() / signals.freshForMillis).coerceIn(0.0, 1.0)
        return maxOf(configured, freshness)
    }

    private fun dayPartRelevance(theme: Theme, now: Long): Double = when (contextBucket(now)) {
        "morning" -> when (theme) {
            Theme.PROGRESS -> 1.0
            Theme.PLAN -> 0.9
            Theme.LEARN -> 0.7
            Theme.PEOPLE -> 0.6
            Theme.RHYTHM -> 0.35
        }
        "afternoon" -> when (theme) {
            Theme.PLAN -> 1.0
            Theme.LEARN -> 0.9
            Theme.RHYTHM -> 0.65
            Theme.PROGRESS -> 0.6
            Theme.PEOPLE -> 0.6
        }
        "evening", "night" -> when (theme) {
            Theme.RHYTHM -> 1.0
            Theme.PLAN -> 0.85
            Theme.LEARN -> 0.75
            Theme.PEOPLE -> 0.6
            Theme.PROGRESS -> 0.5
        }
        else -> 0.5
    }

    private fun theme(type: BriefCardType): Theme = when (type) {
        BriefCardType.AUDIENCE_MOMENTUM, BriefCardType.WEEKLY_RECAP,
        BriefCardType.SUMMARY,
        BriefCardType.FOLLOWER_CONTEXT,
        BriefCardType.GROWTH,
        BriefCardType.SLOWDOWN,
        BriefCardType.MILESTONE,
        -> Theme.PROGRESS
        BriefCardType.TOPIC_SPOTLIGHT,
        BriefCardType.CONVERSATION_PULSE, BriefCardType.CONTENT_PATTERN,
        BriefCardType.POST,
        BriefCardType.POST_CONTEXT,
        BriefCardType.WORST_POST,
        BriefCardType.POST_FOLLOW_THROUGH,
        -> Theme.LEARN
        BriefCardType.TOP_FOLLOWER -> Theme.PEOPLE
        BriefCardType.STREAK,
        BriefCardType.INACTIVITY,
        -> Theme.RHYTHM
        BriefCardType.CONTENT_EXPERIMENT,
        BriefCardType.SCHEDULE_GUIDE,
        BriefCardType.POSTING_GUIDE,
        -> Theme.PLAN
    }

    fun growth(today: Long, week: Long, weeklyPercent: Double): Int =
        (68 + today.coerceAtLeast(0).coerceAtMost(25) +
            (week.coerceAtLeast(0).coerceAtMost(50) / 5) +
            weeklyPercent.coerceIn(0.0, 10.0).toInt()).coerceAtMost(99).toInt()

    fun post(post: PostSummary, followers: Long): Int {
        val viewThreshold = maxOf(10_000L, followers * 2).coerceAtLeast(1L)
        val likeThreshold = maxOf(100L, followers / 50).coerceAtLeast(1L)
        val views = (post.views.toDouble() / viewThreshold).coerceIn(0.0, 4.0)
        val likes = (post.likes.toDouble() / likeThreshold).coerceIn(0.0, 4.0)
        return (72 + maxOf(views, likes) * 6).toInt().coerceAtMost(98)
    }

    fun worstPost(post: PostSummary, analytics: PostAnalytics): Int {
        val baseline = PostAgeComparison.baseline(post, analytics)
        val viewGap = (1.0 - (baseline?.ratio(post, PostSummary::views) ?: 1.0)).coerceIn(0.0, 1.0)
        val engagementGap = (1.0 - (baseline?.ratio(post, PostSummary::engagements) ?: 1.0)).coerceIn(0.0, 1.0)
        return (78 + maxOf(viewGap, engagementGap) * 10).toInt().coerceAtMost(88)
    }

    fun slowdown(recent: Long, prior: Long, today: Long): Int {
        val lostPace = (prior - recent).coerceAtLeast(0)
        return (68 + lostPace.coerceAtMost(20) + if (today < 0) 8 else 0)
            .coerceAtMost(96)
            .toInt()
    }

    fun milestone(progress: Int, state: MilestonePerformanceState): Int {
        val stateBoost = when (state) {
            MilestonePerformanceState.ACCELERATING -> 3
            MilestonePerformanceState.DECELERATING -> 7
            MilestonePerformanceState.NEUTRAL -> 0
        }
        return (52 + progress / 2 + stateBoost).coerceAtMost(100)
    }

    fun streak(days: Int, activeToday: Boolean): Int =
        (if (activeToday) 58 else 76) + days.coerceAtMost(20) / 2
}

internal object BriefActivityPolicy {
    fun shouldStart(
        snapshot: com.tjg.twidget.data.StreakSnapshot,
        today: LocalDate = LocalDate.now(),
    ): Boolean {
        if (snapshot.streak > 0) return false
        val lastDay = snapshot.lastActiveDay?.let { value -> runCatching { LocalDate.parse(value) }.getOrNull() }
        if (lastDay != null) return ChronoUnit.DAYS.between(lastDay, today) > 3
        if (!snapshot.activityComplete || snapshot.activityCheckedAt <= 0L || snapshot.activityWindowStartAt <= 0L) return false
        val windowStart = Instant.ofEpochMilli(snapshot.activityWindowStartAt)
            .atZone(ZoneId.systemDefault()).toLocalDate()
        return ChronoUnit.DAYS.between(windowStart, today) > 3
    }
}
