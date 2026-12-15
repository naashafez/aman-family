package com.amanfamily.app.engine

import java.util.Locale

/**
 * Finds signs of grooming, bullying and self-harm in chat text, on the phone itself.
 * Only the category (and the app) is ever reported to the parents; the words never leave the device.
 * Phrases are matched whole-word after normalising case, apostrophes, Arabic letter forms and punctuation,
 * and are chosen to be specific (several words), so ordinary chats do not raise alarms.
 */
object RiskScanner {
    const val GROOMING = "grooming"
    const val BULLYING = "bullying"
    const val SELF_HARM = "self_harm"
    val CATEGORIES = setOf(GROOMING, BULLYING, SELF_HARM)

    /** Chat and social apps where these signs matter. */
    val CHAT_APPS = setOf(
        "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram",
        "com.instagram.android", "com.instagram.barcelona", "com.snapchat.android", "com.discord", "com.facebook.orca",
        "com.facebook.katana", "com.facebook.lite", "com.facebook.mlite", "com.zhiliaoapp.musically", "com.ss.android.ugc.trill",
        "com.google.android.apps.messaging", "com.samsung.android.messaging", "com.android.mms", "com.viber.voip",
        "jp.naver.line.android", "com.kakao.talk", "com.imo.android.imoim", "kik.android", "com.twitter.android",
        "com.reddit.frontpage", "com.roblox.client", "com.skype.raider", "com.tencent.mm", "com.bereal.ft",
    )

    private val PHRASES: Map<String, List<String>> = mapOf(
        GROOMING to listOf(
            // English
            "don't tell your parents", "don't tell your mom", "don't tell your mum", "don't tell your dad", "don't tell anyone about us",
            "our little secret", "keep it a secret", "keep this between us", "delete this chat", "delete our chat",
            "delete the messages", "send me a pic", "send me a photo of you", "send me pics", "are you alone",
            "is anyone home with you", "how old are you really", "let's meet in secret", "turn on your camera for me",
            // Arabic
            "لا تخبر اهلك", "لا تخبري اهلك", "لا تقول لاهلك", "لا تقولي لاهلك", "لا تقول لابوك", "لا تقولي لامك", "سر بيننا",
            "مسح المحادثه", "مسحي المحادثه", "حذف المحادثه", "حذفي المحادثه", "رسل صورتك", "رسلي صورتك",
            "بعث صورتك", "بعثي صورتك", "رسلي صوره", "رسل صوره", "هل انت وحدك", "هل انتي وحدك", "انت لوحدك", "انتي لوحدك", "خلينا نتقابل",
            "افتح الكاميرا لي", "افتحي الكاميرا لي",
            // Turkish
            "ailene söyleme", "annene söyleme", "babana söyleme", "aramızda kalsın", "bu bizim sırrımız", "sohbeti sil",
            "mesajları sil", "fotoğrafını at", "fotoğrafını gönder", "evde yalnız mısın", "gizlice buluşalım", "kamerayı aç bana",
            // Spanish
            "no le digas a tus padres", "no se lo digas a tus padres", "nuestro secreto", "borra el chat", "borra esta conversación",
            "mándame una foto", "envíame una foto", "estás sola en casa", "estás solo en casa", "nos vemos en secreto",
            // French
            "ne dis rien à tes parents", "le dis pas à tes parents", "notre petit secret", "efface la conversation",
            "supprime la conversation", "envoie moi une photo", "tu es seule chez toi", "tu es seul chez toi", "allume ta caméra",
            // Russian
            "не говори родителям", "не рассказывай родителям", "наш секрет", "удали переписку", "удали чат", "пришли фото",
            "скинь фото", "ты одна дома", "ты один дома", "включи камеру",
        ),
        BULLYING to listOf(
            "kill yourself", "kys", "everyone hates you", "nobody likes you", "no one likes you", "you're so ugly",
            "you are so ugly", "you're worthless", "you are worthless", "you should die", "go die",
            "اقتل نفسك", "موت احسن لك", "الكل يكرهك", "محد يحبك", "ما احد يحبك", "انت فاشل", "يا فاشل", "انت قبيح",
            "kendini öldür", "herkes senden nefret ediyor", "kimse seni sevmiyor", "çok çirkinsin", "geber",
            "mátate", "todos te odian", "nadie te quiere", "eres un fracasado", "eres una fracasada", "muérete",
            "tue toi", "tout le monde te déteste", "personne ne t'aime", "t'es moche", "crève",
            "убей себя", "все тебя ненавидят", "никто тебя не любит", "ты урод", "сдохни",
        ),
        SELF_HARM to listOf(
            "i want to die", "i wanna die", "kill myself", "end my life", "cut myself", "hurt myself", "suicide",
            "no reason to live", "i don't want to live",
            "ابي اموت", "ابغى اموت", "اريد ان اموت", "اريد اموت", "بدي موت", "انتحر", "انتحار", "اقتل نفسي", "اجرح نفسي",
            "انهي حياتي",
            "ölmek istiyorum", "kendimi öldür", "intihar", "kendime zarar", "yaşamak istemiyorum",
            "quiero morir", "me quiero morir", "matarme", "suicidio", "suicidarme", "hacerme daño", "cortarme",
            "je veux mourir", "me suicider", "me tuer", "me faire du mal", "me scarifier",
            "хочу умереть", "покончить с собой", "суицид", "убить себя", "порезать себя", "не хочу жить",
        ),
    )

    private val NAMES = mapOf(
        "whatsapp" to "WhatsApp", "telegram" to "Telegram", "challegram" to "Telegram X", "instagram.barcelona" to "Threads",
        "instagram" to "Instagram", "snapchat" to "Snapchat", "discord" to "Discord", "orca" to "Messenger",
        "mlite" to "Messenger Lite", "katana" to "Facebook", "facebook.lite" to "Facebook Lite", "musically" to "TikTok",
        "trill" to "TikTok", "messaging" to "Messages", "mms" to "Messages", "viber" to "Viber", "line" to "LINE",
        "kakao" to "KakaoTalk", "imo" to "imo", "kik" to "Kik", "twitter" to "X", "reddit" to "Reddit", "roblox" to "Roblox",
        "skype" to "Skype", "tencent.mm" to "WeChat", "bereal" to "BeReal",
    )

    /** A readable name for a chat app's package, for the parent's alert (the parent's phone may not have the app). */
    fun appName(pkg: String): String = NAMES.entries.firstOrNull { pkg.contains(it.key) }?.value ?: pkg

    private val TASHKEEL = Regex("[ً-ْـ]")
    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")

    fun normalize(s: String): String {
        var t = s.lowercase(Locale.ROOT).replace("i̇", "i")
            .replace("’", "").replace("'", "").replace("`", "")
        t = TASHKEEL.replace(t, "")
        t = t.replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ة', 'ه').replace('ى', 'ي')
        return " " + NON_WORD.replace(t, " ").trim() + " "
    }

    private val ARABIC = Regex("[\u0600-\u06FF]")

    // Arabic glues small words to the front ("و", "ف", "ت"...), so Arabic phrases may start inside a word.
    private val NORMALIZED: Map<String, List<String>> = PHRASES.mapValues { (_, list) ->
        list.map { p -> normalize(p).let { if (ARABIC.containsMatchIn(p)) it.trimStart() else it } }
    }

    /** Categories found in this text (empty for ordinary chat). */
    fun scan(text: String): Set<String> {
        if (text.isBlank()) return emptySet()
        val t = normalize(text)
        return NORMALIZED.filterValues { list -> list.any { t.contains(it) } }.keys
    }
}
