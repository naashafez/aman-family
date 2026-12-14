package com.amanfamily.app.engine

import com.amanfamily.app.data.WebPolicy

/**
 * Website rules applied by the local DNS filter.
 * Adult and malware sites are additionally blocked upstream by a family-safe resolver when
 * [WebPolicy.safeDns] is on; the category lists here cover well-known domains on top of that.
 */
class DomainFilter(private val web: WebPolicy) {
    sealed interface Verdict {
        data object Allow : Verdict
        data object Block : Verdict
        /** Answer with a fixed IPv4 address (used to force SafeSearch / YouTube restricted mode). */
        class Rewrite(val ipv4: ByteArray) : Verdict
    }

    private val blocked: Set<String> = buildSet {
        addAll(web.blockedDomains)
        web.blockedCategories.forEach { addAll(CATEGORIES[it].orEmpty()) }
    }
    private val allowed: Set<String> = web.allowedDomains.toSet()

    fun check(rawName: String): Verdict {
        if (!web.enabled) return Verdict.Allow
        val name = rawName.trimEnd('.').lowercase()
        if (matches(name, allowed)) return Verdict.Allow
        if (matches(name, blocked)) return Verdict.Block
        if (web.safeDns) {
            if (isGoogleSearch(name)) return Verdict.Rewrite(FORCE_SAFE_SEARCH)
            if (name in YOUTUBE) return Verdict.Rewrite(YOUTUBE_RESTRICT)
        }
        return Verdict.Allow
    }

    /** Upstream resolver: Cloudflare for Families (blocks malware + adult) or the standard one. */
    val upstream: List<String> get() = if (web.safeDns) listOf("1.1.1.3", "1.0.0.3") else listOf("1.1.1.1", "8.8.8.8")

    companion object {
        /** True when [name] equals or is a sub-domain of any entry. */
        fun matches(name: String, set: Set<String>): Boolean {
            if (set.isEmpty()) return false
            var n = name
            while (true) {
                if (n in set) return true
                val dot = n.indexOf('.')
                if (dot < 0) return false
                n = n.substring(dot + 1)
            }
        }

        private fun isGoogleSearch(name: String): Boolean {
            val base = name.removePrefix("www.")
            return base == "google.com" || (base.startsWith("google.") && base.count { it == '.' } <= 2 &&
                base.substringAfter("google.").let { it.length in 2..6 })
        }

        // Google's documented SafeSearch / restricted-mode virtual IPs.
        val FORCE_SAFE_SEARCH = byteArrayOf(216.toByte(), 239.toByte(), 38, 120)
        val YOUTUBE_RESTRICT = byteArrayOf(216.toByte(), 239.toByte(), 38, 120)
        private val YOUTUBE = setOf("www.youtube.com", "m.youtube.com", "youtube.com", "youtubei.googleapis.com",
            "youtube.googleapis.com", "www.youtube-nocookie.com")

        val CATEGORIES: Map<String, Set<String>> = mapOf(
            "social" to setOf("facebook.com", "fbcdn.net", "instagram.com", "cdninstagram.com", "tiktok.com",
                "tiktokv.com", "tiktokcdn.com", "snapchat.com", "sc-cdn.net", "x.com", "twitter.com", "twimg.com",
                "reddit.com", "redd.it", "tumblr.com", "pinterest.com", "threads.net", "discord.com", "discord.gg",
                "telegram.org", "t.me", "vk.com", "likee.video", "bereal.com"),
            "games" to setOf("roblox.com", "rbxcdn.com", "epicgames.com", "fortnite.com", "steampowered.com",
                "steamcommunity.com", "minecraft.net", "supercell.com", "pubg.com", "freefiremobile.com",
                "garena.com", "miniclip.com", "poki.com", "crazygames.com", "friv.com", "y8.com", "twitch.tv"),
            "video" to setOf("youtube.com", "googlevideo.com", "ytimg.com", "netflix.com", "nflxvideo.net",
                "shahid.mbc.net", "vimeo.com", "dailymotion.com", "primevideo.com", "disneyplus.com",
                "osnplus.com", "watchit.com", "blutv.com", "exxen.com", "kick.com"),
            "gambling" to setOf("bet365.com", "1xbet.com", "williamhill.com", "pokerstars.com", "888casino.com",
                "betway.com", "stake.com", "bwin.com", "unibet.com", "draftkings.com", "fanduel.com",
                "melbet.com", "parimatch.com", "betfair.com", "casino.com"),
            "adult" to setOf("pornhub.com", "xvideos.com", "xnxx.com", "xhamster.com", "redtube.com",
                "youporn.com", "onlyfans.com", "chaturbate.com", "stripchat.com", "spankbang.com",
                "eporner.com", "tube8.com", "brazzers.com", "livejasmin.com", "cam4.com"),
        )
    }
}
