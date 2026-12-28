package com.ozara.plus.tv

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.R
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.ozara.plus.activities.BrowserActivity
import com.ozara.plus.utils.OzaraUiUtils

object ObPayPassSheet {

    fun show(context: Context) {
        val sheet = BottomSheetDialog(context, R.style.OzaraBottomSheetDialogTheme)
        val density = context.resources.displayMetrics.density
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * density).toInt(), (20 * density).toInt(), (24 * density).toInt(), (32 * density).toInt())
            setBackgroundColor(Color.parseColor("#121212"))
        }

        root.addView(TextView(context).apply {
            text = "👑 OBPay VIP TV Pass"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, (8 * density).toInt())
        })

        root.addView(TextView(context).apply {
            text = "Unlock all premium TV channels, live football sports, and high-speed streaming without interruptions via OBPay."
            textSize = 13f
            setTextColor(Color.parseColor("#9CA3AF"))
            setPadding(0, 0, 0, (16 * density).toInt())
        })

        // Status Card
        val statusCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_dark_card_12)
            setPadding((16 * density).toInt(), (16 * density).toInt(), (16 * density).toInt(), (16 * density).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (16 * density).toInt() }
        }

        statusCard.addView(TextView(context).apply {
            text = "Active Subscription: Standard Free Tier"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F59E0B"))
        })

        statusCard.addView(TextView(context).apply {
            text = "Upgrade to VIP Pass to access restricted live sports & premium channels instantly."
            textSize = 12f
            setTextColor(Color.parseColor("#D1D5DB"))
            setPadding(0, (4 * density).toInt(), 0, 0)
        })

        root.addView(statusCard)

        // Pay Button
        val btnPay = TextView(context).apply {
            text = "Pay / Top-Up via OBPay (shs 5,000 / mo)"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_blue_button_28)
            setPadding((20 * density).toInt(), (14 * density).toInt(), (20 * density).toInt(), (14 * density).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * density).toInt() }
            setOnClickListener {
                sheet.dismiss()
                val intent = Intent(context, BrowserActivity::class.java).apply {
                    putExtra(BrowserActivity.EXTRA_OPEN_URL, "https://obpay.online/pay/ozara-tv")
                }
                context.startActivity(intent)
            }
        }
        root.addView(btnPay)

        root.addView(TextView(context).apply {
            text = "Managed securely by OBPay & OZARA+ Admin"
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#6B7280"))
            setPadding(0, (8 * density).toInt(), 0, 0)
        })

        sheet.setContentView(root)
        sheet.show()
    }
}
