package com.example.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class TvCategory(val label: String) {
    ALL("All Channels"),
    UGANDA("Uganda"),
    KENYA("Kenya"),
    RWANDA("Rwanda"),
    TANZANIA("Tanzania"),
    NEWS_SPORTS("News & Sports"),
    ENTERTAINMENT("Entertainment"),
    KIDS_ANIME("Kids & Anime"),
    FAITH("Faith & Gospel")
}

data class TvChannel(
    val id: String,
    val name: String,
    val url: String? = null,
    val embedUrl: String? = null,
    val category: TvCategory = TvCategory.ALL,
    val country: String = "Global",
    val description: String = "",
    val logoUrl: String = "",
    val referer: String = "",
    val paymentLink: String = ""
) {
    val isEmbed: Boolean get() = !embedUrl.isNullOrBlank()
    val isHls: Boolean get() = !url.isNullOrBlank() && url.contains(".m3u8", ignoreCase = true)
    val streamUri: String get() = embedUrl ?: url.orEmpty()
}

object LiveTvCatalog {
    val channels: List<TvChannel> = listOf(
        // Featured Live TV Channels
        TvChannel(
            id = "hls_kbs_tv",
            name = "KBS TV",
            url = "https://kbstv.co.ug/live/abr/master.m3u8",
            category = TvCategory.UGANDA,
            country = "Uganda",
            description = "KBS TV Uganda live stream"
        ),
        TvChannel(
            id = "hls_tv_net",
            name = "TV Net",
            url = "https://tv.tvnet.ug/hls/broadcast.m3u8",
            category = TvCategory.UGANDA,
            country = "Uganda",
            description = "TV Net Uganda live broadcast"
        ),
        TvChannel(
            id = "hls_rest_tv",
            name = "Rest TV",
            url = "https://channels.ad-ug.com/live/ch08/index.m3u8",
            category = TvCategory.UGANDA,
            country = "Uganda",
            description = "Rest TV live channel"
        ),
        TvChannel(
            id = "hls_ktv_ug",
            name = "KTV",
            url = "https://stream.kingdommediaug.com/ktv/video.m3u8",
            category = TvCategory.UGANDA,
            country = "Uganda",
            description = "Kingdom TV live stream"
        ),
        // Embed Channels
        TvChannel(
            id = "embed_meru",
            name = "MERE TV",
            embedUrl = "https://freetv.studio/embed/MERUTV.ke",
            category = TvCategory.KENYA,
            country = "Kenya",
            description = "Live local broadcast from Kenya"
        ),
        TvChannel(
            id = "embed_inooro",
            name = "Inooro TV",
            embedUrl = "https://freetv.studio/embed/InooroTV.ke",
            category = TvCategory.KENYA,
            country = "Kenya",
            description = "Top vernacular entertainment & news in Kenya"
        ),
        TvChannel(
            id = "embed_akili_kids",
            name = "Akili Kids",
            embedUrl = "https://freetv.studio/embed/AkiliKids.ke",
            category = TvCategory.KIDS_ANIME,
            country = "Kenya",
            description = "Free educational children's television"
        ),
        TvChannel(
            id = "embed_mutv",
            name = "MUTV",
            embedUrl = "https://freetv.studio/embed/MUTV.uk",
            category = TvCategory.NEWS_SPORTS,
            country = "UK",
            description = "Manchester United official sports TV"
        ),
        TvChannel(
            id = "embed_tv10_rwanda",
            name = "TV10 Rwanda",
            embedUrl = "https://freetv.studio/embed/TV10.rw",
            category = TvCategory.RWANDA,
            country = "Rwanda",
            description = "Entertainment, news & music from Kigali"
        ),
        TvChannel(
            id = "embed_rwanda_tv",
            name = "Rwanda TV",
            embedUrl = "https://freetv.studio/embed/RwandaTV.rw",
            category = TvCategory.RWANDA,
            country = "Rwanda",
            description = "Rwanda national public television broadcast"
        ),
        TvChannel(
            id = "embed_btn_tv",
            name = "BTN TV",
            embedUrl = "https://freetv.studio/embed/BTNTV.rw",
            category = TvCategory.RWANDA,
            country = "Rwanda",
            description = "Big Television Network Rwanda"
        ),
        TvChannel(
            id = "embed_mahaasin",
            name = "Mahaasin TV",
            embedUrl = "https://freetv.studio/embed/MahaasinTV.tz",
            category = TvCategory.TANZANIA,
            country = "Tanzania",
            description = "Islamic faith & community broadcasting"
        ),
        TvChannel(
            id = "embed_dodoma",
            name = "Dodoma TV",
            embedUrl = "https://freetv.studio/embed/DodomaTV.tz",
            category = TvCategory.TANZANIA,
            country = "Tanzania",
            description = "Capital city news & entertainment in Tanzania"
        ),

        // HLS Streaming Channels
        TvChannel(
            id = "hls_galaxy",
            name = "GALAXY TV",
            url = "https://livestream.galaxytv.ug/jikonkone/chunklist_w1662579560.m3u8",
            category = TvCategory.UGANDA,
            country = "Uganda",
            description = "Youth vibes, music, sports & urban culture"
        ),
        TvChannel(
            id = "hls_sky_sports",
            name = "Sky Sports UK",
            url = "https://af7a8b4e.wurl.com/manifest/f36d25e7e52f1ba8d7e56eb859c636563214f541/TEctZ2JfdGFsa1NQT1JUX0hMUw/a050e3ee-5299-4120-8f4c-618cb2d31858/2.m3u8",
            category = TvCategory.NEWS_SPORTS,
            country = "UK",
            description = "24/7 football, premier league & sports coverage"
        ),
        TvChannel(
            id = "hls_cnn",
            name = "CNN International",
            url = "https://d3bp6dwmpbdajl.cloudfront.net/v1/manifest/3722c60a815c199d9c0ef36c5b73da68a62b09d1/cc-ury0meh5m4nzm/acfcb44c-dfe3-47c6-95e3-ff2a24e7da47/0.m3u8",
            category = TvCategory.NEWS_SPORTS,
            country = "Global",
            description = "Breaking news from across the globe"
        ),
        TvChannel(
            id = "hls_bbc_news",
            name = "BBC NEWS",
            url = "https://vs-hls-push-ww-live.akamaized.net/x=4/i=urn:bbc:pips:service:bbc_news_channel_hd/t=3840/v=pv10/b=1604032/main.m3u8",
            category = TvCategory.NEWS_SPORTS,
            country = "UK",
            description = "Global trusted international news stream"
        ),
        TvChannel(
            id = "hls_304_tv",
            name = "304.tv",
            url = "https://stream8.cinerama.uz/1229/tracks-v1a1/mono.m3u8",
            category = TvCategory.ENTERTAINMENT,
            country = "Global",
            description = "Movies & entertainment channel"
        ),
        TvChannel(
            id = "hls_afrobeat",
            name = "Afrobeat TV",
            url = "https://stream.ecable.tv/afrobeats/tracks-v2a1/mono.m3u8",
            category = TvCategory.ENTERTAINMENT,
            country = "Africa",
            description = "Non-stop African music hits & videos"
        ),
        TvChannel(
            id = "hls_spark_tv",
            name = "Spark TV",
            url = "https://ams-2629.antmedia.cloud/LiveApp/streams/spark2026_adaptive.m3u8",
            category = TvCategory.UGANDA,
            country = "Uganda",
            description = "Women lifestyle, drama & Ugandan entertainment"
        ),
        TvChannel(
            id = "hls_ntv_ug",
            name = "NTV",
            url = "https://ams-2629.antmedia.cloud/LiveApp/streams/abul2026_adaptive.m3u8",
            category = TvCategory.UGANDA,
            country = "Uganda",
            description = "Top news & entertainment in Uganda"
        ),
        TvChannel(
            id = "hls_nrg_tv",
            name = "NRG TV",
            url = "https://live2.tensila.com/nrg-radio-v-1.nrgug/hls/live/mystream.m3u8",
            category = TvCategory.UGANDA,
            country = "Uganda",
            description = "Energy music, live DJs & youth entertainment"
        ),
        TvChannel(
            id = "hls_salt_tv",
            name = "Salt TV",
            url = "https://live.salttelevision.com/hls/stream.m3u8",
            category = TvCategory.FAITH,
            country = "Uganda",
            description = "Christian faith, sermons & family values"
        ),
        TvChannel(
            id = "hls_eternal_life",
            name = "Eternal Life TV",
            url = "https://live-tv.mfc-streaming-service.online/hls/orion_west.m3u8",
            category = TvCategory.FAITH,
            country = "Uganda",
            description = "Gospel broadcast & worship songs"
        ),
        TvChannel(
            id = "hls_base2",
            name = "Base2 Telefunkeni",
            url = "https://stream.base2tv.ug/live/livestream.m3u8",
            category = TvCategory.UGANDA,
            country = "Uganda",
            description = "Kampala urban entertainment stream"
        ),
        TvChannel(
            id = "hls_bukedde1",
            name = "Bukedde TV 1",
            url = "https://stream.hydeinnovations.com/bukedde1flussonic/index.m3u8",
            category = TvCategory.UGANDA,
            country = "Uganda",
            description = "Agataliiko Nfuufu, traditional news & stories"
        ),
        TvChannel(
            id = "hls_bukedde2",
            name = "Bukedde TV 2",
            url = "https://stream.hydeinnovations.com/bukedde2flussonic/index.m3u8",
            category = TvCategory.UGANDA,
            country = "Uganda",
            description = "Music, soaps & cultural programs"
        ),
        TvChannel(
            id = "hls_tv_west",
            name = "TV West",
            url = "https://stream.hydeinnovations.com/tvwest-flussonic/index.m3u8",
            category = TvCategory.UGANDA,
            country = "Uganda",
            description = "Western Uganda news, culture & music"
        ),
        TvChannel(
            id = "hls_kstv",
            name = "KSTV",
            url = "https://unseenlive.s3.eu-west-1.amazonaws.com/kstv/hls/0/stream.m3u8",
            category = TvCategory.UGANDA,
            country = "Uganda",
            description = "Live Ugandan television stream"
        ),
        TvChannel(
            id = "hls_renzori",
            name = "RENZORITV",
            url = "https://stream.rwenzoritv.com:3232/live/rwenzoritvlive.m3u8",
            category = TvCategory.UGANDA,
            country = "Uganda",
            description = "Rwenzori region live broadcasts"
        ),
        TvChannel(
            id = "hls_bbs_tv",
            name = "BBS TV",
            url = "https://bbstv.ug/hls/ch01/index.m3u8",
            category = TvCategory.UGANDA,
            country = "Uganda",
            description = "BBS Terefayina - Buganda Broadcasting Services"
        ),
        TvChannel(
            id = "hls_wan_luo",
            name = "Wan Luo",
            url = "https://stream.hydeinnovations.com/luotv-flussonic/index.m3u8",
            category = TvCategory.UGANDA,
            country = "Uganda",
            description = "Northern Uganda Luo cultural and music station"
        ),
        TvChannel(
            id = "hls_tayari_west",
            name = "Tayari West",
            url = "https://stream.hydeinnovations.com/tarari-west/index.m3u8",
            category = TvCategory.UGANDA,
            country = "Uganda",
            description = "Regional Western Uganda channel"
        ),
        TvChannel(
            id = "hls_krc_tv",
            name = "KRC TV",
            url = "https://channels.ad-ug.com/live/ch03/index.m3u8",
            category = TvCategory.UGANDA,
            country = "Uganda",
            description = "Community radio & TV network"
        ),
        TvChannel(
            id = "hls_fort_tv",
            name = "FORT TV",
            url = "https://fort.co-works.org/memfs/87017643-274a-4bc0-a786-7767a0d159c2.m3u8",
            category = TvCategory.UGANDA,
            country = "Uganda",
            description = "Fort Portal tourism & news channel"
        ),
        TvChannel(
            id = "hls_alpha_digital",
            name = "Alpha Digital",
            url = "https://streamfi-alphatvdgtl1.zettawiseroutes.com:8181/hls/stream.m3u8",
            category = TvCategory.UGANDA,
            country = "Uganda",
            description = "Digital entertainment & talk shows"
        ),
        TvChannel(
            id = "hls_ark_tv",
            name = "ARK TV",
            url = "https://stream.hydeinnovations.com/arktv-international/index.fmp4.m3u8",
            category = TvCategory.FAITH,
            country = "Uganda",
            description = "Christ's Heart Ministries international broadcast"
        ),
        TvChannel(
            id = "hls_3abn_en",
            name = "3ABN English",
            url = "https://3abn.bozztv.com/3abn2/3abn_live/smil:3abn_live.smil/playlist.m3u8",
            category = TvCategory.FAITH,
            country = "Global",
            description = "Three Angels Broadcasting Network"
        ),
        TvChannel(
            id = "hls_3abn_fr",
            name = "3ABN French",
            url = "https://3abn.bozztv.com/3abn2/Fre_live/smil:Fre_live.smil/playlist.m3u8",
            category = TvCategory.FAITH,
            country = "Global",
            description = "3ABN Français chrétien"
        ),
        TvChannel(
            id = "hls_3abn_latino",
            name = "3ABN Latino",
            url = "https://3abn.bozztv.com/3abn2/Lat_live/smil:Lat_live.smil/playlist.m3u8",
            category = TvCategory.FAITH,
            country = "Global",
            description = "3ABN en Español para la familia"
        ),
        TvChannel(
            id = "hls_3abn_int",
            name = "3ABN International",
            url = "https://3abn.bozztv.com/3abn2/Int_live/smil:Int_live.smil/playlist.m3u8",
            category = TvCategory.FAITH,
            country = "Global",
            description = "World gospel preaching and health"
        ),
        TvChannel(
            id = "hls_3abn_praise",
            name = "3ABN Praise Him",
            url = "https://3abn.bozztv.com/3abn1/PraiseHim/smil:PraiseHim.smil/playlist.m3u8",
            category = TvCategory.FAITH,
            country = "Global",
            description = "Sacred music & continuous praise"
        ),
        TvChannel(
            id = "hls_abc_news_live",
            name = "ABC News Live 1",
            url = "https://abcnews-streams.akamaized.net/hls/live/2023560/abcnewshudson1/master_40.m3u8",
            category = TvCategory.NEWS_SPORTS,
            country = "USA",
            description = "Live 24/7 American news stream"
        ),
        TvChannel(
            id = "hls_retro_crush",
            name = "RetroCrush",
            url = "https://linear-899.frequency.stream/dist/cineverse/899/hls/master/playlist.m3u8",
            category = TvCategory.KIDS_ANIME,
            country = "Global",
            description = "Classic anime streaming channel"
        ),
        TvChannel(
            id = "hls_animax",
            name = "Animax",
            url = "https://nl.utako.moe/Animax/index.m3u8",
            category = TvCategory.KIDS_ANIME,
            country = "Japan",
            description = "Japanese anime 24/7 stream"
        ),
        TvChannel(
            id = "hls_spacetoon",
            name = "Spacetoon",
            url = "https://shd-gcp-live.edgenextcdn.net/live/bitmovin-spacetoon/d8382fb9ab4b230705.m3u8",
            category = TvCategory.KIDS_ANIME,
            country = "Middle East",
            description = "Generation cartoons and youth anime"
        ),
        TvChannel(
            id = "hls_nick_web",
            name = "NickWeb",
            url = "https://vs20.live.opencaster.com/nickelodeonbrasil_68f1743d/index.m3u8",
            category = TvCategory.KIDS_ANIME,
            country = "Global",
            description = "Nickelodeon kids animations and series"
        ),
        TvChannel(
            id = "hls_nick_online",
            name = "NickOnline",
            url = "https://spongebob.x1co.com.br/hls/stream.m3u8",
            category = TvCategory.KIDS_ANIME,
            country = "Global",
            description = "SpongeBob & Nickelodeon 24/7"
        ),
        TvChannel(
            id = "hls_30a_tv",
            name = "30A Television",
            url = "https://30a-tv.com/feeds/masters/30atv.m3u8",
            category = TvCategory.ENTERTAINMENT,
            country = "USA",
            description = "Coastal lifestyle, beach vibes & events"
        ),
        TvChannel(
            id = "hls_48_hours",
            name = "48 Hours",
            url = "https://dai.google.com/linear/hls/event/JUr94WL2QAiVpGNHY5n5dA/master.m3u8",
            category = TvCategory.ENTERTAINMENT,
            country = "USA",
            description = "True crime and mystery investigation network"
        )
    )

