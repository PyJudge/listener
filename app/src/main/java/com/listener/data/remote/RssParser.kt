package com.listener.data.remote

import android.util.Xml
import com.listener.data.local.db.entity.PodcastEpisodeEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class RssFeedResult(
    val channelTitle: String?,
    val channelDescription: String?,
    val episodes: List<PodcastEpisodeEntity>,
    val channelArtworkUrl: String? = null
)

@Singleton
class RssParser @Inject constructor() {

    private val rssClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    companion object {
        private const val PARSE_TIMEOUT_MS = 60_000L

        /** 날짜를 해석하지 못했을 때의 값. 저장 시 기존 pubDate가 있으면 그것을 유지한다. */
        const val UNKNOWN_PUB_DATE = 0L

        // SimpleDateFormat은 스레드 안전하지 않으므로 패턴만 두고 호출마다 새 인스턴스를 만든다
        private val DATE_PATTERNS = listOf(
            "EEE, d MMM yyyy HH:mm:ss Z",
            "EEE, d MMM yyyy HH:mm:ss zzz",
            "EEE, d MMM yyyy HH:mm Z",
            "EEE, d MMM yyyy HH:mm zzz",
            "d MMM yyyy HH:mm:ss Z",
            "d MMM yyyy HH:mm:ss zzz",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ssZ",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd"
        )

        /**
         * RSS pubDate 문자열을 epoch ms로 변환. 형식마다 따로 시도하고(하나가 실패해도 다음 형식 시도),
         * 모두 실패하면 [UNKNOWN_PUB_DATE]를 돌려준다. (예전처럼 현재 시각을 쓰면 새로고침마다 날짜가 바뀐다)
         */
        internal fun parseDate(dateStr: String?): Long {
            val raw = dateStr?.trim()?.takeIf { it.isNotEmpty() } ?: return UNKNOWN_PUB_DATE
            // 요일 표기가 틀린 피드가 있어 요일을 뗀 문자열도 시도한다
            val candidates = listOf(raw, raw.substringAfter(", ", raw).trim()).distinct()
            for (candidate in candidates) {
                for (pattern in DATE_PATTERNS) {
                    val time = runCatching {
                        SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }
                            .parse(candidate)?.time
                    }.getOrNull()
                    if (time != null && time > 0L) return time
                }
            }
            return UNKNOWN_PUB_DATE
        }
    }

    suspend fun parseEpisodes(feedUrl: String): Result<List<PodcastEpisodeEntity>> =
        withContext(Dispatchers.IO) {
            runCatching {
                withTimeout(PARSE_TIMEOUT_MS) {
                    val xmlContent = fetchRssFeed(feedUrl)
                    parseXml(xmlContent, feedUrl).episodes
                }
            }
        }

    suspend fun parseFeed(feedUrl: String): Result<RssFeedResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                withTimeout(PARSE_TIMEOUT_MS) {
                    val xmlContent = fetchRssFeed(feedUrl)
                    parseXml(xmlContent, feedUrl)
                }
            }
        }

    private fun fetchRssFeed(feedUrl: String): String {
        val request = Request.Builder()
            .url(feedUrl)
            .header("User-Agent", "Listener-Android/1.0")
            .build()

        val response = rssClient.newCall(request).execute()

        if (!response.isSuccessful) {
            throw RssParseException("Failed to fetch RSS feed: ${response.code}")
        }

        return response.body?.string()
            ?: throw RssParseException("Empty response body")
    }

    private fun parseXml(xml: String, feedUrl: String): RssFeedResult {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(StringReader(xml))

        val episodes = mutableListOf<PodcastEpisodeEntity>()
        var eventType = parser.eventType
        var currentEpisode: EpisodeBuilder? = null
        var insideItem = false
        var insideChannel = false
        var currentTag = ""

        // Channel level info
        var channelTitle: String? = null
        var channelDescription: String? = null
        var channelArtworkUrl: String? = null
        var insideChannelImage = false

        // Text accumulators for tags that may contain HTML/CDATA
        val channelDescriptionBuilder = StringBuilder()
        val episodeDescriptionBuilder = StringBuilder()
        var collectingChannelDescription = false
        var collectingEpisodeDescription = false

        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    currentTag = parser.name
                    when {
                        currentTag.equals("channel", ignoreCase = true) -> {
                            insideChannel = true
                        }
                        currentTag.equals("item", ignoreCase = true) -> {
                            insideItem = true
                            currentEpisode = EpisodeBuilder()
                        }
                        // 채널 아트워크: <itunes:image href="..."/> 우선, 없으면 <image><url>
                        insideChannel && !insideItem &&
                                currentTag.equals("itunes:image", ignoreCase = true) -> {
                            parser.getAttributeValue(null, "href")?.takeIf { it.isNotBlank() }?.let {
                                channelArtworkUrl = it.trim()
                            }
                        }
                        insideChannel && !insideItem && currentTag.equals("image", ignoreCase = true) -> {
                            insideChannelImage = true
                        }
                        insideItem && currentTag.equals("enclosure", ignoreCase = true) -> {
                            val type = parser.getAttributeValue(null, "type") ?: ""
                            if (type.startsWith("audio/") || type.isEmpty()) {
                                currentEpisode?.audioUrl = parser.getAttributeValue(null, "url")
                            }
                        }
                        // Start collecting description
                        insideChannel && !insideItem && channelDescription == null &&
                                (currentTag.equals("description", ignoreCase = true) ||
                                        currentTag.equals("itunes:summary", ignoreCase = true)) -> {
                            collectingChannelDescription = true
                            channelDescriptionBuilder.clear()
                        }
                        insideItem && (currentTag.equals("description", ignoreCase = true) ||
                                currentTag.equals("itunes:summary", ignoreCase = true)) -> {
                            collectingEpisodeDescription = true
                            episodeDescriptionBuilder.clear()
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    val text = parser.text ?: ""

                    // Accumulate description text (may contain HTML)
                    if (collectingChannelDescription) {
                        channelDescriptionBuilder.append(text)
                    }
                    if (collectingEpisodeDescription) {
                        episodeDescriptionBuilder.append(text)
                    }

                    val trimmedText = text.trim()
                    if (trimmedText.isNotEmpty()) {
                        if (insideItem && currentEpisode != null) {
                            // Episode level
                            when {
                                currentTag.equals("title", ignoreCase = true) ->
                                    currentEpisode.title = trimmedText
                                currentTag.equals("guid", ignoreCase = true) ->
                                    currentEpisode.guid = trimmedText
                                currentTag.equals("pubDate", ignoreCase = true) ->
                                    currentEpisode.pubDate = trimmedText
                                currentTag.equals("itunes:duration", ignoreCase = true) ||
                                currentTag.equals("duration", ignoreCase = true) ->
                                    currentEpisode.duration = trimmedText
                            }
                        } else if (insideChannel && !insideItem) {
                            // Channel level (podcast info)
                            when {
                                insideChannelImage && currentTag.equals("url", ignoreCase = true) -> {
                                    if (channelArtworkUrl == null) channelArtworkUrl = trimmedText
                                }
                                insideChannelImage -> Unit // <image><title> 등은 채널 제목이 아니다
                                currentTag.equals("title", ignoreCase = true) && channelTitle == null ->
                                    channelTitle = trimmedText
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val tagName = parser.name
                    when {
                        tagName.equals("item", ignoreCase = true) -> {
                            insideItem = false
                            currentEpisode?.let { builder ->
                                builder.toEntity(feedUrl)?.let { entity ->
                                    episodes.add(entity)
                                }
                            }
                            currentEpisode = null
                        }
                        tagName.equals("channel", ignoreCase = true) -> {
                            insideChannel = false
                        }
                        insideChannelImage && tagName.equals("image", ignoreCase = true) -> {
                            insideChannelImage = false
                        }
                        // Finish collecting description
                        collectingChannelDescription &&
                                (tagName.equals("description", ignoreCase = true) ||
                                        tagName.equals("itunes:summary", ignoreCase = true)) -> {
                            val desc = stripHtml(channelDescriptionBuilder.toString())
                            if (desc.isNotBlank()) {
                                channelDescription = desc
                            }
                            collectingChannelDescription = false
                        }
                        collectingEpisodeDescription &&
                                (tagName.equals("description", ignoreCase = true) ||
                                        tagName.equals("itunes:summary", ignoreCase = true)) -> {
                            val desc = stripHtml(episodeDescriptionBuilder.toString())
                            if (desc.isNotBlank() && currentEpisode?.description == null) {
                                currentEpisode?.description = desc
                            }
                            collectingEpisodeDescription = false
                        }
                    }
                    currentTag = ""
                }
            }
            eventType = parser.next()
        }

        return RssFeedResult(
            channelTitle = channelTitle,
            channelDescription = channelDescription?.take(2000),
            episodes = episodes,
            channelArtworkUrl = channelArtworkUrl
        )
    }

    private fun stripHtml(html: String): String {
        return html
            .replace(Regex("<[^>]*>"), "") // Remove HTML tags
            .replace(Regex("&nbsp;"), " ")
            .replace(Regex("&amp;"), "&")
            .replace(Regex("&lt;"), "<")
            .replace(Regex("&gt;"), ">")
            .replace(Regex("&quot;"), "\"")
            .replace(Regex("&#39;"), "'")
            .replace(Regex("\\s+"), " ") // Normalize whitespace
            .trim()
    }

    private class EpisodeBuilder {
        var guid: String? = null
        var title: String? = null
        var audioUrl: String? = null
        var description: String? = null
        var pubDate: String? = null
        var duration: String? = null

        fun toEntity(feedUrl: String): PodcastEpisodeEntity? {
            val episodeTitle = title ?: return null
            val episodeAudioUrl = audioUrl ?: return null

            val id = guid ?: generateId(feedUrl, episodeAudioUrl)

            return PodcastEpisodeEntity(
                id = id,
                feedUrl = feedUrl,
                title = episodeTitle,
                audioUrl = episodeAudioUrl,
                description = description?.take(2000),
                durationMs = parseDuration(duration),
                pubDate = parseDate(pubDate),
                isNew = true
            )
        }

        private fun generateId(feedUrl: String, audioUrl: String): String {
            val input = "$feedUrl|$audioUrl"
            val digest = MessageDigest.getInstance("SHA-256")
            return digest.digest(input.toByteArray())
                .take(16)
                .joinToString("") { "%02x".format(it) }
        }

        private fun parseDuration(duration: String?): Long? {
            if (duration == null) return null

            return try {
                when {
                    duration.contains(":") -> {
                        val parts = duration.split(":")
                        when (parts.size) {
                            3 -> {
                                val hours = parts[0].toLongOrNull() ?: 0
                                val minutes = parts[1].toLongOrNull() ?: 0
                                val seconds = parts[2].toLongOrNull() ?: 0
                                (hours * 3600 + minutes * 60 + seconds) * 1000
                            }
                            2 -> {
                                val minutes = parts[0].toLongOrNull() ?: 0
                                val seconds = parts[1].toLongOrNull() ?: 0
                                (minutes * 60 + seconds) * 1000
                            }
                            else -> null
                        }
                    }
                    else -> {
                        duration.toLongOrNull()?.times(1000)
                    }
                }
            } catch (e: Exception) {
                null
            }
        }
    }
}

class RssParseException(message: String) : Exception(message)
