package com.ozara.plus

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import androidx.core.content.ContextCompat
import com.example.OliOtyaApplication
import com.example.R
import com.example.data.LiveTvCatalog
import com.example.data.LiveTvPlaybackConfig
import com.example.data.TvCategory
import com.example.data.TvChannel
import com.ozara.plus.activities.AdminSection
import com.ozara.plus.activities.AdminStudioActivity
import com.ozara.plus.activities.AppLockActivity
import com.ozara.plus.activities.CallActivity
import com.ozara.plus.activities.ChatActivity
import com.ozara.plus.activities.LiveBroadcastActivity
import com.ozara.plus.activities.MainActivity
import com.ozara.plus.activities.SettingsActivity
import com.ozara.plus.activities.SignupActivity
import com.ozara.plus.activities.SplashActivity
import com.ozara.plus.audio.OzaraGlobalAudioManager
import com.ozara.plus.database.AccountEntity
import com.ozara.plus.database.OzaraDatabase
import com.ozara.plus.database.StatusEntity
import com.ozara.plus.firebase.OzaraCountryControl
import com.ozara.plus.notifications.OzaraNotificationManager
import com.ozara.plus.status.StatusCreatorActivity
import com.ozara.plus.status.StatusRailAdapter
import com.ozara.plus.tv.LiveTvHealthStore
import com.ozara.plus.tv.TvActivity
import com.ozara.plus.utils.AppLockManager
import com.ozara.plus.utils.ChatWallpaperStore
import com.ozara.plus.utils.OzaraAppUpdateManager
import com.ozara.plus.utils.OzaraNumberManager
import com.ozara.plus.utils.OzaraRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = OliOtyaApplication::class, sdk = [24, 34])
class StartupAndAndroid7Test {

    @Test
    fun startupApplicationAndSignupActivityDoNotCrashOnApi24AndApi34() {
        val app = RuntimeEnvironment.getApplication()
        assertNotNull(app)

        val splash = Robolectric.buildActivity(SplashActivity::class.java)
            .create().start().resume().get()
        assertNotNull(splash)
        assertFalse(splash.isFinishing)
        assertNotNull(ContextCompat.getDrawable(app, R.drawable.bg_splash_window))
        assertNotNull(ContextCompat.getDrawable(app, R.drawable.bg_splash_glow))

        val controller = Robolectric.buildActivity(SignupActivity::class.java)
        val activity = controller.create().start().resume().get()
        assertNotNull(activity)
        assertTrue(!activity.isFinishing)
        assertNotNull(activity.findViewById<android.view.View>(R.id.vpXIntro))
        assertNotNull(activity.findViewById<android.view.View>(R.id.btnWelcomeLogIn))
        assertNotNull(ContextCompat.getDrawable(app, R.drawable.bg_x_input_box))
        assertNotNull(ContextCompat.getDrawable(app, R.drawable.bg_x_outline_pill_28))
    }

