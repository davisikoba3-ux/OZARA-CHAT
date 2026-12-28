package com.ozara.plus.activities

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import com.example.R
import com.example.data.LiveTvCatalog
import com.example.databinding.ActivityMainBinding
import com.ozara.plus.auth.AccountManager
import com.ozara.plus.fragments.CallsFragment
import com.ozara.plus.fragments.ChatsFragment
import com.ozara.plus.fragments.ToolsFragment
import com.ozara.plus.fragments.UpdatesFragment
import com.ozara.plus.notifications.OzaraNotificationManager
import com.ozara.plus.sync.OzaraSyncWorker
import com.ozara.plus.tv.TvActivity
import com.ozara.plus.tv.TvStreamRecorder
import com.ozara.plus.utils.AppLockManager
import com.ozara.plus.utils.OzaraMotion
import com.ozara.plus.utils.OzaraMotion.applyOzaraTapAnim
import com.ozara.plus.utils.OzaraRepository
import com.ozara.plus.utils.OzaraUiUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class MainSearchViewModel : ViewModel() {
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    fun setQuery(query: String) {
        _searchQuery.value = query
    }
}

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val searchViewModel: MainSearchViewModel by viewModels()
    private var currentTabId: Int = R.id.nav_chats
    private var isVerifiedAdmin: Boolean = false

    private val requestNotifPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            OzaraNotificationManager.ensureChannels(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.ozara.plus.firebase.configureAppCheck(this, intent)

        if (!AccountManager.isSignedIn(this) || !AccountManager.isOnboardingProfileComplete(this)) {
            startActivity(Intent(this, SignupActivity::class.java))
            finish()
            return
        }

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        com.ozara.plus.audio.OzaraMiniAudioBarController.attach(this, binding.miniAudioPlayerBar)

        OzaraNotificationManager.ensureChannels(this)
        maybeRequestNotificationsPermission()

        OzaraSyncWorker.schedulePeriodic(this)
        lifecycleScope.launch {
            OzaraRepository.purgeLegacyDemoDataIfNeeded(this@MainActivity)
            val acc = AccountManager.getActiveAccount(this@MainActivity)
            if (acc == null) {
                AccountManager.signOut(this@MainActivity)
                startActivity(Intent(this@MainActivity, SignupActivity::class.java))
                finish()
                return@launch
            }
            AccountManager.ensureCurrentUserCloudProfileSynced(this@MainActivity)
            AccountManager.syncFcmTokenBestEffort(this@MainActivity)
            runCatching {
                val userSnap = com.ozara.plus.firebase.OzaraFirebase.firestore(this@MainActivity)
                    .collection("users").document(acc.uid).get().await()
                if (userSnap.exists() && userSnap.getBoolean("isBanned") == true) {
                    val reason = userSnap.getString("bannedReason").orEmpty()
                        .ifBlank { "Account banned by OZARA+ administrator" }
                    AccountManager.signOut(this@MainActivity)
                    OzaraUiUtils.showToast(this@MainActivity, reason)
                    startActivity(Intent(this@MainActivity, SignupActivity::class.java))
                    finish()
                    return@launch
                }
            }
            com.ozara.plus.moderation.OzaraLinkModeration.refreshRules(this@MainActivity)
            val access = com.ozara.plus.firebase.OzaraCountryControl.refreshForCountry(
                this@MainActivity,
                acc.countryCode
            )
            if (access.mode == com.ozara.plus.firebase.CountryAccessMode.BLOCK) {
                AccountManager.signOut(this@MainActivity)
                OzaraUiUtils.showToast(this@MainActivity, access.message)
                startActivity(Intent(this@MainActivity, SignupActivity::class.java))
                finish()
                return@launch
            }
            isVerifiedAdmin = com.ozara.plus.firebase.OzaraCountryControl.verifyIsAdmin(this@MainActivity)
            getSharedPreferences("ozara_v5_account_prefs", Context.MODE_PRIVATE)
                .edit()
                .putBoolean("is_admin", isVerifiedAdmin)
                .apply()
            com.ozara.plus.utils.OzaraAppUpdateManager.syncCurrentUserVersion(this@MainActivity)
            com.ozara.plus.utils.OzaraAppUpdateManager.checkAndShowUpdateIfAvailable(this@MainActivity)
            com.ozara.plus.firebase.OzaraFirestoreSync.start(this@MainActivity)
            handleDeepLinkIfNeeded(intent)
        }

        LiveTvCatalog.loadLocal(this)
        setupHeader()
        setupBottomNavigation(savedInstanceState)
        observeUnreadChatsBadge()
        observeBackgroundRecordingBanner()

        binding.fabOzaAi.applyOzaraTapAnim(tooltipLabel = "Oza AI") {
            OzaraMotion.openActivityIos(this, Intent(this, AiAssistantActivity::class.java))
        }
        binding.fabNewChat.applyOzaraTapAnim(tooltipLabel = getString(R.string.new_chat)) {
            showNewChatBottomSheet()
        }
    }

    override fun onResume() {
        super.onResume()
        if (AppLockManager.shouldRequireUnlock(this)) {
            OzaraMotion.openModalIos(
                this,
                Intent(this, AppLockActivity::class.java).apply {
                    putExtra(AppLockActivity.EXTRA_MODE, AppLockActivity.MODE_UNLOCK)
                }
            )
        }
    }

    private fun observeBackgroundRecordingBanner() {
        binding.mainActiveRecBanner.setOnClickListener {
            startActivity(Intent(this, TvActivity::class.java))
        }
        binding.btnMainStopRec.setOnClickListener {
            val saved = TvStreamRecorder.stopRecording(this)
            if (saved != null) {
                OzaraUiUtils.showToast(this, "Saved recording (${TvStreamRecorder.formatBytes(saved.length())})")
            }
        }
        lifecycleScope.launch {
            TvStreamRecorder.state.collect { st ->
                if (st.isRecording) {
                    binding.mainActiveRecBanner.visibility = View.VISIBLE
                    binding.tvMainActiveRecText.text =
                        "REC • ${st.channelName} • ${TvStreamRecorder.formatElapsed(st.elapsedSec)} (${TvStreamRecorder.formatBytes(st.bytesWritten)})"
                } else {
                    binding.mainActiveRecBanner.visibility = View.GONE
                }
            }
        }
    }

    private fun maybeRequestNotificationsPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (OzaraNotificationManager.hasNotificationPermission(this)) return
        val prefs = getSharedPreferences("ozara_notif_prefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("asked_post_notif", false)) {
            prefs.edit().putBoolean("asked_post_notif", true).apply()
            requestNotifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun setupHeader() {
        val brandText = android.text.SpannableString("OZARA+").apply {
            setSpan(
                android.text.style.ForegroundColorSpan(ContextCompat.getColor(this@MainActivity, R.color.ozara_white)),
                0,
                5,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            setSpan(
                android.text.style.ForegroundColorSpan(ContextCompat.getColor(this@MainActivity, R.color.ozara_blue_primary)),
                5,
                6,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        binding.tvAppLogo.text = brandText
        binding.btnHeaderTv.applyOzaraTapAnim(tooltipLabel = getString(R.string.drawer_tv)) {
            OzaraMotion.openActivityIos(this, Intent(this, TvActivity::class.java))
        }
        binding.btnClearSearch.applyOzaraTapAnim(tooltipLabel = "Clear search") {
            binding.etGlobalSearch.setText("")
            searchViewModel.setQuery("")
            binding.searchBarContainer.visibility = View.GONE
        }
        binding.etGlobalSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                searchViewModel.setQuery(s?.toString().orEmpty())
            }
        })
        binding.btnHeaderMore.applyOzaraTapAnim(tooltipLabel = "Menu") { view ->
            showHeaderOverflowMenu(view)
        }
    }

    fun toggleGlobalSearchFromChild() {
        binding.topHeader.visibility = View.VISIBLE
        val showing = binding.searchBarContainer.visibility == View.VISIBLE
        binding.searchBarContainer.visibility = if (showing) View.GONE else View.VISIBLE
        if (showing) {
            binding.etGlobalSearch.setText("")
            searchViewModel.setQuery("")
        } else {
            binding.etGlobalSearch.requestFocus()
        }
    }

    fun switchToTab(tabId: Int) {
        binding.bottomNavigation.selectedItemId = tabId
    }

    private fun showHeaderOverflowMenu(@Suppress("UNUSED_PARAMETER") anchor: View) {
        MainSheetsHelper.showHeaderOverflowMenu(this)
    }

    private fun setupBottomNavigation(savedInstanceState: Bundle?) {
        binding.bottomNavigation.setOnItemSelectedListener { item ->
            binding.bottomNavigation.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            if (currentTabId == item.itemId && supportFragmentManager.findFragmentById(R.id.mainFragmentContainer) != null) {
                return@setOnItemSelectedListener true
            }
            currentTabId = item.itemId
            val isTools = item.itemId == R.id.nav_tools
            binding.topHeader.visibility = if (isTools) View.GONE else View.VISIBLE
            binding.topHeaderDivider.visibility = if (isTools) View.GONE else View.VISIBLE
            if (isTools) {
                binding.searchBarContainer.visibility = View.GONE
            }

            val fragment = when (item.itemId) {
                R.id.nav_calls -> {
                    binding.fabNewChat.visibility = View.GONE
                    binding.fabOzaAi.visibility = View.GONE
                    CallsFragment()
                }
                R.id.nav_updates -> {
                    binding.fabNewChat.visibility = View.GONE
                    binding.fabOzaAi.visibility = View.GONE
                    UpdatesFragment()
                }
                R.id.nav_tools -> {
                    binding.fabNewChat.visibility = View.GONE
                    binding.fabOzaAi.visibility = View.GONE
                    ToolsFragment()
                }
                else -> {
                    binding.fabNewChat.visibility = View.VISIBLE
                    binding.fabOzaAi.visibility = View.VISIBLE
                    ChatsFragment()
                }
            }
            supportFragmentManager.beginTransaction()
                .setCustomAnimations(android.R.anim.fade_in, android.R.anim.fade_out)
                .replace(R.id.mainFragmentContainer, fragment)
                .commit()
            true
        }

        val initialTab = intent.getIntExtra(EXTRA_INITIAL_TAB, R.id.nav_chats)
        if (savedInstanceState == null) {
            binding.bottomNavigation.selectedItemId = initialTab
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val tab = intent.getIntExtra(EXTRA_INITIAL_TAB, R.id.nav_chats)
        if (::binding.isInitialized) {
            binding.bottomNavigation.selectedItemId = tab
        }
        lifecycleScope.launch {
            handleDeepLinkIfNeeded(intent)
        }
    }

    private suspend fun handleDeepLinkIfNeeded(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "ozara" && data.host == "u") {
            val numberParam = data.getQueryParameter("n").orEmpty().trim()
            if (numberParam.isNotBlank()) {
                val matches = OzaraRepository.searchDirectoryByNameOrNumber(this, numberParam)
                val first = matches.firstOrNull()
                if (first != null) {
                    val thread = OzaraRepository.startOrGetDirectChat(this, first)
                    OzaraMotion.openActivityIos(
                        this,
                        Intent(this, ChatActivity::class.java).apply {
                            putExtra(ChatActivity.EXTRA_CHAT_ID, thread.chatId)
                        }
                    )
                } else {
                    showFindFriendByNumberSheet(initialQuery = numberParam)
                }
            }
        }
    }

    private fun observeUnreadChatsBadge() {
        lifecycleScope.launch {
            OzaraRepository.observeChats(this@MainActivity).collect { threads ->
                val unreadTotal = threads.filterNot { it.isArchived }.sumOf { it.unreadCount }
                val badge = binding.bottomNavigation.getOrCreateBadge(R.id.nav_chats)
                if (unreadTotal > 0) {
                    badge.isVisible = true
                    badge.backgroundColor = ContextCompat.getColor(this@MainActivity, R.color.ozara_blue_primary)
                    badge.badgeTextColor = ContextCompat.getColor(this@MainActivity, R.color.ozara_white)
                    badge.clearNumber()
                } else {
                    badge.isVisible = false
                }
            }
        }
    }

    private fun showNewChatBottomSheet() {
        MainSheetsHelper.showNewChatBottomSheet(this)
    }

    private fun showFindFriendByNumberSheet(initialQuery: String = "") {
        MainSheetsHelper.showFindFriendByNumberSheet(this, initialQuery)
    }

    companion object {
        const val EXTRA_INITIAL_TAB = "extra_initial_tab"
    }
}
