package com.ozara.plus.activities

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.example.BuildConfig
import com.example.R
import com.example.databinding.ActivitySplashBinding
import com.ozara.plus.auth.AccountManager
import com.ozara.plus.utils.OzaraSoundManager

@SuppressLint("CustomSplashScreen")
class SplashActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySplashBinding
    private val mainHandler = Handler(Looper.getMainLooper())
    private var navigated = false
    private val navigateRunnable = Runnable { routeNext() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivitySplashBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.splashRoot) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        OzaraSoundManager.preload(this)
        bindBranding()
        playEntranceAnimation()

        mainHandler.postDelayed(navigateRunnable, SPLASH_DURATION_MS)
    }

    private fun bindBranding() {
        val brand = SpannableString("OZARA+").apply {
            setSpan(
                ForegroundColorSpan(ContextCompat.getColor(this@SplashActivity, R.color.ozara_white)),
                0,
                5,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            setSpan(
                ForegroundColorSpan(ContextCompat.getColor(this@SplashActivity, R.color.ozara_purple_accent)),
                5,
                6,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        binding.tvSplashBrand.text = brand
        binding.tvSplashVersion.text = "v${BuildConfig.VERSION_NAME}"
    }

    private fun playEntranceAnimation() {
        val offsetPx = 18f * resources.displayMetrics.density

        binding.imgSplashLogo.alpha = 0f
        binding.imgSplashLogo.scaleX = 0.80f
        binding.imgSplashLogo.scaleY = 0.80f

        binding.splashGlow.alpha = 0f
        binding.splashGlow.scaleX = 0.70f
        binding.splashGlow.scaleY = 0.70f

        binding.tvSplashBrand.alpha = 0f
        binding.tvSplashBrand.translationY = offsetPx

        binding.tvSplashTagline.alpha = 0f
        binding.tvSplashTagline.translationY = offsetPx * 0.75f

        binding.splashFooterGroup.alpha = 0f
        binding.splashPulseRow.alpha = 0f

        binding.imgSplashLogo.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(420L)
            .setInterpolator(OvershootInterpolator(1.25f))
            .start()

        binding.splashGlow.animate()
            .alpha(0.95f)
            .scaleX(1.08f)
            .scaleY(1.08f)
            .setStartDelay(80L)
            .setDuration(560L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        binding.tvSplashBrand.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(160L)
            .setDuration(360L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        binding.tvSplashTagline.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(250L)
            .setDuration(340L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        binding.splashFooterGroup.animate()
            .alpha(1f)
            .setStartDelay(300L)
            .setDuration(320L)
            .start()

        binding.splashPulseRow.animate()
            .alpha(1f)
            .setStartDelay(280L)
            .setDuration(260L)
            .withEndAction { animatePulseDots() }
            .start()
    }

    private fun animatePulseDots() {
        if (isFinishing || isDestroyed || navigated) return
        val dots = listOf(binding.splashDot1, binding.splashDot2, binding.splashDot3)
        dots.forEachIndexed { index, dot ->
            dot.animate()
                .alpha(1f)
                .scaleX(1.25f)
                .scaleY(1.25f)
                .setStartDelay(index * 110L)
                .setDuration(220L)
                .withEndAction {
                    dot.animate()
                        .alpha(0.4f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(220L)
                        .start()
                }
                .start()
        }
    }

    private fun routeNext() {
        if (navigated || isFinishing || isDestroyed) return
        navigated = true

        val signedIn = AccountManager.isSignedIn(this)
        val profileDone = AccountManager.isOnboardingProfileComplete(this)
        val target = if (signedIn && profileDone) {
            Intent(this, MainActivity::class.java)
        } else {
            Intent(this, SignupActivity::class.java)
        }
        intent?.extras?.let { extras ->
            target.putExtras(extras)
        }
        target.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(target)
        @Suppress("DEPRECATION")
        overridePendingTransition(R.anim.fade_in_fast, R.anim.fade_out_fast)
        finish()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(navigateRunnable)
        super.onDestroy()
    }

    companion object {
        private const val SPLASH_DURATION_MS = 950L
    }
}
