package com.ozara.plus.models

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.text.format.DateFormat
import java.text.BreakIterator
import java.util.Date
import java.util.Locale

enum class AnimatedEmojiMotion {
    HEARTBEAT,
    LAUGH_SHAKE,
    FIRE_FLICKER,
    PARTY_BOUNCE,
    SPIN_GLOW,
    CLAP_POP,
    ROCKET_LAUNCH,
    MIND_BLOWN,
    WAVE_FLOAT
}

data class AnimatedEmojiItem(
    val id: String,
    val emoji: String,
    val title: String,
    val motion: AnimatedEmojiMotion,
    val accentHex: String,
    val subtitle: String = "Tap to bounce"
)

data class EmojiCategory(
    val title: String,
    val emojis: List<String>
)

object EmojiCatalog {
    private const val PREFS_EMOJI = "ozara_emoji_prefs"
    private const val KEY_RECENT_EMOJIS = "recent_emojis_csv"

    val categories = listOf(
        EmojiCategory(
            "Purple 💜",
            listOf(
                "💜", "🟣", "🟪", "👾", "😈", "👿", "🍇", "🍆", "🦄", "🔮", "🪻", "☂️",
                "☔", "🎆", "🌌", "🛸", "🪄", "⚛️", "☯️", "☮️", "🛐", "🆔", "🧬", "💎",
                "🎆", "✨", "⚡", "🌀", "🪩", "💫"
            )
        ),
        EmojiCategory(
            "Smileys 😀",
            listOf(
                "😀", "😃", "😄", "😁", "😆", "😅", "🤣", "😂", "🙂", "🙃", "😉", "😊",
                "😇", "🥰", "😍", "🤩", "😘", "😗", "😚", "😋", "😛", "😜", "🤪", "😝",
                "🤑", "🤗", "🤭", "🤫", "🤔", "🫡", "🤐", "🤨", "😐", "😑", "😶", "🫥",
                "😏", "😒", "🙄", "😬", "🤥", "😌", "😔", "😪", "🤤", "😴", "😷", "🤒",
                "🤕", "🤢", "🤮", "🤧", "🥵", "🥶", "🥴", "😵", "🤯", "🤠", "🥳", "🥸",
                "😎", "🤓", "🧐", "😕", "😟", "🙁", "😮", "😯", "😲", "😳", "🥺", "🥹",
                "😦", "😧", "😨", "😰", "😥", "😢", "😭", "😱", "😖", "😣", "😞", "😓",
                "😩", "😫", "🥱", "😤", "😡", "😠", "🤬"
            )
        ),
        EmojiCategory(
            "Love ❤️",
            listOf(
                "❤️", "🧡", "💛", "💚", "💙", "💜", "🖤", "🤍", "🤎", "💔", "❤️‍🔥", "❤️‍🩹",
                "❣️", "💕", "💞", "💓", "💗", "💖", "💘", "💝", "💟", "🫶", "💏", "💑",
                "🫂", "💋", "💌", "💐", "🌹", "🥀", "🌺", "🌸", "🌼", "🌻", "💍", "👑"
            )
        ),
        EmojiCategory(
            "Hands 🙌",
            listOf(
                "👍", "👎", "👏", "🙌", "👐", "🤲", "🤝", "🙏", "✌️", "🤞", "🫰", "🤟",
                "🤘", "🤙", "👌", "🤌", "🤏", "👈", "👉", "👆", "👇", "☝️", "✋", "🤚",
                "🖐️", "🖖", "👋", "🫳", "🫴", "💪", "🦾", "✊", "👊", "🤛", "🤜", "👀"
            )
        ),
        EmojiCategory(
            "Party 🎉",
            listOf(
                "🎉", "🎊", "🥳", "🎈", "🎁", "🎂", "🍰", "🧁", "🥂", "🍾", "🪩", "🎇",
                "🎆", "✨", "🌟", "⭐", "🌠", "💫", "🏆", "🥇", "🥈", "🥉", "🏅", "🎖️",
                "🎯", "🎮", "🕹️", "🎲", "♠️", "🎭", "🎨"
            )
        ),
        EmojiCategory(
            "Hype 🔥",
            listOf(
                "🔥", "⚡", "💥", "💢", "💯", "🚀", "🛸", "👑", "💎", "💸", "💰", "🤑",
                "😈", "👿", "👾", "👻", "💀", "☠️", "🤖", "👽", "🎃", "👺", "👹", "🤡",
                "🥶", "🥵", "🤯", "😵‍💫", "🌪️", "🌋"
            )
        ),
        EmojiCategory(
            "Animals 🦁",
            listOf(
                "🦁", "🐯", "🐻", "🐼", "🐨", "🦊", "🐶", "🐱", "🐭", "🐹", "🐰", "🐸",
                "🐵", "🙈", "🙉", "🙊", "🦄", "🐝", "🦋", "🐞", "🐢", "🐍", "🦖", "🐙",
                "🐬", "🐳", "🦈", "🦅", "🦉", "🦚"
            )
        ),
        EmojiCategory(
            "Food 🍕",
            listOf(
                "🍕", "🍔", "🍟", "🌭", "🌮", "🌯", "🍿", "🍩", "🍪", "🍫", "🍬", "🍭",
                "🍦", "🍨", "🍧", "☕", "🍵", "🧋", "🥤", "🧃", "🍺", "🍻", "🥂", "🍷",
                "🍉", "🍓", "🥭", "🍍", "🥑", "🍒"
            )
        ),
        EmojiCategory(
            "Travel 🌍",
            listOf(
                "🌍", "🌎", "🌏", "✈️", "🛫", "🚀", "🛸", "🚗", "🏎️", "🏍️", "⛵", "🚢",
                "🏝️", "🏔️", "⛰️", "🌋", "🌅", "🌄", "🌆", "🌃", "🌉", "🎡", "🎢", "🏟️",
                "🏰", "🗽", "🏖️", "🧭", "🗺️", "⛱️"
            )
        ),
        EmojiCategory(
            "Symbols 💯",
            listOf(
                "💯", "✅", "❌", "⚠️", "🔔", "🔕", "🔒", "🔓", "🔑", "💡", "📌", "📍",
                "📢", "🎵", "🎶", "🎤", "🎧", "🎬", "📺", "📻", "📱", "💻", "⌚", "📷",
                "🔋", "♾️", "🌀", "♻️", "🔱", "🔰"
            )
        )
    )