    private val _customAddedChannels = MutableStateFlow<List<TvChannel>>(emptyList())
    val customAddedChannels: StateFlow<List<TvChannel>> = _customAddedChannels.asStateFlow()

    private val _removedChannelIds = MutableStateFlow<Set<String>>(emptySet())
    val removedChannelIds: StateFlow<Set<String>> = _removedChannelIds.asStateFlow()

    private val _disabledChannelIds = MutableStateFlow<Set<String>>(emptySet())
    val disabledChannelIds: StateFlow<Set<String>> = _disabledChannelIds.asStateFlow()

    private val _activeChannelsFlow = MutableStateFlow(channels)
    val activeChannelsFlow: StateFlow<List<TvChannel>> = _activeChannelsFlow.asStateFlow()

    private fun recomputeActiveChannels() {
        val excluded = _removedChannelIds.value + _disabledChannelIds.value
        val added = _customAddedChannels.value
        _activeChannelsFlow.value = (added + channels)
            .distinctBy { it.id }
            .filterNot { it.id in excluded }
    }

    fun allAvailableChannels(): List<TvChannel> {
        val removed = _removedChannelIds.value
        return (_customAddedChannels.value + channels)
            .distinctBy { it.id }
            .filterNot { it.id in removed }
    }

    fun isChannelEnabled(channelId: String): Boolean {
        return channelId !in _disabledChannelIds.value && channelId !in _removedChannelIds.value
    }

