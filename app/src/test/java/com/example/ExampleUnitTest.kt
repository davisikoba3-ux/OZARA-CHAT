package com.example

import com.example.crypto.MobiLabsCrypto
import com.example.data.LiveTvCatalog
import com.example.data.LocalLinkBrowserStore
import com.example.data.LocalLinkCategory
import com.example.data.OzaraBrowserAdBlocker
import com.ozara.plus.auth.AccountManager
import com.ozara.plus.models.LinkDetection
import com.ozara.plus.models.OzaraFormatters
import com.ozara.plus.utils.OzaraRepository
import com.ozara.plus.utils.TvFilterCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun usernameValidationAndAutoGenerationWorkCorrectly() {
        assertNull(AccountManager.validateUsernameFormat("ozara_user.1"))
        assertNotNull(AccountManager.validateUsernameFormat(""))
        assertNotNull(AccountManager.validateUsernameFormat("ab"))
        assertNotNull(AccountManager.validateUsernameFormat("bad user"))
        assertNotNull(AccountManager.validateUsernameFormat("user!name"))
        assertNotNull(AccountManager.validateUsernameFormat("a".repeat(21)))

        val suggestions = AccountManager.manualSuggestionsFor("sarah")
        assertEquals(3, suggestions.size)

        val auto = AccountManager.autoGenerateUsername("Sarah Namukasa!")
        assertEquals("sarah_namukasa", auto)
        assertNull(AccountManager.validateUsernameFormat(auto))
    }

    @Test
    fun tvAndRadioCatalogContainsAllCategoriesAndEpg() {
        val channels = OzaraRepository.getAllTvAndRadioChannels()
        assertTrue(channels.size >= LiveTvCatalog.channels.size + 4)
        assertTrue(channels.any { it.categoryTag == TvFilterCategory.NEWS })
        assertTrue(channels.any { it.categoryTag == TvFilterCategory.SPORTS })
        assertTrue(channels.any { it.categoryTag == TvFilterCategory.MOVIES })
        assertTrue(channels.any { it.categoryTag == TvFilterCategory.MUSIC })
        assertTrue(channels.any { it.categoryTag == TvFilterCategory.RADIO && it.isRadioAudioOnly })
        assertTrue(channels.all { it.epgNow.isNotBlank() && it.epgNext.isNotBlank() })
    }

    @Test
    fun browserAdBlockerAndLinkNormalizerWork() {
        assertTrue(OzaraBrowserAdBlocker.isAdOrTrackerUrl("https://googleads.g.doubleclick.net/pagead/id"))
        assertTrue(OzaraBrowserAdBlocker.isAdOrTrackerUrl("https://cdn.taboola.com/libtrc/feed.js"))
        assertFalse(OzaraBrowserAdBlocker.isAdOrTrackerUrl("https://www.google.com/search?q=ozara"))
        assertFalse(OzaraBrowserAdBlocker.isAdOrTrackerUrl("https://freetv.studio/embed/MUTV.uk"))

        assertEquals(
            "https://example.com/live/stream.m3u8",
            LocalLinkBrowserStore.normalizeUrl("example.com/live/stream.m3u8")
        )
        assertEquals(
            LocalLinkCategory.TV_STREAM,
            LocalLinkBrowserStore.detectCategory("https://cdn.example.com/stream.m3u8")
        )
        val spans = LinkDetection.findUrlSpans("Watch https://freetv.studio/embed/MUTV.uk right now")
        assertEquals(1, spans.size)
        assertEquals("https://freetv.studio/embed/MUTV.uk", spans.first().normalizedUrl)
        assertEquals(listOf("https://ozara.me/davis"), LinkDetection.extractUrls("Check https://ozara.me/davis now"))
    }

    @Test
    fun formattersAndEmojiCatalogWorkWithoutAiOrCinema() {
        assertEquals("3:05", OzaraFormatters.formatDuration(185))
        assertEquals("24 hours", OzaraFormatters.formatDisappearingLabel(86_400))
        assertEquals(6, com.ozara.plus.models.EmojiCatalog.quickReactions.size)
        assertTrue(com.ozara.plus.models.EmojiCatalog.categories.first().title.contains("Purple"))
        assertTrue(com.ozara.plus.models.EmojiCatalog.categories.size >= 10)
        assertTrue(com.ozara.plus.models.EmojiCatalog.animatedPacks.size >= 24)
        assertTrue(com.ozara.plus.models.EmojiCatalog.quickReactions.contains("💜"))
        assertTrue(com.ozara.plus.models.EmojiCatalog.quickReactions.contains("🔮"))
        assertTrue(com.ozara.plus.models.EmojiCatalog.quickReactions.contains("👾"))

        assertEquals(1, com.ozara.plus.models.EmojiCatalog.extractStandaloneEmojiCount("💜"))
        assertEquals(3, com.ozara.plus.models.EmojiCatalog.extractStandaloneEmojiCount("😂🔥🥳"))
        assertEquals(0, com.ozara.plus.models.EmojiCatalog.extractStandaloneEmojiCount("😂🔥🥳🚀"))
        assertEquals(0, com.ozara.plus.models.EmojiCatalog.extractStandaloneEmojiCount("hello 💜"))
        assertEquals(0, com.ozara.plus.models.EmojiCatalog.extractStandaloneEmojiCount("123"))
    }

    @Test
    fun adminLockAndRealDefaultsEnforced() {
        assertTrue(com.ozara.plus.firebase.OzaraCountryControl.isBossAdminEmail("davisikoba3@gmail.com"))
        assertTrue(com.ozara.plus.firebase.OzaraCountryControl.isBossAdminEmail("  DavisIkoba3@Gmail.com "))
        assertFalse(com.ozara.plus.firebase.OzaraCountryControl.isBossAdminEmail("other@gmail.com"))
        assertFalse(com.ozara.plus.firebase.OzaraCountryControl.isBossAdminEmail(null))

        val acc = com.ozara.plus.database.AccountEntity(uid = "u1", username = "u1", displayName = "U1")
        assertEquals(0, acc.followersCount)
        assertEquals(0, acc.followingCount)
        assertFalse(acc.isVerified)
        assertFalse(acc.isSuspended)

        val thread = com.ozara.plus.database.ChatThreadEntity(
            chatId = "c1",
            peerUid = "p1",
            peerName = "P1",
            peerHandle = "@p1"
        )
        assertFalse(thread.isOnline)
        assertFalse(thread.isPeerVerified)
    }

    @Test
    fun safetyNumberIsSymmetricAndDeterministic() {
        val s1 = MobiLabsCrypto.computeSafetyNumber("PUB_KEY_A", "PUB_KEY_B")
        val s2 = MobiLabsCrypto.computeSafetyNumber("PUB_KEY_B", "PUB_KEY_A")
        val s3 = MobiLabsCrypto.computeSafetyNumber("PUB_KEY_A", "PUB_KEY_C")
        assertEquals(s1, s2)
        assertNotEquals(s1, s3)
    }

    @Test
    fun notificationStackingDedupeAndSummaryWork() {
        val list = mutableListOf<com.ozara.plus.notifications.OzaraNotificationManager.ConversationEntry>()
        val t0 = 1_000_000L
        assertTrue(
            com.ozara.plus.notifications.OzaraNotificationManager.appendConversationEntry(
                list,
                com.ozara.plus.notifications.OzaraNotificationManager.ConversationEntry("Alice", "Hey", t0, false)
            )
        )
        // Duplicate arrival from dual FCM + snapshot listener within 2s is ignored
        assertFalse(
            com.ozara.plus.notifications.OzaraNotificationManager.appendConversationEntry(
                list,
                com.ozara.plus.notifications.OzaraNotificationManager.ConversationEntry("Alice", "Hey", t0 + 800L, false)
            )
        )
        // Inline reply is never deduped and stays appended right after incoming message
        assertTrue(
            com.ozara.plus.notifications.OzaraNotificationManager.appendConversationEntry(
                list,
                com.ozara.plus.notifications.OzaraNotificationManager.ConversationEntry("You", "Hey", t0 + 900L, true)
            )
        )
        assertEquals(2, list.size)

        for (i in 1..10) {
            com.ozara.plus.notifications.OzaraNotificationManager.appendConversationEntry(
                list,
                com.ozara.plus.notifications.OzaraNotificationManager.ConversationEntry("Alice", "Msg $i", t0 + i * 3000L, false)
            )
        }
        assertEquals(com.ozara.plus.notifications.OzaraNotificationManager.MAX_HISTORY_MESSAGES, list.size)
        assertEquals("Msg 10", list.last().text)

        assertEquals(
            "Alice: See you soon",
            com.ozara.plus.notifications.OzaraNotificationManager.formatSummaryLine("Alice", "See you soon", false, false)
        )
        assertEquals(
            "You → Alice: On my way",
            com.ozara.plus.notifications.OzaraNotificationManager.formatSummaryLine("Alice", "On my way", true, false)
        )
        assertEquals(
            "New message",
            com.ozara.plus.notifications.OzaraNotificationManager.formatSummaryLine("Alice", "Secret", false, true)
        )
        assertEquals(
            "com.ozara.plus.ACTION_INLINE_REPLY",
            com.ozara.plus.notifications.OzaraNotificationActionReceiver.ACTION_INLINE_REPLY
        )
        assertEquals(
            "com.ozara.plus.ACTION_DISMISS_CHAT",
            com.ozara.plus.notifications.OzaraNotificationActionReceiver.ACTION_DISMISS_CHAT
        )
    }

    @Test
    fun linkModerationAndSupabaseValidationWork() {
        val norm = com.ozara.plus.moderation.OzaraLinkModeration.normalizeHostOrPattern("https://www.Example-Spam.com/phish/")
        assertEquals("example-spam.com/phish" to "example-spam.com", norm)
        assertNull(com.ozara.plus.moderation.OzaraLinkModeration.normalizeHostOrPattern("javascript:alert(1)"))
        assertNull(com.ozara.plus.moderation.OzaraLinkModeration.normalizeHostOrPattern("data:text/html,hi"))

        val domainRule = com.ozara.plus.moderation.ModeratedLinkRule(
            id = "r1",
            pattern = "spam-site.com",
            host = "spam-site.com",
            status = com.ozara.plus.moderation.LinkModerationStatus.BLOCKED,
            reason = "Phishing"
        )
        assertTrue(com.ozara.plus.moderation.OzaraLinkModeration.matchesRule("https://spam-site.com/a", domainRule))
        assertTrue(com.ozara.plus.moderation.OzaraLinkModeration.matchesRule("http://sub.spam-site.com/login", domainRule))
        assertFalse(com.ozara.plus.moderation.OzaraLinkModeration.matchesRule("https://safe-site.com", domainRule))

        val pathRule = domainRule.copy(pattern = "example.org/bad")
        assertTrue(com.ozara.plus.moderation.OzaraLinkModeration.matchesRule("https://example.org/bad/page", pathRule.copy(host = "example.org")))
        assertFalse(com.ozara.plus.moderation.OzaraLinkModeration.matchesRule("https://example.org/good", pathRule.copy(host = "example.org")))

        assertTrue(com.ozara.plus.supabase.OzaraSupabaseClient.isValidHttpsEndpoint("https://abcxyz.supabase.co"))
        assertFalse(com.ozara.plus.supabase.OzaraSupabaseClient.isValidHttpsEndpoint("SUPABASE_URL_DEFAULT_VALUE"))
        assertFalse(com.ozara.plus.supabase.OzaraSupabaseClient.isValidHttpsEndpoint("http://abcxyz.supabase.co"))
        assertFalse(com.ozara.plus.supabase.OzaraSupabaseClient.isValidHttpsEndpoint("https://127.0.0.1"))
        assertFalse(com.ozara.plus.supabase.OzaraSupabaseClient.isValidHttpsEndpoint("https://192.168.1.5"))
    }
}


