package com.my.autorunner

object Brain {
    private val apps = mapOf(
        "واتساب" to "com.whatsapp", "واتس" to "com.whatsapp",
        "يوتيوب" to "com.google.android.youtube", "كروم" to "com.android.chrome",
        "تيليجرام" to "org.telegram.messenger", "فيسبوك" to "com.facebook.katana",
        "ماسنجر" to "com.facebook.orca", "انستجرام" to "com.instagram.android",
        "جيميل" to "com.google.android.gm", "الخرائط" to "com.google.android.apps.maps",
        "الاعدادات" to "com.android.settings", "ترمكس" to "com.termux",
        "تيرمكس" to "com.termux", "كلود" to "com.anthropic.claude",
        "بلاي ستور" to "com.android.vending", "تيك توك" to "com.zhiliaoapp.musically"
    )

    private fun norm(s: String) = buildString {
        for (c in s) append(when (c) {
            'أ', 'إ', 'آ' -> 'ا'
            'ى' -> 'ي'
            'ة' -> 'ه'
            in '٠'..'٩' -> '0' + (c - '٠')
            else -> c.lowercaseChar()
        })
    }

    fun translate(input: String): String {
        val n = norm(input)
        val seps = Regex("[،,.\\n]| ثم | وبعدين | بعدين ")
        val parts = ArrayList<Pair<String, String>>()
        var s = 0
        for (m in seps.findAll(n)) {
            parts.add(input.substring(s, m.range.first) to n.substring(s, m.range.first))
            s = m.range.last + 1
        }
        parts.add(input.substring(s) to n.substring(s))
        val out = ArrayList<String>()
        for ((o, x) in parts) if (o.isNotBlank()) out.add(one(o.trim(), x.trim()))
        return out.joinToString("\n")
    }

    private fun one(o: String, n: String): String {
        val nums = Regex("\\d+(\\.\\d+)?").findAll(n).map { it.value }.toList()
        fun has(vararg k: String) = k.any { n.contains(it) }
        fun after(vararg k: String): String {
            for (w in k) { val i = n.indexOf(w); if (i >= 0) return o.substring(i + w.length).trim() }
            return ""
        }
        return when {
            has("كرر") -> if (has("علي طول", "دايما", "للابد")) "repeat forever" else "repeat ${nums.firstOrNull() ?: 2}"
            has("كشاف", "فلاش") -> if (has("اطف", "اقفل", "وقف")) "torch off" else "torch on"
            has("اهتز", "هز", "فايبر") -> "vibrate 500"
            has("فك القفل", "افتح القفل", "فك الشاشه") -> "unlock"
            has("اقفل الشاشه", "اقفل التليفون", "اقفل الموبايل", "قفل الشاشه") -> "lock"
            has("صحي الشاشه", "شغل الشاشه", "نور الشاشه") -> "wake"
            has("استني", "استنا", "انتظر", "اصبر") -> "wait ${nums.firstOrNull() ?: 1}"
            has("اكتب") -> "type " + after("اكتب")
            has("اسحب") && nums.size >= 4 -> "swipe " + nums.take(4).joinToString(" ")
            has("اضغط", "دوس") && nums.size >= 2 -> "tap ${nums[0]} ${nums[1]}"
            has("اضغط", "دوس") -> "click " + after("اضغط علي", "دوس علي", "اضغط", "دوس")
            has("ارجع", "رجوع") -> "back"
            has("الرئيسيه", "هوم") -> "home"
            has("الاخيره") -> "recents"
            has("الاشعارات") -> "notifications"
            has("افتح", "شغل", "روح", "ادخل") -> openApp(o, n)
            else -> "# مش فاهم: $o"
        }
    }

    private fun openApp(o: String, n: String): String {
        for ((k, v) in apps) if (n.contains(k)) return "open $v"
        val pkg = Regex("[a-z][a-z0-9_]*(\\.[a-z0-9_]+)+").find(o.lowercase())
        return if (pkg != null) "open ${pkg.value}" else "# مش عارف التطبيق: $o"
    }
}