    fun setChannelEnabled(channelId: String, enabled: Boolean) {
        _disabledChannelIds.value = if (enabled) {
            _disabledChannelIds.value - channelId
        } else {
            _disabledChannelIds.value + channelId
        }
        recomputeActiveChannels()
    }

    fun addCustomChannel(channel: TvChannel) {
        _removedChannelIds.value = _removedChannelIds.value - channel.id
        _disabledChannelIds.value = _disabledChannelIds.value - channel.id
        _customAddedChannels.value = (listOf(channel) + _customAddedChannels.value).distinctBy { it.id }
        recomputeActiveChannels()
    }

    fun updateChannel(channel: TvChannel) {
        _removedChannelIds.value = _removedChannelIds.value - channel.id
        _customAddedChannels.value = (listOf(channel) + _customAddedChannels.value.filterNot { it.id == channel.id })
            .distinctBy { it.id }
        recomputeActiveChannels()
    }

    fun removeChannel(channelId: String) {
        _customAddedChannels.value = _customAddedChannels.value.filterNot { it.id == channelId }
        _disabledChannelIds.value = _disabledChannelIds.value - channelId
        _removedChannelIds.value = _removedChannelIds.value + channelId
        recomputeActiveChannels()
    }

    fun loadLocal(context: android.content.Context) {
        val (added, removed) = LocalLinkBrowserStore.loadLocalTvOverrides(context)
        val disabled = LocalLinkBrowserStore.loadLocalTvDisabledIds(context)
        if (added.isNotEmpty() || removed.isNotEmpty() || disabled.isNotEmpty()) {
            _customAddedChannels.value = added.distinctBy { it.id }
            _removedChannelIds.value = removed
            _disabledChannelIds.value = disabled
            recomputeActiveChannels()
        }
    }