    val animatedPacks = listOf(
        AnimatedEmojiItem("anim_purple_heart", "💜", "Purple Pulse", AnimatedEmojiMotion.HEARTBEAT, "#7B2DFF"),
        AnimatedEmojiItem("anim_red_heart", "❤️", "Heartbeat", AnimatedEmojiMotion.HEARTBEAT, "#FF3B4E"),
        AnimatedEmojiItem("anim_fire_heart", "❤️‍🔥", "Heart on Fire", AnimatedEmojiMotion.FIRE_FLICKER, "#FF7A18"),
        AnimatedEmojiItem("anim_laugh", "😂", "LOL Bounce", AnimatedEmojiMotion.LAUGH_SHAKE, "#FFC107"),
        AnimatedEmojiItem("anim_rofl", "🤣", "ROFL Spin", AnimatedEmojiMotion.LAUGH_SHAKE, "#FFB300"),
        AnimatedEmojiItem("anim_fire", "🔥", "Blazing Fire", AnimatedEmojiMotion.FIRE_FLICKER, "#FF5722"),
        AnimatedEmojiItem("anim_party", "🥳", "Party Time", AnimatedEmojiMotion.PARTY_BOUNCE, "#FF3B8A"),
        AnimatedEmojiItem("anim_confetti", "🎉", "Confetti Pop", AnimatedEmojiMotion.PARTY_BOUNCE, "#00C2FF"),
        AnimatedEmojiItem("anim_orb", "🔮", "Mystic Orb", AnimatedEmojiMotion.SPIN_GLOW, "#9C27B0"),
        AnimatedEmojiItem("anim_alien", "👾", "Cyber Vibe", AnimatedEmojiMotion.WAVE_FLOAT, "#7B2DFF"),
        AnimatedEmojiItem("anim_clap", "👏", "Applause", AnimatedEmojiMotion.CLAP_POP, "#2A68FF"),
        AnimatedEmojiItem("anim_praise", "🙌", "Celebrate", AnimatedEmojiMotion.CLAP_POP, "#34C759"),
        AnimatedEmojiItem("anim_rocket", "🚀", "Rocket Launch", AnimatedEmojiMotion.ROCKET_LAUNCH, "#00C2FF"),
        AnimatedEmojiItem("anim_mindblown", "🤯", "Mind Blown", AnimatedEmojiMotion.MIND_BLOWN, "#FF3B8A"),
        AnimatedEmojiItem("anim_heart_eyes", "😍", "In Love", AnimatedEmojiMotion.HEARTBEAT, "#FF3B8A"),
        AnimatedEmojiItem("anim_starstruck", "🤩", "Star Struck", AnimatedEmojiMotion.SPIN_GLOW, "#FFC107"),
        AnimatedEmojiItem("anim_cool", "😎", "Cool Vibes", AnimatedEmojiMotion.WAVE_FLOAT, "#2A68FF"),
        AnimatedEmojiItem("anim_cry", "😭", "Dramatic Cry", AnimatedEmojiMotion.LAUGH_SHAKE, "#00C2FF"),
        AnimatedEmojiItem("anim_100", "💯", "100% Real", AnimatedEmojiMotion.PARTY_BOUNCE, "#FF3B4E"),
        AnimatedEmojiItem("anim_bolt", "⚡", "High Voltage", AnimatedEmojiMotion.FIRE_FLICKER, "#FFC107"),
        AnimatedEmojiItem("anim_sparkle", "✨", "Magic Glow", AnimatedEmojiMotion.SPIN_GLOW, "#7B2DFF"),
        AnimatedEmojiItem("anim_heart_hands", "🫶", "Big Love", AnimatedEmojiMotion.HEARTBEAT, "#FF3B8A"),
        AnimatedEmojiItem("anim_skull", "💀", "Too Funny", AnimatedEmojiMotion.LAUGH_SHAKE, "#8A8A93"),
        AnimatedEmojiItem("anim_crown", "👑", "Royalty", AnimatedEmojiMotion.WAVE_FLOAT, "#FFC107")
    )

