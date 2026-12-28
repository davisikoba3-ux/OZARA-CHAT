package com.ozara.plus.activities

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.lifecycleScope
import com.example.R
import com.example.databinding.ActivitySignupBinding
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
    private var selectedAvatarUri: Uri? = null
    private lateinit var selectedCountry: OzaraCountryConfig
    private var selectedLanguageCode: String = "en"
    private var revealedNumberFormatted: String = ""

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
                        OzaraUiUtils.showToast(this@SignupActivity, err.message ?: "Google Sign-In failed")
                    }
                }
            } else {
                setWelcomeGoogleLoading(false)
            }
        } catch (e: Exception) {
            setWelcomeGoogleLoading(false)
            OzaraUiUtils.showToast(this, "Google Sign-In cancelled (${e.localizedMessage ?: "error"})")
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

        selectedCountry = OzaraNumberManager.detectCountryByLocale(this)
        updateCountryUi()
        updateLanguageChips("en")

        val welcomeBrand = android.text.SpannableString("OZARA+").apply {
            setSpan(
                android.text.style.ForegroundColorSpan(ContextCompat.getColor(this@SignupActivity, R.color.ozara_white)),
                0,
                5,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            setSpan(
                android.text.style.ForegroundColorSpan(ContextCompat.getColor(this@SignupActivity, R.color.ozara_purple_accent)),
                5,
                6,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        binding.tvWelcomeBrand.text = welcomeBrand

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
        }

        // Step 1: Welcome actions
        binding.btnWelcomeGoogle.applyOzaraTapAnim(tooltipLabel = getString(R.string.continue_with_google)) {
            startGoogleSignIn()
        }
        binding.btnWelcomeEmail.applyOzaraTapAnim(tooltipLabel = getString(R.string.continue_with_email)) {
            showStep(Step.EMAIL_AUTH, animate = true)
            binding.etEmailInput.requestFocus()
        }
        binding.tvWelcomeTerms.setOnClickListener {
            AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
                .setTitle("OZARA+ Terms & Privacy")
                .setMessage(
                    "• 100% Human Chat — zero AI bots or tracking.\n" +
                        "• Your OZARA+ Virtual Phone Number works inside OZARA+ for chats, calls, and adding friends.\n" +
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

    private fun startGoogleSignIn() {
        if (isSubmitting) return
        lifecycleScope.launch {
            setWelcomeGoogleLoading(true)
            val credResult = AccountManager.signInWithCredentialManager(this@SignupActivity, silentOnly = false)
            if (credResult.isSuccess) {
                setWelcomeGoogleLoading(false)
                credResult.getOrNull()?.let { onAccountAuthenticated(it) }
            } else {
                legacyGoogleLauncher.launch(AccountManager.buildGoogleSignInIntent(this@SignupActivity))
            }
        }
    }

    private fun updateEmailModeChips(createMode: Boolean) {
        isCreateAccountMode = createMode
        binding.tvEmailError.visibility = View.GONE
        binding.chipAuthSignUp.setBackgroundResource(
            if (createMode) R.drawable.bg_blue_button_20 else R.drawable.bg_dark_card_16
        )
        binding.chipAuthSignUp.setTextColor(
            ContextCompat.getColor(this, if (createMode) R.color.ozara_white else R.color.ozara_text_grey)
        )
        binding.chipAuthSignUp.setTypeface(null, if (createMode) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)

        binding.chipAuthSignIn.setBackgroundResource(
            if (!createMode) R.drawable.bg_blue_button_20 else R.drawable.bg_dark_card_16
        )
        binding.chipAuthSignIn.setTextColor(
            ContextCompat.getColor(this, if (!createMode) R.color.ozara_white else R.color.ozara_text_grey)
        )
        binding.chipAuthSignIn.setTypeface(null, if (!createMode) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)

        binding.tvEmailContinueLabel.text = if (createMode) "Create Account" else "Sign In"
        binding.tvForgotPassword.visibility = if (createMode) View.GONE else View.VISIBLE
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
        val list = OzaraNumberManager.supportedCountries
        val labels = list.map { "${it.flagEmoji}  ${it.countryName} (${it.dialCode})" }.toTypedArray()
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Select Country")
            .setItems(labels) { _, which ->
                selectedCountry = list[which]
                updateCountryUi()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun updateCountryUi() {
        binding.tvCountryFlag.text = selectedCountry.flagEmoji
        binding.tvCountryName.text = "${selectedCountry.countryName} (${selectedCountry.dialCode})"
    }

    private fun updateLanguageChips(code: String) {
        selectedLanguageCode = code
        val mapping = listOf(
            "en" to binding.chipLangEn,
            "lg" to binding.chipLangLg,
            "sw" to binding.chipLangSw
        )
        mapping.forEach { (tag, chip) ->
            val active = tag == code
            chip.setBackgroundResource(if (active) R.drawable.bg_blue_button_20 else R.drawable.bg_dark_card_16)
            chip.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (active) R.color.ozara_white else R.color.ozara_text_grey
                )
            )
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
                binding.numberRevealCard.scaleX = 0.88f
                binding.numberRevealCard.scaleY = 0.88f
                binding.numberRevealCard.alpha = 0f
                binding.numberRevealCard.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(280L)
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
                    view.animate().alpha(1f).setDuration(220L).start()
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

    companion object {
        const val EXTRA_ADD_ACCOUNT = "extra_add_account"
    }
}