    fun persistLocal(context: android.content.Context) {
        LocalLinkBrowserStore.saveLocalTvOverrides(
            context = context,
            added = _customAddedChannels.value,
            removedIds = _removedChannelIds.value,
            disabledIds = _disabledChannelIds.value
        )
    }

    fun applyRemoteOverrides(
        added: List<TvChannel>,
        removedIds: Set<String>,
        disabledIds: Set<String> = emptySet()
    ) {
        _customAddedChannels.value = added.distinctBy { it.id }
        _removedChannelIds.value = removedIds
        _disabledChannelIds.value = disabledIds
        recomputeActiveChannels()
    }

    fun buildCloudCatalogMap(): Map<String, Any> {
        val customList = _customAddedChannels.value.map { ch ->
            mapOf(
                "id" to ch.id,
                "name" to ch.name,
                "url" to ch.url.orEmpty(),
                "embedUrl" to ch.embedUrl.orEmpty(),
                "category" to ch.category.name,
                "country" to ch.country,
                "description" to ch.description,
                "logoUrl" to ch.logoUrl,
                "referer" to ch.referer,
                "paymentLink" to ch.paymentLink
            )
        }
        return mapOf(
            "customChannels" to customList,
            "removedChannelIds" to _removedChannelIds.value.toList(),
            "disabledChannelIds" to _disabledChannelIds.value.toList()
        )
    }

