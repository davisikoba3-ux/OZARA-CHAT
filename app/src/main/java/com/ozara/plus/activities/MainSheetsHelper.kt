package com.ozara.plus.activities

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.BuildConfig
import com.example.R
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.CornerFamily
import com.google.android.material.shape.ShapeAppearanceModel
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.ozara.plus.auth.AccountManager
import com.ozara.plus.database.OzaraDirectoryEntity
import com.ozara.plus.tv.TvActivity
import com.ozara.plus.utils.OzaraMotion
import com.ozara.plus.utils.OzaraNumberManager
import com.ozara.plus.utils.OzaraRepository
import com.ozara.plus.utils.OzaraUiUtils
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

object MainSheetsHelper {

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private fun configureExpandedSheet(dialog: BottomSheetDialog, content: View) {
        dialog.setContentView(content)
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) {
                sheet.setBackgroundResource(R.drawable.bg_bottom_sheet_black)
                val behavior = BottomSheetBehavior.from(sheet)
                behavior.state = BottomSheetBehavior.STATE_EXPANDED
                behavior.skipCollapsed = true
            }
        }
    }

    private fun addDragHandle(context: Context, root: LinearLayout) {
        val handle = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 40), dp(context, 4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(context, 2)
                bottomMargin = dp(context, 14)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(context, 4).toFloat()
                setColor(Color.parseColor("#3A3F4A"))
            }
        }
        root.addView(handle)
    }

    private fun buildSectionLabel(context: Context, label: String): TextView =
        TextView(context).apply {
            text = label
            textSize = 11f
            letterSpacing = 0.08f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_text_grey))
            setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 8))
        }

    private fun buildIconBadge(
        context: Context,
        iconRes: Int,
        tintHex: String?,
        bgHex: String
    ): FrameLayout {
        val boxSize = dp(context, 40)
        return FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(boxSize, boxSize)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(context, 12).toFloat()
                setColor(Color.parseColor(bgHex))
            }
            addView(ImageView(context).apply {
                val iconSz = dp(context, 22)
                layoutParams = FrameLayout.LayoutParams(iconSz, iconSz, Gravity.CENTER)
                setImageResource(iconRes)
                if (tintHex != null) {
                    setColorFilter(Color.parseColor(tintHex))
                }
                contentDescription = null
            })
        }
    }

    private fun buildActionCardRow(
        context: Context,
        title: String,
        subtitle: String,
        iconRes: Int,
        iconTintHex: String?,
        badgeBgHex: String,
        titleColor: Int = ContextCompat.getColor(context, R.color.ozara_white),
        showChevron: Boolean = true,
        badgeTag: String? = null,
        onClick: () -> Unit
    ): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(context, 60)
            setBackgroundResource(R.drawable.bg_dark_card_16)
            foreground = ContextCompat.getDrawable(context, R.drawable.bg_ripple_blue)
            setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 10) }
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

        row.addView(buildIconBadge(context, iconRes, iconTintHex, badgeBgHex))

        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(context, 12)
                marginEnd = dp(context, 8)
            }
        }
        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(TextView(context).apply {
            text = title
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(titleColor)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        if (!badgeTag.isNullOrBlank()) {
            titleRow.addView(TextView(context).apply {
                text = badgeTag
                textSize = 10f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#34C759"))
                setPadding(dp(context, 7), dp(context, 2), dp(context, 7), dp(context, 2))
                background = GradientDrawable().apply {
                    cornerRadius = dp(context, 8).toFloat()
                    setColor(Color.parseColor("#1F34C759"))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(context, 8) }
            })
        }
        col.addView(titleRow)
        if (subtitle.isNotBlank()) {
            col.addView(TextView(context).apply {
                text = subtitle
                textSize = 12f
                setTextColor(ContextCompat.getColor(context, R.color.ozara_text_grey))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(context, 2), 0, 0)
            })
        }
        row.addView(col)

        if (showChevron) {
            row.addView(ImageView(context).apply {
                val sz = dp(context, 18)
                layoutParams = LinearLayout.LayoutParams(sz, sz)
                setImageResource(R.drawable.ic_chevron_right_20)
                setColorFilter(ContextCompat.getColor(context, R.color.ozara_text_grey))
                contentDescription = null
            })
        }
        return row
    }

    private fun buildAvatarCircle(
        context: Context,
        displayName: String,
        avatarUrl: String?,
        sizeDp: Int = 48,
        isOnline: Boolean = false
    ): FrameLayout {
        val px = dp(context, sizeDp)
        val container = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(px, px)
        }
        val initialView = TextView(context).apply {
            layoutParams = FrameLayout.LayoutParams(px, px)
            setBackgroundResource(R.drawable.bg_circle_blue)
            gravity = Gravity.CENTER
            textSize = (sizeDp * 0.36f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
        }
        val imgView = ShapeableImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(px, px)
            scaleType = ImageView.ScaleType.CENTER_CROP
            shapeAppearanceModel = ShapeAppearanceModel.builder()
                .setAllCorners(CornerFamily.ROUNDED, px / 2f)
                .build()
            contentDescription = displayName
        }
        OzaraUiUtils.bindAvatar(imgView, initialView, displayName, avatarUrl)
        container.addView(initialView)
        container.addView(imgView)

        if (isOnline) {
            val dotPx = dp(context, 12)
            container.addView(View(context).apply {
                layoutParams = FrameLayout.LayoutParams(dotPx, dotPx, Gravity.BOTTOM or Gravity.END)
                setBackgroundResource(R.drawable.bg_online_dot_blue)
            })
        }
        return container
    }

    fun showHeaderOverflowMenu(activity: MainActivity) {
        val dialog = BottomSheetDialog(activity, R.style.OzaraBottomSheetDialogTheme)
        val scroll = ScrollView(activity).apply {
            isFillViewport = true
        }
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 18), dp(activity, 12), dp(activity, 18), dp(activity, 24))
        }
        addDragHandle(activity, root)

        val profileHolder = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(profileHolder)

        activity.lifecycleScope.launch {
            val acc = AccountManager.getActiveAccount(activity)
            if (acc != null) {
                profileHolder.removeAllViews()
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(activity, 68)
                    setBackgroundResource(R.drawable.bg_dark_card_16)
                    foreground = ContextCompat.getDrawable(activity, R.drawable.bg_ripple_blue)
                    setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(activity, 14) }
                    setOnClickListener {
                        dialog.dismiss()
                        OzaraMotion.openActivityIos(activity, Intent(activity, ProfileActivity::class.java))
                    }
                }
                card.addView(buildAvatarCircle(activity, acc.displayName, acc.profilePicUrl, sizeDp = 48, isOnline = true))

                val info = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(activity, 12)
                        marginEnd = dp(activity, 8)
                    }
                }
                val nameRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                nameRow.addView(TextView(activity).apply {
                    text = acc.displayName
                    textSize = 16f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                if (acc.isVerified) {
                    nameRow.addView(ImageView(activity).apply {
                        val sz = dp(activity, 16)
                        layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginStart = dp(activity, 5) }
                        setImageResource(R.drawable.ic_bluetick_verified_16)
                        contentDescription = "Verified"
                    })
                }
                info.addView(nameRow)
                val sub = buildString {
                    append("@${acc.username}")
                    if (acc.ozaraNumberFormatted.isNotBlank()) {
                        append(" • ${acc.ozaraNumberFormatted}")
                    }
                }
                info.addView(TextView(activity).apply {
                    text = sub
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(activity, R.color.ozara_text_grey))
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(activity, 2), 0, 0)
                })
                card.addView(info)
                card.addView(ImageView(activity).apply {
                    val sz = dp(activity, 18)
                    layoutParams = LinearLayout.LayoutParams(sz, sz)
                    setImageResource(R.drawable.ic_chevron_right_20)
                    setColorFilter(ContextCompat.getColor(activity, R.color.ozara_text_grey))
                    contentDescription = null
                })
                profileHolder.addView(card)
            }
        }

        root.addView(buildSectionLabel(activity, "QUICK ACTIONS"))

        root.addView(
            buildActionCardRow(
                context = activity,
                title = "Search Chats",
                subtitle = "Filter conversations, people & messages",
                iconRes = R.drawable.ic_search_24,
                iconTintHex = "#2A68FF",
                badgeBgHex = "#262A68FF"
            ) {
                dialog.dismiss()
                activity.toggleGlobalSearchFromChild()
            }
        )
        root.addView(
            buildActionCardRow(
                context = activity,
                title = activity.getString(R.string.drawer_tv),
                subtitle = "Live TV channels, radio & DVR recordings",
                iconRes = R.drawable.ic_tv_24,
                iconTintHex = "#00C2FF",
                badgeBgHex = "#2600C2FF"
            ) {
                dialog.dismiss()
                OzaraMotion.openActivityIos(activity, Intent(activity, TvActivity::class.java))
            }
        )
        root.addView(
            buildActionCardRow(
                context = activity,
                title = activity.getString(R.string.drawer_browser),
                subtitle = "Fast private web & media downloads",
                iconRes = R.drawable.ic_browser_24,
                iconTintHex = "#7B2DFF",
                badgeBgHex = "#267B2DFF"
            ) {
                dialog.dismiss()
                OzaraMotion.openActivityIos(activity, Intent(activity, BrowserActivity::class.java))
            }
        )

        val isAdminUser = com.ozara.plus.firebase.OzaraCountryControl.isBossAdminEmail(
            runCatching { Firebase.auth.currentUser?.email }.getOrNull()
        )
        if (isAdminUser) {
            root.addView(buildSectionLabel(activity, "ADMINISTRATION"))
            root.addView(
                buildActionCardRow(
                    context = activity,
                    title = "Admin Studio",
                    subtitle = "Manage users, BlueTick, links & Live TV",
                    iconRes = R.drawable.ic_shield_24,
                    iconTintHex = "#34C759",
                    badgeBgHex = "#2634C759",
                    badgeTag = "ADMIN"
                ) {
                    dialog.dismiss()
                    OzaraMotion.openActivityIos(activity, Intent(activity, AdminStudioActivity::class.java))
                }
            )
        }

        root.addView(buildSectionLabel(activity, "ACCOUNT & PREFERENCES"))
        root.addView(
            buildActionCardRow(
                context = activity,
                title = "Switch Account",
                subtitle = "Switch between signed-in profiles",
                iconRes = R.drawable.ic_group_24,
                iconTintHex = "#FF7A18",
                badgeBgHex = "#26FF7A18"
            ) {
                dialog.dismiss()
                showAccountSwitcherSheet(activity)
            }
        )
        root.addView(
            buildActionCardRow(
                context = activity,
                title = activity.getString(R.string.drawer_settings),
                subtitle = "Privacy, notifications, storage & backup",
                iconRes = R.drawable.ic_settings_24,
                iconTintHex = "#A0A0AA",
                badgeBgHex = "#268A8A93"
            ) {
                dialog.dismiss()
                OzaraMotion.openActivityIos(activity, Intent(activity, SettingsActivity::class.java))
            }
        )
        root.addView(
            buildActionCardRow(
                context = activity,
                title = activity.getString(R.string.drawer_signout),
                subtitle = "Sign out from this device",
                iconRes = R.drawable.ic_close_24,
                iconTintHex = "#FF3B4E",
                badgeBgHex = "#24FF3B4E",
                titleColor = ContextCompat.getColor(activity, R.color.ozara_error_red),
                showChevron = false
            ) {
                dialog.dismiss()
                AccountManager.signOut(activity)
                activity.startActivity(Intent(activity, SignupActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                })
                activity.finish()
            }
        )

        scroll.addView(root)
        configureExpandedSheet(dialog, scroll)
        dialog.show()
    }

    fun showToolsOverflowMenu(activity: AppCompatActivity) {
        val dialog = BottomSheetDialog(activity, R.style.OzaraBottomSheetDialogTheme)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 18), dp(activity, 12), dp(activity, 18), dp(activity, 24))
        }
        addDragHandle(activity, root)
        root.addView(TextView(activity).apply {
            text = "Tools & Account"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
            setPadding(dp(activity, 4), 0, dp(activity, 4), dp(activity, 12))
        })

        root.addView(
            buildActionCardRow(
                context = activity,
                title = activity.getString(R.string.drawer_profile),
                subtitle = "Edit display name, bio, photo & number",
                iconRes = R.drawable.ic_person_24,
                iconTintHex = "#2A68FF",
                badgeBgHex = "#262A68FF"
            ) {
                dialog.dismiss()
                OzaraMotion.openActivityIos(activity, Intent(activity, ProfileActivity::class.java))
            }
        )
        root.addView(
            buildActionCardRow(
                context = activity,
                title = activity.getString(R.string.drawer_settings),
                subtitle = "Security lock, notifications & storage",
                iconRes = R.drawable.ic_settings_24,
                iconTintHex = "#A0A0AA",
                badgeBgHex = "#268A8A93"
            ) {
                dialog.dismiss()
                OzaraMotion.openActivityIos(activity, Intent(activity, SettingsActivity::class.java))
            }
        )
        root.addView(
            buildActionCardRow(
                context = activity,
                title = "Invite Friend to OZARA+",
                subtitle = "Share your OZARA+ link with friends",
                iconRes = R.drawable.ic_share_24,
                iconTintHex = "#34C759",
                badgeBgHex = "#2634C759"
            ) {
                dialog.dismiss()
                val uid = AccountManager.getActiveUid(activity) ?: "friend"
                activity.startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, "Join me on OZARA+: https://ozara.me/$uid")
                        },
                        "Invite Friend"
                    )
                )
            }
        )
        root.addView(
            buildActionCardRow(
                context = activity,
                title = "About OZARA+",
                subtitle = "Version v${BuildConfig.VERSION_NAME}",
                iconRes = R.drawable.ic_info_24,
                iconTintHex = "#00C2FF",
                badgeBgHex = "#2600C2FF",
                showChevron = false
            ) {
                dialog.dismiss()
                AlertDialog.Builder(activity, R.style.OzaraAlertDialogTheme)
                    .setTitle("About OZARA+")
                    .setMessage("OZARA+ v${BuildConfig.VERSION_NAME}\nPure Black messaging, Live TV & Status updates.")
                    .setPositiveButton("Close", null)
                    .show()
            }
        )

        configureExpandedSheet(dialog, root)
        dialog.show()
    }

    fun showNewChatBottomSheet(activity: AppCompatActivity) {
        val dialog = BottomSheetDialog(activity, R.style.OzaraBottomSheetDialogTheme)
        val scroll = ScrollView(activity).apply { isFillViewport = true }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 18), dp(activity, 12), dp(activity, 18), dp(activity, 24))
        }
        addDragHandle(activity, container)

        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(activity, 2), 0, 0, dp(activity, 14))
        }
        val titleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(activity).apply {
            text = "Start New Conversation"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
        })
        titleCol.addView(TextView(activity).apply {
            text = "Message real OZARA+ users or create a room"
            textSize = 13f
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_text_grey))
            setPadding(0, dp(activity, 2), 0, 0)
        })
        headerRow.addView(titleCol)
        headerRow.addView(ImageButton(activity).apply {
            val sz = dp(activity, 48)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            setImageResource(R.drawable.ic_close_24)
            setColorFilter(ContextCompat.getColor(activity, R.color.ozara_text_grey))
            background = ContextCompat.getDrawable(activity, R.drawable.bg_ripple_blue)
            contentDescription = "Close"
            setOnClickListener { dialog.dismiss() }
        })
        container.addView(headerRow)

        // Primary CTA Card: Find Real OZARA+ Users
        val heroCard = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(activity, 68)
            setBackgroundResource(R.drawable.bg_blue_button_20)
            setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(activity, 16) }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                dialog.dismiss()
                showFindFriendByNumberSheet(activity)
            }
        }
        heroCard.addView(buildIconBadge(activity, R.drawable.ic_search_24, "#FFFFFF", "#33FFFFFF"))
        val heroCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(activity, 12)
                marginEnd = dp(activity, 8)
            }
        }
        heroCol.addView(TextView(activity).apply {
            text = "Find Friend by Number or Name"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
        })
        heroCol.addView(TextView(activity).apply {
            text = "Browse active OZARA+ members & start chatting"
            textSize = 12f
            setTextColor(Color.parseColor("#E6FFFFFF"))
            setPadding(0, dp(activity, 2), 0, 0)
        })
        heroCard.addView(heroCol)
        heroCard.addView(ImageView(activity).apply {
            val sz = dp(activity, 20)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            setImageResource(R.drawable.ic_chevron_right_20)
            setColorFilter(Color.WHITE)
            contentDescription = null
        })
        container.addView(heroCard)

        container.addView(buildSectionLabel(activity, "CREATE A SPACE"))

        data class RoomOption(
            val label: String,
            val subtitle: String,
            val kind: String,
            val iconRes: Int,
            val tint: String,
            val badgeBg: String
        )

        val options = listOf(
            RoomOption("Go Live (WebRTC)", "Stream live video & chat in real time", "LIVE", R.drawable.ic_videocam_24, "#E53935", "#26E53935"),
            RoomOption("New Channel", "Broadcast updates to unlimited subscribers", "CHANNEL", R.drawable.ic_megaphone_24, "#7B2DFF", "#267B2DFF"),
            RoomOption("New Group", "Multi-member chat, media & group calls", "GROUP", R.drawable.ic_group_24, "#2A68FF", "#262A68FF"),
            RoomOption("New Broadcast", "Send a message to multiple contacts privately", "BROADCAST", R.drawable.ic_megaphone_24, "#34C759", "#2634C759"),
            RoomOption("New Community", "Organize topic groups under one hub", "COMMUNITY", R.drawable.ic_group_24, "#00C2FF", "#2600C2FF"),
            RoomOption("New Secret Chat", "24h disappearing private conversation", "SECRET", R.drawable.ic_lock_16, "#34C759", "#2634C759")
        )
        options.forEach { opt ->
            container.addView(
                buildActionCardRow(
                    context = activity,
                    title = opt.label,
                    subtitle = opt.subtitle,
                    iconRes = opt.iconRes,
                    iconTintHex = opt.tint,
                    badgeBgHex = opt.badgeBg
                ) {
                    dialog.dismiss()
                    when (opt.kind) {
                        "LIVE" -> showStartLiveSheet(activity)
                        "BROADCAST" -> showNewBroadcastSheet(activity)
                        else -> showCreateThreadSheet(activity, opt.label, opt.kind, opt.iconRes, opt.tint, opt.badgeBg)
                    }
                }
            )
        }

        scroll.addView(container)
        configureExpandedSheet(dialog, scroll)
        dialog.show()
    }

    fun showFindFriendByNumberSheet(activity: AppCompatActivity, initialQuery: String = "") {
        val sheet = BottomSheetDialog(activity, R.style.OzaraBottomSheetDialogTheme)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 18), dp(activity, 12), dp(activity, 18), dp(activity, 20))
        }
        addDragHandle(activity, root)

        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(activity, 2), 0, 0, dp(activity, 12))
        }
        val titleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(activity).apply {
            text = "Find People on OZARA+"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
        })
        val tvCountSub = TextView(activity).apply {
            text = "Loading real OZARA+ directory..."
            textSize = 12f
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_text_grey))
            setPadding(0, dp(activity, 2), 0, 0)
        }
        titleCol.addView(tvCountSub)
        headerRow.addView(titleCol)

        var currentQuery = initialQuery
        lateinit var runSearchFn: (String) -> Unit

        headerRow.addView(ImageButton(activity).apply {
            val sz = dp(activity, 48)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            setImageResource(R.drawable.ic_sync_16)
            setColorFilter(ContextCompat.getColor(activity, R.color.ozara_blue_primary))
            background = ContextCompat.getDrawable(activity, R.drawable.bg_ripple_blue)
            contentDescription = "Refresh directory"
            setOnClickListener { runSearchFn(currentQuery) }
        })
        headerRow.addView(ImageButton(activity).apply {
            val sz = dp(activity, 48)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            setImageResource(R.drawable.ic_close_24)
            setColorFilter(ContextCompat.getColor(activity, R.color.ozara_text_grey))
            background = ContextCompat.getDrawable(activity, R.drawable.bg_ripple_blue)
            contentDescription = "Close"
            setOnClickListener { sheet.dismiss() }
        })
        root.addView(headerRow)

        // Styled rounded search pill
        val searchBox = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(activity, 48)
            setBackgroundResource(R.drawable.bg_input_bar_28)
            setPadding(dp(activity, 14), 0, dp(activity, 4), 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(activity, 12) }
        }
        searchBox.addView(ImageView(activity).apply {
            val sz = dp(activity, 20)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = dp(activity, 10) }
            setImageResource(R.drawable.ic_search_24)
            setColorFilter(ContextCompat.getColor(activity, R.color.ozara_text_grey))
            contentDescription = null
        })
        val etSearch = EditText(activity).apply {
            hint = activity.getString(R.string.find_friend_hint)
            setText(initialQuery)
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
            setHintTextColor(ContextCompat.getColor(activity, R.color.ozara_text_grey))
            textSize = 14f
            setSingleLine(true)
            background = null
            layoutParams = LinearLayout.LayoutParams(0, dp(activity, 48), 1f)
        }
        val btnClear = ImageButton(activity).apply {
            val sz = dp(activity, 48)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            setImageResource(R.drawable.ic_close_24)
            setColorFilter(ContextCompat.getColor(activity, R.color.ozara_text_grey))
            background = ContextCompat.getDrawable(activity, R.drawable.bg_ripple_blue)
            contentDescription = "Clear search"
            visibility = if (initialQuery.isBlank()) View.GONE else View.VISIBLE
            setOnClickListener {
                etSearch.setText("")
            }
        }
        searchBox.addView(etSearch)
        searchBox.addView(btnClear)
        root.addView(searchBox)

        val progress = ProgressBar(activity).apply {
            layoutParams = LinearLayout.LayoutParams(dp(activity, 28), dp(activity, 28)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(activity, 8)
                bottomMargin = dp(activity, 8)
            }
            visibility = View.VISIBLE
        }
        root.addView(progress)

        val maxListHeight = (activity.resources.displayMetrics.heightPixels * 0.46f).toInt()
            .coerceAtLeast(dp(activity, 280))
        val resultsScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                maxListHeight
            )
        }
        val resultsContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        resultsScroll.addView(resultsContainer)
        root.addView(resultsScroll)

        var searchJob: Job? = null
        runSearchFn = { q ->
            currentQuery = q
            searchJob?.cancel()
            searchJob = activity.lifecycleScope.launch {
                progress.visibility = View.VISIBLE
                if (q.isNotBlank()) delay(140L)
                // Ensure current signed-in user is also synced first
                AccountManager.ensureCurrentUserCloudProfileSynced(activity)
                val matches = OzaraRepository.searchDirectoryByNameOrNumber(activity, q)
                progress.visibility = View.GONE
                resultsContainer.removeAllViews()
                val trimmed = q.trim()
                tvCountSub.text = when {
                    matches.isEmpty() && trimmed.isBlank() -> "No other registered members yet"
                    matches.isEmpty() -> "No matching users for \"$trimmed\""
                    else -> "${matches.size} real OZARA+ member(s) found"
                }

                if (matches.isEmpty()) {
                    val emptyCard = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        setBackgroundResource(R.drawable.bg_dark_card_16)
                        setPadding(dp(activity, 20), dp(activity, 24), dp(activity, 20), dp(activity, 20))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(activity, 4) }
                    }
                    emptyCard.addView(buildIconBadge(activity, R.drawable.ic_person_24, "#2A68FF", "#262A68FF"))
                    emptyCard.addView(TextView(activity).apply {
                        text = if (trimmed.isBlank()) "No Other Users Yet" else "No User Found"
                        textSize = 16f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
                        setPadding(0, dp(activity, 12), 0, dp(activity, 4))
                    })
                    emptyCard.addView(TextView(activity).apply {
                        text = if (trimmed.isBlank()) {
                            "Only real signed-up OZARA+ accounts appear here. Invite friends or share your OZARA+ number so they can join and chat with you."
                        } else {
                            "No registered OZARA+ user matched \"$trimmed\". Check spelling or invite them below."
                        }
                        textSize = 13f
                        gravity = Gravity.CENTER
                        setTextColor(ContextCompat.getColor(activity, R.color.ozara_text_grey))
                        setPadding(0, 0, 0, dp(activity, 16))
                    })

                    val btnRow = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        )
                    }
                    val copyBtn = TextView(activity).apply {
                        text = "Copy My Number"
                        textSize = 13f
                        setTypeface(null, Typeface.BOLD)
                        gravity = Gravity.CENTER
                        minimumHeight = dp(activity, 48)
                        setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
                        setBackgroundResource(R.drawable.bg_outline_white_20)
                        setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 10))
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = dp(activity, 8)
                        }
                        setOnClickListener {
                            activity.lifecycleScope.launch {
                                val me = AccountManager.getActiveAccount(activity)
                                val myNum = me?.ozaraNumberFormatted.orEmpty().ifBlank { "@${me?.username ?: "member"}" }
                                OzaraNumberManager.copyOzaraNumber(activity, myNum)
                            }
                        }
                    }
                    val inviteBtn = TextView(activity).apply {
                        text = "Invite Friend"
                        textSize = 13f
                        setTypeface(null, Typeface.BOLD)
                        gravity = Gravity.CENTER
                        minimumHeight = dp(activity, 48)
                        setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
                        setBackgroundResource(R.drawable.bg_blue_button_28)
                        setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 10))
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        setOnClickListener {
                            activity.lifecycleScope.launch {
                                val me = AccountManager.getActiveAccount(activity)
                                val myNum = me?.ozaraNumberFormatted.orEmpty().ifBlank { "@${me?.username ?: "friend"}" }
                                OzaraNumberManager.shareOzaraNumber(activity, myNum)
                            }
                        }
                    }
                    btnRow.addView(copyBtn)
                    btnRow.addView(inviteBtn)
                    emptyCard.addView(btnRow)
                    resultsContainer.addView(emptyCard)
                } else {
                    matches.forEach { peer ->
                        resultsContainer.addView(buildPeerDirectoryRow(activity, peer, sheet))
                    }
                }
            }
        }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val txt = s?.toString().orEmpty()
                btnClear.visibility = if (txt.isBlank()) View.GONE else View.VISIBLE
                runSearchFn(txt)
            }
        })

        runSearchFn(initialQuery)
        configureExpandedSheet(sheet, root)
        sheet.show()
    }

    private fun buildPeerDirectoryRow(
        activity: AppCompatActivity,
        peer: OzaraDirectoryEntity,
        sheet: BottomSheetDialog
    ): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_dark_card_16)
            setPadding(dp(activity, 12), dp(activity, 12), dp(activity, 10), dp(activity, 12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(activity, 10) }
        }

        row.addView(
            buildAvatarCircle(
                context = activity,
                displayName = peer.displayName,
                avatarUrl = peer.avatarUrl,
                sizeDp = 48,
                isOnline = peer.isOnline
            )
        )

        val infoCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(activity, 12)
                marginEnd = dp(activity, 8)
            }
        }
        val nameRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        nameRow.addView(TextView(activity).apply {
            text = peer.displayName
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        if (peer.isVerified) {
            nameRow.addView(ImageView(activity).apply {
                val sz = dp(activity, 16)
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginStart = dp(activity, 4) }
                setImageResource(R.drawable.ic_bluetick_verified_16)
                contentDescription = "Verified"
            })
        }
        infoCol.addView(nameRow)
        val sub = buildString {
            append("@${peer.username}")
            if (peer.ozaraNumberFormatted.isNotBlank()) {
                append(" • ${peer.ozaraNumberFormatted}")
            }
        }
        infoCol.addView(TextView(activity).apply {
            text = sub
            textSize = 12f
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_text_grey))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(activity, 2), 0, 0)
        })
        if (peer.bio.isNotBlank() && peer.bio != "Hey, I'm on OZARA+") {
            infoCol.addView(TextView(activity).apply {
                text = peer.bio
                textSize = 11f
                setTextColor(Color.parseColor("#6E717C"))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(activity, 1), 0, 0)
            })
        }
        row.addView(infoCol)

        val chatBtn = TextView(activity).apply {
            text = "Chat"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            minimumWidth = dp(activity, 64)
            minimumHeight = dp(activity, 48)
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
            setBackgroundResource(R.drawable.bg_blue_button_28)
            setPadding(dp(activity, 16), dp(activity, 8), dp(activity, 16), dp(activity, 8))
            setOnClickListener {
                activity.lifecycleScope.launch {
                    val thread = OzaraRepository.startOrGetDirectChat(activity, peer)
                    sheet.dismiss()
                    OzaraMotion.openActivityIos(
                        activity,
                        Intent(activity, ChatActivity::class.java).apply {
                            putExtra(ChatActivity.EXTRA_CHAT_ID, thread.chatId)
                        }
                    )
                }
            }
        }
        row.addView(chatBtn)

        val callBtn = ImageButton(activity).apply {
            layoutParams = LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)).apply {
                marginStart = dp(activity, 4)
            }
            setImageResource(R.drawable.ic_call_24)
            setColorFilter(ContextCompat.getColor(activity, R.color.ozara_white))
            background = ContextCompat.getDrawable(activity, R.drawable.bg_ripple_blue)
            contentDescription = "Call ${peer.displayName}"
            setOnClickListener {
                sheet.dismiss()
                OzaraMotion.openActivityIos(
                    activity,
                    Intent(activity, CallActivity::class.java).apply {
                        putExtra(CallActivity.EXTRA_PEER_UID, peer.uid)
                        putExtra(CallActivity.EXTRA_PEER_NAME, peer.displayName)
                        putExtra(CallActivity.EXTRA_CALL_TYPE, "VOICE")
                    }
                )
            }
        }
        row.addView(callBtn)
        return row
    }

    fun showCreateChannelSheet(activity: AppCompatActivity) {
        showCreateThreadSheet(
            activity = activity,
            titleLabel = "Channel",
            kind = "CHANNEL",
            iconRes = R.drawable.ic_megaphone_24,
            iconTintHex = "#7B2DFF",
            badgeBgHex = "#267B2DFF"
        )
    }

    fun showStartLiveSheet(activity: AppCompatActivity) {
        val sheet = BottomSheetDialog(activity, R.style.OzaraBottomSheetDialogTheme)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 20), dp(activity, 12), dp(activity, 20), dp(activity, 24))
        }
        addDragHandle(activity, root)
        root.addView(TextView(activity).apply {
            text = "Go Live (WebRTC)"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
        })
        root.addView(TextView(activity).apply {
            text = "Start a live video broadcast so friends & followers can watch and chat with you."
            textSize = 13f
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_text_grey))
            setPadding(0, dp(activity, 4), 0, dp(activity, 14))
        })

        val inputWrap = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(activity, 52)
            setBackgroundResource(R.drawable.bg_input_bar_28)
            setPadding(dp(activity, 16), 0, dp(activity, 16), 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(activity, 16) }
        }
        val etLiveTitle = EditText(activity).apply {
            hint = "What are you streaming today?"
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
            setHintTextColor(ContextCompat.getColor(activity, R.color.ozara_text_grey))
            textSize = 15f
            setSingleLine(true)
            background = null
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(activity, 48))
        }
        inputWrap.addView(etLiveTitle)
        root.addView(inputWrap)

        root.addView(TextView(activity).apply {
            text = "Start Live Broadcast"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            minimumHeight = dp(activity, 50)
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = dp(activity, 20).toFloat()
                setColor(Color.parseColor("#E53935"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                val title = etLiveTitle.text?.toString().orEmpty().trim()
                    .ifBlank { "OZARA+ Live Stream" }
                    .take(140)
                sheet.dismiss()
                OzaraMotion.openActivityIos(
                    activity,
                    Intent(activity, LiveBroadcastActivity::class.java).apply {
                        putExtra("extra_is_host", true)
                        putExtra("extra_live_title", title)
                    }
                )
            }
        })
        configureExpandedSheet(sheet, root)
        sheet.show()
        etLiveTitle.requestFocus()
    }

    private fun showCreateThreadSheet(
        activity: AppCompatActivity,
        titleLabel: String,
        kind: String,
        iconRes: Int,
        iconTintHex: String,
        badgeBgHex: String
    ) {
        val sheet = BottomSheetDialog(activity, R.style.OzaraBottomSheetDialogTheme)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 20), dp(activity, 12), dp(activity, 20), dp(activity, 24))
        }
        addDragHandle(activity, root)

        val topRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(activity, 14))
        }
        topRow.addView(buildIconBadge(activity, iconRes, iconTintHex, badgeBgHex))
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(activity, 12)
            }
        }
        col.addView(TextView(activity).apply {
            text = titleLabel
            textSize = 19f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
        })
        col.addView(TextView(activity).apply {
            text = when (kind) {
                "CHANNEL" -> "Publish posts, videos, apps & links to followers"
                "GROUP" -> "Chat & host group voice/video calls"
                "COMMUNITY" -> "Unite multiple related groups"
                else -> "Messages auto-disappear after 24 hours"
            }
            textSize = 12f
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_text_grey))
            setPadding(0, dp(activity, 2), 0, 0)
        })
        topRow.addView(col)
        topRow.addView(ImageButton(activity).apply {
            val sz = dp(activity, 48)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            setImageResource(R.drawable.ic_close_24)
            setColorFilter(ContextCompat.getColor(activity, R.color.ozara_text_grey))
            background = ContextCompat.getDrawable(activity, R.drawable.bg_ripple_blue)
            contentDescription = "Close"
            setOnClickListener { sheet.dismiss() }
        })
        root.addView(topRow)

        val inputWrap = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(activity, 52)
            setBackgroundResource(R.drawable.bg_input_bar_28)
            setPadding(dp(activity, 16), 0, dp(activity, 16), 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(activity, 12) }
        }
        val input = EditText(activity).apply {
            hint = when (kind) {
                "CHANNEL" -> "Enter channel name"
                "GROUP" -> "Enter group name"
                "COMMUNITY" -> "Enter community name"
                else -> "Enter title or @username"
            }
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
            setHintTextColor(ContextCompat.getColor(activity, R.color.ozara_text_grey))
            textSize = 15f
            setSingleLine(true)
            background = null
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(activity, 48)
            )
        }
        inputWrap.addView(input)
        root.addView(inputWrap)

        var etChannelDesc: EditText? = null
        if (kind == "CHANNEL") {
            val descWrap = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(activity, 52)
                setBackgroundResource(R.drawable.bg_input_bar_28)
                setPadding(dp(activity, 16), dp(activity, 4), dp(activity, 16), dp(activity, 4))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(activity, 14) }
            }
            etChannelDesc = EditText(activity).apply {
                hint = "Channel description (optional)"
                setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
                setHintTextColor(ContextCompat.getColor(activity, R.color.ozara_text_grey))
                textSize = 14f
                maxLines = 2
                background = null
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(activity, 44)
                )
            }
            descWrap.addView(etChannelDesc)
            root.addView(descWrap)
        }

        val createBtn = TextView(activity).apply {
            text = "Create $titleLabel"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            minimumHeight = dp(activity, 50)
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
            setBackgroundResource(R.drawable.bg_blue_button_20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                val raw = input.text?.toString().orEmpty().trim()
                if (raw.isBlank()) {
                    OzaraUiUtils.showToast(activity, "Please enter a name")
                    return@setOnClickListener
                }
                val desc = etChannelDesc?.text?.toString().orEmpty().trim()
                sheet.dismiss()
                activity.lifecycleScope.launch {
                    val created = OzaraRepository.createThread(activity, raw, kind, description = desc)
                    OzaraMotion.openActivityIos(
                        activity,
                        Intent(activity, ChatActivity::class.java).apply {
                            putExtra(ChatActivity.EXTRA_CHAT_ID, created.chatId)
                        }
                    )
                }
            }
        }
        root.addView(createBtn)

        configureExpandedSheet(sheet, root)
        sheet.show()
        input.requestFocus()
    }

    fun showNewBroadcastSheet(activity: AppCompatActivity) {
        val sheet = BottomSheetDialog(activity, R.style.OzaraBottomSheetDialogTheme)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 18), dp(activity, 12), dp(activity, 18), dp(activity, 20))
        }
        addDragHandle(activity, root)

        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(activity, 2), 0, 0, dp(activity, 12))
        }
        val titleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(activity).apply {
            text = "New Broadcast"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
        })
        val tvSelectedSub = TextView(activity).apply {
            text = "Select recipients (0 selected)"
            textSize = 12f
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_text_grey))
            setPadding(0, dp(activity, 2), 0, 0)
        }
        titleCol.addView(tvSelectedSub)
        headerRow.addView(titleCol)
        headerRow.addView(ImageButton(activity).apply {
            val sz = dp(activity, 48)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            setImageResource(R.drawable.ic_close_24)
            setColorFilter(ContextCompat.getColor(activity, R.color.ozara_text_grey))
            background = ContextCompat.getDrawable(activity, R.drawable.bg_ripple_blue)
            contentDescription = "Close"
            setOnClickListener { sheet.dismiss() }
        })
        root.addView(headerRow)

        val msgInputWrap = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(activity, 52)
            setBackgroundResource(R.drawable.bg_input_bar_28)
            setPadding(dp(activity, 16), dp(activity, 4), dp(activity, 16), dp(activity, 4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(activity, 12) }
        }
        val etBroadcastMsg = EditText(activity).apply {
            hint = "Write broadcast message..."
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
            setHintTextColor(ContextCompat.getColor(activity, R.color.ozara_text_grey))
            textSize = 14f
            maxLines = 3
            background = null
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { minHeight = dp(activity, 44) }
        }
        msgInputWrap.addView(etBroadcastMsg)
        root.addView(msgInputWrap)

        val maxListHeight = (activity.resources.displayMetrics.heightPixels * 0.36f).toInt()
            .coerceAtLeast(dp(activity, 200))
        val listScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                maxListHeight
            ).apply { bottomMargin = dp(activity, 12) }
        }
        val listContainer = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        listScroll.addView(listContainer)
        root.addView(listScroll)

        data class RecipientTarget(
            val uid: String,
            val name: String,
            val subtitle: String,
            val avatarUrl: String,
            val existingChatId: String?,
            val directoryEntry: OzaraDirectoryEntity?
        )

        val selectedUids = linkedSetOf<String>()
        var targets: List<RecipientTarget> = emptyList()

        val btnSend = TextView(activity).apply {
            text = "Send Broadcast"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            minimumHeight = dp(activity, 50)
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
            setBackgroundResource(R.drawable.bg_blue_button_20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        root.addView(btnSend)

        fun updateSelectionHeader() {
            tvSelectedSub.text = "Select recipients (${selectedUids.size} selected)"
            btnSend.text = if (selectedUids.isEmpty()) "Send Broadcast" else "Send Broadcast to ${selectedUids.size}"
        }

        activity.lifecycleScope.launch {
            val myUid = AccountManager.getActiveUid(activity).orEmpty()
            val directThreads = OzaraRepository.observeChats(activity).first()
                .filter { !it.isGroup && !it.isChannel && !it.isCommunity && !it.isBot && !it.isSavedMessages && it.peerUid.isNotBlank() && it.peerUid != myUid }
            val dirEntries = OzaraRepository.searchDirectoryByNameOrNumber(activity, "")
                .filter { it.uid != myUid }

            val merged = LinkedHashMap<String, RecipientTarget>()
            directThreads.forEach { t ->
                merged[t.peerUid] = RecipientTarget(
                    uid = t.peerUid,
                    name = t.peerName,
                    subtitle = t.peerOzaraNumber.ifBlank { t.peerHandle },
                    avatarUrl = t.peerAvatarUrl,
                    existingChatId = t.chatId,
                    directoryEntry = null
                )
            }
            dirEntries.forEach { d ->
                if (!merged.containsKey(d.uid)) {
                    merged[d.uid] = RecipientTarget(
                        uid = d.uid,
                        name = d.displayName,
                        subtitle = d.ozaraNumberFormatted.ifBlank { "@${d.username}" },
                        avatarUrl = d.avatarUrl,
                        existingChatId = null,
                        directoryEntry = d
                    )
                }
            }
            targets = merged.values.toList()
            listContainer.removeAllViews()

            if (targets.isEmpty()) {
                listContainer.addView(TextView(activity).apply {
                    text = "No contacts yet. Find friends by number or name first."
                    textSize = 13f
                    setTextColor(ContextCompat.getColor(activity, R.color.ozara_text_grey))
                    setPadding(dp(activity, 8), dp(activity, 16), dp(activity, 8), dp(activity, 16))
                })
            } else {
                targets.forEach { item ->
                    val row = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = dp(activity, 56)
                        setBackgroundResource(R.drawable.bg_dark_card_16)
                        foreground = ContextCompat.getDrawable(activity, R.drawable.bg_ripple_blue)
                        setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 14), dp(activity, 10))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(activity, 8) }
                    }
                    row.addView(buildAvatarCircle(activity, item.name, item.avatarUrl, sizeDp = 40))
                    val col = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginStart = dp(activity, 12)
                            marginEnd = dp(activity, 8)
                        }
                    }
                    col.addView(TextView(activity).apply {
                        text = item.name
                        textSize = 14f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    if (item.subtitle.isNotBlank()) {
                        col.addView(TextView(activity).apply {
                            text = item.subtitle
                            textSize = 12f
                            setTextColor(ContextCompat.getColor(activity, R.color.ozara_text_grey))
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        })
                    }
                    row.addView(col)

                    val checkIcon = ImageView(activity).apply {
                        val sz = dp(activity, 24)
                        layoutParams = LinearLayout.LayoutParams(sz, sz)
                        setImageResource(R.drawable.ic_check_24)
                        setColorFilter(Color.parseColor("#3A3F4A"))
                        contentDescription = "Select ${item.name}"
                    }
                    row.addView(checkIcon)

                    row.setOnClickListener {
                        if (selectedUids.contains(item.uid)) {
                            selectedUids.remove(item.uid)
                            checkIcon.setColorFilter(Color.parseColor("#3A3F4A"))
                        } else {
                            selectedUids.add(item.uid)
                            checkIcon.setColorFilter(Color.parseColor("#34C759"))
                        }
                        updateSelectionHeader()
                    }
                    listContainer.addView(row)
                }
            }
        }

        btnSend.setOnClickListener {
            val text = etBroadcastMsg.text?.toString().orEmpty().trim()
            if (selectedUids.isEmpty()) {
                OzaraUiUtils.showToast(activity, "Select at least 1 contact")
                return@setOnClickListener
            }
            if (text.isBlank()) {
                OzaraUiUtils.showToast(activity, "Write a message to broadcast")
                return@setOnClickListener
            }
            btnSend.isEnabled = false
            btnSend.text = "Sending..."
            activity.lifecycleScope.launch {
                var sentCount = 0
                val chosen = targets.filter { selectedUids.contains(it.uid) }
                chosen.forEach { target ->
                    val cid = target.existingChatId ?: target.directoryEntry?.let {
                        OzaraRepository.startOrGetDirectChat(activity, it).chatId
                    }
                    if (!cid.isNullOrBlank()) {
                        val res = OzaraRepository.sendChatMessage(activity, cid, text, messageType = "TEXT")
                        if (res != null) sentCount++
                    }
                }
                sheet.dismiss()
                OzaraUiUtils.showToast(
                    activity,
                    if (sentCount > 0) "Broadcast sent to $sentCount contact(s)" else "Could not deliver broadcast"
                )
            }
        }

        configureExpandedSheet(sheet, root)
        sheet.show()
    }

    fun showAccountSwitcherSheet(activity: AppCompatActivity) {
        val sheet = BottomSheetDialog(activity, R.style.OzaraBottomSheetDialogTheme)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 18), dp(activity, 12), dp(activity, 18), dp(activity, 24))
        }
        addDragHandle(activity, root)

        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(activity, 4), 0, 0, dp(activity, 12))
        }
        val titleTv = TextView(activity).apply {
            text = "Switch Account"
            textSize = 19f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        headerRow.addView(titleTv)
        headerRow.addView(ImageButton(activity).apply {
            val sz = dp(activity, 48)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            setImageResource(R.drawable.ic_close_24)
            setColorFilter(ContextCompat.getColor(activity, R.color.ozara_text_grey))
            background = ContextCompat.getDrawable(activity, R.drawable.bg_ripple_blue)
            contentDescription = "Close"
            setOnClickListener { sheet.dismiss() }
        })
        root.addView(headerRow)

        val listBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        root.addView(listBox)

        activity.lifecycleScope.launch {
            val activeUid = AccountManager.getActiveUid(activity)
            val accounts = AccountManager.observeAllAccounts(activity).first()
            titleTv.text = "Accounts (${accounts.size}/${AccountManager.MAX_ACCOUNTS})"
            listBox.removeAllViews()
            accounts.forEach { acc ->
                val isCurrent = acc.uid == activeUid
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(activity, 64)
                    setBackgroundResource(R.drawable.bg_dark_card_16)
                    foreground = ContextCompat.getDrawable(activity, R.drawable.bg_ripple_blue)
                    setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 10))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(activity, 10) }
                    setOnClickListener {
                        sheet.dismiss()
                        if (!isCurrent) {
                            activity.lifecycleScope.launch {
                                val res = AccountManager.switchActiveAccount(activity, acc.uid)
                                res.onSuccess {
                                    OzaraUiUtils.showToast(activity, "Switched to @${acc.username}")
                                    activity.recreate()
                                }.onFailure { err ->
                                    OzaraUiUtils.showToast(activity, err.message ?: "Sign in required to switch account")
                                }
                            }
                        }
                    }
                }
                card.addView(buildAvatarCircle(activity, acc.displayName, acc.profilePicUrl, sizeDp = 44, isOnline = isCurrent))
                val info = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(activity, 12)
                    }
                }
                info.addView(TextView(activity).apply {
                    text = acc.displayName
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
                })
                info.addView(TextView(activity).apply {
                    text = "@${acc.username} • ${acc.ozaraNumberFormatted.ifBlank { acc.email }}"
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(activity, R.color.ozara_text_grey))
                })
                card.addView(info)
                if (isCurrent) {
                    card.addView(ImageView(activity).apply {
                        val sz = dp(activity, 20)
                        layoutParams = LinearLayout.LayoutParams(sz, sz)
                        setImageResource(R.drawable.ic_check_24)
                        setColorFilter(Color.parseColor("#34C759"))
                        contentDescription = "Active account"
                    })
                }
                listBox.addView(card)
            }

            if (accounts.size < AccountManager.MAX_ACCOUNTS) {
                listBox.addView(TextView(activity).apply {
                    text = "+ Add Another Account"
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    minimumHeight = dp(activity, 48)
                    setTextColor(ContextCompat.getColor(activity, R.color.ozara_white))
                    setBackgroundResource(R.drawable.bg_blue_button_20)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(activity, 4) }
                    setOnClickListener {
                        sheet.dismiss()
                        activity.startActivity(Intent(activity, SignupActivity::class.java).apply {
                            putExtra(SignupActivity.EXTRA_ADD_ACCOUNT, true)
                        })
                    }
                })
            }
        }

        configureExpandedSheet(sheet, root)
        sheet.show()
    }
}
