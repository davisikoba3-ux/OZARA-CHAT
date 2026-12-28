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
import com.ozara.plus.activities.AdminStudioActivity
import com.ozara.plus.activities.AppLockActivity
import com.ozara.plus.activities.ChatActivity
import com.ozara.plus.activities.MainActivity
import com.ozara.plus.activities.SettingsActivity
import com.ozara.plus.activities.SignupActivity
import com.ozara.plus.activities.SplashActivity
import com.ozara.plus.audio.OzaraGlobalAudioManager
import com.ozara.plus.firebase.OzaraCountryControl
import com.ozara.plus.notifications.OzaraNotificationManager
import com.ozara.plus.tv.LiveTvHealthStore
import com.ozara.plus.tv.TvActivity
import com.ozara.plus.utils.AppLockManager
import com.ozara.plus.utils.ChatWallpaperStore
import com.ozara.plus.utils.OzaraAppUpdateManager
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
}
