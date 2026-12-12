package com.tjg.twidget.providers

import com.tjg.twidget.followers.TopFollower
import com.tjg.twidget.followers.rankedTopFollowers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TwitterApisClientTest {
    @Test fun nullProfileAndCursorAliasesFallThrough() {
        val profile = TwitterApisClient.parseProfile(
            """{"data":{"username":null,"screen_name":"person","name":"Person"}}""", "fallback",
        )
        assertEquals("person", profile.userName)
        val page = TwitterApisClient.parseTimelinePage("""{"tweets":[],"next_cursor":null,"nextCursor":"next"}""")
        assertEquals("next", page.nextCursor)
        val lastPage = TwitterApisClient.parseTimelinePage("""{"tweets":[],"next_cursor":null}""")
        assertEquals("", lastPage.nextCursor)
        assertFalse(lastPage.hasMore)
    }

    @Test
    fun parsesProfileMetrics() {
        val profile = TwitterApisClient.parseProfile(
            """{"data":{"username":"person","name":"Person","followers_count":9000,"following_count":25,"tweet_count":300,"favourites_count":40,"profile_image_url":"https://pbs.twimg.com/a_normal.jpg","is_blue_verified":true,"protected":false}}""",
            "fallback",
        )

        assertEquals("person", profile.userName)
        assertEquals(9_000L, profile.followersCount)
        assertEquals(25L, profile.followingsCount)
        assertEquals(300L, profile.statusesCount)
        assertEquals(40L, profile.likeCount)
        assertTrue(profile.isVerified == true)
        assertTrue(profile.isPrivate == false)
        assertTrue(profile.profileImage.contains("_400x400."))
    }

    @Test
    fun parsesNestedGraphProfileShape() {
        val profile = TwitterApisClient.parseProfile(
            """{"data":{"user":{"result":{"legacy":{"screen_name":"nested","name":"Nested User","followers_count":77,"friends_count":8,"statuses_count":9,"favourites_count":10,"profile_image_url_https":"https://pbs.twimg.com/n_normal.jpg","verified":false,"protected":true}}}}}""",
            "fallback",
        )

        assertEquals("nested", profile.userName)
        assertEquals(77L, profile.followersCount)
        assertEquals(8L, profile.followingsCount)
        assertTrue(profile.isPrivate == true)
    }

    @Test
    fun insecureTwimgAvatarIsUpgradedToHttps() {
        assertEquals(
            "https://pbs.twimg.com/profile_images/1/photo_400x400.png",
            TwitterApisClient.highResolutionAvatar("http://pbs.twimg.com/profile_images/1/photo_normal.png"),
        )
    }

    @Test
    fun parsesTimelinePageAndExplicitCompletionFlag() {
        val page = TwitterApisClient.parseTimelinePage(
            """{"tweets":[{"id":"1","text":"Hello"}],"has_more":false,"next_cursor":"cursor"}""",
        )

        assertEquals(listOf("1"), page.tweets.map { it.optString("id") })
        assertEquals("cursor", page.nextCursor)
        assertFalse(page.hasMore)
    }

    @Test
    fun parsesNestedTimelineAndCamelCasePagination() {
        val page = TwitterApisClient.parseTimelinePage(
            """{"data":{"tweets":[{"id":"2"}],"hasMore":true,"nextCursor":"next"}}""",
        )

        assertEquals("2", page.tweets.single().optString("id"))
        assertEquals("next", page.nextCursor)
        assertTrue(page.hasMore)
    }

    @Test
    fun rankingKeepsLargestUniqueAccounts() {
        val users = listOf(
            follower("1", "small", 10),
            follower("2", "largest", 1_000),
            follower("1", "duplicate", 999),
            follower("3", "middle", 100),
        )

        val ranked = rankedTopFollowers(users, limit = 2)

        assertEquals(listOf("largest", "middle"), ranked.map { it.username })
        assertFalse(ranked.any { it.username == "duplicate" })
    }

    private fun follower(id: String, username: String, followers: Long) = TopFollower(
        id = id,
        username = username,
        name = username,
        followers = followers,
        verified = false,
        avatarUrl = "",
    )
}
