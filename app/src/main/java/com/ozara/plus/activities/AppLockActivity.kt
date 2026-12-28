package com.ozara.plus.activities

import android.app.Activity
import android.content.DialogInterface
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.R
import com.example.databinding.ActivityAppLockBinding
import com.ozara.plus.auth.AccountManager
import com.ozara.plus.utils.AppLockManager
import com.ozara.plus.utils.OzaraMotion
import com.ozara.plus.utils.OzaraMotion.applyOzaraTapAnim
import com.ozara.plus.utils.OzaraSoundManager
import com.ozara.plus.utils.OzaraUiUtils

class AppLockActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAppLockBinding
    private lateinit var dotViews: List<View>
    private val pinBuffer = StringBuilder()
    private val handler = Handler(Looper.getMainLooper())

    private var mode: String = MODE_UNLOCK
    private var firstSetupPin: String? = null
    private var cancellationSignal: CancellationSignal? = null
    private var lockoutTicker: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Prevent screenshots of the PIN lock screen
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        binding = ActivityAppLockBinding.inflate(layoutInflater)
        setContentView(binding.root)

        mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_UNLOCK
        val targetChatTitle = intent.getStringExtra(EXTRA_CHAT_TITLE).orEmpty()

        dotViews = listOf(
            binding.dotPin1, binding.dotPin2, binding.dotPin3,
            binding.dotPin4, binding.dotPin5, binding.dotPin6
        )

        setupBrandText()
        setupHeaderText(targetChatTitle)
        setupKeypad()
        updateDots()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (mode == MODE_SET_PIN || mode == MODE_UNLOCK_CHAT) {
                    setResult(Activity.RESULT_CANCELED)
                    OzaraMotion.finishModalIos(this@AppLockActivity)
                } else {
                    moveTaskToBack(true)
                }
            }
        })

        if (mode != MODE_SET_PIN) {
            checkLockoutCountdown()
            if (AppLockManager.isBiometricEnabled(this) && AppLockManager.getLockoutRemainingSeconds(this) == 0) {
                binding.root.postDelayed({ showBiometricIfSupported() }, 250L)
            }
        }
    }

    private fun setupBrandText() {
        val brand = SpannableString("OZARA+").apply {
            setSpan(
                ForegroundColorSpan(ContextCompat.getColor(this@AppLockActivity, R.color.ozara_white)),
                0, 5, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            setSpan(
                ForegroundColorSpan(ContextCompat.getColor(this@AppLockActivity, R.color.ozara_blue_primary)),
                5, 6, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        binding.tvLockBrand.text = brand
    }

    private fun setupHeaderText(chatTitle: String) {
        when (mode) {
            MODE_SET_PIN -> {
                binding.tvLockTitle.text = "Create 6-digit PIN"
                binding.tvLockSubtitle.text = "Stored securely on this device only"
                binding.btnKeyBiometric.visibility = View.INVISIBLE
                binding.btnForgotPin.text = "Cancel"
                binding.btnForgotPin.setOnClickListener {
                    setResult(Activity.RESULT_CANCELED)
                    OzaraMotion.finishModalIos(this)
                }
            }
            MODE_UNLOCK_CHAT -> {
                binding.tvLockTitle.text = "Chat Locked"
                binding.tvLockSubtitle.text = if (chatTitle.isNotBlank()) "Enter PIN to open $chatTitle" else "Enter PIN to open chat"
                binding.btnKeyBiometric.visibility = if (AppLockManager.isBiometricEnabled(this)) View.VISIBLE else View.INVISIBLE
                binding.btnForgotPin.setOnClickListener { showForgotPinDialog() }
            }
            else -> {
                binding.tvLockTitle.text = "OZARA+ Locked"
                binding.tvLockSubtitle.text = "Enter your 6-digit PIN to continue"
                binding.btnKeyBiometric.visibility = if (AppLockManager.isBiometricEnabled(this)) View.VISIBLE else View.INVISIBLE
                binding.btnForgotPin.setOnClickListener { showForgotPinDialog() }
            }
        }
    }

    private fun setupKeypad() {
        val keys = listOf(
            binding.btnKey0 to "0",
            binding.btnKey1 to "1",
            binding.btnKey2 to "2",
            binding.btnKey3 to "3",
            binding.btnKey4 to "4",
            binding.btnKey5 to "5",
            binding.btnKey6 to "6",
            binding.btnKey7 to "7",
            binding.btnKey8 to "8",
            binding.btnKey9 to "9"
        )
        keys.forEach { (btn, digit) ->
            btn.applyOzaraTapAnim(playClickSound = true) {
                onDigitPressed(digit)
            }
        }
        binding.btnKeyDelete.applyOzaraTapAnim(tooltipLabel = "Delete") {
            if (pinBuffer.isNotEmpty()) {
                pinBuffer.deleteCharAt(pinBuffer.lastIndex)
                binding.tvLockError.text = ""
                updateDots()
            }
        }
        binding.btnKeyBiometric.applyOzaraTapAnim(tooltipLabel = "Fingerprint") {
            showBiometricIfSupported()
        }
    }

    private fun onDigitPressed(digit: String) {
        if (mode != MODE_SET_PIN && AppLockManager.getLockoutRemainingSeconds(this) > 0) {
            checkLockoutCountdown()
            return
        }
        if (pinBuffer.length >= 6) return
        pinBuffer.append(digit)
        binding.tvLockError.text = ""
        updateDots()

        if (pinBuffer.length == 6) {
            val entered = pinBuffer.toString()
            handler.postDelayed({ handleCompletePin(entered) }, 120L)
        }
    }

    private fun handleCompletePin(entered: String) {
        if (mode == MODE_SET_PIN) {
            if (firstSetupPin == null) {
                firstSetupPin = entered
                pinBuffer.clear()
                updateDots()
                binding.tvLockTitle.text = "Confirm your PIN"
                binding.tvLockSubtitle.text = "Re-enter the same 6-digit PIN"
            } else if (firstSetupPin == entered) {
                AppLockManager.setPin(this, entered)
                OzaraSoundManager.playUnlock(this)
                OzaraUiUtils.showToast(this, "App Lock enabled")
                setResult(Activity.RESULT_OK)
                OzaraMotion.finishModalIos(this)
            } else {
                firstSetupPin = null
                pinBuffer.clear()
                updateDots()
                triggerWrongFeedback("PINs did not match. Try again.")
                binding.tvLockTitle.text = "Create 6-digit PIN"
                binding.tvLockSubtitle.text = "Stored securely on this device only"
            }
            return
        }

        if (AppLockManager.verifyPin(this, entered)) {
            OzaraSoundManager.playUnlock(this)
            setResult(Activity.RESULT_OK)
            OzaraMotion.finishModalIos(this)
        } else {
            pinBuffer.clear()
            updateDots()
            val rem = AppLockManager.getLockoutRemainingSeconds(this)
            if (rem > 0) {
                triggerWrongFeedback("Too many attempts. Locked for ${rem}s")
                checkLockoutCountdown()
            } else {
                triggerWrongFeedback("Wrong PIN. Please try again.")
            }
        }
    }

    private fun triggerWrongFeedback(message: String) {
        binding.tvLockError.text = message
        val rejectConstant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.REJECT
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
        runCatching { binding.pinDotsRow.performHapticFeedback(rejectConstant) }
        OzaraSoundManager.playError(this)
        OzaraMotion.animateShakeError(binding.pinDotsRow)
    }

    private fun checkLockoutCountdown() {
        lockoutTicker?.let { handler.removeCallbacks(it) }
        val rem = AppLockManager.getLockoutRemainingSeconds(this)
        if (rem <= 0) {
            binding.tvLockError.text = ""
            return
        }
        binding.tvLockError.text = "Locked. Try again in ${rem}s"
        val r = Runnable { checkLockoutCountdown() }
        lockoutTicker = r
        handler.postDelayed(r, 1000L)
    }

    private fun updateDots() {
        val count = pinBuffer.length
        dotViews.forEachIndexed { idx, v ->
            v.setBackgroundResource(
                if (idx < count) R.drawable.bg_pin_dot_filled else R.drawable.bg_pin_dot_empty
            )
            if (idx == count - 1) {
                v.scaleX = 0.7f
                v.scaleY = 0.7f
                v.animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
            }
        }
    }

    private fun showBiometricIfSupported() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        if (AppLockManager.getLockoutRemainingSeconds(this) > 0) return
        runCatching {
            cancellationSignal = CancellationSignal()
            val prompt = BiometricPrompt.Builder(this)
                .setTitle("Unlock OZARA+")
                .setSubtitle("Verify your fingerprint or face")
                .setNegativeButton("Use PIN", ContextCompat.getMainExecutor(this)) { _: DialogInterface, _: Int ->
                    cancellationSignal?.cancel()
                }
                .build()
            prompt.authenticate(
                cancellationSignal!!,
                ContextCompat.getMainExecutor(this),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        AppLockManager.markUnlocked()
                        OzaraSoundManager.playUnlock(this@AppLockActivity)
                        setResult(Activity.RESULT_OK)
                        OzaraMotion.finishModalIos(this@AppLockActivity)
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        if (errorCode != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED &&
                            errorCode != BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                        ) {
                            binding.tvLockError.text = "Use your 6-digit PIN"
                        }
                    }
                }
            )
        }
    }

    private fun showForgotPinDialog() {
        val prefs = getSharedPreferences("ozara_v5_account_prefs", MODE_PRIVATE)
        val email = prefs.getString("email", "").orEmpty().ifBlank { "your registered account" }
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Reset App Lock PIN")
            .setMessage(
                "To protect your chats on this device, resetting App Lock signs you out of $email " +
                    "and clears the local PIN lock. You can sign back in with Google."
            )
            .setPositiveButton("Sign Out & Reset PIN") { _, _ ->
                AppLockManager.disableLock(this)
                AccountManager.signOut(this)
                startActivity(android.content.Intent(this, SignupActivity::class.java).apply {
                    flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK
                })
                finish()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onDestroy() {
        super.onDestroy()
        cancellationSignal?.cancel()
        lockoutTicker?.let { handler.removeCallbacks(it) }
    }

    companion object {
        const val EXTRA_MODE = "extra_lock_mode"
        const val EXTRA_CHAT_TITLE = "extra_chat_title"
        const val MODE_UNLOCK = "UNLOCK"
        const val MODE_UNLOCK_CHAT = "UNLOCK_CHAT"
        const val MODE_SET_PIN = "SET_PIN"
    }
}