    @Test
    fun coreActivitiesAndMonochromeIconsInflateSafelyOnApi24AndApi34() {
        val app = RuntimeEnvironment.getApplication()
        assertNotNull(ContextCompat.getDrawable(app, R.mipmap.ic_launcher))
        assertNotNull(ContextCompat.getDrawable(app, R.drawable.ic_launcher_monochrome))
        assertNotNull(ContextCompat.getDrawable(app, R.drawable.ic_notif_ozara))
        assertNotNull(ContextCompat.getDrawable(app, R.drawable.ic_ozara_o_plus_logo))
        assertNotNull(ContextCompat.getDrawable(app, R.drawable.ic_bluetick_verified_16))
        assertNotNull(ContextCompat.getDrawable(app, R.drawable.wp_wa_doodle_dark))
        assertNotNull(ContextCompat.getDrawable(app, R.drawable.wp_wa_obsidian_teal))
        assertNotNull(ContextCompat.getDrawable(app, R.drawable.wp_wa_midnight_navy))
        assertNotNull(ContextCompat.getDrawable(app, R.drawable.wp_wa_emerald_night))
        assertNotNull(ContextCompat.getDrawable(app, R.drawable.wp_wa_carbon_black))
        assertNotNull(ContextCompat.getDrawable(app, R.drawable.wp_wa_deep_plum))

        val main = Robolectric.buildActivity(MainActivity::class.java).create().get()
        assertNotNull(main)

        val settings = Robolectric.buildActivity(SettingsActivity::class.java).create().start().resume().get()
        assertNotNull(settings)

        val appLock = Robolectric.buildActivity(
            AppLockActivity::class.java,
            Intent(app, AppLockActivity::class.java).putExtra(AppLockActivity.EXTRA_MODE, AppLockActivity.MODE_SET_PIN)
        ).create().start().resume().get()
        assertNotNull(appLock)

        // Strict single-admin rule: unauthorized launches must finish immediately
        val admin = Robolectric.buildActivity(AdminStudioActivity::class.java).create().get()
        assertNotNull(admin)
        assertTrue(admin.isFinishing)

        val tv = Robolectric.buildActivity(TvActivity::class.java).create().start().resume().get()
        assertNotNull(tv)

        val chat = Robolectric.buildActivity(
            ChatActivity::class.java,
            Intent(app, ChatActivity::class.java).putExtra(ChatActivity.EXTRA_CHAT_ID, "test_chat")
        ).create().get()
        assertNotNull(chat)
    }

    @Test
    fun bossAdminAccessAppUpdateAndWhiteStatusPageVerifyCleanly() {
        val app = RuntimeEnvironment.getApplication()
        assertTrue(OzaraCountryControl.isBossAdminEmail("davisikoba3@gmail.com"))
        assertTrue(OzaraCountryControl.isBossAdminEmail("DAVISIKOBA3@GMAIL.COM"))
        assertFalse(OzaraCountryControl.isBossAdminEmail("other@gmail.com"))
        assertFalse(OzaraCountryControl.isBossAdminEmail(null))

        assertTrue(OzaraAppUpdateManager.isNewerVersion("4.1.0", "4.0.0"))
        assertFalse(OzaraAppUpdateManager.isNewerVersion("4.0.0", "4.0.0"))
        assertFalse(OzaraAppUpdateManager.isNewerVersion("3.9.9", "4.0.0"))
        assertTrue(OzaraAppUpdateManager.isValidUpdateUrl("https://drive.google.com/file/d/abc123/view"))
        assertFalse(OzaraAppUpdateManager.isValidUpdateUrl("not-a-url"))

        val themedCtx = ContextThemeWrapper(app, R.style.Theme_OzaraBlackBlue)
        val updatesView = LayoutInflater.from(themedCtx).inflate(R.layout.fragment_updates, null, false)
        assertEquals(Color.WHITE, (updatesView.background as? ColorDrawable)?.color)
        assertNotNull(updatesView.findViewById<android.view.View>(R.id.btnCreateVideoStatus))
        assertNotNull(updatesView.findViewById<android.view.View>(R.id.btnCreateTextStatus))

        val miniBarView = LayoutInflater.from(themedCtx).inflate(R.layout.view_mini_audio_player, null, false)
        assertNotNull(miniBarView.findViewById<android.view.View>(R.id.seekMiniAudio))
        OzaraGlobalAudioManager.setVolume(0.5f)
        OzaraGlobalAudioManager.stopAndHide()
        assertFalse(OzaraGlobalAudioManager.state.value.isVisible)
    }

