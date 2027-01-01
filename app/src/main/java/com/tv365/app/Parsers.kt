package com.tv365.app

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

object Parsers {
    private const val DEFAULT_EPG = "https://epg.io.vn/epg.xml"

    private fun getAttr(line: String, attr: String): String {
        val regex = Regex("""$attr="([^"]*)"""", RegexOption.IGNORE_CASE)
        return regex.find(line)?.groupValues?.get(1)?.trim() ?: ""
    }

    fun normalizeGroup(rawGroup: String, name: String): String {
        val g = rawGroup.trim()
        val n = name.lowercase(Locale.ROOT)
        if (n.contains("htv") || g.contains("htv", ignoreCase = true)) {
            return "HTV"
        }
        return g.ifEmpty { "Khác" }
    }

    fun parseM3U(
        text: String,
        groupOverride: String? = null,
        maxChannels: Int = Int.MAX_VALUE
    ): Pair<List<Channel>, String> {
        val lines = text.split(Regex("\r?\n"))
        var epgUrl = DEFAULT_EPG
        val out = mutableListOf<Channel>()
        var pending: Channel? = null
        val pendingHeaders = mutableMapOf<String, String>()

        for (raw in lines) {
            if (out.size >= maxChannels) break
            val line = raw.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXTM3U") -> {
                    val u = getAttr(line, "url-tvg").ifEmpty { getAttr(line, "x-tvg-url") }
                    if (u.isNotEmpty()) epgUrl = u
                }
                line.startsWith("#EXTINF:") -> {
                    val idx = line.lastIndexOf(',')
                    val name = if (idx >= 0) line.substring(idx + 1).trim() else "Kênh"
                    val rawGroup = getAttr(line, "group-title")
                    val group = groupOverride ?: normalizeGroup(rawGroup, name)
                    pendingHeaders.clear()
                    val inlineUa = getAttr(line, "http-user-agent")
                    val inlineRef = getAttr(line, "http-referrer")
                    if (inlineUa.isNotEmpty()) pendingHeaders["User-Agent"] = inlineUa
                    if (inlineRef.isNotEmpty()) pendingHeaders["Referer"] = inlineRef
                    pending = Channel(
                        name = name,
                        tvgId = getAttr(line, "tvg-id"),
                        logo = getAttr(line, "tvg-logo"),
                        group = group,
                        url = ""
                    )
                }
                line.startsWith("#EXTVLCOPT:", ignoreCase = true) && pending != null -> {
                    val opt = line.substringAfter(':').trim()
                    val key = opt.substringBefore('=').trim().lowercase(Locale.ROOT)
                    val value = opt.substringAfter('=', "").trim()
                    if (value.isNotEmpty()) {
                        when (key) {
                            "http-user-agent" -> pendingHeaders["User-Agent"] = value
                            "http-referrer", "http-referer" -> pendingHeaders["Referer"] = value
                            "http-origin" -> pendingHeaders["Origin"] = value
                        }
                    }
                }
                !line.startsWith("#") && pending != null -> {
                    if (line.startsWith("http://") || line.startsWith("https://")) {
                        val hMap = if (pendingHeaders.isNotEmpty()) {
                            mapOf(line to pendingHeaders.toMap())
                        } else {
                            emptyMap()
                        }
                        out.add(pending.copy(url = line, headerMap = hMap))
                    }
                    pending = null
                    pendingHeaders.clear()
                }
            }
        }
        return Pair(out, epgUrl)
    }

    fun baseChannelKey(name: String): String {
        return name.lowercase(Locale.ROOT)
            .replace(Regex("\\([^)]*\\)"), " ")
            .replace(Regex("\\[[^]]*]"), " ")
            .replace(Regex("\\b(fhd|hd|sd|uhd|4k|h265|hevc|vn|vietnam|live|backup|server\\s*\\d*)\\b"), " ")
            .replace(Regex("[^\\p{L}\\p{Nd} ]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun mergePlaylists(primary: List<Channel>, secondary: List<Channel>): List<Channel> {
        val map = LinkedHashMap<String, Channel>()

        fun addChannel(ch: Channel) {
            val k = baseChannelKey(ch.name).ifEmpty {
                ch.name.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()
            }
            val existing = map[k]
            if (existing == null) {
                map[k] = ch.copy(backupUrls = ch.backupUrls.distinct().filter { it != ch.url })
            } else {
                val allUrls = (existing.backupUrls + listOf(ch.url) + ch.backupUrls)
                    .distinct()
                    .filter { it.isNotBlank() && it != existing.url }
                val mergedHeaders = existing.headerMap + ch.headerMap
                map[k] = existing.copy(
                    logo = existing.logo.ifEmpty { ch.logo },
                    tvgId = existing.tvgId.ifEmpty { ch.tvgId },
                    backupUrls = allUrls,
                    headerMap = mergedHeaders
                )
            }
        }

        primary.forEach(::addChannel)
        secondary.forEach(::addChannel)
        return map.values.toList()
    }

    private fun parseXmltvDate(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val clean = raw.trim().replace(" ", "")
        return try {
            val fmt = if (clean.length >= 19) {
                SimpleDateFormat("yyyyMMddHHmmssZ", Locale.US)
            } else {
                SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("GMT+7")
                }
            }
            fmt.parse(clean)?.time ?: 0L
        } catch (_: Exception) {
            0L
        }
    }

    fun parseEPG(xmlText: String): Map<String, List<EpgProgram>> {
        val map = mutableMapOf<String, MutableList<EpgProgram>>()
        try {
            val parser = Xml.newPullParser()
            parser.setInput(StringReader(xmlText))
            var event = parser.eventType
            var curChannel = ""
            var curStart = 0L
            var curStop = 0L
            var curTitle = ""
            var curDesc = ""
            var inProg = false

            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> when (parser.name) {
                        "programme" -> {
                            inProg = true
                            curChannel = (parser.getAttributeValue(null, "channel") ?: "").trim().lowercase()
                            curStart = parseXmltvDate(parser.getAttributeValue(null, "start"))
                            curStop = parseXmltvDate(parser.getAttributeValue(null, "stop"))
                            curTitle = ""
                            curDesc = ""
                        }
                        "title" -> if (inProg) curTitle = parser.nextText().trim()
                        "desc" -> if (inProg) curDesc = parser.nextText().trim()
                    }
                    XmlPullParser.END_TAG -> if (parser.name == "programme" && inProg) {
                        if (curChannel.isNotEmpty() && curStart > 0 && curStop > 0) {
                            map.getOrPut(curChannel) { mutableListOf() }
                                .add(EpgProgram(curStart, curStop, curTitle.ifEmpty { "Không rõ" }, curDesc))
                        }
                        inProg = false
                    }
                }
                event = parser.next()
            }
        } catch (_: Exception) {
        }
        map.values.forEach { list -> list.sortBy { it.startMs } }
        return map
    }
}