    fun applyCloudCatalogMap(map: Map<String, Any?>) {
        val rawCustom = map["customChannels"] as? List<*> ?: emptyList<Any?>()
        val parsedCustom = rawCustom.mapNotNull { item ->
            val entry = item as? Map<*, *> ?: return@mapNotNull null
            val id = (entry["id"] as? String).orEmpty().trim()
            val name = (entry["name"] as? String).orEmpty().trim()
            val url = (entry["url"] as? String)?.trim()?.ifBlank { null }
            val embedUrl = (entry["embedUrl"] as? String)?.trim()?.ifBlank { null }
            if (id.isBlank() || name.isBlank() || (url == null && embedUrl == null)) {
                return@mapNotNull null
            }
            val categoryName = (entry["category"] as? String).orEmpty()
            val cat = runCatching { TvCategory.valueOf(categoryName) }.getOrDefault(TvCategory.ENTERTAINMENT)
            TvChannel(
                id = id,
                name = name,
                url = url,
                embedUrl = embedUrl,
                category = cat,
                country = (entry["country"] as? String).orEmpty().ifBlank { "Global" },
                description = (entry["description"] as? String).orEmpty(),
                logoUrl = (entry["logoUrl"] as? String).orEmpty(),
                referer = (entry["referer"] as? String).orEmpty(),
                paymentLink = (entry["paymentLink"] as? String).orEmpty()
            )
        }
        val removed = (map["removedChannelIds"] as? List<*>)
            ?.mapNotNull { (it as? String)?.trim()?.takeIf { s -> s.isNotBlank() } }
            ?.toSet()
            ?: emptySet()
        val disabled = (map["disabledChannelIds"] as? List<*>)
            ?.mapNotNull { (it as? String)?.trim()?.takeIf { s -> s.isNotBlank() } }
            ?.toSet()
            ?: emptySet()
        applyRemoteOverrides(parsedCustom, removed, disabled)
    }

