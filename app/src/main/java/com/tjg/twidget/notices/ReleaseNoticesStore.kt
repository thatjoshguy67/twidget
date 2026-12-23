package com.tjg.twidget.notices

import android.content.Context
import com.tjg.twidget.update.ReleaseNotice
import org.json.JSONArray
import org.json.JSONObject

data class CachedReleaseNotices(
    val notices: List<ReleaseNotice>,
    val cachedAt: Long,
)

object ReleaseNoticesStore {
    private const val PREFS = "twidget_release_notices"
    private const val KEY_NOTICES = "notices"
    private const val KEY_CACHED_AT = "cached_at"
    private const val KEY_LAST_SEEN_TAG = "last_seen_tag"

    private var cachedRaw: String? = null
    private var cachedAtValue: Long = -1L
    private var cachedResult: CachedReleaseNotices? = null

    fun visible(context: Context): List<ReleaseNotice> =
        UpcomingReleaseNotes.merge(UpcomingReleaseNotes.read(context), cached(context).notices)

    @Synchronized
    fun cached(context: Context): CachedReleaseNotices {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_NOTICES, null) ?: return CachedReleaseNotices(emptyList(), 0L)
        val cachedAt = prefs.getLong(KEY_CACHED_AT, 0L)
        val existing = cachedResult
        if (existing != null && cachedRaw == raw && cachedAtValue == cachedAt) return existing
        val notices = runCatching {
            val array = JSONArray(raw)
            List(array.length()) { index ->
                val item = array.getJSONObject(index)
                ReleaseNotice(
                    tag = item.getString("tag"),
                    title = item.getString("title"),
                    body = item.optString("body"),
                    url = item.getString("url"),
                    prerelease = item.optBoolean("prerelease"),
                    publishedAt = item.optString("publishedAt"),
                )
            }
        }.getOrDefault(emptyList())
        return CachedReleaseNotices(notices, cachedAt).also {
            cachedRaw = raw
            cachedAtValue = cachedAt
            cachedResult = it
        }
    }

    fun save(context: Context, notices: List<ReleaseNotice>, now: Long = System.currentTimeMillis()) {
        val encoded = JSONArray(notices.filterNot { it.upcoming }.map { notice ->
            JSONObject()
                .put("tag", notice.tag)
                .put("title", notice.title)
                .put("body", notice.body)
                .put("url", notice.url)
                .put("prerelease", notice.prerelease)
                .put("publishedAt", notice.publishedAt)
        }).toString()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_NOTICES, encoded)
            .putLong(KEY_CACHED_AT, now)
            .apply()
    }

    fun hasUnseen(context: Context): Boolean {
        val latestTag = cached(context).notices.firstOrNull()?.tag
        val lastSeenTag = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LAST_SEEN_TAG, null)
        return hasUnseen(latestTag, lastSeenTag)
    }

    fun markCurrentAsSeen(context: Context) {
        if (com.tjg.twidget.data.TwidgetStore.forceShowBadges(context)) return
        val latestTag = cached(context).notices.firstOrNull()?.tag ?: return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LAST_SEEN_TAG, latestTag)
            .apply()
    }

    internal fun hasUnseen(latestTag: String?, lastSeenTag: String?): Boolean =
        !latestTag.isNullOrBlank() && latestTag != lastSeenTag
}

object ReleaseNoticeText {
    fun summary(markdown: String): String {
        val blocks = ReleaseNoticeMarkdown.parseBlocks(markdown)
        val paragraph = blocks.firstOrNull { it.kind == ReleaseNoticeMarkdown.LineKind.PARAGRAPH }
        val text = paragraph?.content ?: blocks.filter {
            it.kind == ReleaseNoticeMarkdown.LineKind.BULLET || it.kind == ReleaseNoticeMarkdown.LineKind.ORDERED
        }.take(3).joinToString(" ") { it.content }
        return plainText(text).replace(Regex("\\s+"), " ").trim()
    }

    fun plainText(markdown: String): String = markdown
        .replace(Regex("(?m)^#{1,6}\\s*"), "")
        .replace(Regex("!\\[([^]]*)]\\([^)]+\\)"), "$1")
        .replace(Regex("\\[([^]]+)]\\([^)]+\\)"), "$1")
        .replace(Regex("[*_]{1,2}([^*_]+)[*_]{1,2}"), "$1")
        .replace(Regex("(?m)^\\s*[-*+]\\s+"), "• ")
        .replace(Regex("\\n{3,}"), "\n\n")
        .trim()
}