    @Test
    fun whatsappWallpaperCompressionApplyAndResetWorkSafelyOnAndroid7() {
        val app = RuntimeEnvironment.getApplication()
        assertTrue(ChatWallpaperStore.bundledOptions.any { it.key == "WA_DOODLE_DARK" })
        val initial = ChatWallpaperStore.resolve(app, "c1_fresh")
        assertEquals("WA_DOODLE_DARK", initial.key)
        assertFalse(initial.isPerChat)

        ChatWallpaperStore.applyToAll(app, "c1", "WA_MIDNIGHT_NAVY", 25, "DEEP_BLUE")
        val resolvedGlobal = ChatWallpaperStore.resolve(app, "c1")
        assertEquals("WA_MIDNIGHT_NAVY", resolvedGlobal.key)
        assertEquals(25, resolvedGlobal.dimPercent)
        assertEquals("DEEP_BLUE", resolvedGlobal.bubbleAccentKey)
        assertFalse(resolvedGlobal.isPerChat)

        ChatWallpaperStore.applyToChat(app, "c1", "BLACK", 10, "BLUE")
        val resolvedChat = ChatWallpaperStore.resolve(app, "c1")
        assertEquals("BLACK", resolvedChat.key)
        assertTrue(resolvedChat.isPerChat)

        ChatWallpaperStore.applyToAll(app, "c1", "WA_DOODLE_DARK", 42, "BLUE")
        val reset = ChatWallpaperStore.resolve(app, "c1")
        assertEquals("WA_DOODLE_DARK", reset.key)
        assertFalse(reset.isPerChat)
    }

    @Test
    fun appLockNotificationsAndLiveTvReliabilityWorkOnApi24AndApi34() {
        val app = RuntimeEnvironment.getApplication()

        AppLockManager.setPin(app, "246810")
        assertTrue(AppLockManager.isEnabled(app))
        assertTrue(AppLockManager.verifyPin(app, "246810"))
        assertFalse(AppLockManager.verifyPin(app, "111111"))
        AppLockManager.disableLock(app)
        assertFalse(AppLockManager.isEnabled(app))

        OzaraNotificationManager.showMessageNotification(
            context = app,
            chatId = "notif_test_chat",
            senderName = "Test Sender",
            messageText = "Hello Android 7",
            unreadCount = 1,
            forceShowEvenIfForeground = true
        )
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            val nm = app.getSystemService(android.app.NotificationManager::class.java)
            val ch = nm?.getNotificationChannel(OzaraNotificationManager.CHANNEL_MESSAGES)
            assertNotNull(ch)
            assertEquals(android.app.NotificationManager.IMPORTANCE_HIGH, ch?.importance)
            assertTrue(ch?.shouldVibrate() == true)
        }

        val headers = LiveTvPlaybackConfig.hlsRequestHeaders("https://broadcaster.example/")
        assertEquals("https://broadcaster.example/", headers["Referer"])

        LiveTvHealthStore.markOffline("ug_ntv")
        assertTrue(LiveTvHealthStore.isOffline("ug_ntv"))
        LiveTvHealthStore.markWorking("ug_ntv")
        assertFalse(LiveTvHealthStore.isOffline("ug_ntv"))

        LiveTvCatalog.resetToDefaults(app)
        assertTrue(LiveTvCatalog.allAvailableChannels().size >= 45)
        val firstId = LiveTvCatalog.channels.first().id
        LiveTvCatalog.setChannelEnabled(firstId, false)
        assertFalse(LiveTvCatalog.isChannelEnabled(firstId))

        val added = TvChannel(
            id = "test_ch_99",
            name = "Admin Test Live",
            url = "https://example.com/live.m3u8",
            category = TvCategory.UGANDA,
            country = "Uganda"
        )
        LiveTvCatalog.addCustomChannel(added)
        val cloudMap = LiveTvCatalog.buildCloudCatalogMap()

        LiveTvCatalog.resetToDefaults(app)
        assertTrue(LiveTvCatalog.isChannelEnabled(firstId))