    // Keep size 6 with 💜, 🔮, 👾 for compatibility
    val quickReactions = listOf("💜", "🔮", "👾", "😂", "❤️", "🔥")

    fun detectMotionStyle(rawEmoji: String): AnimatedEmojiMotion {
        val trim = rawEmoji.trim()
        animatedPacks.firstOrNull { trim.contains(it.emoji) }?.let { return it.motion }
        return when {
            trim.contains("❤") || trim.contains("💜") || trim.contains("💖") ||
                trim.contains("💕") || trim.contains("💘") || trim.contains("🫶") ||
                trim.contains("😍") || trim.contains("🥰") -> AnimatedEmojiMotion.HEARTBEAT
            trim.contains("😂") || trim.contains("🤣") || trim.contains("😭") ||
                trim.contains("😜") || trim.contains("🤪") || trim.contains("💀") -> AnimatedEmojiMotion.LAUGH_SHAKE
            trim.contains("🔥") || trim.contains("⚡") || trim.contains("💥") -> AnimatedEmojiMotion.FIRE_FLICKER
            trim.contains("🥳") || trim.contains("🎉") || trim.contains("🎊") ||
                trim.contains("🎈") || trim.contains("💯") -> AnimatedEmojiMotion.PARTY_BOUNCE
            trim.contains("👏") || trim.contains("🙌") || trim.contains("👍") ||
                trim.contains("🤝") || trim.contains("🙏") -> AnimatedEmojiMotion.CLAP_POP
            trim.contains("🚀") || trim.contains("🛸") -> AnimatedEmojiMotion.ROCKET_LAUNCH
            trim.contains("🤯") || trim.contains("😱") -> AnimatedEmojiMotion.MIND_BLOWN
            trim.contains("🔮") || trim.contains("✨") || trim.contains("🤩") ||
                trim.contains("🌟") || trim.contains("💎") -> AnimatedEmojiMotion.SPIN_GLOW
            else -> AnimatedEmojiMotion.WAVE_FLOAT
        }
    }

