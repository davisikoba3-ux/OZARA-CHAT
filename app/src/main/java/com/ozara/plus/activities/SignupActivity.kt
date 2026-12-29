package com.ozara.plus.activities

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ActivitySignupBinding
import com.example.databinding.ItemXIntroSlideBinding
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.common.api.ApiException
import com.ozara.plus.auth.AccountManager
import com.ozara.plus.database.AccountEntity
import com.ozara.plus.firebase.CountryAccessMode
import com.ozara.plus.firebase.OzaraCountryControl
import com.ozara.plus.utils.OzaraCountryConfig
import com.ozara.plus.utils.OzaraMotion
import com.ozara.plus.utils.OzaraMotion.applyOzaraTapAnim
import com.ozara.plus.utils.OzaraNumberManager
import com.ozara.plus.utils.OzaraRepository
import com.ozara.plus.utils.OzaraSoundManager
import com.ozara.plus.utils.OzaraUiUtils
import kotlinx.coroutines.launch

class SignupActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySignupBinding
    private var isSubmitting = false
    private var isCreateAccountMode = true
    private var currentStep = Step.WELCOME
    private var selectedAvatarUri: Uri? = null
    private lateinit var selectedCountry: OzaraCountryConfig
    private var selectedLanguageCode: String = "en"
    private var revealedNumberFormatted: String = ""

    private var currentIntroPage = 0
    private var userInteractedWithIntro = false
    private val introHandler = Handler(Looper.getMainLooper())
    private val introAutoAdvance = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed || currentStep != Step.WELCOME || userInteractedWithIntro) return
            val next = (currentIntroPage + 1) % introSlides.size
            binding.vpXIntro.smoothScrollToPosition(next)
            updateIntroPageIndicator(next)
            introHandler.postDelayed(this, INTRO_AUTO_ADVANCE_MS)
        }
    }

    private data class XIntroSlide(
        val badgeText: String,
        val iconRes: Int,
        val cardHeader: String,
        val cardSub: String,
        val liveTag: String,
        val chipOne: String,
        val chipTwo: String,
        val accentHex: String,
        val title: String,
        val subtitle: String,
        val footnote: String
    )

    private val introSlides = listOf(
        XIntroSlide(
            badgeText = "01 · CHATS, VIDEOS & APPS",
            iconRes = R.drawable.ic_chat_24,
            cardHeader = "Instant Chats & Sharing",
            cardSub = "Direct Chats • Channels • Videos • APKs",
            liveTag = "FAST",
            chipOne = "HD Video & Apps",
            chipTwo = "Create Channels",
            accentHex = "#FF2A68FF",
            title = "Message, share videos, apps, and channels.",
            subtitle = "Private 1-on-1 chats, public channels, video sharing, and direct app (.apk) transfers — built purely for real people.",
            footnote = "Zero AI bots · Red monochrome popups on every alert"
        ),
        XIntroSlide(
            badgeText = "02 · GO LIVE (WEBRTC)",
            iconRes = R.drawable.ic_videocam_24,
            cardHeader = "OZARA+ Live Stage",
            cardSub = "Real-Time Video • Live Chat • Hearts",
            liveTag = "● LIVE",
            chipOne = "Live Comments",
            chipTwo = "Heart Bursts ♥",
            accentHex = "#FFE53935",
            title = "Go Live in one tap and interact in real time.",
            subtitle = "Broadcast crystal-clear WebRTC video straight from your camera while friends watch, send reactions, and chat live.",
            footnote = "Instant popup alerts whenever a friend goes live"
        ),
        XIntroSlide(
            badgeText = "03 · VOICE & VIDEO CALLS",
            iconRes = R.drawable.ic_call_24,
            cardHeader = "HD WebRTC Calling",
            cardSub = "1-Tap Answer • Lockscreen Ringing",
            liveTag = "HD CALL",
            chipOne = "Instant Answer",
            chipTwo = "Red Ring Alerts",
            accentHex = "#FF25D366",
            title = "Crystal-clear calls that answer immediately.",
            subtitle = "Ring and answer right from notifications or lockscreen with clean WebRTC audio, video toggle, and speaker controls.",
            footnote = "Virtual OZARA+ Number · Reliable call signaling"
        ),
        XIntroSlide(
            badgeText = "04 · SCROLLING STATUS",
            iconRes = R.drawable.ic_tv_24,
            cardHeader = "All-Status Carousel",
            cardSub = "Auto-Scroll Left • 24h Updates • Music",
            liveTag = "24H",
            chipOne = "Live Status Rail",
            chipTwo = "Local Backup",
            accentHex = "#FFD32F2F",
            title = "Watch every active status flow seamlessly.",
            subtitle = "Every friend's status update stays visible across the smooth scrolling rail with music clips and red alert notifications.",
            footnote = "100% Human Network · Permanent on-device history"
        )
    )

    private val pickAvatarLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            selectedAvatarUri = uri
            binding.imgLogo.setImageURI(uri)
            OzaraUiUtils.showToast(this, "Profile photo selected")
        }
    }

    private val legacyGoogleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
        try {
            val account = task.getResult(ApiException::class.java)
            if (account != null) {
                lifecycleScope.launch {
                    setWelcomeGoogleLoading(true)
                    val res = AccountManager.handleGoogleSignInAccount(this@SignupActivity, account)
                    setWelcomeGoogleLoading(false)
                    res.onSuccess { acc ->
                        onAccountAuthenticated(acc)
                    }.onFailure { err ->
                        showGoogleAuthIssueDialog(err.message ?: "Google Sign-In failed. Please use Email instead.")
                    }
                }
            } else {
                setWelcomeGoogleLoading(false)
            }
        } catch (e: ApiException) {
            setWelcomeGoogleLoading(false)
            if (e.statusCode == 12501) {
                showGoogleCancelledDialog(e.localizedMessage)
            } else {
                showGoogleAuthIssueDialog(AccountManager.mapGoogleSignInError(e.statusCode, e.localizedMessage))
            }
        } catch (e: Exception) {
            setWelcomeGoogleLoading(false)
            showGoogleAuthIssueDialog(
                e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Google Sign-In failed. Try again or use Create account."
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val addingExtraAccount = intent.getBooleanExtra(EXTRA_ADD_ACCOUNT, false)
        val signedIn = AccountManager.isSignedIn(this)
        val profileDone = AccountManager.isOnboardingProfileComplete(this)
        if (!addingExtraAccount && signedIn && profileDone) {
            launchMain()
            return
        }

        OzaraSoundManager.preload(this)
        binding = ActivitySignupBinding.inflate(layoutInflater)
        setContentView(binding.root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when (currentStep) {
                    Step.EMAIL_AUTH, Step.CREATE_PROFILE -> {
                        if (addingExtraAccount) finish() else showStep(Step.WELCOME, animate = true)
                    }
                    else -> finish()
                }
            }
        })

        selectedCountry = OzaraNumberManager.detectCountryByLocale(this)
        updateCountryUi()
        updateLanguageChips("en")
        setupXIntroCarousel()
        styleWelcomeLinks()

        if (!addingExtraAccount && signedIn && !profileDone) {
            lifecycleScope.launch {
                val acc = AccountManager.getActiveAccount(this@SignupActivity)
                if (acc != null) {
                    prefillCreateProfile(acc)
                }
                showStep(Step.CREATE_PROFILE, animate = false)
            }
        } else {
            showStep(Step.WELCOME, animate = true)
            introHandler.postDelayed(introAutoAdvance, INTRO_AUTO_ADVANCE_MS)
        }

        // Step 1: X-style Intro + Welcome actions
        binding.btnIntroNext.setOnClickListener {
            userInteractedWithIntro = true
            introHandler.removeCallbacks(introAutoAdvance)
            if (currentIntroPage < introSlides.lastIndex) {
                val next = currentIntroPage + 1
                binding.vpXIntro.smoothScrollToPosition(next)
                updateIntroPageIndicator(next)
            } else {
                updateEmailModeChips(createMode = true)
                showStep(Step.EMAIL_AUTH, animate = true)
                binding.etEmailInput.requestFocus()
            }
        }
        binding.btnWelcomeGoogle.applyOzaraTapAnim(tooltipLabel = getString(R.string.continue_with_google)) {
            startGoogleSignIn()
        }
        binding.btnWelcomeEmail.applyOzaraTapAnim(tooltipLabel = "Create account") {
            updateEmailModeChips(createMode = true)
            showStep(Step.EMAIL_AUTH, animate = true)
            binding.etEmailInput.requestFocus()
        }
        binding.btnWelcomeLogIn.setOnClickListener {
            updateEmailModeChips(createMode = false)
            showStep(Step.EMAIL_AUTH, animate = true)
            binding.etEmailInput.requestFocus()
        }
        binding.tvWelcomeTerms.setOnClickListener {
            AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
                .setTitle("OZARA+ Terms & Privacy")
                .setMessage(
                    "• 100% Human Chat — zero AI bots or tracking.\n" +
                        "• Messages are kept safely on your phone with optional encrypted relay sync.\n" +
                        "• Your OZARA+ Virtual Number works inside OZARA+ for chats, calls, and adding friends.\n" +
                        "• Only selected photos/videos are accessed via Android Photo Picker."
                )
                .setPositiveButton("Got it", null)
                .show()
        }

        // Step 2: Email Auth actions (Create Account & Sign In for ALL users)
        updateEmailModeChips(createMode = true)
        binding.btnEmailBack.applyOzaraTapAnim {
            if (addingExtraAccount) finish() else showStep(Step.WELCOME, animate = true)
        }
        binding.chipAuthSignUp.setOnClickListener { updateEmailModeChips(createMode = true) }
        binding.chipAuthSignIn.setOnClickListener { updateEmailModeChips(createMode = false) }
        binding.tvForgotPassword.setOnClickListener {
            val email = binding.etEmailInput.text?.toString().orEmpty().trim()
            lifecycleScope.launch {
                val res = AccountManager.sendPasswordReset(email)
                res.onSuccess {
                    OzaraUiUtils.showToast(this@SignupActivity, "Password reset email sent to $email")
                }.onFailure { err ->
                    binding.tvEmailError.visibility = View.VISIBLE
                    binding.tvEmailError.text = err.message ?: "Could not send reset email"
                }
            }
        }
        binding.btnEmailContinue.applyOzaraTapAnim {
            submitEmailOrUsername()
        }
        binding.etPasswordInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitEmailOrUsername()
                true
            } else false
        }
        binding.btnEmailStepGoogle.applyOzaraTapAnim {
            startGoogleSignIn()
        }

        // Step 3: Create Profile actions
        binding.btnProfileStepBack.applyOzaraTapAnim {
            if (addingExtraAccount) finish() else showStep(Step.WELCOME, animate = true)
        }
        binding.signupAvatarPicker.setOnClickListener {
            pickAvatarLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        binding.rowCountryPicker.applyOzaraTapAnim { showCountryPickerDialog() }
        binding.chipLangEn.setOnClickListener { updateLanguageChips("en") }
        binding.chipLangLg.setOnClickListener { updateLanguageChips("lg") }
        binding.chipLangSw.setOnClickListener { updateLanguageChips("sw") }
        binding.btnGetOzaraNumber.applyOzaraTapAnim { submitCreateProfile() }

        // Step 4: Number Reveal actions
        binding.btnRevealCopy.applyOzaraTapAnim(tooltipLabel = getString(R.string.copy_number)) {
            binding.btnRevealCopy.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            OzaraNumberManager.copyOzaraNumber(this, revealedNumberFormatted)
        }
        binding.btnRevealShare.applyOzaraTapAnim(tooltipLabel = getString(R.string.share_number)) {
            OzaraNumberManager.shareOzaraNumber(this, revealedNumberFormatted)
        }
        binding.btnGoToChats.applyOzaraTapAnim {
            launchMain()
        }
    }

    private fun setupXIntroCarousel() {
        val layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.vpXIntro.layoutManager = layoutManager
        binding.vpXIntro.adapter = XIntroPagerAdapter(introSlides)
        val snapHelper = PagerSnapHelper()
        snapHelper.attachToRecyclerView(binding.vpXIntro)

        binding.vpXIntro.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                    userInteractedWithIntro = true
                    introHandler.removeCallbacks(introAutoAdvance)
                }
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    val snappedView = snapHelper.findSnapView(layoutManager) ?: return
                    val pos = layoutManager.getPosition(snappedView).coerceIn(0, introSlides.lastIndex)
                    updateIntroPageIndicator(pos)
                }
            }
        })
        updateIntroPageIndicator(0)
    }

    private fun updateIntroPageIndicator(page: Int) {
        currentIntroPage = page
        val dots = listOf(binding.introDot0, binding.introDot1, binding.introDot2, binding.introDot3)
        val density = resources.displayMetrics.density
        dots.forEachIndexed { idx, dot ->
            val active = idx == page
            val lp = dot.layoutParams
            lp.width = ((if (active) 22f else 6f) * density).toInt()
            dot.layoutParams = lp
            dot.setBackgroundResource(if (active) R.drawable.bg_white_button_28 else R.drawable.bg_x_card_20)
        }
        binding.btnIntroNext.text = if (page < introSlides.lastIndex) {
            "${page + 1} / ${introSlides.size}  →"
        } else {
            "Start  →"
        }
    }

    private fun styleWelcomeLinks() {
        val xBlue = ContextCompat.getColor(this, R.color.ozara_x_blue)
        val termsRaw = "By signing up, you agree to the Terms of Service and Privacy Policy."
        binding.tvWelcomeTerms.text = SpannableString(termsRaw).apply {
            listOf("Terms of Service", "Privacy Policy").forEach { token ->
                val start = termsRaw.indexOf(token)
                if (start >= 0) {
                    setSpan(ForegroundColorSpan(xBlue), start, start + token.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        }

        val loginRaw = "Have an account already? Log in"
        binding.btnWelcomeLogIn.text = SpannableString(loginRaw).apply {
            val start = loginRaw.indexOf("Log in")
            if (start >= 0) {
                setSpan(ForegroundColorSpan(xBlue), start, loginRaw.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(StyleSpan(android.graphics.Typeface.BOLD), start, loginRaw.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }

    private inner class XIntroPagerAdapter(
        private val items: List<XIntroSlide>
    ) : RecyclerView.Adapter<XIntroPagerAdapter.SlideVH>() {

        inner class SlideVH(val slideBinding: ItemXIntroSlideBinding) :
            RecyclerView.ViewHolder(slideBinding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SlideVH {
            val slideBinding = ItemXIntroSlideBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return SlideVH(slideBinding)
        }

        override fun onBindViewHolder(holder: SlideVH, position: Int) {
            val item = items[position]
            val sb = holder.slideBinding
            val accent = android.graphics.Color.parseColor(item.accentHex)
            sb.imgIntroBadgeIcon.setImageResource(item.iconRes)
            sb.imgIntroHeroIcon.setImageResource(item.iconRes)
            sb.introHeroIconBg.backgroundTintList = android.content.res.ColorStateList.valueOf(accent)
            sb.tvIntroCardHeader.text = item.cardHeader
            sb.tvIntroCardSub.text = item.cardSub
            sb.tvIntroLiveTag.text = item.liveTag
            sb.tvIntroChipOne.text = item.chipOne
            sb.tvIntroChipTwo.text = item.chipTwo
            sb.tvIntroBadgeLabel.text = item.badgeText
            sb.tvIntroTitle.text = item.title
            sb.tvIntroSubtitle.text = item.subtitle
            sb.tvIntroFootnote.text = item.footnote
        }

        override fun getItemCount(): Int = items.size
    }

    private fun startGoogleSignIn() {
        if (isSubmitting) return
        if (!AccountManager.hasInternetConnection(this)) {
            showGoogleAuthIssueDialog(AccountManager.mapGoogleSignInError(7))
            return
        }
        lifecycleScope.launch {
            setWelcomeGoogleLoading(true)
            val credResult = AccountManager.signInWithCredentialManager(this@SignupActivity, silentOnly = false)
            if (credResult.isSuccess) {
                setWelcomeGoogleLoading(false)
                credResult.getOrNull()?.let { onAccountAuthenticated(it) }
                return@launch
            }
            val err = credResult.exceptionOrNull()
            if (err is androidx.credentials.exceptions.GetCredentialCancellationException) {
                setWelcomeGoogleLoading(false)
                showGoogleCancelledDialog(err.errorMessage?.toString() ?: err.localizedMessage)
                return@launch
            }
            val msg = err?.message.orEmpty()
            if (msg.contains("Network error (7)", ignoreCase = true) ||
                msg.contains("couldn't reach Google", ignoreCase = true)
            ) {
                setWelcomeGoogleLoading(false)
                showGoogleAuthIssueDialog(msg)
                return@launch
            }
            try {
                legacyGoogleLauncher.launch(AccountManager.buildGoogleSignInIntent(this@SignupActivity))
            } catch (e: Exception) {
                setWelcomeGoogleLoading(false)
                showGoogleAuthIssueDialog(
                    e.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: "Google Sign-In is unavailable on this device. Please use Create account."
                )
            }
        }
    }

    private fun showGoogleCancelledDialog(detail: String?) {
        if (isFinishing || isDestroyed) return
        val detailLine = detail?.trim()?.takeIf { it.isNotBlank() }?.let { "\n\nGoogle response: $it" }.orEmpty()
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Google Sign-In Cancelled")
            .setMessage(
                "If you didn't close the picker, Google may be blocking other accounts because the app's OAuth consent screen is still in Testing mode." +
                    "\n\nYou can sign up right now using Email, or publish the OAuth consent screen to Production in Google Cloud Console.$detailLine"
            )
            .setPositiveButton("Use Email") { _, _ ->
                updateEmailModeChips(createMode = true)
                showStep(Step.EMAIL_AUTH, animate = true)
                binding.etEmailInput.requestFocus()
            }
            .setNeutralButton("Retry") { _, _ ->
                startGoogleSignIn()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showGoogleAuthIssueDialog(message: String) {
        if (isFinishing || isDestroyed) return
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Google Sign-In Issue")
            .setMessage(message)
            .setPositiveButton("Use Email") { _, _ ->
                updateEmailModeChips(createMode = true)
                showStep(Step.EMAIL_AUTH, animate = true)
                binding.etEmailInput.requestFocus()
            }
            .setNeutralButton("Retry") { _, _ ->
                startGoogleSignIn()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun updateEmailModeChips(createMode: Boolean) {
        isCreateAccountMode = createMode
        binding.tvEmailError.visibility = View.GONE

        val black = ContextCompat.getColor(this, R.color.ozara_black)
        val white = ContextCompat.getColor(this, R.color.ozara_white)
        val muted = ContextCompat.getColor(this, R.color.ozara_x_muted)

        binding.chipAuthSignUp.setBackgroundResource(
            if (createMode) R.drawable.bg_x_chip_selected else R.drawable.bg_x_chip_unselected
        )
        binding.chipAuthSignUp.setTextColor(if (createMode) black else muted)
        binding.chipAuthSignUp.setTypeface(null, if (createMode) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)

        binding.chipAuthSignIn.setBackgroundResource(
            if (!createMode) R.drawable.bg_x_chip_selected else R.drawable.bg_x_chip_unselected
        )
        binding.chipAuthSignIn.setTextColor(if (!createMode) black else muted)
        binding.chipAuthSignIn.setTypeface(null, if (!createMode) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)

        binding.tvEmailHeadline.text = if (createMode) "Create your account" else "Sign in to OZARA+"
        binding.tvEmailContinueLabel.text = if (createMode) "Create Account" else "Sign In"
        binding.tvForgotPassword.visibility = if (createMode) View.GONE else View.VISIBLE
        if (!createMode) white // keep color ref clean
    }

    private fun submitEmailOrUsername() {
        if (isSubmitting) return
        val email = binding.etEmailInput.text?.toString().orEmpty().trim()
        val password = binding.etPasswordInput.text?.toString().orEmpty()
        binding.tvEmailError.visibility = View.GONE
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            binding.tvEmailError.visibility = View.VISIBLE
            binding.tvEmailError.text = "Enter a valid email address"
            OzaraSoundManager.playError(this)
            return
        }
        if (isCreateAccountMode && password.length < 6) {
            binding.tvEmailError.visibility = View.VISIBLE
            binding.tvEmailError.text = "Password must be at least 6 characters"
            OzaraSoundManager.playError(this)
            return
        }
        if (password.isBlank()) {
            binding.tvEmailError.visibility = View.VISIBLE
            binding.tvEmailError.text = "Enter your password"
            OzaraSoundManager.playError(this)
            return
        }
        lifecycleScope.launch {
            setEmailLoading(true)
            val res = if (isCreateAccountMode) {
                AccountManager.signUpWithEmailPassword(this@SignupActivity, email, password)
            } else {
                AccountManager.signInWithEmailPassword(this@SignupActivity, email, password)
            }
            setEmailLoading(false)
            res.onSuccess { acc ->
                onAccountAuthenticated(acc)
            }.onFailure { err ->
                binding.tvEmailError.visibility = View.VISIBLE
                binding.tvEmailError.text = err.message ?: "Authentication failed"
                OzaraSoundManager.playError(this@SignupActivity)
            }
        }
    }

    private fun onAccountAuthenticated(acc: AccountEntity) {
        lifecycleScope.launch {
            val countryIso = acc.countryCode.ifBlank { selectedCountry.countryCode }
            val access = OzaraCountryControl.refreshForCountry(this@SignupActivity, countryIso)
            if (access.mode == CountryAccessMode.BLOCK) {
                AccountManager.signOut(this@SignupActivity)
                AlertDialog.Builder(this@SignupActivity, R.style.OzaraAlertDialogTheme)
                    .setTitle("Region Restricted")
                    .setMessage(access.message)
                    .setPositiveButton("OK", null)
                    .show()
                showStep(Step.WELCOME, animate = true)
                return@launch
            }
            if (acc.isProfileComplete && acc.ozaraNumberFormatted.isNotBlank()) {
                launchMain()
            } else {
                prefillCreateProfile(acc)
                showStep(Step.CREATE_PROFILE, animate = true)
            }
        }
    }

    private fun prefillCreateProfile(acc: AccountEntity) {
        if (acc.displayName.isNotBlank()) {
            binding.etProfileName.setText(acc.displayName.take(25))
        }
        binding.etProfileBio.setText(acc.bio.ifBlank { getString(R.string.profile_bio_default) })
        if (acc.countryCode.isNotBlank()) {
            selectedCountry = OzaraNumberManager.findCountry(acc.countryCode)
            updateCountryUi()
        }
        if (acc.profilePicUrl.isNotBlank() && selectedAvatarUri == null) {
            OzaraUiUtils.bindMediaImage(binding.imgLogo, acc.profilePicUrl)
        }
        updateLanguageChips(acc.language.ifBlank { "en" })
    }

    private fun showCountryPickerDialog() {
        val allList = OzaraNumberManager.allCountries
        var filtered = allList
        val density = resources.displayMetrics.density
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val pad = (16 * density).toInt()
            setPadding(pad, (12 * density).toInt(), pad, 0)
        }
        val searchBox = android.widget.EditText(this).apply {
            hint = "Search country, ISO or dial code..."
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
            setHintTextColor(ContextCompat.getColor(context, R.color.ozara_white_60))
            setSingleLine(true)
            minimumHeight = (48 * density).toInt()
        }
        val listView = android.widget.ListView(this).apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                (360 * density).toInt()
            )
        }
        val adapter = android.widget.ArrayAdapter(
            this,
            android.R.layout.simple_list_item_1,
            filtered.map { "${it.flagEmoji}  ${it.countryName} (${it.dialCode})" }.toMutableList()
        )
        listView.adapter = adapter
        container.addView(searchBox)
        container.addView(listView)

        val dialog = AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Select Country (${allList.size})")
            .setView(container)
            .setNegativeButton("Cancel", null)
            .create()

        searchBox.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                val q = s?.toString().orEmpty().trim().lowercase()
                filtered = if (q.isBlank()) allList else allList.filter {
                    it.countryName.lowercase().contains(q) ||
                        it.countryCode.lowercase().contains(q) ||
                        it.dialCode.lowercase().contains(q)
                }
                adapter.clear()
                adapter.addAll(filtered.map { "${it.flagEmoji}  ${it.countryName} (${it.dialCode})" })
                adapter.notifyDataSetChanged()
            }
        })
        listView.setOnItemClickListener { _, _, position, _ ->
            filtered.getOrNull(position)?.let { chosen ->
                selectedCountry = chosen
                updateCountryUi()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun updateCountryUi() {
        binding.tvCountryFlag.text = selectedCountry.flagEmoji
        binding.tvCountryName.text = "${selectedCountry.countryName} (${selectedCountry.dialCode})"
    }

    private fun updateLanguageChips(code: String) {
        selectedLanguageCode = code
        val black = ContextCompat.getColor(this, R.color.ozara_black)
        val muted = ContextCompat.getColor(this, R.color.ozara_x_muted)
        val mapping = listOf(
            "en" to binding.chipLangEn,
            "lg" to binding.chipLangLg,
            "sw" to binding.chipLangSw
        )
        mapping.forEach { (tag, chip) ->
            val active = tag == code
            chip.setBackgroundResource(if (active) R.drawable.bg_x_chip_selected else R.drawable.bg_x_chip_unselected)
            chip.setTextColor(if (active) black else muted)
            chip.setTypeface(null, if (active) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
    }

    private fun submitCreateProfile() {
        if (isSubmitting) return
        val name = binding.etProfileName.text?.toString().orEmpty().trim()
        val bio = binding.etProfileBio.text?.toString().orEmpty().trim()
        if (name.length !in 3..25) {
            binding.tvProfileFormError.visibility = View.VISIBLE
            binding.tvProfileFormError.text = "Name must be 3–25 characters"
            OzaraSoundManager.playError(this)
            return
        }
        binding.tvProfileFormError.visibility = View.GONE

        lifecycleScope.launch {
            setCreateProfileLoading(true)
            var savedAvatarPath: String? = null
            val uri = selectedAvatarUri
            if (uri != null) {
                savedAvatarPath = OzaraRepository.saveCroppedAvatar512(this@SignupActivity, uri, "NORMAL").getOrNull()
            }
            val result = AccountManager.completeProfileAndAssignNumber(
                context = this@SignupActivity,
                displayName = name,
                bio = bio.ifBlank { getString(R.string.profile_bio_default) },
                countryCode = selectedCountry.countryCode,
                languageCode = selectedLanguageCode,
                avatarPathOrUrl = savedAvatarPath
            )
            setCreateProfileLoading(false)
            result.onSuccess { updated ->
                if (selectedLanguageCode != "en") {
                    AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(selectedLanguageCode))
                }
                revealedNumberFormatted = updated.ozaraNumberFormatted
                binding.tvRevealedNumber.text = updated.ozaraNumberFormatted
                showStep(Step.NUMBER_REVEAL, animate = true)
                binding.numberRevealCard.scaleX = 0.92f
                binding.numberRevealCard.scaleY = 0.92f
                binding.numberRevealCard.alpha = 0f
                binding.numberRevealCard.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(260L)
                    .start()
                binding.confettiView.burst()
                OzaraSoundManager.playUnlock(this@SignupActivity)
                binding.numberRevealContainer.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            }.onFailure { err ->
                binding.tvProfileFormError.visibility = View.VISIBLE
                binding.tvProfileFormError.text = err.message ?: "Could not assign OZARA+ number"
                OzaraSoundManager.playError(this@SignupActivity)
            }
        }
    }

    private enum class Step {
        WELCOME,
        EMAIL_AUTH,
        CREATE_PROFILE,
        NUMBER_REVEAL
    }

    private fun showStep(step: Step, animate: Boolean) {
        currentStep = step
        if (step != Step.WELCOME) {
            introHandler.removeCallbacks(introAutoAdvance)
        }
        val views = mapOf(
            Step.WELCOME to binding.welcomeStepContainer,
            Step.EMAIL_AUTH to binding.emailAuthContainer,
            Step.CREATE_PROFILE to binding.createProfileContainer,
            Step.NUMBER_REVEAL to binding.numberRevealContainer
        )
        views.forEach { (key, view) ->
            if (key == step) {
                view.visibility = View.VISIBLE
                if (animate) {
                    view.alpha = 0f
                    view.animate().alpha(1f).setDuration(200L).start()
                } else {
                    view.alpha = 1f
                }
            } else {
                view.visibility = View.GONE
            }
        }
    }

    private fun setWelcomeGoogleLoading(loading: Boolean) {
        isSubmitting = loading
        binding.progressWelcomeGoogle.visibility = if (loading) View.VISIBLE else View.GONE
        binding.welcomeGoogleLabelRow.visibility = if (loading) View.INVISIBLE else View.VISIBLE
    }

    private fun setEmailLoading(loading: Boolean) {
        isSubmitting = loading
        binding.progressEmailContinue.visibility = if (loading) View.VISIBLE else View.GONE
        binding.tvEmailContinueLabel.visibility = if (loading) View.INVISIBLE else View.VISIBLE
    }

    private fun setCreateProfileLoading(loading: Boolean) {
        isSubmitting = loading
        binding.progressGetNumber.visibility = if (loading) View.VISIBLE else View.GONE
        binding.tvGetNumberLabel.visibility = if (loading) View.INVISIBLE else View.VISIBLE
    }

    private fun launchMain() {
        OzaraMotion.openActivityIos(
            this,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
        )
        finish()
    }

    override fun onDestroy() {
        introHandler.removeCallbacks(introAutoAdvance)
        super.onDestroy()
    }

    companion object {
        const val EXTRA_ADD_ACCOUNT = "extra_add_account"
        private const val INTRO_AUTO_ADVANCE_MS = 4200L
    }
}