    fun resetToDefaults(context: android.content.Context) {
        _customAddedChannels.value = emptyList()
        _removedChannelIds.value = emptySet()
        _disabledChannelIds.value = emptySet()
        _activeChannelsFlow.value = channels
        LocalLinkBrowserStore.clearLocalTvOverrides(context)
    }
}

object LiveTvPlaybackConfig {
    private val userAgents = listOf(
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36",
        "Lavf/60.3.100",
        "VLC/3.0.20 LibVLC/3.0.20"
    )

    fun userAgentForAttempt(attempt: Int): String =
        userAgents[attempt.coerceAtLeast(0) % userAgents.size]

    @JvmOverloads
    fun hlsRequestHeaders(referer: String = ""): Map<String, String> = buildMap {
        put("Accept", "*/*")
        put("Accept-Language", "en-US,en;q=0.9")
        val cleanRef = referer.trim()
        if (cleanRef.isNotBlank()) {
            put("Referer", cleanRef)
        }
    }

    fun buildHlsWebPlayerHtml(streamUrl: String): String {
        val escaped = streamUrl
            .replace("&", "&amp;")
            .replace("\"", "&quot;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
        return """
            <!DOCTYPE html>
            <html>
            <head>
              <meta name="viewport" content="width=device-width,initial-scale=1.0,maximum-scale=1.0,user-scalable=no"/>
              <style>
                html, body {
                  margin:0; padding:0; width:100%; height:100%; background:#000; overflow:hidden;
                  display:flex; align-items:center; justify-content:center;
                  user-select:none; -webkit-user-select:none; -webkit-touch-callout:none;
                }
                video { width:100%; height:100%; background:#000; object-fit:contain; }
              </style>
              <script src="https://cdn.jsdelivr.net/npm/hls.js@1/dist/hls.min.js"></script>
            </head>
            <body oncontextmenu="return false;">
              <video id="tv" controls autoplay playsinline></video>
              <script>
                (function() {
                  var video = document.getElementById('tv');
                  var src = "$escaped";
                  if (video.canPlayType('application/vnd.apple.mpegurl')) {
                    video.src = src;
                    video.addEventListener('loadedmetadata', function() {
                      video.play().catch(function(){});
                    });
                  } else if (window.Hls && Hls.isSupported()) {
                    var hls = new Hls({ enableWorker: true, lowLatencyMode: true });
                    hls.loadSource(src);
                    hls.attachMedia(video);
                    hls.on(Hls.Events.MANIFEST_PARSED, function() {
                      video.play().catch(function(){});
                    });
                  } else {
                    video.src = src;
                    video.addEventListener('loadedmetadata', function() {
                      video.play().catch(function(){});
                    });
                  }
                })();
              </script>
            </body>
            </html>
        """.trimIndent()
    }
}