    /**
     * Returns 1..3 if the message contains ONLY 1 to 3 emojis (and whitespace) for WhatsApp-style jumbo animated bubbles.
     * Returns 0 if empty, >3 emojis, or contains regular text/numbers/punctuation.
     */
    fun extractStandaloneEmojiCount(text: String): Int {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.length > 24) return 0
        val clusters = mutableListOf<String>()
        val bi = BreakIterator.getCharacterInstance(Locale.ROOT)
        bi.setText(trimmed)
        var start = bi.first()
        var end = bi.next()
        while (end != BreakIterator.DONE) {
            val grapheme = trimmed.substring(start, end)
            if (grapheme.isNotBlank()) {
                if (!isEmojiCluster(grapheme)) return 0
                clusters += grapheme
                if (clusters.size > 3) return 0
            }
            start = end
            end = bi.next()
        }
        return if (clusters.size in 1..3) clusters.size else 0
    }

    private fun isEmojiCluster(grapheme: String): Boolean {
        var hasSymbolOrPictograph = false
        var i = 0
        while (i < grapheme.length) {
            val cp = grapheme.codePointAt(i)
            val charCount = Character.charCount(cp)
            val type = Character.getType(cp)
            val isEmojiRange = (cp in 0x1F300..0x1FAFF) ||
                (cp in 0x2600..0x27BF) ||
                (cp in 0x1F1E6..0x1F1FF) ||
                cp == 0x200D ||
                cp == 0xFE0F ||
                cp == 0xFE0E ||
                type == Character.OTHER_SYMBOL.toInt()
            if (!isEmojiRange) {
                return false
            }
            if (cp != 0x200D && cp != 0xFE0F && cp != 0xFE0E) {
                hasSymbolOrPictograph = true
            }
            i += charCount
        }
        return hasSymbolOrPictograph
    }

    fun getRecentEmojis(context: Context): List<String> {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_EMOJI, Context.MODE_PRIVATE)
            .getString(KEY_RECENT_EMOJIS, "")
            .orEmpty()
        if (raw.isBlank()) return quickReactions + listOf("🥳", "🫶", "🚀", "😎", "✨", "👏")
        return raw.split("|").map { it.trim() }.filter { it.isNotBlank() }.distinct()
    }

    fun recordRecentEmoji(context: Context, emoji: String) {
        val clean = emoji.trim()
        if (clean.isBlank()) return
        val updated = (listOf(clean) + getRecentEmojis(context))
            .distinct()
            .take(24)
        context.applicationContext
            .getSharedPreferences(PREFS_EMOJI, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RECENT_EMOJIS, updated.joinToString("|"))
            .apply()
    }
}

data class DetectedUrlSpan(
    val start: Int,
    val end: Int,
    val rawUrl: String,
    val normalizedUrl: String
)

object LinkDetection {
    private val urlRegex = Regex("""((https?://|www\.)[^\s<>"]+)""", RegexOption.IGNORE_CASE)

    fun extractUrls(text: String): List<String> = findUrlSpans(text).map { it.normalizedUrl }

    fun findUrlSpans(text: String): List<DetectedUrlSpan> {
        if (text.isBlank()) return emptyList()
        return urlRegex.findAll(text).mapNotNull { match ->
            val raw = match.value.trimEnd('.', ',', ')', ';', '!', '?')
            if (raw.length < 4) return@mapNotNull null
            val norm = if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) {
                raw
            } else {
                "https://$raw"
            }
            DetectedUrlSpan(
                start = match.range.first,
                end = match.range.first + raw.length,
                rawUrl = raw,
                normalizedUrl = norm
            )
        }.toList()
    }
}

object OzaraFormatters {
    fun formatTime(ms: Long): String = DateFormat.format("h:mm a", Date(ms)).toString()

    fun formatDateChip(ms: Long): String {
        val now = System.currentTimeMillis()
        val diffDays = ((now - ms) / 86_400_000L).toInt()
        return when (diffDays) {
            0 -> "Today"
            1 -> "Yesterday"
            else -> DateFormat.format("MMM d, yyyy", Date(ms)).toString()
        }
    }

    fun formatDuration(seconds: Int): String {
        val mins = seconds / 60
        val secs = seconds % 60
        return String.format(Locale.US, "%d:%02d", mins, secs)
    }

    fun formatDisappearingLabel(seconds: Int): String = when (seconds) {
        86_400 -> "24 hours"
        604_800 -> "7 days"
        7_776_000 -> "90 days"
        else -> "Off"
    }

    fun isOnline(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