        LiveTvCatalog.applyCloudCatalogMap(cloudMap)
        assertFalse(LiveTvCatalog.isChannelEnabled(firstId))
        assertTrue(LiveTvCatalog.activeChannelsFlow.value.any { it.id == "test_ch_99" })
        LiveTvCatalog.resetToDefaults(app)
    }

    @Test
    fun redMonochromeNotificationsCountriesStatusStudioAndWhatsAppFeaturesVerifyCleanly() {
        val app = RuntimeEnvironment.getApplication()
        val themedCtx = ContextThemeWrapper(app, R.style.Theme_OzaraBlackBlue)

        // Red monochrome notification accent & badge bitmap
        val redAccent = OzaraNotificationManager.MONOCHROME_NOTIF_ACCENT
        assertTrue(Color.red(redAccent) > 180)
        assertTrue(Color.red(redAccent) > Color.blue(redAccent) * 2)
        assertEquals(ContextCompat.getColor(app, R.color.ozara_notif_red), redAccent)
        val badge = OzaraNotificationManager.createMonochromeSenderBadge("Davis")
        assertNotNull(badge)
        assertEquals(128, badge.width)
        assertEquals(128, badge.height)

        // Full countries catalog & Admin All Countries section
        assertTrue(OzaraNumberManager.allCountries.size >= 190)
        assertTrue(AdminSection.entries.contains(AdminSection.ALL_COUNTRIES))

        // StatusCreatorActivity studio controls inflate safely on API 24 & 34
        val statusStudio = Robolectric.buildActivity(StatusCreatorActivity::class.java)
            .create().start().resume().get()
        assertNotNull(statusStudio)
        assertNotNull(statusStudio.findViewById<android.view.View>(R.id.tabModeText))
        assertNotNull(statusStudio.findViewById<android.view.View>(R.id.tabModePhoto))
        assertNotNull(statusStudio.findViewById<android.view.View>(R.id.tabModeVideo))
        assertNotNull(statusStudio.findViewById<android.view.View>(R.id.btnPostStatus))
        assertNotNull(statusStudio.findViewById<android.view.View>(R.id.mediaEmptyCard))

        // WhatsApp Chat filter pills & Calls Call Link + Clear Log
        val chatsView = LayoutInflater.from(themedCtx).inflate(R.layout.fragment_chats, null, false)
        assertNotNull(chatsView.findViewById<android.view.View>(R.id.chipChatsAll))
        assertNotNull(chatsView.findViewById<android.view.View>(R.id.chipChatsUnread))
        assertNotNull(chatsView.findViewById<android.view.View>(R.id.chipChatsFavorites))
        assertNotNull(chatsView.findViewById<android.view.View>(R.id.chipChatsGroups))
        assertNotNull(chatsView.findViewById<android.view.View>(R.id.chipChatsArchived))

        val callsView = LayoutInflater.from(themedCtx).inflate(R.layout.fragment_calls, null, false)
        assertNotNull(callsView.findViewById<android.view.View>(R.id.rowCreateCallLink))
        assertNotNull(callsView.findViewById<android.view.View>(R.id.btnClearCalls))
    }

    @Test
    fun callAutoAcceptWebRtcLiveAllStatusesCarouselAndIntroSlidesWorkCleanly() {
        val app = RuntimeEnvironment.getApplication()
        val themedCtx = ContextThemeWrapper(app, R.style.Theme_OzaraBlackBlue)

        // Incoming call with autoAccept flag from notification Answer button
        val incomingCallIntent = Intent(app, CallActivity::class.java).apply {
            putExtra(CallActivity.EXTRA_CALL_ID, "call_test_auto_accept")
            putExtra(CallActivity.EXTRA_IS_INCOMING, true)
            putExtra(CallActivity.EXTRA_AUTO_ACCEPT, true)
            putExtra(CallActivity.EXTRA_PEER_UID, "peer_123")
            putExtra(CallActivity.EXTRA_PEER_NAME, "Sarah")
            putExtra(CallActivity.EXTRA_CALL_TYPE, "VIDEO")
        }
        val callActivity = Robolectric.buildActivity(CallActivity::class.java, incomingCallIntent)
            .create().get()
        assertNotNull(callActivity)
        assertNotNull(callActivity.findViewById<android.view.View>(R.id.btnCallEnd))
        assertNotNull(callActivity.findViewById<android.view.View>(R.id.btnCallAccept))

        // WebRTC Live Broadcast viewer screen & Live layout inflate safely
        val liveIntent = Intent(app, LiveBroadcastActivity::class.java).apply {
            putExtra(LiveBroadcastActivity.EXTRA_ROOM_ID, "live_room_test")
            putExtra(LiveBroadcastActivity.EXTRA_IS_HOST, false)
            putExtra(LiveBroadcastActivity.EXTRA_LIVE_TITLE, "Kampala Night Live")
        }
        val liveActivity = Robolectric.buildActivity(LiveBroadcastActivity::class.java, liveIntent)
            .create().get()
        assertNotNull(liveActivity)
        assertNotNull(liveActivity.findViewById<android.view.View>(R.id.liveVideoRenderer))
        assertNotNull(liveActivity.findViewById<android.view.View>(R.id.btnSendLiveHeart))
        assertNotNull(liveActivity.findViewById<android.view.View>(R.id.rvLiveComments))

        // Updates layout has WebRTC Live & Channel creation controls
        val updatesView = LayoutInflater.from(themedCtx).inflate(R.layout.fragment_updates, null, false)
        assertNotNull(updatesView.findViewById<android.view.View>(R.id.btnGoLiveUpdates))
        assertNotNull(updatesView.findViewById<android.view.View>(R.id.btnCreateChannelUpdates))
        assertNotNull(updatesView.findViewById<android.view.View>(R.id.liveRoomsContainer))

        // StatusRailAdapter emits Add Status + ALL individual active statuses (no collapsing)
        val railAdapter = StatusRailAdapter(
            onTapMyStatus = {},
            onLongPressMyStatus = {},
            onTapStatus = { _, _ -> },
            onLongPressStatus = {}
        )
        val myStatuses = listOf(
            StatusEntity(id = "my_1", userId = "me", username = "Me", mediaType = "TEXT", caption = "Morning"),
            StatusEntity(id = "my_2", userId = "me", username = "Me", mediaType = "IMAGE", caption = "Photo")
        )
        val friendStatuses = listOf(
            StatusEntity(id = "fr_1", userId = "u1", username = "Alice", mediaType = "IMAGE", caption = "Beach"),
            StatusEntity(id = "fr_2", userId = "u1", username = "Alice", mediaType = "VIDEO", caption = "Sunset"),
            StatusEntity(id = "fr_3", userId = "u2", username = "Bob", mediaType = "TEXT", caption = "Hello")
        )
        railAdapter.submitData("", myStatuses, friendStatuses)
        assertEquals(1 + myStatuses.size + friendStatuses.size, railAdapter.itemCount)

        // Redesigned X Intro slide layout & Live red monochrome notification helper
        val introSlide = LayoutInflater.from(themedCtx).inflate(R.layout.item_x_intro_slide, null, false)
        assertNotNull(introSlide.findViewById<android.view.View>(R.id.introShowcaseCard))
        assertNotNull(introSlide.findViewById<android.view.View>(R.id.tvIntroLiveTag))

        OzaraNotificationManager.showLiveStreamNotification(
            context = app,
            roomId = "live_room_test",
            hostName = "Davis",
            title = "Live Q&A"
        )
    }

    @Test
    fun purpleStatusRingsAndStatusUploadControlsEnforcedCleanly() {
        val app = RuntimeEnvironment.getApplication()

        // Signature purple status ring drawable exists for Updates & status items
        assertNotNull(ContextCompat.getDrawable(app, R.drawable.bg_status_ring_purple_3dp))

        // Active status quota & cooldown controls prevent unlimited status spam
        app.getSharedPreferences("ozara_v5_account_prefs", android.content.Context.MODE_PRIVATE)
            .edit().putString("active_uid", "test_quota_user").commit()
        val testUid = com.ozara.plus.auth.AccountManager.getActiveUid(app) ?: "test_quota_user"
        app.getSharedPreferences("ozara_status_control_prefs", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()

        runBlocking {
            val db = OzaraDatabase.getInstance(app)
            OzaraRepository.clearAllMyStatuses(app)
            db.accountDao().upsert(
                AccountEntity(
                    uid = testUid,
                    username = "davis_test",
                    displayName = "Davis Test"
                )
            )
            // Under cap & no cooldown -> allowed
            val initialQuota = OzaraRepository.checkStatusUploadQuota(app, "Hello", "TEXT", false)
            assertTrue(initialQuota.blockReason, initialQuota.allowed)

            // Cooldown blocks rapid flick/repeat uploads
            app.getSharedPreferences("ozara_status_control_prefs", android.content.Context.MODE_PRIVATE)
                .edit().putLong("last_status_post_ms", System.currentTimeMillis()).commit()
            val cooldownQuota = OzaraRepository.checkStatusUploadQuota(app, "Hello 2", "TEXT", false)
            assertFalse(cooldownQuota.allowed)
            assertTrue(cooldownQuota.cooldownRemainingSec >= 1)

            // Reaching MAX_ACTIVE_STATUSES_24H (10) blocks upload cleanly & deleteMyOldestStatus frees a slot
            app.getSharedPreferences("ozara_status_control_prefs", android.content.Context.MODE_PRIVATE)
                .edit().putLong("last_status_post_ms", 0L).commit()
            val now = System.currentTimeMillis()
            for (i in 1..OzaraRepository.MAX_ACTIVE_STATUSES_24H) {
                db.statusDao().upsert(
                    StatusEntity(
                        id = "cap_st_$i",
                        userId = testUid,
                        username = "Davis Test",
                        caption = "Status $i",
                        createdAtMs = now + i,
                        expiresAtMs = now + 86_400_000L
                    )
                )
            }
            val fullQuota = OzaraRepository.checkStatusUploadQuota(app, "Overflow", "TEXT", false)
            assertFalse(fullQuota.allowed)
            assertEquals(OzaraRepository.MAX_ACTIVE_STATUSES_24H, fullQuota.activeCount)

            assertTrue(OzaraRepository.deleteMyOldestStatus(app))
            val freedQuota = OzaraRepository.checkStatusUploadQuota(app, "After Delete", "TEXT", false)
            assertTrue(freedQuota.allowed)
            assertEquals(OzaraRepository.MAX_ACTIVE_STATUSES_24H - 1, freedQuota.activeCount)
        }
    }

    @Test
    fun notificationDeduplicationPreventsRepeatAndJoinAlerts() {
        val app = RuntimeEnvironment.getApplication()
        val uid = "dedup_test_uid_${System.currentTimeMillis()}"
        app.getSharedPreferences("ozara_notif_seen_v1_${uid.take(28)}", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()

        // First notification for a live room succeeds; repeat snapshots/joins are suppressed
        assertTrue(com.ozara.plus.firebase.NotificationDedupStore.markIfNew(app, uid, "live", "room_alpha"))
        assertFalse(com.ozara.plus.firebase.NotificationDedupStore.markIfNew(app, uid, "live", "room_alpha"))

        // Baseline bulk-recording prevents old active live streams from notifying later
        com.ozara.plus.firebase.NotificationDedupStore.markAllSeen(
            app,
            uid,
            "live",
            listOf("room_baseline_1", "room_baseline_2")
        )
        assertFalse(com.ozara.plus.firebase.NotificationDedupStore.markIfNew(app, uid, "live", "room_baseline_1"))
        assertTrue(com.ozara.plus.firebase.NotificationDedupStore.markIfNew(app, uid, "live", "room_fresh_new"))

        // Separate buckets stay isolated
        assertTrue(com.ozara.plus.firebase.NotificationDedupStore.markIfNew(app, uid, "status", "room_alpha"))
        assertFalse(com.ozara.plus.firebase.NotificationDedupStore.markIfNew(app, uid, "status", "room_alpha"))

        // Blank UID or ID is rejected safely
        assertFalse(com.ozara.plus.firebase.NotificationDedupStore.markIfNew(app, "", "live", "room_x"))
        assertFalse(com.ozara.plus.firebase.NotificationDedupStore.markIfNew(app, uid, "live", ""))

        // Unauthenticated admin check must fail safely
        runBlocking {
            assertFalse(OzaraCountryControl.verifyIsAdmin(app))
        }
    }
}
